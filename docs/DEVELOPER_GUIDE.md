# Your first hour in IVR Studio

Start with one question. Why does an active customer with the same trust score receive three prompts on one call and one on another?

## 1. Predict a result before running the code

Open [the five acceptance scenarios](../src/main/resources/policy-scenarios/risk-demo.json). Compare **B** and **C** with [RISK_DEMO](../config/brands/risk_demo.json). Cover the expected results and write down the selected level, the effective target, the path and the prompts. Find the first matching selection rule and the default for the missing factor. Check your prediction in the [call walkthrough](AUTHENTICATION_FLOW.md).

Use Maven 3.6+ at the repository root. Java 8 is the compatibility target. Local verification used JDK 17, which also runs the formatter. CI runs tests on both JDKs. No running Studio server is needed for the tests.

```powershell
mvn test "-Dtest=PolicyStudioIntegrationTest#shippedScenariosPassAndPreviewDoesNotCreateSessions"
mvn test "-Dtest=PolicyStudioIntegrationTest#previewMatchesPromptsAndOutcomesFromAuthenticationApi"
mvn test "-Dtest=WorkflowDecisionTest#editedContentRequiresBusinessAndIndependentTechnicalDecisions"
```

## 2. Trace a policy edit

Read the [architecture map](ARCHITECTURE.md) and [glossary](DOMAIN_GLOSSARY.md). Start with the [policy editor](../src/main/ui/src/pages/BrandEditor.tsx). Follow a backup edit into `toggleAlternative`, then the draft save and [review workflow](POLICY_WORKFLOW.md). Identify where the server checks the revision and where it clears approvals. Use the first failing assertion as your next breakpoint.

## 3. Open a disposable Studio

Run `node scripts/studio-sandbox.mjs` from the root. It creates a unique folder under `target`, copies the brand and transfer configuration, and starts Spring on [127.0.0.1 port 8187](http://127.0.0.1:8187/). The new SQLite database, account setup and saved drafts stay in that folder. The launcher uses a separate cookie and disables runtime readers and outbound Studio mail. Use synthetic records only. A configured bootstrap key still applies. Create the first local administrator and try the [two-tab exercise](TROUBLESHOOTING.md). Stop with Ctrl+C. Each run starts fresh. Keep the folder until you finish inspecting it.

| URL | What runs there | Storage and source |
|---|---|---|
| [8081](http://localhost:8081/) | Default `mvn spring-boot:run` | `ivr-auth.db`, `config/brands`, `config/transfers` and Spring static files |
| [5173](http://localhost:5173/) | `npm run dev` from `src/main/ui` | Vite serves source changes. Both API prefixes proxy to **8081**. Start the sandbox with `node scripts/studio-sandbox.mjs 8081` on a free port to use a disposable backend with Vite. |
| [8183](http://localhost:8183/) | Optional existing local preview | A previous launch can serve `target/policy-studio-next` with `target/policy-studio-local.db` and `target/studio-brands`. Check the actual startup arguments before editing. This port has no built-in data mapping. |
| [8187](http://127.0.0.1:8187/) | Sandbox script | Unique copies and an initially empty database. Spring serves the compiled UI. |

Never run Maven clean while using a sandbox under `target`. For a UI change edit `src/main/ui/src`. The generated files in `src/main/resources/static` are committed in this repository. Review bundle changes separately from editor changes.

## 4. Reproduce CI

Run the first block at the root with JDK 17. The second starts at the root and uses Node 22.13.0. See [verify.yml](../.github/workflows/verify.yml).

```powershell
mvn -B test
mvn -B spotless:check
```

```powershell
Set-Location src/main/ui
npm ci
npm run typecheck
npm run format:check
npm test
npm run build -- --outDir ../../../target/maintainability-ui
```

`mvn spotless:apply` and `npm run format` format the scoped files listed in the POM and package scripts. Strict TypeScript checks cover all of `src`. The temporary build leaves Spring assets alone. When delivering a changed console run `npm run build` in the UI directory and review the generated index and hashed assets.

Unit tests such as `RiskPolicyEngineTest` need no server. The default Spring tests use `target/test-ivr-auth.db` and repository brand fixtures. Run one suite at a time in a checkout. `WorkflowDecisionTest` and `CollaborationIntegrationTest` use unique databases and brand folders. Node tests cover transformations, task guidance and routes. A browser exercise checks the actual UI and remains separate from both suites.

## Independent onboarding exercise

Use the [extension example](EXTENDING_THE_PLATFORM.md) for practice. For measurement, have two engineers unfamiliar with the code work separately without coaching. Give them the original checkout if available and an equivalent task in this revision. Record observations below for each run. Never substitute automated test duration for reading time.

| Engineer and revision | First passing test | Explain C within 20 min | Locate approval restriction within 20 min | Demonstrate an isolated change within 45 min | Wrong files, help, draft/live confusion |
|---|---|---|---|---|---|
| A | Pending | Pending | Pending | Pending | Pending |
| B | Pending | Pending | Pending | Pending | Pending |

Ask each engineer to predict the outcome before running a test and name one case that should stay unchanged. If both get lost at the same point, change the guide or code boundary and repeat that task.
