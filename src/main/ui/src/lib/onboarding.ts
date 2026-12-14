import { staffFetch } from './staff.ts'
import type { AuthPath, BrandConfig, LevelRule } from '../domain/policy/types'
import type { RiskConditionGroup } from './api'
import type { Document, Review } from './policyReview'

export interface DirectoryEntry {
  policy: BrandConfig
  stage: Review['workspace']['stage']
  published: boolean
  revision: number
}

const endpoint = '/api/policy-studio/brands'

export async function directory(): Promise<DirectoryEntry[]> {
  const response = await staffFetch(endpoint, { cache:'no-store' })
  if (!response.ok) throw new Error('Could not load brand workspaces.')
  return response.json()
}

export async function createDraft(doc: Document) {
  const response = await staffFetch(endpoint, {
    method:'POST', headers:{ 'Content-Type':'application/json' }, body:JSON.stringify(doc),
  })
  if (!response.ok) {
    const data = await response.json().catch(() => null)
    throw new Error(data?.message || 'Check the brand ID and policy settings.')
  }
  const data = await response.json()
  return data.request.id as string
}

export function parsePolicyImport(content: string):Document {
  const data=JSON.parse(content)
  const policy=data?.policy??data
  if (typeof policy?.brandId!=='string'||!policy.brandId.trim()
      || (data?.policy && data.scenarios!=null && !Array.isArray(data.scenarios))) {
    throw new Error('Invalid brand policy file.')
  }
  return {policy,scenarios:data?.policy?data.scenarios??[]:[]}
}

export type StartMode = 'automatic' | 'requested' | 'identity'
export type Prompt = AuthPath['requiredTokens'][number]

/** One way a caller can reach a level: an ordered token sequence plus an optional risk gate. */
export interface OnboardingRoute {
  pathId?: string
  description: string
  tokens: Prompt[]
  risk?: RiskConditionGroup | null
}

/** One authentication level, with every route that reaches it. */
export interface OnboardingLevel {
  level: string
  risk?: RiskConditionGroup | null
  routes: OnboardingRoute[]
}

/** The level ladder the onboarding screen edits before a draft exists. */
export interface OnboardingDraft {
  brandId: string
  mode: StartMode
  /** Ordered low → high. Ignored for `identity`. */
  levels: OnboardingLevel[]
  requirementId?: string
}

const freshPathId = () => crypto.randomUUID()

/** Builds the policy + first acceptance scenario from the ladder. */
export function buildDocument(draft: OnboardingDraft): Document {
  const identity = draft.mode === 'identity'
  const usedLevels = identity
    ? []
    : draft.levels
        .map((entry) => ({
          ...entry,
          routes: entry.routes
            .filter((route) => route.tokens.length > 0)
            .map((route) => ({ ...route, pathId: route.pathId ?? freshPathId() })),
        }))
        .filter((entry) => entry.routes.length > 0)

  const levelRules: Record<string, LevelRule> = {}
  for (const entry of usedLevels) {
    levelRules[entry.level] = {
      maxRetriesPerToken: 3,
      lockoutSeconds: 0,
      ...(entry.risk ? { riskRequirements: entry.risk } : {}),
      paths: entry.routes.map((route) => ({
        pathId: route.pathId,
        description: route.description || route.tokens.join(' + '),
        requiredTokens: [...route.tokens],
        backupTokens: null,
        ...(route.risk ? { riskConditions: route.risk } : {}),
      })),
    }
  }

  const primary = usedLevels[0]?.level ?? 'STANDARD'
  const levelDetermination =
    draft.mode === 'automatic'
      ? { defaultLevel: primary, rules: [] }
      : null

  const policy: BrandConfig = {
    brandId: draft.brandId,
    identificationOnly: identity,
    levelDetermination,
    levelRules,
  }

  const scenarios = identity
    ? [scenarioFor('NONE', [], null, draft.requirementId)]
    : usedLevels.map((entry, index) => {
        const route = entry.routes[0]
        return scenarioFor(
          entry.level,
          route.tokens,
          route.pathId ?? null,
          index === 0 ? draft.requirementId : undefined,
          draft.mode === 'requested' ? entry.level : undefined,
        )
      })

  return { policy, scenarios }
}

function scenarioFor(
  level: string,
  tokens: Prompt[],
  pathId: string | null,
  requirementId?: string,
  requestedLevel?: string,
) {
  return {
    id: freshPathId(),
    title:
      level === 'NONE'
        ? 'Identify a matched caller'
        : 'A customer reaches ' + level.toLowerCase().replace(/^./, (c) => c.toUpperCase()),
    requirementId: requirementId ?? '',
    active: true,
    primaryAni: true,
    signals: {},
    ...(requestedLevel ? { requestedLevel } : {}),
    expected: {
      selectedLevel: level,
      effectiveTarget: level,
      achievedLevel: level,
      status: 'AUTHENTICATED',
      ruleId: null,
      pathId,
      waiverIds: [],
      prompts: [...tokens],
    },
  }
}

/**
 * Compatibility helper for callers that only describe one level and one route. The onboarding
 * screen uses {@link buildDocument} directly.
 */
export function initialPolicy(
  brandId: string,
  mode: StartMode,
  level: string,
  prompts: Prompt[],
  requirementId: string,
): Document {
  return buildDocument({
    brandId,
    mode,
    requirementId,
    levels:
      mode === 'identity'
        ? []
        : [
            {
              level,
              routes: [{ description: 'Primary verification', tokens: [...prompts] }],
            },
          ],
  })
}

export function copyPublished(review: Review, brandId: string): Document {
  const source = review.workspace.versions.at(-1)
  if (!source) throw new Error('Choose a brand with a published version.')
  return { policy:{...source.policy,brandId}, scenarios:source.scenarios }
}
