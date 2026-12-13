# Trace a caller decision

Read [scenario B and C](../src/main/resources/policy-scenarios/risk-demo.json) beside [the policy](../config/brands/risk_demo.json). Both have TRUST_ID GREEN, SLX_SCORE 3 and ANI_MATCH MATCH.

| Decision | B, high device trust | C, missing device trust |
|---|---|---|
| DEVICE_TRUST | HIGH, supplied | LOW, default |
| First matching rule | select-high-trust | select-high-trust |
| Selected level | ELEVATED | ELEVATED |
| Effective target | ELEVATED | STANDARD |
| Path | elevated-full | standard-account-pin |
| Waiver | None | strong-trust-pin |
| Prompt types | ACCOUNT_NUMBER, PIN, OTP | ACCOUNT_NUMBER |
| Achieved on success | ELEVATED | STANDARD |

In C the missing signal changes eligibility after selection. The PIN waiver changes the prompt list after the path is selected. If an expected level matches but the prompt sequence differs, inspect the path and waiver IDs.

```mermaid
flowchart LR
  Start[START or transfer] --> Party{Party resolved?}
  Party -->|No| Identify[Disambiguation]
  Identify --> Party
  Party -->|Yes| Profile[Resolve signals]
  Profile --> Select[Select level]
  Select --> Limit[Apply preference and risk]
  Limit --> Path[Find eligible path]
  Path --> Slot[Apply waivers and choose prompt]
  Slot --> Attempt[Evaluate response]
  Attempt -->|Retry or fallback| Path
  Attempt -->|All required slots satisfied| Done[Complete level]
```

## Breakpoints for the paired tests

1. In [PolicyStudioIntegrationTest](../src/test/java/com/yourco/ivr/PolicyStudioIntegrationTest.java), run `shippedScenariosPassAndPreviewDoesNotCreateSessions`. Stop in [PolicyScenarioRunner.evaluate](../src/main/java/com/yourco/ivr/policy/PolicyScenarioRunner.java). Inspect the profile, selected rule ID and effective target. `collect` uses synthetic failure counts. It never contacts a validator with a token value.
2. Run `previewMatchesPromptsAndOutcomesFromAuthenticationApi`. Start at [AuthenticateController](../src/main/java/com/yourco/ivr/api/AuthenticateController.java) and follow the action discriminator into [AuthenticateService](../src/main/java/com/yourco/ivr/service/AuthenticateService.java). Multiple parties can defer policy evaluation. Identification-only with no NONE path can complete immediately.
3. Stop in [AuthPolicyApplier.applyOnPartyResolved](../src/main/java/com/yourco/ivr/engine/AuthPolicyApplier.java). [RiskProfileService](../src/main/java/com/yourco/ivr/risk/RiskProfileService.java) prefers trusted platform input, then provider values, then configured defaults. The disambiguation path reuses saved request facts once the party is known. Preview uses supplied scenario facts and defaults. Keep raw caller input separate from platform signals.
4. [PreferenceFilter](../src/main/java/com/yourco/ivr/engine/preference/PreferenceFilter.java) caps a rule-derived target before risk evaluation. An IVR-selected target takes its own route. The engine can cap or deny a target under the risk policy. See [the paired preference test](../src/test/java/com/yourco/ivr/LevelDeterminationPreferenceCapIntegrationTest.java).
5. In [AuthEngine.evaluateProgress](../src/main/java/com/yourco/ivr/engine/AuthEngine.java), compare the active path, remaining slot and actual prompt type. The same preference helper picks an allowed alternative in preview and runtime. [AttemptCoordinator](../src/main/java/com/yourco/ivr/engine/AttemptCoordinator.java) owns live attempts. Preview advances its own in-memory counters. Integration tests cover runtime retries, fallbacks and identification.

Live requests persist session progress and execute configured verification. A passing preview establishes the expected policy path for synthetic facts. It cannot prove provider availability or validate real credentials. Never copy raw tokens into fixtures, console logs or screenshots.
