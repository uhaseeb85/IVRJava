package com.yourco.ivr.risk;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yourco.ivr.domain.RiskProfile;
import com.yourco.ivr.domain.RiskSignalSource;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.ConditionMatch;
import com.yourco.ivr.domain.config.RiskCondition;
import com.yourco.ivr.domain.config.RiskConditionGroup;
import com.yourco.ivr.domain.config.RiskFactorDefinition;
import com.yourco.ivr.domain.config.RiskOperator;
import com.yourco.ivr.domain.config.RiskPolicyConfig;
import com.yourco.ivr.domain.config.RiskValueType;
import com.yourco.ivr.domain.config.RiskWaiver;
import com.yourco.ivr.domain.config.TokenPath;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link RiskEvaluationEngine}: comparison semantics for the three built-in
 * factors and a brand-declared factor, fail-closed behaviour for missing signals, and
 * risk-waiver resolution.
 */
class RiskEvaluationEngineTest {

    private final RiskFactorCatalog catalog = new RiskFactorCatalog();
    private final RiskEvaluationEngine engine = new RiskEvaluationEngine(catalog);

    /** Brand carrying one custom factor; built-ins are always available. */
    private static final BrandAuthConfig CONFIG = configWithDeviceTrust();

    private static BrandAuthConfig configWithDeviceTrust() {
        RiskFactorDefinition device = new RiskFactorDefinition();
        device.setCode("DEVICE_TRUST");
        device.setValueType(RiskValueType.ENUMERATED);
        device.setAllowedValues(Arrays.asList("LOW", "HIGH"));

        RiskPolicyConfig risk = new RiskPolicyConfig();
        risk.setFactors(Collections.singletonList(device));

        BrandAuthConfig config = new BrandAuthConfig();
        config.setBrandId("RISK_UNIT");
        config.setRisk(risk);
        return config;
    }

    private static RiskProfile profile(String... codeValuePairs) {
        RiskProfile profile = new RiskProfile();
        for (int i = 0; i + 1 < codeValuePairs.length; i += 2) {
            profile.put(codeValuePairs[i], codeValuePairs[i + 1], RiskSignalSource.PROVIDER);
        }
        return profile;
    }

    private static RiskCondition condition(String factor, RiskOperator operator, String value) {
        RiskCondition condition = new RiskCondition();
        condition.setFactor(factor);
        condition.setOperator(operator);
        condition.setValue(value);
        return condition;
    }

    private static RiskCondition setCondition(String factor, RiskOperator operator, String... values) {
        RiskCondition condition = new RiskCondition();
        condition.setFactor(factor);
        condition.setOperator(operator);
        condition.setValues(Arrays.asList(values));
        return condition;
    }

    // ── Enumerated factors ───────────────────────────────────────────────────

    @Test
    void enumeratedEqualsIsCaseInsensitive() {
        assertThat(engine.matches(CONFIG,
            condition("TRUST_ID", RiskOperator.EQUALS, "green"),
            profile("TRUST_ID", "GREEN"))).isTrue();
    }

    @Test
    void enumeratedNotEqualsHoldsWhenValueDiffers() {
        assertThat(engine.matches(CONFIG,
            condition("TRUST_ID", RiskOperator.NOT_EQUALS, "RED"),
            profile("TRUST_ID", "GREEN"))).isTrue();
    }

    @Test
    void inMatchesAnyListedValue() {
        assertThat(engine.matches(CONFIG,
            setCondition("ANI_MATCH", RiskOperator.IN, "MATCH", "PARTIAL"),
            profile("ANI_MATCH", "PARTIAL"))).isTrue();
        assertThat(engine.matches(CONFIG,
            setCondition("ANI_MATCH", RiskOperator.IN, "MATCH", "PARTIAL"),
            profile("ANI_MATCH", "NO_MATCH"))).isFalse();
    }

    @Test
    void notInHoldsWhenValueIsNotListed() {
        assertThat(engine.matches(CONFIG,
            setCondition("TRUST_ID", RiskOperator.NOT_IN, "RED"),
            profile("TRUST_ID", "GREEN"))).isTrue();
    }

    // ── Numeric factors ──────────────────────────────────────────────────────

    @Test
    void numericComparisonIsValueBased() {
        assertThat(engine.matches(CONFIG,
            condition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "5"),
            profile("SLX_SCORE", "5.0"))).isTrue();
        assertThat(engine.matches(CONFIG,
            condition("SLX_SCORE", RiskOperator.LESS_THAN, "0"),
            profile("SLX_SCORE", "-1"))).isTrue();
    }

    @Test
    void numericEqualsTreatsDifferentScalesAsEqual() {
        assertThat(engine.matches(CONFIG,
            condition("SLX_SCORE", RiskOperator.EQUALS, "0"),
            profile("SLX_SCORE", "0.00"))).isTrue();
    }

    @Test
    void orderingOnEnumeratedFactorNeverMatches() {
        assertThat(engine.matches(CONFIG,
            condition("TRUST_ID", RiskOperator.GREATER_THAN, "1"),
            profile("TRUST_ID", "GREEN"))).isFalse();
    }

    // ── Fail-closed behaviour ────────────────────────────────────────────────

    @Test
    void absentFactorFailsEveryOperator() {
        RiskProfile empty = profile();
        assertThat(engine.matches(CONFIG, condition("TRUST_ID", RiskOperator.EQUALS, "RED"), empty)).isFalse();
        assertThat(engine.matches(CONFIG, condition("TRUST_ID", RiskOperator.NOT_EQUALS, "RED"), empty)).isFalse();
        assertThat(engine.matches(CONFIG, setCondition("TRUST_ID", RiskOperator.IN, "RED", "GREEN"), empty)).isFalse();
        assertThat(engine.matches(CONFIG, setCondition("TRUST_ID", RiskOperator.NOT_IN, "RED"), empty)).isFalse();
    }

    @Test
    void malformedConditionNeverMatches() {
        assertThat(engine.matches(CONFIG, null, profile("TRUST_ID", "GREEN"))).isFalse();

        RiskCondition noOperator = condition("TRUST_ID", null, "GREEN");
        assertThat(engine.matches(CONFIG, noOperator, profile("TRUST_ID", "GREEN"))).isFalse();
    }

    @Test
    void malformedNegatedConditionStaysFailClosed() {
        // NOT_EQUALS/NOT_IN without an expected value must not become a free pass.
        assertThat(engine.matches(CONFIG,
            condition("TRUST_ID", RiskOperator.NOT_EQUALS, null),
            profile("TRUST_ID", "GREEN"))).isFalse();

        RiskCondition emptyNotIn = setCondition("TRUST_ID", RiskOperator.NOT_IN);
        assertThat(engine.matches(CONFIG, emptyNotIn, profile("TRUST_ID", "GREEN"))).isFalse();
    }

    // ── Requirement aggregation ──────────────────────────────────────────────

    @Test
    void unmetRequirementsListsOnlyFailingConditions() {
        List<RiskCondition> requirements = Arrays.asList(
            condition("TRUST_ID", RiskOperator.EQUALS, "GREEN"),
            condition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "3"),
            condition("DEVICE_TRUST", RiskOperator.EQUALS, "HIGH"));

        List<String> unmet = engine.unmetRequirements(CONFIG, requirements, profile("TRUST_ID", "GREEN"));

        assertThat(unmet).hasSize(2);
        assertThat(unmet).anyMatch(m -> m.contains("SLX_SCORE GREATER_OR_EQUAL 3"));
        assertThat(unmet).anyMatch(m -> m.contains("DEVICE_TRUST EQUALS HIGH"));
        assertThat(engine.allMatch(CONFIG, requirements, profile("TRUST_ID", "GREEN"))).isFalse();
    }

    @Test
    void emptyRequirementsAlwaysPass() {
        assertThat(engine.allMatch(CONFIG, null, profile())).isTrue();
        assertThat(engine.allMatch(CONFIG, Collections.emptyList(), profile())).isTrue();
    }

    @Test
    void customFactorIsEvaluatedAgainstDeclaredDomain() {
        assertThat(engine.matches(CONFIG,
            condition("DEVICE_TRUST", RiskOperator.EQUALS, "high"),
            profile("DEVICE_TRUST", "HIGH"))).isTrue();
    }

    // ── Waivers ──────────────────────────────────────────────────────────────

    private static TokenPath pathWithWaiver(List<RiskCondition> when, TokenType... waived) {
        TokenPath path = new TokenPath();
        path.setRequiredTokens(Arrays.asList(TokenType.ACCOUNT_NUMBER, TokenType.PIN));

        RiskWaiver waiver = new RiskWaiver();
        waiver.setWhen(when == null ? null : RiskConditionGroup.allOf(when));
        waiver.setWaivedTokens(Arrays.asList(waived));
        path.setRiskWaivers(Collections.singletonList(waiver));
        return path;
    }

    @Test
    void waiverRemovesTokenWhenConditionsHold() {
        TokenPath path = pathWithWaiver(Arrays.asList(
            condition("TRUST_ID", RiskOperator.EQUALS, "GREEN"),
            condition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "3")), TokenType.PIN);

        List<TokenType> effective = engine.effectiveRequiredTokens(CONFIG,
            profile("TRUST_ID", "GREEN", "SLX_SCORE", "5"), path);

        assertThat(effective).containsExactly(TokenType.ACCOUNT_NUMBER);
    }

    @Test
    void waiverDoesNotApplyWhenConditionsFail() {
        TokenPath path = pathWithWaiver(Arrays.asList(
            condition("TRUST_ID", RiskOperator.EQUALS, "GREEN"),
            condition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "3")), TokenType.PIN);

        List<TokenType> effective = engine.effectiveRequiredTokens(CONFIG,
            profile("TRUST_ID", "GREEN", "SLX_SCORE", "0"), path);

        assertThat(effective).containsExactlyInAnyOrder(TokenType.ACCOUNT_NUMBER, TokenType.PIN);
    }

    @Test
    void unconditionalWaiverAlwaysApplies() {
        TokenPath path = pathWithWaiver(null, TokenType.ACCOUNT_NUMBER, TokenType.PIN);

        List<TokenType> effective = engine.effectiveRequiredTokens(CONFIG, profile(), path);

        assertThat(effective).isEmpty();
    }

    @Test
    void waivedTokensReportsOnlyFiringWaivers() {
        TokenPath path = pathWithWaiver(Arrays.asList(
            condition("TRUST_ID", RiskOperator.EQUALS, "GREEN")), TokenType.PIN);

        assertThat(engine.waivedTokens(CONFIG, profile("TRUST_ID", "GREEN"), path))
            .containsExactly(TokenType.PIN);
        assertThat(engine.waivedTokens(CONFIG, profile("TRUST_ID", "RED"), path)).isEmpty();
    }

    // ── Path eligibility ─────────────────────────────────────────────────────

    private static TokenPath pathWithConditions(List<RiskCondition> conditions) {
        TokenPath path = new TokenPath();
        path.setRequiredTokens(Collections.singletonList(TokenType.ACCOUNT_NUMBER));
        path.setRiskConditions(conditions == null ? null : RiskConditionGroup.allOf(conditions));
        return path;
    }

    @Test
    void pathWithoutConditionsIsAlwaysEligible() {
        assertThat(engine.isPathEligible(CONFIG, profile(), pathWithConditions(null))).isTrue();
        assertThat(engine.isPathEligible(CONFIG, profile(),
            pathWithConditions(Collections.emptyList()))).isTrue();
    }

    @Test
    void pathIsEligibleOnlyWhenAllConditionsHold() {
        TokenPath path = pathWithConditions(Arrays.asList(
            condition("TRUST_ID", RiskOperator.EQUALS, "GREEN"),
            condition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "3")));

        assertThat(engine.isPathEligible(CONFIG,
            profile("TRUST_ID", "GREEN", "SLX_SCORE", "5"), path)).isTrue();
        assertThat(engine.isPathEligible(CONFIG,
            profile("TRUST_ID", "GREEN", "SLX_SCORE", "0"), path)).isFalse();
        assertThat(engine.isPathEligible(CONFIG, profile(), path)).isFalse();
    }

    @Test
    void nullPathIsNotEligible() {
        assertThat(engine.isPathEligible(CONFIG, profile(), null)).isFalse();
    }

    // ── AND / OR groups ──────────────────────────────────────────────────────

    private static RiskConditionGroup anyOf(RiskCondition... conditions) {
        return RiskConditionGroup.anyOf(Arrays.asList(conditions));
    }

    @Test
    void anyGroupPassesWhenOneAlternativeHolds() {
        RiskConditionGroup group = anyOf(
            condition("TRUST_ID", RiskOperator.EQUALS, "GREEN"),
            condition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "3"));

        assertThat(engine.matchesGroup(CONFIG, group,
            profile("TRUST_ID", "RED", "SLX_SCORE", "4"))).isTrue();
        assertThat(engine.matchesGroup(CONFIG, group,
            profile("TRUST_ID", "RED", "SLX_SCORE", "1"))).isFalse();
    }

    @Test
    void failedAnyGroupDescribesEveryAlternative() {
        RiskConditionGroup group = anyOf(
            condition("TRUST_ID", RiskOperator.EQUALS, "GREEN"),
            condition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "3"));

        assertThat(engine.unmetConditions(CONFIG, group, profile("TRUST_ID", "RED", "SLX_SCORE", "1")))
            .singleElement()
            .asString()
            .startsWith("none of (")
            .contains("TRUST_ID EQUALS GREEN")
            .contains(" OR ")
            .contains("SLX_SCORE GREATER_OR_EQUAL 3");
    }

    @Test
    void nestedGroupsExpressAllOfOnePlusAnyOfAnother() {
        // (TRUST_ID = GREEN AND SLX >= 3) OR ANI_MATCH = MATCH
        RiskConditionGroup all = RiskConditionGroup.allOf(Arrays.asList(
            condition("TRUST_ID", RiskOperator.EQUALS, "GREEN"),
            condition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "3")));

        RiskConditionGroup any = anyOf(condition("ANI_MATCH", RiskOperator.EQUALS, "MATCH"));
        any.setGroups(Collections.singletonList(all));

        assertThat(engine.matchesGroup(CONFIG, any,
            profile("TRUST_ID", "GREEN", "SLX_SCORE", "3"))).isTrue();
        assertThat(engine.matchesGroup(CONFIG, any, profile("ANI_MATCH", "MATCH"))).isTrue();
        assertThat(engine.matchesGroup(CONFIG, any,
            profile("TRUST_ID", "GREEN", "SLX_SCORE", "1", "ANI_MATCH", "NO_MATCH"))).isFalse();
    }

    @Test
    void allGroupStillReportsEachFailingCondition() {
        RiskConditionGroup group = RiskConditionGroup.allOf(Arrays.asList(
            condition("TRUST_ID", RiskOperator.EQUALS, "GREEN"),
            condition("SLX_SCORE", RiskOperator.GREATER_OR_EQUAL, "3")));

        assertThat(engine.unmetConditions(CONFIG, group, profile("TRUST_ID", "RED", "SLX_SCORE", "1")))
            .containsExactly("TRUST_ID EQUALS GREEN", "SLX_SCORE GREATER_OR_EQUAL 3");
    }

    @Test
    void effectiveRequirementsKeepConfiguredPromptOrder() {
        TokenPath path = new TokenPath();
        path.setRequiredTokens(Arrays.asList(TokenType.PIN, TokenType.ACCOUNT_NUMBER));

        assertThat(engine.effectiveRequiredTokens(CONFIG, profile(), path))
            .containsExactly(TokenType.PIN, TokenType.ACCOUNT_NUMBER);
    }

    @Test
    void legacyConditionArrayIsReadAsAnAllGroup() throws Exception {
        String json = "[{\"factor\":\"TRUST_ID\",\"operator\":\"EQUALS\",\"value\":\"GREEN\"}]";

        RiskConditionGroup group = new ObjectMapper().readValue(json, RiskConditionGroup.class);

        assertThat(group.getMatch()).isEqualTo(ConditionMatch.ALL);
        assertThat(group.getConditions()).singleElement()
            .extracting(RiskCondition::getFactor).isEqualTo("TRUST_ID");
    }

    @Test
    void simpleAllGroupIsWrittenBackAsAnArray() throws Exception {
        RiskConditionGroup group = RiskConditionGroup.allOf(Collections.singletonList(
            condition("TRUST_ID", RiskOperator.EQUALS, "GREEN")));

        String json = new ObjectMapper().writeValueAsString(group);

        assertThat(json).startsWith("[").endsWith("]").contains("\"TRUST_ID\"");
    }

    @Test
    void nestedGroupRoundTripsThroughJson() throws Exception {
        RiskConditionGroup any = anyOf(condition("ANI_MATCH", RiskOperator.EQUALS, "MATCH"));
        any.setGroups(Collections.singletonList(RiskConditionGroup.allOf(Collections.singletonList(
            condition("TRUST_ID", RiskOperator.EQUALS, "GREEN")))));

        ObjectMapper mapper = new ObjectMapper();
        RiskConditionGroup restored = mapper.readValue(mapper.writeValueAsString(any),
            RiskConditionGroup.class);

        assertThat(restored.getMatch()).isEqualTo(ConditionMatch.ANY);
        assertThat(restored.getGroups()).hasSize(1);
        assertThat(restored.getGroups().get(0).getMatch()).isEqualTo(ConditionMatch.ALL);
        assertThat(engine.matchesGroup(CONFIG, restored, profile("ANI_MATCH", "MATCH"))).isTrue();
    }
}
