package com.yourco.ivr;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.policy.PolicyScenario;
import com.yourco.ivr.policy.PolicyScenarioRunner;
import com.yourco.ivr.registry.BrandRulesRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
    "spring.datasource.url=jdbc:sqlite:target/review-${random.uuid}.db",
    "ivr.brands.config-dir=./target/test-releases-${random.uuid}"})
class CollaborationIntegrationTest {
    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper mapper;
    @Autowired BrandRulesRegistry registry;
    @Autowired PolicyScenarioRunner runner;
    private final String api="/api/policy-studio/brands";
    private final String staff="/api/staff/";
    private String target;
    private JsonNode doc;

    ObjectNode form(String name) {
        return mapper.createObjectNode().put("email",name+"@example.test").put("name",name)
            .put("password",UUID.randomUUID().toString()).put("department","Retail").put("reason","Flow design");
    }

    StudioClient create(StudioClient admin,String name,String role) {
        StudioClient c=new StudioClient(http);
        ObjectNode f=form(name).put("role","ADMIN");
        assertThat(c.post(staff+"register",f).getStatusCodeValue()).isEqualTo(200);
        JsonNode pending=c.post(staff+"login",f).getBody();
        assertThat(pending.get("role").asText()).isEqualTo("BUSINESS");
        assertThat(c.get(api,String.class).getStatusCodeValue()).isEqualTo(401);
        assertThat(admin.post(staff+"users/approve",mapper.createObjectNode().put("email",f.path("email").asText())
            .put("verified",true).put("role",role).put("delegate",role.equals("DEVELOPER"))).getStatusCodeValue()).isEqualTo(200);
        c.sign("login",f);
        return c;
    }

    ObjectNode input() { return mapper.createObjectNode().put("revision",doc.at("/request/revision").asInt()); }
    String route(String action) {return target+action+"?request="+doc.at("/request/id").asText();}
    void act(StudioClient c,String action,ObjectNode data) {
        JsonNode result=c.post(route(action),data).getBody();
        assertThat(result.has("request")).as(action+" "+result.path("message")).isTrue();
        doc=result;
    }
    JsonNode queueRow(StudioClient client) {
        String id=doc.at("/request/id").asText();
        for (JsonNode row : client.get("/api/policy-studio/requests",JsonNode.class).getBody()) {
            if (id.equals(row.path("id").asText())) return row;
        }
        throw new AssertionError("Request missing from queue: "+id);
    }

    @Test void registrationConversationIndependentApprovalAndActivation() {
        StudioClient admin=new StudioClient(http);
        assertThat(admin.get(api,String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(http.postForEntity(staff+"register",form("unsigned"),String.class).getStatusCodeValue()).isEqualTo(403);
        ObjectNode setup=form("admin");
        admin.sign("setup",setup);
        assertThat(admin.post(staff+"setup",setup).getStatusCodeValue()).isEqualTo(403);
        StudioClient dev=create(admin,"developer","DEVELOPER");
        dev.headers.set("X-Studio-Actor","other@example.test");
        assertThat(dev.get(api,String.class).getStatusCodeValue()).isEqualTo(401);
        dev.headers.remove("X-Studio-Actor");
        StudioClient author=create(dev,"analyst","BUSINESS");
        StudioClient other=create(admin,"other","BUSINESS");
        BrandAuthConfig policy=new BrandAuthConfig();
        policy.setBrandId("MY_BRAND"); policy.setIdentificationOnly(true);
        PolicyScenario test=new PolicyScenario();
        test.setId("s1"); test.setTitle("Identify customer"); test.setExpected(runner.run(policy,test).getActual());
        ObjectNode data=mapper.createObjectNode();
        data.set("policy",mapper.valueToTree(policy));
        data.set("scenarios",mapper.valueToTree(Collections.singletonList(test)));
        doc=author.post(api,data).getBody();
        assertThat(doc.at("/request/status").asText()).isEqualTo("DRAFT");
        assertThat(registry.contains("MY_BRAND")).isFalse();
        target=api+"/MY_BRAND/";
        assertThat(other.get(api,String.class).getBody()).doesNotContain("MY_BRAND");
        assertThat(other.get(api+"/MY_BRAND?request="+doc.at("/request/id").asText(),String.class).getStatusCodeValue()).isEqualTo(403);
        assertThat(admin.post("/api/brands",policy).getStatusCodeValue()).isEqualTo(403);
        act(author,"SUBMIT",input());
        assertThat(author.post(route("APPROVE"),input()).getStatusCodeValue()).isEqualTo(403);
        act(dev,"CLAIM",input());
        act(dev,"COMMENT",input().put("blocking",true).put("context","Identity").put("note","Confirm caller"));
        assertThat(dev.post(route("APPROVE"),input()).getStatusCodeValue()).isEqualTo(400);
        String thread=doc.at("/request/threads/0/id").asText();
        assertThat(queueRow(dev).path("blockingThread").asText()).isEqualTo(thread);
        assertThat(author.get(staff+"activity?inbox=true",String.class).getBody()).contains(thread);
        act(author,"COMMENT",input().put("thread",thread).put("note","Confirmed"));
        act(dev,"COMMENT",input().put("thread",thread));
        act(dev,"RETURN",input().put("note","Clarify requirement"));
        act(author,"SUBMIT",input());
        act(dev,"CLAIM",input());
        ((ObjectNode)data.at("/scenarios/0")).put("requirementId","AUTH-7");
        act(dev,"SAVE",data.put("revision",input().get("revision").asInt()));
        assertThat(doc.at("/request/business").isNull()).isTrue();
        act(dev,"PROPOSE",input());
        act(author,"ACCEPT",input());
        assertThat(queueRow(dev).path("nextRole").asText()).isEqualTo("INDEPENDENT_APPROVER");
        assertThat(queueRow(dev).path("nextActor").isNull()).isTrue();
        assertThat(queueRow(dev).path("actions").toString()).doesNotContain("APPROVE");
        assertThat(queueRow(admin).path("actions").toString()).contains("APPROVE");
        assertThat(dev.post(route("APPROVE"),input()).getStatusCodeValue()).isEqualTo(403);
        act(admin,"APPROVE",input());
        act(dev,"PUBLISH",input());
        assertThat(doc.at("/request/status").asText()).isEqualTo("LIVE");
        assertThat(registry.contains("MY_BRAND")).isTrue();
        assertThat(doc.path("history").toString()).contains("AUTH-7","analyst@example.test","APPROVE","PUBLISH");
        assertThat(author.get(staff+"activity?inbox=true",String.class).getBody()).contains("PUBLISH");
        assertThat(other.get(staff+"activity",String.class).getBody()).doesNotContain("MY_BRAND");
        // Two independent requests can coexist, but only one can release against the old baseline.
        String start=target+"START";
        doc=author.post(start,Collections.emptyMap()).getBody();
        String parallel=doc.at("/request/id").asText();
        assertThat(author.post(route("SUBMIT"),input()).getStatusCodeValue()).isEqualTo(400);
        doc=author.post(start,Collections.emptyMap()).getBody();
        ((ObjectNode)data.at("/scenarios/0")).put("requirementId","AUTH-8");
        act(author,"SAVE",data.put("revision",1));
        act(author,"SUBMIT",input());
        act(dev,"CLAIM",input());
        act(dev,"APPROVE",input());
        act(dev,"PUBLISH",input());
        assertThat(doc.at("/request/activated").asInt()).isEqualTo(2);
        doc=author.get(api+"/MY_BRAND?request="+parallel,JsonNode.class).getBody();
        assertThat(doc.at("/workspace/outdated").asBoolean()).isTrue();
        assertThat(queueRow(author).path("actions")).isEqualTo(doc.path("actions"));
        assertThat(queueRow(author).path("actions").toString()).contains("REBASE").doesNotContain("SAVE","SUBMIT");
        assertThat(author.post(route("SAVE"),data.put("revision",1)).getStatusCodeValue()).isEqualTo(409);
        act(author,"REBASE",input());
        act(author,"SUBMIT",input());
        act(dev,"REJECT",input().put("note","Keep new requirement"));
        act(author,"REOPEN",input());
        act(author,"WITHDRAW",input().put("note","Superseded"));
        doc=author.post(target+"RESTORE",Collections.singletonMap("version",1)).getBody();
        assertThat(doc.at("/request/status").asText()).isEqualTo("DRAFT");
        assertThat(doc.at("/workspace/scenarios/0/requirementId").asText()).isEqualTo("AUTH-7");
        assertThat(doc.at("/workspace/versions/1/scenarios/0/requirementId").asText()).isEqualTo("AUTH-8");
        assertThat(admin.post(staff+"users/disable",mapper.createObjectNode().put("email","analyst@example.test")).getStatusCodeValue()).isEqualTo(200);
        assertThat(author.get(api,String.class).getStatusCodeValue()).isEqualTo(401);
    }
}
