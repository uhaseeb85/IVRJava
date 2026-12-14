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
import com.yourco.ivr.domain.config.RiskOperator;
import com.yourco.ivr.domain.config.TokenPath;
import com.yourco.ivr.partylookup.StubPartyLookupProvider;
import com.yourco.ivr.registry.BrandRulesRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for <strong>path-level risk conditions</strong>: a token path is only
 * eligible when its {@code riskConditions} hold, so a brand can publish a risk-light path for
 * trusted callers and a stronger fallback for everyone else.
 *
 * <p>Uses the shipped {@code PATH_RISK} brand (config/brands/path_risk_demo.json) and two
 * in-memory brands for cap/redirect and fallback-skipping scenarios.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RiskPathPolicyIntegrationTest {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private BrandRulesRegistry rulesRegistry;

    // ── Helpers ──────────────────────────────────────────────────────────────

    private ResponseEntity<AuthenticateResponse> post(AuthenticateRequest request) {
        return rest.postForEntity("/ivr/authenticate", request, AuthenticateResponse.class);
    }

    private static AuthenticateResponse body(ResponseEntity<AuthenticateResponse> response) {
        AuthenticateResponse body = response.getBody();
        assertThat(body).isNotNull();
        return body;
    }

    private static AuthenticateRequest start(String brandId, String callerId, AuthLevel target) {
        AuthenticateRequest request = new AuthenticateRequest();
        request.setBrandId(brandId);
        request.setCallerId(callerId);
        request.setTargetLevel(target);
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

    private static TokenPath path(TokenType... tokens) {
        TokenPath path = new TokenPath();
        path.setRequiredTokens(Arrays.asList(tokens));
        return path;
    }

    private static LevelRule rule(int maxRetries, TokenPath... paths) {
        LevelRule rule = new LevelRule();
        rule.setPaths(new ArrayList<>(Arrays.asList(paths)));
        rule.setMaxRetriesPerToken(maxRetries);
        return rule;
    }

    private void registerBrand(String brandId, LevelRule basic, LevelRule standard) {
        Map<AuthLevel, LevelRule> levels = new EnumMap<>(AuthLevel.class);
        if (basic != null) {
            levels.put(AuthLevel.BASIC, basic);
        }
        if (standard != null) {
            levels.put(AuthLevel.STANDARD, standard);
        }
        BrandAuthConfig config = new BrandAuthConfig();
        config.setBrandId(brandId);
        config.setLevelRules(levels);
        rulesRegistry.register(config);
    }

    // ── Configured prompt order ──────────────────────────────────────────────

    @Test
    void promptsFollowTheConfiguredTokenOrder() {
        // PIN is declared first, so the IVR must offer PIN before ACCOUNT_NUMBER even though
        // ACCOUNT_NUMBER is defined earlier in the TokenType enum.
        registerBrand("ORDERED_PROMPTS", rule(3,
            path(TokenType.PIN, TokenType.ACCOUNT_NUMBER)), null);

        AuthenticateResponse started = body(post(start("ORDERED_PROMPTS", "5551234567", AuthLevel.BASIC)));
        assertThat(started.getNextRequiredToken()).isEqualTo(TokenType.PIN);

        AuthenticateResponse afterPin = body(post(token(started.getSessionId(),
            TokenType.PIN, "1234")));
        assertThat(afterPin.getNextRequiredToken()).isEqualTo(TokenType.ACCOUNT_NUMBER);
        assertThat(afterPin.getStatus()).isEqualTo(SessionStatus.COLLECTING);
    }

    // ── Shipped PATH_RISK brand ──────────────────────────────────────────────

    @Test
    void trustedCallerGetsTheRiskGatedLightPath() {
        AuthenticateResponse started = body(post(start("PATH_RISK",
            StubPartyLookupProvider.TRUSTED_ANI, null)));
        assertThat(started.getTargetLevel()).isEqualTo(AuthLevel.BASIC);
        assertThat(started.getNextRequiredToken()).isEqualTo(TokenType.ACCOUNT_NUMBER);

        AuthenticateResponse afterAccount = body(post(token(started.getSessionId(),
            TokenType.ACCOUNT_NUMBER, StubPartyLookupProvider.TRUSTED_ANI)));

        // Path 0 (account number only) was eligible → no PIN prompt.
        assertThat(afterAccount.getStatus()).isEqualTo(SessionStatus.AUTHENTICATED);
        assertThat(afterAccount.getCurrentLevel()).isEqualTo(AuthLevel.BASIC);
    }

    @Test
    void riskyCallerSkipsToTheUnconditionalFallbackPath() {
        AuthenticateResponse started = body(post(start("PATH_RISK",
            StubPartyLookupProvider.RISKY_ANI, null)));
        assertThat(started.getNextRequiredToken()).isEqualTo(TokenType.ACCOUNT_NUMBER);

        AuthenticateResponse afterAccount = body(post(token(started.getSessionId(),
            TokenType.ACCOUNT_NUMBER, StubPartyLookupProvider.RISKY_ANI)));
        assertThat(afterAccount.getNextRequiredToken()).isEqualTo(TokenType.PIN);

        AuthenticateResponse afterPin = body(post(token(started.getSessionId(),
            TokenType.PIN, "1234")));
        assertThat(afterPin.getStatus()).isEqualTo(SessionStatus.AUTHENTICATED);
        assertThat(afterPin.getCurrentLevel()).isEqualTo(AuthLevel.BASIC);
    }

    @Test
    void callerWithoutStrongRiskUsesTheFallbackPath() {
        // Default stub caller is GREEN but SLX 0, so path 0 (SLX >= 3) is not eligible.
        AuthenticateResponse started = body(post(start("PATH_RISK", "5551234567", null)));
        AuthenticateResponse afterAccount = body(post(token(started.getSessionId(),
            TokenType.ACCOUNT_NUMBER, "5551234567")));

        assertThat(afterAccount.getNextRequiredToken()).isEqualTo(TokenType.PIN);
    }

    // ── Cap / block on ineligible paths ──────────────────────────────────────

    private void registerCapBrand() {
        // BASIC is always reachable; STANDARD's only path needs RED trust.
        LevelRule basic = rule(3, path(TokenType.ACCOUNT_NUMBER));
        TokenPath standardPath = path(TokenType.PIN);
        standardPath.setRiskConditions(RiskConditionGroup.allOf(Collections.singletonList(
            condition("TRUST_ID", RiskOperator.EQUALS, "RED"))));
        registerBrand("PATH_CAP", basic, rule(3, standardPath));
    }

    @Test
    void levelWithNoEligiblePathIsCappedToALowerLevel() {
        registerCapBrand();

        AuthenticateResponse started = body(post(start("PATH_CAP", "5551234567", AuthLevel.STANDARD)));

        assertThat(started.getTargetLevel()).isEqualTo(AuthLevel.BASIC);
        assertThat(logMessages(started))
            .anyMatch(m -> m.contains("Risk policy: capped STANDARD")
                && m.contains("path 0: TRUST_ID EQUALS RED"));
    }

    @Test
    void noEligiblePathAtAnyLevelFailsTheSession() {
        TokenPath onlyPath = path(TokenType.ACCOUNT_NUMBER);
        onlyPath.setRiskConditions(RiskConditionGroup.allOf(Collections.singletonList(
            condition("TRUST_ID", RiskOperator.EQUALS, "RED"))));
        registerBrand("PATH_BLOCK", rule(3, onlyPath), null);

        AuthenticateResponse body = body(post(start("PATH_BLOCK", "5551234567", AuthLevel.BASIC)));

        assertThat(body.getStatus()).isEqualTo(SessionStatus.FAILED);
        assertThat(body.getPrompt())
            .contains("Risk requirements not met")
            .contains("path 0: TRUST_ID EQUALS RED");
    }

    @Test
    void escalationToLevelWithNoEligiblePathIsDenied() {
        registerCapBrand();

        AuthenticateResponse started = body(post(start("PATH_CAP", "5551234567", AuthLevel.BASIC)));
        AuthenticateResponse basic = body(post(token(started.getSessionId(),
            TokenType.ACCOUNT_NUMBER, "5551234567")));
        assertThat(basic.getCurrentLevel()).isEqualTo(AuthLevel.BASIC);

        ResponseEntity<String> response = rest.postForEntity("/ivr/authenticate",
            escalate(started.getSessionId(), AuthLevel.STANDARD), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody())
            .contains("RISK_REQUIREMENT_NOT_MET")
            .contains("path 0: TRUST_ID EQUALS RED");
    }

    // ── Fallback switching skips ineligible paths ────────────────────────────

    @Test
    void fallbackSwitchSkipsRiskIneligiblePaths() {
        TokenPath pinPath = path(TokenType.PIN);
        TokenPath ineligiblePath = path(TokenType.ACCOUNT_NUMBER);
        ineligiblePath.setRiskConditions(RiskConditionGroup.allOf(Collections.singletonList(
            condition("TRUST_ID", RiskOperator.EQUALS, "RED"))));
        TokenPath otpPath = path(TokenType.OTP);
        registerBrand("PATH_SKIP", rule(1, pinPath, ineligiblePath, otpPath), null);

        AuthenticateResponse started = body(post(start("PATH_SKIP", "5551234567", AuthLevel.BASIC)));
        assertThat(started.getNextRequiredToken()).isEqualTo(TokenType.PIN);

        // An invalid PIN exhausts the single retry and forces a fallback switch. Path 1 is
        // risk-ineligible for this GREEN caller, so the engine must land on path 2 (OTP).
        AuthenticateResponse afterBadPin = body(post(token(started.getSessionId(),
            TokenType.PIN, "123")));

        assertThat(afterBadPin.getStatus()).isEqualTo(SessionStatus.COLLECTING);
        assertThat(afterBadPin.getNextRequiredToken()).isEqualTo(TokenType.OTP);
    }
}
