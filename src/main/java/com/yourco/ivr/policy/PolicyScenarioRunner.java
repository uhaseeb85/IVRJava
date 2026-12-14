package com.yourco.ivr.policy;

import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.IvrSession;
import com.yourco.ivr.domain.Party;
import com.yourco.ivr.domain.RiskProfile;
import com.yourco.ivr.domain.SessionStatus;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.RiskUnmetAction;
import com.yourco.ivr.domain.config.RiskWaiver;
import com.yourco.ivr.domain.config.TokenPath;
import com.yourco.ivr.engine.LevelDeterminationEngine;
import com.yourco.ivr.engine.path.ActivePathManager;
import com.yourco.ivr.engine.path.ActivePath;
import com.yourco.ivr.engine.preference.PreferenceFilter;
import java.util.EnumMap;
import java.util.Map;
import com.yourco.ivr.engine.slot.TokenSlotResolver;
import com.yourco.ivr.risk.RiskDecision;
import com.yourco.ivr.risk.RiskEvaluationEngine;
import com.yourco.ivr.risk.RiskPolicyEngine;
import com.yourco.ivr.risk.RiskProfileService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** Previews an isolated call after party resolution, using synthetic verification outcomes. */
@Service
@RequiredArgsConstructor
public class PolicyScenarioRunner {
    private final RiskProfileService profiles;
    private final LevelDeterminationEngine levels;
    private final RiskPolicyEngine riskPolicy;
    private final ActivePathManager paths;
    private final RiskEvaluationEngine riskEvaluation;

    public PolicyScenarioResult run(BrandAuthConfig config, PolicyScenario scenario) {
        try {
            return evaluate(config, scenario);
        } catch (IllegalArgumentException e) {
            return new PolicyScenarioResult(scenario, null, null, null, null,
                Collections.emptyList(), false, e.getMessage());
        }
    }

    private PolicyScenarioResult evaluate(BrandAuthConfig config, PolicyScenario scenario) {
        Party party = new Party();
        party.setActive(scenario.isActive());
        party.setPrimaryAni(scenario.isPrimaryAni());
        if (scenario.getAttributes() != null) party.setAdditionalAttributes(scenario.getAttributes());
        RiskProfile profile = profiles.resolveForScenario(config, scenario.getSignals());
        IvrSession session = new IvrSession();
        session.setRiskProfile(profile);
        session.setCustomerPreferences(scenario.getPreferences());
        LevelDeterminationEngine.DeterminationResult selection = select(config, scenario, party, profile);
        AuthLevel target = selection.getLevel();
        if (config.getLevelDetermination() != null) {
            target = PreferenceFilter.capDerivedLevel(target, scenario.getPreferences());
        }
        RiskDecision eligibility = riskPolicy.evaluate(config, profile, target, session.getCurrentLevel());
        PolicyScenario.Outcome outcome = new PolicyScenario.Outcome();
        outcome.setSelectedLevel(selection.getLevel());
        outcome.setRuleId(selection.getRuleId());
        outcome.setAchievedLevel(AuthLevel.NONE);
        outcome.setPrompts(Collections.emptyList());
        outcome.setWaiverIds(Collections.emptyList());

        TokenPath path = null;
        if (eligibility.isBlocked()) {
            outcome.setStatus(eligibility.getAction() == RiskUnmetAction.REDIRECT_TO_AGENT
                ? SessionStatus.REDIRECT_TO_AGENT : SessionStatus.FAILED);
        } else {
            session.setTargetLevel(eligibility.getEffectiveLevel());
            outcome.setEffectiveTarget(session.getTargetLevel());
            if (config.isIdentificationOnly() && (config.getLevelRules() == null
                    || !config.getLevelRules().containsKey(AuthLevel.NONE))) {
                outcome.setStatus(SessionStatus.AUTHENTICATED);
            } else {
                path = collect(config, session, scenario, outcome);
            }
        }

        return new PolicyScenarioResult(scenario, outcome, profile, selection.getReason(),
            path == null ? null : path.getDescription(), eligibility.getUnmetRequirements(),
            outcome.equals(scenario.getExpected()), null);
    }

    private LevelDeterminationEngine.DeterminationResult select(BrandAuthConfig config,
            PolicyScenario scenario, Party party, RiskProfile profile) {
        if (config.isIdentificationOnly()) {
            return new LevelDeterminationEngine.DeterminationResult(AuthLevel.NONE, "Identification only", null);
        }
        if (config.getLevelDetermination() != null) return levels.determine(config, party, profile);
        if (scenario.getRequestedLevel() == null || !config.getLevelRules().containsKey(scenario.getRequestedLevel())) {
            throw new IllegalArgumentException("Choose a supported IVR target level for this scenario.");
        }
        return new LevelDeterminationEngine.DeterminationResult(scenario.getRequestedLevel(), "IVR target", null);
    }

    private TokenPath collect(BrandAuthConfig config, IvrSession session, PolicyScenario scenario,
                              PolicyScenario.Outcome outcome) {
        Map<TokenType, Integer> failures = new EnumMap<>(TokenType.class);
        if (scenario.getFailures() != null) failures.putAll(scenario.getFailures());
        for (Integer count : failures.values()) {
            if (count == null || count < 0 || count > 100) {
                throw new IllegalArgumentException("Use 0 to 100 simulated failures per token.");
            }
        }
        outcome.setPrompts(new ArrayList<>());
        RiskProfile profile = session.getRiskProfile();
        ActivePath active = paths.resolveActivePath(session, config);
        while (active.path() != null) {
            TokenPath path = active.path();
            outcome.setPathId(path.getPathId());
            outcome.setWaiverIds(riskEvaluation.matchingWaivers(config, profile, path).stream()
                .map(RiskWaiver::getWaiverId).filter(Objects::nonNull).collect(Collectors.toList()));
            List<TokenType> required = riskEvaluation.effectiveRequiredTokens(config, profile, path);
            boolean exhausted = false;
            while (true) {
                TokenType slot = TokenSlotResolver.findNextRequired(session.getValidatedTokens(), required);
                if (slot == null) {
                    outcome.setAchievedLevel(session.getTargetLevel());
                    outcome.setStatus(SessionStatus.AUTHENTICATED);
                    return path;
                }
                TokenType prompt = PreferenceFilter.promptForSlot(session, path, slot);
                if (prompt == null) break;
                outcome.getPrompts().add(prompt);
                int remaining = failures.getOrDefault(prompt, 0);
                if (remaining == 0) {
                    session.getValidatedTokens().add(slot);
                    continue;
                }
                failures.put(prompt, remaining - 1);
                int attempts = session.getAttemptCounts().merge(slot, 1, Integer::sum);
                if (attempts >= active.rule().getMaxRetriesFor(slot)) {
                    exhausted = true;
                    break;
                }
            }
            session.getActivePathIndexByLevel().put(session.getTargetLevel(), active.index() + 1);
            session.getAttemptCounts().clear();
            active = paths.resolveActivePath(session, config);
            if (active.path() == null) {
                outcome.setStatus(exhausted ? SessionStatus.REDIRECT_TO_AGENT : SessionStatus.FAILED);
                return path;
            }
        }
        throw new IllegalArgumentException("No path configured for " + session.getTargetLevel());
    }
}
