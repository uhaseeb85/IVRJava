package com.yourco.ivr;

import com.yourco.ivr.policy.PolicyScenario;
import com.yourco.ivr.domain.AuthLevel;
import java.util.Map;
import java.util.EnumMap;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yourco.ivr.api.dto.AuthenticateRequest;
import com.yourco.ivr.api.dto.AuthenticateResponse;
import com.yourco.ivr.domain.RiskSignalSource;
import com.yourco.ivr.domain.SessionStatus;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.policy.PolicyScenarioResult;
import com.yourco.ivr.policy.PolicyScenarioRunner;
import com.yourco.ivr.service.BrandService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PolicyStudioIntegrationTest {
    @Autowired private TestRestTemplate http;
    @Autowired private ObjectMapper mapper;
    @Autowired private PolicyScenarioRunner runner;
    @Autowired private BrandService brandService;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void shippedScenariosPassAndPreviewDoesNotCreateSessions() {
        Integer before = sessionCount();
        Review review = loadReview();

        assertThat(review.results).extracting(result -> result.getScenario().getId())
            .containsExactly("A", "B", "C", "D", "E");
        assertThat(review.results).allMatch(PolicyScenarioResult::isPassed);
        PolicyScenarioResult missingDevice = review.results.get(2);
        assertThat(missingDevice.getResolvedSignals().value("DEVICE_TRUST")).isEqualTo("LOW");
        assertThat(missingDevice.getResolvedSignals().source("DEVICE_TRUST")).isEqualTo(RiskSignalSource.DEFAULT);
        assertThat(missingDevice.getUnmetRequirements()).containsExactly("DEVICE_TRUST EQUALS HIGH");
        assertThat(sessionCount()).isEqualTo(before);
    }

    @Test
    void previewMatchesPromptsAndOutcomesFromAuthenticationApi() {
        for (PolicyScenarioResult preview : loadReview().results) {
            AuthenticateRequest start = new AuthenticateRequest();
            start.setBrandId("RISK_DEMO");
            start.setCallerId("5551234567");
            start.setRiskSignals(preview.getScenario().getSignals());
            AuthenticateResponse response = authenticate(start);
            String sessionId = response.getSessionId();
            try {
                assertThat(response.getTargetLevel()).isEqualTo(preview.getActual().getEffectiveTarget());
                assertThat(response.getProcessingLog()).anySatisfy(event ->
                    assertThat(event.getMessage()).startsWith("Level determined: " + preview.getActual().getSelectedLevel()));

                List<TokenType> prompts = new ArrayList<>();
                while (response.getStatus() == SessionStatus.COLLECTING) {
                    TokenType token = response.getNextRequiredToken();
                    assertThat(token).isNotNull().isNotIn(prompts);
                    prompts.add(token);
                    AuthenticateRequest step = new AuthenticateRequest();
                    step.setSessionId(sessionId);
                    step.setTokenType(token);
                    step.setTokenValue(sampleValue(token));
                    response = authenticate(step);
                }
                assertThat(prompts).isEqualTo(preview.getActual().getPrompts());
                assertThat(response.getCurrentLevel()).isEqualTo(preview.getActual().getAchievedLevel());
                assertThat(response.getStatus()).isEqualTo(preview.getActual().getStatus());
            } finally {
                http.delete("/ivr/authenticate/{id}", sessionId);
            }
        }
    }

    @Test
    void simulatedRetriesUseFallbackAndThenExhaustTheLastPath() {
        BrandAuthConfig policy = brandService.get("BRAND_A");
        PolicyScenario scenario = new PolicyScenario();
        Map<TokenType,Integer> failures = new EnumMap<>(TokenType.class);
        scenario.setFailures(failures);
        scenario.setRequestedLevel(AuthLevel.STANDARD);
        failures.put(TokenType.PIN, 3);
        PolicyScenario.Outcome fallback = runner.run(policy, scenario).getActual();
        assertThat(fallback.getPrompts()).containsExactly(TokenType.ACCOUNT_NUMBER,
            TokenType.PIN,TokenType.PIN,TokenType.PIN,TokenType.OTP);
        assertThat(fallback.getStatus()).isEqualTo(SessionStatus.AUTHENTICATED);
        failures.put(TokenType.OTP, 3);
        assertThat(runner.run(policy, scenario).getActual().getStatus()).isEqualTo(SessionStatus.REDIRECT_TO_AGENT);
    }

    @Test
    void identificationOnlyWithoutLevelsHasNoPrompts() {
        BrandAuthConfig policy = new BrandAuthConfig();
        policy.setBrandId("IDENTIFY");
        policy.setIdentificationOnly(true);
        PolicyScenario.Outcome result =
            runner.run(policy,new PolicyScenario()).getActual();
        assertThat(result.getPrompts()).isEmpty();
        assertThat(result.getStatus()).isEqualTo(SessionStatus.AUTHENTICATED);
        assertThat(result.getSelectedLevel()).isEqualTo(AuthLevel.NONE);
    }

    @Test
    void validationReturnsTheFirstFailingSectionWithoutChangingPublicErrorFields() {
        BrandAuthConfig config = new BrandAuthConfig();
        assertThat(brandService.validate(config).getSection()).isEqualTo("brand");
        config.setBrandId("NO_LEVELS");
        assertThat(brandService.validate(config).getSection()).isEqualTo("levels");
        assertThat(mapper.valueToTree(brandService.validate(config)).has("section")).isFalse();
    }

    @Test
    void changesAreComparedWithOriginalExpectations() {
        Review review = loadReview();
        review.policy.getLevelDetermination().getRules().get(0).getRiskConditions().get(1).setValue("4");

        assertThat(runner.run(review.policy, review.results.get(0).getScenario()).isPassed()).isTrue();
        for (int index = 1; index <= 3; index++) {
            assertThat(runner.run(review.policy, review.results.get(index).getScenario()).isPassed()).isFalse();
        }
        assertThat(runner.run(review.policy, review.results.get(4).getScenario()).isPassed()).isTrue();
        assertThat(loadReview().results).allMatch(PolicyScenarioResult::isPassed);
    }

    @Test
    void duplicateAndBlankPolicyIdsAreRejected() {
        Review review = loadReview();
        assertThat(brandService.validate(review.policy).isValid()).isTrue();
        review.policy.getLevelDetermination().getRules().get(0).setRuleId("standard-account-pin");
        assertThat(brandService.validate(review.policy).getMessage()).contains("Duplicate policy ID");
        review.policy.getLevelDetermination().getRules().get(0).setRuleId(" ");
        assertThat(brandService.validate(review.policy).getMessage()).contains("non-blank");
    }

    private Integer sessionCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM ivr_session", Integer.class);
    }

    private Review loadReview() {
        try {
            return mapper.readValue(StudioClient.admin(http,jdbc).get("/api/policy-studio/risk-demo", String.class).getBody(), Review.class);
        } catch (Exception e) {
            throw new AssertionError("Could not read policy review", e);
        }
    }

    private AuthenticateResponse authenticate(AuthenticateRequest request) {
        AuthenticateResponse response = http.postForObject("/ivr/authenticate", request, AuthenticateResponse.class);
        assertThat(response).isNotNull();
        assertThat(response.getSessionId()).isNotBlank();
        return response;
    }

    private static String sampleValue(TokenType token) {
        switch (token) {
            case ACCOUNT_NUMBER: return "5551234567";
            case PIN: return "1234";
            case OTP: return "123456";
            default: throw new AssertionError("Unexpected token " + token);
        }
    }

    public static class Review {
        public BrandAuthConfig policy;
        public List<PolicyScenarioResult> results;
    }
}
