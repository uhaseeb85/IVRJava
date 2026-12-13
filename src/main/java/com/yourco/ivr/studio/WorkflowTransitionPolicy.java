package com.yourco.ivr.studio;

import static com.yourco.ivr.studio.ReviewChecks.check;

/** Applies a permitted decision. The coordinator owns validation and persistence. */
final class WorkflowTransitionPolicy {
    private WorkflowTransitionPolicy() {}

    static void apply(Proposal proposal, Member member, ReviewAction action) {
        String who = member.getEmail();
        switch (action) {
            case SUBMIT:
                proposal.submitted = proposal.content;
                proposal.business = member.technical() ? null : who;
                proposal.status =
                        member.technical()
                                ? RequestStatus.BUSINESS_REVIEW
                                : RequestStatus.SUBMITTED;
                break;
            case CLAIM:
                proposal.assignee = who;
                proposal.status = RequestStatus.IN_REVIEW;
                break;
            case RETURN:
                proposal.status = RequestStatus.CHANGES_REQUESTED;
                proposal.business = null;
                proposal.technical = null;
                break;
            case PROPOSE:
                proposal.status = RequestStatus.BUSINESS_REVIEW;
                break;
            case ACCEPT:
                proposal.business = who;
                proposal.status = RequestStatus.VALIDATION;
                break;
            case REVISE:
                proposal.status = RequestStatus.IN_REVIEW;
                proposal.business = null;
                proposal.technical = null;
                if (proposal.assignee == null && member.technical()) proposal.assignee = who;
                break;
            case APPROVE:
                check(proposal.business != null, "Business approval required.");
                proposal.technical = who;
                proposal.status = RequestStatus.APPROVED;
                break;
            case REJECT:
            case WITHDRAW:
            case REOPEN:
                if (action == ReviewAction.REJECT) proposal.status = RequestStatus.REJECTED;
                else if (action == ReviewAction.WITHDRAW) proposal.status = RequestStatus.WITHDRAWN;
                else proposal.status = RequestStatus.DRAFT;
                proposal.assignee = null;
                proposal.business = null;
                proposal.technical = null;
                break;
            default:
                throw new IllegalArgumentException("Unknown review action.");
        }
    }
}
