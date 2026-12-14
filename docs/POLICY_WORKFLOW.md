# Follow a change from draft to release

A business author starts a request on an existing policy or creates a new brand. A technical author can also start a request. Both use the same editor. The server computes the available actions for each signed-in member.

```mermaid
flowchart TD
  D[DRAFT] -->|Business submits| S[SUBMITTED]
  S -->|Claim| R[IN_REVIEW]
  R -->|Return with reason| C[CHANGES_REQUESTED]
  C -->|Resubmit| S
  R -->|Unchanged and eligible| A[APPROVED]
  D -->|Technical author submits| B[BUSINESS_REVIEW]
  D -->|Owner discards| X[DISCARDED]
  C -->|Owner discards| X
  R -->|Edit and propose| B
  B -->|Request revision| R
  B -->|Accept| V[VALIDATION]
  V -->|Independent approval| A
  A -->|Blocking comment| V
  A -->|Publish| P[ACTIVATING]
  P -->|Readers pending| W[VERIFYING]
  W -->|Confirm receipts| L[LIVE]
  P -->|All confirmed| L
  P -->|Installation unconfirmed| F[FAILED]
```

## Example with three participants

1. An author submits revision 3. A developer claims it. The claim advances the request revision. The content remains the author's. An eligible developer may approve unchanged business content.
2. Instead, the developer edits the policy. [ProposalStore.record](../src/main/java/com/yourco/ivr/studio/ProposalStore.java) records the editor and clears both sign-offs. The developer proposes the new content. The author accepts. A different eligible developer or administrator must give technical approval. Assignment alone cannot make the editor independent.
3. Open [WorkflowDecisionTest](../src/test/java/com/yourco/ivr/studio/WorkflowDecisionTest.java) at `editedContentRequiresBusinessAndIndependentTechnicalDecisions`. Stop at [ReviewEligibilityPolicy.decide](../src/main/java/com/yourco/ivr/studio/ReviewEligibilityPolicy.java). Compare member email with `editor`, `business` and `assignee`. Inspect `actions` on the response envelope. The nested `request` contains persisted state.
4. [Workflow.change](../src/main/java/com/yourco/ivr/studio/Workflow.java) checks the request revision and the current published version. A newer request revision requires reload. A newer baseline requires comparison and author rebase. Rebase keeps the proposal, resets assignment and approvals and records a new content revision. It does no automatic merge.
5. [ReviewReadinessService](../src/main/java/com/yourco/ivr/studio/ReviewReadinessService.java) checks unresolved blockers, validation, token support and scenario results. An action can be available while a readiness check still prevents submission. [ReviewDiscussion](../src/main/java/com/yourco/ivr/studio/ReviewDiscussion.java) clears technical approval for new unresolved blockers on approved or failed requests.

## Installation and recovery

[PolicyActivationService](../src/main/java/com/yourco/ivr/studio/PolicyActivationService.java) rechecks approvals, environment and outstanding verification. It records ACTIVATING before [PolicyWorkspaceService.activate](../src/main/java/com/yourco/ivr/policy/PolicyWorkspaceService.java) installs the policy. The publisher compares request ID, registry and file contents. Configured readers can still be pending. CONFIRM checks evidence without reinstalling. Reopening an interrupted ACTIVATING request reconciles the installed state and journals RECOVER. Inspect the release history before retrying a failed installation.

The Studio controller uses Workflow. The older `PolicyWorkspaceService.change` method supports the earlier workspace stages and their [compatibility tests](../src/test/java/com/yourco/ivr/PolicyWorkspaceIntegrationTest.java). Keep existing draft, version and recovery data readable. Add current review behavior in [WorkflowTransitionPolicy](../src/main/java/com/yourco/ivr/studio/WorkflowTransitionPolicy.java) and eligibility tests.

## Discarding a draft

`DISCARD` is offered to the owner of a `DRAFT` or `CHANGES_REQUESTED` request, including when its baseline is outdated. Unlike `WITHDRAW` it does not require a note and removes the request from every queue. `ProposalStore.discard` appends a `DISCARD` journal entry (so activity history keeps the audit trail) and deletes the request row. `PolicyWorkspaceService.discardDraft` then drops the pending policy: a brand that was never published loses its whole workspace row and disappears from Brands, while a published brand returns to its live policy and stays available for new changes. Local unsaved edits are not involved — the editor reloads the server document afterwards.

## Save contract

[useWorkspace](../src/main/ui/src/studio/useWorkspace.ts) waits 550 ms after an edit and permits one request at a time. [Draft state](../src/main/ui/src/domain/policy/draft.ts) keeps the displayed document, the acknowledged snapshot and up to 50 undo entries. A response acknowledges the submitted snapshot. A newer edit stays pending. Errors pause automatic saving until retry or reload. A confirmed discard loads the server document and clears local undo history. See the [two-tab exercise](TROUBLESHOOTING.md).
