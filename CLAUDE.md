# CLAUDE.md — IVR Token Authentication Engine

This file is read by Claude Code at the start of every session. Keep it up to date when architecture or conventions change.

---

## Project Overview

Multi-brand IVR authentication engine. A Spring Boot 2.7.x backend exposes a unified REST endpoint that drives a state machine through party disambiguation → token collection → progressive auth levels. A React/Vite admin console provides a test console, brand editor, session monitoring, and transfer-policy management.

---

## Tech Stack

| Layer | Technology |
|---|---|
| Language | Java 8 (source/target `1.8`) |
| Framework | Spring Boot **2.7.18** (uses `javax.*` namespace — NOT `jakarta.*`) |
| Database | SQLite via `JdbcTemplate` (no ORM, no `@Transactional`) |
| Code gen | Lombok (`@Data`, `@Builder`, `@Slf4j`) |
| API docs | Springdoc OpenAPI 1.7 (Swagger UI) |
| Build | Maven 3.6+ |
| Frontend | React 19, Vite 8, TypeScript, Tailwind CSS 3, lucide-react |

---

## Essential Commands

### Backend

```bash
# Compile only (fast sanity check)
mvn clean compile

# Run all tests
mvn test

# Run a specific test class
mvn test -Dtest=IvrAuthIntegrationTest

# Start the server (port 8081)
mvn spring-boot:run
```

### Frontend (`src/main/ui/`)

```bash
npm install            # first time only
npm run dev            # Vite dev server on :5173, proxies /api/* and /ivr/* to :8081
npm run build          # compiles → src/main/resources/static/ (checked in)
```

> **Always run `npm run build` before committing UI changes.** The built static files in `src/main/resources/static/` are what the Spring Boot app serves.

---

## Key URLs (when running)

| URL | Purpose |
|---|---|
| `http://localhost:8081/` | Admin Console (production build) |
| `http://localhost:8081/swagger-ui.html` | Interactive API docs |
| `http://localhost:8081/v3/api-docs` | Raw OpenAPI JSON |
| `http://localhost:5173/` | Frontend dev server (hot reload) |

---

## Project Structure

```
src/main/java/com/yourco/ivr/
├── api/                    # REST controllers + DTOs + global exception handler
├── domain/                 # Core model: IvrSession, AuthLevel, TokenType, Party, ...
│   └── config/             # Brand config model: BrandAuthConfig, LevelRule, TokenPath, ...
├── engine/                 # AuthEngine, DisambiguationEngine
├── service/                # AuthenticateService (orchestrator), BrandService (file CRUD)
├── registry/               # BrandRulesRegistry, TransferPoliciesRegistry (in-memory caches)
├── lookup/                 # TokenLookupService SPI + VerificationBindings + LookupServiceRegistry + StubLookupService
├── repository/             # SqliteSessionRepository (insert/update with optimistic locking, JSON columns)
├── validator/              # TokenValidator interface + 7 stub implementations
├── partylookup/            # PartyLookupProvider interface + StubPartyLookupProvider
├── preference/             # CustomerPreferenceProvider interface + stub
├── risk/                   # RiskFactorCatalog, RiskProfileService, RiskEvaluationEngine, RiskPolicyEngine
└── exception/              # Custom RuntimeException subclasses

src/main/ui/src/            # React admin console
├── App.tsx                 # Layout, navigation (7 pages), collapsible sidebar
├── pages/                  # Dashboard (test console), Brands, BrandEditor,
│                           # ActiveSessions, SessionLog, LookupServices, TransferPolicies
├── components/             # Shared + dashboard components (EmptyState, StatusBadge, ...)
└── lib/                    # api.ts (REST client), ivrMeta.ts (enum metadata),
                            # sessions.ts (localStorage history), styles.ts, utils.ts

config/brands/              # External brand JSON files (loaded at startup, managed via UI)
config/transfers/           # Transfer policy JSON files
```

---

## Architecture: How the Auth Flow Works

```
POST /ivr/authenticate
        │
        ▼
AuthenticateController → AuthenticateService
        │
        ├── [start] PartyLookupProvider.lookupByAni()
        │       ├── 0 parties  → 400 UnknownCallerException
        │       ├── 1 party    → load prefs → AuthEngine.evaluateProgress()
        │       └── N parties  → DisambiguationEngine.start() → (token rounds) → AuthEngine
        │
        ├── [token] AuthEngine.submitToken()
        │       1. validateExternally() via TokenValidatorRegistry
        │       2. resolveBackupToken() — map alt token → required token
        │       3. add to validatedTokens, clear attemptCount
        │       4. evaluateProgress() → COLLECTING / AUTHENTICATED / REDIRECT_TO_AGENT
        │
        └── [escalate] AuthEngine.escalate()
                → set new targetLevel → evaluateProgress()
```

**Session state** is persisted in SQLite as JSON columns. `IvrSession` is a plain mutable POJO — no entity annotations. Every mutating operation ends with `sessionRepo.save(session)`.

**Brand configs** are JSON files in `./config/brands/*.json`. File name is `{brandId.toLowerCase()}.json`. The registry is an in-memory `ConcurrentHashMap<String, BrandAuthConfig>` that mirrors the files.

---

## Coding Conventions

- **No `@Transactional`** — SQLite single-file DB; all saves are explicit `sessionRepo.save()` calls.
- **Lombok `@Data`** on config/domain classes — setters are generated. Don't add manual getters/setters unless you need custom logic.
- **`@Builder`** on `AuthenticateResponse` — always use the builder, never a constructor.
- **Enums over strings** — `AuthLevel`, `TokenType`, `SessionStatus`, `SessionPhase` are enums. Don't pass their `.name()` string through business logic; compare the enum directly.
- **`javax.annotation`** (not `jakarta`) — This is Spring Boot 2.7.x. Use `javax.annotation.PostConstruct`, `javax.validation.constraints.*`, etc.
- **No raw `RuntimeException` wraps** — throw a specific custom exception from `com.yourco.ivr.exception.*` so the global handler maps it to the right HTTP status.
- **Constructor injection** — Spring Boot 2.7+ auto-detects single-constructor injection; `@Autowired` on constructors is redundant.

---

## Rules That Must Never Be Broken

1. **Never log raw token values** (PINs, OTPs, SSN digits, account numbers). Log only `tokenType` and validation outcome (`PASS` / `FAIL`).
2. **Never store sensitive token values in plain text** in logs, audit events, or error messages.
3. **New unit/integration tests are required for every new feature or engine behavior change.** Tests live in `src/test/java/com/yourco/ivr/`.
4. **Keep docs in sync** — `README.md` and `IVR_Auth_Engine_Technical_Spec.md` must be updated when endpoints, config structure, or engine behavior changes.
5. **Validate brand configs** before saving via `BrandService.validate()`. Never bypass this by calling `registry.register()` directly from outside the service.
6. **Token order is policy.** `requiredTokens` is the order the IVR offers prompts; do not re-sort it (`promptOrder()` only removes duplicates).
7. **Risk requirements are `RiskConditionGroup`s** (`match: ALL | ANY`, nested `groups`). Keep the legacy flat-array form readable and preserve it on write for simple AND groups.
8. **Discarding a draft is destructive.** `DISCARD` is owner-only on `DRAFT`/`CHANGES_REQUESTED`, journals an audit event, and removes an unpublished brand's workspace row. Do not reuse it for anything else.
---

## Testing

Tests are integration tests using `@SpringBootTest(webEnvironment = RANDOM_PORT)` with `TestRestTemplate`. The SQLite DB is created fresh per test run (`spring.datasource.url=jdbc:sqlite:target/test-ivr-auth.db` in `src/test/resources/application.properties`).

```bash
mvn test                          # run everything
mvn test -Dtest=IvrAuthIntegrationTest    # single class
```

The stub implementations (`StubPartyLookupProvider`, `StubCustomerPreferenceProvider`, `StubRiskSignalProvider`) return hardcoded data — see these stubs to understand what test scenarios assume about parties, preferences, and risk attributes.

---

## External Configuration (runtime)

Files loaded at startup from these directories (created automatically if missing):

| Directory | Content |
|---|---|
| `./config/brands/` | `{brandId}.json` — one file per brand |
| `./config/transfers/` | `transfer-policies.json` — all transfer policies in one file |

Changes to brand files can be picked up at runtime via `PUT /api/brands/{id}` (which calls `BrandService.save()` and refreshes the registry). Transfer policies are hot-reloadable too — `PUT /api/transfers` replaces the file and refreshes the in-memory registry immediately.

---

## Frontend Notes

- **No new npm packages** unless clearly necessary — the UI intentionally has minimal dependencies (React, Tailwind, lucide-react, tailwind-merge, clsx).
- **Session history** is stored in `localStorage` under key `ivr_sessions_v1`, capped at 200 entries. It's written by `Dashboard.tsx` and read by `SessionLog.tsx` via `src/lib/sessions.ts`.
- **The `_existing` flag** on `BrandConfig` in `BrandEditor.tsx` is a frontend-only marker that controls whether `POST` or `PUT` is used. It is sent with `saveBrand()` payloads (the backend tolerates the unknown field) and is only stripped in the JSON preview tab.
- **Build output** goes to `src/main/resources/static/` via `vite.config.ts`. This directory is committed and served by Spring Boot's static resource handler.
