package com.yourco.ivr.studio;

import static com.yourco.ivr.studio.Member.allow;
import static com.yourco.ivr.studio.Proposal.Input;
import static com.yourco.ivr.studio.ReviewChecks.check;
import static com.yourco.ivr.studio.ReviewChecks.text;

import com.yourco.ivr.policy.PolicyScenarioResult;
import com.yourco.ivr.policy.PolicyWorkspace;
import com.yourco.ivr.policy.PolicyWorkspaceService;
import com.yourco.ivr.policy.PolicyWorkspaceService.Conflict;
import com.yourco.ivr.policy.PolicyWorkspaceService.DirectoryEntry;
import com.yourco.ivr.service.BrandService;
import com.yourco.ivr.validator.ValidationResult;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class Workflow {
    private final PolicyWorkspaceService workspace;
    private final BrandService brands;
    private final ProposalStore store;
    private final Accounts accounts;

    @Value("${studio.environment:Local}")
    private String environment;

    private final ChangeRequestMapper mapper;
    private final PolicyActivationService activation;
    private final ReviewReadinessService readiness;

    public List<RequestRow> queue(Member member) {
        Map<String, Integer> liveVersions = new HashMap<>();
        return store.all(member).stream()
                .sorted(Comparator.comparing((Proposal t) -> t.updated).reversed())
                .map(
                        proposal -> {
                            int version =
                                    liveVersions.computeIfAbsent(
                                            proposal.brand,
                                            brand -> activation.live(brand).getVersions().size());
                            return new RequestRow(
                                    proposal, mapper.nextStep(member, proposal, version));
                        })
                .collect(Collectors.toList());
    }

    public List<DirectoryEntry> directory(Member member) {
        Map<String, DirectoryEntry> result = new LinkedHashMap<>();
        for (DirectoryEntry row : workspace.directory()) {
            String id = row.getPolicy().getBrandId();
            if (!member.allows(id)) continue;
            if (row.isPublished())
                result.put(
                        id,
                        new DirectoryEntry(
                                brands.get(id), PolicyWorkspace.Stage.PUBLISHED, true, 0));
            else result.put(id, row);
        }
        for (Proposal proposal : store.all(member)) {
            if (proposal.base == 0 && !proposal.closed())
                result.putIfAbsent(
                        proposal.brand,
                        new DirectoryEntry(
                                proposal.policy,
                                PolicyWorkspace.Stage.DRAFT,
                                false,
                                proposal.revision));
        }
        return new ArrayList<>(result.values());
    }

    private static void validBrand(String id) {
        check(id != null && id.matches("[A-Za-z0-9_-]{1,100}"), "Check the brand ID.");
    }

    public synchronized ReviewResponse start(
            Member member, String brand, Input input, boolean onboarding) {
        validBrand(brand);
        Proposal proposal = new Proposal();
        proposal.brand = brand;
        proposal.id = "CR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        proposal.owner = member.getEmail();
        proposal.environment = environment;
        if (onboarding) {
            if (!brands.isAvailable(brand)
                    || store.reserved(brand)
                    || workspace.directory().stream()
                            .anyMatch(e -> brand.equalsIgnoreCase(e.getPolicy().getBrandId())))
                throw new Conflict("This brand ID is already in use.");
            check(
                    input.policy != null && brand.equals(input.policy.getBrandId()),
                    "Brand mismatch.");
            ValidationResult valid = brands.validate(input.policy);
            check(valid.isValid(), valid.getMessage());
            proposal.policy = input.policy;
            if (input.scenarios != null) proposal.scenarios = input.scenarios;
        } else {
            allow(member.allows(brand));
            PolicyWorkspace baseline = workspace.review(brand).getWorkspace();
            proposal.base = baseline.getVersions().size();
            if (input.version != null) {
                check(input.version >= 1 && input.version <= proposal.base, "Unknown version.");
                PolicyWorkspace.Version v = baseline.getVersions().get(input.version - 1);
                proposal.policy = v.getPolicy();
                proposal.scenarios = v.getScenarios();
            } else {
                if (proposal.base == 0 && store.reserved(brand))
                    throw new Conflict("Open the existing request.");
                proposal.policy =
                        baseline.getDraft() != null
                                ? baseline.getDraft()
                                : baseline.latest().getPolicy();
                proposal.scenarios = baseline.getScenarios();
            }
        }
        if (proposal.base == 0) proposal.title = "Onboard " + brand;
        else if (input.version != null)
            proposal.title = "Restore v" + input.version + " of " + brand;
        else proposal.title = "Update " + brand;
        details(proposal, input);
        workspace.validateScenarios(proposal.scenarios);
        String note = input.note == null ? "" : input.note.trim();
        check(note.length() <= 3000, "Keep notes under 3,000 characters.");
        store.record(
                proposal,
                member,
                input.version == null ? "CREATE" : "RESTORE",
                note.isEmpty() ? proposal.title : note,
                true,
                null);
        return mapper.view(member, proposal, activation.live(brand));
    }

    private void details(Proposal proposal, Input input) {
        if (text(input.title)) proposal.title = input.title.trim();
        if (text(input.priority)) proposal.priority = input.priority;
        check(
                proposal.title.length() <= 150
                        && Arrays.asList("Normal", "High", "Urgent").contains(proposal.priority),
                "Check the request title and priority.");
    }

    public synchronized ReviewResponse read(Member member, String brand, String id) {
        validBrand(brand);
        allow(member.allows(brand));
        if (text(id)) {
            Proposal proposal = store.load(id, brand);
            PolicyWorkspace baseline = activation.live(brand);
            activation.recover(member, proposal, baseline);
            return mapper.view(member, proposal, baseline);
        }
        PolicyWorkspace baseline = workspace.review(brand).getWorkspace();
        return new ReviewResponse(workspace.describe(baseline), environment);
    }

    public synchronized ReviewResponse change(
            Member member, String brand, String id, String command, Input input) {
        validBrand(brand);
        allow(member.allows(brand));
        Proposal proposal = store.load(id, brand);
        if (!Objects.equals(proposal.revision, input.revision))
            throw new Conflict("This request changed. Reload to see the latest revision.");
        PolicyWorkspace baseline = activation.live(brand);
        int liveVersion = baseline.getVersions().size();
        NextStep decision = ReviewEligibilityPolicy.decide(member, proposal, liveVersion);
        List<ReviewAction> actions = decision.actions;
        ReviewAction action;
        try {
            action = ReviewAction.valueOf(command);
        } catch (IllegalArgumentException unknown) {
            throw new Member.Denied();
        }

        if (action == ReviewAction.SEEN) {
            store.mark(proposal, member);
            return mapper.view(member, proposal, baseline);
        }
        if (action == ReviewAction.CONFIRM) {
            allow(actions.contains(action));
            activation.confirm(member, proposal, baseline);
            return mapper.view(member, proposal, baseline);
        }
        if (action == ReviewAction.REBASE) {
            allow(actions.contains(action));
            proposal.base = liveVersion;
            proposal.status = RequestStatus.DRAFT;
            proposal.assignee = null;
            store.record(
                    proposal,
                    member,
                    action.name(),
                    "Compared to live v" + proposal.base,
                    true,
                    null);
            return mapper.view(member, proposal, baseline);
        }
        if (action == ReviewAction.DISCARD) {
            allow(actions.contains(action));
            String reason = input.note == null ? "" : input.note.trim();
            check(reason.length() <= 3000, "Keep notes under 3,000 characters.");
            store.discard(proposal, member, reason);
            workspace.discardDraft(brand);
            if (brands.isAvailable(brand)) {
                // The brand was never published: nothing is left to review.
                return new ReviewResponse(workspace.discarded(), environment);
            }
            return new ReviewResponse(workspace.describe(workspace.baseline(brand)), environment);
        }
        if (decision.outdated
                && !Arrays.asList(ReviewAction.COMMENT, ReviewAction.WITHDRAW, ReviewAction.REOPEN)
                        .contains(action))
            throw new Conflict(
                    "A new version went live. Compare the changes and update your baseline first.");
        allow(actions.contains(action));
        String note = input.note == null ? "" : input.note.trim();
        check(note.length() <= 3000, "Keep notes under 3,000 characters.");
        if (Arrays.asList(
                        ReviewAction.RETURN,
                        ReviewAction.REJECT,
                        ReviewAction.REVISE,
                        ReviewAction.WITHDRAW)
                .contains(action))
            check(text(note), "Include a reason so the next reviewer can respond.");
        List<PolicyScenarioResult> tests = null;
        if (Arrays.asList(
                        ReviewAction.SUBMIT,
                        ReviewAction.PROPOSE,
                        ReviewAction.ACCEPT,
                        ReviewAction.APPROVE,
                        ReviewAction.PUBLISH)
                .contains(action)) {
            tests = readiness.verify(proposal, baseline, action);
        }

        switch (action) {
            case SAVE:
                check(
                        input.policy != null && brand.equals(input.policy.getBrandId()),
                        "Brand mismatch.");
                workspace.validateScenarios(input.scenarios);
                proposal.policy = input.policy;
                proposal.scenarios = input.scenarios;
                break;
            case DETAILS:
                details(proposal, input);
                note = proposal.title + " · " + proposal.priority;
                break;
            case ASSIGN:
                Member target = text(input.assignee) ? accounts.find(input.assignee) : null;
                check(
                        target != null && target.technical() && "ACTIVE".equals(target.getStatus()),
                        "Select an active reviewer.");
                proposal.assignee = target.getEmail();
                note = "Assigned to " + proposal.assignee;
                break;
            case PUBLISH:
                activation.publish(member, proposal, baseline, note, tests);
                return mapper.view(member, proposal, activation.live(brand));
            case COMMENT:
                note = ReviewDiscussion.discuss(member, proposal, input, note);
                break;
            default:
                WorkflowTransitionPolicy.apply(proposal, member, action);
        }
        store.record(
                proposal,
                member,
                action.name(),
                note,
                action == ReviewAction.SAVE,
                tests,
                action == ReviewAction.COMMENT ? input.thread : null);
        return mapper.view(member, proposal, activation.live(brand));
    }
}
