package com.yourco.ivr;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.policy.PolicyScenario;
import com.yourco.ivr.policy.PolicyScenarioRunner;
import com.yourco.ivr.policy.PolicyWorkspace;
import com.yourco.ivr.policy.PolicyWorkspaceService;
import com.yourco.ivr.registry.BrandRulesRegistry;
import com.yourco.ivr.repository.SessionRepository;
import com.yourco.ivr.domain.IvrSession;
import com.yourco.ivr.api.dto.AuthenticateRequest;
import com.yourco.ivr.api.dto.AuthenticateResponse;
import com.yourco.ivr.service.BrandService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;

import java.nio.file.Path;
import java.util.Collections;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PolicyWorkspaceIntegrationTest {
    @Autowired TestRestTemplate http;
    @Autowired PolicyWorkspaceService workspace;
    @Autowired BrandService brands;
    @Autowired SessionRepository sessions;
    @Autowired PolicyScenarioRunner runner;
    @Autowired ObjectMapper mapper;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired com.yourco.ivr.risk.RiskFactorCatalog catalog;

    @Test
    void unpublishedBrandsCanBeResumedAndDiscardedThroughStudioOnly() {
        String url = "/api/policy-studio/brands";
        String id = "NEW_" + UUID.randomUUID();
        PolicyWorkspace.Change request = new PolicyWorkspace.Change();
        BrandAuthConfig policy = new BrandAuthConfig();
        policy.setBrandId(id);
        policy.setIdentificationOnly(true);
        request.setPolicy(policy);
        StudioClient user=StudioClient.admin(http,jdbc);
        com.fasterxml.jackson.databind.JsonNode created=user.post(url,request).getBody();
        assertThat(user.get(url,String.class).getBody()).contains(id);
        assertThat(user.get("/api/brands",String.class).getBody()).doesNotContain(id);
        assertThat(user.post(url,request).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        String withdraw=url+"/"+id+"/WITHDRAW?request="+created.at("/request/id").asText();
        request.setRevision(0);
        assertThat(user.post(withdraw,request).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        request.setRevision(1); request.setNote("Cancelled");
        assertThat(user.post(withdraw,request).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(user.get(url,String.class).getBody()).doesNotContain(id);
    }

    @Test
    void ownedDraftCanBeDiscardedPermanently() {
        String url = "/api/policy-studio/brands";
        String id = "DROP_" + UUID.randomUUID();
        PolicyWorkspace.Change request = new PolicyWorkspace.Change();
        BrandAuthConfig policy = new BrandAuthConfig();
        policy.setBrandId(id);
        policy.setIdentificationOnly(true);
        request.setPolicy(policy);
        StudioClient user = StudioClient.admin(http, jdbc);

        com.fasterxml.jackson.databind.JsonNode created = user.post(url, request).getBody();
        String requestId = created.at("/request/id").asText();
        request.setRevision(created.at("/request/revision").asInt());

        org.springframework.http.ResponseEntity<com.fasterxml.jackson.databind.JsonNode> discarded =
            user.post(url + "/" + id + "/DISCARD?request=" + requestId, request);

        assertThat(discarded.getStatusCode())
            .as(String.valueOf(discarded.getBody()))
            .isEqualTo(HttpStatus.OK);
        assertThat(user.get(url, String.class).getBody()).doesNotContain(id);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM policy_workspace WHERE brand_id=?",
            Integer.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM studio_request WHERE id=?",
            Integer.class, requestId)).isZero();
    }

    @Test
    void firstPublicationRequiresReviewAndCreatesVersionOne(@TempDir Path folder) throws Exception {
        BrandRulesRegistry isolated = new BrandRulesRegistry();
        BrandService files = new BrandService(isolated, mapper, folder.toString(), catalog);
        PolicyWorkspaceService service = new PolicyWorkspaceService(jdbc, mapper, files, catalog, runner);
        BrandAuthConfig policy = mapper.readValue(mapper.writeValueAsBytes(brands.get("BRAND_A")), BrandAuthConfig.class);
        String brand = "onboard-" + UUID.randomUUID();
        policy.setBrandId(brand);
        PolicyWorkspace.Change change = new PolicyWorkspace.Change();
        change.setPolicy(policy);
        PolicyScenario scenario = new PolicyScenario();
        scenario.setId("active");
        scenario.setTitle("Active account");
        scenario.setExpected(runner.run(policy, scenario).getActual());
        change.setScenarios(Collections.singletonList(scenario));
        PolicyWorkspaceService.Review initial = service.create(change);
        assertThat(initial.getWorkspace().getVersions()).isEmpty();
        assertThat(initial.getPublished()).isEmpty();
        assertThat(initial.getProposed().get(0).isPassed()).isTrue();
        assertThat(files.listAll()).isEmpty();
        assertThat(isolated.contains(brand)).isFalse();
        change.setRevision(initial.getWorkspace().getRevision());
        assertThatThrownBy(() -> service.change(brand, PolicyWorkspace.Action.PUBLISH, change))
            .isInstanceOf(IllegalArgumentException.class);
        change.setReviewer("Reviewer");
        for (PolicyWorkspace.Action step : new PolicyWorkspace.Action[] {
                PolicyWorkspace.Action.SAVE, PolicyWorkspace.Action.SUBMIT,
                PolicyWorkspace.Action.APPROVE, PolicyWorkspace.Action.PUBLISH }) {
            assertThat(isolated.contains(brand)).isFalse();
            change.setRevision(service.change(brand, step, change).getWorkspace().getRevision());
        }
        assertThat(isolated.get(brand)).isEqualTo(policy);
        assertThat(service.review(brand).getWorkspace().latest().getNumber()).isEqualTo(1);
        assertThatThrownBy(() -> service.discardNewBrand(brand, change.getRevision()))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(change)).isInstanceOf(PolicyWorkspaceService.Conflict.class);
    }

    @Test
    void studioSupportsAllBrandTypesAndRejectsStaleWrites() {
        String url = "/api/policy-studio/brands/RISK_DEMO";
        StudioClient user=StudioClient.admin(http,jdbc);
        PolicyWorkspace state = user.get(url, com.fasterxml.jackson.databind.JsonNode.class).getBody()
            .has("workspace") ? workspace.review("RISK_DEMO").getWorkspace() : null;
        assertThat(state).isNotNull();
        PolicyWorkspace.Change request = new PolicyWorkspace.Change();
        request.setRevision(state.getRevision() - 1);
        String ticket=user.post(url+"/START",Collections.emptyMap()).getBody().at("/request/id").asText();
        request.setRevision(0);
        assertThat(user.post(url + "/SAVE?request="+ticket, request).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(runner.run(brands.get("ID_ONLY_NO_RULES"), new PolicyScenario()).getActual().getAchievedLevel())
            .isEqualTo(AuthLevel.NONE);
        PolicyScenario legacy = new PolicyScenario();
        legacy.setRequestedLevel(AuthLevel.STANDARD);
        legacy.setFailures(Collections.singletonMap(TokenType.PIN, 3));
        assertThat(runner.run(brands.get("BRAND_A"), legacy).getActual().getPrompts())
            .containsExactly(TokenType.ACCOUNT_NUMBER, TokenType.PIN, TokenType.PIN, TokenType.PIN, TokenType.OTP);
    }

    @Test
    void persistedCallsKeepThePolicyTheyStartedWith() throws Exception {
        AuthenticateRequest request = new AuthenticateRequest();
        request.setBrandId("RISK_DEMO");
        request.setCallerId("5551234567");
        AuthenticateResponse start = http.postForObject("/ivr/authenticate", request, AuthenticateResponse.class);
        try {
            IvrSession session = sessions.getOrThrow(start.getSessionId());
            BrandRulesRegistry isolated = new BrandRulesRegistry();
            BrandAuthConfig newer = mapper.readValue(mapper.writeValueAsBytes(brands.get("RISK_DEMO")), BrandAuthConfig.class);
            newer.getLevelDetermination().setDefaultLevel(AuthLevel.STANDARD);
            isolated.register(newer);
            assertThat(isolated.forSession(session)).isEqualTo(brands.get("RISK_DEMO"));
            session.setPolicySnapshot(null);
            assertThat(isolated.forSession(session)).isSameAs(newer);
        } finally {
            http.delete("/ivr/authenticate/{id}", start.getSessionId());
        }
    }

    @Test
    void alternativeGroupsAreEvaluatedAndValidated() throws Exception {
        BrandAuthConfig draft = mapper.readValue(mapper.writeValueAsBytes(brands.get("BRAND_A")), BrandAuthConfig.class);
        com.yourco.ivr.domain.config.LevelSelectionRule row = draft.getLevelDetermination().getRules().get(0);
        com.yourco.ivr.domain.config.LevelSelectionRule.ConditionGroup group =
            new com.yourco.ivr.domain.config.LevelSelectionRule.ConditionGroup();
        row.setAlternatives(Collections.singletonList(group));
        assertThat(brands.validate(draft).isValid()).isFalse();
        group.setConditions(draft.getLevelDetermination().getRules().get(1).getConditions());
        assertThat(brands.validate(draft).isValid()).isTrue();
        assertThat(runner.run(draft, new PolicyScenario()).getActual().getSelectedLevel()).isEqualTo(AuthLevel.ELEVATED);
    }

    @Test
    void approvalPublicationHistoryAndRollbackAreIsolated(@TempDir Path folder) throws Exception {
        BrandRulesRegistry isolated = new BrandRulesRegistry();
        BrandService files = new BrandService(isolated, mapper, folder.toString(), catalog);
        BrandAuthConfig config = mapper.readValue(mapper.writeValueAsBytes(brands.get("BRAND_A")), BrandAuthConfig.class);
        String brand = "studio-" + UUID.randomUUID();
        config.setBrandId(brand);
        files.save(config);
        PolicyWorkspaceService service = new PolicyWorkspaceService(jdbc, mapper, files, catalog, runner);
        PolicyWorkspace.Change change = new PolicyWorkspace.Change();
        change.setRevision(service.review(brand).getWorkspace().getRevision());
        change.setPolicy(mapper.readValue(mapper.writeValueAsBytes(config), BrandAuthConfig.class));
        change.getPolicy().getLevelDetermination().setDefaultLevel(AuthLevel.BASIC);
        change.setScenarios(Collections.emptyList());
        java.util.function.Consumer<PolicyWorkspace.Action> step = action -> change.setRevision(
            service.change(brand, action, change).getWorkspace().getRevision());
        step.accept(PolicyWorkspace.Action.SAVE);
        assertThatThrownBy(() -> step.accept(PolicyWorkspace.Action.PUBLISH)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> step.accept(PolicyWorkspace.Action.SUBMIT)).hasMessageContaining("acceptance scenario");
        PolicyScenario scenario = new PolicyScenario();
        scenario.setId("active");
        scenario.setTitle("Active account");
        change.setScenarios(Collections.singletonList(scenario));
        step.accept(PolicyWorkspace.Action.SAVE);
        assertThatThrownBy(() -> step.accept(PolicyWorkspace.Action.SUBMIT)).hasMessageContaining("acceptance criteria");
        scenario.setExpected(runner.run(change.getPolicy(), scenario).getActual());
        step.accept(PolicyWorkspace.Action.SAVE);
        step.accept(PolicyWorkspace.Action.SUBMIT);
        assertThatThrownBy(() -> step.accept(PolicyWorkspace.Action.SAVE)).isInstanceOf(IllegalArgumentException.class);
        change.setReviewer("Reviewer");
        step.accept(PolicyWorkspace.Action.APPROVE);
        assertThat(files.get(brand).getLevelDetermination().getDefaultLevel()).isEqualTo(AuthLevel.STANDARD);
        step.accept(PolicyWorkspace.Action.PUBLISH);
        files.loadFromDirectory();
        assertThat(files.get(brand).getLevelDetermination().getDefaultLevel()).isEqualTo(AuthLevel.BASIC);
        change.setVersion(1);
        step.accept(PolicyWorkspace.Action.RESTORE);
        assertThat(service.review(brand).getWorkspace().getDraft()).isEqualTo(config);
        change.setPolicy(config);
        scenario.setExpected(runner.run(config, scenario).getActual());
        step.accept(PolicyWorkspace.Action.SAVE);
        step.accept(PolicyWorkspace.Action.SUBMIT);
        step.accept(PolicyWorkspace.Action.APPROVE);
        step.accept(PolicyWorkspace.Action.PUBLISH);
        assertThat(files.get(brand)).isEqualTo(config);
        assertThat(service.review(brand).getWorkspace().getVersions()).hasSize(3);
    }
}
