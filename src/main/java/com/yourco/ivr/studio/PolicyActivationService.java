package com.yourco.ivr.studio;

import static com.yourco.ivr.studio.ReviewChecks.check;

import com.yourco.ivr.policy.PolicyScenarioResult;
import com.yourco.ivr.policy.PolicyWorkspace;
import com.yourco.ivr.policy.PolicyWorkspaceService;
import com.yourco.ivr.registry.BrandRulesRegistry;
import com.yourco.ivr.service.BrandService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class PolicyActivationService {
    private final PolicyWorkspaceService workspace;
    private final BrandService brands;
    private final BrandRulesRegistry runtime;
    private final ProposalStore store;
    private final Accounts accounts;
    private final RuntimeConfirmation confirmations;

    @Value("${studio.environment:Local}")
    private String environment;

    PolicyWorkspace live(String brand) {
        return runtime.contains(brand) ? workspace.baseline(brand) : new PolicyWorkspace();
    }

    void recover(Member member, Proposal proposal, PolicyWorkspace baseline) {
        if (proposal.status == RequestStatus.ACTIVATING) {
            boolean installed = verified(proposal, baseline);
            proposal.status = installed ? deploymentStatus(proposal) : RequestStatus.FAILED;
            if (installed) proposal.activated = proposal.base + 1;
            store.record(
                    proposal,
                    member,
                    "RECOVER",
                    installed ? "Confirmed activation" : "Check release before retry",
                    false,
                    null);
        }
    }

    void confirm(Member member, Proposal proposal, PolicyWorkspace baseline) {
        check(verified(proposal, baseline), "The runtime advanced. Check the current version.");
        check(
                deploymentStatus(proposal) == RequestStatus.LIVE,
                "Still waiting for one or more runtime confirmations.");
        proposal.status = RequestStatus.LIVE;
        store.record(
                proposal,
                member,
                ReviewAction.CONFIRM.name(),
                "All configured readers confirmed the policy",
                false,
                null);
    }

    void publish(
            Member member,
            Proposal proposal,
            PolicyWorkspace baseline,
            String note,
            List<PolicyScenarioResult> tests) {
        String brand = proposal.brand;
        String action = ReviewAction.PUBLISH.name();
        check(
                proposal.business != null
                        && proposal.technical != null
                        && environment.equals(proposal.environment),
                "Confirm approvals and target environment.");
        Member business = accounts.find(proposal.business),
                technical = accounts.find(proposal.technical);
        check(
                business != null
                        && business.allows(brand)
                        && "ACTIVE".equals(business.getStatus())
                        && (business.admin() || !business.technical())
                        && technical != null
                        && technical.technical()
                        && "ACTIVE".equals(technical.getStatus()),
                "An approver no longer has access. Request a fresh review.");
        check(
                store.all(member).stream()
                        .noneMatch(
                                r -> brand.equals(r.brand) && r.status == RequestStatus.VERIFYING),
                "Confirm the previous release before activating another.");
        proposal.activatedAt = System.currentTimeMillis();
        proposal.status = RequestStatus.ACTIVATING;
        store.record(
                proposal,
                member,
                RequestStatus.ACTIVATING.name(),
                environment + " · " + note,
                false,
                tests);
        try {
            workspace.activate(proposal.id, member.getEmail(), baseline);
            check(verified(proposal, live(brand)), "Runtime verification failed.");
            proposal.status = deploymentStatus(proposal);
            proposal.activated = proposal.base + 1;
            note =
                    "Publisher verified v"
                            + proposal.activated
                            + " in "
                            + environment
                            + " · "
                            + note;
        } catch (RuntimeException ex) {
            proposal.status = RequestStatus.FAILED;
            action = RequestStatus.FAILED.name();
            note = "Activation could not be confirmed. Check the runtime and release history.";
        }

        store.record(proposal, member, action, note, false, tests);
    }

    private RequestStatus deploymentStatus(Proposal proposal) {
        return confirmations.pending(proposal.policy, proposal.activatedAt).isEmpty()
                ? RequestStatus.LIVE
                : RequestStatus.VERIFYING;
    }

    private boolean verified(Proposal proposal, PolicyWorkspace baseline) {
        return !baseline.getVersions().isEmpty()
                && proposal.id.equals(baseline.latest().getRequestId())
                && proposal.policy.equals(runtime.get(proposal.brand))
                && brands.listAll().contains(proposal.policy);
    }
}
