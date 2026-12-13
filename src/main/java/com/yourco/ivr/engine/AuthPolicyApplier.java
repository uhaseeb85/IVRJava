package com.yourco.ivr.engine;

import com.yourco.ivr.api.dto.ProcessingEvent;
import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.engine.preference.PreferenceFilter;
import com.yourco.ivr.domain.IvrSession;
import com.yourco.ivr.domain.RiskProfile;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.repository.SessionRepository;
import com.yourco.ivr.risk.RiskDecision;
import com.yourco.ivr.risk.RiskPolicyEngine;
import com.yourco.ivr.risk.RiskProfileService;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

import static com.yourco.ivr.engine.response.ProcessingLog.add;

/**
 * Applies the brand's call policies the moment a session's party becomes known:
 * risk-profile resolution, declarative level determination (clamped to the customer's
 * maximum level), and the risk policy cap.
 *
 * <p>Extracted from {@link com.yourco.ivr.service.AuthenticateService} so both party-resolution
 * paths apply it identically:
 * <ul>
 *   <li>a single-party start (or a disambiguation that completes during start), and</li>
 *   <li>a multi-round disambiguation that resolves when the caller submits a token later.</li>
 * </ul>
 * Before this existed, the latter path skipped level determination and risk entirely.
 *
 * <p>Every step writes its outcome to the processing log (never token values). The method is
 * idempotent: re-applying recomputes the same profile and level from the same inputs.
 */
@Service
public class AuthPolicyApplier {

    private final RiskProfileService riskProfileService;
    private final LevelDeterminationEngine levelDeterminationEngine;
    private final RiskPolicyEngine riskPolicyEngine;
    private final SessionRepository sessionRepo;

    public AuthPolicyApplier(RiskProfileService riskProfileService,
                             LevelDeterminationEngine levelDeterminationEngine,
                             RiskPolicyEngine riskPolicyEngine,
                             SessionRepository sessionRepo) {
        this.riskProfileService = riskProfileService;
        this.levelDeterminationEngine = levelDeterminationEngine;
        this.riskPolicyEngine = riskPolicyEngine;
        this.sessionRepo = sessionRepo;
    }

    /**
     * Resolves risk signals and applies level + risk policies once {@code session} has a party.
     *
     * @param requestSignals risk signals from the original start request; when {@code null},
     *                       the request-sourced entries already stored on the session are
     *                       reused (multi-round disambiguation path)
     * @param procLog        mutable processing log to append policy events to (never null)
     */
    public void applyOnPartyResolved(IvrSession session, BrandAuthConfig config,
                                     Map<String, String> requestSignals,
                                     List<ProcessingEvent> procLog) {
        Map<String, String> signals = requestSignals != null
            ? requestSignals
            : riskProfileService.requestValues(session.getRiskProfile());

        RiskProfile profile = riskProfileService.resolve(config, session, signals);
        session.setRiskProfile(profile);
        sessionRepo.save(session);
        add(procLog, "INFO", "Risk profile: " + riskPolicyEngine.describeProfile(profile));

        applyLevelDetermination(session, config, procLog);
        applyRiskPolicy(session, config, procLog);
    }

    /**
     * Applies the brand's declarative level-determination rules, overriding the session's target
     * level (and any caller-supplied one) with the derived level, clamped to the customer's
     * {@code maxAllowedLevel} preference. No-op for identification-only brands (always NONE)
     * and for brands without a {@code levelDetermination} section.
     */
    private void applyLevelDetermination(IvrSession session, BrandAuthConfig config,
                                         List<ProcessingEvent> procLog) {
        if (config.isIdentificationOnly() || config.getLevelDetermination() == null) {
            return;
        }

        LevelDeterminationEngine.DeterminationResult determination =
            levelDeterminationEngine.determine(config, session.getMatchedParty(), session.getRiskProfile());
        if (determination == null) {
            return;
        }

        AuthLevel derived = PreferenceFilter.capDerivedLevel(
            determination.getLevel(), session.getCustomerPreferences());
        String note = "";
        if (derived != determination.getLevel()) {
            // Deliberately no level value here — the customer's preference cap is
            // caller-visible via the processing log and should not reveal it.
            note = " (capped by customer preference)";
        }

        session.setTargetLevel(derived);
        sessionRepo.save(session);
        add(procLog, "INFO",
            "Level determined: " + derived + " — " + determination.getReason() + note);
    }

    /**
     * Applies the brand's risk policy to the level selected above. Caps the target level (to the
     * highest level the risk profile permits) or records that the level is blocked — the engine
     * then terminates the session on the next progress evaluation. Brands without risk
     * requirements are left untouched.
     */
    private void applyRiskPolicy(IvrSession session, BrandAuthConfig config,
                                 List<ProcessingEvent> procLog) {
        if (!riskPolicyEngine.hasRiskPolicy(config)) {
            return;
        }
        RiskDecision decision = riskPolicyEngine.evaluate(config, session.getRiskProfile(),
            session.getTargetLevel(), session.getCurrentLevel());
        if (decision.isBlocked()) {
            add(procLog, "FAIL", "Risk policy: " + decision.getRequestedLevel()
                + " not permitted — unmet: " + decision.describeUnmet());
            return;  // AuthEngine.evaluateProgress produces the terminal response
        }
        if (decision.isCapped()) {
            session.setTargetLevel(decision.getEffectiveLevel());
            sessionRepo.save(session);
            add(procLog, "WARN", "Risk policy: capped " + decision.getRequestedLevel()
                + " → " + decision.getEffectiveLevel()
                + " — unmet: " + decision.describeUnmet());
        }
    }
}
