# Where a change goes

```mermaid
flowchart TD
  Editor[React policy editor] --> Draft[useWorkspace]
  Draft --> Controller[PolicyStudioController]
  Controller --> Workflow
  Workflow --> Eligibility[ReviewEligibilityPolicy]
  Workflow --> Readiness[ReviewReadinessService]
  Readiness --> Scenario[PolicyScenarioRunner]
  Workflow --> Store[ProposalStore and Journal]
  Store --> DB[(SQLite)]
  Workflow --> Activation[PolicyActivationService]
  Activation --> Workspace[PolicyWorkspaceService.activate]
  Workspace --> Brand[BrandService]
  Brand --> Files[Brand JSON]
  Brand --> Registry[BrandRulesRegistry]
  Caller[AuthenticateController] --> Service[AuthenticateService]
  Service --> Engine[AuthEngine]
  Engine --> Registry
  Engine --> DB
```

**Follow the durable data.** A draft is a `Proposal` stored in `studio_request`. A release is a version in `policy_workspace` and a validated brand file installed in the registry. A caller has an `IvrSession` with its own policy snapshot. Saving a draft has no effect on calls. Follow [release recovery](POLICY_WORKFLOW.md) if installation was interrupted.

| If you want to change | Start here | What stays separate |
|---|---|---|
| Page layout, routing or refresh | [Workspace](../src/main/ui/src/app/Workspace.tsx), [useRouteChanges](../src/main/ui/src/app/useRouteChanges.ts), [useWorkspaceData](../src/main/ui/src/app/useWorkspaceData.ts) | Login lives in App. URL parsing and old bookmarks live in navigation.ts. |
| A policy field or form | [Policy types](../src/main/ui/src/domain/policy/types.ts), [editor controls](../src/main/ui/src/features/policy-editor), [checklist](../src/main/ui/src/domain/policy/checklist.ts) | Pure edits are in domain/policy. React handles events and rendering. |
| An available action | [Eligibility](../src/main/java/com/yourco/ivr/studio/ReviewEligibilityPolicy.java) | [Labels and destinations](../src/main/ui/src/domain/workflow/actions.ts) affect presentation. Readiness checks the proposal. |
| An invalid policy | [BrandConfigValidator](../src/main/java/com/yourco/ivr/service/brand/BrandConfigValidator.java) | Validation reads no files. BrandConfigRepository handles files, BrandImportService converts JSON and BrandService updates the registry. |
| A caller decision | [AuthPolicyApplier](../src/main/java/com/yourco/ivr/engine/AuthPolicyApplier.java) and [AuthEngine](../src/main/java/com/yourco/ivr/engine/AuthEngine.java) | [PolicyScenarioRunner](../src/main/java/com/yourco/ivr/policy/PolicyScenarioRunner.java) simulates prompts without persisting a caller session. |

The [technical specification](../IVR_Auth_Engine_Technical_Spec.md) describes API and storage details. Use [the call walkthrough](AUTHENTICATION_FLOW.md) for runtime decisions and [the review walkthrough](POLICY_WORKFLOW.md) for a change request.
