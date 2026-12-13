package com.yourco.ivr.engine;

import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.Party;
import com.yourco.ivr.domain.RiskProfile;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.LevelCondition;
import com.yourco.ivr.domain.config.LevelConditionType;
import com.yourco.ivr.domain.config.LevelDeterminationConfig;
import com.yourco.ivr.domain.config.LevelSelectionRule;
import com.yourco.ivr.domain.config.RiskCondition;
import com.yourco.ivr.risk.RiskEvaluationEngine;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Derives the session's target {@link AuthLevel} from the brand's declarative
 * {@code levelDetermination} rules instead of relying on a caller-supplied target level.
 *
 * <p>Evaluation runs once the caller's party has been resolved and the risk profile has been
 * built:
 * <ol>
 *   <li>Walk {@code levelDetermination.rules} in order; the first rule whose party conditions
 *       <em>and</em> risk conditions all pass selects the level. Rules with no conditions
 *       always match.</li>
 *   <li>If no rule matches, fall back to {@code levelDetermination.defaultLevel}.</li>
 *   <li>The result (level + human-readable reason) is then applied by
 *       {@link com.yourco.ivr.service.AuthenticateService}, which clamps it to the customer's
 *       {@code maxAllowedLevel} preference and to the brand's risk policy.</li>
 * </ol>
 *
 * <p>Returns {@code null} when the brand defines no {@code levelDetermination} section —
 * the caller's requested level is then used unchanged (legacy behavior).
 *
 * <p>Reasons never include party-supplied values (only the brand-config condition
 * constants), so no sensitive data leaks into the processing log.
 */
@Service
public class LevelDeterminationEngine {

    private final RiskEvaluationEngine riskEvaluation;

    public LevelDeterminationEngine(RiskEvaluationEngine riskEvaluation) {
        this.riskEvaluation = riskEvaluation;
    }

    /** Outcome of rule evaluation: the selected level plus a log-safe reason. */
    @Data
    @RequiredArgsConstructor
    public static class DeterminationResult {
        private final AuthLevel level;
        private final String reason;
        private final String ruleId;
    }

    /**
     * Evaluates the brand's level-determination rules against the resolved party and risk profile.
     *
     * @param riskProfile resolved risk signals; may be empty but never {@code null} in practice
     * @return the derived level + reason, or {@code null} if the brand has no
     *         {@code levelDetermination} config (or no rule matched and no default exists)
     */
    public DeterminationResult determine(BrandAuthConfig config, Party party, RiskProfile riskProfile) {
        LevelDeterminationConfig det = config.getLevelDetermination();
        if (det == null) {
            return null;
        }

        List<LevelSelectionRule> rules = det.getRules() != null
            ? det.getRules() : Collections.emptyList();
        for (int i = 0; i < rules.size(); i++) {
            LevelSelectionRule rule = rules.get(i);
            if (rule == null || !matches(rule, party, riskProfile, config)) {
                continue;
            }
            return new DeterminationResult(rule.getLevel(), describeRule(i, rule), rule.getRuleId());
        }

        if (det.getDefaultLevel() != null) {
            return new DeterminationResult(det.getDefaultLevel(),
                "no rule matched; brand default level " + det.getDefaultLevel(), null);
        }
        return null;
    }

    private boolean matches(LevelSelectionRule rule, Party party, RiskProfile riskProfile,
                            BrandAuthConfig config) {
        if (partyConditionsMatch(rule.getConditions(), party)
                && riskEvaluation.allMatch(config, rule.getRiskConditions(), riskProfile)) {
            return true;
        }
        if (rule.getAlternatives() != null) {
            for (LevelSelectionRule.ConditionGroup group : rule.getAlternatives()) {
                if (partyConditionsMatch(group.getConditions(), party)
                        && riskEvaluation.allMatch(config, group.getRiskConditions(), riskProfile)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean partyConditionsMatch(List<LevelCondition> conditions, Party party) {
        if (conditions == null || conditions.isEmpty()) {
            return true;
        }
        for (LevelCondition condition : conditions) {
            if (condition == null || !matches(condition, party)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matches(LevelCondition condition, Party party) {
        if (condition.getType() == null) {
            return false;
        }
        switch (condition.getType()) {
            case ANI_MATCHED:
                return party != null;
            case PARTY_ACTIVE:
                return party != null && party.isActive();
            case PRIMARY_ANI:
                return party != null && party.isPrimaryAni();
            case PARTY_ATTRIBUTE:
                return party != null
                    && Objects.equals(party.getAttribute(condition.getKey()), condition.getValue());
            default:
                return false;
        }
    }

    private String describeRule(int index, LevelSelectionRule rule) {
        if (rule.getDescription() != null && !rule.getDescription().trim().isEmpty()) {
            return "rule \"" + rule.getDescription() + "\"";
        }
        if (rule.getAlternatives() != null && !rule.getAlternatives().isEmpty()) {
            return "rule #" + (index + 1) + " (matching condition group)";
        }
        StringBuilder sb = new StringBuilder("rule #").append(index).append(" (");
        sb.append(describeConditions(rule.getConditions()));
        List<RiskCondition> riskConditions = rule.getRiskConditions();
        if (riskConditions != null && !riskConditions.isEmpty()) {
            sb.append(" AND ").append(riskConditions.stream()
                .map(riskEvaluation::describe)
                .collect(Collectors.joining(" AND ")));
        }
        return sb.append(')').toString();
    }

    private static String describeConditions(List<LevelCondition> conditions) {
        if (conditions == null || conditions.isEmpty()) {
            return "always matches";
        }
        return conditions.stream()
            .map(LevelDeterminationEngine::describeCondition)
            .collect(Collectors.joining(" AND "));
    }

    private static String describeCondition(LevelCondition condition) {
        if (condition.getType() == LevelConditionType.PARTY_ATTRIBUTE) {
            return condition.getType() + " " + condition.getKey() + "=" + condition.getValue();
        }
        return String.valueOf(condition.getType());
    }
}
