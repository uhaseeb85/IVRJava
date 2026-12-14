package com.yourco.ivr.studio;

import static com.yourco.ivr.studio.ReviewChecks.check;
import static com.yourco.ivr.studio.ReviewEligibilityPolicy.outdated;

import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.LevelRule;
import com.yourco.ivr.domain.config.TokenPath;
import com.yourco.ivr.exception.UnknownLookupServiceException;
import com.yourco.ivr.exception.UnsupportedTokenTypeException;
import com.yourco.ivr.lookup.LookupServiceRegistry;
import com.yourco.ivr.lookup.VerificationBinding;
import com.yourco.ivr.lookup.VerificationBindings;
import com.yourco.ivr.policy.PolicyScenarioResult;
import com.yourco.ivr.policy.PolicyWorkspace;
import com.yourco.ivr.policy.PolicyWorkspaceService;
import com.yourco.ivr.policy.PolicyWorkspaceService.Review;
import com.yourco.ivr.validator.TokenValidatorRegistry;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ReviewReadinessService {
    private final PolicyWorkspaceService workspace;
    private final TokenValidatorRegistry validators;
    private final VerificationBindings bindings;
    private final LookupServiceRegistry lookups;

    Review evaluate(Proposal proposal, PolicyWorkspace baseline) {
        baseline.setRevision(proposal.revision);
        baseline.setOutdated(outdated(proposal, baseline.getVersions().size()));
        baseline.setDraft(proposal.policy);
        baseline.setScenarios(proposal.scenarios);
        baseline.setStage(
                proposal.status == RequestStatus.APPROVED
                        ? PolicyWorkspace.Stage.APPROVED
                        : PolicyWorkspace.Stage.DRAFT);
        Review review = workspace.describe(baseline);
        if (review.getIssues().isEmpty() && proposal.policy.getLevelRules() != null) {
            for (TokenType token : requiredTokens(proposal.policy)) {
                try {
                    validators.resolve(proposal.brand, token);
                    VerificationBinding binding = bindings.bindingFor(proposal.brand, token);
                    if (binding != null
                            && !lookups.get(binding.getServiceId())
                                    .supportedTokens()
                                    .contains(token))
                        review.getIssues().add("Verification service does not support " + token);
                } catch (UnknownLookupServiceException ex) {
                    review.getIssues().add("No registered verification service for " + token);
                } catch (UnsupportedTokenTypeException ex) {
                    review.getIssues().add("No validator for " + token);
                }
            }
        }
        return review;
    }

    private Set<TokenType> requiredTokens(BrandAuthConfig policy) {
        Set<TokenType> tokens = EnumSet.noneOf(TokenType.class);
        for (LevelRule level : policy.getLevelRules().values()) {
            for (TokenPath path : level.getPaths()) {
                tokens.addAll(path.getRequiredTokens());
                if (path.getBackupTokens() != null)
                    path.getBackupTokens().values().forEach(tokens::addAll);
            }
        }
        return tokens;
    }

    List<PolicyScenarioResult> verify(
            Proposal proposal, PolicyWorkspace baseline, ReviewAction action) {
        check(!proposal.blocked(), "Resolve blocking comments before continuing.");
        Review evaluated = evaluate(proposal, baseline);
        check(evaluated.getIssues().isEmpty(), String.join(" ", evaluated.getIssues()));
        workspace.verify(baseline);

        if (!baseline.getVersions().isEmpty() && action == ReviewAction.SUBMIT) {
            check(
                    !proposal.policy.equals(baseline.latest().getPolicy())
                            || !proposal.scenarios.equals(baseline.latest().getScenarios()),
                    "Make a policy or scenario change before submitting.");
        }
        return evaluated.getProposed();
    }
}
