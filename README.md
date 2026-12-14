# IVR Token Authentication Engine

> **Multi-Brand | Progressive Auth Levels | Rule-Driven**
> Java 8 · Spring Boot 2.7.x · SQLite · OpenAPI 3.0

A production-ready engine for IVR systems that need **multi-brand authentication with progressive security levels**, **backup token alternatives**, **party disambiguation via ANI**, **customer-specific preference filtering**, and **declarative JSON-driven rules**.

## New contributors

Start with the [first-hour guide](docs/DEVELOPER_GUIDE.md). Predict the prompts in scenarios B and C, then run `mvn test "-Dtest=PolicyStudioIntegrationTest"` from the root. Run `node scripts/studio-sandbox.mjs` with Node 22.13, Maven and a JDK to try a separate local copy on port 8187.

- [Architecture map](docs/ARCHITECTURE.md) and [domain glossary](docs/DOMAIN_GLOSSARY.md)
- [Trace a call](docs/AUTHENTICATION_FLOW.md) and [follow a request through review](docs/POLICY_WORKFLOW.md)
- [Extension examples](docs/EXTENDING_THE_PLATFORM.md) and [troubleshooting](docs/TROUBLESHOOTING.md)
- [Local checks and CI](docs/DEVELOPER_GUIDE.md#4-reproduce-ci) and [technical specification](IVR_Auth_Engine_Technical_Spec.md)

---

## Table of Contents

1. [Features](#features)
2. [Architecture](#architecture)
3. [Quick Start](#quick-start)
4. [API Overview](#api-overview)
5. [Configuration Reference](#configuration-reference)
6. [Onboarding a New Brand](#onboarding-a-new-brand) — *mostly configuration, no code*
7. [Extending the Engine](#extending-the-engine) — *when code is required*
8. [Project Structure](#project-structure)
9. [Testing](#testing)
10. [Tech Stack](#tech-stack)
11. [Security Considerations](#security-considerations)
12. [Further Documentation](#further-documentation)

---

## Features

- **Multi-brand isolation** — Each brand defines its own auth levels, token paths, retry limits, and fail policies
- **Progressive authentication** — Sessions start at `NONE` and step up to the target level; mid-session escalation is supported
- **Path fallbacks** — When the primary token path is exhausted, the engine automatically falls back to a configured alternative path before failing
- **Backup token alternatives** — Each required token can declare alternative token types the client may submit instead (e.g. accept `SSN_LAST4` or `DATE_OF_BIRTH` in place of `PIN`)
- **Backend verification** — A token can be bound in code to a pluggable backend **lookup service** that verifies the value against a system of record. Services are auto-discovered Spring beans; tokens are wired to them in `DefaultVerificationBindings` (no per-brand config or UI). See [`LOOKUP_SERVICE_DESIGN.md`](LOOKUP_SERVICE_DESIGN.md)
- **Party disambiguation** — When an ANI maps to multiple parties (customers), the engine applies a fixed pre-filter rule chain and requests differentiating tokens to resolve to a single party
- **Customer preference filtering** — Once a party is identified, customer-specific preferences (e.g. blocked token types) filter which tokens are offered — blocked tokens are skipped and backup alternatives or fallback paths are used instead
- **Risk-adaptive authentication** — Brands can gate auth levels on risk signals (trust ID, SLX score, ANI match, or brand-declared factors), choose between risk-gated auth paths, waive tokens for strong trust, and cap or redirect risky callers
- **Call transfer support** — Accept calls transferred from external IVR systems with pre-validated tokens; per-source policies control which tokens and auth levels are honored
- **Optimistic locking** — Version-based concurrency control on session updates prevents lost writes under concurrent requests
- **Structured audit logging** — Auth events (token pass/fail, escalation, lockout) logged by session with caller and brand context
- **Initial tokens at session start** — Clients can submit pre-collected tokens when creating a session
- **Declarative JSON config** — All brand rules live in `./config/brands/*.json`; no code changes needed to add or modify brands
- **Admin Console UI** — React app at `http://localhost:8081/` with [Policy Studio](#review-policy-requirements-in-policy-studio), a call simulator, brand management, session history, active-sessions monitor, transfer policies, and lookup-services pages
- **Stateless engine** — `AuthEngine` holds no state, enabling horizontal scaling
- **Interactive API docs** — Swagger UI built in via Springdoc OpenAPI

---

## Architecture

| Layer | Technology | Responsibility |
|---|---|---|
| REST API | Spring MVC | Accepts IVR platform calls on 3 session endpoint paths and separate staff APIs |
| Auth Engine | Plain Java (Spring `@Service`) | Core state machine — evaluates rules, drives path progression |
| Rules Registry | Jackson + external JSON | Loads and caches `BrandAuthConfig` objects from `./config/brands/` |
| Transfer Policies Registry | Jackson + external JSON | Loads per-source `TransferPolicy` objects from `./config/transfers/` |
| Validator Registry | Spring bean discovery | Maps `TokenType` → `TokenValidator` implementations |
| Session Store | SQLite + JdbcTemplate | Persists `IvrSession` with full token/level/party/preference state as JSON columns; optimistic locking via version column |
| Party Lookup | Pluggable interface | Looks up parties by ANI; stub returns a single generic party |
| Disambiguation Engine | Plain Java | Applies rules, selects differentiating tokens, resolves to a single party |
| Customer Preference Provider | Pluggable interface | Loads customer preferences (blocked tokens, max level); stub returns empty |
| Brand Config API | Spring MVC + File I/O | Versioned changes and reviewed activation |
| Admin Console UI | React + Vite + Tailwind CSS | Test console, brand editor, session monitoring, transfer policies |
| API Docs | Springdoc OpenAPI 1.7 | Auto-generates Swagger UI |

### How the auth flow works

```
POST /ivr/authenticate
        │
        ▼
AuthenticateController → AuthenticateService
        │
        ├── [start] PartyLookupProvider.lookupByAni()
        │       ├── 0 parties  → 400 UnknownCallerException
        │       ├── 1 party    → load prefs → AuthEngine.evaluateProgress()
        │       └── N parties  → DisambiguationEngine (token rounds) → AuthEngine
        │
        ├── [token] AuthEngine.submitToken()
        │       1. validate format → optional backend verification
        │       2. map a backup token back to the required slot
        │       3. record success, clear that slot's attempt count
        │       4. evaluateProgress() → COLLECTING / AUTHENTICATED / REDIRECT_TO_AGENT
        │
        └── [escalate] AuthEngine.escalate()
                → set new targetLevel → evaluateProgress()
```

Session state is persisted in SQLite as JSON columns. `IvrSession` is a plain mutable POJO — every mutating operation ends with an explicit `sessionRepo.save(session)` (no `@Transactional`). Brand configs are JSON files in `./config/brands/*.json` mirrored by an in-memory registry.

---

## Quick Start

### Prerequisites

- [JDK 8](https://adoptium.net/temurin/releases/?version=8) (Java 1.8)
- [Maven 3.6+](https://maven.apache.org/download.cgi)
- [Node.js 22.13.0](https://nodejs.org/) (for frontend dev only)

### Start the backend

```bash
git clone <repo-url> ivr-auth-engine
cd ivr-auth-engine
mvn spring-boot:run
```

The service starts on **`http://localhost:8081`**.

### Start the frontend (dev mode)

In a separate terminal:

```bash
cd src/main/ui
npm ci            # install locked versions
npm run dev       # Vite dev server on :5173, proxies /api/* and /ivr/* to :8081
```

Open **`http://localhost:5173`** for hot-reload development.
Run `npm test` from `src/main/ui` with Node 22.13 or later to check the Policy Studio helpers.

To build the static files served by Spring Boot: `npm run build` (output goes to `src/main/resources/static/`, which is committed).

### Key URLs

| URL | Purpose |
|---|---|
| `http://localhost:8081/` | Admin Console (production build) |
| `http://localhost:5173/` | Frontend dev server (hot reload) |
| `http://localhost:8081/swagger-ui.html` | Interactive API docs |
| `http://localhost:8081/v3/api-docs` | Raw OpenAPI JSON |

---

## API Overview

### Session endpoints

| Method | Endpoint | Purpose |
|---|---|---|
| `POST` | `/ivr/authenticate` | Unified endpoint — start, transfer, submit token, or escalate (discriminated by payload) |
| `GET` | `/ivr/authenticate/{id}/status` | Poll current session state |
| `DELETE` | `/ivr/authenticate/{id}` | End / hang up a session |

### Brand config endpoints

Staff authentication applies to the management APIs. Developers and administrators
can read legacy brand endpoints and dry-run validation. Direct writes, imports,
clones and deletion are blocked. Use the [Studio workflow](#staff-accounts-and-workflow).

| Method | Endpoint | Purpose |
|---|---|---|
| `GET` | `/api/brands` | List all brand configs |
| `GET` | `/api/brands/{id}` | Get a brand config |
| `POST` | `/api/brands/validate` | Dry-run validate a config without saving |
| `GET` | `/api/brands/{id}/export` | Export a brand config as a downloadable JSON file |

### Lookup service endpoints

| Method | Endpoint | Purpose |
|---|---|---|
| `GET` | `/api/lookup-services` | List registered backend lookup services |
| `GET` | `/api/lookup-services/bindings` | Show which tokens are bound to which lookup service |

### Risk factor endpoints

| Method | Endpoint | Purpose |
|---|---|---|
| `GET` | `/api/risk-factors` | List the three built-in risk factors |
| `GET` | `/api/risk-factors?brandId={id}` | Built-in factors plus the factors that brand declares in `risk.factors` |

### Session admin endpoints

| Method | Endpoint | Purpose |
|---|---|---|
| `GET` | `/api/admin/sessions` | List all active sessions |
| `GET` | `/api/admin/sessions/search` | Search sessions by brand, status, or caller ID |
| `GET` | `/api/admin/sessions/{id}` | Get a session's full state |
| `DELETE` | `/api/admin/sessions/{id}` | Force-end / delete a session |

### Transfer policy endpoints

| Method | Endpoint | Purpose |
|---|---|---|
| `GET` | `/api/transfers` | List all transfer policies |
| `GET` | `/api/transfers/{sourceSystemId}` | Get a single transfer policy |
| `PUT` | `/api/transfers` | Replace all transfer policies (hot-reloads the registry) |

### Full auth flow example

```bash
# 1. Start a session
curl -X POST http://localhost:8081/ivr/authenticate \
  -H "Content-Type: application/json" \
  -d '{"brandId":"BRAND_A","callerId":"5551234567","targetLevel":"STANDARD"}'

# Response → { "nextRequiredToken": "ACCOUNT_NUMBER", ... }
# Copy the sessionId from the response.

# 2. Submit account number
curl -X POST http://localhost:8081/ivr/authenticate \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"<id>","tokenType":"ACCOUNT_NUMBER","tokenValue":"123456789"}'

# 3. Submit PIN → authenticated at STANDARD level
curl -X POST http://localhost:8081/ivr/authenticate \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"<id>","tokenType":"PIN","tokenValue":"1234"}'

# Response → { "status": "AUTHENTICATED", "currentLevel": "STANDARD", ... }

# 4. Escalate to ELEVATED
curl -X POST http://localhost:8081/ivr/authenticate \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"<id>","targetLevel":"ELEVATED"}'
```

> **`targetLevel` is optional on start.** Brands that define a [`levelDetermination`](#declarative-level-determination) section derive the level from call conditions and ignore any caller-supplied value. For such a brand you can start without it:
>
> ```bash
> curl -X POST http://localhost:8081/ivr/authenticate \
>   -H "Content-Type: application/json" \
>   -d '{"brandId":"DEMO_BRAND","callerId":"5550000123"}'
> # → targetLevel: "ELEVATED", processingLog: "Level determined: ELEVATED — rule \"Premium segment customers\""
> ```

### Initial tokens at session start

Clients can submit pre-collected tokens when creating a session:

```bash
curl -X POST http://localhost:8081/ivr/authenticate \
  -H "Content-Type: application/json" \
  -d '{
    "brandId": "BRAND_A",
    "callerId": "5551234567",
    "targetLevel": "STANDARD",
    "initialTokens": {"ACCOUNT_NUMBER": "123456789"}
  }'
```

The engine processes initial tokens through the same validation pipeline before returning the first response.

### Call transfer

Accept a caller transferred from an external system with pre-validated tokens:

```bash
curl -X POST http://localhost:8081/ivr/authenticate \
  -H "Content-Type: application/json" \
  -d '{
    "sourceSystemId": "LEGACY_IVR",
    "brandId": "BRAND_A",
    "callerId": "5551234567",
    "currentLevel": "BASIC",
    "targetLevel": "STANDARD",
    "validatedTokens": ["ACCOUNT_NUMBER"]
  }'
```

Tokens are filtered per the source system's transfer policy (see [`config/transfers/`](config/transfers/)). The caller's `currentLevel` is capped at the policy's `maxHonoredLevel`. Attempt counts always reset.

---

## Configuration Reference

### Brand configs (JSON)

Brand configs are stored in `./config/brands/*.json` (external to the JAR). They persist across restarts and can be managed via the Brands page in the Admin Console at `http://localhost:8081/`. The shape mirrors the Java model in [`src/main/java/com/yourco/ivr/domain/config/`](src/main/java/com/yourco/ivr/domain/config/):

```
BrandAuthConfig
├── brandId                          # unique id, e.g. "BRAND_C"
├── levelRules: Map<AuthLevel, LevelRule>
│   └── LevelRule
│       ├── paths: List<TokenPath>   # ordered routes: [0] primary, [1..n] alternatives
│       │   └── TokenPath
│       │       ├── description      # human-readable label (shown in processing log)
│       │       ├── requiredTokens   # ordered; the IVR asks in this order, all must validate
│       │       ├── backupTokens     # optional: required token -> list of alternatives
│       │       ├── riskConditions   # optional: AND/OR group that makes this route eligible
│       │       └── riskWaivers      # optional: risk conditions that waive path tokens
│       ├── maxRetriesPerToken       # failed attempts per slot before trying the next route
│       ├── tokenRetryLimits         # optional per-token retry overrides
│       ├── lockoutSeconds           # lockout duration after exhausting all routes
│       └── riskRequirements         # optional: AND/OR group that must hold for the level
├── risk                            # optional: risk policy + brand-declared factors
│   ├── onUnmetRequirement          # CAP (default) | REDIRECT_TO_AGENT
│   └── factors: List<RiskFactorDefinition>  # additional factors beyond the built-ins
├── levelDetermination              # optional: derive the target level from call conditions
│   ├── rules: List<LevelSelectionRule>   # evaluated in order; first match wins
│   │   ├── level                   # AuthLevel selected when the rule matches
│   │   ├── description             # human label shown in the processing log
│   │   ├── conditions: List<LevelCondition>  # all must pass; empty = always match
│   │   │   ├── type                # ANI_MATCHED | PARTY_ACTIVE | PRIMARY_ANI | PARTY_ATTRIBUTE
│   │   │   ├── key                 # required for PARTY_ATTRIBUTE (party attribute map key)
│   │   │   └── value               # expected value (PARTY_ATTRIBUTE)
│   │   └── riskConditions          # optional: ANDed with conditions (see risk section)
│   └── defaultLevel                # used when no rule matches
└── (disambiguation is always-on and not configurable — fixed 3-round limit +
     EXCLUDE_INACTIVE / PREFER_PRIMARY_ANI rule chain, applied to every brand)
```

| Field | Notes |
|---|---|
| `brandId` | Unique identifier (e.g. `BRAND_A`). Must match the file name. |
| `levelRules` keys | Must be valid `AuthLevel` values: `BASIC`, `STANDARD`, `ELEVATED`, `ADMIN`. Define only the levels a brand offers. |
| `paths` | Ordered list of routes. `paths[0]` is primary; `paths[1..n]` are alternatives tried when retries on the current route are exhausted. Route order is the array order — a legacy `pathIndex` field is ignored. |
| `requiredTokens` | Ordered. The IVR offers them in this order and the engine prompts for the first one not validated yet. |
| `backupTokens` | Map from a required token → alternatives the caller may submit instead. Keys must be required tokens of the same path, values must not be other required tokens. The client is told what is accepted via the `acceptedTokens` response field. |
| `maxRetriesPerToken` | Default failures allowed per required-token slot before switching to the next route (or locking if all routes are exhausted). |
| `tokenRetryLimits` | *(optional)* Per-token retry overrides keyed by `TokenType`; take precedence over `maxRetriesPerToken` for that token. |
| `lockoutSeconds` | How long the session stays locked (status `REDIRECT_TO_AGENT`) after all routes at that level fail. |
| `riskRequirements` | *(optional)* Condition group that must hold for the level to be reachable. Supports AND/OR and nested groups. See [Condition groups](#condition-groups-andor). |
| `riskConditions` *(per route)* | *(optional)* Condition group that makes that route eligible. Ineligible routes are skipped; if no route at the level qualifies the level is capped/redirected. |
| `riskWaivers` | *(optional, per route)* Condition group that removes tokens from a route's requirements for the session. |
| `risk` | *(optional)* Brand-wide risk policy: `onUnmetRequirement` (`CAP` or `REDIRECT_TO_AGENT`) plus additional `factors`. |
| `levelDetermination` | *(optional)* Declarative rules that derive the session's target level from call conditions instead of a caller-supplied `targetLevel`. See [Declarative level determination](#declarative-level-determination) below. |
| `riskConditions` *(levelDetermination rule)* | *(optional)* Risk conditions ANDed with the rule's party conditions. |

#### Brand A (full example)

```json
{
  "brandId": "BRAND_A",
  "levelRules": {
    "BASIC": {
      "paths": [
        { "pathIndex": 0, "description": "Account lookup", "requiredTokens": ["ACCOUNT_NUMBER"] }
      ],
      "maxRetriesPerToken": 3
    },
    "STANDARD": {
      "paths": [
        { "pathIndex": 0, "description": "Account + PIN",
          "requiredTokens": ["ACCOUNT_NUMBER", "PIN"],
          "backupTokens": { "PIN": ["SSN_LAST4", "DATE_OF_BIRTH"] } },
        { "pathIndex": 1, "description": "Account + OTP fallback",
          "requiredTokens": ["ACCOUNT_NUMBER", "OTP"],
          "backupTokens": null }
      ],
      "maxRetriesPerToken": 3
    },
    "ELEVATED": {
      "paths": [
        { "pathIndex": 0, "description": "Full factor",
          "requiredTokens": ["ACCOUNT_NUMBER", "PIN", "OTP"],
          "backupTokens": { "PIN": ["SSN_LAST4", "DATE_OF_BIRTH"] } },
        { "pathIndex": 1, "description": "Voice biometric fallback",
          "requiredTokens": ["ACCOUNT_NUMBER", "VOICE_PRINT", "OTP"] }
      ],
      "maxRetriesPerToken": 2
    }
  },
  "levelDetermination": {
    "rules": [
      { "description": "Premium segment customers", "level": "ELEVATED",
        "conditions": [ { "type": "PARTY_ATTRIBUTE", "key": "segment", "value": "PREMIUM" } ] },
      { "description": "Active account holders", "level": "STANDARD",
        "conditions": [ { "type": "PARTY_ACTIVE" } ] }
    ],
    "defaultLevel": "STANDARD"
  }
}
```

> BRAND_A's shipped config (`config/brands/brand_a.json`) includes this `levelDetermination` block, so the admin console can start BRAND_A calls without sending `targetLevel`. Brands that omit the block keep the legacy behavior — `targetLevel` is required on start and used verbatim (the shipped sample brands all define `levelDetermination`; the legacy path is covered by tests via an in-memory brand). The admin console detects brands without `levelDetermination` and shows a **Required auth level** picker (defaulting to the brand's lowest level) so those calls can still be started and escalated.

### Declarative level determination

In a real IVR the system — not the caller — decides which auth level the customer must reach, based on call conditions. Brands can encode that decision with a `levelDetermination` section; the engine then evaluates it once the caller's party is resolved (after ANI lookup / disambiguation) and **overrides any caller-supplied `targetLevel`**. The chosen level and the matched rule are reported in the start response's `processingLog` (e.g. `Level determined: ELEVATED — rule "Premium segment customers"`).

```json
{
  "brandId": "DEMO_BRAND",
  "levelRules": { "BASIC": { "paths": [...] }, "STANDARD": { "paths": [...] }, "ELEVATED": { "paths": [...] } },
  "levelDetermination": {
    "rules": [
      {
        "description": "Premium segment customers",
        "level": "ELEVATED",
        "conditions": [ { "type": "PARTY_ATTRIBUTE", "key": "segment", "value": "PREMIUM" } ]
      },
      {
        "description": "Active account holders",
        "level": "STANDARD",
        "conditions": [ { "type": "PARTY_ACTIVE" } ]
      }
    ],
    "defaultLevel": "BASIC"
  }
}
```

| Condition type | Passes when |
|---|---|
| `ANI_MATCHED` | The caller's ANI resolved to at least one party (always true once party lookup succeeded). |
| `PARTY_ACTIVE` | The matched party's account is active. |
| `PRIMARY_ANI` | The caller's number is the party's primary ANI. |
| `PARTY_ATTRIBUTE` | The party's `additionalAttributes` map contains `key` with the exact `value` (e.g. `segment=PREMIUM`). |

Semantics:

- **Order matters** — rules are evaluated top to bottom; the first rule whose conditions **all** pass selects the level.
- **Catch-all rule** — a rule with an empty `conditions` list always matches.
- **Fallback** — if no rule matches, `defaultLevel` is used.
- **Preference cap** — the derived level is clamped to the customer's `maxAllowedLevel` preference (same guard as escalation).
- **Identification-only brands** always stay at `NONE`; `levelDetermination` is ignored there.
- **Backward compatible** — brands *without* `levelDetermination` keep using the caller-supplied `targetLevel` exactly as before. For those brands `targetLevel` is still required in the start request; for brands with `levelDetermination` it is optional and ignored. The admin console handles this transparently: it shows a level picker for brands that have no `levelDetermination` block.
- Validation rejects rules whose `level` (or `defaultLevel`) is not defined in `levelRules`, unknown condition types, and `PARTY_ATTRIBUTE` conditions without a `key`.

A ready-to-run example lives in [`config/brands/determination_demo.json`](config/brands/determination_demo.json) (`DEMO_BRAND`). In the Admin Console call simulator, the level chooser is gone: pick a brand and a caller, and the sim shows the system-derived level (try caller `5550000123` "Premium caller" → `ELEVATED`, or `5550000999` "Inactive caller" → `BASIC`).

### Risk factors & risk-adaptive authentication

Authentication can also depend on **risk signals** about the call, not just on tokens. A risk factor is a named call signal with a typed value domain; the resolved values drive which auth level a session may reach, which tokens a path still requires, and — optionally — which level the system selects.

Three factors are built in and available to every brand, even brands with no `risk` section:

| Factor | Type | Domain | Default |
|---|---|---|---|
| `TRUST_ID` | `ENUMERATED` | `RED`, `GREEN` | `RED` (fail-closed) |
| `SLX_SCORE` | `NUMERIC` | `-5` .. `5` | `0` |
| `ANI_MATCH` | `ENUMERATED` | `MATCH`, `PARTIAL`, `NO_MATCH` | none — absent when no party was resolved |

Brands can declare additional factors under `risk.factors` (no code change needed). Factor codes are case-insensitive, and a brand may not redefine a built-in.

```json
{
  "brandId": "RISK_DEMO",
  "risk": {
    "onUnmetRequirement": "CAP",
    "factors": [
      { "code": "DEVICE_TRUST", "label": "Device Trust", "valueType": "ENUMERATED",
        "allowedValues": ["LOW", "HIGH"], "defaultValue": "LOW",
        "description": "Device / browser reputation supplied by the IVR platform" }
    ]
  },
  "levelRules": {
    "STANDARD": {
      "paths": [
        {
          "pathIndex": 0,
          "requiredTokens": ["ACCOUNT_NUMBER", "PIN"],
          "riskWaivers": [
            {
              "description": "Strong trust waives the PIN",
              "when": [
                { "factor": "TRUST_ID", "operator": "EQUALS", "value": "GREEN" },
                { "factor": "SLX_SCORE", "operator": "GREATER_OR_EQUAL", "value": "3" }
              ],
              "waivedTokens": ["PIN"]
            }
          ]
        }
      ],
      "riskRequirements": [
        { "factor": "TRUST_ID", "operator": "NOT_EQUALS", "value": "RED" }
      ]
    }
  },
  "levelDetermination": {
    "rules": [
      { "level": "ELEVATED", "conditions": [ { "type": "PARTY_ACTIVE" } ],
        "riskConditions": [ { "factor": "TRUST_ID", "operator": "EQUALS", "value": "GREEN" } ] }
    ]
  }
}
```

Risk conditions appear in four places:

| Config field | Effect |
|---|---|
| `levelRules[LEVEL].riskRequirements` | The group must hold for that level to be reachable. |
| `levelRules[LEVEL].paths[i].riskConditions` | The group must hold for that **route** to be eligible. Ineligible routes are skipped (including during fallback switching); if no route at the level qualifies, the level is unreachable and is capped/redirected. |
| `levelRules[LEVEL].paths[i].riskWaivers` | When the `when` group holds, `waivedTokens` are dropped from that route's requirements. An empty `when` group waives unconditionally; waived tokens must be a subset of the route's `requiredTokens`. If every token on the route is waived, the level completes on risk alone. |
| `levelDetermination.rules[i].riskConditions` | ANDed with the rule's party `conditions`, so risk participates in choosing the target level. |

#### Condition groups (AND/OR)

Every risk requirement is a group: a list of `conditions` plus nested `groups`, combined with `match: "ALL"` (AND, the default) or `match: "ANY"` (OR). Groups nest, so `(A AND B) OR C` is expressible:

```json
"riskRequirements": {
  "match": "ANY",
  "conditions": [ { "factor": "ANI_MATCH", "operator": "EQUALS", "value": "MATCH" } ],
  "groups": [
    {
      "match": "ALL",
      "conditions": [
        { "factor": "TRUST_ID", "operator": "EQUALS", "value": "GREEN" },
        { "factor": "SLX_SCORE", "operator": "GREATER_OR_EQUAL", "value": "3" }
      ]
    }
  ]
}
```

For backwards compatibility a plain array is still accepted and means `match: "ALL"`, and a simple AND group is written back as an array — existing brand files keep their shape. Missing factors still fail closed, so an OR group only passes when one of its alternatives actually holds.

Path conditions choose the **route**; level requirements decide whether the level is reachable at all. That lets one level offer a risk-light route and a stronger fallback — the trusted caller completes with the account number alone, while everyone else is prompted for the PIN:

```json
"BASIC": {
  "paths": [
    { "pathIndex": 0, "description": "Trusted — account number only",
      "requiredTokens": ["ACCOUNT_NUMBER"],
      "riskConditions": [
        { "factor": "TRUST_ID", "operator": "EQUALS", "value": "GREEN" },
        { "factor": "SLX_SCORE", "operator": "GREATER_OR_EQUAL", "value": "3" }
      ] },
    { "pathIndex": 1, "description": "Standard — account number + PIN",
      "requiredTokens": ["ACCOUNT_NUMBER", "PIN"] }
  ]
}
```

The admin console's brand editor authors all of this without hand-editing JSON: the brand-level **Risk policy** card (unmet action + declared factors), **Risk requirements** on each level, **Path eligibility** on each path, and **Risk waivers** per path. `levelDetermination` risk routing is still edited via JSON import/export.

**Operators:** `EQUALS` and `NOT_EQUALS` (case-insensitive for enumerated factors; value-based `BigDecimal` equality for numbers), `IN` and `NOT_IN` (a `values` list), and `GREATER_THAN`, `GREATER_OR_EQUAL`, `LESS_THAN`, `LESS_OR_EQUAL` (numeric factors only — config validation rejects ordering on an enumerated factor). A factor absent from the profile fails **every** operator, including `NOT_EQUALS`/`NOT_IN`, so a missing signal can never unlock a level. Numeric comparison is value-based: `5` equals `5.0`.

**Resolution order** (highest precedence first):

1. `riskSignals` supplied in the start or transfer request.
2. The `RiskSignalProvider` SPI. The shipped stub reads the resolved party's `trustId` / `slxScore` attributes and derives `ANI_MATCH` from `primaryAni`; it emits nothing when no party is available.
3. The factor's configured `defaultValue`.

An unknown factor code or out-of-domain value in `riskSignals` is rejected with **400 `INVALID_REQUEST`**. A provider failure is logged and skipped, leaving the defaults in place — so the policy fails closed. The resolved profile is persisted with the session and returned on every response as `riskProfile`.

**When a level's requirements are unmet**, the brand-wide `risk.onUnmetRequirement` decides what happens:

| Action | Behavior |
|---|---|
| `CAP` (default) | Walk down the defined levels and pick the highest eligible level at or above the already-achieved level. If none qualifies, the session becomes `FAILED`. |
| `REDIRECT_TO_AGENT` | Status becomes `REDIRECT_TO_AGENT`, locked for the level's `lockoutSeconds` (300 seconds when unset). |

An explicit `escalate` to a risk-blocked level is rejected with **403 `RISK_REQUIREMENT_NOT_MET`** — it is never silently downgraded. Customer `maxAllowedLevel` still applies before the risk cap. Identification-only brands enforce risk requirements on their `NONE` rule (under the default `CAP` action there is no lower level to fall back to, so that means `FAILED`); identification-only brands without a `NONE` rule are unaffected. Transfers run without party lookup, so only request-supplied signals and configured defaults are available with the shipped stub — `TRUST_ID` defaults to `RED`, which caps transferred sessions unless the source system supplies signals.

`riskSignals` and the resolved `riskProfile` travel on the unified endpoint:

```json
{
  "brandId": "RISK_DEMO",
  "callerId": "5550000200",
  "riskSignals": { "DEVICE_TRUST": "HIGH" }
}
```

`POST /ivr/authenticate` accepts the optional `riskSignals` map on start and transfer payloads, and every `AuthenticateResponse` carries a `riskProfile` map (factor code → value). `GET /api/risk-factors` lists the built-in factors; `GET /api/risk-factors?brandId=RISK_DEMO` also returns that brand's declared factors.

> **Security note — `riskSignals` is trusted platform input.** Populate it only from the IVR/contact-center platform (which already vouches for `callerId`), never from end-caller input, and never expose the field directly to untrusted clients: a caller could otherwise self-declare `TRUST_ID=GREEN` and satisfy risk requirements. In production, disable the stub risk provider (`ivr.risk.stub-enabled=false`), supply a real `RiskSignalProvider`, and control the network boundary of the authenticate API.

A ready-to-run example ships as [`config/brands/risk_demo.json`](config/brands/risk_demo.json) (`RISK_DEMO`): it caps `ELEVATED` to `STANDARD` when `DEVICE_TRUST` is not `HIGH`, waives the PIN when `TRUST_ID=GREEN` and `SLX_SCORE >= 3`, caps `RED` trust to `BASIC`, and its `levelDetermination` rule routes `GREEN`+`SLX_SCORE >= 3` callers to `ELEVATED`. Try caller `5550000200` (trusted: `GREEN`, `SLX_SCORE=5`; add `"riskSignals":{"DEVICE_TRUST":"HIGH"}` to reach `ELEVATED`) or `5550000300` (risky: `RED`, `SLX_SCORE=-4`, capped to `BASIC`).

[`config/brands/path_risk_demo.json`](config/brands/path_risk_demo.json) (`PATH_RISK`) demonstrates **path-level** risk: `BASIC` path 0 needs only `ACCOUNT_NUMBER` when `TRUST_ID=GREEN` and `SLX_SCORE>=3`, while path 1 requires `ACCOUNT_NUMBER + PIN` for everyone else. With the stub, `5550000200` finishes with the account number; `5550000300` and the default caller `5551234567` are routed to path 1 and prompted for the PIN.

### Built-in token types

All seven token types already have format validators, so any brand can use them with no code:

| Token type | Built-in validation rule |
|---|---|
| `ACCOUNT_NUMBER` | non-blank |
| `PIN` | length ≥ 4 |
| `OTP` | exactly 6 digits |
| `SSN_LAST4` | exactly 4 digits |
| `CARD_LAST4` | length == 4 |
| `DATE_OF_BIRTH` | ISO date `YYYY-MM-DD` |
| `VOICE_PRINT` | non-blank |

> These are **stub** validators (see [`validator/impl/`](src/main/java/com/yourco/ivr/validator/impl/)) — they check format only, not correctness against a real datastore. Good enough for development and wiring up flows; production correctness comes from a [backend verification source](#backend-verification-sources).

### Identification-only brands

Some brands don't need authentication at all — the goal is simply to **identify** which single party is calling. Set `"identificationOnly": true` on the brand config:

```json
{
  "brandId": "ID_ONLY_BRAND",
  "identificationOnly": true
}
```

In this mode:
- The flow runs party lookup (and disambiguation, if the ANI maps to multiple parties) as usual, then **stops as soon as a single party is resolved**.
- No authentication tokens are collected. `levelRules` are not required (and are ignored if present).
- The result is reported as `status: AUTHENTICATED` with **`currentLevel: NONE`** and `matchedPartyId` set to the identified party.
- **Escalation is rejected** (`400`) — there is no auth level to escalate to.

A brand-level toggle in the Brand Editor UI sets this flag, and the Dashboard renders the result as **"Identified"** rather than "Verified".

### Backend verification sources

By default a submitted token is only **format-checked**. To additionally verify a token against a real backend system of record, bind it to a **lookup service** in code via `DefaultVerificationBindings`:

```java
// src/main/java/com/yourco/ivr/lookup/DefaultVerificationBindings.java
m.put(TokenType.SSN_LAST4,
    new VerificationBinding("stub-verify", Collections.singletonMap("region", "US"), true));
```

Each binding carries:

- **`serviceId`** — id of a registered `TokenLookupService`
- **`params`** *(optional)* — params passed to the service (e.g. region/dataset). **Never store secrets here**; reference them by alias
- **`failClosed`** *(default `true`)* — when the backend is unavailable, fail the token (`true`) or fall back to format-only (`false`)

When a binding is present, the engine runs the format validator **then** calls the service; both must pass. Tokens with no binding behave exactly as before (format check only — the default for every token). Adding a backend integration is just dropping a new `@Component implements TokenLookupService`, then wiring it to a token in `DefaultVerificationBindings`. There is no per-brand config or UI for this. A configurable `stub-verify` service ships for development. Full design: [`LOOKUP_SERVICE_DESIGN.md`](LOOKUP_SERVICE_DESIGN.md).

### Party disambiguation & customer preferences

Party disambiguation is always-on for all brands. On session start, the engine calls `PartyLookupProvider.lookupByAni(callerId)` to find parties matching the ANI:

1. **0 parties** → 400 error (unknown caller)
2. **1 party** → skips disambiguation, loads `CustomerPreferenceProvider.getPreferences(partyId)`, proceeds to auth
3. **N parties** → applies the fixed pre-filter rules, then asks for differentiating tokens to resolve to a single party

Disambiguation is **not configurable** — there is no per-brand setting. The behavior is fixed in `DisambiguationEngine`: a maximum of **3** token-collection rounds, and a fixed pre-filter rule chain applied in order:
- `EXCLUDE_INACTIVE` — removes parties where `active == false`
- `PREFER_PRIMARY_ANI` — keeps parties where `primaryAni == true` (falls back to all if none are flagged)

**Customer preferences** control which tokens are offered:
- `blockedTokens` — tokens excluded from prompts; the engine tries backups or advances to the next path
- `maxAllowedLevel` — caps the maximum auth level for this customer

To integrate real backends, replace the stub implementations (see [Replacing stubs with real implementations](#replacing-stubs-with-real-implementations)).

### Application properties

| Property | Default | Description |
|---|---|---|
| `server.port` | `8081` | HTTP server port |
| `spring.datasource.url` | `jdbc:sqlite:ivr-auth.db` | SQLite database path |
| `ivr.session.ttl-minutes` | `30` | Session time-to-live |
| `ivr.session.cleanup.interval` | `60000` | Expired session cleanup interval (ms) |
| `ivr.brands.config-dir` | `./config/brands` | External brand config directory |
| `ivr.transfer.config-dir` | `./config/transfers` | External transfer policies directory |
| `ivr.risk.stub-enabled` | `true` | Enable the stub `RiskSignalProvider` (dev/test only — set to `false` in production with a real provider) |
| `ivr.lookup.timeout-ms` | `2000` | Hard timeout for a single backend verification call |
| `ivr.lookup.pool-size` | `16` | Worker pool that runs lookup calls off the request thread |
| `ivr.lookup.circuit.failure-threshold` | `5` | Consecutive failures before a service's circuit opens |
| `ivr.lookup.circuit.open-seconds` | `30` | How long a circuit stays open before a half-open trial |
| `spring.jackson.serialization.write-dates-as-timestamps` | `false` | ISO-8601 date formatting |
| `spring.jackson.time-zone` | `UTC` | Jackson time zone |

### Transfer policies (JSON)

Per-source transfer policies control which external systems can transfer calls in and what tokens/levels are honored. Edit [`config/transfers/transfer-policies.json`](config/transfers/transfer-policies.json):

```json
{
  "policies": [
    {
      "sourceSystemId": "LEGACY_IVR",
      "honoredTokens": ["ACCOUNT_NUMBER", "PIN", "OTP", "SSN_LAST4", "DATE_OF_BIRTH"],
      "maxHonoredLevel": "STANDARD",
      "enabled": true
    },
    {
      "sourceSystemId": "SALESFORCE",
      "honoredTokens": ["ACCOUNT_NUMBER"],
      "maxHonoredLevel": "BASIC",
      "enabled": true
    }
  ]
}
```

| Field | Notes |
|---|---|
| `sourceSystemId` | Must match what the client sends as `sourceSystemId` in the transfer request |
| `honoredTokens` | Only these token types from the source system are trusted |
| `maxHonoredLevel` | The caller's claimed auth level is capped at this value, regardless of what the source reports |
| `enabled` | Set to `false` to disable a source without removing its config |

> **Transfer policies are hot-reloadable** — `PUT /api/transfers` (or the Transfer Policies page in the Admin Console) replaces the file and refreshes the in-memory registry immediately, without a restart.

---

## Review policy requirements in Policy Studio

Home shows the requests you can act on, reviews available to claim, and your requests waiting on someone else. Use **Brands** to open the live policy, resume a named draft or start a separate change. New brands enter the same workflow through guided setup, copy or import.

Inside a request, the header identifies the proposed revision and current live version. Use **Overview**, **Tokens**, **Risk signals**, **Auth levels**, **Rules**, **Flow**, **Test** and **Review** in any order. **Overview** shows applicable checks and links directly to the relevant editor. Choose **Discussion** to resolve comments or **Request history** to trace decisions and published versions.

Business authors use **My change requests**. Developers use **Review queue** and **Deployments**. The queue preserves filters when you return from a request. If another release changes the live baseline, the request owner compares the change and updates the baseline before resubmitting. After developer edits, business acceptance and independent technical approval apply to the revised policy. Deployments show when activation is awaiting runtime confirmation.

**Review** compares caller behavior in plain language, including required and backup tokens, risk conditions, path order and retry limits. When runtime confirmation is pending, use **Check runtime status** to refresh the evidence, then **Verify runtime confirmations** once all readers report the new version. An installed version keeps its confirmation status in Brands and Request history until verification is recorded.

### Staff accounts and workflow

Open the console on the server host to create the first administrator. Set
`STUDIO_BOOTSTRAP_KEY` before exposing the server to a network or reverse proxy.
No default accounts are shipped. Use HTTPS and secure cookies outside local development.
Set `STUDIO_ENVIRONMENT` separately for each deployment. Use separate databases
and brand directories for test and production.

1. Select **Request access**. Enter a work email, department, requested brand IDs
   and reason. With `spring.mail.host` and `STUDIO_MAIL_FROM` configured, enter the
   emailed code within 30 minutes. Otherwise the approver checks identity and email manually.
2. An administrator opens **People & access**, verifies the applicant, assigns a role
   and chooses brand access. Developers can be delegated business registration approval.
   Only administrators can grant staff roles. Disabling or changing permissions ends
   existing access on the next request.
3. **Home** shows work by status and ownership. Business users can create brands
   and work on granted brands. Developers and admins work across brands and see
   implementation details. Use **Brands → Start a change** to create an editable
   draft or choose the existing request by title. Multiple requests may target a brand independently.
4. A business author submits a passing draft for technical review. A developer claims
   it, requests changes or approves it. Editing the proposal clears sign-offs.
   Use **Send to business** to confirm developer edits. A technical author submits
   directly for business review. A separate technical reviewer must approve a
   developer-edited revision. For a complete round trip use a business account,
   a developer and an independent administrator or second developer.
5. Use **Discussion** to ask questions about rules, paths, tokens or tests. Resolve
   blocking comments before approval. In **Review**, compare live,
   submitted, previously marked or saved revisions and inspect regression outcomes.
   An authorized technical operator activates the approved version. **Request history**
   can start a rollback request with a prior version and its scenarios.

Keep real credentials and customer data out of scenarios, comments and notes.
Use the test simulator only with authorized test inputs. Staff access does not
protect the machine-facing caller API. Keep that endpoint on a trusted platform boundary.

For a guided example, choose
`RISK_DEMO` and open **Test**. The starter cases come from
[`risk-demo.json`](src/main/resources/policy-scenarios/risk-demo.json).

1. **Rules** links a rule to a requirement ID. Match all the conditions in a group.
   Add an OR group for another way to qualify. Drag rules or use the arrow buttons to
   change their order. The first match wins. Use the default level when none match.
2. **Auth levels** defines level requirements, token paths, backups, retry limits and waivers.
   **Risk signals** defines the signal catalog. **Flow** links decisions and paths to their editors.
   Select a scenario to highlight its effective level and final path.
3. **Test** accepts synthetic inputs only. Define the expected outcome from
   the requirement, including ordered prompts, or explicitly confirm a preview as the
   expectation. Saved scenarios and inputs become part of the policy history.
   The preview starts with a matched customer and models success or a specified count
   of failed checks. Use **Call simulator** for actual calls against published policies.
4. **Review** runs the same inputs against the live and draft versions and lists
   edits to the acceptance criteria separately. Submit a valid draft with at least one
   named case and all cases passing.

### Staff and policy API

Staff requests use the same-origin HTTP session and send `X-IVR-Studio: 1` for writes.
Unauthenticated requests receive 401, disallowed actions 403, invalid input 400 and
stale revision conflicts 409. The separate `/ivr/authenticate` contract is unchanged.

| Route | Use |
|---|---|
| GET `/api/staff/session` | Current member, environment and setup flags |
| POST `/api/staff/setup` | First administrator with name, email, password and configured setup key |
| POST `/api/staff/register` | Request business access with name, email, password, department, reason and brands array |
| POST `/api/staff/login` | Email and password, optional verification code or `resend`. Rejected applicants can supply a new reason and brands |
| POST `/api/staff/logout` | End staff session |
| GET `/api/staff/users` | All accounts for administrators or pending applicants for delegated developers |
| POST `/api/staff/users/{operation}` | approve, reject, update, enable or disable using email, role, brands, delegate, verified and note |
| GET `/api/staff/activity` | Accessible events. Add `?inbox=true` for personal notifications |
| POST `/api/staff/seen/{id}` | Mark notifications through that event read |
| GET `/api/policy-studio/requests` | Accessible change requests, owners, priority, status and allowed actions |
| GET `/api/policy-studio/brands` | Assigned live brands and new drafts |
| POST `/api/policy-studio/brands` | Create an onboarding request with policy and optional scenarios |
| GET `/api/policy-studio/brands/{brand}` | Published workspace or pre-upgrade draft. Add `?request=CR-…` for a proposal with actions, threads, comparisons and event history |
| POST `/api/policy-studio/brands/{brand}/{action}` | START creates an independent request. RESTORE takes a published version number. Other actions require `?request=CR-…` and the current request revision |
| GET `/api/policy-studio/risk-demo` | Packaged synthetic review for staff with RISK_DEMO access |

Each change response includes the updated workspace. Use its integer `revision` for
the next action. Send `policy` and `scenarios` on SAVE. DETAILS sets title and priority.
ASSIGN takes a reviewer email in `assignee`. COMMENT takes a note with optional
context and blocking flag, or a thread ID plus reply. An empty note with a thread ID
toggles resolution. SEEN marks a personal review point. RETURN, REVISE, WITHDRAW
and REJECT require a decision note. REOPEN and REBASE preserve the history.
The server derives the actor from the session and checks permissions for every action.

### Runtime confirmation

One Studio publisher per environment owns the SQLite database and writes external
brand files. New calls use the published configuration immediately on that instance.
Existing sessions retain their starting policy. The publisher verifies the installed
file and the runtime registry. For additional readers, mount the same trusted
brand directory, configure the same environment name and set a unique
`STUDIO_READER_ID` on each runtime. List these IDs in `STUDIO_EXPECTED_READERS`
on the publisher. Readers disable staff APIs and poll every five seconds. They
write per-node receipts in `.studio-readers`. Use synchronized clocks and grant
readers write access to the receipt directory. The publisher checks environment,
policy digest and a receipt timestamp after publication and less than 30 seconds
old. Use **Verify runtime confirmations** to finish a pending deployment. While
confirmation is pending the publisher is already serving the release. Investigate
missing readers before activating another change. This is a shared-filesystem
deployment model with one writer. It does not provide atomic cutover across nodes.

Optional `ruleId`, `pathId` and `waiverId` values identify decision outcomes. Keep them
unique across the brand and stable across edits. `requirementId` links a selection rule
to the originating requirement. For example, this rule selects Standard for an active
account or a customer in the specified segment, subject to subsequent policy checks.

```json
{
  "ruleId": "select-standard",
  "requirementId": "AUTH-104",
  "description": "Standard service",
  "level": "STANDARD",
  "conditions": [{ "type": "PARTY_ACTIVE" }],
  "alternatives": [
    { "conditions": [{ "type": "PARTY_ATTRIBUTE", "key": "segment", "value": "PREMIUM" }] }
  ]
}
```

## Onboarding a New Brand

A brand can reuse existing validators and customer data integrations. Studio stores drafts in SQLite and writes a JSON file to `config/brands/` on publication.

| Scenario | What it takes |
|---|---|
| **Dev / test brand** reusing the built-in token types | **Pure configuration.** One JSON file (or a few clicks in the UI). ~5 minutes. **No Java.** |
| **Production brand** reusing the built-in token types | Configuration **+** the real customer-lookup integration. That integration is written **once for the whole engine**, not per brand — if it already exists, your new brand is again pure config. |
| Brand needs a **token type that doesn't exist yet** | Small Java addition (a new `TokenValidator`). Rare. See [Extending the Engine](#extending-the-engine). |
| Brand needs **different validation** for an existing token | A small per-brand `BrandTokenValidatorOverride` bean. See [Extending the Engine](#extending-the-engine). |

### Three ways to create a brand

All three produce the same `config/brands/{brandId}.json` file and are equivalent at runtime.

#### A. Admin UI (easiest)

1. Start the app (`mvn spring-boot:run`) and open `http://localhost:8081/`.
2. Choose **Brands → New brand**. Use guided setup, copy a published policy with its
   acceptance scenarios, or import a policy JSON file or a Developer export.
3. In guided setup choose the starting level, required prompts and optional requirement
   ID. Review the suggested success case. **Create draft** saves it with the policy.
4. Set levels, retry limits and backup tokens under **Auth levels**. Configure risk inputs under **Risk signals**.
   The editor and flow display required tokens in runtime prompt order, regardless of selection order.
   Use **Rules** to select the starting level from caller facts, then
   **Test rule** to create an example linked to the originating requirement.
5. Check the expected results and add cases for exceptions. **Review** requires
   a valid policy, passing scenarios and approval. Publishing version 1 creates the
   runtime JSON and makes the new brand available to the call simulator.

From **Brands**, use **View live policy** to inspect a published configuration, **Start a change**
to begin editing, or **Resume draft** to continue an existing request.

#### B. REST API

Use the [staff and policy API](#staff-and-policy-api) with a signed-in session.
POST a policy and scenarios to `/api/policy-studio/brands`, then submit the resulting request for review.

#### C. Initial filesystem provisioning

Filesystem access is privileged. Restrict file writes to deployment operators and the publisher.
Use the reviewed workflow for subsequent changes.

Place `config/brands/{brandId}.json` directly in the directory and restart the app. Brand files are loaded at startup; a file that fails to parse is logged and skipped, not fatal.

> **Filename note:** the engine derives the filename from `brandId` by lowercasing it and replacing any character outside `[a-zA-Z0-9_-]` with `_`. So `brandId: "BRAND_C"` → `brand_c.json`.

### Annotated template

Copy this, rename `brandId`, and trim to the levels you need. (JSON has no comments — strip the `// …` notes before saving.)

```jsonc
{
  "brandId": "BRAND_C",                       // unique id; filename becomes brand_c.json
  // Note: disambiguation is always-on and not configurable — no block to add here.

  "levelRules": {
    "BASIC": {                                 // simplest level: identify by account number only
      "paths": [
        {
          "pathIndex": 0,
          "description": "Account lookup",
          "requiredTokens": ["ACCOUNT_NUMBER"],
          "backupTokens": null
        }
      ],
      "maxRetriesPerToken": 3,
      "lockoutSeconds": 300
    },

    "STANDARD": {                              // two paths: primary + an automatic fallback
      "paths": [
        {
          "pathIndex": 0,
          "description": "Account + PIN",
          "requiredTokens": ["ACCOUNT_NUMBER", "PIN"],
          "backupTokens": {
            "PIN": ["SSN_LAST4", "DATE_OF_BIRTH"]   // caller may offer these in place of PIN
          }
        },
        {
          "pathIndex": 1,
          "description": "Account + OTP fallback",   // used when path 0 exhausts retries
          "requiredTokens": ["ACCOUNT_NUMBER", "OTP"],
          "backupTokens": null
        }
      ],
      "maxRetriesPerToken": 3,
      "lockoutSeconds": 600
    }
  }
}
```

A real, minimal example already in the repo: [`config/brands/test_brand.json`](config/brands/test_brand.json).

### What validation enforces

Studio and the `/validate` endpoint run `BrandService.validate()`. A config is rejected (HTTP 400) unless **all** of these hold:

1. `brandId` is present and non-blank.
2. `levelRules` has at least one level unless the brand only identifies callers.
3. Every level has at least one `TokenPath`.
4. Every path has at least one entry in `requiredTokens`.
5. Any risk configuration is coherent: declared factors have codes/value types/domains, every condition references a known factor and a compatible operator, and every waived token belongs to its path.

The four structural rules above are mandatory; risk blocks are validated when present, and everything else (retries, lockout, backups, disambiguation) is optional and defaulted.

### Onboarding checklist

1. **Gather requirements** — which auth levels does this brand offer, and which tokens prove each level?
2. **Confirm token coverage** — every token you reference must be one of the seven [built-in types](#built-in-token-types). If you need a new one, see [Extending the Engine](#extending-the-engine).
3. **Draft the config** — start from the template above or copy an existing file in `config/brands/`.
4. **Validate** — `POST /api/brands/validate` (or rely on the UI, which validates on save).
5. **Activate** — submit a Studio request and complete the approval workflow.
6. **Smoke test** — run a full session against the brand (below).
7. **Retain release evidence** — back up the database and configuration files for this environment.

### Smoke test

With the brand created and the server running on `:8081`, drive a full session through `POST /ivr/authenticate`. Test values just need to satisfy the format rules (the stub party lookup accepts any caller).

```bash
# 0. Confirm activation in Studio history.

# 1. Start a session aiming for STANDARD -> response carries a sessionId + next required token
curl -X POST http://localhost:8081/ivr/authenticate \
  -H "Content-Type: application/json" \
  -d '{"brandId":"BRAND_C","callerId":"5551234567","targetLevel":"STANDARD"}'

# 2. Submit the account number (use the sessionId from step 1)
curl -X POST http://localhost:8081/ivr/authenticate \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"<id>","tokenType":"ACCOUNT_NUMBER","tokenValue":"123456789"}'

# 3. Submit a PIN (length >= 4) -> expect status AUTHENTICATED at STANDARD
curl -X POST http://localhost:8081/ivr/authenticate \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"<id>","tokenType":"PIN","tokenValue":"1234"}'
```

You can also run this end-to-end from the **Dashboard** test console in the UI, or explore the API interactively at `http://localhost:8081/swagger-ui.html`.

---

## Extending the Engine

Most maintenance is pure configuration. This section covers the cases that **do** require code — adding token types, auth levels, disambiguation rules, brand-specific validators, and replacing the stub integrations.

### What needs code vs. what doesn't

| Task | Code change? | How |
|---|---|---|
| Add a new brand | ❌ No | JSON file, UI, or API |
| Change a brand's token paths / retries / lockout | ❌ No | Edit JSON file or use UI |
| Gate a level on risk, waive tokens, or add a risk factor | ❌ No | `risk`, `riskRequirements`, `riskWaivers`, `riskConditions` in brand JSON (see [Risk factors](#risk-factors--risk-adaptive-authentication)) |
| Add a transfer policy | ❌ No | Edit `config/transfers/transfer-policies.json` (restart) |
| Add a new token type | ✅ Yes | Enum + validator + prompt text |
| Add a new auth level | ✅ Yes | Enum rank + update brand configs |
| Add a disambiguation rule type | ✅ Yes | Implement `DisambiguationRule` + register in engine |
| Brand-specific validation logic | ✅ Yes | `BrandTokenValidatorOverride` Spring bean |
| Verify a token against a real backend | ✅ Yes | `TokenLookupService` + `DefaultVerificationBindings` (see [Backend verification sources](#backend-verification-sources)) |
| Replace stub party lookup / preferences / risk signals | ✅ Yes | Implement the interface + disable the stub (`ivr.risk.stub-enabled=false` for risk) |

> Per project rule, **any new validator or engine behavior change needs a unit/integration test** under `src/test/java/com/yourco/ivr/`.

### Adding a new token type

Four code changes; no other files are affected.

**Step 1 — Add to the `TokenType` enum** (`domain/TokenType.java`):

```java
public enum TokenType {
    ACCOUNT_NUMBER("account number"), PIN("PIN"), OTP("one-time passcode"),
    SSN_LAST4("last 4 digits of your SSN"), VOICE_PRINT("voice verification"),
    DATE_OF_BIRTH("date of birth"), CARD_LAST4("last 4 digits of your card"),
    SECURITY_QUESTION("security question answer");   // ← add here (displayName drives prompts)

    private final String displayName;

    TokenType(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }
}
```

**Step 2 — Create a validator** (`validator/impl/SecurityQuestionValidator.java`):

```java
package com.yourco.ivr.validator.impl;

import com.yourco.ivr.domain.TokenType;
import org.springframework.stereotype.Component;

@Component
public class SecurityQuestionValidator extends AbstractTokenValidator {

    @Override
    public TokenType supportedType() {
        return TokenType.SECURITY_QUESTION;
    }

    @Override
    protected boolean matches(String tokenValue) {
        // Stub: accept any non-blank answer; replace with a real verification call
        return !tokenValue.trim().isEmpty();
    }
}
```

`@Component` is all that's needed — `TokenValidatorRegistry` auto-discovers all `TokenValidator` beans on startup (the shared `AbstractTokenValidator` base handles null-checks and the `ValidationResult.fail(INVALID)` plumbing).

**Step 3 — (Optional) custom prompt text** — prompts are generated from the enum's `displayName` automatically (`PromptResolver.tokenName()` returns `tokenType.getDisplayName()`), so no code change is needed here.

**Step 4 — (Only if the token can identify a party)** add a `Party` field accessor in `engine/PartyTokenFields.java` (`FIELD_ACCESSORS`):

```java
map.put(TokenType.SECURITY_QUESTION, Party::getSecurityAnswer);
```

If the token is only used for auth (not disambiguation), skip Step 4. Then reference it in brand configs: `"requiredTokens": ["ACCOUNT_NUMBER", "SECURITY_QUESTION"]`. A restart is required for the enum + validator code changes.

### Adding a new auth level

Auth levels have a fixed rank order. Adding one touches two places.

**Step 1 — Add to the `AuthLevel` enum** (`domain/AuthLevel.java`):

```java
public enum AuthLevel {
    NONE(0), BASIC(1), STANDARD(2), ELEVATED(3), ADMIN(4),
    SUPER_ADMIN(5);   // ← add with the next rank
    ...
}
```

Ranks must be unique and ordered correctly — `isHigherThan()` compares them numerically.

**Step 2 — Add rules to the brands that need it.** Add a `SUPER_ADMIN` entry to `levelRules` in whichever brand configs require it. Brands that don't define a level simply cannot be escalated to it. No other code changes needed.

### Adding a new disambiguation rule

Disambiguation rules filter the candidate party list before token-based resolution begins.

**Step 1 — Implement the interface** (`engine/impl/PreferBusinessAccountRule.java`):

```java
package com.yourco.ivr.engine.impl;

import com.yourco.ivr.domain.Party;
import com.yourco.ivr.engine.DisambiguationRule;

import java.util.List;
import java.util.stream.Collectors;

public class PreferBusinessAccountRule implements DisambiguationRule {

    @Override
    public List<Party> apply(List<Party> parties) {
        List<Party> business = parties.stream()
            .filter(Party::isBusinessAccount)
            .collect(Collectors.toList());
        // Only filter if it doesn't eliminate everyone
        return business.isEmpty() ? parties : business;
    }
}
```

Do **not** annotate with `@Component` — rules are instantiated directly by the engine.

**Step 2 — Add it to the fixed rule chain** in the `DisambiguationEngine` constructor (broader filters first):

```java
this.rules = Arrays.asList(
    new ExcludeInactiveRule(),
    new PrimaryAniRule(),
    new PreferBusinessAccountRule());
```

The rule chain is hardcoded and not configurable per brand — the new rule applies to **every** brand.

### Brand-specific validator overrides

Sometimes one brand needs stricter or different validation for a token type (e.g. BRAND_B validates PINs against a different backend). Use `BrandTokenValidatorOverride`:

```java
package com.yourco.ivr.validator;

import com.yourco.ivr.domain.TokenType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ValidatorOverrideConfig {

    @Bean
    public BrandTokenValidatorOverride brandBPinOverride() {
        return new BrandTokenValidatorOverride("BRAND_B", new TokenValidator() {
            @Override
            public TokenType supportedType() { return TokenType.PIN; }

            @Override
            public ValidationResult validate(TokenValidationContext ctx) {
                boolean ok = myBackend.verifyPin(ctx.getCallerId(), ctx.getTokenValue());
                return ok ? ValidationResult.ok()
                          : ValidationResult.fail(ValidationErrorCode.INVALID);
            }
        });
    }
}
```

`TokenValidatorRegistry` automatically picks up all `BrandTokenValidatorOverride` beans. When a session belongs to `BRAND_B` and submits `PIN`, the override is used; all other brands and token types still use the default validators.

### Replacing stubs with real implementations

The engine ships with three stub implementations for these integration points. Replace them before going to production.

**`PartyLookupProvider` — looks up parties by ANI:**

```java
@Component
@Primary   // or remove @Component from StubPartyLookupProvider
public class CrmPartyLookupProvider implements PartyLookupProvider {

    private final CrmClient crm;

    public CrmPartyLookupProvider(CrmClient crm) {
        this.crm = crm;
    }

    @Override
    public List<Party> lookupByAni(String callerId) {
        return crm.findPartiesByPhoneNumber(callerId)
            .stream()
            .map(this::toParty)
            .collect(Collectors.toList());
    }
    ...
}
```

The engine handles the three outcomes automatically: **0 parties** → 400 `UNKNOWN_CALLER`; **1 party** → proceeds to auth; **N parties** → enters disambiguation.

**`CustomerPreferenceProvider` — loads per-customer token preferences:**

```java
@Component
@Primary
public class DbCustomerPreferenceProvider implements CustomerPreferenceProvider {

    @Override
    public CustomerPreference getPreferences(String partyId, String brandId) {
        CustomerPreference prefs = new CustomerPreference();
        prefs.setBlockedTokens(db.getBlockedTokens(partyId, brandId));
        prefs.setMaxAllowedLevel(db.getMaxLevel(partyId, brandId));
        return prefs;
    }
}
```

`blockedTokens` — the engine will skip these token types and try backup alternatives or the next fallback path automatically.

**`RiskSignalProvider` — supplies risk signals for a call:**

```java
@Component
public class TrustPlatformRiskSignalProvider implements RiskSignalProvider {

    @Override
    public Map<String, String> lookup(RiskSignalContext context) {
        return riskClient.signalsFor(context.getCallerId());
    }
}
```

Set `ivr.risk.stub-enabled=false` when you provide a real implementation, so two providers do not resolve the same call. `StubRiskSignalProvider` derives the built-in factors from the resolved party's `trustId` / `slxScore` attributes and `primaryAni`.

### Stub data (for tests)

`StubPartyLookupProvider` returns one party per `callerId` with `partyId = "STUB-<callerId>"`, `accountNumber = callerId`, `active = true`, `primaryAni = true`. `StubCustomerPreferenceProvider` returns empty preferences (no blocked tokens, no level cap). `StubRiskSignalProvider` derives `TRUST_ID`, `SLX_SCORE`, and `ANI_MATCH` from the party's `trustId` / `slxScore` attributes and `primaryAni`; the stub ships two risk-focused callers, `5550000200` (trusted) and `5550000300` (risky). Override these in tests using `@MockBean` when you need specific scenarios.

---

## Project Structure

```
src/main/java/com/yourco/ivr/
├── api/                    # REST layer
│   ├── AuthenticateController.java  # Unified session endpoints (start/token/escalate/transfer)
│   ├── BrandController.java         # Legacy brand reads and validation
│   ├── IvrExceptionHandler.java     # Global error handler
│   ├── LookupServiceController.java # Lookup service discovery API
│   ├── RiskFactorController.java    # Risk factor catalog (GET /api/risk-factors)
│   ├── SessionAdminController.java  # Session inspection / force-end admin API
│   ├── TransferPoliciesController.java # Transfer policy CRUD (hot-reload)
│   ├── action/                      # RequestAction + discriminator for the unified endpoint
│   └── dto/                         # Request/Response DTOs
├── domain/                 # Core domain model
│   ├── AuthLevel.java              # Auth level enum with rank
│   ├── TokenType.java              # 7 token types
│   ├── SessionPhase.java           # DISAMBIGUATION / AUTHENTICATING
│   ├── IvrSession.java             # Full session state (versioned)
│   ├── SessionStatus.java          # Session lifecycle states
│   ├── Party.java                  # Customer party record
│   ├── CustomerPreference.java     # Blocked tokens, max level caps
│   ├── RiskProfile.java            # Resolved risk signals + provenance
│   ├── RiskSignalSource.java       # REQUEST / PROVIDER / DEFAULT
│   └── config/                     # Brand config model + transfer policy
│       ├── BrandAuthConfig.java
│       ├── LevelRule.java
│       ├── TokenPath.java
│       ├── RiskPolicyConfig.java
│       ├── RiskFactorDefinition.java
│       ├── RiskCondition.java
│       ├── RiskWaiver.java
│       ├── RiskOperator.java
│       ├── RiskValueType.java
│       ├── RiskUnmetAction.java
│       ├── TransferPolicy.java
│       └── TransferPoliciesConfig.java
├── engine/                 # Auth state machine
│   ├── AuthEngine.java             # Core engine (pref filtering + two-stage validation)
│   ├── AuthPolicyApplier.java      # Risk profile + level determination + risk cap on party resolution
│   ├── AttemptCoordinator.java     # Retry/lockout coordination
│   ├── DisambiguationEngine.java   # Party resolution + token matching
│   ├── DisambiguationRule.java     # Rule interface
│   ├── EngineConfig.java / PartyTokenFields.java
│   ├── PromptResolver.java         # Prompt text (from TokenType displayName)
│   ├── impl/                       # ExcludeInactiveRule, PrimaryAniRule (always-on)
│   ├── path/                       # ActivePath + ActivePathManager (fallback progression)
│   ├── preference/                 # PreferenceFilter (blocked-token skipping)
│   ├── response/                   # ResponseAssembler + ProcessingLog
│   ├── slot/                       # TokenSlotResolver (backup/alternative mapping)
│   └── validation/                 # ExternalValidator (format + backend pipeline)
├── lookup/                 # Backend token verification
│   ├── TokenLookupService.java     # SPI — pluggable backend verifier
│   ├── LookupServiceRegistry.java  # Auto-built registry of all services
│   ├── VerificationBindings.java   # In-code token→service binding interface
│   ├── DefaultVerificationBindings.java  # Default impl
│   ├── VerificationBinding.java    # Binding config (serviceId, params, failClosed)
│   ├── LookupRequest.java / LookupResult.java
│   ├── LookupExecutor.java         # Timeout + circuit breaker around backend calls
│   ├── LookupUnavailableException.java
│   └── impl/StubLookupService.java # Configurable dev stub
├── partylookup/            # ANI → Party resolution
│   ├── PartyLookupProvider.java
│   └── StubPartyLookupProvider.java
├── preference/             # Customer preferences
│   ├── CustomerPreferenceProvider.java
│   └── StubCustomerPreferenceProvider.java
├── risk/                   # Risk factors, profile resolution, policy + waiver evaluation
│   ├── BuiltInRiskFactor.java      # TRUST_ID / SLX_SCORE / ANI_MATCH
│   ├── RiskFactorCatalog.java      # Built-ins + brand-declared factors
│   ├── RiskProfileService.java     # Request → provider → default resolution
│   ├── RiskSignalProvider.java     # SPI for external risk signals
│   ├── RiskSignalContext.java
│   ├── StubRiskSignalProvider.java # Dev/test provider (party attributes)
│   ├── RiskEvaluationEngine.java   # Condition semantics + effective required tokens
│   ├── RiskPolicyEngine.java       # CAP / REDIRECT_TO_AGENT decisions
│   └── RiskDecision.java
├── service/
│   ├── AuthenticateService.java    # Session orchestrator
│   └── BrandService.java           # Brand file CRUD orchestrator
├── validator/
│   ├── TokenValidator.java         # Interface (format checks)
│   ├── TokenValidatorRegistry.java
│   ├── ValidationResult.java       # Shared validation outcome (ok / fail / error)
│   └── impl/                       # AbstractTokenValidator + 7 stub validators
├── registry/
│   ├── BrandRulesRegistry.java
│   ├── BrandRulesLoader.java       # Loads brand configs at startup
│   └── TransferPoliciesRegistry.java # Loads transfer policies at startup
├── repository/
│   ├── DatabaseConfig.java         # DB schema initializer
│   ├── SessionRepository.java      # Interface
│   └── SqliteSessionRepository.java # SQLite + JdbcTemplate + optimistic locking
├── exception/              # Custom exceptions (mapped to HTTP status by the handler)
├── IvrAuthEngineApplication.java
└── OpenApiConfig.java

src/main/resources/
├── application.properties
├── schema.sql
└── static/                  # Admin Console SPA (built from src/main/ui/, checked in)

src/main/ui/                 # React admin console source (builds into resources/static/)
├── src/
│   ├── App.tsx              # Layout + navigation (7 pages)
│   ├── pages/               # Dashboard, Brands, BrandEditor, ActiveSessions,
│   │                        # SessionLog, LookupServices, TransferPolicies
│   ├── components/          # Shared + dashboard components
│   └── lib/                 # api.ts, ivrMeta.ts, sessions.ts, styles.ts, utils.ts
├── package.json
└── vite.config.ts           # outDir → ../resources/static

config/brands/               # External brand config directory (loaded at startup)
├── brand_a.json              # BRAND_A — full example with 3 levels, backup tokens
├── brand_b.json              # BRAND_B — simpler config with 2 levels
├── id_only_brand.json        # ID_ONLY_BRAND — identification-only mode
├── id_only_no_rules.json     # ID_ONLY_NO_RULES — identification-only, no level rules
├── risk_demo.json            # RISK_DEMO — risk requirements, waivers, risk level determination
├── path_risk_demo.json       # PATH_RISK — risk-gated auth paths (light path vs PIN fallback)
└── test_brand.json           # TEST_BRAND — test brand with 2 levels

config/transfers/             # External transfer policy directory
└── transfer-policies.json    # Per-source token/level policies

src/test/java/com/yourco/ivr/
├── IvrAuthIntegrationTest.java                 # Auth, transfer, backup, fallback
├── DisambiguationAndPreferenceTest.java        # Disambiguation + preferences (uses MockBean)
├── BackendVerificationIntegrationTest.java     # Backend verification pipeline
├── IdentificationOnlyIntegrationTest.java      # Identification-only brand mode
├── RiskPolicyIntegrationTest.java              # Risk caps, waivers, escalation, transfers
├── RiskPathPolicyIntegrationTest.java          # Risk-gated path selection + fallback skipping
├── RiskDisambiguationIntegrationTest.java      # Risk signals across disambiguation rounds
├── RiskStubDisabledIntegrationTest.java        # Fail-closed defaults without a risk provider
├── risk/RiskEvaluationEngineTest.java          # Condition semantics + waivers
├── risk/RiskPolicyEngineTest.java              # CAP / REDIRECT decisions
├── risk/RiskProfileServiceTest.java            # Signal precedence + validation
├── lookup/LookupExecutorTest.java              # Timeout + circuit breaker
├── registry/BrandRulesRegistryTest.java        # Registry reload behavior
└── validator/TokenValidatorRegistryTest.java   # Validator discovery
```

---

## Testing

**Every new feature or engine behavior change requires a new test.** Tests live in `src/test/java/com/yourco/ivr/` and are `@SpringBootTest(webEnvironment = RANDOM_PORT)` integration tests using `TestRestTemplate`. The SQLite DB is created fresh per test run.

```bash
mvn test                          # run all tests
mvn test -Dtest=IvrAuthIntegrationTest    # run a specific class
```

**What to test for new tokens:**
- Happy path — submit the new token, session reaches `AUTHENTICATED`
- Failure path — submit wrong value N times, verify lockout or path switch
- Backup path — if the token is a backup for another, verify it's accepted

**What to test for new brands:**
- Start a session, verify the correct `nextRequiredToken` is returned
- Complete the primary path, verify `AUTHENTICATED`
- Exhaust retries, verify the fallback path activates

---

## Tech Stack

| Component | Choice | Rationale |
|---|---|---|
| Language | Java 8 | Enterprise compatibility |
| Framework | Spring Boot 2.7.18 | Last Spring Boot version supporting Java 8 (uses `javax.*`, not `jakarta.*`) |
| Database | SQLite (via JdbcTemplate) | Zero-config embedded database |
| Config format | JSON (via Jackson) | Portable, well-supported by Spring Boot |
| API docs | Springdoc OpenAPI 1.7 | Auto-generates Swagger UI from annotations |
| Build | Maven | Industry standard for enterprise Java |
| Code gen | Lombok | Reduces boilerplate |
| Frontend | React 19, Vite, TypeScript, Tailwind CSS 3 | Minimal-dependency admin UI |
| Testing | JUnit 5 + SpringBootTest | Integration tests with real HTTP calls |

---

## Security Considerations

- **Never log raw token values** — log only `tokenType` and validation outcome (`PASS` / `FAIL`)
- Raw token values (PINs, SSNs, account numbers) are never persisted to the database — the `collected_tokens` column is always null; values exist in memory only for the duration of a single request
- Session IDs are UUIDs — no sequential enumeration possible
- Lockout is enforced server-side and cannot be bypassed
- **`riskSignals` are trusted platform input** — populate them only from the IVR/contact-center platform (which already vouches for `callerId`), never from end-caller input and never by exposing the field to untrusted clients; a caller could otherwise self-declare `TRUST_ID=GREEN` and satisfy risk requirements. Production deployments must also disable the stub risk provider (`ivr.risk.stub-enabled=false`) and control the network boundary of the authenticate API
- Use HTTPS in production — token values are submitted via the API

---

## Further Documentation

- **[Technical Spec](IVR_Auth_Engine_Technical_Spec.md)** — Full system design document (must stay in sync with code changes)
- **[Lookup Service Design](LOOKUP_SERVICE_DESIGN.md)** — Backend token verification architecture
- **[GitHub Guide](.github/github-instructions.md)** — Contribution workflow, branching strategy, and PR checklist
- **[Swagger UI](http://localhost:8081/swagger-ui.html)** — Interactive API documentation (run the service first)
- **[Admin Console](http://localhost:8081/)** — Web UI for the test console, brand editor, session monitoring, and transfer policies

> Per project rule, update `README.md` and the Technical Spec whenever endpoints, brand config structure, or engine behavior changes.

---

## License

Proprietary — Internal Use
