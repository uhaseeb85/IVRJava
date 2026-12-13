package com.yourco.ivr.studio;

import static com.yourco.ivr.studio.Member.allow;
import static com.yourco.ivr.studio.Proposal.Input;
import static com.yourco.ivr.studio.ReviewChecks.check;
import static com.yourco.ivr.studio.ReviewChecks.text;

import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;

final class ReviewDiscussion {
    private ReviewDiscussion() {}

    static String discuss(Member member, Proposal proposal, Input input, String note) {
        Proposal.Thread thread;
        if (!text(input.thread)) {
            check(text(note), "Write a comment.");
            thread = new Proposal.Thread();
            thread.id = UUID.randomUUID().toString();
            thread.context = text(input.context) ? input.context : "General";
            thread.author = member.getEmail();
            thread.revision = proposal.content;
            thread.blocking = input.blocking;
            proposal.threads.add(thread);
            input.thread = thread.id;
        } else {
            thread =
                    proposal.threads.stream()
                            .filter(t -> t.id.equals(input.thread))
                            .findFirst()
                            .orElseThrow(() -> new IllegalArgumentException("Thread unavailable."));
            if (!text(note)) {
                allow(
                        member.admin()
                                || member.getEmail().equals(thread.author)
                                || !thread.blocking && member.technical());
                thread.resolved = !thread.resolved;
                note = thread.resolved ? "Resolved discussion" : "Reopened discussion";
            } else check(!thread.resolved, "Reopen this discussion to reply.");
        }
        Proposal.Reply reply = new Proposal.Reply();
        reply.author = member.getEmail();
        reply.date = Instant.now().toString();
        reply.text = note;
        thread.replies.add(reply);
        if (thread.blocking
                && !thread.resolved
                && Arrays.asList(RequestStatus.APPROVED, RequestStatus.FAILED)
                        .contains(proposal.status)) {
            proposal.technical = null;
            proposal.status = RequestStatus.VALIDATION;
        }
        return thread.context + " · " + note;
    }
}
