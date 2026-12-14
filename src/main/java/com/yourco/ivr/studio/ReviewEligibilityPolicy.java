package com.yourco.ivr.studio;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/** Pure decision shared by queue, detail and command validation. No database reads. */
public final class ReviewEligibilityPolicy {
    private ReviewEligibilityPolicy() {}

    public static boolean outdated(Proposal proposal, int liveVersion) {
        return liveVersion != proposal.base
                && !proposal.closed()
                && proposal.status != RequestStatus.VERIFYING
                && proposal.status != RequestStatus.ACTIVATING;
    }

    private static List<ReviewAction> availableActions(
            Member member, Proposal proposal, int liveVersion) {
        List<ReviewAction> actions = eligible(member, proposal);
        if (outdated(proposal, liveVersion)) {
            actions.retainAll(Arrays.asList(ReviewAction.WITHDRAW, ReviewAction.DISCARD, ReviewAction.COMMENT));
            if (proposal.owner.equals(member.getEmail())) actions.add(ReviewAction.REBASE);
        }
        return actions;
    }

    public static NextStep decide(Member member, Proposal proposal, int liveVersion) {
        NextStep data = new NextStep();
        boolean stale = outdated(proposal, liveVersion);
        data.actions = availableActions(member, proposal, liveVersion);
        data.outdated = stale;
        data.blocked = proposal.blocked();
        data.liveVersion = liveVersion;
        NextRole role = null;
        String actor = null, reason = null;
        if (stale) {
            role = NextRole.AUTHOR;
            actor = proposal.owner;
            reason = "BASELINE";
        } else if (proposal.blocked()
                && !proposal.closed()
                && proposal.status != RequestStatus.ACTIVATING
                && proposal.status != RequestStatus.VERIFYING) {
            List<Proposal.Thread> blockers =
                    proposal.threads.stream()
                            .filter(t -> t.blocking && !t.resolved)
                            .collect(Collectors.toList());
            role = NextRole.DISCUSSION;
            if (blockers.stream().map(t -> t.author).distinct().count() == 1)
                actor = blockers.get(0).author;
            data.blockingThread = blockers.get(blockers.size() - 1).id;
            reason = "DISCUSSION";
        } else {
            switch (proposal.status) {
                case DRAFT:
                case CHANGES_REQUESTED:
                    role = NextRole.AUTHOR;
                    actor = proposal.owner;
                    break;
                case SUBMITTED:
                case IN_REVIEW:
                    role = NextRole.DEVELOPER;
                    actor = proposal.assignee;
                    break;
                case BUSINESS_REVIEW:
                    role = NextRole.BUSINESS;
                    break;
                case VALIDATION:
                    role = NextRole.INDEPENDENT_APPROVER;
                    break;
                case APPROVED:
                case FAILED:
                case VERIFYING:
                    role = NextRole.RELEASE_OPERATOR;
                    break;
                default:
                    break;
            }
        }
        data.nextRole = role;
        data.nextActor = actor;
        data.attentionReason = reason;
        return data;
    }

    private static List<ReviewAction> eligible(Member member, Proposal proposal) {
        List<ReviewAction> actions = new ArrayList<>();
        boolean mine = member.getEmail().equals(proposal.owner);
        boolean dev = member.technical();
        boolean reviewer =
                dev && (proposal.assignee == null || member.getEmail().equals(proposal.assignee));
        boolean approver =
                !member.getEmail().equals(proposal.business)
                        && !member.getEmail().equals(proposal.editor);
        boolean stakeholder = member.admin() || !dev;
        if (proposal.closed()) {
            if (proposal.status != RequestStatus.LIVE && mine) actions.add(ReviewAction.REOPEN);
            return actions;
        }
        if (proposal.status == RequestStatus.VERIFYING) {
            if (member.technical()) actions.add(ReviewAction.CONFIRM);
            return actions;
        }
        if (proposal.status == RequestStatus.ACTIVATING) return actions;
        actions.add(ReviewAction.COMMENT);
        if (mine) actions.add(ReviewAction.WITHDRAW);
        if (dev
                && !Arrays.asList(RequestStatus.APPROVED, RequestStatus.FAILED)
                        .contains(proposal.status)) actions.add(ReviewAction.ASSIGN);
        switch (proposal.status) {
            case DRAFT:
            case CHANGES_REQUESTED:
                if (mine)
                    Collections.addAll(
                            actions,
                            ReviewAction.SAVE,
                            ReviewAction.SUBMIT,
                            ReviewAction.DETAILS,
                            ReviewAction.DISCARD);
                break;
            case SUBMITTED:
                if (reviewer)
                    Collections.addAll(
                            actions, ReviewAction.CLAIM, ReviewAction.RETURN, ReviewAction.REJECT);
                break;
            case IN_REVIEW:
                if (reviewer) {
                    Collections.addAll(
                            actions, ReviewAction.SAVE, ReviewAction.RETURN, ReviewAction.REJECT);
                    if (proposal.business == null) actions.add(ReviewAction.PROPOSE);
                    else if (approver) actions.add(ReviewAction.APPROVE);
                }
                break;
            case BUSINESS_REVIEW:
                if (stakeholder && !member.getEmail().equals(proposal.editor))
                    Collections.addAll(
                            actions, ReviewAction.ACCEPT, ReviewAction.REVISE, ReviewAction.REJECT);
                break;
            case VALIDATION:
                if (dev && approver)
                    Collections.addAll(
                            actions,
                            ReviewAction.APPROVE,
                            ReviewAction.RETURN,
                            ReviewAction.REJECT);
                if (reviewer) actions.add(ReviewAction.REVISE);
                break;
            case APPROVED:
            case FAILED:
                if (dev && !member.getEmail().equals(proposal.business))
                    Collections.addAll(actions, ReviewAction.PUBLISH, ReviewAction.REVISE);
                break;
            default:
                break;
        }
        return actions;
    }
}
