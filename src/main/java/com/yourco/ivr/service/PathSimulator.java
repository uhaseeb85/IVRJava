package com.yourco.ivr.service;

import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.IvrSession;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.LevelRule;
import com.yourco.ivr.domain.config.RiskCondition;
import com.yourco.ivr.domain.config.TokenPath;
import com.yourco.ivr.engine.slot.TokenSlotResolver;
import com.yourco.ivr.risk.RiskSignals;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Runs one synthetic case per configured path. It uses no session repository or validators. */
@Service
@RequiredArgsConstructor
public class PathSimulator {

    private final TokenSlotResolver slots;

    public enum Outcome { REACHES_TARGET, BLOCKED_BY_RISK, CONFLICTING_CHECKS }

    @Value
    public static class Result {
        String brandId;
        AuthLevel targetLevel;
        List<PathResult> paths;
    }

    @Value
    public static class PathResult {
        int pathNumber;
        String description;
        Outcome outcome;
        Map<String, String> riskSignals;
        List<RiskCheck> checks;
        List<EarlierPath> earlierPaths;
        List<TokenOffer> prompts;
    }

    @Value
    public static class RiskCheck {
        RiskCondition condition;
        String actual;
        boolean matched;
    }

    @Value
    public static class EarlierPath {
        int pathNumber;
        String description;
        TokenType failedPrompt;
        int failedAttempts;
    }

    @Value
    public static class TokenOffer {
        TokenType token;
        List<TokenType> alternatives;
        int maxAttempts;
    }

    /** Null risk values generate an example per path. An explicit empty map tests missing signals. */
    public Result simulate(BrandAuthConfig brand, AuthLevel target, Map<String, String> supplied) {
        LevelRule level = target == null || brand.getLevelRules() == null ? null : brand.getLevelRules().get(target);
        if (level == null || level.getPaths().isEmpty()
                || (brand.isIdentificationOnly() && target != AuthLevel.NONE)) {
            throw new IllegalArgumentException("Choose a configured level with at least one authentication path.");
        }
        Map<String, String> shared = supplied == null ? null : RiskSignals.validateInput(brand, supplied);
        List<PathResult> results = new ArrayList<>();
        for (int position = 0; position < level.getPaths().size(); position++) {
            TokenPath path = level.getPaths().get(position);
            Optional<Map<String, String>> sample = shared == null ? sampleFor(brand, path) : Optional.of(shared);
            Map<String, String> values = sample.orElse(Collections.emptyMap());
            List<RiskCheck> checks = new ArrayList<>();
            for (RiskCondition condition : conditions(path)) {
                checks.add(new RiskCheck(condition, values.get(condition.getSignal()),
                    RiskSignals.matches(brand, condition, values)));
            }
            Outcome outcome = outcomeFor(brand, path, sample);
            List<EarlierPath> earlier = Collections.emptyList();
            List<TokenOffer> prompts = Collections.emptyList();
            if (outcome == Outcome.REACHES_TARGET) {
                earlier = earlierPaths(brand, level, target, position, values);
                prompts = successfulPrompts(brand, level, target, position, values);
            }
            results.add(new PathResult(position + 1, path.getDescription(), outcome, values, checks, earlier, prompts));
        }
        return new Result(brand.getBrandId(), target, results);
    }

    private static List<RiskCondition> conditions(TokenPath path) {
        return path.getRiskConditions() == null ? Collections.emptyList() : path.getRiskConditions();
    }

    private static Optional<Map<String, String>> sampleFor(BrandAuthConfig brand, TokenPath path) {
        Map<String, List<RiskCondition>> bySignal = new LinkedHashMap<>();
        for (RiskCondition check : conditions(path)) {
            bySignal.computeIfAbsent(check.getSignal(), key -> new ArrayList<>()).add(check);
        }
        Map<String, String> sample = new LinkedHashMap<>();
        for (Map.Entry<String, List<RiskCondition>> signal : bySignal.entrySet()) {
            String code = signal.getKey();
            List<RiskCondition> checks = signal.getValue();
            // An equality or inclusive bound in a satisfiable conjunction supplies a witness.
            Optional<String> candidate = checks.stream().map(RiskCondition::getValue).distinct()
                .filter(value -> checks.stream().allMatch(check ->
                    RiskSignals.matches(brand, check, Collections.singletonMap(code, value))))
                .findFirst();
            if (!candidate.isPresent()) return Optional.empty();
            sample.put(code, candidate.get());
        }
        return Optional.of(sample);
    }

    private static Outcome outcomeFor(BrandAuthConfig brand, TokenPath path, Optional<Map<String, String>> sample) {
        if (!sample.isPresent()) return Outcome.CONFLICTING_CHECKS;
        return RiskSignals.eligible(brand, path, sample.get()) ? Outcome.REACHES_TARGET : Outcome.BLOCKED_BY_RISK;
    }

    private List<EarlierPath> earlierPaths(BrandAuthConfig brand, LevelRule level, AuthLevel target,
                                           int before, Map<String, String> values) {
        List<EarlierPath> earlier = new ArrayList<>();
        IvrSession simulated = newSimulation(target, values);
        for (int position = 0; position < before; position++) {
            TokenPath path = level.getPaths().get(position);
            TokenType prompt = null;
            int attempts = 0;
            if (RiskSignals.eligible(brand, path, values)) {
                simulated.getActivePathIndexByLevel().put(target, position);
                prompt = TokenSlotResolver.findNextRequired(simulated.getValidatedTokens(), path);
                TokenType retrySlot = slots.findRequiredTokenForSlot(simulated, brand, prompt);
                attempts = Math.max(1, level.getMaxRetriesFor(retrySlot));
            }
            earlier.add(new EarlierPath(position + 1, path.getDescription(), prompt, attempts));
        }
        return earlier;
    }

    private List<TokenOffer> successfulPrompts(BrandAuthConfig brand, LevelRule level, AuthLevel target,
                                               int position, Map<String, String> values) {
        IvrSession simulated = newSimulation(target, values);
        simulated.getActivePathIndexByLevel().put(target, position);
        TokenPath path = level.getPaths().get(position);
        List<TokenOffer> prompts = new ArrayList<>();
        TokenType token = TokenSlotResolver.findNextRequired(simulated.getValidatedTokens(), path);
        while (token != null) {
            List<TokenType> accepted = slots.buildAcceptedTokens(simulated, path, token, token, ignored -> false);
            accepted.remove(token);
            prompts.add(new TokenOffer(token, accepted, level.getMaxRetriesFor(token)));
            simulated.getValidatedTokens().add(slots.resolveBackupToken(simulated, brand, token));
            token = TokenSlotResolver.findNextRequired(simulated.getValidatedTokens(), path);
        }
        return prompts;
    }

    private static IvrSession newSimulation(AuthLevel target, Map<String, String> values) {
        IvrSession simulation = new IvrSession();
        simulation.setTargetLevel(target);
        simulation.setRiskSignals(values);
        return simulation;
    }
}
