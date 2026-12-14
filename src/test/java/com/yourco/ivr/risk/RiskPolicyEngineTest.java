package com.yourco.ivr.risk;

import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.RiskProfile;
import com.yourco.ivr.domain.RiskSignalSource;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.LevelRule;
import com.yourco.ivr.domain.config.RiskCondition;
import com.yourco.ivr.domain.config.RiskConditionGroup;
import com.yourco.ivr.domain.config.RiskFactorDefinition;
import com.yourco.ivr.domain.config.RiskOperator;
import com.yourco.ivr.domain.config.RiskPolicyConfig;
import com.yourco.ivr.domain.config.RiskUnmetAction;
import com.yourco.ivr.domain.config.RiskValueType;
import com.yourco.ivr.domain.config.TokenPath;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link RiskPolicyEngine}: level eligibility, capping to the highest eligible
 * level, the achieved-level floor, and the {@link RiskUnmetAction#REDIRECT_TO_AGENT} policy.
 */
class RiskPolicyEngineTest {

    private final RiskPolicyEngine policy =
        new RiskPolicyEngine(new RiskEvaluationEngine(new RiskFactorCatalog()));

    private static RiskCondition condition(String factor, RiskOperator operator, String value) {
        RiskCondition condition = new RiskCondition();
        condition.setFactor(factor);
        condition.setOperator(operator);
        condition.setValue(value);
        return condition;
    }

    private static RiskProfile profile(String... codeValuePairs) {
        RiskProfile profile = new RiskProfile();
        for (int i = 0; i + 1 < codeValuePairs.length; i += 2) {
            profile.put(codeValuePairs[i], codeValuePairs[i + 1], RiskSignalSource.PROVIDER);
        }
        return profile;
    }

    private static LevelRule rule(TokenType... tokens) {
        TokenPath path = new TokenPath();
        path.setRequiredTokens(Arrays.asList(tokens));
        LevelRule rule = new LevelRule();
        rule.setPaths(Collections.singletonList(path));
        rule.setMaxRetriesPerToken(3);
        return rule;
    }

    private static LevelRule withRequirements(LevelRule rule, RiskCondition... conditions) {
        rule.setRiskRequirements(RiskConditionGroup.allOf(Arrays.asList(conditions)));
        return rule;
    }

    /** BASIC: no risk requirement. STANDARD: trust not RED. ELEVATED: GREEN + SLX ≥ 1 + device HIGH. */
    private static BrandAuthConfig config(RiskUnmetAction action) {
        RiskPolicyConfig risk = riskConfig(action);

        Map<AuthLevel, LevelRule> levels = new EnumMap<>(AuthLevel.class);
        levels.put(AuthLevel.BASIC, rule(TokenType.ACCOUNT_NUMBER));
        levels.put(AuthLevel.STANDARD, withRequirements(rule(TokenType.ACCOUNT_NUMBER, TokenType.PIN),
            condition("TRUST_ID", RiskOperator.NOT_EQUALS, "RED")));
        levels.put(AuthLevel.ELEVATED, withRequirements(rule(TokenType.ACCOUNT_NUMBER, TokenType.PIN, TokenType.OTP),
            condition("TRUST_ID", RiskOperator.EQUALS, "GREEN"),
            condition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "1"),
            condition("DEVICE_TRUST", RiskOperator.EQUALS, "HIGH")));

        BrandAuthConfig config = new BrandAuthConfig();
        config.setBrandId("POLICY_UNIT");
        config.setLevelRules(levels);
        config.setRisk(risk);
        return config;
    }

    private static RiskPolicyConfig riskConfig(RiskUnmetAction action) {
        RiskFactorDefinition device = new RiskFactorDefinition();
        device.setCode("DEVICE_TRUST");
        device.setValueType(RiskValueType.ENUMERATED);
        device.setAllowedValues(Arrays.asList("LOW", "HIGH"));

        RiskPolicyConfig risk = new RiskPolicyConfig();
        risk.setOnUnmetRequirement(action);
        risk.setFactors(Collections.singletonList(device));
        return risk;
    }

    private static LevelRule withPathConditions(LevelRule rule, RiskCondition... conditions) {
        rule.getPaths().get(0).setRiskConditions(
            RiskConditionGroup.allOf(Arrays.asList(conditions)));
        return rule;
    }

    @Test
    void eligibleLevelIsLeftUnchanged() {
        RiskDecision decision = policy.evaluate(config(RiskUnmetAction.CAP),
            profile("TRUST_ID", "GREEN", "SLX_SCORE", "5", "DEVICE_TRUST", "HIGH"),
            AuthLevel.ELEVATED, AuthLevel.NONE);

        assertThat(decision.isCapped()).isFalse();
        assertThat(decision.isBlocked()).isFalse();
        assertThat(decision.getEffectiveLevel()).isEqualTo(AuthLevel.ELEVATED);
    }

    @Test
    void unmetRequirementsCapToHighestEligibleLevel() {
        // ELEVATED fails only on device trust; STANDARD passes.
        RiskDecision decision = policy.evaluate(config(RiskUnmetAction.CAP),
            profile("TRUST_ID", "GREEN", "SLX_SCORE", "5", "DEVICE_TRUST", "LOW"),
            AuthLevel.ELEVATED, AuthLevel.NONE);

        assertThat(decision.isCapped()).isTrue();
        assertThat(decision.isBlocked()).isFalse();
        assertThat(decision.getRequestedLevel()).isEqualTo(AuthLevel.ELEVATED);
        assertThat(decision.getEffectiveLevel()).isEqualTo(AuthLevel.STANDARD);
        assertThat(decision.getUnmetRequirements())
            .anyMatch(m -> m.contains("DEVICE_TRUST EQUALS HIGH"));
    }

    @Test
    void capSkipsLevelsThatAlsoFail() {
        // RED trust fails both ELEVATED and STANDARD; only BASIC is left.
        RiskDecision decision = policy.evaluate(config(RiskUnmetAction.CAP),
            profile("TRUST_ID", "RED", "SLX_SCORE", "-4"),
            AuthLevel.ELEVATED, AuthLevel.NONE);

        assertThat(decision.isCapped()).isTrue();
        assertThat(decision.getEffectiveLevel()).isEqualTo(AuthLevel.BASIC);
    }

    @Test
    void capNeverGoesBelowAchievedLevel() {
        // Already at STANDARD; STANDARD now fails risk but BASIC (below the floor) is not eligible.
        RiskDecision decision = policy.evaluate(config(RiskUnmetAction.CAP),
            profile("TRUST_ID", "RED"),
            AuthLevel.STANDARD, AuthLevel.STANDARD);

        assertThat(decision.isBlocked()).isTrue();
        assertThat(decision.isCapped()).isFalse();
    }

    @Test
    void targetBelowAchievedLevelIsNotBlocked() {
        // Downgrades (e.g. a transfer asking for less than the caller already has) are not
        // step-ups and must not be blocked by risk requirements.
        RiskDecision decision = policy.evaluate(config(RiskUnmetAction.CAP),
            profile("TRUST_ID", "RED"),
            AuthLevel.STANDARD, AuthLevel.ELEVATED);

        assertThat(decision.isBlocked()).isFalse();
        assertThat(decision.isCapped()).isFalse();
        assertThat(decision.getEffectiveLevel()).isEqualTo(AuthLevel.STANDARD);
    }

    @Test
    void redirectActionBlocksInsteadOfCapping() {
        RiskDecision decision = policy.evaluate(config(RiskUnmetAction.REDIRECT_TO_AGENT),
            profile("TRUST_ID", "RED"),
            AuthLevel.STANDARD, AuthLevel.NONE);

        assertThat(decision.isBlocked()).isTrue();
        assertThat(decision.isCapped()).isFalse();
        assertThat(decision.getAction()).isEqualTo(RiskUnmetAction.REDIRECT_TO_AGENT);
    }

    @Test
    void levelWithoutRequirementsIsNeverCapped() {
        RiskDecision decision = policy.evaluate(config(RiskUnmetAction.CAP),
            profile(), AuthLevel.BASIC, AuthLevel.NONE);

        assertThat(decision.isCapped()).isFalse();
        assertThat(decision.isBlocked()).isFalse();
    }

    @Test
    void brandWithoutRiskPolicyIsUnaffected() {
        BrandAuthConfig plain = new BrandAuthConfig();
        plain.setBrandId("PLAIN");
        plain.setLevelRules(Collections.singletonMap(AuthLevel.STANDARD,
            rule(TokenType.ACCOUNT_NUMBER)));

        RiskDecision decision = policy.evaluate(plain, profile(), AuthLevel.STANDARD, AuthLevel.NONE);

        assertThat(decision.isCapped()).isFalse();
        assertThat(decision.isBlocked()).isFalse();
        assertThat(policy.hasRiskPolicy(plain)).isFalse();
    }

    @Test
    void nullProfileFailsClosedForRequirements() {
        RiskDecision decision = policy.evaluate(config(RiskUnmetAction.CAP), null,
            AuthLevel.STANDARD, AuthLevel.NONE);

        assertThat(decision.isCapped()).isTrue();
        assertThat(decision.getEffectiveLevel()).isEqualTo(AuthLevel.BASIC);
    }

    @Test
    void unmetActionDefaultsToCapWhenUnset() {
        BrandAuthConfig config = config(RiskUnmetAction.CAP);
        config.getRisk().setOnUnmetRequirement(null);

        assertThat(policy.unmetAction(config)).isEqualTo(RiskUnmetAction.CAP);
    }

    @Test
    void describeRequirementsRendersConfiguredConditions() {
        List<String> descriptions = policy.describeRequirements(config(RiskUnmetAction.CAP), AuthLevel.ELEVATED);

        assertThat(descriptions).containsExactly(
            "TRUST_ID EQUALS GREEN",
            "SLX_SCORE GREATER_OR_EQUAL 1",
            "DEVICE_TRUST EQUALS HIGH");
    }

    // ── Path-level risk conditions ───────────────────────────────────────────

    @Test
    void pathConditionsCanMakeALevelIneligible() {
        BrandAuthConfig config = config(RiskUnmetAction.CAP);
        withPathConditions(config.getLevelRules().get(AuthLevel.STANDARD),
            condition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "0"));

        // Level requirements pass for both profiles (TRUST_ID != RED); the path's SLX floor
        // decides eligibility.
        assertThat(policy.isLevelEligible(config,
            profile("TRUST_ID", "GREEN", "SLX_SCORE", "5"), AuthLevel.STANDARD)).isTrue();
        assertThat(policy.isLevelEligible(config,
            profile("TRUST_ID", "GREEN", "SLX_SCORE", "-4"), AuthLevel.STANDARD)).isFalse();
    }

    @Test
    void ineligiblePathCapsAndExplainsWhichPathFailed() {
        BrandAuthConfig config = config(RiskUnmetAction.CAP);
        withPathConditions(config.getLevelRules().get(AuthLevel.STANDARD),
            condition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "0"));

        RiskDecision decision = policy.evaluate(config,
            profile("TRUST_ID", "GREEN", "SLX_SCORE", "-4"),
            AuthLevel.STANDARD, AuthLevel.NONE);

        assertThat(decision.isCapped()).isTrue();
        assertThat(decision.getEffectiveLevel()).isEqualTo(AuthLevel.BASIC);
        assertThat(decision.getUnmetRequirements())
            .anyMatch(m -> m.contains("path 0: SLX_SCORE GREATER_OR_EQUAL 0"));
    }

    @Test
    void noEligiblePathWithNoLowerLevelBlocks() {
        LevelRule standard = withPathConditions(rule(TokenType.ACCOUNT_NUMBER),
            condition("TRUST_ID", RiskOperator.EQUALS, "RED"));
        Map<AuthLevel, LevelRule> levels = new EnumMap<>(AuthLevel.class);
        levels.put(AuthLevel.STANDARD, standard);

        BrandAuthConfig config = new BrandAuthConfig();
        config.setBrandId("PATH_ONLY");
        config.setLevelRules(levels);
        config.setRisk(riskConfig(RiskUnmetAction.CAP));

        RiskDecision decision = policy.evaluate(config, profile("TRUST_ID", "GREEN"),
            AuthLevel.STANDARD, AuthLevel.NONE);

        assertThat(decision.isBlocked()).isTrue();
        assertThat(decision.getUnmetRequirements())
            .anyMatch(m -> m.contains("path 0: TRUST_ID EQUALS RED"));
    }

    @Test
    void redirectPolicyBlocksOnPathConditions() {
        BrandAuthConfig config = config(RiskUnmetAction.REDIRECT_TO_AGENT);
        withPathConditions(config.getLevelRules().get(AuthLevel.STANDARD),
            condition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "0"));

        RiskDecision decision = policy.evaluate(config,
            profile("TRUST_ID", "GREEN", "SLX_SCORE", "-4"),
            AuthLevel.STANDARD, AuthLevel.NONE);

        assertThat(decision.isBlocked()).isTrue();
        assertThat(decision.getAction()).isEqualTo(RiskUnmetAction.REDIRECT_TO_AGENT);
    }

    @Test
    void hasRiskPolicyDetectsPathConditions() {
        BrandAuthConfig config = config(RiskUnmetAction.CAP);
        // Strip level requirements so only the path condition remains.
        config.getLevelRules().get(AuthLevel.STANDARD).setRiskRequirements(null);
        withPathConditions(config.getLevelRules().get(AuthLevel.STANDARD),
            condition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "0"));
        config.getLevelRules().get(AuthLevel.ELEVATED).setRiskRequirements(null);

        assertThat(policy.hasRiskPolicy(config)).isTrue();
    }

    @Test
    void pathsWithoutConditionsRemainEligible() {
        assertThat(policy.isLevelEligible(config(RiskUnmetAction.CAP),
            profile("TRUST_ID", "GREEN"), AuthLevel.BASIC)).isTrue();
    }
}
