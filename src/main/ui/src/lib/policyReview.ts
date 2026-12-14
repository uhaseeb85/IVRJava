import { knownStatus, type Action } from '../domain/workflow/actions.ts'
import { staffFetch, type NextStep, type Proposal, type Revision } from './staff.ts'
import type { BrandConfig, Group, LevelDeterminationRule } from '../domain/policy/types'
import {
  asConditionGroup,
  type RiskCondition,
  type RiskConditionGroup,
  type RiskConditionSpec,
  type RiskFactorDefinition,
} from './api.ts'

export interface PolicyOutcome {
  selectedLevel: string
  effectiveTarget: string | null
  achievedLevel: string
  status: string
  prompts: string[]
  ruleId: string | null
  pathId: string | null
  waiverIds: string[]
}

export interface Scenario {
  id: string
  title: string
  requirementId: string
  signals: Record<string, string>
  expected?: PolicyOutcome | null
  active?: boolean
  primaryAni?: boolean
  attributes?: Record<string, string>
  requestedLevel?: string
  preferences?: { blockedTokens?: string[]; maxAllowedLevel?: string | null }
  failures?: Record<string, number>
}
export interface Result {
  scenario: Scenario
  actual: PolicyOutcome | null
  resolvedSignals: { values: Record<string, string>; sources: Record<string, string> } | null
  selectionReason: string | null
  pathDescription: string | null
  unmetRequirements: string[]
  passed: boolean
  error: string | null
}

export interface Document {
  policy: BrandConfig
  scenarios: Scenario[]
}
export interface Version extends Document {
  number: number
  date: string | null
  requestId?: string
}
export interface Review extends NextStep {
  request?: Proposal
  regression?: Result[]
  pendingReaders?: string[]
  formatOnly?: string[]
  lastSeen?: number | null
  history?: Revision[]
  participants?: string[]
  reviewers?: string[]
  environment?: string
  workspace: {
    revision: number
    stage: 'PUBLISHED' | 'DRAFT' | 'IN_REVIEW' | 'APPROVED'
    draft?: BrandConfig | null
    scenarios: Scenario[]
    versions: Version[]
    events: { action: string; date: string; reviewer?: string; version: number; note?: string }[]
    outdated: boolean
  }
  tokens: Record<string, string>
  levels: string[]
  factors: RiskFactorDefinition[]
  issues: string[]
  published: Result[]
  proposed: Result[]
}
export type { Action }
export async function studioRequest(
  brand: string,
  action?: Action,
  body?: object,
  request = '',
): Promise<Review> {
  const url = '/api/policy-studio/brands/' + encodeURIComponent(brand)
  const response = await staffFetch(
    (action ? url + '/' + action : url) + (request ? '?request=' + encodeURIComponent(request) : ''),
    {
      cache: 'no-store',
      method: action ? 'POST' : 'GET',
      headers: { 'Content-Type': 'application/json' },
      body: body ? JSON.stringify(body) : undefined,
    },
  )
  const data = await response.json().catch(() => null)
  if (!response.ok || !data?.workspace)
    throw new Error(data?.message || 'Could not load the policy. Check the service and try again.')
  if (data.request && !knownStatus(data.request.status)) data.actions = []
  return data
}

export const operatorLabels: Record<RiskCondition['operator'], string> = {
  EQUALS: 'is',
  NOT_EQUALS: 'is not',
  IN: 'is one of',
  NOT_IN: 'excludes',
  GREATER_THAN: 'is above',
  GREATER_OR_EQUAL: 'is at least',
  LESS_THAN: 'is below',
  LESS_OR_EQUAL: 'is at most',
}
const acronyms: Record<string, string> = {
  TRUST_ID: 'Trust ID',
  ANI_MATCH: 'ANI match',
  SLX_SCORE: 'SLX score',
}
export const label = (value?: string | null) =>
  value
    ? acronyms[value] ||
      value
        .toLowerCase()
        .replaceAll('_', ' ')
        .replace(/^./, (c) => c.toUpperCase())
    : 'None'
export const partyLabels: Record<string, string> = {
  PARTY_ACTIVE: 'Account is active',
  PRIMARY_ANI: 'Number is primary',
  ANI_MATCHED: 'Number matches a customer',
  PARTY_ATTRIBUTE: 'Customer attribute',
}
export function describeGroup(group: Group) {
  const party = (group.conditions || []).map((condition) =>
    condition.type === 'PARTY_ATTRIBUTE'
      ? `${condition.key || 'Attribute'} is ${condition.value || '…'}`
      : partyLabels[condition.type],
  )
  const risk = asConditionGroup(group.riskConditions)
    ? [describeRiskGroup(asConditionGroup(group.riskConditions)!)]
    : []
  return [...party, ...risk].join(' and ') || 'All customers'
}

/** Renders a nested risk group, e.g. `(Trust ID is GREEN and SLX score is at least 3) or ANI match is MATCH`. */
export function describeRiskGroup(group: RiskConditionGroup): string {
  const leaves = (group.conditions ?? []).map(
    (c) => `${label(c.factor)} ${operatorLabels[c.operator]} ${c.values?.join(', ') || c.value || '…'}`,
  )
  const nested = (group.groups ?? []).map(describeRiskGroup)
  const parts = [...leaves, ...nested].filter(Boolean)
  if (parts.length === 0) return 'no conditions'
  const joiner = (group.match ?? 'ALL') === 'ANY' ? ' or ' : ' and '
  return parts.length === 1 ? parts[0] : `(${parts.join(joiner)})`
}

/** Renders either wire shape (group object or legacy array). */
export function describeRisk(value?: RiskConditionSpec | null): string {
  const group = asConditionGroup(value)
  return group ? describeRiskGroup(group) : 'No conditions'
}
export function describeRule(rule: LevelDeterminationRule) {
  return [rule, ...(rule.alternatives || [])].map(describeGroup).join(' OR ') + ' → ' + label(rule.level)
}
export function sourceDocument(review: Review): Document {
  const w = review.workspace
  const policy = w.draft ?? w.versions.at(-1)!.policy
  return { policy: { ...policy, levelRules: policy.levelRules ?? {} }, scenarios: w.scenarios }
}

export const makeId = () => crypto.randomUUID()
export function outcomeChanged(review: Review, i: number) {
  const a = review.published[i],
    b = review.proposed[i]
  return (
    !!a &&
    !!b &&
    (JSON.stringify(a.actual) !== JSON.stringify(b.actual) ||
      a.error !== b.error ||
      JSON.stringify(a.unmetRequirements) !== JSON.stringify(b.unmetRequirements) ||
      a.selectionReason !== b.selectionReason ||
      JSON.stringify(a.resolvedSignals) !== JSON.stringify(b.resolvedSignals))
  )
}
export function timeLabel(date: string | null) {
  return date
    ? new Date(date).toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' })
    : 'Initial configuration'
}

/** Prefill inputs from the first group. The author supplies the expected outcome. */
export function exampleForRule(rule: LevelDeterminationRule): Scenario {
  const signals: Record<string, string> = {}
  const attributes: Record<string, string> = {}
  for (const c of rule.conditions || []) {
    if (c.type === 'PARTY_ATTRIBUTE' && c.key && c.value) attributes[c.key] = c.value
  }
  for (const c of rule.riskConditions || []) {
    if (c.operator === 'IN' && c.values?.length) signals[c.factor] = c.values[0]
    if (c.value && ['EQUALS', 'GREATER_OR_EQUAL', 'LESS_OR_EQUAL'].includes(c.operator))
      signals[c.factor] = c.value
  }
  return {
    id: makeId(),
    title: rule.description || 'New scenario',
    requirementId: rule.requirementId || '',
    active: true,
    primaryAni: true,
    signals,
    attributes,
  }
}

/** Each suggestion needs its own expected result from the author. */
export function suggestedCases(doc: Document) {
  const { policy, scenarios } = doc
  const names = new Set(scenarios.map((s) => s.title))
  const suggestions: Scenario[] = []
  const suggest = (title: string, fields: Partial<Scenario>) => {
    if (names.has(title)) return
    names.add(title)
    suggestions.push({
      active: true,
      primaryAni: true,
      signals: {},
      requirementId: '',
      ...fields,
      id: makeId(),
      title,
    })
  }
  for (const [i, r] of (policy.levelDetermination?.rules || []).entries()) {
    const example = exampleForRule(r)
    const title = r.description || 'Rule ' + (i + 1)
    suggest(title, example)
    if (r.riskConditions?.length) suggest(title + ' · missing signals', { ...example, signals: {} })
  }
  const first = Object.keys(policy.levelRules || {})[0]
  suggest('Inactive customer', {
    active: false,
    requestedLevel: policy.levelDetermination ? undefined : first,
  })
  for (const [level, rule] of Object.entries(policy.levelRules || {})) {
    if (!policy.levelDetermination) suggest(label(level) + ' · matched caller', { requestedLevel: level })
    const token = rule.paths[0]?.requiredTokens[0]
    if (token)
      suggest(label(level) + ' · exhaust ' + label(token) + ' attempts', {
        requestedLevel: policy.levelDetermination ? undefined : level,
        failures: { [token]: rule.tokenRetryLimits?.[token] || rule.maxRetriesPerToken },
      })
  }
  return suggestions
}
