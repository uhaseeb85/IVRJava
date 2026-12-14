package com.yourco.ivr.studio;

import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.lookup.VerificationBindings;
import com.yourco.ivr.policy.PolicyWorkspace;
import com.yourco.ivr.policy.PolicyWorkspaceService;
import com.yourco.ivr.policy.PolicyWorkspaceService.Review;
import java.util.Arrays;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ChangeRequestMapper {
    private final PolicyWorkspaceService workspace;
    private final ProposalStore store;
    private final Accounts accounts;
    private final RuntimeConfirmation confirmations;
    private final VerificationBindings bindings;

    @Value("${studio.environment:Local}")
    private String environment;

    private final ReviewReadinessService readiness;

    NextStep nextStep(Member member, Proposal proposal, int version) {
        NextStep result = ReviewEligibilityPolicy.decide(member, proposal, version);
        if (proposal.status == RequestStatus.VERIFYING)
            result.pendingReaders = confirmations.pending(proposal.policy, proposal.activatedAt);
        return result;
    }

    ReviewResponse.Detail view(Member member, Proposal proposal, PolicyWorkspace baseline) {
        Review review = readiness.evaluate(proposal, baseline);
        ReviewResponse.Detail result =
                new ReviewResponse.Detail(
                        review,
                        environment,
                        proposal,
                        nextStep(member, proposal, baseline.getVersions().size()));
        result.formatOnly =
                Arrays.stream(TokenType.values())
                        .filter(t -> bindings.bindingFor(proposal.brand, t) == null)
                        .collect(Collectors.toList());
        if (!baseline.getVersions().isEmpty() && review.getIssues().isEmpty())
            result.regression =
                    workspace.evaluate(proposal.policy, baseline.latest().getScenarios());
        result.history = store.history(proposal.id);
        result.lastSeen = store.seen(proposal.id, member);
        result.participants =
                accounts.members(" WHERE status='ACTIVE'").stream()
                        .filter(user -> user.allows(proposal.brand))
                        .map(Member::getEmail)
                        .collect(Collectors.toList());
        if (member.technical())
            result.reviewers =
                    accounts.members(" WHERE status='ACTIVE' AND role<>'BUSINESS'").stream()
                            .map(Member::getEmail)
                            .collect(Collectors.toList());
        return result;
    }
}
