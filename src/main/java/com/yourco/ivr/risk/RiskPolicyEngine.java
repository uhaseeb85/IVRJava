package com.yourco.ivr.risk;

import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.RiskProfile;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.LevelRule;
import com.yourco.ivr.domain.config.RiskCondition;
import com.yourco.ivr.domain.config.RiskPolicyConfig;
import com.yourco.ivr.domain.config.RiskUnmetAction;
import com.yourco.ivr.domain.config.TokenPath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Applies a brand's risk policy to the auth level a session is trying to reach.
 *
 * <p>Each {@link LevelRule} may declare {@link LevelRule#getRiskRequirements()} — conditions that
 * must all hold for that level to be reachable. When the candidate level fails them the brand's
 * {@link RiskPolicyConfig#getOnUnmetRequirement()} decides what happens:
 * <ul>
 *   <li>{@link RiskUnmetAction#CAP} (default) — walk down the levels defined in
 *       {@code levelRules} and pick the highest one whose requirements pass, never going below
 *       the level already achieved. If none passes the session is blocked.</li>
 *   <li>{@link RiskUnmetAction#REDIRECT_TO_AGENT} — never downgrade; block immediately so the
 *       engine can hand the call to an agent.</li>
 * </ul>
 *
 * <p>Brands without any {@code riskRequirements} are unaffected: {@link #evaluate} returns the
 * level unchanged without touching the profile.
 */
@Service
public class RiskPolicyEngine {

    private static final Logger log = LoggerFactory.getLogger(RiskPolicyEngine.class);

    private final RiskEvaluationEngine evaluation;

    public RiskPolicyEngine(RiskEvaluationEngine evaluation) {
        this.evaluation = evaluation;
    }

    /** The brand's reaction to unmet requirements; defaults to {@link RiskUnmetAction#CAP}. */
    public RiskUnmetAction unmetAction(BrandAuthConfig config) {
        if (config == null || config.getRisk() == null
            || config.getRisk().getOnUnmetRequirement() == null) {
            return RiskUnmetAction.CAP;
        }
        return config.getRisk().getOnUnmetRequirement();
    }

    /** True when any level rule or path in the brand can be affected by risk values. */
    public boolean hasRiskPolicy(BrandAuthConfig config) {
        if (config == null || config.getLevelRules() == null) {
            return false;
        }
        for (LevelRule rule : config.getLevelRules().values()) {
            if (rule == null) {
                continue;
            }
            if (rule.getRiskRequirements() != null && !rule.getRiskRequirements().isEmpty()) {
                return true;
            }
            if (rule.getPaths() != null) {
                for (TokenPath path : rule.getPaths()) {
                    if (path == null) {
                        continue;
                    }
                    if (path.getRiskWaivers() != null && !path.getRiskWaivers().isEmpty()) {
                        return true;
                    }
                    if (path.getRiskConditions() != null && !path.getRiskConditions().isEmpty()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * True when {@code level} can be reached under {@code profile}: its level requirements pass
     * and at least one of its token paths is risk-eligible.
     */
    public boolean isLevelEligible(BrandAuthConfig config, RiskProfile profile, AuthLevel level) {
        if (config == null || config.getLevelRules() == null || level == null) {
            return false;
        }
        LevelRule rule = config.getLevelRules().get(level);
        if (rule == null) {
            return false;
        }
        if (!evaluation.unmetRequirements(config, rule.getRiskRequirements(), profile).isEmpty()) {
            return false;
        }
        return hasEligiblePath(config, profile, rule);
    }

    /** True when at least one path on {@code rule} passes its risk conditions. */
    public boolean hasEligiblePath(BrandAuthConfig config, RiskProfile profile, LevelRule rule) {
        if (rule == null || rule.getPaths() == null || rule.getPaths().isEmpty()) {
            return false;
        }
        for (TokenPath path : rule.getPaths()) {
            if (evaluation.isPathEligible(config, profile, path)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Evaluates {@code requested} against the brand's risk requirements and path eligibility.
     *
     * @param requested the level the session is targeting
     * @param floor     levels below this rank are never chosen as a cap (the level already
     *                  achieved); may be {@code null} to allow any lower level
     */
    public RiskDecision evaluate(BrandAuthConfig config, RiskProfile profile,
                                 AuthLevel requested, AuthLevel floor) {
        if (requested == null || config == null || config.getLevelRules() == null) {
            return RiskDecision.unchanged(requested);
        }
        // A target at or below the level already achieved is not a step-up: never block it.
        // (Equality is still gated so identification-only NONE rules can be enforced.)
        if (floor != null && requested.getRank() < floor.getRank()) {
            return RiskDecision.unchanged(requested);
        }
        LevelRule requestedRule = config.getLevelRules().get(requested);
        if (requestedRule == null) {
            // No rule for this level — the engine reports this separately (BrandConfigException).
            return RiskDecision.unchanged(requested);
        }

        List<String> unmet = unmetForLevel(config, profile, requestedRule);
        if (unmet.isEmpty()) {
            return RiskDecision.unchanged(requested);
        }

        RiskUnmetAction action = unmetAction(config);
        log.info("Risk policy: level {} unmet [{}] for brand {} (action={})",
            requested, String.join(", ", unmet), config.getBrandId(), action);

        if (action == RiskUnmetAction.REDIRECT_TO_AGENT) {
            return RiskDecision.blocked(requested, unmet, action);
        }
        return capToHighestEligible(config, profile, requested, floor, unmet);
    }

    private RiskDecision capToHighestEligible(BrandAuthConfig config, RiskProfile profile,
                                              AuthLevel requested, AuthLevel floor,
                                              List<String> unmet) {
        List<AuthLevel> levels = new ArrayList<>(config.getLevelRules().keySet());
        levels.sort((left, right) -> Integer.compare(right.getRank(), left.getRank()));  // highest first

        for (AuthLevel candidate : levels) {
            if (candidate.getRank() >= requested.getRank()) {
                continue;
            }
            if (floor != null && candidate.getRank() < floor.getRank()) {
                break;  // descending order: everything after is below the floor too
            }
            if (isLevelEligible(config, profile, candidate)) {
                log.info("Risk policy: capping {} → {} for brand {}", requested, candidate,
                    config.getBrandId());
                return RiskDecision.capped(requested, candidate, unmet);
            }
        }
        log.info("Risk policy: no eligible level at or above {} for brand {}",
            floor, config.getBrandId());
        return RiskDecision.blocked(requested, unmet, RiskUnmetAction.CAP);
    }

    /**
     * Every reason {@code rule} is not reachable under {@code profile}: the unmet level
     * requirements, followed by the failing risk conditions of each path when no path on the
     * level is eligible.
     */
    private List<String> unmetForLevel(BrandAuthConfig config, RiskProfile profile, LevelRule rule) {
        List<String> unmet = new ArrayList<>(
            evaluation.unmetRequirements(config, rule.getRiskRequirements(), profile));
        if (hasEligiblePath(config, profile, rule)) {
            return unmet;
        }
        if (rule.getPaths() == null || rule.getPaths().isEmpty()) {
            unmet.add("no token path configured");
            return unmet;
        }
        for (int i = 0; i < rule.getPaths().size(); i++) {
            TokenPath path = rule.getPaths().get(i);
            if (path == null) {
                unmet.add("path " + i + ": not configured");
                continue;
            }
            List<String> pathUnmet = evaluation.unmetRequirements(
                config, path.getRiskConditions(), profile);
            if (!pathUnmet.isEmpty()) {
                unmet.add("path " + i + ": " + String.join(" AND ", pathUnmet));
            }
        }
        return unmet;
    }

    /** Convenience for diagnostics/tests: the requirements configured for {@code level}. */
    public List<String> describeRequirements(BrandAuthConfig config, AuthLevel level) {
        List<String> descriptions = new ArrayList<>();
        if (config == null || config.getLevelRules() == null || level == null) {
            return descriptions;
        }
        LevelRule rule = config.getLevelRules().get(level);
        if (rule == null || rule.getRiskRequirements() == null) {
            return descriptions;
        }
        for (RiskCondition condition : rule.getRiskRequirements()) {
            descriptions.add(evaluation.describe(condition));
        }
        return descriptions;
    }

    /** Exposes the profile rendering used by the processing log. */
    public String describeProfile(RiskProfile profile) {
        return evaluation.describeProfile(profile);
    }
}
