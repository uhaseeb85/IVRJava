# Make a small, testable extension

## Practice with a requirement

Suppose the business changes the RISK_DEMO trust score threshold from 3 to 4. Before editing, predict which acceptance scenarios depend on the old boundary. Read [the fixture](../src/main/resources/policy-scenarios/risk-demo.json) and [the policy](../config/brands/risk_demo.json).

Run `mvn test "-Dtest=PolicyStudioIntegrationTest#changesAreComparedWithOriginalExpectations"`. This test modifies an in-memory copy. Scenarios B, C and D change. A and E remain valid. C can still achieve STANDARD while its selected level changes. Write an assertion for the rule ID before changing an expected result. For a real policy change, edit a sandbox request, record the requirement ID and have the reviewers examine the before and after results.

## Pick the smallest place for the change

| Change | Implementation | Evidence |
|---|---|---|
| Add a brand or adjust paths | Guided setup or copy a policy in Studio. Keep stable IDs for unchanged paths and rules. | Add named acceptance scenarios for the primary and fallback routes. Compare a draft against the latest release. |
| Add a brand-specific signal | Declare its type, allowed values and missing-value behavior in the policy. Use [risk validation](../src/main/java/com/yourco/ivr/service/brand/RiskPolicyValidator.java) for constraints. Wire a trusted provider separately if required. | Exercise supplied, absent and out-of-range values. Compare selected and effective levels and the source of each fact. |
| Add a condition operator | Follow the enum in [domain/config](../src/main/java/com/yourco/ivr/domain/config), [condition validation](../src/main/java/com/yourco/ivr/service/brand/RiskConditionValidator.java), runtime evaluation, UI type and [condition editor](../src/main/ui/src/components/RiskConditionEditor.tsx). | Test boundary values, missing facts, invalid types, JSON round trip and live/preview parity. |
| Change how conditions combine | Requirements use `RiskConditionGroup` (`match: ALL | ANY`, nested `groups`). The engine walks it in `RiskEvaluationEngine.unmetConditions`; validation is recursive in `RiskConditionValidator.validateRiskConditionGroup`; the editor is [RiskConditionGroupEditor](../src/main/ui/src/components/RiskConditionGroupEditor.tsx). Keep the legacy flat-array form working: the deserializer wraps it as `ALL` and the serializer writes simple AND groups back as arrays. | Test nested `(A AND B) OR C`, an empty `ANY` group (rejected), missing-factor fail-closed behaviour, and an old array config loading unchanged. |
| Introduce a token type | Follow [TokenType](../src/main/java/com/yourco/ivr/domain/TokenType.java), the [validator registry](../src/main/java/com/yourco/ivr/validator/TokenValidatorRegistry.java), verification bindings, prompt order and [UI metadata](../src/main/ui/src/lib/ivrMeta.ts). | Test a primary slot, an alternative, retry exhaustion and a missing binding. Keep token values out of persistent data. |
| Add a review action | Define the Java action and the [UI vocabulary](../src/main/ui/src/domain/workflow/actions.ts). Decide eligibility, transition, evidence and history before adding a button. | Add one allowed and one denied case plus a [shared queue example](../src/test/resources/review-examples.json). |
| Change a validation message | Start at [BrandConfigValidator](../src/main/java/com/yourco/ivr/service/brand/BrandConfigValidator.java), then open the validator for the first failing section. | Assert the public message and internal section. Preserve the order when a draft has multiple errors. |

Before review run the [local checks](DEVELOPER_GUIDE.md). Update the README and technical spec for API, behavior or architecture changes. Document configuration additions in application.properties. Keep behavior changes and generated bundles easy to review separately.
