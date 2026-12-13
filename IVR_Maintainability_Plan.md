# Making IVR changes understandable for junior engineers

**Implementation update** — The six engineering stages are implemented. Start with the [contributor guide](docs/DEVELOPER_GUIDE.md) for the current file map and verification commands. The assessment and estimates below describe the original baseline.

| Stage | Evidence |
|---|---|
| First hour | [Developer guide and independent assessment worksheet](docs/DEVELOPER_GUIDE.md), disposable sandbox launcher |
| Tooling | [CI](.github/workflows/verify.yml), strict TypeScript, scoped Prettier and Spotless |
| Review tests | [Independent decision tests](src/test/java/com/yourco/ivr/studio/WorkflowDecisionTest.java) and [shared examples](src/test/resources/review-examples.json) |
| Workflow | [Eligibility, readiness, transition and recovery guide](docs/POLICY_WORKFLOW.md) |
| Editor | [Domain modules](src/main/ui/src/domain), [components](src/main/ui/src/features/policy-editor) and [editor tests](src/main/ui/tests/policyEditor.test.mjs) |
| Runtime | [Validation modules](src/main/java/com/yourco/ivr/service/brand) and [preview versus live walkthrough](docs/AUTHENTICATION_FLOW.md) |

Local checks on JDK 17 and Node 22.13.0 passed with 197 Java tests and 28 UI tests, up from 184 and 21. The JDK 8 CI run and the independent two-engineer exercise still need results. The [browser exercise](docs/TROUBLESHOOTING.md) is a manual check.

## Assessment

A junior engineer can follow a self-contained risk test, inspect a brand policy and make a supervised change to an existing editor. I would pair them with an experienced reviewer for changes to approval rules, activation, session progression or the interpretation of a risk signal. Those tasks require reconstructing decisions across multiple files and understanding when persisted state changes.

The first goal is for an engineer with an editor, the repository and its test commands to explain a caller outcome, locate the owner of a rule, make a small change and demonstrate its effects. Measure this with new contributors. The assessment below is based on reading the project and checking its tooling.

**Recommended first milestone** — Complete steps 1–3 before changing approval or runtime code. A junior engineer can start by verifying the reading guide, removing the unused declarations and writing a test for a returned request. An experienced reviewer should confirm the expected outcome before the implementation is moved.

| Task | Current difficulty | What makes the task easier or harder |
|---|---|---|
| Explain a caller outcome | Moderate | The sample policy and expected results are concrete. Correctly distinguishing the selected, effective and achieved levels requires reading both the engine and preview. |
| Adjust policy settings for one brand | Moderate | Most settings are declarative. The reader must distinguish a proposed revision from a published policy and understand the effect on existing sessions. |
| Add a validation rule and surface the error | High | The 758-line brand service contains validation, directory loading, import, persistence and registry updates. Studio adds more checks. |
| Explain a missing action or change an approval rule | High | Status, eligibility, stale baselines, blocking comments, assignment, readiness and button labels live in different places. Two Java services contain similar transition names. |
| Extend the policy editor | High | Eight UI modules import types from a 938-line page that also owns forms and policy transformations. |
| Change runtime progression or activation | High | State transitions involve persistence, fallback paths, concurrent requests and runtime confirmation. Preserve those behaviors with explicit tests before moving code. |

## Reading guide for the current repository

### Start with a scenario and predict the result

Open [the RISK_DEMO policy](config/brands/risk_demo.json) and [its acceptance scenarios](src/main/resources/policy-scenarios/risk-demo.json). Find **At the threshold with missing device trust**. Write down what the first matching rule selects, what the level requirements permit and what the completed verification path achieves.

| Observation | Expected answer | Where to verify it |
|---|---|---|
| Initial selection | ELEVATED | The ordered decision rules and the supplied party and risk facts |
| Missing device trust | LOW | The brand's configured default for DEVICE_TRUST |
| Effective target | STANDARD | Elevated requires high device trust. The brand caps the target at an eligible level. |
| Completed journey | STANDARD on `standard-account-pin` | The scenario's expected outcome and the runner's actual result |

Now compare **At the threshold with high device trust**. Its selected, effective and achieved levels are all ELEVATED. This pair illustrates why checking the final level alone can miss a change in decision logic.

Run the existing scenario checks from the repository root. The first verifies the missing signal, its source and the unmet condition. The second compares the Studio preview with the call API.

```powershell
mvn test "-Dtest=PolicyStudioIntegrationTest#shippedScenariosPassAndPreviewDoesNotCreateSessions"
mvn test "-Dtest=PolicyStudioIntegrationTest#previewMatchesPromptsAndOutcomesFromAuthenticationApi"
```

For a debugger walkthrough, start in that test, then step through [PolicyScenarioRunner.evaluate](src/main/java/com/yourco/ivr/policy/PolicyScenarioRunner.java) and [AuthPolicyApplier.applyOnPartyResolved](src/main/java/com/yourco/ivr/engine/AuthPolicyApplier.java). Inspect the selected level, applied limits, effective target and path ID. Use synthetic scenarios. Keep raw caller token values out of logs, screenshots and fixtures.

### Follow a change from business intent to release

| Question | Read in this order | What to look for |
|---|---|---|
| Where does the business user edit a rule? | [PolicyStudio](src/main/ui/src/pages/PolicyStudio.tsx) → [Rules](src/main/ui/src/studio/Rules.tsx) → [useWorkspace](src/main/ui/src/studio/useWorkspace.ts) | The editable document, pending save and server revision |
| Where does the change enter Java? | [studioRequest](src/main/ui/src/lib/policyReview.ts) → [PolicyStudioController](src/main/java/com/yourco/ivr/api/PolicyStudioController.java) → [Workflow.change](src/main/java/com/yourco/ivr/studio/Workflow.java) | Identify the brand, request ID, requested action and revision. START and RESTORE use Workflow.start. |
| Who can act? | [ReviewEligibilityPolicy.decide](src/main/java/com/yourco/ivr/studio/ReviewEligibilityPolicy.java) → [requestTask](src/main/ui/src/lib/requestTask.ts) → [Decision](src/main/ui/src/studio/Decision.tsx) | Compare the user's eligibility with readiness checks. A permitted action can still require a passing scenario, a reason or resolution of a blocker. |
| Where is the revision recorded? | [ProposalStore.record](src/main/java/com/yourco/ivr/studio/ProposalStore.java) → [Journal.append](src/main/java/com/yourco/ivr/studio/Journal.java) | Compare the request revision with the last content revision. A comment can advance the former. A content edit also clears sign-offs. |
| When does it reach callers? | Workflow.change, PUBLISH branch → [PolicyWorkspaceService.activate](src/main/java/com/yourco/ivr/policy/PolicyWorkspaceService.java) → [BrandService.save](src/main/java/com/yourco/ivr/service/BrandService.java) → [RuntimeConfirmation](src/main/java/com/yourco/ivr/studio/RuntimeConfirmation.java) | Follow the local installation and configured reader receipts separately. Find the point at which the request becomes LIVE. |

Three numbers matter. **Request revision** detects a stale edit. **Content revision** identifies the policy and scenarios being reviewed. **Base version** identifies the published release that the proposal started from. An author can have the latest request revision while still needing to compare a newer published release.

For a live call, begin at [AuthenticateController.handle](src/main/java/com/yourco/ivr/api/AuthenticateController.java). Follow START into [AuthenticateService.start](src/main/java/com/yourco/ivr/service/AuthenticateService.java), then party resolution, AuthPolicyApplier and [AuthEngine.evaluateProgress](src/main/java/com/yourco/ivr/engine/AuthEngine.java). For a later token submission, follow SUBMIT_TOKEN into AuthEngine and [AttemptCoordinator](src/main/java/com/yourco/ivr/engine/AttemptCoordinator.java). Use the existing [risk policy unit tests](src/test/java/com/yourco/ivr/risk/RiskPolicyEngineTest.java) as examples of focused, readable specifications.

## Implementation sequence

Each numbered item is a separate reviewable pull request or a small series when indicated. Keep public API fields, stored JSON, existing links, approval policy and runtime decisions compatible. Document intentional behavior changes separately and include regression tests.

### 1. Give new contributors a reliable first hour

**Priority 1 · Suitable for a junior engineer with a reviewer**

- Add a short contributor entry point near the top of [README](README.md). Link to the reading guide, current architecture, glossary, troubleshooting and the focused test commands. Keep detailed domain reference material in the [technical specification](IVR_Auth_Engine_Technical_Spec.md).
- Reconcile the README's Node 18 prerequisite with the installed Vite requirement and the test command. Use Node 22.13 as the initial verified development baseline. Record the Java 8 target separately from JDKs actually tested. Verify a clean build on the supported JDK before claiming compatibility.
- Document the default Spring port 8081, Vite port 5173, the optional local preview on 8183 and their database and configuration sources. Provide a repeatable local test launch using disposable configuration and a separate database. Explain how to tell which bundle is running and where to make source edits.
- Clarify which tests use isolated databases. The default test properties use a fixed SQLite path while the collaboration test overrides it. Distinguish unit tests, integration tests and the browser exercise.
- Add a plain-language glossary covering brand, party, token type, slot, backup, fallback path, risk signal, waiver, selected level, effective target, achieved level, request, content revision and release. Link each term to a single example.

**Done when** a new contributor can open a fresh checkout, run the two-scenario exercise, identify the applicable code and point to the correct test without instructions from the author.

### 2. Establish a small, repeatable safety check

**Priority 1 · Junior engineer can own the tooling changes**

- Capture the current results of the Java suite, UI tests and production build. Add a CI workflow using existing Maven and npm commands, with explicit JDK and Node versions. Include dependency installation from the lockfile. Make the failure output identify the failing layer and the local rerun command.
- Fix the five unused declarations found by the stricter TypeScript check in ActiveSessions, LookupServices, TransferPolicies and Collaboration. Enable strict checking and unused-local and unused-parameter checks in [tsconfig.json](src/main/ui/tsconfig.json) after the baseline passes. Add a type-check script that leaves generated assets untouched.
- Choose one formatter per language with repository settings. Apply it to files touched in each extraction. Isolate mechanical formatting from behavior changes. Expand nested conditionals, multiple mutations per line and short names such as `p`, `m` and `w` where they carry business meaning.
- Document the current committed static-output convention. Build CI verification assets into a temporary directory. Keep the production bundle update identifiable during review so generated files do not obscure source changes.

**Done when** a contributor can reproduce CI locally, and a deliberate type error or broken scenario causes the corresponding check to fail. Revert the deliberate failure before merging.

### 3. Make the review workflow testable one decision at a time

**Priority 1 · Pair a junior engineer with a workflow maintainer**

Keep [the full collaboration journey](src/test/java/com/yourco/ivr/CollaborationIntegrationTest.java) as an end-to-end smoke test. It currently contains a single long test spanning account setup through activation, conflict handling and account removal. Add independent tests with descriptive fixture builders for one decision at a time. Avoid fixtures that silently approve, activate or modify shared brands.

| Starting state | Action or change | Required assertion |
|---|---|---|
| Submitted by business | Eligible reviewer claims it and accepts unchanged content | The existing direct approval path remains available. |
| Under technical review | Reviewer returns a request with a reason | The author sees the reason, can revise and can resubmit. The previous decision remains in history. |
| Developer edits content | Business accepts the proposed revision | The editor and accepting member cannot independently approve it. Another eligible reviewer can. |
| Approved request | A blocking comment is added | The request returns to validation and technical sign-off is cleared. |
| Existing draft | Another writer updates the same request | The stale save reports a revision conflict and preserves the newer content. |
| Existing draft | A parallel request becomes live | The queue and detail agree on the need to update the baseline. Reopening the page creates no additional proposal. |
| Locally installed release | A runtime receipt is pending, then arrives | The request stays in verification until confirmation. Checking evidence does not republish. |
| Activation interrupted | Reopen the request | Recovery reconciles persisted and installed versions without duplicating a release. |

For each case, check visible guidance, allowed actions, saved state and audit events where relevant. Reuse the same small set of representative request examples for TypeScript tests and Java response contract checks.

**Done when** each decision can fail independently with a name that explains the business rule. A reviewer should be able to find the relevant test by searching for the action or state.

### 4. Give Studio one clear owner for each decision

**Priority 2 · Experienced engineer leads after step 3**

1. Document the distinction between the active request workflow and the older workspace transitions. The current Studio controller delegates to Workflow. PolicyWorkspaceService also contains a `change` switch used by workspace tests. Inventory callers, old drafts, recovery and persisted stages before moving any code. Keep compatibility behavior behind a named entry point until the evidence supports retirement.
2. Put the request status and action vocabulary in domain types, preserving serialized spellings. Replace the queue and detail response maps incrementally with named Java DTOs, starting with the queue. Give the UI matching types. Distinguish fields on the response envelope from fields nested under `request`. Check old JSON and missing optional fields in contract tests.
3. Extract the code that answers **who can act and why** into a side-effect-free decision function. Reuse it in queue, detail and command handling. Keep assignment, eligibility and the next responsible role distinct. Use a small table of allowed transitions in the spec and tests.
4. Extract the code that applies an approved change to the runtime after transition tests pass. Keep concurrency checks, audit writes, the ordering of installation and confirmation, and retry recovery visible at the coordinating entry point. Avoid splitting one operation into disconnected callbacks.
5. Replace TypeScript's broad action strings with a checked vocabulary and one mapping from action to human label and destination. Reconcile the older `needsMe` helper and its tests with the `requestTask` logic used by the screens. Preserve a safe read-only fallback for an unfamiliar server state.

**Done when** an engineer can answer why a specific user cannot approve a revision by reading one decision function and its tests. Changes to explanatory wording should be confined to presentation code.

### 5. Break the editor into independently readable pieces

**Priority 2 · Can proceed alongside step 4 after step 2**

| Change | Starting files | Verification |
|---|---|---|
| Move policy types into a dedicated TypeScript domain module | [BrandEditor](src/main/ui/src/pages/BrandEditor.tsx), onboarding, policyReview, policySummary and their consumers | No shared logic imports types from a page. Existing JSON still round-trips. |
| Isolate pure edits such as removing references to a risk factor | BrandEditor, [Library](src/main/ui/src/studio/Library.tsx) | Test effects on rules, alternatives, paths, requirements and waivers. Preserve unrelated conditions and names. |
| Extract risk signal, authentication level and path forms | BrandEditor | Change a backup token, reorder a path, undo and reload. Compare the saved policy with the expected document. |
| Centralize step applicability, validation status and suggested next step | PolicyStudio, [navigation](src/main/ui/src/lib/navigation.ts) | Test identity-only, IVR-selected, rule-selected, failing and stale proposals. Preserve older bookmarks. |
| Separate the workspace shell, route changes and data refresh | [App](src/main/ui/src/App.tsx), [Work](src/main/ui/src/pages/Work.tsx) | Switching brands clears request-specific context. Back restores the previous request and queue filters. |
| Specify save and recovery behavior before simplifying the hook | useWorkspace | Cover rapid edits during save, a rejected save, concurrent revision changes, undo, retry and intentional discard. Document how to reproduce each in two tabs. |

Extract one responsibility at a time. Keep state with the closest component that needs it. Preserve the existing single editable document and make it clear which data comes from the server and which edits are pending.

**Done when** a junior contributor can change the text or validation of one form, identify the data transformation and run its focused tests without needing to understand unrelated editor sections.

### 6. Simplify brand validation and protect runtime behavior

**Priority 3 · Experienced reviewer required for changes affecting caller outcomes**

- Use the existing BrandServiceValidationTest as the baseline. Move validation of IDs and paths, level selection and risk definitions into focused functions or classes in that order. Retain the public `BrandService.validate` entry point, error ordering and messages. Keep file operations and registry refresh clearly separate from pure validation.
- Document where risk signals are sourced, how party resolution affects them and when the level selection and eligibility checks run. Compare AuthPolicyApplier and PolicyScenarioRunner with paired tests. Preserve the distinction between synthetic scenario inputs and live session side effects.
- Add cases for absent signals, customer preference caps, identity-only behavior, retry exhaustion and fallbacks. Compare selected and effective levels, matched rule, path, prompts and final result where observable. Capture current differences before deciding which logic to share.
- Retain the runtime boundaries that already help comprehension, including AttemptCoordinator and AuthPolicyApplier. Use a focused change request to justify further extraction from AuthEngine. Preserve caller input handling, token privacy and in-progress session behavior.

**Done when** changing one validation message or adding a supported condition has a clear owner and a short test path. Preview and runtime comparison tests must still pass.

## How to verify the refactor

Run the relevant focused tests during each change. Run the full checks before merging. The repository requires tests for new behavior and bug fixes, README updates for user-visible behavior and API changes, and technical specification updates for changed architecture or contracts.

From the repository root, choose the matching Java test or run the suite.

```powershell
mvn test "-Dtest=CollaborationIntegrationTest"
mvn test "-Dtest=BrandServiceValidationTest"
mvn test "-Dtest=PolicyStudioIntegrationTest"
mvn test
```

From `src/main/ui`, use the locked dependencies and the following commands. The final command checks the production build in a separate output directory.

```powershell
npm ci
npm test
npx --no-install tsc --noEmit --strict --noUnusedLocals --noUnusedParameters
npm run build -- --outDir ../../../target/maintainability-ui
```

## Measure independent understanding

Ask two engineers unfamiliar with the implementation to perform these tasks using the repository, editor search, debugger and tests. Run the exercise before the refactor and repeat with equivalent examples afterward. The targets below are proposed for that exercise.

| Exercise | Evidence of understanding | Target |
|---|---|---|
| Explain the missing-device-trust example | Predict both levels and locate the rule, default and test | 20 minutes |
| Explain why a developer cannot approve an edited revision | Identify the decision owner, independent approver and relevant test | 20 minutes |
| Make a small change in a disposable draft or fixture | Predict the affected scenario, demonstrate it in a test and show that unrelated behavior is intact | 45 minutes |

Record time to first passing test, wrong files opened, assistance needed and any confusion between draft and live state. If both engineers take the same wrong turn, fix the entry point, naming or ownership boundary and repeat that task. Use code size as a prompt for review. Judge success by whether a junior engineer can explain and verify a change independently.
