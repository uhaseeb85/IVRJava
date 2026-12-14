package com.yourco.ivr;

import com.yourco.ivr.api.dto.AuthenticateRequest;
import com.yourco.ivr.api.dto.AuthenticateResponse;
import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.SessionStatus;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.TokenPath;
import com.yourco.ivr.domain.config.LevelRule;
import com.yourco.ivr.registry.BrandRulesRegistry;
import com.yourco.ivr.service.BrandService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "ivr.risk.request-signals-enabled=true",
    "spring.datasource.url=jdbc:sqlite:target/test-risk-signals-${random.uuid}.db"
})
class RiskSignalsIntegrationTest {

    @Autowired private TestRestTemplate http;
    @Autowired private BrandRulesRegistry brands;
    @Autowired private BrandService brandService;

    @Test
    void routesGreenThresholdAndMissingOrRedSignalsAcrossSessionRequests() {
        assertThat(promptsFor(signals("GREEN", "3"))).containsExactly(TokenType.ACCOUNT_NUMBER, TokenType.PIN);
        assertThat(promptsFor(signals("GREEN", "2"))).containsExactly(TokenType.ACCOUNT_NUMBER, TokenType.PIN, TokenType.OTP);
        assertThat(promptsFor(signals("RED", "5"))).containsExactly(TokenType.ACCOUNT_NUMBER, TokenType.PIN, TokenType.OTP);
        assertThat(promptsFor(Collections.emptyMap())).containsExactly(TokenType.ACCOUNT_NUMBER, TokenType.PIN, TokenType.OTP);
    }

    @Test
    void rejectsUnknownOutOfRangeAndLateSignals() {
        for (Map<String, String> signals : Arrays.asList(signals("BLUE", "0"), signals("GREEN", "6"),
                Collections.singletonMap("UNKNOWN", "GREEN"))) {
            assertThat(http.postForEntity("/ivr/authenticate", start("RISK_DEMO", signals), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        AuthenticateResponse opened = call(start("RISK_DEMO", Collections.emptyMap()));
        try {
            AuthenticateRequest late = token(opened.getSessionId(), TokenType.ACCOUNT_NUMBER, "123456789");
            late.setRiskSignals(signals("GREEN", "5"));
            assertThat(http.postForEntity("/ivr/authenticate", late, String.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
            AuthenticateResponse resumed = call(token(opened.getSessionId(), TokenType.ACCOUNT_NUMBER, "123456789"));
            assertThat(resumed.getNextRequiredToken()).isEqualTo(TokenType.PIN);
        } finally {
            http.delete("/ivr/authenticate/{id}", opened.getSessionId());
        }
    }

    @Test
    void retryContinuesAfterTheActualEligiblePath() {
        TokenPath gated = brands.get("RISK_DEMO").getLevelRules().get(AuthLevel.STANDARD).getPaths().get(0);
        TokenPath firstEligible = new TokenPath();
        firstEligible.setPathIndex(1);
        firstEligible.setRequiredTokens(Collections.singletonList(TokenType.PIN));
        TokenPath fallback = new TokenPath();
        fallback.setPathIndex(2);
        fallback.setRequiredTokens(Collections.singletonList(TokenType.OTP));
        LevelRule rule = new LevelRule();
        rule.setPaths(Arrays.asList(gated, firstEligible, fallback));
        rule.setMaxRetriesPerToken(1);
        BrandAuthConfig policy = new BrandAuthConfig();
        policy.setBrandId("RISK_RETRY_CHECK");
        policy.setRiskSignals(brands.get("RISK_DEMO").getRiskSignals());
        policy.setLevelRules(Collections.singletonMap(AuthLevel.STANDARD, rule));
        brands.register(policy);
        AuthenticateRequest request = start(policy.getBrandId(), Collections.emptyMap());
        request.setTargetLevel(AuthLevel.STANDARD);
        AuthenticateResponse opened = call(request);
        try {
            assertThat(opened.getNextRequiredToken()).isEqualTo(TokenType.PIN);
            assertThat(call(token(opened.getSessionId(), TokenType.PIN, "1")).getNextRequiredToken())
                .isEqualTo(TokenType.OTP);
        } finally {
            http.delete("/ivr/authenticate/{id}", opened.getSessionId());
        }
    }

    @Test
    void retryPromptUsesThePathSelectedByRiskChecks() {
        AuthenticateResponse started = call(start("RISK_DEMO", Collections.emptyMap()));
        try {
            AuthenticateResponse retry = call(token(started.getSessionId(), TokenType.ACCOUNT_NUMBER, "1"));
            assertThat(retry.getStatus()).isEqualTo(SessionStatus.COLLECTING);
            assertThat(retry.getPrompt()).contains("Additional OTP verification").doesNotContain("trusted callers");
        } finally {
            http.delete("/ivr/authenticate/{id}", started.getSessionId());
        }
    }

    @Test
    void missingSignalsCannotOpenTheOnlyGatedPath() {
        BrandAuthConfig demo = brands.get("RISK_DEMO");
        BrandAuthConfig policy = new BrandAuthConfig();
        policy.setBrandId("RISK_GATED_ONLY");
        policy.setRiskSignals(demo.getRiskSignals());
        LevelRule rule = new LevelRule();
        rule.setPaths(Collections.singletonList(demo.getLevelRules().get(AuthLevel.STANDARD).getPaths().get(0)));
        rule.setMaxRetriesPerToken(3);
        policy.setLevelRules(Collections.singletonMap(AuthLevel.STANDARD, rule));
        brands.register(policy);

        AuthenticateRequest start = start(policy.getBrandId(), Collections.emptyMap());
        start.setTargetLevel(AuthLevel.STANDARD);
        AuthenticateResponse response = call(start);
        try {
            assertThat(response.getStatus()).isEqualTo(SessionStatus.FAILED);
            assertThat(response.getCurrentLevel()).isEqualTo(AuthLevel.NONE);
        } finally {
            http.delete("/ivr/authenticate/{id}", response.getSessionId());
        }
    }

    @Test
    void rejectsRemovingSignalDefinitionsStillUsedByPaths() {
        BrandAuthConfig demo = brands.get("RISK_DEMO");
        BrandAuthConfig invalid = new BrandAuthConfig();
        invalid.setBrandId("UNDEFINED_SIGNALS");
        invalid.setLevelRules(demo.getLevelRules());
        assertThat(brandService.validate(invalid).isValid()).isFalse();
    }

    private List<TokenType> promptsFor(Map<String, String> values) {
        AuthenticateResponse response = call(start("RISK_DEMO", values));
        String sessionId = response.getSessionId();
        List<TokenType> prompts = new ArrayList<>();
        try {
            for (int step = 0; response.getStatus() == SessionStatus.COLLECTING && step < 4; step++) {
                TokenType prompt = response.getNextRequiredToken();
                prompts.add(prompt);
                String tokenValue = prompt == TokenType.ACCOUNT_NUMBER ? "123456789"
                    : prompt == TokenType.PIN ? "1234" : "123456";
                response = call(token(sessionId, prompt, tokenValue));
            }
            assertThat(response.getStatus()).isEqualTo(SessionStatus.AUTHENTICATED);
            assertThat(response.getCurrentLevel()).isEqualTo(AuthLevel.STANDARD);
            return prompts;
        } finally {
            http.delete("/ivr/authenticate/{id}", sessionId);
        }
    }

    private AuthenticateResponse call(AuthenticateRequest request) {
        return http.postForObject("/ivr/authenticate", request, AuthenticateResponse.class);
    }

    private static AuthenticateRequest start(String brand, Map<String, String> signals) {
        AuthenticateRequest request = new AuthenticateRequest();
        request.setBrandId(brand);
        request.setCallerId("5551234567");
        request.setRiskSignals(signals);
        return request;
    }

    private static AuthenticateRequest token(String session, TokenType type, String value) {
        AuthenticateRequest request = new AuthenticateRequest();
        request.setSessionId(session);
        request.setTokenType(type);
        request.setTokenValue(value);
        return request;
    }

    private static Map<String, String> signals(String color, String score) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("TRUST_ID", color);
        values.put("SLX_SCORE", score);
        return values;
    }
}
