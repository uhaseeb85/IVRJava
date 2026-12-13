package com.yourco.ivr.studio;

import static com.yourco.ivr.studio.ReviewFixtures.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yourco.ivr.policy.PolicyScenario;
import com.yourco.ivr.policy.PolicyScenarioRunner;
import com.yourco.ivr.policy.PolicyWorkspaceService.Conflict;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:sqlite:target/decisions-${random.uuid}.db",
            "ivr.brands.config-dir=./target/decisions-${random.uuid}"
        })
class WorkflowDecisionTest {
    @Autowired Workflow workflow;
    @Autowired ProposalStore store;
    @Autowired PolicyScenarioRunner runner;
    @Autowired ObjectMapper mapper;
    @MockBean Accounts accounts;
    @MockBean RuntimeConfirmation readers;
    final String brand = "TEST_" + UUID.randomUUID();
    final Member author = member("author", "BUSINESS", brand);
    final Member reviewer = member("reviewer", "DEVELOPER", brand);
    final Member independent = member("another", "DEVELOPER", brand);
    Proposal current;

    @BeforeEach
    void startDraft() {
        for (Member user : Arrays.asList(author, reviewer, independent))
            when(accounts.find(user.getEmail())).thenReturn(user);
        PolicyScenario scenario = identificationScenario();
        Proposal.Input draft = request(identificationBrand(brand), scenario);
        scenario.setExpected(runner.run(draft.policy, scenario).getActual());
        current = ((ReviewResponse.Detail) workflow.start(author, brand, draft, true)).request;
    }

    ReviewResponse.Detail read(Member user) {
        return (ReviewResponse.Detail) workflow.read(user, brand, current.id);
    }

    ReviewResponse.Detail act(Member user, String action, Proposal.Input input) {
        input.revision = current.revision;
        ReviewResponse.Detail result =
                (ReviewResponse.Detail) workflow.change(user, brand, current.id, action, input);
        current = result.request;
        return result;
    }

    ReviewResponse.Detail act(Member user, String action) {
        return act(user, action, new Proposal.Input());
    }

    void submitAndClaim() {
        act(author, "SUBMIT");
        act(reviewer, "CLAIM");
    }

    Proposal.Input edit() {
        Proposal.Input input = request(current.policy, current.scenarios.get(0));
        input.scenarios.get(0).setRequirementId("AUTH-22");
        return input;
    }

    @Test
    void claimAllowsDirectApprovalOfUnchangedBusinessSubmission() {
        submitAndClaim();
        assertThat(read(reviewer).nextStep.actions).contains(ReviewAction.APPROVE);
        act(reviewer, "APPROVE");
        assertThat(current.status).isEqualTo(RequestStatus.APPROVED);
    }

    @Test
    void returnReasonSurvivesAuthorEditsAndResubmission() {
        submitAndClaim();
        assertThatThrownBy(() -> act(reviewer, "RETURN")).hasMessageContaining("reason");
        Proposal.Input reason = new Proposal.Input();
        reason.note = "Link the requirement";
        act(reviewer, "RETURN", reason);
        assertThat(read(author).nextStep.actions).contains(ReviewAction.SAVE, ReviewAction.SUBMIT);
        act(author, "SAVE", edit());
        act(author, "SUBMIT");
        assertThat(read(author).history)
                .anyMatch(
                        row ->
                                "RETURN".equals(row.get("action"))
                                        && reason.note.equals(row.get("note")));
    }

    @Test
    void editedContentRequiresBusinessAndIndependentTechnicalDecisions() {
        submitAndClaim();
        act(reviewer, "SAVE", edit());
        assertThat(current.business).isNull();
        act(reviewer, "PROPOSE");
        act(author, "ACCEPT");
        for (Member user : Arrays.asList(author, reviewer)) {
            assertThat(read(user).nextStep.actions).doesNotContain(ReviewAction.APPROVE);
            assertThatThrownBy(() -> act(user, "APPROVE")).isInstanceOf(Member.Denied.class);
        }
        act(independent, "APPROVE");
        assertThat(current.technical).isEqualTo(independent.getEmail());
    }

    @Test
    void blockingCommentClearsApprovalAndPointsToDiscussion() {
        submitAndClaim();
        act(reviewer, "APPROVE");
        Proposal.Input comment = new Proposal.Input();
        comment.blocking = true;
        comment.note = "Check the fallback";
        NextStep step = act(author, "COMMENT", comment).nextStep;
        assertThat(step.blockingThread).isEqualTo(comment.thread);
        assertThat(step.nextRole).isEqualTo(NextRole.DISCUSSION);
        assertThat(current.technical).isNull();
        assertThat(current.status).isEqualTo(RequestStatus.VALIDATION);
        assertThatThrownBy(() -> act(reviewer, "APPROVE")).hasMessageContaining("blocking");
    }

    @Test
    void staleWriterCannotOverwriteNewerEdit() {
        Proposal.Input stale =
                mapper.convertValue(
                        request(current.policy, current.scenarios.get(0)), Proposal.Input.class);
        stale.revision = current.revision;
        act(author, "SAVE", edit());
        assertThatThrownBy(() -> workflow.change(author, brand, current.id, "SAVE", stale))
                .isInstanceOf(Conflict.class);
        assertThat(read(author).request.scenarios.get(0).getRequirementId()).isEqualTo("AUTH-22");
    }

    @Test
    void staleBaselineAgreesAcrossQueueAndRepeatedReads() {
        submitAndClaim();
        act(reviewer, "APPROVE");
        act(reviewer, "PUBLISH");
        current =
                ((ReviewResponse.Detail) workflow.start(author, brand, new Proposal.Input(), false))
                        .request;
        Proposal parallel =
                ((ReviewResponse.Detail) workflow.start(author, brand, new Proposal.Input(), false))
                        .request;
        act(author, "SAVE", edit());
        submitAndClaim();
        act(reviewer, "APPROVE");
        act(reviewer, "PUBLISH");
        current = parallel;
        int before = workflow.queue(author).size();
        NextStep detail = read(author).nextStep;
        read(author);
        List<RequestRow> queue = workflow.queue(author);
        assertThat(queue).hasSize(before);
        NextStep row =
                queue.stream().filter(r -> r.id.equals(current.id)).findFirst().get().nextStep;
        assertThat(row.actions)
                .containsExactlyElementsOf(detail.actions)
                .contains(ReviewAction.REBASE);
        assertThat(detail.outdated).isTrue();
        assertThat(row.liveVersion).isEqualTo(2);
    }

    @Test
    void confirmationAfterPendingReceiptDoesNotRepublish() {
        submitAndClaim();
        act(reviewer, "APPROVE");
        when(readers.pending(any(), anyLong())).thenReturn(Collections.singletonList("reader-a"));
        act(reviewer, "PUBLISH");
        assertThat(current.status).isEqualTo(RequestStatus.VERIFYING);
        assertThatThrownBy(() -> act(reviewer, "CONFIRM")).hasMessageContaining("waiting");
        when(readers.pending(any(), anyLong())).thenReturn(Collections.emptyList());
        act(reviewer, "CONFIRM");
        assertThat(current.status).isEqualTo(RequestStatus.LIVE);
        assertThat(read(reviewer).review.getWorkspace().getVersions()).hasSize(1);
    }

    @Test
    void recoveryAfterInstallationIsIdempotent() {
        submitAndClaim();
        act(reviewer, "APPROVE");
        act(reviewer, "PUBLISH");
        // Recreate the persisted state between installation and its final journal update.
        current.status = RequestStatus.ACTIVATING;
        current.activated = 0;
        store.record(current, reviewer, "ACTIVATING", "Interrupted", false, null);
        assertThat(read(reviewer).request.status).isEqualTo(RequestStatus.LIVE);
        ReviewResponse.Detail again = read(reviewer);
        assertThat(again.review.getWorkspace().getVersions()).hasSize(1);
        assertThat(again.history).filteredOn(row -> "RECOVER".equals(row.get("action"))).hasSize(1);
    }

    @Test
    void legacyDocumentAndOptionalResponseFieldsKeepTheirWireShape() throws Exception {
        Proposal old =
                mapper.readValue("{\"owner\":\"author\",\"status\":\"DRAFT\"}", Proposal.class);
        assertThat(old.status).isEqualTo(RequestStatus.DRAFT);
        assertThat(old.threads).isEmpty();
        com.fasterxml.jackson.databind.JsonNode json = mapper.valueToTree(read(author));
        assertThat(json.at("/request/status").asText()).isEqualTo("DRAFT");
        assertThat(json.has("actions")).isTrue();
        assertThat(json.path("request").has("actions")).isFalse();
        assertThat(json.has("pendingReaders")).isFalse();
        assertThat(json.has("reviewers")).isFalse();
    }

    @Test
    void sharedQueueExamplesAgreeWithTheServerDecision() throws Exception {
        for (com.fasterxml.jackson.databind.JsonNode example :
                mapper.readTree(getClass().getResourceAsStream("/review-examples.json"))) {
            Proposal proposal = mapper.treeToValue(example.get("request"), Proposal.class);
            Member actor = member(example.path("member").asText(), "DEVELOPER", proposal.brand);
            NextStep decision = ReviewEligibilityPolicy.decide(actor, proposal, proposal.base);
            assertThat(mapper.valueToTree(decision.actions).toString())
                    .isEqualTo(example.get("actions").toString());
            assertThat(decision.nextRole.name()).isEqualTo(example.get("nextRole").asText());
        }
    }
}
