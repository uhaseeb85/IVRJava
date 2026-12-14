package com.yourco.ivr.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.LevelCondition;
import com.yourco.ivr.domain.config.LevelConditionType;
import com.yourco.ivr.domain.config.LevelDeterminationConfig;
import com.yourco.ivr.domain.config.LevelRule;
import com.yourco.ivr.domain.config.LevelSelectionRule;
import com.yourco.ivr.domain.config.RiskCondition;
import com.yourco.ivr.domain.config.RiskConditionGroup;
import com.yourco.ivr.domain.config.RiskFactorDefinition;
import com.yourco.ivr.domain.config.RiskOperator;
import com.yourco.ivr.domain.config.RiskPolicyConfig;
import com.yourco.ivr.domain.config.RiskValueType;
import com.yourco.ivr.domain.config.RiskWaiver;
import com.yourco.ivr.domain.config.TokenPath;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.registry.BrandRulesRegistry;
import com.yourco.ivr.risk.RiskFactorCatalog;
import com.yourco.ivr.validator.ValidationResult;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link BrandService#validate(BrandAuthConfig)} focusing on the
 * {@code levelDetermination} section: rule/default levels must exist in {@code levelRules},
 * conditions must declare a supported type, and {@code PARTY_ATTRIBUTE} conditions must
 * declare a key.
 */
class BrandServiceValidationTest {

    private final BrandService brandService =
        new BrandService(new BrandRulesRegistry(), new ObjectMapper(), "./config/brands",
            new RiskFactorCatalog());

    /** Minimal valid brand config with BASIC + STANDARD level rules. */
    private static BrandAuthConfig validBaseConfig() {
        BrandAuthConfig config = new BrandAuthConfig();
        config.setBrandId("VALIDATION_TEST");
        config.setLevelRules(levelRules(AuthLevel.BASIC, AuthLevel.STANDARD));
        return config;
    }

    private static Map<AuthLevel, LevelRule> levelRules(AuthLevel... levels) {
        Map<AuthLevel, LevelRule> rules = new LinkedHashMap<>();
        for (AuthLevel level : levels) {
            TokenPath path = new TokenPath();
            path.setRequiredTokens(Collections.singletonList(
                level == AuthLevel.BASIC
                    ? com.yourco.ivr.domain.TokenType.ACCOUNT_NUMBER
                    : com.yourco.ivr.domain.TokenType.PIN));
            LevelRule rule = new LevelRule();
            rule.setPaths(Collections.singletonList(path));
            rule.setMaxRetriesPerToken(3);
            rules.put(level, rule);
        }
        return rules;
    }

    private static LevelCondition attrCondition(String key, String value) {
        LevelCondition condition = new LevelCondition();
        condition.setType(LevelConditionType.PARTY_ATTRIBUTE);
        condition.setKey(key);
        condition.setValue(value);
        return condition;
    }

    private static LevelSelectionRule rule(AuthLevel level, LevelCondition... conditions) {
        LevelSelectionRule rule = new LevelSelectionRule();
        rule.setLevel(level);
        rule.setConditions(conditions.length == 0 ? Collections.emptyList() : Arrays.asList(conditions));
        return rule;
    }

    @Test
    void validLevelDeterminationIsAccepted() {
        LevelDeterminationConfig det = new LevelDeterminationConfig();
        det.setRules(Collections.singletonList(rule(AuthLevel.STANDARD, attrCondition("segment", "PREMIUM"))));
        det.setDefaultLevel(AuthLevel.BASIC);

        BrandAuthConfig config = validBaseConfig();
        config.setLevelDetermination(det);

        ValidationResult result = brandService.validate(config);
        assertTrue(result.isValid(), result.getMessage());
    }

    @Test
    void ruleWithEmptyConditionsAndDefaultLevelOnlyIsAccepted() {
        LevelDeterminationConfig det = new LevelDeterminationConfig();
        det.setRules(Collections.singletonList(rule(AuthLevel.STANDARD))); // empty conditions = always match
        det.setDefaultLevel(AuthLevel.BASIC);

        BrandAuthConfig config = validBaseConfig();
        config.setLevelDetermination(det);

        ValidationResult result = brandService.validate(config);
        assertTrue(result.isValid(), result.getMessage());
    }

    @Test
    void sectionWithNoRulesAndNoDefaultLevelIsRejected() {
        LevelDeterminationConfig det = new LevelDeterminationConfig();
        det.setRules(Collections.emptyList());
        det.setDefaultLevel(null);

        BrandAuthConfig config = validBaseConfig();
        config.setLevelDetermination(det);

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void rulesWithoutDefaultLevelAreRejected() {
        // A rules-only section can 500 at runtime when no rule matches (the session would
        // be left at NONE with no NONE rule) — a defaultLevel must always be present.
        LevelDeterminationConfig det = new LevelDeterminationConfig();
        det.setRules(Collections.singletonList(rule(AuthLevel.STANDARD, attrCondition("segment", "PREMIUM"))));
        det.setDefaultLevel(null);

        BrandAuthConfig config = validBaseConfig();
        config.setLevelDetermination(det);

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void attributeConditionWithoutValueIsRejected() {
        // A PARTY_ATTRIBUTE condition without a value silently matches every party that
        // lacks the attribute — an unintended catch-all — so it must be rejected.
        LevelCondition condition = new LevelCondition();
        condition.setType(LevelConditionType.PARTY_ATTRIBUTE);
        condition.setKey("segment");

        LevelDeterminationConfig det = new LevelDeterminationConfig();
        det.setRules(Collections.singletonList(rule(AuthLevel.STANDARD, condition)));
        det.setDefaultLevel(AuthLevel.BASIC);

        BrandAuthConfig config = validBaseConfig();
        config.setLevelDetermination(det);

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void nonMonotonicLevelRulesAreRejected() {
        // A higher level must add at least one token not required by lower levels,
        // otherwise escalation to it would be a free privilege promotion.
        BrandAuthConfig config = validBaseConfig();
        config.setLevelRules(levelRules(AuthLevel.BASIC, AuthLevel.STANDARD));
        // Force STANDARD to reuse BASIC's token set:
        config.getLevelRules().get(AuthLevel.STANDARD).getPaths().get(0)
            .setRequiredTokens(Collections.singletonList(com.yourco.ivr.domain.TokenType.ACCOUNT_NUMBER));

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void ruleLevelNotDefinedInLevelRulesIsRejected() {
        LevelDeterminationConfig det = new LevelDeterminationConfig();
        det.setRules(Collections.singletonList(rule(AuthLevel.ELEVATED, attrCondition("segment", "PREMIUM"))));
        det.setDefaultLevel(AuthLevel.BASIC);

        BrandAuthConfig config = validBaseConfig();
        config.setLevelDetermination(det);

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void defaultLevelNotDefinedInLevelRulesIsRejected() {
        LevelDeterminationConfig det = new LevelDeterminationConfig();
        det.setRules(Collections.singletonList(rule(AuthLevel.STANDARD)));
        det.setDefaultLevel(AuthLevel.ELEVATED);

        BrandAuthConfig config = validBaseConfig();
        config.setLevelDetermination(det);

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void attributeConditionWithoutKeyIsRejected() {
        LevelDeterminationConfig det = new LevelDeterminationConfig();
        det.setRules(Collections.singletonList(rule(AuthLevel.STANDARD, attrCondition(null, "PREMIUM"))));
        det.setDefaultLevel(AuthLevel.BASIC);

        BrandAuthConfig config = validBaseConfig();
        config.setLevelDetermination(det);

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void conditionWithoutTypeIsRejected() {
        LevelCondition condition = new LevelCondition();
        condition.setKey("segment");
        condition.setValue("PREMIUM");

        LevelDeterminationConfig det = new LevelDeterminationConfig();
        det.setRules(Collections.singletonList(rule(AuthLevel.STANDARD, condition)));
        det.setDefaultLevel(AuthLevel.BASIC);

        BrandAuthConfig config = validBaseConfig();
        config.setLevelDetermination(det);

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void legacyConfigWithoutLevelDeterminationStillValidates() {
        assertTrue(brandService.validate(validBaseConfig()).isValid());
    }

    // ── Risk policy validation ───────────────────────────────────────────────

    private static RiskCondition riskCondition(String factor, RiskOperator operator, String value) {
        RiskCondition condition = new RiskCondition();
        condition.setFactor(factor);
        condition.setOperator(operator);
        condition.setValue(value);
        return condition;
    }

    private static RiskFactorDefinition factorDefinition(String code, RiskValueType type,
                                                         List<String> allowed, String defaultValue) {
        RiskFactorDefinition def = new RiskFactorDefinition();
        def.setCode(code);
        def.setValueType(type);
        def.setAllowedValues(allowed);
        def.setDefaultValue(defaultValue);
        return def;
    }

    private static BrandAuthConfig configWithRisk(RiskPolicyConfig risk) {
        BrandAuthConfig config = validBaseConfig();
        config.setRisk(risk);
        return config;
    }

    @Test
    void builtInRiskRequirementIsAccepted() {
        BrandAuthConfig config = validBaseConfig();
        config.getLevelRules().get(AuthLevel.STANDARD)
            .setRiskRequirements(RiskConditionGroup.allOf(Collections.singletonList(
                riskCondition("TRUST_ID", RiskOperator.EQUALS, "GREEN"))));

        ValidationResult result = brandService.validate(config);
        assertTrue(result.isValid(), result.getMessage());
    }

    @Test
    void unknownRiskFactorIsRejected() {
        BrandAuthConfig config = validBaseConfig();
        config.getLevelRules().get(AuthLevel.STANDARD)
            .setRiskRequirements(RiskConditionGroup.allOf(Collections.singletonList(
                riskCondition("NOT_DECLARED", RiskOperator.EQUALS, "TRUE"))));

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void enumeratedValueOutsideDomainIsRejected() {
        BrandAuthConfig config = validBaseConfig();
        config.getLevelRules().get(AuthLevel.STANDARD)
            .setRiskRequirements(RiskConditionGroup.allOf(Collections.singletonList(
                riskCondition("TRUST_ID", RiskOperator.EQUALS, "PURPLE"))));

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void numericOperatorOnEnumeratedFactorIsRejected() {
        BrandAuthConfig config = validBaseConfig();
        config.getLevelRules().get(AuthLevel.STANDARD)
            .setRiskRequirements(RiskConditionGroup.allOf(Collections.singletonList(
                riskCondition("TRUST_ID", RiskOperator.GREATER_THAN, "1"))));

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void numericConditionOutsideFactorRangeIsRejected() {
        BrandAuthConfig config = validBaseConfig();
        config.getLevelRules().get(AuthLevel.STANDARD)
            .setRiskRequirements(RiskConditionGroup.allOf(Collections.singletonList(
                riskCondition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "9"))));

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void declaredCustomFactorIsAcceptedAndUsable() {
        RiskPolicyConfig risk = new RiskPolicyConfig();
        risk.setFactors(Collections.singletonList(factorDefinition("DEVICE_TRUST",
            RiskValueType.ENUMERATED, Arrays.asList("LOW", "HIGH"), "LOW")));
        BrandAuthConfig config = configWithRisk(risk);
        config.getLevelRules().get(AuthLevel.STANDARD)
            .setRiskRequirements(RiskConditionGroup.allOf(Collections.singletonList(
                riskCondition("DEVICE_TRUST", RiskOperator.EQUALS, "HIGH"))));

        ValidationResult result = brandService.validate(config);
        assertTrue(result.isValid(), result.getMessage());
    }

    @Test
    void customFactorCollidingWithBuiltInIsRejected() {
        RiskPolicyConfig risk = new RiskPolicyConfig();
        risk.setFactors(Collections.singletonList(factorDefinition("trust_id",
            RiskValueType.ENUMERATED, Arrays.asList("RED", "GREEN"), "RED")));

        assertFalse(brandService.validate(configWithRisk(risk)).isValid());
    }

    @Test
    void customFactorWithoutValueTypeIsRejected() {
        RiskPolicyConfig risk = new RiskPolicyConfig();
        risk.setFactors(Collections.singletonList(
            factorDefinition("DEVICE_TRUST", null, Arrays.asList("LOW", "HIGH"), null)));

        assertFalse(brandService.validate(configWithRisk(risk)).isValid());
    }

    @Test
    void customFactorDefaultOutsideDomainIsRejected() {
        RiskPolicyConfig risk = new RiskPolicyConfig();
        risk.setFactors(Collections.singletonList(factorDefinition("DEVICE_TRUST",
            RiskValueType.ENUMERATED, Arrays.asList("LOW", "HIGH"), "MEDIUM")));

        assertFalse(brandService.validate(configWithRisk(risk)).isValid());
    }

    @Test
    void waiverForTokenNotRequiredByPathIsRejected() {
        BrandAuthConfig config = validBaseConfig();
        TokenPath path = config.getLevelRules().get(AuthLevel.STANDARD).getPaths().get(0); // requires PIN
        RiskWaiver waiver = new RiskWaiver();
        waiver.setWaivedTokens(Collections.singletonList(TokenType.ACCOUNT_NUMBER));
        path.setRiskWaivers(Collections.singletonList(waiver));

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void validWaiverIsAccepted() {
        BrandAuthConfig config = validBaseConfig();
        TokenPath path = config.getLevelRules().get(AuthLevel.STANDARD).getPaths().get(0); // requires PIN
        RiskWaiver waiver = new RiskWaiver();
        waiver.setWaivedTokens(Collections.singletonList(TokenType.PIN));
        waiver.setWhen(RiskConditionGroup.allOf(Collections.singletonList(
            riskCondition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "3"))));
        path.setRiskWaivers(Collections.singletonList(waiver));

        ValidationResult result = brandService.validate(config);
        assertTrue(result.isValid(), result.getMessage());
    }

    @Test
    void riskConditionInLevelDeterminationIsValidated() {
        LevelDeterminationConfig det = new LevelDeterminationConfig();
        LevelSelectionRule selection = rule(AuthLevel.STANDARD, attrCondition("segment", "PREMIUM"));
        selection.setRiskConditions(Collections.singletonList(
            riskCondition("TRUST_ID", RiskOperator.EQUALS, "BLUE")));
        det.setRules(Collections.singletonList(selection));
        det.setDefaultLevel(AuthLevel.BASIC);

        BrandAuthConfig config = validBaseConfig();
        config.setLevelDetermination(det);

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void validPathRiskConditionsAreAccepted() {
        BrandAuthConfig config = validBaseConfig();
        config.getLevelRules().get(AuthLevel.BASIC).getPaths().get(0)
            .setRiskConditions(RiskConditionGroup.allOf(Collections.singletonList(
                riskCondition("TRUST_ID", RiskOperator.EQUALS, "GREEN"))));

        ValidationResult result = brandService.validate(config);
        assertTrue(result.isValid(), result.getMessage());
    }

    @Test
    void pathRiskConditionWithUnknownFactorIsRejected() {
        BrandAuthConfig config = validBaseConfig();
        config.getLevelRules().get(AuthLevel.BASIC).getPaths().get(0)
            .setRiskConditions(RiskConditionGroup.allOf(Collections.singletonList(
                riskCondition("NOT_DECLARED", RiskOperator.EQUALS, "TRUE"))));

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void pathRiskConditionWithNumericOperatorOnEnumIsRejected() {
        BrandAuthConfig config = validBaseConfig();
        config.getLevelRules().get(AuthLevel.BASIC).getPaths().get(0)
            .setRiskConditions(RiskConditionGroup.allOf(Collections.singletonList(
                riskCondition("TRUST_ID", RiskOperator.GREATER_THAN, "1"))));

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void nestedAnyGroupWithValidConditionsIsAccepted() {
        RiskConditionGroup any = RiskConditionGroup.anyOf(Collections.singletonList(
            riskCondition("TRUST_ID", RiskOperator.EQUALS, "GREEN")));
        any.setGroups(Collections.singletonList(RiskConditionGroup.allOf(Arrays.asList(
            riskCondition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "3"),
            riskCondition("ANI_MATCH", RiskOperator.EQUALS, "MATCH")))));

        BrandAuthConfig config = validBaseConfig();
        config.getLevelRules().get(AuthLevel.STANDARD).setRiskRequirements(any);

        ValidationResult result = brandService.validate(config);
        assertTrue(result.isValid(), result.getMessage());
    }

    @Test
    void emptyAnyGroupIsRejected() {
        RiskConditionGroup emptyAny = new RiskConditionGroup();
        emptyAny.setMatch(com.yourco.ivr.domain.config.ConditionMatch.ANY);

        BrandAuthConfig config = validBaseConfig();
        config.getLevelRules().get(AuthLevel.STANDARD).setRiskRequirements(emptyAny);

        ValidationResult result = brandService.validate(config);
        assertFalse(result.isValid());
        assertTrue(result.getMessage().contains("(ANY) must define at least one condition or group"));
    }

    @Test
    void invalidConditionInsideNestedGroupIsRejectedWithItsPath() {
        RiskConditionGroup any = RiskConditionGroup.anyOf(Collections.singletonList(
            riskCondition("TRUST_ID", RiskOperator.EQUALS, "PURPLE")));

        BrandAuthConfig config = validBaseConfig();
        config.getLevelRules().get(AuthLevel.STANDARD).setRiskRequirements(any);

        ValidationResult result = brandService.validate(config);
        assertFalse(result.isValid());
        assertTrue(result.getMessage().contains("riskRequirements[0]"), result.getMessage());
    }

    @Test
    void backupForATokenThatIsNotRequiredIsRejected() {
        BrandAuthConfig config = validBaseConfig();
        config.getLevelRules().get(AuthLevel.STANDARD).getPaths().get(0)
            .setBackupTokens(Collections.singletonMap(TokenType.OTP,
                Collections.singletonList(TokenType.SSN_LAST4)));

        ValidationResult result = brandService.validate(config);
        assertFalse(result.isValid());
        assertTrue(result.getMessage().contains("not one of its required tokens"), result.getMessage());
    }

    @Test
    void backupThatDuplicatesARequiredTokenIsRejected() {
        BrandAuthConfig config = validBaseConfig();
        TokenPath path = config.getLevelRules().get(AuthLevel.STANDARD).getPaths().get(0);
        path.setRequiredTokens(Arrays.asList(TokenType.PIN, TokenType.OTP));
        path.setBackupTokens(Collections.singletonMap(TokenType.PIN,
            Collections.singletonList(TokenType.OTP)));

        assertFalse(brandService.validate(config).isValid());
    }

    @Test
    void aBackupForARequiredTokenWithADistinctAlternativeIsAccepted() {
        BrandAuthConfig config = validBaseConfig();
        config.getLevelRules().get(AuthLevel.STANDARD).getPaths().get(0)
            .setBackupTokens(Collections.singletonMap(TokenType.PIN,
                Collections.singletonList(TokenType.SSN_LAST4)));

        ValidationResult result = brandService.validate(config);
        assertTrue(result.isValid(), result.getMessage());
    }
}
