import { movePath as reorderPaths, moveToken, toggleAlternative } from '../domain/policy/paths'
import { cn } from '../lib/utils'
import {
  type RiskConditionGroup,
  type RiskFactorDefinition,
  type RiskPolicy,
  type RiskWaiver,
} from '../lib/api'
import { editorInputCls as inputCls } from '../lib/styles'
import { type BrandConfig, type TokenType, type LevelRule } from '../domain/policy/types'
import { freshFactor, normaliseRisk, pruneFactorReferences } from '../domain/policy/edits'
import { BrandRiskPolicyCard, type RiskPolicyHandlers } from '../features/policy-editor/BrandRiskPolicyCard'
import { LevelRuleCard, type LevelRiskHandlers } from '../features/policy-editor/LevelRuleCard'

const freshRule = (): LevelRule => ({
  paths: [
    { pathId: crypto.randomUUID(), description: '', requiredTokens: [], backupTokens: null },
  ],
  maxRetriesPerToken: 3,
  lockoutSeconds: 0,
})
export default function BrandEditor({
  draft: cfg,
  changeDraft: setCfg,
  section,
}: {
  draft: BrandConfig
  changeDraft: (apply: (current: BrandConfig) => BrandConfig) => void
  section: string
}) {
  const addLevel = (lvl: string) => {
    setCfg((c) => ({ ...c, levelRules: { ...c.levelRules, [lvl]: freshRule() } }))
  }

  const removeLevel = (lvl: string) => {
    setCfg((c) => {
      const next = { ...c.levelRules }
      delete next[lvl]
      return { ...c, levelRules: next }
    })
  }

  const setLevelField = (lvl: string, field: 'maxRetriesPerToken' | 'lockoutSeconds', val: number) => {
    setCfg((c) => ({
      ...c,
      levelRules: { ...c.levelRules, [lvl]: { ...c.levelRules[lvl], [field]: val } },
    }))
  }

  const addPath = (lvl: string) => {
    setCfg((c) => {
      const paths = c.levelRules[lvl].paths
      return {
        ...c,
        levelRules: {
          ...c.levelRules,
          [lvl]: {
            ...c.levelRules[lvl],
            paths: [
              ...paths,
              {
                pathId: crypto.randomUUID(),
                description: '',
                requiredTokens: [],
                backupTokens: null,
              },
            ],
          },
        },
      }
    })
  }

  const removePath = (lvl: string, pi: number) => {
    setCfg((c) => ({
      ...c,
      levelRules: {
        ...c.levelRules,
        [lvl]: {
          ...c.levelRules[lvl],
          paths: c.levelRules[lvl].paths.filter((_, i) => i !== pi),
        },
      },
    }))
  }

  const movePathAt = (lvl: string, pi: number, direction: -1 | 1) => {
    setCfg((c) => ({
      ...c,
      levelRules: {
        ...c.levelRules,
        [lvl]: { ...c.levelRules[lvl], paths: reorderPaths(c.levelRules[lvl].paths, pi, direction) },
      },
    }))
  }

  const setPathDesc = (lvl: string, pi: number, desc: string) => {
    setCfg((c) => {
      const paths = c.levelRules[lvl].paths.map((p, i) => (i === pi ? { ...p, description: desc } : p))
      return { ...c, levelRules: { ...c.levelRules, [lvl]: { ...c.levelRules[lvl], paths } } }
    })
  }

  const toggleToken = (lvl: string, pi: number, tok: TokenType) => {
    setCfg((c) => {
      const paths = c.levelRules[lvl].paths.map((p, i) => {
        if (i !== pi) return p
        const has = p.requiredTokens.includes(tok)
        // New tokens are appended: the author's order is the prompt order the engine uses.
        const requiredTokens = has
          ? p.requiredTokens.filter((t) => t !== tok)
          : [...p.requiredTokens, tok]
        const backupTokens =
          has && p.backupTokens
            ? (() => {
                const bt = { ...p.backupTokens }
                delete bt[tok]
                return Object.keys(bt).length ? bt : null
              })()
            : p.backupTokens
        // Dropping a required token must also drop it from every waiver; a waiver
        // left with no tokens is rejected by the backend, so remove it entirely.
        let riskWaivers = p.riskWaivers
        if (has && riskWaivers) {
          const pruned = riskWaivers
            .map((waiver) => ({ ...waiver, waivedTokens: waiver.waivedTokens.filter((t) => t !== tok) }))
            .filter((waiver) => waiver.waivedTokens.length > 0)
          riskWaivers = pruned.length > 0 ? pruned : undefined
        }
        return { ...p, requiredTokens, backupTokens, riskWaivers }
      })
      return { ...c, levelRules: { ...c.levelRules, [lvl]: { ...c.levelRules[lvl], paths } } }
    })
  }

  const toggleBackup = (lvl: string, pi: number, req: TokenType, alt: TokenType) => {
    setCfg((c) => {
      const paths = c.levelRules[lvl].paths.map((p, i) => {
        if (i !== pi) return p
        return toggleAlternative(p, req, alt)
      })
      return { ...c, levelRules: { ...c.levelRules, [lvl]: { ...c.levelRules[lvl], paths } } }
    })
  }

  /** Moves a token within a path's prompt order. */
  const moveTokenAt = (lvl: string, pi: number, ti: number, direction: -1 | 1) => {
    setCfg((c) => {
      const paths = c.levelRules[lvl].paths.map((p, i) =>
        i === pi ? { ...p, requiredTokens: moveToken(p.requiredTokens, ti, direction) } : p,
      )
      return { ...c, levelRules: { ...c.levelRules, [lvl]: { ...c.levelRules[lvl], paths } } }
    })
  }

  // ── Risk handlers ────────────────────────────────────────────────────────────

  /** Stores (or drops) the brand risk policy, keeping the JSON clean when empty. */
  const withRisk = (config: BrandConfig, risk: RiskPolicy): BrandConfig => {
    const next = normaliseRisk(risk)
    const empty = !next.onUnmetRequirement && !next.factors?.length
    return { ...config, risk: empty ? undefined : next }
  }

  const setRiskAction = (action: 'CAP' | 'REDIRECT_TO_AGENT') => {
    setCfg((c) => withRisk(c, { ...(c.risk ?? {}), onUnmetRequirement: action }))
  }

  const addFactor = () => {
    setCfg((c) => {
      const factors = c.risk?.factors ?? []
      return withRisk(c, { ...(c.risk ?? {}), factors: [...factors, freshFactor(factors)] })
    })
  }

  const updateFactor = (index: number, update: (factor: RiskFactorDefinition) => RiskFactorDefinition) => {
    setCfg((c) => {
      const factors = (c.risk?.factors ?? []).map((factor, i) => (i === index ? update(factor) : factor))
      return withRisk(c, { ...(c.risk ?? {}), factors })
    })
  }

  /** Removes a declared factor and every condition that referenced it. */
  const removeFactor = (index: number) => {
    setCfg((c) => {
      const removed = c.risk?.factors?.[index]?.code
      const factors = (c.risk?.factors ?? []).filter((_, i) => i !== index)
      const next = withRisk(c, { ...(c.risk ?? {}), factors })
      return removed ? pruneFactorReferences(next, removed) : next
    })
  }

  const setLevelRiskRequirements = (lvl: string, conditions: RiskConditionGroup | undefined) => {
    setCfg((c) => ({
      ...c,
      levelRules: { ...c.levelRules, [lvl]: { ...c.levelRules[lvl], riskRequirements: conditions } },
    }))
  }

  const setPathRiskConditions = (
    lvl: string,
    pi: number,
    conditions: RiskConditionGroup | undefined,
  ) => {
    setCfg((c) => {
      const paths = c.levelRules[lvl].paths.map((p, i) =>
        i === pi ? { ...p, riskConditions: conditions } : p,
      )
      return { ...c, levelRules: { ...c.levelRules, [lvl]: { ...c.levelRules[lvl], paths } } }
    })
  }

  const addWaiver = (lvl: string, pi: number) => {
    setCfg((c) => {
      const paths = c.levelRules[lvl].paths.map((p, i) => {
        if (i !== pi) return p
        // Seed with the path's first required token so the new waiver starts valid.
        const waiver: RiskWaiver = {
          waiverId: crypto.randomUUID(),
          waivedTokens: p.requiredTokens.slice(0, 1),
        }
        return { ...p, riskWaivers: [...(p.riskWaivers ?? []), waiver] }
      })
      return { ...c, levelRules: { ...c.levelRules, [lvl]: { ...c.levelRules[lvl], paths } } }
    })
  }

  const updateWaiver = (lvl: string, pi: number, wi: number, patch: Partial<RiskWaiver>) => {
    setCfg((c) => {
      const paths = c.levelRules[lvl].paths.map((p, i) => {
        if (i !== pi) return p
        const riskWaivers = (p.riskWaivers ?? []).map((waiver, index) =>
          index === wi ? { ...waiver, ...patch } : waiver,
        )
        return { ...p, riskWaivers }
      })
      return { ...c, levelRules: { ...c.levelRules, [lvl]: { ...c.levelRules[lvl], paths } } }
    })
  }

  const removeWaiver = (lvl: string, pi: number, wi: number) => {
    setCfg((c) => {
      const paths = c.levelRules[lvl].paths.map((p, i) => {
        if (i !== pi) return p
        const riskWaivers = (p.riskWaivers ?? []).filter((_, index) => index !== wi)
        return { ...p, riskWaivers: riskWaivers.length > 0 ? riskWaivers : undefined }
      })
      return { ...c, levelRules: { ...c.levelRules, [lvl]: { ...c.levelRules[lvl], paths } } }
    })
  }

  const setWaiverConditions = (
    lvl: string,
    pi: number,
    wi: number,
    conditions: RiskConditionGroup | undefined,
  ) => {
    updateWaiver(lvl, pi, wi, { when: conditions })
  }

  const toggleWaivedToken = (lvl: string, pi: number, wi: number, tok: TokenType) => {
    setCfg((c) => {
      const paths = c.levelRules[lvl].paths.map((p, i) => {
        if (i !== pi) return p
        const riskWaivers = (p.riskWaivers ?? []).map((waiver, index) => {
          if (index !== wi) return waiver
          const current = waiver.waivedTokens ?? []
          const has = current.includes(tok)
          return {
            ...waiver,
            waivedTokens: has ? current.filter((t) => t !== tok) : [...current, tok],
          }
        })
        return { ...p, riskWaivers }
      })
      return { ...c, levelRules: { ...c.levelRules, [lvl]: { ...c.levelRules[lvl], paths } } }
    })
  }

  const riskPolicyHandlers: RiskPolicyHandlers = { setRiskAction, addFactor, updateFactor, removeFactor }
  const levelRiskHandlers: LevelRiskHandlers = {
    factors: cfg.risk?.factors ?? [],
    onUnmetAction: cfg.risk?.onUnmetRequirement ?? 'CAP',
    setLevelRiskRequirements,
    setPathRiskConditions,
    addWaiver,
    updateWaiver,
    removeWaiver,
    setWaiverConditions,
    toggleWaivedToken,
  }

  // ── Styles ───────────────────────────────────────────────────────────────────

  const tokenChip = (active: boolean) =>
    cn(
      'inline-flex items-center rounded-lg px-3 py-1.5 text-xs font-bold cursor-pointer transition-colors select-none border',
      active
        ? 'bg-indigo-600 text-white border-indigo-600 shadow-sm'
        : 'bg-white text-slate-500 border-slate-200 hover:border-indigo-300 hover:text-indigo-600',
    )

  if (section === 'signals') return <BrandRiskPolicyCard config={cfg} risk={riskPolicyHandlers} />
  return (
    <LevelRuleCard
      key={section}
      level={section}
      rule={cfg.levelRules[section]}
      inputCls={inputCls}
      tokenChip={tokenChip}
      risk={levelRiskHandlers}
      labels={{
        add: 'Add level',
        remove: 'Remove level',
        lockout: 'Lockout in seconds',
        paths: 'Authentication paths',
      }}
      onAddLevel={addLevel}
      onRemoveLevel={removeLevel}
      setLevelField={setLevelField}
      addPath={addPath}
      removePath={removePath}
      movePath={movePathAt}
      setPathDesc={setPathDesc}
      toggleToken={toggleToken}
      toggleBackup={toggleBackup}
      moveToken={moveTokenAt}
    />
  )
}
