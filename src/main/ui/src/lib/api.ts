import {staffFetch} from './staff.ts'
// Thin fetch wrappers for the REST API, shared by all UI pages.

// ── Risk factors / conditions (shared by the test console and the brand editor) ──

/** Value domain of a risk factor: a fixed token set, or a decimal within an optional range. */
export type RiskValueType = 'ENUMERATED' | 'NUMERIC'

/** Comparison applied by a risk condition. Ordering operators are numeric-only. */
export type RiskOperator =
  | 'EQUALS'
  | 'NOT_EQUALS'
  | 'IN'
  | 'NOT_IN'
  | 'GREATER_THAN'
  | 'GREATER_OR_EQUAL'
  | 'LESS_THAN'
  | 'LESS_OR_EQUAL'

/**
 * A risk factor the caller can be classified by. `TRUST_ID`, `SLX_SCORE` and `ANI_MATCH` are
 * built in; brands can declare more in `risk.factors` (see {@link RiskPolicy}).
 */
export interface RiskFactorDefinition {
  /** Stable factor code referenced by conditions, e.g. `TRUST_ID`. Case-insensitive. */
  code: string
  /** Human-readable name, e.g. `Trust ID`. */
  label?: string
  valueType: RiskValueType
  /** Allowed tokens for ENUMERATED factors; ignored for numeric ones. */
  allowedValues?: string[] | null
  /** Inclusive lower bound for NUMERIC factors. */
  minValue?: number | null
  /** Inclusive upper bound for NUMERIC factors. */
  maxValue?: number | null
  /** Value used when neither the request nor the provider supplies the factor. */
  defaultValue?: string | null
  description?: string
  /** True for the platform-provided factors. */
  builtIn?: boolean
}

/**
 * A single predicate over a risk factor (level requirement, waiver guard, or routing rule).
 */
export interface RiskCondition {
  factor: string
  operator: RiskOperator
  /** Expected value for single-value operators (EQUALS, NOT_EQUALS, ordering). */
  value?: string | null
  /** Expected values for set operators (IN, NOT_IN). */
  values?: string[] | null
}

/** How the children of a {@link RiskConditionGroup} combine. */
export type ConditionMatch = 'ALL' | 'ANY'

/**
 * A boolean grouping of risk conditions. `ALL` requires every child to hold; `ANY` requires at
 * least one. Groups can be nested, so `(A and B) or C` is expressible.
 *
 * The backend also accepts (and writes) a plain array for a simple `ALL` group, so both shapes
 * are valid on the wire — use `asConditionGroup()` to normalise.
 */
export interface RiskConditionGroup {
  match?: ConditionMatch | null
  conditions?: RiskCondition[] | null
  groups?: RiskConditionGroup[] | null
}

/** A condition field as it may appear on the wire: grouped object or legacy flat array. */
export type RiskConditionSpec = RiskConditionGroup | RiskCondition[]

/** Normalises the legacy array form into a group; null/undefined stays undefined. */
export function asConditionGroup(value?: RiskConditionSpec | null): RiskConditionGroup | undefined {
  if (!value) return undefined
  if (Array.isArray(value)) {
    return value.length > 0 ? { match: 'ALL', conditions: value } : undefined
  }
  const conditions = value.conditions ?? undefined
  const groups = value.groups ?? undefined
  if (!conditions?.length && !groups?.length) return undefined
  return { match: value.match ?? 'ALL', conditions, groups }
}

/** True when a group has neither conditions nor nested groups. */
export function isEmptyGroup(value?: RiskConditionSpec | null): boolean {
  return asConditionGroup(value) === undefined
}

/** A compensating control: while `when` passes, `waivedTokens` are dropped from a path. */
export interface RiskWaiver {
  waiverId?: string
  description?: string
  /** Conditions that must hold for the waiver to apply; empty/absent means always. */
  when?: RiskConditionSpec | null
  waivedTokens: string[]
}

/** Brand-level risk policy: reaction when a level's requirements are unmet, plus custom factors. */
export interface RiskPolicy {
  /** `CAP` (default) downgrades to a reachable level; `REDIRECT_TO_AGENT` sends the caller to an agent. */
  onUnmetRequirement?: 'CAP' | 'REDIRECT_TO_AGENT' | null
  factors?: RiskFactorDefinition[] | null
}

export interface BrandSummary {
  brandId: string
  levelRules?: Record<string, unknown>
  identificationOnly?: boolean
  /** Present when the brand derives the auth level itself; absent/null for legacy brands. */
  levelDetermination?: Record<string, unknown> | null
  /** Optional risk policy (unmet-requirement action + brand-declared factors). */
  risk?: RiskPolicy | null
}

export interface TransferPolicy {
  sourceSystemId: string
  honoredTokens: string[]
  maxHonoredLevel: string
  enabled: boolean
}

export interface LookupService {
  id: string
  supportedTokens: string[]
  status: string
}

export interface LookupBindings {
  bindings: Record<string, { serviceId: string; failClosed: boolean; params?: Record<string, string> }>
  totalBound: number
}

// ── Brands ───────────────────────────────────────────────────────────────────

export async function getBrands(): Promise<BrandSummary[]> {
  const res = await staffFetch('/api/brands')
  if (!res.ok) throw new Error(`Failed to load brands (${res.status})`)
  const data = await res.json()
  return Array.isArray(data) ? data : []
}

export function getBrand<T>(id: string): Promise<T> {
  return staffFetch('/api/brands/' + encodeURIComponent(id)).then(r => {
    if (!r.ok) throw new Error(`Failed to load brand (${r.status})`)
    return r.json()
  })
}

/** Server-side policy validation; mirrors what saving and review enforce. */
export async function validateBrand(
  config: unknown,
): Promise<{ valid: boolean; message?: string | null }> {
  const res = await staffFetch('/api/brands/validate', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(config),
  })
  if (!res.ok) throw new Error(`Could not validate the policy (${res.status})`)
  return res.json()
}

// `_existing` is a frontend-only marker controlling POST (create) vs PUT (update);
// the backend ignores it.
export function saveBrand<T extends { brandId: string; _existing?: boolean }>(cfg: T): Promise<unknown> {
  const isNew = !cfg._existing
  return fetch(isNew ? '/api/brands' : '/api/brands/' + cfg.brandId, {
    method: isNew ? 'POST' : 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(cfg),
  }).then(async r => {
    const data = await r.json()
    if (!r.ok) throw new Error(data.message || 'Save failed')
    return data
  })
}

export function deleteBrand(id: string): Promise<Response> {
  return staffFetch('/api/brands/' + id, { method: 'DELETE' }).then(r => {
    if (!r.ok) throw new Error(`Failed to delete brand (${r.status})`)
    return r
  })
}

/** Clone a brand with a new ID. */
export async function cloneBrand(sourceId: string, newBrandId: string): Promise<unknown> {
  const res = await staffFetch('/api/brands/' + sourceId + '/clone', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ newBrandId }),
  })
  if (!res.ok) { const err = await res.json().catch(() => ({})); throw new Error(err.message || 'Clone failed') }
  return res.json()
}

/** Export a brand config as a downloadable JSON blob. */
export async function exportBrandJson(id: string): Promise<Blob> {
  const res = await staffFetch('/api/brands/' + id + '/export')
  if (!res.ok) throw new Error('Export failed')
  return res.blob()
}

/** Import a brand config from a JSON string. */
export async function importBrandFromJson(jsonContent: string): Promise<unknown> {
  const res = await staffFetch('/api/brands/import', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ jsonContent }),
  })
  if (!res.ok) { const err = await res.json().catch(() => ({})); throw new Error(err.message || 'Import failed') }
  return res.json()
}

// ── Transfer Policies ────────────────────────────────────────────────────────

export async function getTransferPolicies(): Promise<TransferPolicy[]> {
  const res = await staffFetch('/api/transfers')
  if (!res.ok) throw new Error(`Failed to load transfer policies (${res.status})`)
  const data = await res.json()
  return Array.isArray(data) ? data : []
}

export async function saveTransferPolicies(policies: TransferPolicy[]): Promise<TransferPolicy[]> {
  const res = await staffFetch('/api/transfers', {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(policies),
  })
  if (!res.ok) throw new Error('Failed to save transfer policies')
  return res.json()
}

// ── Admin: Sessions ──────────────────────────────────────────────────────────

export interface SessionSummary {
  sessionId: string
  brandId: string
  callerId: string
  currentLevel: string
  targetLevel: string
  status: string
  phase: string
  validatedTokens?: string[] | null
  matchedParty?: Record<string, unknown> | null
  transferredFrom?: string | null
  lockedUntil?: string | null
  /** Risk signals resolved for the session (factor code → value); flat map on auth responses. */
  riskProfile?: Record<string, string> | null
  createdAt: string
  lastActivityAt: string
}

export async function getActiveSessions(): Promise<SessionSummary[]> {
  const res = await staffFetch('/api/admin/sessions')
  if (!res.ok) throw new Error(`Failed to load sessions (${res.status})`)
  const data = await res.json()
  return Array.isArray(data) ? data : []
}

export async function searchSessions(params: { brandId?: string; status?: string; callerId?: string }): Promise<SessionSummary[]> {
  const qs = new URLSearchParams()
  if (params.brandId) qs.set('brandId', params.brandId)
  if (params.status) qs.set('status', params.status)
  if (params.callerId) qs.set('callerId', params.callerId)
  const res = await staffFetch('/api/admin/sessions/search?' + qs.toString())
  if (!res.ok) throw new Error(`Failed to search sessions (${res.status})`)
  const data = await res.json()
  return Array.isArray(data) ? data : []
}

export async function deleteSession(sessionId: string): Promise<void> {
  const res = await staffFetch('/api/admin/sessions/' + sessionId, { method: 'DELETE' })
  if (!res.ok) throw new Error('Failed to delete session')
}

// ── Admin: Lookup Services ───────────────────────────────────────────────────

export async function getLookupServices(): Promise<LookupService[]> {
  const res = await staffFetch('/api/lookup-services')
  if (!res.ok) throw new Error(`Failed to load lookup services (${res.status})`)
  const data = await res.json()
  return Array.isArray(data) ? data : []
}

export async function getLookupBindings(): Promise<LookupBindings> {
  const res = await staffFetch('/api/lookup-services/bindings')
  if (!res.ok) throw new Error(`Failed to load bindings (${res.status})`)
  return res.json()
}

// ── Risk factors ─────────────────────────────────────────────────────────────

/** Built-in risk factors, plus the selected brand's declared factors when `brandId` is given. */
export async function getRiskFactors(brandId?: string): Promise<RiskFactorDefinition[]> {
  const qs = brandId ? `?brandId=${encodeURIComponent(brandId)}` : ''
  const res = await staffFetch('/api/risk-factors' + qs)
  if (!res.ok) throw new Error(`Failed to load risk factors (${res.status})`)
  const data = await res.json()
  return Array.isArray(data) ? data : []
}
