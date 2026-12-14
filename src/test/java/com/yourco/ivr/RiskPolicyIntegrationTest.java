package com.yourco.ivr;

import com.yourco.ivr.api.dto.AuthenticateRequest;
import com.yourco.ivr.api.dto.AuthenticateResponse;
import com.yourco.ivr.api.dto.ProcessingEvent;
import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.SessionStatus;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.LevelRule;
import com.yourco.ivr.domain.config.RiskCondition;
import com.yourco.ivr.domain.config.RiskConditionGroup;
import com.yourco.ivr.domain.config.RiskFactorDefinition;
import com.yourco.ivr.domain.config.RiskOperator;
import com.yourco.ivr.domain.config.RiskPolicyConfig;
import com.yourco.ivr.domain.config.RiskUnmetAction;
import com.yourco.ivr.domain.config.TokenPath;
import com.yourco.ivr.partylookup.StubPartyLookupProvider;
import com.yourco.ivr.registry.BrandRulesRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for risk-adaptive authentication, driven through the REST API against the
 * shipped {@code RISK_DEMO} brand (config/brands/risk_demo.json) and two in-memory brands:
 *
 * <ul>
 *   <li>High-trust caller (GREEN, SLX +5) — level determination asks for ELEVATED, the missing
 *       {@code DEVICE_TRUST=HIGH} signal caps it to STANDARD, and the strong-trust waiver drops
 *       the PIN so the account number alone completes the level.</li>
 *   <li>High-risk caller (RED, SLX -4) — STANDARD is capped to BASIC.</li>
 *   <li>Supplying {@code DEVICE_TRUST=HIGH} unlocks ELEVATED.</li>
 * </ul>
 *
 * Stub risk values come from {@link StubPartyLookupProvider} attributes.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RiskPolicyIntegrationTest {
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private BrandRulesRegistry rulesRegistry;

    // ── Helpers ──────────────────────────────────────────────────────────────

    private ResponseEntity<AuthenticateResponse> post(AuthenticateRequest req) {
        return rest.postForEntity("/ivr/authenticate", req, AuthenticateResponse.class);
    }

    private static AuthenticateResponse body(ResponseEntity<AuthenticateResponse> response) {
        AuthenticateResponse body = response.getBody();
        assertThat(body).isNotNull();
        return body;
    }

    private static AuthenticateRequest start(String brandId, String callerId) {
        AuthenticateRequest request = new AuthenticateRequest();
        request.setBrandId(brandId);
        request.setCallerId(callerId);
        return request;
    }

    private static AuthenticateRequest startWithSignals(String brandId, String callerId,
                                                        Map<String, String> riskSignals) {
        AuthenticateRequest request = start(brandId, callerId);
        request.setRiskSignals(riskSignals);
        return request;
    }

    private static AuthenticateRequest token(String sessionId, TokenType type, String value) {
        AuthenticateRequest request = new AuthenticateRequest();
        request.setSessionId(sessionId);
        request.setTokenType(type);
        request.setTokenValue(value);
        return request;
    }

    private static AuthenticateRequest escalate(String sessionId, AuthLevel target) {
        AuthenticateRequest request = new AuthenticateRequest();
        request.setSessionId(sessionId);
        request.setTargetLevel(target);
        return request;
    }

    private static List<String> logMessages(AuthenticateResponse response) {
        List<ProcessingEvent> log = response.getProcessingLog();
        return log == null ? Collections.emptyList()
            : log.stream().map(ProcessingEvent::getMessage).collect(Collectors.toList());
    }

    private static RiskCondition condition(String factor, RiskOperator operator, String value) {
        RiskCondition condition = new RiskCondition();
        condition.setFactor(factor);
        condition.setOperator(operator);
        condition.setValue(value);
        return condition;
    }

    private static LevelRule levelRule(TokenType... tokens) {
        TokenPath path = new TokenPath();
        path.setRequiredTokens(Arrays.asList(tokens));
        LevelRule rule = new LevelRule();
        rule.setPaths(Collections.singletonList(path));
        rule.setMaxRetriesPerToken(3);
        rule.setLockoutSeconds(60);
        return rule;
    }

    /** Identification-only brand whose NONE level requires GREEN trust. */
    private void registerIdentificationBrandGatedOnTrust() {
        LevelRule noneRule = levelRule(TokenType.ACCOUNT_NUMBER);
        noneRule.setRiskRequirements(RiskConditionGroup.allOf(Collections.singletonList(
            condition("TRUST_ID", RiskOperator.EQUALS, "GREEN"))));

        Map<AuthLevel, LevelRule> levels = new HashMap<>();
        levels.put(AuthLevel.NONE, noneRule);
        BrandAuthConfig config = new BrandAuthConfig();
        config.setBrandId("ID_ONLY_RISK");
        config.setIdentificationOnly(true);
        config.setLevelRules(levels);
        rulesRegistry.register(config);
    }

    /** Auth brand whose STANDARD level is redirected (not capped) when trust is RED. */
    private void registerRedirectBrand() {
        LevelRule standard = levelRule(TokenType.ACCOUNT_NUMBER);
        standard.setRiskRequirements(RiskConditionGroup.allOf(Collections.singletonList(
            condition("TRUST_ID", RiskOperator.EQUALS, "GREEN"))));

        RiskPolicyConfig risk = new RiskPolicyConfig();
        risk.setOnUnmetRequirement(RiskUnmetAction.REDIRECT_TO_AGENT);

        Map<AuthLevel, LevelRule> levels = new EnumMap<>(AuthLevel.class);
        levels.put(AuthLevel.STANDARD, standard);

        BrandAuthConfig config = new BrandAuthConfig();
        config.setBrandId("RISK_REDIRECT");
        config.setLevelRules(levels);
        config.setRisk(risk);
        rulesRegistry.register(config);
    }

    // ── Catalog ──────────────────────────────────────────────────────────────

    @Test
    void riskFactorCatalogListsBuiltInsAndBrandFactors() {
        ResponseEntity<RiskFactorDefinition[]> response =
            StudioClient.admin(rest,jdbc).get("/api/risk-factors?brandId=RISK_DEMO", RiskFactorDefinition[].class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<RiskFactorDefinition> defs = Arrays.asList(response.getBody());
        assertThat(defs).extracting(RiskFactorDefinition::getCode)
            .contains("TRUST_ID", "SLX_SCORE", "ANI_MATCH", "DEVICE_TRUST");

        RiskFactorDefinition trustId = defs.stream()
            .filter(d -> "TRUST_ID".equals(d.getCode())).findFirst().orElseThrow(AssertionError::new);
        assertThat(trustId.getDefaultValue()).isEqualTo("RED");
        assertThat(trustId.isBuiltIn()).isTrue();

        RiskFactorDefinition device = defs.stream()
            .filter(d -> "DEVICE_TRUST".equals(d.getCode())).findFirst().orElseThrow(AssertionError::new);
        assertThat(device.isBuiltIn()).isFalse();
        assertThat(device.getDefaultValue()).isEqualTo("LOW");
    }

    @Test
    void riskFactorCatalogWithoutBrandReturnsBuiltInsOnly() {
        ResponseEntity<RiskFactorDefinition[]> response =
            StudioClient.admin(rest,jdbc).get("/api/risk-factors", RiskFactorDefinition[].class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).hasSize(3);
    }

    // ── Level capping ────────────────────────────────────────────────────────

    @Test
    void strongTrustIsCappedWhenDeviceIsUntrusted() {
        ResponseEntity<AuthenticateResponse> response =
            post(start("RISK_DEMO", StubPartyLookupProvider.TRUSTED_ANI));

        AuthenticateResponse body = body(response);
        assertThat(body.getTargetLevel()).isEqualTo(AuthLevel.STANDARD);
        assertThat(body.getRiskProfile()).containsEntry("TRUST_ID", "GREEN")
            .containsEntry("SLX_SCORE", "5")
            .containsEntry("ANI_MATCH", "MATCH")
            .containsEntry("DEVICE_TRUST", "LOW");
        assertThat(logMessages(body))
            .anyMatch(m -> m.contains("Level determined: ELEVATED"))
            .anyMatch(m -> m.contains("Risk policy: capped ELEVATED")
                && m.contains("DEVICE_TRUST EQUALS HIGH"));
    }

    @Test
    void highRiskCallerIsCappedToBasic() {
        ResponseEntity<AuthenticateResponse> response =
            post(start("RISK_DEMO", StubPartyLookupProvider.RISKY_ANI));

        AuthenticateResponse body = body(response);
        assertThat(body.getTargetLevel()).isEqualTo(AuthLevel.BASIC);
        assertThat(body.getRiskProfile()).containsEntry("TRUST_ID", "RED");
        assertThat(logMessages(body))
            .anyMatch(m -> m.contains("Risk policy: capped STANDARD")
                && m.contains("TRUST_ID NOT_EQUALS RED"));
    }

    @Test
    void suppliedDeviceTrustUnlocksElevated() {
        AuthenticateRequest request = startWithSignals("RISK_DEMO",
            StubPartyLookupProvider.TRUSTED_ANI, Collections.singletonMap("DEVICE_TRUST", "HIGH"));

        AuthenticateResponse body = body(post(request));

        assertThat(body.getTargetLevel()).isEqualTo(AuthLevel.ELEVATED);
        assertThat(body.getRiskProfile()).containsEntry("DEVICE_TRUST", "HIGH");
        assertThat(logMessages(body)).noneMatch(m -> m.contains("Risk policy: capped"));
    }

    @Test
    void requestRiskSignalsOverrideProviderValues() {
        // Provider says GREEN, the platform says RED — the request wins and caps to BASIC.
        AuthenticateRequest request = startWithSignals("RISK_DEMO",
            StubPartyLookupProvider.TRUSTED_ANI, Collections.singletonMap("TRUST_ID", "RED"));

        AuthenticateResponse body = body(post(request));

        assertThat(body.getTargetLevel()).isEqualTo(AuthLevel.BASIC);
        assertThat(body.getRiskProfile()).containsEntry("TRUST_ID", "RED");
    }

    // ── Waivers ──────────────────────────────────────────────────────────────

    @Test
    void strongTrustWaiverLetsAccountNumberAloneCompleteStandard() {
        AuthenticateResponse started = body(post(start("RISK_DEMO",
            StubPartyLookupProvider.TRUSTED_ANI)));
        assertThat(started.getTargetLevel()).isEqualTo(AuthLevel.STANDARD);
        assertThat(started.getNextRequiredToken()).isEqualTo(TokenType.ACCOUNT_NUMBER);

        AuthenticateResponse afterAccount = body(post(
            token(started.getSessionId(), TokenType.ACCOUNT_NUMBER,
                StubPartyLookupProvider.TRUSTED_ANI)));

        // PIN was waived by the risk waiver, so the level completes without it.
        assertThat(afterAccount.getStatus()).isEqualTo(SessionStatus.AUTHENTICATED);
        assertThat(afterAccount.getCurrentLevel()).isEqualTo(AuthLevel.STANDARD);
    }

    @Test
    void withoutStrongTrustThePinIsStillRequired() {
        AuthenticateResponse started = body(post(start("RISK_DEMO", "5551234567")));
        assertThat(started.getTargetLevel()).isEqualTo(AuthLevel.STANDARD);

        AuthenticateResponse afterAccount = body(post(
            token(started.getSessionId(), TokenType.ACCOUNT_NUMBER, "5551234567")));

        assertThat(afterAccount.getStatus()).isEqualTo(SessionStatus.COLLECTING);
        assertThat(afterAccount.getNextRequiredToken()).isEqualTo(TokenType.PIN);
    }

    @Test
    void elevatedFlowCompletesWithAllFactors() {
        AuthenticateRequest request = startWithSignals("RISK_DEMO",
            StubPartyLookupProvider.TRUSTED_ANI, Collections.singletonMap("DEVICE_TRUST", "HIGH"));
        AuthenticateResponse started = body(post(request));
        String sessionId = started.getSessionId();
        assertThat(started.getTargetLevel()).isEqualTo(AuthLevel.ELEVATED);

        assertThat(body(post(token(sessionId, TokenType.ACCOUNT_NUMBER,
            StubPartyLookupProvider.TRUSTED_ANI))).getNextRequiredToken()).isEqualTo(TokenType.PIN);
        assertThat(body(post(token(sessionId, TokenType.PIN, "1234"))).getNextRequiredToken())
            .isEqualTo(TokenType.OTP);

        AuthenticateResponse afterOtp = body(post(token(sessionId, TokenType.OTP, "123456")));
        assertThat(afterOtp.getStatus()).isEqualTo(SessionStatus.AUTHENTICATED);
        assertThat(afterOtp.getCurrentLevel()).isEqualTo(AuthLevel.ELEVATED);
    }

    // ── Escalation ───────────────────────────────────────────────────────────

    @Test
    void escalationBlockedByRiskPolicy() {
        AuthenticateResponse started = body(post(start("RISK_DEMO", StubPartyLookupProvider.RISKY_ANI)));
        String sessionId = started.getSessionId();
        AuthenticateResponse basic = body(post(
            token(sessionId, TokenType.ACCOUNT_NUMBER, StubPartyLookupProvider.RISKY_ANI)));
        assertThat(basic.getCurrentLevel()).isEqualTo(AuthLevel.BASIC);

        ResponseEntity<String> response = rest.postForEntity("/ivr/authenticate",
            escalate(sessionId, AuthLevel.ELEVATED), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody())
            .contains("RISK_REQUIREMENT_NOT_MET")
            .contains("TRUST_ID EQUALS GREEN");
    }

    // ── Invalid risk input ───────────────────────────────────────────────────

    @Test
    void unknownRiskFactorIsRejectedWith400() {
        AuthenticateRequest request = startWithSignals("RISK_DEMO", "5551234567",
            Collections.singletonMap("BOGUS_FACTOR", "1"));

        ResponseEntity<String> response = rest.postForEntity("/ivr/authenticate", request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("Unknown risk factor");
    }

    @Test
    void invalidEnumeratedRiskValueIsRejectedWith400() {
        AuthenticateRequest request = startWithSignals("RISK_DEMO", "5551234567",
            Collections.singletonMap("TRUST_ID", "BLUE"));

        ResponseEntity<String> response = rest.postForEntity("/ivr/authenticate", request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("allowed values");
    }

    @Test
    void outOfRangeNumericRiskValueIsRejectedWith400() {
        AuthenticateRequest request = startWithSignals("RISK_DEMO", "5551234567",
            Collections.singletonMap("SLX_SCORE", "99"));

        ResponseEntity<String> response = rest.postForEntity("/ivr/authenticate", request, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("above the maximum");
    }

    // ── Status & persistence ─────────────────────────────────────────────────

    @Test
    void statusEndpointExposesResolvedRiskProfile() {
        AuthenticateResponse started = body(post(start("RISK_DEMO",
            StubPartyLookupProvider.TRUSTED_ANI)));

        ResponseEntity<AuthenticateResponse> status = rest.getForEntity(
            "/ivr/authenticate/" + started.getSessionId() + "/status", AuthenticateResponse.class);

        assertThat(status.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(body(status).getRiskProfile())
            .containsEntry("TRUST_ID", "GREEN")
            .containsEntry("ANI_MATCH", "MATCH");
    }

    // ── Policy actions ───────────────────────────────────────────────────────

    @Test
    void redirectPolicySendsHighRiskCallerToAgent() {
        registerRedirectBrand();
        AuthenticateRequest request = start("RISK_REDIRECT", StubPartyLookupProvider.RISKY_ANI);
        request.setTargetLevel(AuthLevel.STANDARD);

        AuthenticateResponse body = body(post(request));

        assertThat(body.getStatus()).isEqualTo(SessionStatus.REDIRECT_TO_AGENT);
        assertThat(body.getLockedUntil()).isNotNull();
    }

    @Test
    void identificationOnlyBrandCanGateOnTrust() {
        registerIdentificationBrandGatedOnTrust();

        AuthenticateResponse body = body(post(start("ID_ONLY_RISK",
            StubPartyLookupProvider.RISKY_ANI)));

        assertThat(body.getStatus()).isEqualTo(SessionStatus.FAILED);
        assertThat(body.getPrompt()).contains("Risk requirements not met");
    }

    // ── Transfers ────────────────────────────────────────────────────────────

    @Test
    void transferWithoutRiskSignalsFailsClosedToBasic() {
        AuthenticateRequest request = start("RISK_DEMO", "5551234567");
        request.setSourceSystemId("LEGACY_IVR");
        request.setTargetLevel(AuthLevel.STANDARD);
        request.setValidatedTokens(Collections.singletonList(TokenType.ACCOUNT_NUMBER));

        AuthenticateResponse body = body(post(request));

        assertThat(body.getTargetLevel()).isEqualTo(AuthLevel.BASIC);
        assertThat(body.getStatus()).isEqualTo(SessionStatus.AUTHENTICATED);
        assertThat(body.getRiskProfile()).containsEntry("TRUST_ID", "RED");
    }

    @Test
    void transferWithRiskSignalsKeepsRequestedLevel() {
        Map<String, String> signals = new HashMap<>();
        signals.put("TRUST_ID", "GREEN");
        signals.put("SLX_SCORE", "5");

        AuthenticateRequest request = startWithSignals("RISK_DEMO", "5551234567", signals);
        request.setSourceSystemId("LEGACY_IVR");
        request.setTargetLevel(AuthLevel.STANDARD);
        request.setValidatedTokens(Collections.singletonList(TokenType.ACCOUNT_NUMBER));

        AuthenticateResponse body = body(post(request));

        assertThat(body.getTargetLevel()).isEqualTo(AuthLevel.STANDARD);
        assertThat(body.getStatus()).isEqualTo(SessionStatus.AUTHENTICATED);
        assertThat(body.getCurrentLevel()).isEqualTo(AuthLevel.STANDARD);
    }
}
