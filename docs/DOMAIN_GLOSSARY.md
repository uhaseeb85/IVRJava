# IVR glossary

| Term | Meaning and example |
|---|---|
| Brand | A named policy and its rules. [RISK_DEMO](../config/brands/risk_demo.json) is one brand. |
| Party | The customer identified for this call. [Disambiguation](../src/main/java/com/yourco/ivr/engine/DisambiguationEngine.java) resolves multiple candidates for one caller number. |
| Token type | A kind of evidence, such as [ACCOUNT_NUMBER](../src/main/java/com/yourco/ivr/domain/TokenType.java). A scenario records its name only. |
| Slot | One required item on a path. The PIN slot on [BRAND_A STANDARD](../config/brands/brand_a.json) can be satisfied by an allowed alternative. |
| Backup | A substitute for a slot on the same path. [BRAND_A](../config/brands/brand_a.json) lists DATE_OF_BIRTH for PIN. |
| Fallback path | The next complete route. [BRAND_A STANDARD](../config/brands/brand_a.json) has an account and OTP fallback. |
| Risk signal | A typed fact about the call, such as DEVICE_TRUST. [Source and default](AUTHENTICATION_FLOW.md) matter when it is missing. |
| Waiver | A condition that removes a token requirement. [Scenario C](../src/main/resources/policy-scenarios/risk-demo.json) applies strong-trust-pin. |
| Selected level | Initial result of routing. [Scenario C](AUTHENTICATION_FLOW.md) selects ELEVATED. |
| Effective target | Level after applicable limits. [Scenario C](AUTHENTICATION_FLOW.md) targets STANDARD. |
| Achieved level | What the session has completed. [Scenario C](AUTHENTICATION_FLOW.md) achieves STANDARD after the account prompt. |
| Request | One reviewable policy and scenario proposal. [Proposal](../src/main/java/com/yourco/ivr/studio/Proposal.java) has its own ID. |
| Request revision | Optimistic concurrency counter. A [comment](POLICY_WORKFLOW.md) advances it. |
| Content revision | Last revision that changed the reviewed content. [ProposalStore](../src/main/java/com/yourco/ivr/studio/ProposalStore.java) clears sign-offs on a content write. |
| Base version | Published version the proposal compares against. A [parallel release](POLICY_WORKFLOW.md) can make it stale. |
| Release | An installed policy version. [Runtime confirmation](POLICY_WORKFLOW.md) distinguishes local installation from all readers confirming. |
