# IVR Studio navigation and workflow implementation plan

**Status** — Proposed for implementation. This document describes the target experience and how to deliver it in six independently testable changes.

## 1. Product direction

Keep one workspace for business authors, developers and admins. Everyone reviewing a request should see the same policy revision, business interpretation, test evidence and conversation. The signed-in member's permissions determine which actions and technical tools appear.

At every point, a person should be able to answer four questions without opening another page. Which brand and request am I looking at? Is this live or proposed? What can I do now? Who acts next?

**First release priority** — Make it easy to resume an existing change and complete a handoff. A business user returning to edit one risk condition should be able to open the right draft in one click from Home, without repeating onboarding or creating another request.

### Three journeys to design and test

| Journey | Entry and steps | Successful outcome |
|---|---|---|
| Existing brand | Brands → find BRAND_A → Resume draft or Start a change → adjust a risk condition → Test → Review → Submit for review | The saved request shows its title, revision and next reviewer. Live calls still use the published version. |
| New brand | New brand → guided setup, copy or import → first-release overview → configure applicable steps → test a named scenario → submit | One request exists before version 1. Leaving and returning resumes that request. No page suggests the brand is already live. |
| Developer changes a requirement | Review queue → claim → compare and edit → send to business → business reviews the difference and accepts or requests changes → independent approval → activate → verify | Participants can trace the original intent to the released behavior. Only the confirmed version is marked live. |

If a developer makes no edits and is eligible to approve, keep the existing direct approval path. A developer-authored submission goes to business review. Avoid adding a redundant handoff to either path.

### Worked example for the pilot

Use an isolated copy of `RISK_DEMO` and a fictional business requirement. “For active callers who otherwise qualify for elevated access, select Elevated only when Device Trust is HIGH. Select Standard when Device Trust is LOW or missing.” Hold the other qualifying inputs constant. The demo already requires HIGH for elevated access. This exercise changes the initial level selection so it agrees with that requirement.

1. The business author records the requirement in the request, sets the signal default and defines the level selection rule. The editor shows a plain-language interpretation beside it.
2. The author defines three named scenarios for LOW, missing and HIGH. Check the selected level as well as the effective target, since a later risk check can mask a wrong initial selection. Set expectations independently of the engine's actual result. The UI may suggest cases but must never overwrite expected outcomes when a rule changes.
3. During review, have the developer make an intentional test edit that changes the missing-signal outcome. The missing-signal scenario should fail and link directly to the affected setting. Correct it before sending the revision to business.
4. Have the developer make a valid change to a path description. The business reviewer should see the exact wording change, the original requirement and all three passing outcomes together. If a developer also edits an expected result, flag that difference separately from the policy change.
5. Ask an independent approver to locate the accepted revision, inspect the evidence and trace the resulting release back to the original request. This completes the pilot only after confirmation in the test environment.

## 2. Navigation and page responsibilities

| Destination | What the user comes here to do |
|---|---|
| Home | See work needing attention, resume drafts, see who is holding up a request, start a change or onboard a brand. |
| Brands | Find a brand, see what is live and distinguish open work from published configuration. |
| My change requests / Review queue | Search and filter all permitted requests. Default business users to their own work, with a visible way to see all accessible work and requests awaiting their response. Default technical reviewers to actionable reviews. |
| Notifications | Open a specific request, discussion or access decision. Keep unread state separate from workflow progress. |
| Activity history | Search events across permitted brands. Within a request, label its own timeline **Request history** and distinguish **Published versions**. |
| Call simulator / Operations | Preserve developer and admin tools for calls, sessions, transfers and lookup services. Keep them separate from tests against a proposed revision. |
| Deployments | Give technical users a filtered view of approved, activating, verifying, failed and live requests. Reuse the queue and open the same Review page for activation. |
| Administration | Keep People & access for admins and Access requests for delegated approvers. Respect existing access checks for direct links and search. |

Use the same names in the sidebar, breadcrumbs, browser title, search results, empty states and links. Keep Notifications and Activity history available to technical users. Show one selected main destination and one selected brand step.

### Request header example

> **BRAND_A · Change high-risk caller verification**<br>
> CR-1042 · Revision 3 · Proposed changes to live v7 · Saved<br>
> **Waiting for business review**<br>
> The developer changed the fallback path for elevated authentication.<br>
> **Review developer changes** · Discussion (1 unresolved) · Request history

This example uses illustrative data. Generate summaries from actual field differences or show the author's note. If the app cannot describe a difference reliably, show a count and link to the comparison. Never infer the reason for a change.

## 3. Delivery sequence

### Phase 1 · Make the next action consistent

**Problem** — The queue currently uses `Proposal.actions()` directly. The detail view further restricts actions when the live version advances. The queue can therefore direct someone to approve a request that first needs a new baseline. The assigned reviewer can also be ineligible for independent approval.

1. Extract the shared availability rules from `Workflow.view()` and `Proposal.actions()`. Use them for the queue, detail response and action validation. Preserve the server's role, scope, revision, approval and activation checks.
2. Extend the existing request summary and detail responses with the same compact next-step information. Proposed fields are `nextRole`, `nextActor` when known, `outdated` and `attentionReason`. Keep `assignee` as the assigned reviewer. Use a role when several people are eligible.
3. Read live version metadata once per distinct brand for the queue. Avoid loading every revision, executing scenarios or calculating full policy differences for list rows. Recheck readiness on detail and on every decision.
4. Add one TypeScript helper that turns status, allowed actions and known blockers into a label, destination and primary action. Share it across Home, Brands, queue rows and the request header. Unknown states get a safe **View request** link.
5. Separate **Needs my attention**, **Available to review**, and **Waiting on others**. A request open to any reviewer should not look personally assigned to every developer. A blocking conversation should point to the thread and identify who can resolve it.

| Current state | Primary experience for an eligible user | What others see |
|---|---|---|
| Draft / Changes requested | Resume draft or review feedback, then submit | Waiting for author |
| Submitted | Start technical review | Assigned reviewer or available for review |
| In review | Review submission, approve unchanged work if eligible, or send edits to business | Waiting for technical review |
| Business review | Review developer changes, accept or request revisions | Waiting for business decision |
| Validation | Review and approve as an independent developer or admin | Waiting for independent approval, with an explanation for the editor |
| Approved | Review activation details | Ready for activation |
| Activating / Verifying | See progress and pending confirmations. Confirm only when permitted | Activation in progress |
| Failed | Inspect runtime and release history before any permitted retry | Activation needs attention |
| Live / Rejected / Withdrawn | View outcome, history and permitted follow-up actions | Recorded outcome and reason |

Pending saves, newer revisions, stale baselines and blocking threads take precedence over an ordinary forward action. Keep comments and other permitted recovery options reachable. Never convert a navigation click into an approval or activation.

**Exit check** — Using the same user and revision, queue and detail agree on the next task. A second request going live changes the first request's guidance to baseline comparison. Editing developers never see themselves as the required independent approver.

### Phase 2 · Make opening and resuming a brand predictable

1. Centralize URL creation and parsing in `lib/navigation.ts`. Consolidate the separate request-link builders in `App.tsx`, `lib/staff.ts`, `Brands.tsx` and `PolicyStudio.tsx`. Preserve existing bookmarks, browser history and direct links such as `#library/BRAND_A/signals?request=CR-1042`.
2. Replace the misleading **Edit policy** link. Use the following rules for brand cards and the live overview.

| Brand context | Primary action | Secondary actions |
|---|---|---|
| Published, no open work | Start a change | View live policy, copy brand |
| One editable request | Resume draft, with request title | View live policy, start a separate change if permitted |
| One request under review | Review changes or view progress according to permissions | View live policy, discussion |
| Multiple open requests | Choose request, showing title, status, owner and last update | View live policy, explicitly start a separate change |
| First release pending | Resume or view the existing request | Show first-release status and owner |
| Legacy draft | Continue as request | Identify the source draft before conversion |

3. Use existing creation operations. Collect a meaningful title and optional note, explain when another request exists, disable repeat clicks while saving and navigate using the returned ID. A page visit, refresh or Back action must never create a request.
4. Preserve request identity across policy steps. When switching brands from within a request, clear the old request, selected level, thread and rule. Open the new brand overview or its first-release overview. Never silently select the first of multiple requests.
5. Preserve unsaved-change protection for the sidebar, search, brand switcher and browser Back. An invalid or inaccessible request should show a recovery link to Brands or the queue without showing another policy in its place.

**Exit check** — Resume the intended draft from a brand with two requests, refresh, switch brands from Discussion and use Back. Each screen shows the expected brand, version and request. Request counts remain unchanged.

### Phase 3 · Put the handoff and decision in view

1. Combine the existing studio header and review banner into one persistent, compact header. Show brand, live version or first-release status, request title, revision, save state, next responsible person or group and one prominent action.
2. Rename **Review & activate** to **Review**. From an editing step, take users to the relevant comparison or readiness check. On Review, place the decision and any reason it is blocked near the top. Preserve required notes for return, rejection, revision and withdrawal.
3. Default business reviewers to the submitted version versus the current proposal. Default technical reviewers to live versus proposed. For a first release, show the proposed behavior and test evidence without inventing a live baseline. Retain earlier and last-seen comparisons.
4. Summarize changed authentication paths, required and backup tokens, risk conditions, fallback behavior and affected tests in business language. Keep raw configuration and implementation details available to technical users. Link each change to its editor or related discussion where possible.
5. After every decision, replace the generic success message with the recorded outcome and next step. Refresh counts and preserve a return link to the originating queue and filters.
6. For activation, show environment, brand, version, approvals, test results and effect on new versus current calls. Require an explicit confirmation. Distinguish an accepted activation attempt from confirmed runtime availability. Do not automatically retry an uncertain outcome.

**Exit check** — A business reviewer can identify what changed and respond without reading JSON. A developer can tell why approval is unavailable. A failed or pending activation never appears as live.

### Phase 4 · Separate Home from the full queue

1. Split the shared `Work.tsx` layout into a focused Home and a searchable queue. Reuse request rows, status labels and the Phase 1 helper.
2. Business Home prioritizes returned changes, requests awaiting business review and recent drafts. Developer Home prioritizes assigned reviews, eligible independent approvals and activation problems. Show pending access decisions only to authorized members.
3. Include **New brand**, **Change a brand** and **Resume**. Derive recent work from accessible requests. Remember the last valid editing step per signed-in member and request for this browser session. Store only navigation identifiers and clear them on sign-out. Fall back to Overview when unavailable.
4. Preserve search, brand, status, ownership and sort in queue navigation. Make Deployments a preset of that same view. Show clear empty states with an appropriate next action. Distinguish a loading error from an empty queue.
5. Link notifications to the exact request and relevant discussion when identifiable. If a thread is unavailable, open the request with an explanation. Keep request history and overall activity distinct.

**Exit check** — A business user resumes a saved draft in one click from Home. A reviewer opens a filtered item and returns to the same results. No work is counted twice within the same attention list.

### Phase 5 · Guide policy authoring without forcing a wizard

Promote existing policy sections into a consistent journey. Keep direct navigation for experienced users and provide a suggested next step for first-time authors.

| Step | User question | Implementation |
|---|---|---|
| Overview | What am I changing and what remains? | Show the request goal, live baseline, progress and links to unresolved items. |
| Tokens | What can a caller provide? | Surface the catalog, usage and links to add supported tokens to paths. Explain technical dependencies for new validator types. |
| Risk signals | What information changes the outcome? | Surface built-in and configured signals, missing-value behavior and links to conditions using each signal. |
| Auth levels | What must the caller prove? | Reuse level and path editors for primary and backup tokens, order, retry limits and fallback paths. Use **Identification** for identity-only brands. |
| Rules | When does each level apply? | Show ordered conditions, default behavior and the effect of IVR-selected levels. Preserve access to the conditions index. |
| Flow | How does a call proceed? | Use the same policy document. Link nodes back to the matching condition, level or path. |
| Test | Does this meet the business requirement? | Show scenario expectations alongside actual outcomes, affected paths and failures. Keep the live call simulator separate. |
| Review | What will go live and who decides? | Reuse the comparison, discussion, test evidence, decisions and history from Phase 3. |

Use a single step definition for labels, URLs, applicability and completion. Derive **Needs attention**, **Ready**, **Optional** and **Not applicable** from the current document and server checks. Visiting a screen does not complete it. Avoid mandatory risk rules for brands that do not need them. Retain the existing requirement for at least one named, passing acceptance scenario and resolve all failing scenarios before submission.

Keep the current guided setup, copy and import entry points in `Onboard.tsx`. After creation, show what setup already configured and suggest the first unresolved task. Avoid a second round of data entry. A policy change must refresh test and review evidence. Preserve autosave, undo, redo and stale-save recovery across steps.

**Exit check** — Complete guided, copied and imported first releases. Edit an existing risk rule without revisiting unrelated steps. Verify identity-only and IVR-selected configurations can reach review without irrelevant requirements.

### Phase 6 · Validate and release

- Test the full journey with keyboard navigation, visible focus, screen-reader labels, non-color status text, narrow layouts and 200% zoom. Collapse the step list into an accessible selector when space is limited. Keep actions and errors visible without covering the editor.
- Run the scenario matrix below against isolated test brands and accounts. Use synthetic data and keep raw caller token values out of logs, analytics and test artifacts.
- Pilot with business authors, developers and an independent approver. Start with existing brands, then first releases. Capture wrong turns, duplicate drafts, requests for help and uncertainty about whether changes are live.
- Roll out the additive server response first, then the UI in phase order. Keep old links working throughout. If a navigation change causes a regression, restore the previous UI bundle while retaining saved requests, decisions and live configurations.

## 4. Engineering and verification checklist

| Area | Main files | Coverage to add |
|---|---|---|
| Workflow and permissions | `studio/Workflow.java`, `Proposal.java`, `api/PolicyStudioController.java`, `lib/staff.ts` | Expand `CollaborationIntegrationTest` and `collaboration.test.mjs` for action parity, independent approval, stale proposals and blockers. |
| Navigation and draft safety | `App.tsx`, `lib/navigation.ts`, `pages/Brands.tsx`, `studio/useWorkspace.ts` | Extend `navigation.test.mjs` for reload, old links, cross-brand switches and request selection. Exercise browser Back and unsaved edits in a browser. |
| Handoffs and queue | `pages/PolicyStudio.tsx`, `studio/Collaboration.tsx`, `studio/Review.tsx`, `pages/Work.tsx` | Test role-specific actions, comparisons, reason requirements, notification links, filtering and completion messages. |
| Guided editing | `pages/Onboard.tsx`, `studio/Library.tsx`, `Rules.tsx`, `Flow.tsx`, `Scenarios.tsx` | Expand onboarding and policy review tests for applicable steps, preserved configuration and test failures. |

**Browser acceptance matrix**

| Case | Required evidence |
|---|---|
| Edit a published brand with two requests | Correct draft opens, live version stays unchanged and no extra request is created. |
| Return, revise and resubmit | Author sees the reason and relevant discussion. Both roles see the revised content and history. |
| Developer edits, business accepts | The editor cannot independently approve. An eligible third person can approve the accepted revision. |
| Another request goes live / another user saves | The stale baseline and newer request revision have distinct recovery instructions. Unsaved work is never silently discarded. |
| Blocking comment or failing scenario | The next action explains the blocker and links to the correct discussion or test. Resolving it refreshes readiness. |
| Activation succeeds, waits or fails | Progress, pending confirmations and failure recovery match server state across refresh. Only confirmed activation shows Live. |
| Restricted member or expired access | Hidden tools stay inaccessible through old links, browser history, search and notifications. |

**Definition of done for each change** — Add regression tests for changed behavior. Run `npm test` and `npm run build` from `src/main/ui` and `mvn test` from the repository root. Exercise affected browser journeys. Update `README.md` and `IVR_Auth_Engine_Technical_Spec.md` with shipped behavior and any contract changes. Document new configuration in `application.properties` if introduced.

**Proposed pilot targets** — At least 90% of observed tasks completed without coaching, no accidental duplicate requests or activations, and every participant able to identify the current version and next responsible role before a handoff. Report participant counts alongside percentages. Treat any confusion between live and proposed changes as a release blocker.

### Local release verification

| Check | Evidence |
|---|---|
| Browser, existing brand | Opened a named draft, resumed its Risk signals step from Home, verified that a blocking discussion disabled submission, and used Back to return to the original request after switching brands. |
| Browser, first release | Created an identification-only request as a business user, approved it as a technical user, observed confirmed activation and returned to the filtered review queue. |
| Browser, alternate onboarding | Copied a published identification-only brand with its passing scenario. Imported a standalone policy and verified that the first-release checklist directed the author to add an acceptance scenario. |
| Browser, keyboard | Activated **Skip to content** with Enter and verified focus reached the main workspace. |
| Automated checks | The full Java and UI suites passed. Checks cover independent approval, queue and request action parity, stale baselines, route recovery, import behavior, policy comparisons and runtime receipts. |
| Local rollout | The preview on port 8183 serves the updated UI and backend using its existing SQLite and brand files. The previous preview index and a database snapshot are in the local rollout backup. |

For the team pilot, use the worked example above. Ask each participant to navigate from their actual role's Home page. Record the task, outcome, wrong turns, requests for help and the participant's description of the live version and next owner. The browser checks used isolated synthetic accounts. They do not substitute for a team pilot or a full assistive-technology session.

For the local UI rollback, restore the backed-up index to the preview's static directory. Keep the existing bundles and database so open requests and release history remain available.

## 5. Scope and sequencing decisions

Ship Phases 1–3 together as the first user-facing milestone. They address the highest-risk confusion around choosing a draft and handing off a decision. Phases 4 and 5 can proceed independently after the shared navigation and action rules are stable. Use Phase 6 checks throughout development and repeat them before wider rollout.

This plan assumes the current React, Spring Boot and SQLite architecture, existing approval policy and configuration-driven runtime. It requires no new database, separate role-specific app, or change to the IVR authentication engine. A new token validator, a new risk provider or a change to approval policy remains a separate engineering decision.
