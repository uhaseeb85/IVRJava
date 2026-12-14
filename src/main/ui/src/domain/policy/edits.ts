import {
  asConditionGroup,
  isEmptyGroup,
  type RiskCondition,
  type RiskConditionGroup,
  type RiskConditionSpec,
  type RiskFactorDefinition,
  type RiskPolicy,
  type RiskWaiver,
} from '../../lib/api.ts'
import type { BrandConfig, LevelRule } from './types'
// Brands gate auth levels and token paths on risk signals. The editor writes the
// same shape the backend validates (RiskPolicyValidator):
//   • brand.risk                      — unmet-requirement action + declared factors
//   • levelRules[L].riskRequirements  — must hold to reach the level
//   • paths[i].riskConditions         — eligibility gate for that path
//   • paths[i].riskWaivers            — compensating controls that skip tokens
// Routing conditions are authored in the studio.

/** Built-in factor codes: always available and never redefinable by a brand. */
export const BUILT_IN_FACTOR_CODES = ['TRUST_ID', 'SLX_SCORE', 'ANI_MATCH'] as const

export const normaliseCode = (code: string) => (code ?? '').trim().toUpperCase()

/** A fresh custom factor with a non-empty, unique code. */
export function freshFactor(existing: RiskFactorDefinition[]): RiskFactorDefinition {
  const used = new Set<string>(BUILT_IN_FACTOR_CODES)
  for (const factor of existing) used.add(normaliseCode(factor.code))
  let n = 1
  while (used.has(`FACTOR_${n}`)) n += 1
  return { code: `FACTOR_${n}`, valueType: 'ENUMERATED' }
}

/** Client-side code problems (blank / duplicate / built-in), or null when fine. */
export function factorCodeIssue(
  factor: RiskFactorDefinition,
  factors: RiskFactorDefinition[],
): string | null {
  const code = normaliseCode(factor.code)
  if (!code) return 'A code is required.'
  if ((BUILT_IN_FACTOR_CODES as readonly string[]).includes(code)) {
    return 'Built-in factor — always available, pick a different code.'
  }
  if (factors.filter((other) => normaliseCode(other.code) === code).length > 1) {
    return 'Duplicate code — every factor needs a unique code.'
  }
  return null
}

/** Drops empty collections so saved JSON stays clean. */
export function normaliseRisk(risk: RiskPolicy): RiskPolicy {
  return {
    ...(risk.onUnmetRequirement ? { onUnmetRequirement: risk.onUnmetRequirement } : {}),
    ...(risk.factors && risk.factors.length > 0 ? { factors: risk.factors } : {}),
  }
}

/**
 * Removes every reference to a deleted custom factor from level requirements,
 * path eligibility gates and waiver conditions. A waiver whose only guard was
 * the deleted factor is dropped rather than silently becoming unconditional.
 */
export function pruneFactorReferences(config: BrandConfig, code: string): BrandConfig {
  const target = normaliseCode(code)
  const isRemoved = (condition?: RiskCondition | null) =>
    !!condition && normaliseCode(condition.factor) === target

  /** Flat decision-rule condition lists keep the legacy array shape. */
  const filterConditions = (conditions?: RiskCondition[] | null): RiskCondition[] | undefined => {
    const next = (conditions ?? []).filter((condition) => !isRemoved(condition))
    return next.length > 0 ? next : undefined
  }

  /** Walks a condition group recursively and drops every reference to the removed factor. */
  const pruneGroup = (
    value?: RiskConditionSpec | null,
  ): RiskConditionGroup | undefined => {
    const group = asConditionGroup(value)
    if (!group) return undefined
    const conditions = (group.conditions ?? []).filter((condition) => !isRemoved(condition))
    const groups = (group.groups ?? [])
      .map((child) => pruneGroup(child))
      .filter(Boolean) as RiskConditionGroup[]
    if (conditions.length === 0 && groups.length === 0) return undefined
    return {
      match: group.match ?? 'ALL',
      ...(conditions.length > 0 ? { conditions } : {}),
      ...(groups.length > 0 ? { groups } : {}),
    }
  }

  const levelRules: Record<string, LevelRule> = {}
  for (const [level, rule] of Object.entries(config.levelRules ?? {})) {
    levelRules[level] = {
      ...rule,
      riskRequirements: pruneGroup(rule.riskRequirements),
      paths: (rule.paths ?? []).map((path) => {
        const riskWaivers: RiskWaiver[] = []
        for (const waiver of path.riskWaivers ?? []) {
          const hadCondition = !isEmptyGroup(waiver.when)
          const when = pruneGroup(waiver.when)
          if (hadCondition && when === undefined) continue
          riskWaivers.push({ ...waiver, when })
        }
        return {
          ...path,
          riskConditions: pruneGroup(path.riskConditions),
          riskWaivers: riskWaivers.length > 0 ? riskWaivers : undefined,
        }
      }),
    }
  }

  const levelDetermination = config.levelDetermination
    ? {
        ...config.levelDetermination,
        rules: (config.levelDetermination.rules ?? []).map((rule) => ({
          ...rule,
          riskConditions: filterConditions(rule.riskConditions),
          alternatives: rule.alternatives?.map((group) => ({
            ...group,
            riskConditions: filterConditions(group.riskConditions),
          })),
        })),
      }
    : config.levelDetermination

  return { ...config, levelRules, levelDetermination }
}
