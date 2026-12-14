# IVR Token Authentication Engine
### Multi-Brand | Progressive Auth Levels | Rule-Driven
**Technical Implementation Document — Version 2.1 | Java 8 | Spring Boot 2.7.x**

---

## Table of Contents

1. [System Overview](#1-system-overview)
2. [Domain Model](#2-domain-model)
3. [Brand Configuration (JSON)](#3-brand-configuration-json)
4. [Auth Engine — Core Logic](#4-auth-engine--core-logic)
5. [Token Validator Layer](#5-token-validator-layer)
6. [Call Transfer](#6-call-transfer)
7. [REST API Specification](#7-rest-api-specification)
8. [Session Service](#8-session-service)
9. [Session Storage (SQLite)](#9-session-storage-sqlite)
10. [Key Sequence Flows](#10-key-sequence-flows)
11. [Exception Handling](#11-exception-handling)
12. [Package Structure](#12-package-structure)
13. [Party Disambiguation](#13-party-disambiguation)
14. [Customer Preferences](#14-customer-preferences)
15. [Risk Factors & Risk-Adaptive Authentication](#15-risk-factors--risk-adaptive-authentication)

---

## 1. System Overview

This document specifies the design and implementation of a multi-brand IVR Token Authentication Engine built on Java 8 and Spring Boot 2.7.x. The system allows multiple brands to define independent authentication rule sets, share token validators, and handle call transfer. Callers can target a specific auth level, upgrade mid-session, and reuse previously validated tokens within the same session.

### 1.1 Core Capabilities

- **Multi-brand rule isolation** — each brand carries its own level definitions, token paths, retry limits, and lockout policies
- **Shared token validators** — a global registry of validators (OTP, PIN, account number, voice, etc.) any brand can reference
- **Backend verification** — a staged pipeline (format gate → optional party-field check for identification-only brands → optional backend lookup) verifies tokens against systems of record via pluggable `TokenLookupService`
- **Progressive authentication** — a session starts at `NONE`, reaches targeted levels step by step, and can escalate further without restarting
- **Risk-adaptive authentication** — brands can gate each auth level on risk signals (trust ID, SLX score, ANI match, or brand-declared factors), waive tokens when risk conditions hold, and cap or redirect risky callers
- **Identification-only mode** — brands that only need to identify the caller (no auth tokens) can set `identificationOnly: true`
- **Declarative rules** — all brand behaviour is driven by JSON config; no logic changes require code deployments
- **Call transfer support** — external IVR systems can transfer callers mid-authentication with pre-validated tokens; per-source policies control which tokens and auth levels are honored

### 1.2 High-Level Architecture

| Layer | Responsibility |
|---|---|
| REST API | Accepts IVR platform calls; classifies each payload into a `RequestAction` and maps HTTP to session commands |
| Auth Engine | Core state machine; drives path progression and the token submission lifecycle. Delegates path navigation, slot resolution, preference filtering, validation, and response building to focused sub-components |
| Engine sub-components | `ActivePathManager` (path resolution/switching), `TokenSlotResolver` (backup→slot mapping + accepted tokens), `PreferenceFilter` (blocked-token skipping), `ExternalValidator` (two/three-stage validation), `ResponseAssembler` (response construction), `PromptResolver` (caller-facing prompt text) |
| Rules Registry | Loads and serves brand-specific `BrandAuthConfig` objects from external `./config/brands/` directory |
| Validator Registry | Maps token types to their `TokenValidator` implementations |
| Lookup Service Registry | Maps service IDs to `TokenLookupService` implementations for backend verification |
| Transfer Policies Registry | Loads and serves per-source `TransferPolicy` objects from external `./config/transfers/` |
| Session Store | SQLite-backed via JdbcTemplate; holds `IvrSession` with full token/level/party state; optimistic locking via version column |
| Party Lookup | Pluggable interface for ANI → Party resolution |
| Disambiguation Engine | Fixed rule chain + token matching for multi-party resolution |
| Customer Preference Provider | Loads per-customer blocked tokens and level caps |

---

## 2. Domain Model

### 2.1 Core Enums

```java
// TokenType.java — each constant carries a human-readable display name used in IVR prompts
public enum TokenType {
    ACCOUNT_NUMBER("account number"),
    PIN("PIN"),
    OTP("one-time passcode"),
    SSN_LAST4("last 4 digits of your SSN"),
    VOICE_PRINT("voice verification"),
    DATE_OF_BIRTH("date of birth"),
    CARD_LAST4("last 4 digits of your card");

    private final String displayName;
    TokenType(String displayName) { this.displayName = displayName; }
    public String getDisplayName() { return displayName; }
}

// AuthLevel.java  — rank drives upgrade comparisons
public enum AuthLevel {
    NONE(0), BASIC(1), STANDARD(2), ELEVATED(3), ADMIN(4);

    private final int rank;
    AuthLevel(int rank) { this.rank = rank; }
    public int getRank() { return rank; }
    public boolean isHigherThan(AuthLevel other) { return this.rank > other.rank; }
}
```

### 2.2 Brand Configuration Model

```java
// BrandAuthConfig.java
@Data
public class BrandAuthConfig {
    private String brandId;                           // e.g. "BRAND_A"
    private Map<AuthLevel, LevelRule> levelRules;     // one rule per level (not required when identificationOnly)
    private boolean identificationOnly;               // when true: identify-and-stop, access level stays NONE
    private LevelDeterminationConfig levelDetermination; // optional: derive target level from call conditions
    private RiskPolicyConfig risk;                    // optional: unmet-requirement action + brand-declared factors
}
// Disambiguation is always-on and not configurable — see DisambiguationEngine (fixed 3-round
// limit + EXCLUDE_INACTIVE / PREFER_PRIMARY_ANI rule chain). No per-brand config.

// LevelDeterminationConfig.java — optional declarative level selection
@Data
public class LevelDeterminationConfig {
    private List<LevelSelectionRule> rules;   // evaluated in order; first match wins
    private AuthLevel defaultLevel;           // used when no rule matches
}

// LevelSelectionRule.java
@Data
public class LevelSelectionRule {
    private String description;               // human label, surfaced in the processing log
    private AuthLevel level;                  // level selected when all conditions pass
    private List<LevelCondition> conditions;  // all must pass; empty = always match
    private List<RiskCondition> riskConditions; // optional: ANDed with conditions (see §15)
}

// LevelCondition.java + LevelConditionType.java
@Data
public class LevelCondition {
    private LevelConditionType type;          // ANI_MATCHED | PARTY_ACTIVE | PRIMARY_ANI | PARTY_ATTRIBUTE
    private String key;                       // required when type = PARTY_ATTRIBUTE (attribute map key)
    private String value;                     // expected attribute value (PARTY_ATTRIBUTE)
}

// LevelRule.java
@Data
public class LevelRule {
    private List<TokenPath> paths;              // ordered routes: [0]=primary, [1..n]=alternatives
    private int maxRetriesPerToken;             // default retries per required-token slot
    private Map<TokenType, Integer> tokenRetryLimits;  // per-token retry overrides
    private int lockoutSeconds;                 // 0 = no lockout
    private RiskConditionGroup riskRequirements; // group that must hold for this level

    public int getMaxRetriesFor(TokenType tokenType) {
        if (tokenRetryLimits != null && tokenRetryLimits.containsKey(tokenType)) {
            return tokenRetryLimits.get(tokenType);
        }
        return maxRetriesPerToken;
    }
}

// TokenPath.java
@Data
public class TokenPath {
    private String pathId;                   // optional stable id used by scenarios
    private List<TokenType> requiredTokens;  // ordered: the IVR prompts in this exact order
    private String description;              // e.g. "PIN route"

    // Optional: maps a required token to alternative tokens that can satisfy it.
    // Keys must be required tokens of this path; alternatives must not duplicate another slot.
    private Map<TokenType, List<TokenType>> backupTokens;

    // Optional route eligibility: the engine uses this route only when the group holds;
    // otherwise it skips to the next eligible route (see §15.7).
    private RiskConditionGroup riskConditions;

    // Optional compensating controls: when the `when` group holds, waivedTokens
    // are removed from this route's requirements for the session (see §15.7).
    private List<RiskWaiver> riskWaivers;
}

// RiskConditionGroup.java — a boolean tree of conditions
@Data
public class RiskConditionGroup {
    private ConditionMatch match = ConditionMatch.ALL; // ALL (and) | ANY (or)
    private List<RiskCondition> conditions;            // leaf predicates
    private List<RiskConditionGroup> groups;           // nested groups, evaluated first
}
```

**Risk policy model.** `riskRequirements` (level gate), `paths[].riskConditions` (route eligibility), `riskWaivers[].when` (compensating controls), and `riskConditions` on level-determination rules carry `RiskCondition` predicates over the three built-in factors (`TRUST_ID`, `SLX_SCORE`, `ANI_MATCH`) plus any factor a brand declares in `risk.factors` (`RiskFactorDefinition`). Every requirement is a `RiskConditionGroup`: `match: ALL` requires every child, `match: ANY` requires one, and `groups` nest, so `(A AND B) OR C` is expressible. A legacy flat array is deserialised as an `ALL` group, and a simple `ALL` group is serialised back as an array. The brand-level action when a level's requirements — or all of its routes — are unmet lives in `RiskPolicyConfig.onUnmetRequirement` (`CAP` or `REDIRECT_TO_AGENT`). The resolved values for one session are held in `RiskProfile` (see §15).

**Identification-only brands.** When `identificationOnly = true`, the brand's goal is identification rather than authentication. Party lookup and disambiguation run unchanged. Two sub-modes are supported:

- **No `NONE` rule (pure identify-and-stop).** The moment a single party is resolved, the engine finalizes the session via `AuthEngine.onPartyResolved()` → `finalizeIdentification()` without collecting any tokens: it sets `currentLevel = NONE`, `targetLevel = NONE`, `status = AUTHENTICATED`, and returns the `matchedPartyId`.
- **With a `NONE`-level rule (identification-token collection).** The brand may define a `levelRules` entry keyed `NONE` whose paths list identification tokens (e.g. `ACCOUNT_NUMBER` + `PIN`). On party resolution the engine runs normal progress evaluation against the `NONE` rule, prompting for each token. These tokens are verified against the matched `Party`'s fields by `ExternalValidator` (see §4.4). Authentication completes (`status = AUTHENTICATED`, `currentLevel` stays `NONE`) once the `NONE` path is satisfied. Any `initialTokens` are consumed at start only when a `NONE` rule is present.

For identification-only brands the `start` request always forces `targetLevel = NONE`, `levelRules` are not strictly required (`BrandService.validate()` relaxes the check), and `escalate()` is rejected with an `IllegalArgumentException` (HTTP 400).

### 2.3 Session State

```java
// IvrSession.java
@Data
public class IvrSession {
    private String sessionId;
    private String brandId;
    private String callerId;
    private AuthLevel currentLevel;            // highest confirmed level
    private AuthLevel targetLevel;             // what caller is trying to reach
    private SessionStatus status;
    private SessionPhase phase;                // DISAMBIGUATION or AUTHENTICATING

    // Tokens collected this session (raw values — encrypt at rest)
    private Map<TokenType, String> collectedTokens;

    // Tokens fully validated — key to auth decisions
    private Set<TokenType> validatedTokens;

    // Tracks per-token attempt counts within the active path
    private Map<TokenType, Integer> attemptCounts;

    // Active path index per level (allows independent path tracking)
    private Map<AuthLevel, Integer> activePathIndexByLevel;

    // Party disambiguation fields
    private List<Party> candidateParties;
    private Party matchedParty;
    private CustomerPreference customerPreferences;
    private int disambiguationAttemptCount;

    // Risk signals resolved once the party is known; persisted and returned in responses
    private RiskProfile riskProfile;

    // Source system that transferred this call (null if session started locally)
    private String transferredFrom;

    // Optimistic locking for concurrent update safety
    private int version;

    private Instant lockedUntil;
    private Instant createdAt;
    private Instant lastActivityAt;
}

public enum SessionStatus {
    COLLECTING, VALIDATING, AUTHENTICATED, REDIRECT_TO_AGENT, EXPIRED, FAILED
}

public enum SessionPhase {
    DISAMBIGUATION, AUTHENTICATING
}
```

---

## 3. Brand Configuration (JSON)

Each brand's rule set lives in its own JSON file in the external directory (`./config/brands/`), loaded at startup and managed via the UI or API. Brand IDs must match exactly what the IVR platform sends in session start requests.

### 3.1 Brand A — Full Example

```json
{
  "brandId": "BRAND_A",
  "levelRules": {
    "BASIC": {
      "paths": [
        {
          "pathIndex": 0,
          "description": "Account lookup",
          "requiredTokens": ["ACCOUNT_NUMBER"]
        }
      ],
      "maxRetriesPerToken": 3,
      "lockoutSeconds": 0
    },
    "STANDARD": {
      "paths": [
        {
          "pathIndex": 0,
          "description": "Account + PIN",
          "requiredTokens": ["ACCOUNT_NUMBER", "PIN"]
        },
        {
          "pathIndex": 1,
          "description": "Account + OTP fallback",
          "requiredTokens": ["ACCOUNT_NUMBER", "OTP"]
        }
      ],
      "maxRetriesPerToken": 3,
      "lockoutSeconds": 300
    },
    "ELEVATED": {
      "paths": [
        {
          "pathIndex": 0,
          "description": "Full factor",
          "requiredTokens": ["ACCOUNT_NUMBER", "PIN", "OTP"]
        },
        {
          "pathIndex": 1,
          "description": "Voice biometric fallback",
          "requiredTokens": ["ACCOUNT_NUMBER", "VOICE_PRINT", "OTP"]
        }
      ],
      "maxRetriesPerToken": 2,
      "lockoutSeconds": 600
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

> BRAND_A's shipped config includes this `levelDetermination` block, so clients (including the admin console) can start BRAND_A calls without a caller-supplied `targetLevel` — the level is derived (see §3.4). Brands without the block keep the legacy requirement: `targetLevel` on start, used verbatim (the shipped sample brands all define `levelDetermination`; the legacy path is covered by tests via an in-memory brand). The admin console surfaces a **Required auth level** picker (defaulting to the brand's lowest level) for such brands, since they cannot derive a level.

### 3.2 Brand B — Simpler Config

```json
{
  "brandId": "BRAND_B",
  "levelRules": {
    "BASIC": {
      "paths": [
        {
          "pathIndex": 0,
          "requiredTokens": ["ACCOUNT_NUMBER"]
        }
      ],
      "maxRetriesPerToken": 3,
      "lockoutSeconds": 0
    },
    "STANDARD": {
      "paths": [
        {
          "pathIndex": 0,
          "requiredTokens": ["ACCOUNT_NUMBER", "DATE_OF_BIRTH"]
        },
        {
          "pathIndex": 1,
          "requiredTokens": ["ACCOUNT_NUMBER", "CARD_LAST4"]
        }
      ],
      "maxRetriesPerToken": 2,
      "lockoutSeconds": 300
    }
  }
}
```

### 3.3 Identification-Only Brand with a `NONE` Rule

An identification-only brand may carry a single `NONE`-level rule whose tokens are verified against the matched party's record (see §2.2 and §4.4). Authentication completes at `NONE` level once the path is satisfied.

```json
{
  "brandId": "ID_ONLY_BRAND",
  "identificationOnly": true,
  "levelRules": {
    "NONE": {
      "paths": [
        {
          "pathIndex": 0,
          "description": "Account + PIN identification",
          "requiredTokens": ["ACCOUNT_NUMBER", "PIN"],
          "backupTokens": { "PIN": ["SSN_LAST4"] }
        }
      ],
      "maxRetriesPerToken": 3,
      "lockoutSeconds": 0
    }
  }
}
```

A pure identify-and-stop brand simply omits `levelRules` entirely (set `identificationOnly: true` with no rules); the caller is identified on party resolution with no token collection.

### 3.4 Declarative Level Determination

Real IVR flows don't let the caller pick their auth level — the system leads the customer to the level the requested action requires. Brands can encode that decision declaratively via `levelDetermination`; the engine evaluates it once the caller's party is resolved (after ANI lookup / disambiguation) and **overrides any caller-supplied `targetLevel`**. The chosen level and matched rule are reported in the start response's `processingLog` (e.g. `Level determined: ELEVATED — rule "Premium segment customers"`).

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

**Condition types** (evaluated against the resolved `Party`):

| Type | Passes when |
|---|---|
| `ANI_MATCHED` | The caller's ANI resolved to a party (always true at evaluation time — an empty lookup is rejected earlier). |
| `PARTY_ACTIVE` | `party.isActive()`. |
| `PRIMARY_ANI` | `party.isPrimaryAni()`. |
| `PARTY_ATTRIBUTE` | `party.additionalAttributes[key]` equals `value` (e.g. `segment=PREMIUM`). |

**Semantics.**

- Rules are evaluated top to bottom; the **first** rule whose conditions **all** pass selects the level. A rule with an empty `conditions` list always matches (catch-all).
- **Risk conditions** — an optional `riskConditions` list is ANDed with the party `conditions`; the rule matches only when both lists pass. This lets risk participate in choosing the target level (see §15.8).
- If no rule matches, `defaultLevel` is used.
- The derived level is clamped to the customer's `maxAllowedLevel` preference (same guard as `escalate()`).
- Identification-only brands always stay at `NONE` — `levelDetermination` is skipped.
- Brands **without** `levelDetermination` keep the legacy behavior: the caller-supplied `targetLevel` is used verbatim and is **required** on start. For brands **with** it, `targetLevel` is optional and ignored.
- `BrandService.validate()` rejects: a section with no rules and no `defaultLevel`, a rule/default level not present in `levelRules`, a condition without a `type`, and `PARTY_ATTRIBUTE` conditions without a `key`.

Evaluation lives in `LevelDeterminationEngine.determine(config, party)` → `DeterminationResult(level, reason)`; the reason string only contains brand-config constants (never party-supplied values), so no sensitive data enters the log. The result is applied in `AuthenticateService.proceedAfterPartyResolved()` via `applyLevelDetermination()` before any progress evaluation. A ready-to-run example ships as `config/brands/determination_demo.json` (`DEMO_BRAND`).

---

## 4. Auth Engine — Core Logic

The `AuthEngine` is the heart of the system. It is stateless itself; all state is passed via `IvrSession`. This enables horizontal scaling with no affinity requirements.

### 4.1 AuthEngine.java

As of v2.1 the engine has been decomposed: `AuthEngine` orchestrates the token lifecycle and delegates the mechanics to focused collaborators. It is still stateless.

Key design points in the actual implementation:

- **11 constructor dependencies**: `BrandRulesRegistry`, `SessionRepository`, `PromptResolver`, `DisambiguationEngine`, `ActivePathManager`, `TokenSlotResolver`, `ExternalValidator`, `AttemptCoordinator`, `RiskEvaluationEngine`, `RiskPolicyEngine`, `AuthPolicyApplier`
- **Delegated collaborators**:
  - `ActivePathManager` — resolves the active `ActivePath` (rule + index + path), switches to fallback paths, advances/fails on exhaustion, and handles redirect-to-agent
  - `TokenSlotResolver` — maps a submitted backup token to its required slot (`resolveBackupToken` / `findRequiredTokenForSlot`), computes `findNextRequired` against the **effective** (waiver-reduced) required set, and builds the `acceptedTokens` list
  - `PreferenceFilter` — static `isBlocked()` / `findAlternativeToken()` helpers for blocked-token skipping
  - `ExternalValidator` — runs the format → (party-field) → backend validation pipeline (see §4.4)
  - `ResponseAssembler` — static factory methods (`collecting`, `authenticated`, `failed`, `redirectToAgent`) that build `AuthenticateResponse` objects from a session, including the resolved `riskProfile`
  - `RiskEvaluationEngine` — evaluates risk conditions and resolves a path's effective required tokens after waivers (§15.5/§15.7)
  - `RiskPolicyEngine` — applies `riskRequirements` to a candidate level and returns a `RiskDecision` (unchanged / capped / blocked) (§15.6)
  - `AuthPolicyApplier` — runs the party-resolved policy chain: risk-profile resolution, level determination (clamped to preference), and the risk cap. Shared by the single-party start path and the multi-round disambiguation path (§15.8)
- **Session status `REDIRECT_TO_AGENT`** replaces the former `LOCKED` — the session redirects to a live agent for the configured `lockoutSeconds` duration; once `lockedUntil` elapses the next submission auto-resets the session to `COLLECTING`
- **Terminal short-circuit**: once a session is `AUTHENTICATED` or `FAILED`, further token submissions return the current snapshot via `AuthenticateResponse.fromSession()` without mutation
- **Processing log**: every token submission returns a `processingLog` (list of `ProcessingEvent`) narrating the engine's decisions
- **Wrong-type guard**: submitting a token type not in the accepted list decrements the required slot's retry budget but does NOT trigger a path switch — this prevents probing for valid token types. Exhausting retries on a wrong type redirects straight to an agent
- **Backup token resolution**: submitted backup tokens (e.g. SSN_LAST4 for PIN) are mapped to the required slot so session state always records the canonical type
- **Failure tracking at required-slot level**: retry counts accumulate against the required-token slot (PIN), not the submitted backup type. Cycling across backups (PIN → SSN_LAST4 → DATE_OF_BIRTH) does not bypass the retry limit
- **Customer preference filtering**: `PreferenceFilter.isBlocked()` and `findAlternativeToken()` automatically skip blocked tokens and try backup alternatives before advancing to the next path
- **`acceptedTokens` in responses**: each response carries the list of token types the client may submit at the current step (required token + unblocked backups)

`TokenSlotResolver` is wired in `EngineConfig` because it needs a method-reference to `ActivePathManager.resolveActivePath` (a `BiFunction<IvrSession, BrandAuthConfig, ActivePath>`).

```java
@Service
public class AuthEngine {

    private final BrandRulesRegistry rulesRegistry;
    private final SessionRepository sessionRepo;
    private final PromptResolver promptResolver;
    private final DisambiguationEngine disambiguationEngine;
    private final ActivePathManager pathManager;
    private final TokenSlotResolver slotResolver;
    private final ExternalValidator externalValidator;
    private final AttemptCoordinator attemptCoordinator;
    private final RiskEvaluationEngine riskEvaluation;
    private final RiskPolicyEngine riskPolicy;
    private final AuthPolicyApplier authPolicyApplier;

    public AuthEngine(BrandRulesRegistry rulesRegistry,
                      SessionRepository sessionRepo,
                      PromptResolver promptResolver,
                      DisambiguationEngine disambiguationEngine,
                      ActivePathManager pathManager,
                      TokenSlotResolver slotResolver,
                      ExternalValidator externalValidator,
                      AttemptCoordinator attemptCoordinator,
                      RiskEvaluationEngine riskEvaluation,
                      RiskPolicyEngine riskPolicy,
                      AuthPolicyApplier authPolicyApplier) {
        this.rulesRegistry = rulesRegistry;
        this.sessionRepo = sessionRepo;
        this.promptResolver = promptResolver;
        this.disambiguationEngine = disambiguationEngine;
        this.pathManager = pathManager;
        this.slotResolver = slotResolver;
        this.externalValidator = externalValidator;
        this.attemptCoordinator = attemptCoordinator;
        this.riskEvaluation = riskEvaluation;
        this.riskPolicy = riskPolicy;
        this.authPolicyApplier = authPolicyApplier;
    }

    public AuthenticateResponse submitTokenWithCaller(String sessionId, TokenType tokenType,
                                                      String tokenValue, String callerId) {
        IvrSession session = sessionRepo.getOrThrow(sessionId);
        resetExpiredRedirectOrThrow(session);   // REDIRECT_TO_AGENT guard + auto-reset
        verifyCallerOwnership(session, callerId);

        if (isTerminal(session)) {               // AUTHENTICATED / FAILED → return snapshot
            return AuthenticateResponse.fromSession(session);
        }

        BrandAuthConfig config = rulesRegistry.get(session.getBrandId());
        session.getCollectedTokens().put(tokenType, tokenValue);  // value never logged/persisted

        if (session.getPhase() == SessionPhase.DISAMBIGUATION) {
            return handleDisambiguationPhase(session, config, tokenType, tokenValue);
        }
        return processTokenInAuthPhase(session, config, tokenType, tokenValue);
    }

    // processTokenInAuthPhase(): build processing log → wrong-type guard →
    //   externalValidator.validate() → on PASS: slotResolver.resolveBackupToken(),
    //   add to validatedTokens, clear attempt counts → evaluateProgress().
    //   On FAIL: handleValidationFailure() (re-prompt, then fallback path, then agent).

    public AuthenticateResponse onPartyResolved(IvrSession session, BrandAuthConfig config) {
        if (config.isIdentificationOnly() && !hasNoneRule(config)) {
            return finalizeIdentification(session);          // pure identify-and-stop
        }
        if (config.isIdentificationOnly()) {
            markCollectedTokensSatisfyingNoneRule(session, config);
        }
        return evaluateProgress(session, config);            // NONE-rule or standard auth
    }
}
```

### 4.2 evaluateProgress — with preference filtering

```java
public AuthenticateResponse evaluateProgress(IvrSession session, BrandAuthConfig config) {
    // Risk gate: cap to the highest level the caller's risk profile permits (or deny)
    RiskDecision riskDecision = riskPolicy.evaluate(config, session.getRiskProfile(),
        session.getTargetLevel(), session.getCurrentLevel());
    if (riskDecision.isBlocked()) {
        return riskDenied(session, config, riskDecision);   // FAILED or REDIRECT_TO_AGENT
    }
    if (riskDecision.isCapped()) {
        session.setTargetLevel(riskDecision.getEffectiveLevel());
        sessionRepo.save(session);
    }

    ActivePath active = pathManager.resolveActivePath(session, config);
    // resolveActivePath() skips paths whose riskConditions fail: it returns the first
    // risk-eligible path at/after the stored index (see §15.7).
    if (active.rule() == null) {
        throw new BrandConfigException("No rule defined for level: " + session.getTargetLevel());
    }
    if (active.path() == null) {  // active index points past the last fallback path
        return failSession(session, "Authentication failed. All retry attempts exhausted.");
    }

    LevelRule rule = active.rule();
    TokenPath activePath = active.path();

    // Next missing token on this path, after risk waivers (null = path complete)
    Set<TokenType> effectiveRequired = riskEvaluation.effectiveRequiredTokens(
        config, session.getRiskProfile(), activePath);
    TokenType nextToken = TokenSlotResolver.findNextRequired(session.getValidatedTokens(), effectiveRequired);
    if (nextToken == null) {
        return completeAuthentication(session, config);   // AUTHENTICATED (or finalizeIdentification)
    }

    TokenType originalRequired = nextToken;

    // Apply customer preference filtering
    if (PreferenceFilter.isBlocked(session, nextToken)) {
        nextToken = PreferenceFilter.findAlternativeToken(session, activePath, nextToken);
        if (nextToken == null) {
            return pathManager.advanceToNextPathOrFail(session, config, rule, active.index(),
                this::evaluateProgress);
        }
    }

    session.setStatus(SessionStatus.COLLECTING);
    sessionRepo.save(session);

    List<TokenType> acceptedTokens = slotResolver.buildAcceptedTokens(session, activePath,
        nextToken, originalRequired, t -> PreferenceFilter.isBlocked(session, t));
    String prompt = promptResolver.resolvePrompt(nextToken, activePath, rule.getMaxRetriesFor(nextToken));

    return collecting(session, nextToken, acceptedTokens, rule.getMaxRetriesFor(nextToken), prompt);
}
```

Two risk hooks are visible here. The **risk gate** at the top re-applies the brand's risk policy on every progress evaluation: a capped decision rewrites `targetLevel` before the active path is resolved, and a blocked decision returns a terminal response (`FAILED` under `CAP`, `REDIRECT_TO_AGENT` under `REDIRECT_TO_AGENT`). `effectiveRequiredTokens(...)` removes any tokens waived by the resolved profile and **preserves the configured order**, so `findNextRequired` prompts for the first token the caller has not supplied yet in the order the author declared in `requiredTokens`. Brands with no `riskRequirements` get `RiskDecision.unchanged(...)` and behave exactly as before.

`completeAuthentication()` sets `currentLevel = targetLevel` and `status = AUTHENTICATED` for standard brands; for an identification-only brand whose `targetLevel` is `NONE` it routes to `finalizeIdentification()` instead.

### 4.3 Failure handling — with required-slot tracking

Failure handling is split by cause. Both paths first call `recordAttemptOrExhaust()`, which charges the failed attempt against the **required slot** (via `TokenSlotResolver.findRequiredTokenForSlot`) and re-prompts while retries remain; it returns `null` once the limit is hit. The two callers then differ in terminal behavior:

- **`handleValidationFailure`** (token format/backend rejected) — on exhaustion, tries `pathManager.switchToFallbackPath()`; if there is no next path, calls `pathManager.handleRedirectToAgent()`.
- **`handleWrongTypeFailure`** (token type not accepted at this step) — on exhaustion, goes **straight** to `handleRedirectToAgent()`; a wrong type never switches paths.

```java
private AuthenticateResponse recordAttemptOrExhaust(IvrSession session, BrandAuthConfig config,
                                                    TokenType tokenType, List<ProcessingEvent> procLog) {
    LevelRule rule = ActivePathManager.levelRule(config, session);
    // Track against the required-token slot, not the submitted backup type
    TokenType requiredToken = slotResolver.findRequiredTokenForSlot(session, config, tokenType);
    int remaining = recordFailedAttempt(session, rule, requiredToken, procLog);
    if (remaining > 0) {
        return repromptForSlot(session, rule, requiredToken, remaining, procLog);  // still COLLECTING
    }
    return null;  // retries exhausted — caller decides terminal behavior
}

private AuthenticateResponse handleValidationFailure(IvrSession session, BrandAuthConfig config,
                                                     TokenType tokenType, List<ProcessingEvent> procLog) {
    AuthenticateResponse reprompt = recordAttemptOrExhaust(session, config, tokenType, procLog);
    if (reprompt != null) return reprompt;

    LevelRule rule = ActivePathManager.levelRule(config, session);
    AuthenticateResponse switched = pathManager.switchToFallbackPath(session, config, rule, procLog,
        this::evaluateProgress);
    if (switched != null) return switched;
    return pathManager.handleRedirectToAgent(session, rule, procLog);  // no path left → agent
}
```

`ActivePathManager.handleRedirectToAgent()` sets `status = REDIRECT_TO_AGENT` and `lockedUntil = now + rule.lockoutSeconds`. `switchToFallbackPath()` advances the active path index, clears attempt counts, retains any tokens already validated that the new path also needs, and re-evaluates.

### 4.4 Validation pipeline — `ExternalValidator`

Validation is owned by the standalone `ExternalValidator` `@Component` (constructor deps: `TokenValidatorRegistry`, `LookupServiceRegistry`, `VerificationBindings`, `BrandRulesRegistry`). It runs up to three stages, short-circuiting on the first failure:

1. **Format gate** (always) — cheap, in-process check via `TokenValidatorRegistry.resolve(brandId, type)`.
2. **Party-field verification** (identification-only brands only) — compares the submitted value against the matched `Party`'s corresponding field using `PartyTokenFields.FIELD_ACCESSORS`. A mismatch fails with `VERIFICATION_FAILED`. If the brand is not identification-only, the party has no such field, or the field is null, this stage is skipped (passes).
3. **Backend gate** (only if a `VerificationBinding` exists for the token) — calls the bound `TokenLookupService`; on an exception, behavior depends on the binding's `failClosed` flag.

```java
@Component
public class ExternalValidator {

    public ValidationResult validate(IvrSession session, TokenType tokenType, String tokenValue) {
        // Stage 1 — format gate (cheap, no network)
        TokenValidator validator = validatorRegistry.resolve(session.getBrandId(), tokenType);
        ValidationResult formatResult = validator.validate(new TokenValidationContext(
            tokenType, tokenValue, session.getCallerId(),
            session.getCollectedTokens(), session.getBrandId()));
        if (!formatResult.isValid()) return formatResult;

        // Stage 1b — party-field verification for identification-only brands
        BrandAuthConfig config = rulesRegistry.get(session.getBrandId());
        if (config.isIdentificationOnly()) {
            ValidationResult partyResult = verifyAgainstParty(session, tokenType, tokenValue);
            if (!partyResult.isValid()) return partyResult;
        }

        // Stage 2 — backend verification (only if bound to a service)
        VerificationBinding binding = verificationBindings.bindingFor(session.getBrandId(), tokenType);
        if (binding == null) return ValidationResult.ok();
        return verifyAgainstBackend(session, tokenType, tokenValue, binding);  // failClosed-aware
    }
}
```

`PartyTokenFields` (`com.yourco.ivr.engine`) is the single source of truth mapping a `TokenType` to its `Party` field accessor — `ACCOUNT_NUMBER`, `DATE_OF_BIRTH`, `SSN_LAST4`, `CARD_LAST4`. It is shared by both `ExternalValidator` (party-field stage) and `DisambiguationEngine` (token selection/matching).

### 4.5 escalate — with identification-only guard

```java
public AuthenticateResponse escalate(String sessionId, AuthLevel newTarget) {
    IvrSession session = sessionRepo.getOrThrow(sessionId);
    BrandAuthConfig config = rulesRegistry.get(session.getBrandId());
    if (config.isIdentificationOnly()) {
        throw new IllegalArgumentException("Escalation is not supported for identification-only brands");
    }
    if (!newTarget.isHigherThan(session.getCurrentLevel())) {
        throw new IllegalArgumentException("Target must exceed current level");
    }
    session.setTargetLevel(newTarget);
    sessionRepo.save(session);
    return evaluateProgress(session, config);
}
```

### 4.6 Identification-only finalization

`finalizeIdentification()` is reached only on the **pure** identify-and-stop path — an identification-only brand with no `NONE` rule, via `onPartyResolved()` (§4.1). Brands that define a `NONE` rule instead flow through normal `evaluateProgress()` / `completeAuthentication()` (§4.2), which also calls `finalizeIdentification()` once the path completes.

```java
private AuthenticateResponse finalizeIdentification(IvrSession session) {
    session.setCurrentLevel(AuthLevel.NONE);
    session.setTargetLevel(AuthLevel.NONE);
    session.setStatus(SessionStatus.AUTHENTICATED);
    sessionRepo.save(session);
    return authenticated(session, "Caller identified.");   // ResponseAssembler factory
}
```

---

## 5. Token Validator Layer

Token validators are stateless Spring beans. All validators implement a common interface. The `TokenValidatorRegistry` resolves the correct validator for each token type. Brand-specific overrides can be registered to shadow the default.

### 5.1 TokenValidator Interface

```java
public interface TokenValidator {
    TokenType supportedType();
    ValidationResult validate(TokenValidationContext ctx);
}

@Value
public class TokenValidationContext {
    TokenType tokenType;
    String tokenValue;
    String callerId;
    Map<TokenType, String> sessionTokens;   // other collected tokens as context
    String brandId;
}

@Value
public class ValidationResult {
    boolean valid;
    ValidationErrorCode errorCode;  // null if valid

    public static ValidationResult ok() {
        return new ValidationResult(true, null);
    }
    public static ValidationResult fail(ValidationErrorCode code) {
        return new ValidationResult(false, code);
    }
}

public enum ValidationErrorCode {
    INVALID,                  // fails format requirements (length, parse, blank)
    EXPIRED,                  // e.g. OTP past its validity window
    NOT_FOUND,                // value not found in backend system of record
    RATE_LIMITED,             // backend rejected — too many attempts
    EXTERNAL_ERROR,           // unexpected error calling the backend
    VERIFICATION_FAILED,      // backend/party-field check ran but value did not match
    VERIFICATION_UNAVAILABLE  // backend unreachable; behavior depends on failClosed
}
```

### 5.2 Sample Validator — OTP

The shipped validators are format-only stubs sharing the `AbstractTokenValidator` base (null-check + `ValidationResult.fail(INVALID)` plumbing). Backend verification is a separate stage handled by `ExternalValidator` + `LookupExecutor` (see §5.5):

```java
@Component
public class OtpTokenValidator extends AbstractTokenValidator {

    @Override
    public TokenType supportedType() { return TokenType.OTP; }

    @Override
    protected boolean matches(String tokenValue) {
        return tokenValue.length() == 6;
    }
}
```

### 5.3 TokenValidatorRegistry

```java
@Component
public class TokenValidatorRegistry {

    // Default validators keyed by token type
    private final Map<TokenType, TokenValidator> defaults;

    // Brand-specific overrides: brandId -> (tokenType -> validator)
    private final Map<String, Map<TokenType, TokenValidator>> brandOverrides;

    @Autowired
    public TokenValidatorRegistry(List<TokenValidator> validators,
                                  List<BrandTokenValidatorOverride> overrides) {
        this.defaults = validators.stream()
            .collect(toMap(TokenValidator::supportedType, v -> v));
        this.brandOverrides = overrides.stream()
            .collect(groupingBy(BrandTokenValidatorOverride::getBrandId,
                toMap(o -> o.getValidator().supportedType(),
                      BrandTokenValidatorOverride::getValidator)));
    }

    public TokenValidator resolve(String brandId, TokenType type) {
        return Optional.ofNullable(brandOverrides.get(brandId))
            .map(m -> m.get(type))
            .orElseGet(() -> Optional.ofNullable(defaults.get(type))
                .orElseThrow(() -> new UnsupportedTokenTypeException(type)));
    }
}
```

### 5.4 Backend Verification Layer (Lookup Services)

`TokenValidator` only checks a token's **format**. A second, optional layer verifies the value against a real backend system of record. The pipeline runs: format gate → (optional) backend verification. Both must pass.

```java
public interface TokenLookupService {
    String id();                         // stable registry key, e.g. "experian-ssn"
    String displayName();
    String description();
    Set<TokenType> supportedTokens();
    LookupResult verify(LookupRequest request);
}
```

Lookup services are Spring `@Component`s auto-discovered into `LookupServiceRegistry`. **Adding a backend integration requires no per-brand code or brand config changes** — implement the interface and wire it to a token type in `DefaultVerificationBindings`:

```java
@Component
public class DefaultVerificationBindings implements VerificationBindings {
    private final Map<TokenType, VerificationBinding> bindings = bindings();

    private static Map<TokenType, VerificationBinding> bindings() {
        Map<TokenType, VerificationBinding> m = new EnumMap<>(TokenType.class);
        // Add an entry here to enable backend verification for a token type:
        // m.put(TokenType.SSN_LAST4, new VerificationBinding("stub-verify", null, true));
        return m;
    }

    @Override
    public VerificationBinding bindingFor(String brandId, TokenType tokenType) {
        return bindings.get(tokenType);
    }
}
```

Key differences from the earlier design (which proposed per-brand `verificationSources` config):
- **Bindings are in code** (`DefaultVerificationBindings`), not in brand JSON or the UI.
- The binding is **brand-agnostic** by default (the interface passes `brandId` for future use).
- An empty map means every token is format-checked only — no migration required.
- `GET /api/lookup-services` exposes the registry for reference.
- A configurable `stub-verify` service ships for development. See [`LOOKUP_SERVICE_DESIGN.md`](LOOKUP_SERVICE_DESIGN.md) for full design.

---

## 6. Call Transfer

Call transfer allows an external IVR/authentication system to hand off a caller mid-authentication to this engine. The caller's pre-validated tokens and achieved auth level are carried over, so the caller does not re-authenticate tokens they have already provided.

### 6.1 Transfer Policies

Each external source system is governed by a `TransferPolicy` that controls which tokens are honored and the maximum auth level accepted.

**Config file:** `config/transfers/transfer-policies.json`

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

### 6.2 Transfer Policy Model

```java
// TransferPolicy.java
@Data
public class TransferPolicy {
    private String sourceSystemId;
    private List<TokenType> honoredTokens;   // token types trusted from this source
    private AuthLevel maxHonoredLevel;       // highest level honored from this source
    private boolean enabled;                 // toggle on/off
}

// TransferPoliciesConfig.java — wrapper for JSON deserialization
@Data
public class TransferPoliciesConfig {
    private List<TransferPolicy> policies;
}
```

### 6.3 TransferPoliciesRegistry

```java
@Component
public class TransferPoliciesRegistry {

    private final Map<String, TransferPolicy> policies = new ConcurrentHashMap<>();

    @PostConstruct
    public void init() {
        // Loads JSON from ivr.transfer.config-dir (default ./config/transfers/)
        loadPolicies();
    }

    public TransferPolicy get(String sourceSystemId);
    public boolean isTokenHonored(String sourceSystemId, TokenType tokenType);
    public AuthLevel getMaxHonoredLevel(String sourceSystemId);
}
```

### 6.4 Transfer Request DTO

```java
// CallTransferRequest.java
@Data
public class CallTransferRequest {
    @NotBlank  private String sourceSystemId;     // e.g. "LEGACY_IVR"
    @NotBlank  private String brandId;             // target brand
    @NotBlank  private String callerId;            // caller identifier
    private AuthLevel currentLevel;                 // level reached in source (default NONE)
    @NotNull   private AuthLevel targetLevel;       // level to reach
    private List<TokenType> validatedTokens;        // token types already validated externally
    private Map<String, String> riskSignals;         // optional trust context; no party lookup runs
}
```

### 6.5 Transfer Flow

Transfers are discriminated within the unified `POST /ivr/authenticate` endpoint (no `sessionId`, has `sourceSystemId`):

```
External System (LEGACY_IVR)   AuthenticateController   TransferPoliciesRegistry   AuthEngine
        |                             |                           |                    |
        | POST /ivr/authenticate     |                           |                    |
        | {sourceSystemId:"LEGACY_IVR",  |                       |                    |
        |  validatedTokens:[ACCOUNT_NUMBER],|                     |                    |
        |  currentLevel:BASIC,       |                           |                    |
        |  targetLevel:STANDARD}     |                           |                    |
        |---------------------------->|                           |                    |
        |                             | get("LEGACY_IVR")        |                    |
        |                             |-------------------------->|                    |
        |                             |   TransferPolicy         |                    |
        |                             |<--------------------------|                    |
        |                             |                           |                    |
        |                             | Filter honoredTokens     |                    |
        |                             | Cap currentLevel         |                    |
        |                             | Create IvrSession        |                    |
        |                             | (transferredFrom set)    |                    |
        |                             |                           |                    |
        |                             | transferSession(session, |                    |
        |                             |   config, honoredTokens) |                    |
        |                             |-------------------------->|                    |
        |                             |                           | evaluateProgress  |
        |  {nextRequiredToken:PIN}    |                           |                    |
        |<----------------------------|<--------------------------|                    |
```

**Processing rules:**
1. Unknown or disabled `sourceSystemId` → **403 FORBIDDEN**
2. `validatedTokens` filtered to only those in the policy's `honoredTokens`
3. `currentLevel` capped at the policy's `maxHonoredLevel`
4. Filtered tokens added to `validatedTokens`
5. Session created with `transferredFrom` set, attempt counts reset to zero
6. `evaluateProgress()` runs immediately — returns next prompt or `AUTHENTICATED`

### 6.6 AuthEngine.transferSession()

```java
public AuthenticateResponse transferSession(IvrSession session,
                                       BrandAuthConfig config,
                                       List<TokenType> validatedTokens) {
    for (TokenType tokenType : validatedTokens) {
        session.getValidatedTokens().add(tokenType);
    }
    sessionRepo.save(session);
    return evaluateProgress(session, config);
}
```

---

## 7. REST API Specification

### 7.1 Endpoints

Staff APIs require a Studio session and write header as described in section 16.
Direct brand creation, editing, cloning, deletion and import via the legacy controller
are denied. Only the approved Studio publication path writes brand policy files.

| Method + Path | Purpose | Notes |
|---|---|---|
| `POST /ivr/authenticate` | Unified endpoint — start, transfer, submit token, or escalate | Discriminated by payload fields |
| `GET /ivr/authenticate/{id}/status` | Poll current session state | For async IVR flows |
| `DELETE /ivr/authenticate/{id}` | End session (hangup) | Cleanup only |
| `GET /api/brands` | List brand configs | |
| `GET /api/brands/{id}` | Get a brand config | |
| `POST /api/brands/validate` | Dry-run validate a config | |
| `GET /api/brands/{id}/export` | Export a brand config as JSON | |
| `GET /api/lookup-services` | List registered lookup services | |
| `GET /api/lookup-services/bindings` | Show token→service bindings | |
| `GET /api/risk-factors` | List built-in risk factors | `?brandId=X` appends the brand's `risk.factors` |
| `GET /api/admin/sessions` | List active sessions | |
| `GET /api/admin/sessions/search` | Search sessions | brand / status / callerId |
| `GET /api/admin/sessions/{id}` | Get session detail | |
| `DELETE /api/admin/sessions/{id}` | Force-end a session | |
| `GET /api/transfers` | List transfer policies | |
| `GET /api/transfers/{sourceSystemId}` | Get a transfer policy | |
| `PUT /api/transfers` | Replace transfer policies | Hot-reloads the registry |

**Discrimination logic** is centralized in `RequestActionDiscriminator.classify()`, which returns a `RequestAction` enum (`START`, `TRANSFER`, `SUBMIT_TOKEN`, `ESCALATE`):
- No `sessionId`, no `sourceSystemId` → `START`
- No `sessionId`, has `sourceSystemId` → `TRANSFER`
- Has `sessionId`, has `tokenType` → `SUBMIT_TOKEN`
- Has `sessionId`, no `tokenType`, has `targetLevel` → `ESCALATE`
- Has `sessionId`, no `tokenType`, no `targetLevel` → `IllegalArgumentException` (HTTP 400)

`AuthenticateRequestMapper` converts the unified `AuthenticateRequest` into the per-action DTOs (`toStartRequest`, `toTransferRequest`).

### 7.2 AuthenticateController.java

```java
@RestController
@RequestMapping("/ivr/authenticate")
@Tag(name = "IVR Authentication", description = "Unified endpoint for IVR authentication sessions")
public class AuthenticateController {

    private final AuthenticateService authenticateService;

    public AuthenticateController(AuthenticateService authenticateService) {
        this.authenticateService = authenticateService;
    }

    @PostMapping
    public ResponseEntity<AuthenticateResponse> handle(@Valid @RequestBody AuthenticateRequest req) {
        RequestAction action = RequestActionDiscriminator.classify(req);
        switch (action) {
            case TRANSFER:
                return ResponseEntity.ok(authenticateService.transfer(toTransferRequest(req)));
            case START:
                return ResponseEntity.ok(authenticateService.start(toStartRequest(req)));
            case SUBMIT_TOKEN:
                return ResponseEntity.ok(authenticateService.submitTokenWithCaller(
                    req.getSessionId(), req.getTokenType(), req.getTokenValue(), req.getCallerId()));
            case ESCALATE:
                return ResponseEntity.ok(
                    authenticateService.escalate(req.getSessionId(), req.getTargetLevel()));
            default:
                throw new IllegalStateException("Unknown action: " + action);
        }
    }

    @GetMapping("/{sessionId}/status")
    public ResponseEntity<AuthenticateResponse> status(@PathVariable String sessionId) {
        return ResponseEntity.ok(authenticateService.getStatus(sessionId));
    }

    @DeleteMapping("/{sessionId}")
    public ResponseEntity<Void> end(@PathVariable String sessionId) {
        authenticateService.end(sessionId);
        return ResponseEntity.noContent().build();
    }
}
```

### 7.3 Request / Response DTOs

```java
// AuthenticateRequest.java — unified DTO for all post actions
@Data
public class AuthenticateRequest {
    private String sessionId;
    private String brandId;
    private String callerId;    // optional for token/escalate — enables session ownership validation
    private AuthLevel targetLevel;
    private String sourceSystemId;
    private AuthLevel currentLevel;
    private List<TokenType> validatedTokens;
    private TokenType tokenType;
    private String tokenValue;
    private Map<TokenType, String> initialTokens;
    private Map<String, String> riskSignals;    // optional risk context (start/transfer only)
}

// AuthenticateResponse.java
@Data @Builder
public class AuthenticateResponse {
    private String          sessionId;
    private SessionStatus   status;             // COLLECTING | AUTHENTICATED | REDIRECT_TO_AGENT | FAILED | EXPIRED
    private AuthLevel       currentLevel;
    private AuthLevel       targetLevel;
    private TokenType       nextRequiredToken;  // null when AUTHENTICATED or REDIRECT_TO_AGENT
    private Integer         remainingAttempts;
    private String          prompt;             // human-readable IVR prompt text
    private Instant         lockedUntil;        // set when status=REDIRECT_TO_AGENT
    private List<TokenType> acceptedTokens;     // tokens the client may submit at this step (required + unblocked backups)
    private SessionPhase    phase;              // DISAMBIGUATION or AUTHENTICATING
    private String          matchedPartyId;     // set once party disambiguation resolves
    private Map<String, String> riskProfile;    // resolved factor code → value (empty map when none)
    private List<ProcessingEvent> processingLog; // audit events: token submissions, and the start
                                                // response when levelDetermination derived the level
}
```

> **Risk DTOs.** `riskSignals` is accepted on the start and transfer payloads only (`StartAuthenticateRequest` / `CallTransferRequest`; the unified `AuthenticateRequestMapper` copies it). Keys are factor codes (case-insensitive) and values are strings; an unknown factor or an out-of-domain value is rejected with HTTP 400 `INVALID_REQUEST`. Every `AuthenticateResponse` — including status polls — carries `riskProfile`, the resolved factor map; it is empty when no signals were resolved. `riskSignals` is **trusted infrastructure input**: it is meant to be set by the calling IVR/contact-center platform, which already vouches for `callerId`. It must never be populated from end-caller input or exposed directly to untrusted clients, because a caller could otherwise self-declare `TRUST_ID=GREEN` and satisfy risk requirements. A real deployment must also disable the stub risk provider (`ivr.risk.stub-enabled=false`) and control the network boundary of the authenticate API.

> **`targetLevel` on start is optional.** `StartAuthenticateRequest.targetLevel` has no `@NotNull`. For brands with a `levelDetermination` section the level is derived from call conditions and any caller-supplied value is ignored; for brands without one, omitting it is rejected (HTTP 400) because there is nothing to derive from.

---

## 8. Session Service

```java
@Service
public class AuthenticateService {

    private final AuthEngine engine;
    private final SessionRepository sessionRepo;
    private final BrandRulesRegistry rulesRegistry;
    private final TransferPoliciesRegistry transferRegistry;
    private final PartyLookupProvider partyLookup;
    private final CustomerPreferenceProvider preferenceProvider;
    private final DisambiguationEngine disambiguationEngine;
    private final LevelDeterminationEngine levelDeterminationEngine;  // derives target level from rules

    public AuthenticateService(AuthEngine engine, SessionRepository sessionRepo,
                                BrandRulesRegistry rulesRegistry,
                                TransferPoliciesRegistry transferRegistry,
                                PartyLookupProvider partyLookup,
                                CustomerPreferenceProvider preferenceProvider,
                                DisambiguationEngine disambiguationEngine,
                                LevelDeterminationEngine levelDeterminationEngine) {
        this.engine = engine;
        this.sessionRepo = sessionRepo;
        this.rulesRegistry = rulesRegistry;
        this.transferRegistry = transferRegistry;
        this.partyLookup = partyLookup;
        this.preferenceProvider = preferenceProvider;
        this.disambiguationEngine = disambiguationEngine;
        this.levelDeterminationEngine = levelDeterminationEngine;
    }

    public AuthenticateResponse start(StartAuthenticateRequest req) {
        BrandAuthConfig config = rulesRegistry.get(req.getBrandId());

        // Brands without levelDetermination still need a caller-supplied target level.
        if (config.getLevelDetermination() == null && req.getTargetLevel() == null) {
            throw new IllegalArgumentException(
                "targetLevel is required for brand " + req.getBrandId()
                + " because it does not define levelDetermination rules");
        }

        IvrSession session = new IvrSession();
        session.setSessionId(UUID.randomUUID().toString());
        session.setBrandId(req.getBrandId());
        session.setCallerId(req.getCallerId());
        session.setCurrentLevel(AuthLevel.NONE);
        session.setTargetLevel(req.getTargetLevel() != null ? req.getTargetLevel() : AuthLevel.NONE);
        session.setStatus(SessionStatus.COLLECTING);
        session.setCreatedAt(Instant.now());
        session.setLastActivityAt(Instant.now());

        // Identification-only brands always target NONE
        if (config.isIdentificationOnly()) {
            session.setTargetLevel(AuthLevel.NONE);
        }

        // Always-on party lookup
        List<Party> parties = partyLookup.lookupByAni(req.getCallerId());
        if (parties.isEmpty()) throw new UnknownCallerException(req.getCallerId());

        session.setPhase(parties.size() > 1
            ? SessionPhase.DISAMBIGUATION : SessionPhase.AUTHENTICATING);
        session.setCandidateParties(parties);
        sessionRepo.save(session);

        if (parties.size() > 1) {
            AuthenticateResponse disResp = disambiguationEngine.start(session);
            if (session.getPhase() != SessionPhase.AUTHENTICATING) {
                return disResp;  // still narrowing parties
            }
            return proceedAfterPartyResolved(session, config, req);
        }

        // Single party — load preferences
        CustomerPreference prefs = preferenceProvider.getPreferences(
            parties.get(0).getPartyId(), session.getBrandId());
        session.setMatchedParty(parties.get(0));
        session.setCustomerPreferences(prefs);
        sessionRepo.save(session);

        return proceedAfterPartyResolved(session, config, req);
    }

    /**
     * Applies the brand's levelDetermination rules (if any) — deriving the session target
     * level from call conditions, clamped to the customer's maxAllowedLevel preference and
     * recorded as a processingLog entry — then consumes any initialTokens when appropriate,
     * otherwise hands off to the engine.
     */
    private AuthenticateResponse proceedAfterPartyResolved(IvrSession session, BrandAuthConfig config,
                                                           StartAuthenticateRequest req) {
        List<ProcessingEvent> procLog = new ArrayList<>();
        applyLevelDetermination(session, config, procLog);

        boolean consumeInitialTokens = config.isIdentificationOnly()
            ? hasNoneRule(config) && hasInitialTokens(req)
            : hasInitialTokens(req);
        AuthenticateResponse response = consumeInitialTokens
            ? processInitialTokens(session, config, req.getInitialTokens())
            : engine.onPartyResolved(session, config);

        if (!procLog.isEmpty()) {
            response.setProcessingLog(procLog);   // "Level determined: X — reason"
        }
        return response;
    }

    /**
     * Evaluates levelDetermination rules for the resolved party, overrides the session's
     * target level, clamps to the preference cap, persists, and logs the reason.
     * No-op for identification-only brands and brands without a levelDetermination section.
     */
    private void applyLevelDetermination(IvrSession session, BrandAuthConfig config,
                                         List<ProcessingEvent> procLog) {
        if (config.isIdentificationOnly() || config.getLevelDetermination() == null) return;

        DeterminationResult determination =
            levelDeterminationEngine.determine(config, session.getMatchedParty());
        if (determination == null) return;

        AuthLevel derived = determination.getLevel();
        String note = "";
        CustomerPreference prefs = session.getCustomerPreferences();
        if (prefs != null && prefs.getMaxAllowedLevel() != null
                && derived.isHigherThan(prefs.getMaxAllowedLevel())) {
            derived = prefs.getMaxAllowedLevel();
            note = " (capped by customer preference max " + prefs.getMaxAllowedLevel() + ")";
        }
        session.setTargetLevel(derived);
        sessionRepo.save(session);
        add(procLog, "INFO", "Level determined: " + derived + " — " + determination.getReason() + note);
    }

    public AuthenticateResponse transfer(CallTransferRequest req) {
        TransferPolicy policy = transferRegistry.get(req.getSourceSystemId());
        if (policy == null) throw new TransferNotAllowedException("Source system not configured");
        if (!policy.isEnabled()) throw new TransferNotAllowedException("Source system is disabled");

        BrandAuthConfig config = rulesRegistry.get(req.getBrandId());

        // Filter validated tokens to only those honored by the policy
        List<TokenType> honoredTokens = new ArrayList<>();
        if (req.getValidatedTokens() != null) {
            for (TokenType tokenType : req.getValidatedTokens()) {
                if (transferRegistry.isTokenHonored(req.getSourceSystemId(), tokenType)) {
                    honoredTokens.add(tokenType);
                }
            }
        }

        // Cap currentLevel at the policy's maxHonoredLevel
        AuthLevel transferredLevel = req.getCurrentLevel() != null ? req.getCurrentLevel() : AuthLevel.NONE;
        AuthLevel maxHonored = transferRegistry.getMaxHonoredLevel(req.getSourceSystemId());
        if (transferredLevel.getRank() > maxHonored.getRank()) transferredLevel = maxHonored;

        IvrSession session = new IvrSession();
        session.setSessionId(UUID.randomUUID().toString());
        session.setBrandId(req.getBrandId());
        session.setCallerId(req.getCallerId());
        session.setCurrentLevel(transferredLevel);
        session.setTargetLevel(req.getTargetLevel());
        session.setStatus(SessionStatus.COLLECTING);
        session.setTransferredFrom(req.getSourceSystemId());
        session.setCreatedAt(Instant.now());
        session.setLastActivityAt(Instant.now());

        return engine.transferSession(session, config, honoredTokens);
    }

    public AuthenticateResponse submitToken(String sessionId, TokenType tokenType, String tokenValue) {
        return engine.submitToken(sessionId, tokenType, tokenValue);
    }

    public AuthenticateResponse submitTokenWithCaller(String sessionId, TokenType tokenType,
                                                       String tokenValue, String callerId) {
        return engine.submitTokenWithCaller(sessionId, tokenType, tokenValue, callerId);
    }

    public AuthenticateResponse escalate(String sessionId, AuthLevel targetLevel) {
        return engine.escalate(sessionId, targetLevel);
    }

    public AuthenticateResponse getStatus(String sessionId) {
        IvrSession session = sessionRepo.getOrThrow(sessionId);
        return AuthenticateResponse.fromSession(session);
    }

    public void end(String sessionId) {
        sessionRepo.delete(sessionId);
    }
}
```

**Risk integration note.** The snippet above shows the pre-risk wiring. The current `AuthenticateService` injects `AuthPolicyApplier` and `RiskProfileService` in place of `LevelDeterminationEngine`: `proceedAfterPartyResolved()` delegates risk-profile resolution, level determination, and the risk cap to `AuthPolicyApplier.applyOnPartyResolved()`, and `transfer()` resolves the transfer's risk profile before handing off to the engine (see §15.8).

---

## 9. Session Storage (SQLite)

Sessions are stored in a SQLite database accessed via `JdbcTemplate`. The `IvrSession` object is serialized to JSON for complex fields (maps, sets, nested objects) using Jackson. A `@Scheduled` cleanup job removes expired sessions. **Optimistic locking** via a `version` column prevents lost updates from concurrent requests on the same session.

### 9.1 Database Schema

```sql
CREATE TABLE IF NOT EXISTS ivr_session (
    session_id              TEXT PRIMARY KEY,
    brand_id                TEXT NOT NULL,
    caller_id               TEXT NOT NULL,
    current_level           TEXT NOT NULL DEFAULT 'NONE',
    target_level            TEXT NOT NULL,
    status                  TEXT NOT NULL DEFAULT 'COLLECTING',
    phase                   TEXT NOT NULL DEFAULT 'AUTHENTICATING',
    collected_tokens        TEXT,       -- always NULL — sensitive values never persisted
    validated_tokens        TEXT,       -- JSON: Set<TokenType>
    attempt_counts          TEXT,       -- JSON: Map<TokenType, Integer>
    active_path_index       TEXT,       -- JSON: Map<AuthLevel, Integer>
    candidate_parties       TEXT,       -- JSON: List<Party>
    matched_party           TEXT,       -- JSON: Party
    customer_preferences    TEXT,       -- JSON: CustomerPreference
    risk_profile            TEXT,       -- JSON: RiskProfile (resolved risk signals + provenance)
    disambiguation_attempt  INTEGER DEFAULT 0,
    version                 INTEGER NOT NULL DEFAULT 0,  -- optimistic locking
    transferred_from        TEXT,
    locked_until            TEXT,       -- ISO-8601 timestamp
    created_at              TEXT NOT NULL,
    last_activity_at        TEXT NOT NULL
);
```

**Migration.** `risk_profile` was added to the schema after the table already existed in deployed databases (`schema.sql` carries an idempotent `ALTER TABLE ivr_session ADD COLUMN risk_profile TEXT;` migration). `DatabaseConfig` executes `schema.sql` with `setContinueOnError(true)`, so the "duplicate column name" error on a fresh database is logged and ignored, while a pre-existing database gets the column added on startup.

### 9.2 SqliteSessionRepository

Key implementation details:

- **save()**: Dispatches to `insert()` for new sessions (`version == 0`, sets version to 1) or `update()` for existing sessions (uses `UPDATE ... WHERE session_id = ? AND version = ?`). If the update affects 0 rows, a `SessionConflictException` (HTTP 409) is thrown.
- **Sensitive data**: `collected_tokens` is always stored as `null` — raw token values (PINs, SSNs) are never persisted, only kept in memory for the duration of a single request.
- **getOrThrow()**: Single query fetches the full row and checks TTL in Java. If expired, the session is deleted and a `SessionNotFoundException` is thrown.
- **mapRow()**: Reads all 21 columns including `phase`, `candidate_parties` (JSON deserialized to `List<Party>`), `matched_party`, `customer_preferences`, `risk_profile` (JSON deserialized to `RiskProfile`, defaulting to an empty profile when null), `disambiguation_attempt`, `version`, `transferred_from`.
- **Cleanup**: A `@Scheduled` cleanup job runs at a fixed rate (default 60 seconds) and bulk-deletes sessions older than the configured TTL.

```java
@Repository
public class SqliteSessionRepository implements SessionRepository {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Duration sessionTtl;

    public SqliteSessionRepository(JdbcTemplate jdbc, ObjectMapper mapper,
                                    @Value("${ivr.session.ttl-minutes:30}") int ttlMinutes) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.sessionTtl = Duration.ofMinutes(ttlMinutes);
    }

    @Override
    public void save(IvrSession session) {
        session.setLastActivityAt(Instant.now());
        if (session.getVersion() == 0) {
            insert(session);
        } else {
            update(session);
        }
    }

    private void insert(IvrSession session) {
        int version = 1;
        session.setVersion(version);
        jdbc.update(
            "INSERT INTO ivr_session " +
            "(session_id, brand_id, caller_id, current_level, target_level, status, " +
            "phase, collected_tokens, validated_tokens, attempt_counts, active_path_index, " +
            "candidate_parties, matched_party, customer_preferences, risk_profile, " +
            "disambiguation_attempt, version, transferred_from, locked_until, created_at, " +
            "last_activity_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            session.getSessionId(), session.getBrandId(), session.getCallerId(),
            session.getCurrentLevel().name(), session.getTargetLevel().name(),
            session.getStatus().name(),
            session.getPhase() != null ? session.getPhase().name() : SessionPhase.AUTHENTICATING.name(),
            null,  // collected_tokens: never persisted
            toJson(session.getValidatedTokens()),
            toJson(session.getAttemptCounts()),
            toJson(session.getActivePathIndexByLevel()),
            toJson(session.getCandidateParties()),
            toJson(session.getMatchedParty()),
            toJson(session.getCustomerPreferences()),
            toJson(session.getRiskProfile()),
            session.getDisambiguationAttemptCount(),
            version,
            session.getTransferredFrom(),
            toIso(session.getLockedUntil()),
            toIso(session.getCreatedAt()),
            toIso(session.getLastActivityAt())
        );
    }

    private void update(IvrSession session) {
        int expectedVersion = session.getVersion();
        int newVersion = expectedVersion + 1;
        session.setVersion(newVersion);
        int rows = jdbc.update(
            "UPDATE ivr_session SET brand_id=?, caller_id=?, current_level=?, " +
            "target_level=?, status=?, phase=?, collected_tokens=?, validated_tokens=?, " +
            "attempt_counts=?, active_path_index=?, candidate_parties=?, " +
            "matched_party=?, customer_preferences=?, disambiguation_attempt=?, " +
            "version=?, transferred_from=?, locked_until=?, last_activity_at=? " +
            "WHERE session_id=? AND version=?",
            ... , // same fields as insert, plus WHERE clause
            session.getSessionId(), expectedVersion
        );
        if (rows == 0) throw new SessionConflictException(session.getSessionId());
    }

    @Override
    public IvrSession getOrThrow(String sessionId) {
        try {
            IvrSession session = jdbc.queryForObject(
                "SELECT * FROM ivr_session WHERE session_id = ?", this::mapRow, sessionId);
            if (session.getLastActivityAt().plus(sessionTtl).isBefore(Instant.now())) {
                delete(sessionId);
                throw new SessionNotFoundException(sessionId);
            }
            return session;
        } catch (EmptyResultDataAccessException e) {
            throw new SessionNotFoundException(sessionId);
        }
    }

    @Scheduled(fixedRateString = "${ivr.session.cleanup.interval:60000}")
    public void cleanupExpired() {
        Instant cutoff = Instant.now().minus(sessionTtl);
        int deleted = jdbc.update("DELETE FROM ivr_session WHERE last_activity_at < ?", toIso(cutoff));
    }

    private IvrSession mapRow(ResultSet rs, int rowNum) throws SQLException {
        IvrSession s = new IvrSession();
        s.setSessionId(rs.getString("session_id"));
        s.setBrandId(rs.getString("brand_id"));
        s.setCallerId(rs.getString("caller_id"));
        s.setCurrentLevel(AuthLevel.valueOf(rs.getString("current_level")));
        s.setTargetLevel(AuthLevel.valueOf(rs.getString("target_level")));
        s.setStatus(SessionStatus.valueOf(rs.getString("status")));
        String phaseStr = rs.getString("phase");
        s.setPhase(phaseStr != null ? SessionPhase.valueOf(phaseStr) : SessionPhase.AUTHENTICATING);
        s.setCollectedTokens(fromJsonEnumMap(rs.getString("collected_tokens"), TokenType.class, String.class));
        s.setValidatedTokens(fromJsonEnumSet(rs.getString("validated_tokens"), TokenType.class));
        s.setAttemptCounts(fromJsonEnumMap(rs.getString("attempt_counts"), TokenType.class, Integer.class));
        s.setActivePathIndexByLevel(fromJsonEnumMap(rs.getString("active_path_index"), AuthLevel.class, Integer.class));
        s.setCandidateParties(fromJsonPartyList(rs.getString("candidate_parties")));
        s.setMatchedParty(fromJsonSingle(rs.getString("matched_party"), Party.class));
        s.setCustomerPreferences(fromJsonSingle(rs.getString("customer_preferences"), CustomerPreference.class));
        s.setDisambiguationAttemptCount(rs.getInt("disambiguation_attempt"));
        s.setVersion(rs.getInt("version"));
        s.setTransferredFrom(rs.getString("transferred_from"));
        s.setLockedUntil(fromIso(rs.getString("locked_until")));
        s.setCreatedAt(fromIso(rs.getString("created_at")));
        s.setLastActivityAt(fromIso(rs.getString("last_activity_at")));
        return s;
    }
    // ... JSON helpers: toJson, fromJsonEnumMap, fromJsonEnumSet, fromJsonPartyList, fromJsonSingle, toIso, fromIso
}
```

---

## 10. Key Sequence Flows

### 10.1 Normal Auth Flow (Single Brand, No Fallback)

```
IVR Platform          AuthenticateController     AuthEngine             TokenValidator
     |                       |                   |                     |
     |  POST /ivr/authenticate  |                |                     |
     | {brandId, callerId,  |                   |                     |
     |  targetLevel}        |                   |                     |
     |---------------------->|                   |                     |
     |                       |  start(req)       |                     |
     |                       |------------------>|                     |
     |                       |                   |  partyLookup(ANI)   |
     |                       |                   |  loadPreferences()  |
     |                       |                   |  evaluateProgress() |
     |  {nextToken:ACCOUNT}  |                   |                     |
     |<----------------------|                   |                     |
     |                       |                   |                     |
     |  POST /ivr/authenticate  |                |                     |
     | {sessionId, tokenType= |                   |                     |
     |  ACCOUNT_NUMBER, value} |                   |                     |
     |---------------------->|                   |                     |
     |                       |  submitToken      |  validate(ACCOUNT)  |
     |                       |------------------>|------------------->|
     |                       |                   |  {valid: true}      |
     |                       |                   |<--------------------|
     |  {nextToken:PIN}      |  evaluateProgress |                     |
     |<----------------------|<------------------|                     |
     |                       |                   |                     |
     |  POST /ivr/authenticate  |                |                     |
     | {sessionId, tokenType= |                   |                     |
     |  PIN, value}          |                   |                     |
     |---------------------->|                   |  validate(PIN)      |
     |                       |                   |------------------->|
     |                       |                   |  {valid: true}      |
     |                       |                   |<--------------------|
     |  {AUTHENTICATED}      |                   |                     |
     |<----------------------|                   |                     |
```

### 10.2 Fallback Path Triggered

```
Session targets STANDARD, primary path = [ACCOUNT_NUMBER, PIN]
PIN fails maxRetries (3 attempts) → engine switches to fallback path [ACCOUNT_NUMBER, OTP]
ACCOUNT_NUMBER is already validated and present in both paths → retained, not re-prompted
Engine prompts only for OTP

State delta:
  activePathIndexByLevel[STANDARD]: 0 → 1
  attemptCounts: cleared
  validatedTokens: {ACCOUNT_NUMBER} retained (in new path), {PIN} removed
```

### 10.3 Mid-Session Escalation Flow

```
Session is AUTHENTICATED at STANDARD (validatedTokens: {ACCOUNT_NUMBER, PIN})
IVR platform calls POST /ivr/authenticate { sessionId, targetLevel: ELEVATED }

Engine logic:
  1. Sets targetLevel = ELEVATED
  2. Calls evaluateProgress immediately
  3. ELEVATED path[0] = [ACCOUNT_NUMBER, PIN, OTP]
     ACCOUNT_NUMBER validated ✓   PIN validated ✓   OTP missing
  4. Returns { nextRequiredToken: OTP }  — only OTP is prompted

Caller enters OTP → validated → status = AUTHENTICATED, currentLevel = ELEVATED
```

### 10.4 Call Transfer Flow

```
External System (LEGACY_IVR)   AuthenticateController   TransferPoliciesRegistry   AuthEngine
       |                             |                       |                    |
       | POST /ivr/authenticate     |                       |                    |
       | {sourceSystemId:"LEGACY_IVR",|                      |                    |
       |  validatedTokens:          |                       |                    |
       |   [ACCOUNT_NUMBER],        |                       |                    |
       |  currentLevel:BASIC,       |                       |                    |
       |  targetLevel:STANDARD}     |                       |                    |
       |---------------------------->|                       |                    |
       |                             | get("LEGACY_IVR")    |                    |
       |                             |---------------------->|                    |
       |                             |   TransferPolicy      |                    |
       |                             |<----------------------|                    |
       |                             |                       |                    |
       |                             | Filter tokens against |                    |
       |                             |   honoredTokens list  |                    |
       |                             | Cap currentLevel at   |                    |
       |                             |   maxHonoredLevel     |                    |
       |                             | Create IvrSession     |                    |
       |                             | (transferredFrom set) |                    |
       |                             |                       |                    |
       |                             | transferSession()     |                    |
       |                             |---------------------->|                    |
       |                             |                       | populate validated |
       |                             |                       | evaluateProgress() |
       | {nextRequiredToken: PIN}    |                       |                    |
       |<----------------------------|<----------------------|                    |
```

State after transfer:
```
  sessionId = <uuid>
  brandId = "BRAND_A"
  callerId = "5551234567"
  currentLevel = BASIC (capped to maxHonoredLevel if needed)
  targetLevel = STANDARD
  status = COLLECTING
  validatedTokens = {ACCOUNT_NUMBER}  (only tokens honored by policy)
  transferredFrom = "LEGACY_IVR"
  attemptCounts = {}  (fresh start, always reset)
```

---

## 11. Exception Handling

```java
@RestControllerAdvice
public class IvrExceptionHandler {

    @ExceptionHandler(SessionNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleNotFound(SessionNotFoundException e) {
        return ResponseEntity.status(404)
            .body(new ErrorResponse("SESSION_NOT_FOUND", e.getMessage()));
    }

    @ExceptionHandler(SessionLockedException.class)
    public ResponseEntity<ErrorResponse> handleLocked(SessionLockedException e) {
        return ResponseEntity.status(423)
            .body(new ErrorResponse("SESSION_REDIRECT_TO_AGENT", e.getMessage()));
    }

    @ExceptionHandler(SessionConflictException.class)
    public ResponseEntity<ErrorResponse> handleConflict(SessionConflictException e) {
        return ResponseEntity.status(409)
            .body(new ErrorResponse("SESSION_CONFLICT", e.getMessage()));
    }

    @ExceptionHandler(TransferNotAllowedException.class)
    public ResponseEntity<ErrorResponse> handleTransferNotAllowed(TransferNotAllowedException e) {
        return ResponseEntity.status(403)
            .body(new ErrorResponse("TRANSFER_NOT_ALLOWED", e.getMessage()));
    }

    @ExceptionHandler(RiskRequirementException.class)
    public ResponseEntity<ErrorResponse> handleRiskRequirement(RiskRequirementException e) {
        return ResponseEntity.status(403)
            .body(new ErrorResponse("RISK_REQUIREMENT_NOT_MET", e.getMessage()));
    }

    @ExceptionHandler(UnknownBrandException.class)
    public ResponseEntity<ErrorResponse> handleBrand(UnknownBrandException e) {
        return ResponseEntity.status(400)
            .body(new ErrorResponse("UNKNOWN_BRAND", e.getMessage()));
    }

    @ExceptionHandler(UnknownCallerException.class)
    public ResponseEntity<ErrorResponse> handleUnknownCaller(UnknownCallerException e) {
        return ResponseEntity.status(400)
            .body(new ErrorResponse("UNKNOWN_CALLER", e.getMessage()));
    }

    @ExceptionHandler(UnsupportedTokenTypeException.class)
    public ResponseEntity<ErrorResponse> handleToken(UnsupportedTokenTypeException e) {
        return ResponseEntity.status(400)
            .body(new ErrorResponse("UNSUPPORTED_TOKEN", e.getMessage()));
    }

    @ExceptionHandler(UnknownLookupServiceException.class)
    public ResponseEntity<ErrorResponse> handleLookupService(UnknownLookupServiceException e) {
        return ResponseEntity.status(400)
            .body(new ErrorResponse("UNKNOWN_LOOKUP_SERVICE", e.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleIllegal(IllegalArgumentException e) {
        return ResponseEntity.status(400)
            .body(new ErrorResponse("INVALID_REQUEST", e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException e) {
        return ResponseEntity.status(400)
            .body(new ErrorResponse("VALIDATION_ERROR", e.getMessage()));
    }

    @ExceptionHandler(SessionSerializationException.class)
    public ResponseEntity<ErrorResponse> handleSerialization(SessionSerializationException e) {
        log.error("Session serialization failure", e);
        return ResponseEntity.status(500)
            .body(new ErrorResponse("INTERNAL_ERROR", "An internal error occurred"));
    }

    @ExceptionHandler(BrandConfigException.class)
    public ResponseEntity<ErrorResponse> handleBrandConfig(BrandConfigException e) {
        log.error("Brand config error", e);
        return ResponseEntity.status(500)
            .body(new ErrorResponse("BRAND_CONFIG_ERROR", e.getMessage()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception e) {
        log.error("Unexpected error", e);
        return ResponseEntity.status(500)
            .body(new ErrorResponse("INTERNAL_ERROR", "An unexpected error occurred"));
    }
}
```

---

## 12. Package Structure

```
com.yourco.ivr
├── api
│   ├── AuthenticateController.java         # delegates to RequestActionDiscriminator
│   ├── BrandController.java
│   ├── IvrExceptionHandler.java
│   ├── LookupServiceController.java       # GET /api/lookup-services (+ /bindings)
│   ├── RiskFactorController.java          # GET /api/risk-factors[?brandId=]
│   ├── SessionAdminController.java        # GET/DELETE /api/admin/sessions
│   ├── TransferPoliciesController.java    # GET/PUT /api/transfers (hot-reload)
│   ├── action/
│   │   ├── RequestAction.java              # START / TRANSFER / SUBMIT_TOKEN / ESCALATE
│   │   └── RequestActionDiscriminator.java # classifies a request by present fields
│   └── dto/
│       ├── AuthenticateRequest.java
│       ├── AuthenticateRequestMapper.java  # → StartAuthenticateRequest / CallTransferRequest
│       ├── AuthenticateResponse.java
│       ├── CallTransferRequest.java
│       ├── ErrorResponse.java
│       ├── ProcessingEvent.java
│       └── StartAuthenticateRequest.java
├── domain
│   ├── AuthLevel.java                      # NONE(0)..ADMIN(4)
│   ├── TokenType.java                      # 7 types, each with a displayName
│   ├── IvrSession.java                     # 21 fields + constructor defaults (includes riskProfile)
│   ├── SessionStatus.java                  # COLLECTING..FAILED (REDIRECT_TO_AGENT replaces LOCKED)
│   ├── SessionPhase.java                   # DISAMBIGUATION / AUTHENTICATING
│   ├── Party.java                          # 8 fields + additionalAttributes
│   ├── CustomerPreference.java             # blockedTokens + maxAllowedLevel
│   ├── RiskProfile.java                    # factor values + provenance (REQUEST/PROVIDER/DEFAULT)
│   ├── RiskSignalSource.java               # REQUEST | PROVIDER | DEFAULT
│   └── config/
│       ├── BrandAuthConfig.java            # brandId + levelRules + identificationOnly + levelDetermination + risk
│       ├── LevelRule.java                  # paths + retries + lockoutSeconds + riskRequirements
│       ├── TokenPath.java                  # pathIndex + description + requiredTokens + backupTokens + riskWaivers
│       ├── LevelDeterminationConfig.java   # rules + defaultLevel (declarative level selection)
│       ├── LevelSelectionRule.java         # description + level + conditions + riskConditions
│       ├── LevelCondition.java             # type + key + value
│       ├── LevelConditionType.java         # ANI_MATCHED | PARTY_ACTIVE | PRIMARY_ANI | PARTY_ATTRIBUTE
│       ├── RiskPolicyConfig.java           # onUnmetRequirement + brand-declared factors
│       ├── RiskFactorDefinition.java       # code + label + valueType + domain + defaultValue
│       ├── RiskCondition.java              # factor + operator + value/values
│       ├── RiskWaiver.java                 # description + when + waivedTokens
│       ├── RiskOperator.java               # EQUALS..LESS_OR_EQUAL (8 operators)
│       ├── RiskValueType.java              # ENUMERATED | NUMERIC
│       ├── RiskUnmetAction.java            # CAP | REDIRECT_TO_AGENT
│       ├── TransferPolicy.java
│       └── TransferPoliciesConfig.java
├── engine
│   ├── AuthEngine.java                     # orchestrator; 11 collaborator deps
│   ├── AuthPolicyApplier.java              # risk profile + level determination + risk cap on party resolution
│   ├── LevelDeterminationEngine.java       # evaluates levelDetermination rules (party AND risk) → DeterminationResult
│   ├── AttemptCoordinator.java             # retry/lockout coordination
│   ├── DisambiguationEngine.java           # always-on, 3-round max
│   ├── DisambiguationRule.java             # interface
│   ├── EngineConfig.java                   # wires activePathResolver + TokenSlotResolver beans
│   ├── PartyTokenFields.java               # shared TokenType → Party field accessors
│   ├── PromptResolver.java                 # human-readable token names
│   ├── impl/
│   │   ├── ExcludeInactiveRule.java
│   │   └── PrimaryAniRule.java
│   ├── path/
│   │   ├── ActivePath.java                 # rule + index + path snapshot
│   │   └── ActivePathManager.java          # path resolve/switch/exhaust + redirect-to-agent
│   ├── preference/
│   │   └── PreferenceFilter.java           # blocked-token skipping
│   ├── response/
│   │   ├── ResponseAssembler.java          # response factory methods
│   │   └── ProcessingLog.java              # processingLog builder
│   ├── slot/
│   │   └── TokenSlotResolver.java          # backup→slot mapping + accepted tokens + effective required set
│   └── validation/
│       └── ExternalValidator.java          # format → party-field → backend pipeline
├── lookup                                  # NEW — backend verification layer
│   ├── TokenLookupService.java             # SPI
│   ├── LookupRequest.java / LookupResult.java
│   ├── LookupServiceRegistry.java          # auto-built from @Components
│   ├── VerificationBindings.java           # interface
│   ├── VerificationBinding.java            # serviceId + params + failClosed
│   ├── DefaultVerificationBindings.java    # in-code bindings (empty by default)
│   ├── LookupExecutor.java                 # timeout + circuit breaker
│   ├── LookupUnavailableException.java
│   └── impl/
│       └── StubLookupService.java          # always-pass dev stub
├── partylookup/
│   ├── PartyLookupProvider.java
│   └── StubPartyLookupProvider.java
├── preference/
│   ├── CustomerPreferenceProvider.java
│   └── StubCustomerPreferenceProvider.java
├── risk                                    # risk factor catalog + resolution + policy evaluation
│   ├── BuiltInRiskFactor.java              # TRUST_ID / SLX_SCORE / ANI_MATCH definitions
│   ├── RiskFactorCatalog.java              # built-ins + brand factors (case-insensitive)
│   ├── RiskSignalProvider.java             # SPI for external risk signals
│   ├── RiskSignalContext.java              # callerId + brandId + party (nullable)
│   ├── StubRiskSignalProvider.java         # dev/test provider (party attributes, @ConditionalOnProperty)
│   ├── RiskProfileService.java             # request → provider → default resolution
│   ├── RiskEvaluationEngine.java           # comparison semantics + waiver/effective-token resolution
│   ├── RiskPolicyEngine.java               # riskRequirements → CAP / REDIRECT_TO_AGENT decision
│   └── RiskDecision.java                   # requested/effective level + capped/blocked + unmet list
├── service
│   ├── AuthenticateService.java            # 9 deps, disambig wiring, initial tokens, risk resolution
│   └── BrandService.java                   # brand CRUD + risk-config validation
├── validator
│   ├── TokenValidator.java
│   ├── TokenValidatorRegistry.java
│   ├── TokenValidationContext.java
│   ├── ValidationResult.java / ValidationErrorCode.java
│   ├── BrandTokenValidatorOverride.java    # per-brand override support
│   └── impl/                               # 7 built-in validators:
│       ├── AccountNumberValidator.java
│       ├── CardLast4Validator.java
│       ├── DateOfBirthValidator.java
│       ├── OtpTokenValidator.java
│       ├── PinValidator.java
│       ├── SsnLast4Validator.java
│       └── VoicePrintValidator.java
├── registry
│   ├── BrandRulesRegistry.java
│   ├── BrandRulesLoader.java
│   └── TransferPoliciesRegistry.java
├── repository
│   ├── DatabaseConfig.java
│   ├── SessionRepository.java
│   └── SqliteSessionRepository.java        # insert/update with optimistic locking
└── exception/                              # 11 custom exceptions:
    ├── BrandConfigException.java
    ├── RiskRequirementException.java       # 403 RISK_REQUIREMENT_NOT_MET (explicit escalation denied)
    ├── SessionConflictException.java
    ├── SessionLockedException.java
    ├── SessionNotFoundException.java
    ├── SessionSerializationException.java
    ├── TransferNotAllowedException.java
    ├── UnknownBrandException.java
    ├── UnknownCallerException.java
    ├── UnknownLookupServiceException.java
    └── UnsupportedTokenTypeException.java
```

---

## 13. Party Disambiguation

Party disambiguation is always-on. Every session start triggers `PartyLookupProvider.lookupByAni()` to identify the caller's party. The caller's ANI (phone number) may map to multiple customer records; the engine resolves ambiguity before authentication proceeds.

### 13.1 Party Domain Model

```java
// Party.java
@Data
public class Party {
    private String partyId;          // unique identifier
    private String accountNumber;    // maps to ACCOUNT_NUMBER token
    private String dateOfBirth;      // maps to DATE_OF_BIRTH token
    private String ssnLast4;         // maps to SSN_LAST4 token
    private String cardLast4;        // maps to CARD_LAST4 token
    private String zipCode;          // additional disambiguation field
    private boolean active;          // active customer
    private boolean primaryAni;      // this ANI is the primary contact
    private Map<String, String> additionalAttributes; // extensibility
}
```

### 13.2 PartyLookupProvider (Interface)

```java
public interface PartyLookupProvider {
    List<Party> lookupByAni(String callerId);
}
```

A stub implementation (`StubPartyLookupProvider`) returns a single active party per caller (`partyId = "STUB-<callerId>"`, `accountNumber = callerId`, `active = true`, `primaryAni = true`). Replace with a real implementation that queries your CRM/account system.

### 13.3 DisambiguationRule (Interface)

```java
public interface DisambiguationRule {
    List<Party> apply(List<Party> parties);
}
```

**Built-in rules:**

| Rule Type | Class | Behavior |
|-----------|-------|----------|
| `EXCLUDE_INACTIVE` | `ExcludeInactiveRule` | Removes parties where `active == false` |
| `PREFER_PRIMARY_ANI` | `PrimaryAniRule` | Keeps only parties where `primaryAni == true`; if none, keeps all |

These rules are **not configurable** — they are a fixed chain applied in order by every brand. There is no `disambiguation` block in the brand JSON.

### 13.4 DisambiguationEngine

```java
@Service
public class DisambiguationEngine {

    // Disambiguation is always-on and not configurable.
    private static final int MAX_DISAMBIGUATION_TOKENS = 3;

    // Fixed pre-filter rule chain, applied in order
    private final List<DisambiguationRule> rules;   // [ExcludeInactiveRule, PrimaryAniRule]

    private final SessionRepository sessionRepo;
    private final CustomerPreferenceProvider preferenceProvider;  // loaded on party resolution

    public DisambiguationEngine(SessionRepository sessionRepo,
                                CustomerPreferenceProvider preferenceProvider) {
        this.sessionRepo = sessionRepo;
        this.preferenceProvider = preferenceProvider;
        this.rules = Arrays.asList(new ExcludeInactiveRule(), new PrimaryAniRule());
    }

    /** Called on session start to initialize disambiguation. */
    AuthenticateResponse start(IvrSession session);

    /** Called when a token is submitted during disambiguation phase. */
    AuthenticateResponse handleToken(IvrSession session, TokenType tokenType, String tokenValue);

    /** Selects the token that best differentiates remaining parties. */
    TokenType selectDisambiguationToken(List<Party> parties);

    /** Applies the fixed filtering rule chain. */
    List<Party> applyRules(List<Party> parties);
}
```

The token-to-`Party`-field mapping is no longer a private field; it is the shared `PartyTokenFields.FIELD_ACCESSORS` map (`ACCOUNT_NUMBER`, `DATE_OF_BIRTH`, `SSN_LAST4`, `CARD_LAST4`), used by both token selection and value matching. On resolving a single party, `resolveParty()` sets `matchedParty`, transitions the phase to `AUTHENTICATING`, and loads customer preferences via `preferenceProvider`.

### 13.5 Disambiguation Flow

```
Session Start with ANI
       │
       ▼
PartyLookupProvider.lookupByAni(ANI)
       │
  ┌────┼────┐
  ▼    ▼    ▼
  0    1    N parties
  │    │    │
  ▼    │    ▼
 400   │   ┌──────────────────┐
Error  │   │ Apply rules       │── EXCLUDE_INACTIVE
       │   │                   │── PREFER_PRIMARY_ANI
       │   └──────────────────┘
       │    │
       │    ├── 1 party → matchedParty set
       │    │
       │    └── N parties → selectDisambiguationToken()
       │         │
       │         ▼
       │   Return prompt: "Please provide your {token}"
       │         │
       │         ▼
       │   Customer submits token
       │         │
       │         ▼
       │   Match against party attributes
       │         │
       │    ┌────┴─────┐
       │    1          N          0
       │    │          │          │
       │    └──────────┼──────────┘
       │               ▼
       │        matchedParty set
       │               │
       └───────────────┘
               ▼
      CustomerPreferenceProvider.getPreferences(partyId)
               │
               ▼
      Phase → AUTHENTICATING
      AuthEngine.evaluateProgress()
```

### 13.6 Token Selection Strategy

The engine evaluates each mappable `TokenType` (ACCOUNT_NUMBER, DATE_OF_BIRTH, SSN_LAST4, CARD_LAST4) against the remaining parties. It groups parties by the token's value and returns the token with the smallest largest group (maximum discrimination).

Example: 3 parties, SSN_LAST4 values: {1234, 5678, 9012} → groups of size 1 each → selected.  
If all parties have identical SSN_LAST4 → group size 3 → not selected if a better token exists.

**Max rounds:** Capped at a fixed `MAX_DISAMBIGUATION_TOKENS = 3`. After exhausting, the session is marked FAILED.

### 13.7 Session Phase Model

```java
// SessionPhase.java
public enum SessionPhase {
    DISAMBIGUATION,   // resolving multiple parties to one
    AUTHENTICATING    // standard auth flow (may include preference filtering)
}
```

Sessions start in `DISAMBIGUATION` when >1 parties found. Phase transitions to `AUTHENTICATING` once `matchedParty` is set.

- 0 parties → `UnknownCallerException` (HTTP 400)
- 1 party → immediate transition to `AUTHENTICATING`, preferences loaded
- N parties → disambiguation tokens requested until resolved or max rounds exceeded

---

## 14. Customer Preferences

Once a single party is identified (either immediately or via disambiguation), customer-specific preferences are loaded to personalize the authentication experience.

### 14.1 CustomerPreference Domain Model

```java
// CustomerPreference.java
@Data
public class CustomerPreference {
    private Set<TokenType> blockedTokens;   // tokens to NEVER ask for
    private AuthLevel maxAllowedLevel;      // cap auth level for this customer
}
```

### 14.2 CustomerPreferenceProvider (Interface)

```java
public interface CustomerPreferenceProvider {
    CustomerPreference getPreferences(String partyId, String brandId);
}
```

A stub implementation (`StubCustomerPreferenceProvider`) returns an empty `CustomerPreference` (no blocks). Replace with a real implementation.

### 14.3 AuthEngine Preference Filtering

When `CustomerPreference` is present and `blockedTokens` is non-empty, the engine applies filtering in `evaluateProgress()`:

1. After determining `nextToken` from the active path, check `isBlocked(session, nextToken)`
2. If blocked → try `findAlternativeToken()` (unblocked backups)
3. If all alternatives blocked → `advanceToNextPathOrFail()`
4. `buildAcceptedTokens()` excludes blocked tokens from the accepted list

```java
// AuthEngine helper methods
private boolean isBlocked(IvrSession session, TokenType tokenType) {
    CustomerPreference prefs = session.getCustomerPreferences();
    return prefs != null && prefs.getBlockedTokens() != null
        && prefs.getBlockedTokens().contains(tokenType);
}

private TokenType findAlternativeToken(IvrSession session,
                                        TokenPath path, TokenType blocked) {
    // Returns first unblocked backup, or null if all blocked
}
```

**Example:** Customer has PIN blocked.
- Path 0 requires [ACCOUNT_NUMBER, PIN] with backup {PIN: [SSN_LAST4, DATE_OF_BIRTH]}
- After ACCOUNT_NUMBER validated, nextToken = PIN
- `isBlocked(PIN)` → true
- `findAlternativeToken()` → SSN_LAST4 (if unblocked)
- Prompt asks for SSN_LAST4 instead of PIN

**Example:** Customer has PIN, SSN_LAST4, and DATE_OF_BIRTH all blocked.
- All options on path 0 blocked → advance to path 1 (OTP)
- Path 1 requires [ACCOUNT_NUMBER, OTP] — ACCOUNT_NUMBER already validated → prompt for OTP

### 14.4 Preference Loading Trigger

Preferences are loaded by `DisambiguationEngine.resolveParty()` immediately after a single party is identified:

```java
private AuthenticateResponse resolveParty(IvrSession session, Party party) {
    session.setMatchedParty(party);
    session.setPhase(SessionPhase.AUTHENTICATING);
    CustomerPreference prefs = preferenceProvider.getPreferences(
        party.getPartyId(), session.getBrandId());
    session.setCustomerPreferences(prefs);
    sessionRepo.save(session);
    return buildResponse(session, "Identity verified. Proceeding with authentication.", null);
}
```

### 14.5 Data Flow

```
Party Resolved
     │
     ▼
CustomerPreferenceProvider.getPreferences(partyId, brandId)
     │
     ▼
session.setCustomerPreferences(prefs)
     │
     ▼
AuthEngine.evaluateProgress() checks:
  → isBlocked(nextToken)? try backups → try next path → fail
  → buildAcceptedTokens() excludes blocked
     │
     ▼
Customer asked only for allowed tokens
```

---

## 15. Risk Factors & Risk-Adaptive Authentication

Authentication decisions can depend on **risk signals** about the call, not only on which tokens the caller supplied. A *risk factor* is a named call signal with a typed value domain. A brand attaches conditions over those factors to three places:

- an auth level (`LevelRule.riskRequirements`) — the level is reachable only when they hold;
- a token path (`TokenPath.riskWaivers`) — tokens can be subtracted from the path when they hold;
- a `levelDetermination` rule (`LevelSelectionRule.riskConditions`) — risk participates in selecting the target level.

The feature is configuration-driven: declaring a new factor or gating an existing level needs no Java change.

> ⚠️ **Security note — `riskSignals` is trusted infrastructure input.** The request field is meant to be populated by the IVR/contact-center platform, which already vouches for `callerId`. It must never be populated from end-caller input and must never be exposed directly to untrusted clients: a caller could otherwise self-declare `TRUST_ID=GREEN` and satisfy risk requirements. A real deployment must also disable the stub risk provider (`ivr.risk.stub-enabled=false`), supply a real `RiskSignalProvider`, and control the network boundary of the authenticate API.

### 15.1 Domain Model

`RiskProfile` is the resolved snapshot for one session. It stores a value per factor plus the **provenance** of that value, so a policy decision can be explained later. The final profile is captured once the caller's party is known (or at transfer creation), persisted with the session, and never mutated afterwards.

```java
// RiskProfile.java — resolved values + provenance
@Data
public class RiskProfile {
    private Map<String, String> values;                 // factor code → value
    private Map<String, RiskSignalSource> sources;      // factor code → REQUEST | PROVIDER | DEFAULT

    public String value(String code);                   // null when the factor is absent
    public RiskSignalSource source(String code);
    public boolean contains(String code);
    public void put(String code, String value, RiskSignalSource source);
    public boolean isEmpty();
    public Map<String, String> asMap();                 // read-only view of values
}

// RiskSignalSource.java
public enum RiskSignalSource {
    REQUEST,    // supplied in riskSignals on the start/transfer request — highest precedence
    PROVIDER,   // returned by a RiskSignalProvider
    DEFAULT     // the factor's configured defaultValue — lowest precedence
}
```

Risk values are classifications (trust colour, score, ANI match), not credentials, so they are safe to log and to return to the client.

```java
// RiskSignalProvider.java — SPI for external risk signals
public interface RiskSignalProvider {
    Map<String, String> lookup(RiskSignalContext context);
}

// RiskSignalContext.java — callerId + brandId + the resolved party (null when no party lookup ran)
@Data
public class RiskSignalContext {
    private final String callerId;
    private final String brandId;
    private final Party party;
}
```

### 15.2 Built-In Factors

Three factors are always available, even for a brand with no `risk` section. They are defined by `BuiltInRiskFactor` and materialised by `RiskFactorCatalog.builtIns()`:

| Code | `valueType` | Domain | `defaultValue` | Meaning |
|---|---|---|---|---|
| `TRUST_ID` | `ENUMERATED` | `RED`, `GREEN` | `RED` (fail-closed) | Caller trust classification from the trust/identity platform. A missing signal is treated as untrusted. |
| `SLX_SCORE` | `NUMERIC` | `-5` .. `5` (inclusive) | `0` | Caller risk score; `+5` is lowest risk, `-5` highest. |
| `ANI_MATCH` | `ENUMERATED` | `MATCH`, `PARTIAL`, `NO_MATCH` | none | How well the calling number matches the account on file. It stays **absent** when no party was resolved, so every condition on it fails. |

Brands add factors under `risk.factors` (see the JSON example in §15.3). Codes are case-insensitive; `RiskFactorCatalog` normalises them to upper case. A brand may not redefine a built-in — `BrandService.validate()` rejects a collision, and `RiskFactorCatalog` would keep the built-in definition anyway as a runtime fallback.

### 15.3 Configuration Model

```java
// BrandAuthConfig.java — new field
private RiskPolicyConfig risk;

// RiskPolicyConfig.java
@Data
public class RiskPolicyConfig {
    private RiskUnmetAction onUnmetRequirement;        // CAP (default) | REDIRECT_TO_AGENT
    private List<RiskFactorDefinition> factors;        // brand-declared factors
}

// RiskFactorDefinition.java
@Data
public class RiskFactorDefinition {
    private String code;                 // case-insensitive; may not collide with a built-in
    private String label;                // human-readable name
    private RiskValueType valueType;     // ENUMERATED | NUMERIC
    private List<String> allowedValues;  // ENUMERATED only
    private BigDecimal minValue;         // NUMERIC only, inclusive
    private BigDecimal maxValue;         // NUMERIC only, inclusive
    private String defaultValue;         // null = factor stays absent when unresolved (fail-closed)
    private String description;
    private boolean builtIn;             // true only for the three platform-defined factors
}

// RiskCondition.java — used by riskRequirements, riskWaivers[].when, riskConditions
@Data
public class RiskCondition {
    private String factor;               // factor code, e.g. TRUST_ID
    private RiskOperator operator;       // EQUALS .. LESS_OR_EQUAL
    private String value;                // single-value operators
    private List<String> values;         // IN / NOT_IN
}

// RiskConditionGroup.java — used by riskRequirements, riskWaivers[].when, riskConditions
@Data
public class RiskConditionGroup {
    private ConditionMatch match;        // ALL (and) | ANY (or), defaults to ALL
    private List<RiskCondition> conditions;
    private List<RiskConditionGroup> groups;
}

// RiskWaiver.java — on TokenPath
@Data
public class RiskWaiver {
    private String description;
    private RiskConditionGroup when;     // must hold; empty = unconditional
    private List<TokenType> waivedTokens;
}

// New fields on existing model classes
LevelRule.riskRequirements          : RiskConditionGroup
TokenPath.riskConditions            : RiskConditionGroup   // route eligibility
TokenPath.riskWaivers               : List<RiskWaiver>
LevelSelectionRule.riskConditions   : List<RiskCondition>   // decision rules stay flat AND
```

The following schematic example shows the structure. The shipped file also defines `BASIC` and `ELEVATED`; this excerpt keeps one level for brevity.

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

Conditions in the four placements are evaluated independently:

| Placement | Evaluation |
|---|---|
| `levelRules[LEVEL].riskRequirements` | ALL conditions must hold for the level to be reachable. Empty/null means no restriction. |
| `levelRules[LEVEL].paths[i].riskConditions` | ALL conditions must hold for that path to be eligible. Ineligible paths are skipped; if no path at the level is eligible, the level is treated as unreachable and the risk policy caps/redirects. |
| `levelRules[LEVEL].paths[i].riskWaivers[]` | When every condition in `when` holds, the waiver's `waivedTokens` are removed from that path's effective requirements. |
| `levelDetermination.rules[i].riskConditions` | ANDed with the rule's party `conditions`; a rule matches only when both lists pass. |

A path-level example (from `config/brands/path_risk_demo.json`):

```json
"BASIC": {
  "paths": [
    { "pathIndex": 0, "description": "Trusted caller — account number only",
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

Trusted callers take path 0 and complete with the account number; everyone else skips to path 1 and is prompted for the PIN. Path conditions choose the *route*; `riskWaivers` choose which tokens that route needs; `riskRequirements` decide whether the level is reachable at all.

The admin console's `BrandEditor` authors these placements directly — the brand-level risk policy card (unmet action + declared factors), per-level risk requirements, per-path risk conditions, and per-path waivers — using the shared `RiskConditionEditor`. `levelDetermination.rules[].riskConditions` remains authored through JSON import/export, since the editor does not model level-determination rules.

### 15.4 Resolution Precedence — `RiskProfileService`

`RiskProfileService.resolve(config, session, requestSignals)` builds the profile from three sources. Request values override provider values; configured defaults fill only the factors that remain absent:

1. **Provider signals** — every `RiskSignalProvider` bean is called with a `RiskSignalContext(callerId, brandId, matchedParty)`. The shipped `StubRiskSignalProvider` reads the resolved party's `trustId` and `slxScore` attributes and derives `ANI_MATCH` (`MATCH` when `primaryAni`, otherwise `PARTIAL`); with no party it emits nothing.
2. **Request signals** — the `riskSignals` map from the start/transfer request overrides provider values.
3. **Configured defaults** — any declared factor still absent gets its `defaultValue`; factors with a null default stay absent.

`RiskFactorCatalog.forBrand(config)` supplies the definitions: built-ins first, then brand-declared factors, deduplicated by normalised code.

Failure behaviour is fail-closed:

- A **request** signal with an unknown factor code, a blank code, or a value outside the factor's domain causes `IllegalArgumentException` → HTTP **400 `INVALID_REQUEST`**. Risk input never silently changes a policy decision.
- A **provider** failure (runtime exception) is logged at WARN and skipped; the remaining providers, request signals, and defaults still apply.
- A provider signal for a factor the brand does not declare is ignored (DEBUG log). A provider signal whose value is invalid is logged at WARN and ignored.
- A factor with no value in the profile is **absent**; §15.5 explains why that fails closed.

At session creation, `AuthenticateService.start()` calls `RiskProfileService.requestSignalsOnly(...)` to validate and retain the request signals. That allows a multi-round disambiguation to keep them; when the party is finally known, `AuthPolicyApplier` re-resolves the full profile using the retained request values. A transfer resolves the profile immediately (there is no party lookup) and then hands off to the engine.

The resolved `RiskProfile` is stored on `IvrSession.riskProfile`, persisted in the `risk_profile` column, and projected into every `AuthenticateResponse.riskProfile`.

### 15.5 Condition Semantics — `RiskEvaluationEngine`

`RiskOperator` has eight values:

| Operator | Uses | Factor types | Semantics |
|---|---|---|---|
| `EQUALS` | `value` | both | Enumerated: case-insensitive string equality. Numeric: `BigDecimal` value equality. |
| `NOT_EQUALS` | `value` | both | Negation of `EQUALS`. |
| `IN` | `values` | both | True when the factor value equals any listed value. |
| `NOT_IN` | `values` | both | True when the factor value equals none of the listed values. |
| `GREATER_THAN` | `value` | `NUMERIC` only | `actual > expected`. |
| `GREATER_OR_EQUAL` | `value` | `NUMERIC` only | `actual >= expected`. |
| `LESS_THAN` | `value` | `NUMERIC` only | `actual < expected`. |
| `LESS_OR_EQUAL` | `value` | `NUMERIC` only | `actual <= expected`. |

Rules:

- **Numeric comparison is value-based**, using `BigDecimal.compareTo`: `5` equals `5.0`, and `SLX_SCORE >= 3` holds for `3.00`.
- **Enumerated comparison is case-insensitive**: `GREEN`, `green`, and ` Green ` all match.
- **A factor absent from the profile fails every operator** — including `NOT_EQUALS` and `NOT_IN`. This is the fail-closed rule: an unknown risk signal can never satisfy a requirement or trigger a waiver.
- A null/malformed condition, a condition without an operator, an unparseable numeric value, or an ordering operator applied to a non-numeric factor evaluates to `false`. Ordering on an enumerated factor is also rejected at config time (§15.12).
- `unmetRequirements(...)` returns a log-safe description of each failing condition (e.g. `SLX_SCORE GREATER_OR_EQUAL 3`); an empty list means all conditions hold. These strings are used in processing logs and error messages and contain only configured constants.
- `isPathEligible(config, profile, path)` is `allMatch(path.riskConditions)`; a null path is never eligible. An empty/omitted condition list means always eligible, so paths without risk conditions behave exactly as before.

### 15.6 CAP vs. REDIRECT_TO_AGENT — `RiskPolicyEngine`

`RiskPolicyEngine.evaluate(config, profile, requested, floor)` decides what a candidate level may become. `floor` is the level the session has already achieved (`currentLevel`), which the cap must never go below. The result is a `RiskDecision` with `requestedLevel`, `effectiveLevel`, `capped`, `blocked`, `action`, and the list of unmet requirements.

One guard runs first: if `requested` is below `floor`, the decision is `unchanged` — a target that is not a step-up is never blocked (equality is still evaluated, which is what lets an identification-only `NONE` rule enforce its requirements).

The evaluation is:

1. If the requested level has no `riskRequirements` and at least one of its paths is eligible → `unchanged(requested)`.
2. Evaluate the level's `riskRequirements` and its path eligibility. If nothing fails → `unchanged(requested)`.
3. Otherwise read `risk.onUnmetRequirement`; when unset it defaults to `CAP`.
4. **`REDIRECT_TO_AGENT`** → `blocked(requested, ...)` immediately; never downgrade.
5. **`CAP`** → consider every level defined in `levelRules`, sorted by rank descending:
   - skip candidates at or above `requested` (the requested level already failed);
   - stop once candidates drop below `floor` (descending order);
   - pick the first **level-eligible** candidate — its own `riskRequirements` pass and at least one of its paths is eligible → `capped(requested, candidate)`.
   If no candidate qualifies → `blocked(requested, ..., CAP)`.

The unmet list explains every reason the level failed: unmet `riskRequirements` first, and — when no path is eligible — one entry per failing path such as `path 0: TRUST_ID EQUALS RED`. A level that has requirements satisfied but no eligible path is therefore capped/redirected exactly like one whose requirements failed.

`AuthEngine.riskDenied()` turns a blocked decision into the terminal response:

| Action | Session outcome |
|---|---|
| `CAP` (no eligible level) | `status = FAILED`; the response message lists the unmet requirements. |
| `REDIRECT_TO_AGENT` | `status = REDIRECT_TO_AGENT`; `lockedUntil = now + lockoutSeconds` for the level's rule (300 seconds when `lockoutSeconds` is unset), and the response carries `lockedUntil`. |

A capped decision rewrites `session.targetLevel` to the effective level and continues at that level. The gate is re-applied on every `evaluateProgress()` call, so a cap cannot be bypassed by submitting more tokens — the risk profile is fixed for the session. Brands with no risk requirements are untouched (`RiskDecision.unchanged`).

### 15.7 Path Eligibility, Risk Waivers, and Effective Token Requirements

**Path eligibility.** A path is used only when every condition in `paths[i].riskConditions` holds (`RiskEvaluationEngine.isPathEligible`). Empty/omitted conditions mean always eligible. `ActivePathManager.resolveActivePath()` returns the first eligible path at or after the stored index, and `switchToFallbackPath()` / `advanceToNextPathOrFail()` skip ineligible paths when moving forward. The stored index still advances monotonically; the selected path is simply the first one that qualifies.

This is how a brand publishes alternative routes within one level — a risk-light route and a stronger fallback:

```json
"BASIC": {
  "paths": [
    { "pathIndex": 0, "requiredTokens": ["ACCOUNT_NUMBER"],
      "riskConditions": [ { "factor": "TRUST_ID", "operator": "EQUALS", "value": "GREEN" } ] },
    { "pathIndex": 1, "requiredTokens": ["ACCOUNT_NUMBER", "PIN"] }
  ]
}
```

If no path at the requested level is eligible, the level is unreachable and §15.6's cap/redirect logic applies (the unmet list names each failing path). This check runs before path resolution, so a level with no eligible route never prompts for a token it cannot complete.

**Waivers.** `RiskEvaluationEngine.effectiveRequiredTokens(config, profile, path)` returns the path's `requiredTokens` minus every token waived by a currently-firing `RiskWaiver`. A waiver fires when **all** its `when` conditions hold; an empty or null `when` list waives unconditionally. `waivedTokens(...)` exposes the union for diagnostics.

The effective set is used everywhere token requirements are read:

- `AuthEngine.evaluateProgress()` computes the next required token from it, so a waived token is never prompted;
- `AuthEngine.processTokenInAuthPhase()` computes `acceptedTokens` from the same effective set;
- identification-only brands promoting pre-collected tokens to validated tokens (`markCollectedTokensSatisfyingNoneRule`) use it too.

Consequences:

- A path can be shortened to a subset of its configured tokens.
- Waiving **every** token on a path makes the path complete on risk alone: `findNextRequired` returns `null` and the level completes without collecting any token.
- Waivers affect **token** requirements only. Path `riskConditions` choose the route, and the level's `riskRequirements` still gate whether the level is reachable at all; the `risk.onUnmetRequirement` action still applies.
- Waived tokens must be a subset of the path's `requiredTokens`; `BrandService.validate()` rejects any other token, and requires at least one `waivedTokens` entry per waiver.
- A path may combine `riskConditions` and `riskWaivers`: conditions decide whether the route is used, waivers decide what that route needs.

### 15.8 Enforcement Points

Risk policy is applied at every point that can establish or advance an auth level:

| Point | Behaviour |
|---|---|
| **Single-party start** | `AuthenticateService.start()` resolves the party and preferences, then `AuthPolicyApplier.applyOnPartyResolved()` resolves the risk profile, applies level determination (clamped to the customer's `maxAllowedLevel`), and applies the risk cap. `AuthEngine.evaluateProgress()` then re-checks the gate. |
| **Multi-round disambiguation** | Request signals are validated and stored at session creation. When the final token resolves the party, `AuthEngine.handleDisambiguationPhase()` calls `AuthPolicyApplier.applyOnPartyResolved(session, config, null, ...)` — reusing the retained request values — before `onPartyResolved()`. This is the shared `AuthPolicyApplier` extraction: before it existed this path skipped level determination (and therefore risk), a pre-existing gap. |
| **Transfer creation** | `AuthenticateService.transfer()` resolves the profile from request signals, providers, and defaults, then `AuthEngine.transferSession()` → `onPartyResolved()` → `evaluateProgress()`. Transfers run **without party lookup**, so the shipped stub provider emits nothing; only request signals and configured defaults apply, and `TRUST_ID` defaults to `RED`, capping transferred sessions unless the source system supplies signals. |
| **Every progress evaluation** | `AuthEngine.evaluateProgress()` runs the risk gate before resolving the active path. Because signals are fixed for the session, the decision is stable; the check exists so path advancement, token completion, and initial-token processing cannot bypass it. |
| **Path resolution / fallback** | `ActivePathManager.resolveActivePath()` returns the first risk-eligible path at or after the stored index; `switchToFallbackPath()` and `advanceToNextPathOrFail()` skip ineligible paths. A retry therefore never lands on a route the caller's risk profile forbids, and an ineligible path is never prompted. |
| **Escalation** | `AuthEngine.escalate()` evaluates the new target level against the current level as floor. If the decision is **capped or blocked**, it throws `RiskRequirementException` → HTTP **403 `RISK_REQUIREMENT_NOT_MET`**; an explicit escalation is never silently downgraded. The customer `maxAllowedLevel` check still runs first (400 if exceeded). |
| **Level determination** | `LevelDeterminationEngine.determine()` ANDs each rule's party conditions with its `riskConditions`. Risk therefore participates in choosing the target level, not just in vetoing it. |
| **Identification-only brands** | A brand with a `NONE`-level rule runs risk requirements like any level. With no lower level to cap to, a failing `NONE` requirement under `CAP` ends in `FAILED` (or `REDIRECT_TO_AGENT`). Brands without a `NONE` rule finalize identification immediately and are unaffected. |

**Interaction with preferences.** Customer `maxAllowedLevel` is applied before the risk cap: `AuthPolicyApplier` clamps the derived level first, then evaluates risk; `escalate()` checks the preference cap first, then risk. The effective level is therefore `min(derived-or-requested, maxAllowedLevel, risk-eligible level)`.

### 15.9 New Classes and Responsibilities

| Class | Responsibility |
|---|---|
| `domain/config/RiskValueType` | `ENUMERATED` / `NUMERIC` domain marker. |
| `domain/config/RiskOperator` | The eight comparison operators; exposes `isNumericOnly()` and `isSingleValue()`. |
| `domain/config/RiskFactorDefinition` | A factor's code, type, domain (`allowedValues` or `minValue`/`maxValue`), default, and `builtIn` flag. |
| `domain/config/RiskCondition` | One predicate: factor + operator + `value` or `values`. |
| `domain/config/RiskWaiver` | A compensating control: `when` conditions + `waivedTokens`. |
| `domain/config/RiskPolicyConfig` | Brand-level `onUnmetRequirement` action and declared `factors`. |
| `domain/config/RiskUnmetAction` | `CAP` (default) / `REDIRECT_TO_AGENT`. |
| `domain/RiskProfile` | Resolved factor values + provenance for one session. |
| `domain/RiskSignalSource` | Provenance enum: `REQUEST` / `PROVIDER` / `DEFAULT`. |
| `risk/BuiltInRiskFactor` | Definitions and constants for `TRUST_ID`, `SLX_SCORE`, `ANI_MATCH`. |
| `risk/RiskFactorCatalog` | Built-ins + brand factor lookup; case-insensitive normalisation. |
| `risk/RiskSignalProvider` | SPI for external risk signal lookup. |
| `risk/RiskSignalContext` | Read-only provider input (`callerId`, `brandId`, nullable `party`). |
| `risk/StubRiskSignalProvider` | Dev/test provider deriving signals from party attributes (`trustId`, `slxScore`, `primaryAni`); `@ConditionalOnProperty(ivr.risk.stub-enabled)`. |
| `risk/RiskProfileService` | Precedence resolution, request validation, and provenance. |
| `risk/RiskEvaluationEngine` | Condition comparison, path eligibility, unmet-requirement descriptions, waiver + effective-token resolution. |
| `risk/RiskPolicyEngine` | Applies level `riskRequirements` and path eligibility, returns `RiskDecision`; implements CAP walk-down. |
| `risk/RiskDecision` | Requested/effective level, `capped`/`blocked`, action, unmet list (level requirements and failing paths). |
| `engine/AuthPolicyApplier` | Party-resolved policy chain (profile → level determination → risk cap), shared by single-party and disambiguation paths. |
| `engine/AuthEngine` (changed) | Risk gate in `evaluateProgress`, waiver-aware token requirements, 403 escalation denial, risk terminal handling. |
| `engine/LevelDeterminationEngine` (changed) | Accepts the `RiskProfile` and ANDs `riskConditions` with party conditions. |
| `engine/path/ActivePathManager` (changed) | Selects the first risk-eligible path and skips ineligible paths during fallback switching. |
| `engine/slot/TokenSlotResolver` (changed) | `findNextRequired` consumes the effective (waiver-reduced) required set. |
| `service/BrandService` (changed) | Validates declared factors, every condition list, and waivers. |
| `service/AuthenticateService` (changed) | Validates/persists request signals at start; resolves the transfer profile. |
| `api/RiskFactorController` | `GET /api/risk-factors` and `GET /api/risk-factors?brandId=`. |
| `exception/RiskRequirementException` | 403 `RISK_REQUIREMENT_NOT_MET` for a denied explicit escalation. |

### 15.10 API and DTO Changes

| Surface | Change |
|---|---|
| `POST /ivr/authenticate` — start | New optional `riskSignals` (`Map<String,String>`). Keys are factor codes; values are strings. |
| `POST /ivr/authenticate` — transfer | New optional `riskSignals`; the only way to supply trust context for a transferred call. |
| `POST /ivr/authenticate` — token/escalate | `riskSignals` is ignored on these actions; the session profile is fixed at party resolution. |
| Every `AuthenticateResponse` | New `riskProfile` (`Map<String,String>`, factor → value); empty map when nothing was resolved. Returned by start, token, escalate, transfer, and status calls. |
| `GET /api/risk-factors` | Returns the three built-in `RiskFactorDefinition` objects. |
| `GET /api/risk-factors?brandId=X` | Built-ins followed by the brand's `risk.factors`; unknown brand → 400 `UNKNOWN_BRAND`. |
| Error code | New HTTP **403** `RISK_REQUIREMENT_NOT_MET` for an explicit escalation denied by risk. |
| Error code | Unknown factor code / invalid value in `riskSignals` → HTTP **400** `INVALID_REQUEST`. |

`AuthenticateRequestMapper` copies `riskSignals` into `StartAuthenticateRequest` and `CallTransferRequest`. `ResponseAssembler` and `AuthenticateResponse.fromSession()` populate `riskProfile` from `IvrSession.riskProfile`, so no code path can omit it.

### 15.11 Persistence and Configuration

- **Schema** — `ivr_session.risk_profile TEXT` stores the Jackson-serialised `RiskProfile` (values + sources). `SqliteSessionRepository` writes it on insert/update and reads it in `mapRow()`, defaulting to an empty `RiskProfile` when null.
- **Migration** — `schema.sql` includes `ALTER TABLE ivr_session ADD COLUMN risk_profile TEXT;`. `DatabaseConfig` runs the script with `continueOnError`, so the duplicate-column error on a fresh database is ignored while an existing database is upgraded in place.
- **Property** — `ivr.risk.stub-enabled` (default `true`, `matchIfMissing = true`). It controls the `StubRiskSignalProvider`; production deployments must set it to `false` and provide a real `RiskSignalProvider`.
- **Stub inputs** — the stub reads the party's `trustId` and `slxScore` additional attributes and `primaryAni`. `StubPartyLookupProvider` ships two risk-focused ANIs: `5550000200` (trusted — `trustId=GREEN`, `slxScore=5`) and `5550000300` (risky — `trustId=RED`, `slxScore=-4`).
- **Demo brand** — `config/brands/risk_demo.json` (`RISK_DEMO`) demonstrates the whole feature: `CAP` policy; a `DEVICE_TRUST` factor (default `LOW`); `ELEVATED` requires `TRUST_ID=GREEN`, `SLX_SCORE>=1`, and `DEVICE_TRUST=HIGH`; `STANDARD` requires `TRUST_ID!=RED` and waives the PIN for `GREEN`+`SLX_SCORE>=3`; a `levelDetermination` rule routes active `GREEN`+`SLX_SCORE>=3` callers to `ELEVATED`. With the stub, `5550000200` is routed to `ELEVATED` but capped to `STANDARD` (and completes on `ACCOUNT_NUMBER` alone because the PIN is waived) unless the request supplies `DEVICE_TRUST=HIGH`; `5550000300` is capped to `BASIC`.
- **Path-risk demo brand** — `config/brands/path_risk_demo.json` (`PATH_RISK`) demonstrates path-level eligibility. `levelDetermination` defaults every caller to `BASIC`, whose path 0 requires only `ACCOUNT_NUMBER` when `TRUST_ID=GREEN` and `SLX_SCORE>=3`; path 1 (`ACCOUNT_NUMBER + PIN`) is the unconditional fallback. With the stub, `5550000200` completes `BASIC` on the account number alone, while `5550000300` (RED, SLX −4) and the default caller `5551234567` (GREEN, SLX 0) skip path 0 and are prompted for the PIN.

### 15.12 Validation Rules

`BrandService.validate()` additionally checks all risk configuration and rejects the config (HTTP 400) when any of the following fails:

**Declared factors (`risk.factors`)**
- No null entries; every factor has a non-blank `code`.
- No code collides with a built-in (`TRUST_ID`, `SLX_SCORE`, `ANI_MATCH`), and no duplicate codes (case-insensitive).
- `valueType` is present.
- `ENUMERATED` factors declare a non-empty `allowedValues` list with no blank entries.
- `NUMERIC` factors have `minValue <= maxValue` when both are present.
- A non-null `defaultValue` is inside the factor's domain.

**Conditions (`riskRequirements`, `riskConditions`, and every `riskWaivers[].when`)**
- No null entries; every condition has a non-blank `factor`.
- The factor is either a built-in or declared by the brand.
- An `operator` is present.
- Ordering operators are used only with `NUMERIC` factors.
- Single-value operators supply a non-blank `value`; `IN`/`NOT_IN` supply a non-empty `values` list.
- Every supplied value is inside the factor's domain (valid enum token or parseable, in-range number).

**Waivers (`riskWaivers`)**
- No null entries; each waiver lists at least one `waivedTokens` entry.
- Every waived token is present in that path's `requiredTokens`.
- Every `when` condition is valid under the rules above.

**Path conditions (`paths[i].riskConditions`)**
- Each path's condition list is validated with the same rules as every other condition list; the context string names the level and path (e.g. `level BASIC path 0 riskConditions[1]`).
- A path without conditions is always eligible; the validator does not require an unconditional path, so a brand may deliberately gate every route (the risk policy then caps or redirects callers who fit none).

Runtime input is validated separately by `RiskProfileService`: unknown codes, blank codes, and out-of-domain values in `riskSignals` produce HTTP 400 `INVALID_REQUEST`; invalid provider output is logged and ignored.

### 15.13 Tests

| Test class | Coverage |
|---|---|
| `risk/RiskEvaluationEngineTest` (20) | All operators, enumerated numeric/string comparison, absent-factor fail-closed behaviour, malformed conditions, path eligibility, waiver resolution and effective required tokens. |
| `risk/RiskPolicyEngineTest` (17) | Unchanged eligible levels, CAP walk-down/skip/floor rules, path conditions making a level ineligible, REDIRECT blocking, missing policy, null profile fail-closed, default action, downgrade not blocked. |
| `risk/RiskProfileServiceTest` (12) | Request → provider → default precedence, enum canonicalisation, invalid/unknown/out-of-range input rejection, provider failure and invalid-provider-output resilience, request-only profile extraction. |
| `RiskPolicyIntegrationTest` (18) | End-to-end `RISK_DEMO` flows: risk-factor catalog endpoints, capping (strong trust + untrusted device, risky caller), request-signal precedence, waiver completion, full `ELEVATED` flow, 403 escalation denial, 400 invalid inputs, status `riskProfile`, redirect policy, identification-only gating, and transfer fail-closed/signalled cases. |
| `RiskPathPolicyIntegrationTest` (7) | `PATH_RISK` path selection (trusted → light path, risky/default → PIN path), cap when no path is eligible, terminal failure when no level is eligible, 403 on escalation to an ineligible path, and fallback switching skipping an ineligible path. |
| `RiskDisambiguationIntegrationTest` (3) | Request signals survive multi-round disambiguation (including on the disambiguation prompt) and unlock `ELEVATED`; without device trust the resolved session is capped to `STANDARD`. |
| `RiskStubDisabledIntegrationTest` (1) | With `ivr.risk.stub-enabled=false` and no provider, defaults fail closed (`TRUST_ID=RED`, `ANI_MATCH` absent) and the caller is capped. |
| `service/BrandServiceValidationTest` (26 total, risk cases added) | Built-in requirement acceptance, unknown factor, out-of-domain enum, numeric operator on enum, numeric range, custom factor declaration/collision/missing type/default validation, waiver subset, path-condition validation, and level-determination risk conditions. |

---

> ⚠️ **Security Note — Token Values**
> - Never log raw token values (PINs, OTPs, SSN digits). Log only `tokenType` and validation outcome.
> - Raw token values are never persisted to the database — `collected_tokens` column is always stored as `null`. Values exist in memory only for the duration of a single request.
> - Use HTTPS in production; token values are submitted via the API.

## 16. Policy Studio

### Navigation and workflow guidance

The React workspace preserves the brand and request ID across configuration steps. Existing hash links to policy settings remain valid. Request links can also carry a discussion thread and the originating queue filters. Switching brands opens the destination overview and clears the previous request context. Recent editor links are scoped to the signed-in member and cleared on sign-out.

`GET /api/policy-studio/requests` and `GET /api/policy-studio/brands/{brand}?request={id}` return shared action and next-step information, including `liveVersion`, `outdated`, `nextRole`, `nextActor`, `attentionReason` and an optional `blockingThread` or `pendingReaders`. The queue reads the live baseline once per brand without evaluating scenarios. Detail and decision endpoints evaluate policy, acceptance scenarios and conflicts. The server continues to enforce authorization and approval checks independently of navigation.

Discussion events can include their thread identifier for direct links from activity and notifications. Older events open the request's discussion list. `POST /api/staff/seen/{id}?only=true` marks an individual notification read. The default operation still marks notifications through that event.

Review derives its caller-behavior comparison from the selected policy snapshots. It matches verification paths by their stored IDs and uses path position for legacy paths without IDs. Scenario expectation changes have a separate comparison. Version history uses the release request ID to distinguish local installation from confirmed runtime availability. Checking runtime status refreshes confirmation evidence without publishing a new version.

### 16.1 Decision evaluation and traceability

`LevelSelectionRule` accepts an optional business `requirementId` and a list of
`alternatives`. Each `ConditionGroup` contains customer `conditions` and
`riskConditions`. Every predicate in a group must match. A rule matches if its original
group or any alternative matches. The first matching rule wins. Rules with alternatives
must have at least one predicate in each group, including the original. A rule without
predicates or alternatives matches everyone. Studio flags such a rule before later rules.

Stable `ruleId`, `pathId` and `waiverId` fields are optional, unique within a brand across
all three types and independent of labels and order. A changed reference can fail a test
even when the achieved level stays the same. Requirement IDs can be shared across cases.

`PolicyScenarioRunner` starts with one matched party. Inputs include active status,
primary number match, attributes, risk signals, requested level, customer preferences
and synthetic failure counts (0–100 per token type). It reuses level selection, signal
normalization, risk evaluation, path selection, waiver and slot logic. Identification-only
and IVR-supplied targets are supported. The runner simulates prompt success, retries
and fallback in memory. It makes no provider calls and writes no IVR session. Use the
authentication API to test real verification, disambiguation, transfers and escalation.

Each scenario has a unique ID, title, optional requirement ID and independent expected
outcome. The equality check covers selected level, effective target, ordered prompts,
achieved level, status, rule ID, final path ID and waiver IDs. A blocked selection can
have a null effective target. Results include resolved signals, their sources, selection
reason, unmet requirements and final path description. Synthetic inputs are persisted.
Never use sensitive data or token values in scenarios or notes.

### 16.2 Staff and policy API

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

### 16.3 Identity, requests and decisions

`studio_user` stores normalized email, salted PBKDF2-HMAC-SHA256 password hash,
department, requested or granted brands, role, registration status and delegation.
Verification is optional through Spring Mail. Setup is limited to the first account
using a configured key or direct loopback when no key is set. Session identity and
account generation are rechecked on every staff request. Account changes invalidate
prior sessions. Business scope is assigned brands plus newly created brands.
Developers and administrators operate across brands. Only administrators assign
staff roles or modify transfer policies. A delegated developer can review pending
business registrations. No client-supplied reviewer name is trusted.

`studio_request` contains a JSON proposal per request. An optimistic revision guards
updates. A content revision references the last saved policy and scenario snapshot.
Each transaction appends an attributed `studio_event` and creates `studio_notice`
rows for eligible recipients on workflow actions. `studio_seen` holds personal
comparison points. Requests retain rejected, withdrawn and reopened events.
Snapshots are append-only through the service. Protect database access and backups
separately. Mentions use work email within a brand discussion. Never use customer
credentials or sensitive data in notes.

| Transition | Authorization and effect |
|---|---|
| DRAFT or CHANGES_REQUESTED → SUBMITTED | Business owner submits a validated policy and passing scenarios, recording business agreement |
| SUBMITTED → IN_REVIEW | Technical reviewer claims the request |
| IN_REVIEW → BUSINESS_REVIEW | Reviewer proposes changes. Technical authors also submit directly here |
| BUSINESS_REVIEW → VALIDATION | Independent business user or administrator accepts the content revision |
| IN_REVIEW or VALIDATION → APPROVED | Technical sign-off requires a different person from the business signer and the last policy editor |
| APPROVED → ACTIVATING → LIVE or VERIFYING | Technical operator checks approvals, account access, environment, scenarios, validators, lookup bindings and unresolved discussions |
| FAILED → ACTIVATING | Retry after investigating the runtime state |
| VERIFYING → LIVE | Technical reviewer confirms the configured readers |

RETURN requests author changes. REVISE requests technical changes. A policy or
scenario save invalidates prior approvals. Opening a blocking discussion after approval
requires fresh technical approval. Stale baselines require an explicit owner rebase
and another review. Rebase retains the proposal for manual reconciliation. The editor
compares saved revisions and reruns the current and published scenarios. Regressions
against replaced expectations are advisory. Current expectations must pass.

### 16.4 Persistence and publication

`policy_workspace` retains published versions, legacy drafts and release activity.
A new request can start from a legacy draft or a published version. The publisher
persists an intent before atomic replacement of the brand file, updates the registry
and records the request ID on the version. Interrupted publications are reconciled
against the registry and version history. Back up the database and brand files together.

### 16.5 Runtime confirmation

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

New and transferred sessions store their starting `BrandAuthConfig` in
`ivr_session.policy_snapshot`. `BrandRulesRegistry.forSession` uses this snapshot for
subsequent authentication and validation. Older rows without a snapshot use the
current registry. The startup migration adds the nullable column and workspace table.

## Contributor reference for Studio and runtime decisions

See the [architecture map](docs/ARCHITECTURE.md), [worked caller example](docs/AUTHENTICATION_FLOW.md) and [review flow](docs/POLICY_WORKFLOW.md). The refactor retains the endpoint paths, action strings, JSON property names and SQLite tables.

### Request contract and command sequence

`PolicyStudioController` delegates to `Workflow`. The baseline workspace and release versions remain in `PolicyWorkspaceService`. Its separate `change` method is retained for workspace compatibility tests. Current Studio requests enter `Workflow.start` or `Workflow.change`.

`RequestStatus` and `ReviewAction` serialize with their original uppercase names. `RequestRow` and `ReviewResponse.Detail` flatten `NextStep` using Jackson. Details also flatten `PolicyWorkspaceService.Review`. The nested `request` is a Proposal. The envelope holds actions, blocked, outdated, liveVersion, nextRole, nextActor and attentionReason. A blocking discussion can add blockingThread. VERIFYING can add pendingReaders. The plain brand preview omits request-specific fields. A future state unfamiliar to the UI disables editing and decision actions. Older documents missing optional lists use their initialized defaults.

`ReviewEligibilityPolicy.decide` computes actions and next responsibility for the queue, detail and commands. `ChangeRequestMapper` attaches evidence such as missing readers. Workflow validates the request revision and baseline before a transition. `ReviewReadinessService` evaluates the draft, required and backup token support, scenario expectations and blocking discussions. Eligibility does not guarantee readiness.

| From | Action and actor | Result |
|---|---|---|
| DRAFT or CHANGES_REQUESTED | Owner submits | SUBMITTED for a business author, BUSINESS_REVIEW for a technical author |
| SUBMITTED | Eligible developer claims | IN_REVIEW with assignee |
| IN_REVIEW | Independent reviewer approves unchanged business submission | APPROVED |
| IN_REVIEW | Developer saves edits then proposes | Both previous sign-offs cleared on save, then BUSINESS_REVIEW |
| BUSINESS_REVIEW | Eligible business member or admin accepts | VALIDATION |
| VALIDATION | Technical reviewer other than business signer or editor approves | APPROVED |
| SUBMITTED, IN_REVIEW or VALIDATION | Eligible reviewer returns with reason | CHANGES_REQUESTED |
| APPROVED or FAILED | Unresolved blocking discussion added | VALIDATION with technical approval cleared |
| APPROVED or FAILED | Eligible operator publishes | ACTIVATING followed by LIVE, VERIFYING or FAILED |
| VERIFYING | Technical member confirms all configured receipts | LIVE without reinstalling |
| REJECTED or WITHDRAWN | Owner reopens | DRAFT |

`WorkflowTransitionPolicy` applies ordinary review decisions. `ProposalStore.record` uses the previous revision for conditional updates and journals the change. `ReviewDiscussion` handles replies and blockers. `PolicyActivationService` records activation intent before installation, checks file and registry agreement, then records the outcome. Reading an interrupted ACTIVATING request reconciles it against the installed request ID, policy and reader evidence. The single publisher and session snapshot constraints above still apply.

### Validation and policy editing

`BrandService` coordinates the registry and exposes the original validation API. `BrandConfigRepository` performs file operations and `BrandImportService` handles JSON conversion. `BrandConfigValidator` preserves first-error order across brand ID, paths and levels, level selection, risk policy and policy IDs. `LevelRuleValidator`, `LevelSelectionValidator`, `RiskPolicyValidator` and `RiskConditionValidator` own those detailed constraints. `ValidationResult.section` is internal and excluded from JSON.

`PreferenceFilter.capDerivedLevel` and `promptForSlot` are shared by runtime and preview. Escalation, live retries, session storage, provider resolution and synthetic failures retain separate responsibilities. `AuthPolicyApplier` resolves the profile at party resolution and `AuthEngine` evaluates progress under the session policy.

The console stores shared types and pure edits under `src/main/ui/src/domain`. `useWorkspace` serializes requests. A SAVE acknowledges only its submitted snapshot. Later edits stay pending. The draft history is local and bounded. The checklist derives step status and recommendations. URL handling and dashboard refresh are separate hooks in `app`. `services/api/staff.ts` handles Studio transport.

The [shared examples](src/test/resources/review-examples.json) connect Java eligibility tests with UI queue tests. [WorkflowDecisionTest](src/test/java/com/yourco/ivr/studio/WorkflowDecisionTest.java) covers isolated state transitions and [CollaborationIntegrationTest](src/test/java/com/yourco/ivr/CollaborationIntegrationTest.java) covers the HTTP journey.
