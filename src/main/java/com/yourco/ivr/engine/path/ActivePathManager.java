package com.yourco.ivr.engine.path;

import com.yourco.ivr.api.dto.AuthenticateResponse;
import com.yourco.ivr.api.dto.ProcessingEvent;
import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.IvrSession;
import com.yourco.ivr.domain.RiskProfile;
import com.yourco.ivr.domain.SessionStatus;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.LevelRule;
import com.yourco.ivr.domain.config.TokenPath;
import com.yourco.ivr.repository.SessionRepository;
import com.yourco.ivr.risk.RiskEvaluationEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import static com.yourco.ivr.engine.response.ResponseAssembler.*;

/**
 * Manages navigation through the ordered list of fallback paths for a given
 * authentication level. Owns path resolution, switching, and exhaustion logic.
 *
 * <p>Paths are also risk-filtered: a path whose {@code riskConditions} fail is skipped, so the
 * engine uses the first <em>eligible</em> path at or after the stored index. This lets a brand
 * offer a lighter path to low-risk callers and a stronger fallback path to everyone else.
 */
@Component
public class ActivePathManager {

    private static final Logger log = LoggerFactory.getLogger(ActivePathManager.class);

    private final SessionRepository sessionRepo;
    private final RiskEvaluationEngine riskEvaluation;

    public ActivePathManager(SessionRepository sessionRepo, RiskEvaluationEngine riskEvaluation) {
        this.sessionRepo = sessionRepo;
        this.riskEvaluation = riskEvaluation;
    }

    public ActivePath resolveActivePath(IvrSession session, BrandAuthConfig config) {
        LevelRule rule = config.getLevelRules() != null
            ? config.getLevelRules().get(session.getTargetLevel()) : null;
        int storedIndex = session.getActivePathIndexByLevel()
            .getOrDefault(session.getTargetLevel(), 0);
        if (rule == null || rule.getPaths() == null || rule.getPaths().isEmpty()) {
            return new ActivePath(rule, storedIndex, null);
        }
        int index = firstEligiblePath(rule, storedIndex, config, session.getRiskProfile());
        if (index < 0) {
            // Stored index is past the last eligible path (retries exhausted).
            return new ActivePath(rule, storedIndex, null);
        }
        return new ActivePath(rule, index, rule.getPaths().get(index));
    }

    /**
     * Returns the first index at or after {@code fromIndex} whose path passes its risk
     * conditions, or {@code -1} when none remains.
     */
    int firstEligiblePath(LevelRule rule, int fromIndex, BrandAuthConfig config, RiskProfile profile) {
        if (rule == null || rule.getPaths() == null) {
            return -1;
        }
        for (int i = Math.max(0, fromIndex); i < rule.getPaths().size(); i++) {
            if (riskEvaluation.isPathEligible(config, profile, rule.getPaths().get(i))) {
                return i;
            }
        }
        return -1;
    }

    public static LevelRule levelRule(BrandAuthConfig config, IvrSession session) {
        return config.getLevelRules() != null
            ? config.getLevelRules().get(session.getTargetLevel()) : null;
    }

    public AuthenticateResponse switchToFallbackPath(IvrSession session,
                                                      BrandAuthConfig config,
                                                      LevelRule rule,
                                                      List<ProcessingEvent> procLog,
                                                      BiFunction<IvrSession, BrandAuthConfig, AuthenticateResponse> evaluator) {
        if (rule == null || rule.getPaths() == null) {
            return null;
        }
        Map<AuthLevel, Integer> pathIndexMap = session.getActivePathIndexByLevel();
        int currentPathIdx = resolveActivePath(session, config).index();
        int nextPathIdx = firstEligiblePath(rule, currentPathIdx + 1, config, session.getRiskProfile());
        if (nextPathIdx < 0) {
            return null;
        }
        TokenPath newPath = rule.getPaths().get(nextPathIdx);

        List<TokenType> alreadyValid = new ArrayList<>();
        for (TokenType t : newPath.getRequiredTokens()) {
            if (session.getValidatedTokens().contains(t)) {
                alreadyValid.add(t);
            }
        }
        addEntry(procLog, "WARN",
            "Switching to fallback: path" + nextPathIdx + " → " + newPath.getRequiredTokens());
        if (!alreadyValid.isEmpty()) {
            addEntry(procLog, "INFO",
                "Pre-validated tokens retained in new path: " + alreadyValid);
        }

        pathIndexMap.put(session.getTargetLevel(), nextPathIdx);
        session.getAttemptCounts().clear();
        sessionRepo.save(session);
        return evaluator.apply(session, config);
    }

    public AuthenticateResponse advanceToNextPathOrFail(IvrSession session, BrandAuthConfig config,
                                                        LevelRule rule, int currentPathIdx,
                                                        BiFunction<IvrSession, BrandAuthConfig, AuthenticateResponse> evaluator) {
        Map<AuthLevel, Integer> pathIndexMap = session.getActivePathIndexByLevel();
        int nextPathIdx = firstEligiblePath(rule, currentPathIdx + 1, config, session.getRiskProfile());

        if (nextPathIdx >= 0) {
            pathIndexMap.put(session.getTargetLevel(), nextPathIdx);
            session.getAttemptCounts().clear();
            sessionRepo.save(session);
            return evaluator.apply(session, config);
        }

        session.setStatus(SessionStatus.FAILED);
        sessionRepo.save(session);
        return failed(session, "Authentication failed. No available authentication methods for your account.");
    }

    public AuthenticateResponse handleRedirectToAgent(IvrSession session,
                                                       LevelRule rule,
                                                       List<ProcessingEvent> procLog) {
        addEntry(procLog, "FAIL", "Redirect to agent after " + rule.getLockoutSeconds() + " seconds");

        session.setStatus(SessionStatus.REDIRECT_TO_AGENT);
        session.setLockedUntil(Instant.now().plusSeconds(rule.getLockoutSeconds()));
        sessionRepo.save(session);
        log.warn("AUTH [{}] brand={} caller={} REDIRECT_TO_AGENT for {} seconds",
            session.getSessionId(), session.getBrandId(), session.getCallerId(),
            rule.getLockoutSeconds());
        return redirectToAgent(session, session.getLockedUntil(),
            "Authentication failed. All retry attempts exhausted. Redirecting to agent.");
    }

    private static void addEntry(List<ProcessingEvent> procLog, String level, String message) {
        procLog.add(ProcessingEvent.builder().level(level).message(message).build());
    }
}