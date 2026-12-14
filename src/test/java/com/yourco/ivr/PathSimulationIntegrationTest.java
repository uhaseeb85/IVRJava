package com.yourco.ivr;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yourco.ivr.api.PathSimulationController.Input;
import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.RiskCondition;
import com.yourco.ivr.registry.BrandRulesRegistry;
import com.yourco.ivr.service.PathSimulator;
import com.yourco.ivr.service.PathSimulator.PathResult;
import com.yourco.ivr.service.PathSimulator.Result;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "spring.datasource.url=jdbc:sqlite:target/test-path-simulation-${random.uuid}.db"
})
class PathSimulationIntegrationTest {
    @Autowired private TestRestTemplate http;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BrandRulesRegistry registry;
    @Autowired private ObjectMapper mapper;

    @Test
    void generatesAnEligibleSampleForEachPathWithoutWritingSessions() {
        Integer before = sessionCount();
        Result result = run("RISK_DEMO", newInput());
        assertThat(result.getTargetLevel()).isEqualTo(AuthLevel.STANDARD);
        assertThat(result.getPaths()).hasSize(2);

        PathResult primary = result.getPaths().get(0);
        assertThat(primary.getRiskSignals()).containsEntry("TRUST_ID", "GREEN").containsEntry("SLX_SCORE", "3");
        assertThat(primary.getChecks()).allMatch(PathSimulator.RiskCheck::isMatched);
        assertThat(primary.getPrompts()).extracting(PathSimulator.TokenOffer::getToken)
            .containsExactly(TokenType.ACCOUNT_NUMBER, TokenType.PIN);

        PathResult fallback = result.getPaths().get(1);
        assertThat(fallback.getEarlierPaths()).singleElement().satisfies(path -> {
            assertThat(path.getPathNumber()).isEqualTo(1);
            assertThat(path.getFailedPrompt()).isNull();
        });
        assertThat(fallback.getPrompts()).extracting(PathSimulator.TokenOffer::getToken)
            .containsExactly(TokenType.ACCOUNT_NUMBER, TokenType.PIN, TokenType.OTP);
        assertThat(sessionCount()).isEqualTo(before);
    }

    @Test
    void showsRetryExhaustionWhenAnEarlierPathIsEligibleForTheSameSignals() {
        Input input = newInput();
        Map<String, String> values = new LinkedHashMap<>();
        values.put("TRUST_ID", "GREEN");
        values.put("SLX_SCORE", "5");
        input.setRiskSignals(values);

        Result result = run("RISK_DEMO", input);
        assertThat(result.getPaths()).allMatch(path -> path.getRiskSignals().equals(values));
        assertThat(result.getPaths().get(1).getEarlierPaths()).singleElement().satisfies(path -> {
            assertThat(path.getFailedPrompt()).isEqualTo(TokenType.ACCOUNT_NUMBER);
            assertThat(path.getFailedAttempts()).isEqualTo(3);
        });
    }

    @Test
    void explicitMissingSignalsBlockTheGatedPath() {
        Input input = newInput();
        input.setRiskSignals(Collections.emptyMap());
        Result result = run("RISK_DEMO", input);
        assertThat(result.getPaths()).extracting(PathResult::getOutcome)
            .containsExactly(PathSimulator.Outcome.BLOCKED_BY_RISK, PathSimulator.Outcome.REACHES_TARGET);
        assertThat(result.getPaths().get(0).getChecks()).noneMatch(PathSimulator.RiskCheck::isMatched);
    }

    @Test
    void reportsConflictingThresholdsAndContinuesToOtherPaths() {
        BrandAuthConfig sample = mapper.convertValue(registry.get("RISK_DEMO"), BrandAuthConfig.class);
        sample.setBrandId("CONFLICTING_RISK_EXAMPLE");
        RiskCondition contradictory = new RiskCondition();
        contradictory.setSignal("SLX_SCORE");
        contradictory.setOperator(RiskCondition.Operator.AT_MOST);
        contradictory.setValue("2");
        sample.getLevelRules().get(AuthLevel.STANDARD).getPaths().get(0)
            .getRiskConditions().add(contradictory);
        registry.register(sample);

        Result result = run(sample.getBrandId(), newInput());
        assertThat(result.getPaths()).extracting(PathResult::getOutcome)
            .containsExactly(PathSimulator.Outcome.CONFLICTING_CHECKS, PathSimulator.Outcome.REACHES_TARGET);
    }

    @Test
    void rejectsUnavailableLevelAndInvalidSampleInput() {
        Input input = newInput();
        input.setTargetLevel(AuthLevel.ELEVATED);
        assertThat(http.postForEntity(route("RISK_DEMO"), input, String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
        input.setTargetLevel(AuthLevel.STANDARD);
        input.setRiskSignals(Collections.singletonMap("SLX_SCORE", "-6"));
        assertThat(http.postForEntity(route("RISK_DEMO"), input, String.class).getStatusCode())
            .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void showsTheConfiguredBackupTokensInPromptOrder() {
        PathResult path = run("BRAND_A", newInput()).getPaths().get(0);
        assertThat(path.getPrompts()).extracting(PathSimulator.TokenOffer::getToken)
            .containsExactly(TokenType.ACCOUNT_NUMBER, TokenType.PIN);
        assertThat(path.getPrompts().get(1).getAlternatives())
            .containsExactly(TokenType.SSN_LAST4, TokenType.DATE_OF_BIRTH);
    }

    private Integer sessionCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM ivr_session", Integer.class);
    }

    private Result run(String brand, Input input) {
        PathSimulator.Result result = http.postForObject(route(brand), input, Result.class);
        assertThat(result).isNotNull();
        return result;
    }

    private static String route(String brand) {
        return "/api/brands/" + brand + "/path-simulation";
    }

    private static Input newInput() {
        Input input = new Input();
        input.setTargetLevel(AuthLevel.STANDARD);
        return input;
    }
}
