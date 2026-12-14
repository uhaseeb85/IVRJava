import { RiskSignalDefinitions, PathRiskChecks, describeRiskCondition } from '../components/RiskSignals'
import { useState, useEffect } from 'react'
import { cn } from '../lib/utils'
import { linkTo } from '../lib/navigation'
import { ArrowLeft, Route, Save, Settings2, Terminal, GitBranch, Lock, Plus, Trash2 } from 'lucide-react'
import { getBrand, getBrands, saveBrand, type RiskCondition, type RiskSignalDefinition } from '../lib/api'
import { editorInputCls as inputCls } from '../lib/styles'
import { LEVELS, TOKENS } from '../lib/ivrMeta'

type TokenType = (typeof TOKENS)[number]

interface AuthPath {
  pathIndex: number
  description: string
  requiredTokens: TokenType[]
  backupTokens: Record<string, TokenType[]> | null
  riskConditions?: RiskCondition[] | null
}

interface LevelRule {
  paths: AuthPath[]
  maxRetriesPerToken: number
  lockoutSeconds: number
}

interface BrandConfig {
  brandId: string
  _existing?: boolean
  identificationOnly?: boolean
  riskSignals?: RiskSignalDefinition[] | null
  levelRules: Record<string, LevelRule>
}

const LEVEL_COLOR: Record<string, string> = {
  NONE:     'text-emerald-700 bg-emerald-50 border-emerald-200',
  BASIC:    'text-slate-700 bg-slate-100 border-slate-300',
  STANDARD: 'text-blue-700 bg-blue-50 border-blue-200',
  ELEVATED: 'text-violet-700 bg-violet-50 border-violet-200',
  ADMIN:    'text-orange-700 bg-orange-50 border-orange-200',
}

const LEVEL_LEFT: Record<string, string> = {
  NONE:     'border-l-emerald-500',
  BASIC:    'border-l-slate-400',
  STANDARD: 'border-l-blue-500',
  ELEVATED: 'border-l-violet-500',
  ADMIN:    'border-l-orange-500',
}

const freshRule = (): LevelRule => ({
  paths: [{ pathIndex: 0, description: '', requiredTokens: [], backupTokens: null }],
  maxRetriesPerToken: 3,
  lockoutSeconds: 0,
})

// ── Flow visualizer ───────────────────────────────────────────────────────────

function FlowVisualizer({ levelRules }: { levelRules: Record<string, LevelRule> }) {
  const levels = Object.keys(levelRules)
  if (levels.length === 0) {
    return (
      <div className="rounded-xl border border-dashed border-slate-200 dark:border-slate-700 bg-white dark:bg-slate-800 p-14 text-center">
        <GitBranch size={24} className="mx-auto text-slate-300 mb-3" />
        <p className="text-sm font-semibold text-slate-500 dark:text-slate-400">No levels configured</p>
        <p className="text-xs text-slate-500 dark:text-slate-400 mt-1">Add levels in the Rules tab to see the auth flow</p>
      </div>
    )
  }
  return (
    <div className="space-y-5">
      {levels.map(lvl => (
        <div key={lvl} className={cn('bg-white dark:bg-slate-800 rounded-xl border-l-4 border border-slate-200 dark:border-slate-700 shadow-sm p-5', LEVEL_LEFT[lvl] ?? 'border-l-slate-400')}>
          <div className="flex items-center gap-3 mb-5">
            <span className={cn('inline-flex items-center rounded-full border px-2.5 py-1 text-xs font-bold', LEVEL_COLOR[lvl] ?? LEVEL_COLOR.BASIC)}>
              {lvl}
            </span>
            <span className="text-xs text-slate-500 dark:text-slate-400">
              Max {levelRules[lvl].maxRetriesPerToken} retrie{levelRules[lvl].maxRetriesPerToken !== 1 ? 's' : ''} per token
              {levelRules[lvl].lockoutSeconds > 0 && ` · ${levelRules[lvl].lockoutSeconds}s lockout`}
            </span>
          </div>

          <div className="space-y-4">
            {levelRules[lvl].paths.map((path, pi) => (
              <div key={pi} className={cn(
                'rounded-lg border p-4',
                pi === 0 ? 'border-indigo-100 dark:border-indigo-800 bg-indigo-50/40 dark:bg-indigo-900/20' : 'border-slate-100 dark:border-slate-700 bg-slate-50/60 dark:bg-slate-900/60'
              )}>
                <div className="text-[11px] font-bold text-slate-500 dark:text-slate-400 uppercase tracking-wider mb-3">
                  {pi === 0 ? 'Primary Path' : `Fallback Path ${pi}`}
                  {path.description && <span className="font-normal normal-case text-slate-500 dark:text-slate-400 ml-2">— {path.description}</span>}
                </div>
                {!!path.riskConditions?.length && <p className="text-xs font-medium text-slate-600 dark:text-slate-300 mb-3">
                  {path.riskConditions.map(describeRiskCondition).join(' and ')}
                </p>}
                <div className="flex items-start flex-wrap gap-2">
                  {path.requiredTokens.length === 0 ? (
                    <span className="text-xs text-slate-500 dark:text-slate-400 italic">No tokens — add tokens in Rules</span>
                  ) : (
                    <>
                      {path.requiredTokens.map((tok, ti) => (
                        <div key={tok} className="flex items-start gap-2">
                          <div className="bg-white dark:bg-slate-800 rounded-lg border border-slate-200 dark:border-slate-700 shadow-sm px-3 py-2 text-xs font-bold text-slate-700 dark:text-slate-200">
                            <div>{tok}</div>
                            {path.backupTokens?.[tok] && path.backupTokens[tok].length > 0 && (
                              <div className="mt-1.5 flex flex-wrap gap-1">
                                {path.backupTokens[tok].map(b => (
                                  <span key={b} className="text-[9px] bg-amber-50 text-amber-700 border border-amber-200 rounded-md px-1.5 py-0.5 font-semibold">
                                    alt: {b}
                                  </span>
                                ))}
                              </div>
                            )}
                          </div>
                          {ti < path.requiredTokens.length - 1 && (
                            <span className="text-slate-300 text-xl leading-none mt-2 font-light select-none">→</span>
                          )}
                        </div>
                      ))}
                      <span className="text-slate-300 text-xl leading-none mt-2 font-light select-none">→</span>
                      <div className="bg-emerald-50 rounded-lg border border-emerald-200 px-3 py-2 text-xs font-bold text-emerald-700">
                        AUTHENTICATED ✓
                      </div>
                    </>
                  )}
                </div>
              </div>
            ))}
          </div>
        </div>
      ))}
    </div>
  )
}

// ── Level rule editor (shared by the NONE / identification-only branch and the
//    standard auth-level branch — only the labels differ) ──────────────────────

interface LevelRuleCardLabels {
  add: string      // button shown when the level has no rule yet
  remove: string   // button shown when the level has a rule
  lockout: string  // label for the second numeric field
  paths: string    // heading above the path list
}

function LevelRuleCard({
  level, rule, inputCls, tokenChip, labels, signals, setRiskChecks,
  onAddLevel, onRemoveLevel, setLevelField, addPath, removePath, setPathDesc, toggleToken, toggleBackup,
}: {
  level: string
  rule: LevelRule | undefined
  inputCls: string
  tokenChip: (active: boolean) => string
  labels: LevelRuleCardLabels
  signals: RiskSignalDefinition[]
  setRiskChecks: (level: string, pathIndex: number, conditions: RiskCondition[])=>void
  onAddLevel: (lvl: string) => void
  onRemoveLevel: (lvl: string) => void
  setLevelField: (lvl: string, field: 'maxRetriesPerToken' | 'lockoutSeconds', val: number) => void
  addPath: (lvl: string) => void
  removePath: (lvl: string, pi: number) => void
  setPathDesc: (lvl: string, pi: number, desc: string) => void
  toggleToken: (lvl: string, pi: number, tok: TokenType) => void
  toggleBackup: (lvl: string, pi: number, req: TokenType, alt: TokenType) => void
}) {
  return (
    <div className={cn(
      'bg-white dark:bg-slate-800 rounded-xl border border-slate-200 dark:border-slate-700 shadow-sm overflow-hidden',
      rule ? `border-l-4 ${LEVEL_LEFT[level] ?? 'border-l-slate-400'}` : ''
    )}>
      <div className="px-5 py-4 flex items-center justify-between">
        <div className="flex items-center gap-3">
          <span className={cn('inline-flex rounded-full border px-2.5 py-0.5 text-xs font-bold', LEVEL_COLOR[level] ?? LEVEL_COLOR.BASIC)}>
            {level}
          </span>
          {rule && (
            <span className="text-[10px] font-bold text-emerald-600 bg-emerald-50 px-2 py-0.5 rounded-full border border-emerald-200 uppercase tracking-wide">
              active
            </span>
          )}
        </div>
        {rule
          ? <button onClick={() => onRemoveLevel(level)} className="text-xs text-slate-500 dark:text-slate-400 hover:text-red-600 transition-colors font-semibold">{labels.remove}</button>
          : <button onClick={() => onAddLevel(level)} className="text-xs text-indigo-600 dark:text-indigo-300 hover:text-indigo-800 transition-colors font-semibold">{labels.add}</button>
        }
      </div>

      {rule && (
        <div className="border-t border-slate-100 dark:border-slate-700 px-5 pb-5 space-y-5 pt-4">
          {/* Settings row */}
          <div className="grid sm:grid-cols-2 gap-3">
            <div>
              <label className="block text-xs font-semibold text-slate-500 dark:text-slate-400 mb-1.5">Max Retries per Token</label>
              <input
                aria-label={level + ' max retries per token'} type="number" min={1}
                className={inputCls}
                value={rule.maxRetriesPerToken}
                onChange={e => setLevelField(level, 'maxRetriesPerToken', parseInt(e.target.value) || 1)}
              />
            </div>
            <div>
              <label className="block text-xs font-semibold text-slate-500 dark:text-slate-400 mb-1.5">{labels.lockout}</label>
              <input
                aria-label={level + ' ' + labels.lockout} type="number" min={0}
                className={inputCls}
                value={rule.lockoutSeconds}
                onChange={e => setLevelField(level, 'lockoutSeconds', parseInt(e.target.value) || 0)}
              />
            </div>
          </div>

          {/* Paths */}
          <div>
            <div className="flex items-center justify-between mb-3">
              <span className="text-xs font-bold text-slate-600 dark:text-slate-300 uppercase tracking-wider">{labels.paths}</span>
              <button onClick={() => addPath(level)} className="text-xs text-indigo-600 dark:text-indigo-300 hover:text-indigo-800 transition-colors font-semibold flex items-center gap-1">
                <Plus size={11} />Add Path
              </button>
            </div>

            <div className="space-y-3">
              {rule.paths.map((p, pi) => (
                <div key={pi} className={cn(
                  'rounded-xl border p-4 space-y-4',
                  pi === 0 ? 'border-indigo-100 dark:border-indigo-800 bg-indigo-50/30 dark:bg-indigo-900/20' : 'border-slate-100 dark:border-slate-700 bg-slate-50/40 dark:bg-slate-900/60'
                )}>
                  <div className="flex items-center justify-between">
                    <span className="text-xs font-bold text-slate-500 dark:text-slate-400 uppercase tracking-wide">
                      {pi === 0 ? 'Primary Path' : `Fallback ${pi}`}
                    </span>
                    {rule.paths.length > 1 && (
                      <button aria-label="Remove path" onClick={() => removePath(level, pi)}
                        className="text-slate-500 dark:text-slate-400 hover:text-red-600 transition-colors">
                        <Trash2 size={13} />
                      </button>
                    )}
                  </div>

                  <input
                    className={inputCls}
                    aria-label="Path description" placeholder="Description (e.g. Account + PIN)"
                    value={p.description || ''}
                    onChange={e => setPathDesc(level, pi, e.target.value)}
                  />

                  <div>
                    <label className="block text-xs font-semibold text-slate-500 dark:text-slate-400 mb-2">Required Tokens</label>
                    <div className="flex flex-wrap gap-1.5">
                      {TOKENS.map(t => (
                        <button type="button" aria-pressed={p.requiredTokens.includes(t)}
                          key={t}
                          className={tokenChip(p.requiredTokens.includes(t))}
                          onClick={() => toggleToken(level, pi, t)}
                        >
                          {t}
                        </button>
                      ))}
                    </div>
                  </div>

                  <PathRiskChecks signals={signals} conditions={p.riskConditions ?? []}
                    onChange={conditions=>setRiskChecks(level,pi,conditions)} />
                  {p.requiredTokens.map(req => (
                    <div key={req} className="border-t border-slate-100 dark:border-slate-700 pt-3">
                      <label className="block text-xs font-semibold text-slate-500 dark:text-slate-400 mb-2">
                        Backup tokens for <span className="text-slate-700 dark:text-slate-200">{req}</span>
                      </label>
                      <div className="flex flex-wrap gap-x-4 gap-y-2">
                        {TOKENS.filter(t => t !== req).map(t => {
                          const checked = !!(p.backupTokens?.[req]?.includes(t))
                          return (
                            <label key={t} className="flex items-center gap-2 text-xs text-slate-500 dark:text-slate-400 cursor-pointer hover:text-slate-800 select-none">
                              <input
                                type="checkbox"
                                checked={checked}
                                onChange={() => toggleBackup(level, pi, req, t)}
                                className="rounded border-slate-300 text-indigo-600 dark:text-indigo-300 focus:ring-indigo-500"
                              />
                              {t}
                            </label>
                          )
                        })}
                      </div>
                    </div>
                  ))}
                </div>
              ))}
            </div>
          </div>
        </div>
      )}
    </div>
  )
}

// ── Main component ─────────────────────────────────────────────────────────────

export default function BrandEditor({ brandId, onDirty, onCreate }: {
  brandId: string; onDirty: (dirty: boolean) => void; onCreate: (id: string) => void
}) {
  const isNew = !brandId
  const [cfg, setCfg] = useState<BrandConfig>({
    brandId,
    levelRules: {},
  })
  const [saved, setSaved] = useState(cfg)
  const [loadFailed, setLoadFailed] = useState(false)
  const dirty = JSON.stringify(cfg) !== JSON.stringify(saved)
  useEffect(() => { onDirty(dirty) }, [dirty, onDirty])
  const [tab, setTab] = useState<'rules' | 'flow' | 'json'>('rules')
  const [saving, setSaving] = useState(false)
  const [loading, setLoading] = useState(!isNew)
  const [toast, setToast] = useState<{ msg: string; ok: boolean } | null>(null)

  useEffect(() => {
    if (isNew) return
    getBrand<BrandConfig>(brandId)
      .then(c => {
        c._existing = true
        // Brands may legitimately omit levelRules (e.g. identification-only brands
        // with no NONE rule) — the editor always works with a map.
        c.levelRules = c.levelRules ?? {}
        setSaved(c)
        setCfg(c)
      })
      .catch(() => setLoadFailed(true))
      .finally(() => setLoading(false))
  }, [brandId, isNew])

  const showToast = (msg: string, ok: boolean) => {
    setToast({ msg, ok })
    setTimeout(() => setToast(null), 3000)
  }

  // ── State helpers ────────────────────────────────────────────────────────────

  const addLevel = (lvl: string) => {
    setCfg(c => ({ ...c, levelRules: { ...c.levelRules, [lvl]: freshRule() } }))
  }

  const removeLevel = (lvl: string) => {
    setCfg(c => {
      const next = { ...c.levelRules }
      delete next[lvl]
      return { ...c, levelRules: next }
    })
  }

  const setLevelField = (lvl: string, field: 'maxRetriesPerToken' | 'lockoutSeconds', val: number) => {
    setCfg(c => ({
      ...c,
      levelRules: { ...c.levelRules, [lvl]: { ...c.levelRules[lvl], [field]: val } },
    }))
  }

  const addPath = (lvl: string) => {
    setCfg(c => {
      const paths = c.levelRules[lvl].paths
      const newIdx = paths.length
      return {
        ...c,
        levelRules: {
          ...c.levelRules,
          [lvl]: {
            ...c.levelRules[lvl],
            paths: [...paths, { pathIndex: newIdx, description: '', requiredTokens: [], backupTokens: null }],
          },
        },
      }
    })
  }

  const removePath = (lvl: string, pi: number) => {
    setCfg(c => ({
      ...c,
      levelRules: {
        ...c.levelRules,
        [lvl]: {
          ...c.levelRules[lvl],
          paths: c.levelRules[lvl].paths
            .filter((_, i) => i !== pi)
            .map((p, i) => ({ ...p, pathIndex: i })),
        },
      },
    }))
  }

  const setPathDesc = (lvl: string, pi: number, desc: string) => {
    setCfg(c => {
      const paths = c.levelRules[lvl].paths.map((p, i) => i === pi ? { ...p, description: desc } : p)
      return { ...c, levelRules: { ...c.levelRules, [lvl]: { ...c.levelRules[lvl], paths } } }
    })
  }

  const toggleToken = (lvl: string, pi: number, tok: TokenType) => {
    setCfg(c => {
      const paths = c.levelRules[lvl].paths.map((p, i) => {
        if (i !== pi) return p
        const has = p.requiredTokens.includes(tok)
        const requiredTokens = has ? p.requiredTokens.filter(t => t !== tok) : [...p.requiredTokens, tok]
        const backupTokens = has && p.backupTokens
          ? (() => {
              const bt = { ...p.backupTokens }
              delete bt[tok]
              return Object.keys(bt).length ? bt : null
            })()
          : p.backupTokens
        return { ...p, requiredTokens, backupTokens }
      })
      return { ...c, levelRules: { ...c.levelRules, [lvl]: { ...c.levelRules[lvl], paths } } }
    })
  }

  const toggleBackup = (lvl: string, pi: number, req: TokenType, alt: TokenType) => {
    setCfg(c => {
      const paths = c.levelRules[lvl].paths.map((p, i) => {
        if (i !== pi) return p
        const bt: Record<string, TokenType[]> = p.backupTokens ? { ...p.backupTokens } : {}
        const list = bt[req] ? [...bt[req]] : []
        const idx = list.indexOf(alt)
        if (idx >= 0) list.splice(idx, 1); else list.push(alt)
        if (list.length) bt[req] = list; else delete bt[req]
        return { ...p, backupTokens: Object.keys(bt).length ? bt : null }
      })
      return { ...c, levelRules: { ...c.levelRules, [lvl]: { ...c.levelRules[lvl], paths } } }
    })
  }

  const signals=cfg.riskSignals ?? []
  const inUse=(code:string)=>Boolean(code) && Object.values(cfg.levelRules).some(rule=>
    rule.paths.some(path=>path.riskConditions?.some(condition=>condition.signal===code)))

  const setRiskChecks=(level:string,pathIndex:number,riskConditions:RiskCondition[])=>{
    setCfg(current=>{
      const rule=current.levelRules[level]
      const paths=rule.paths.map((path,index)=>index===pathIndex?{...path,riskConditions}:path)
      return {...current,levelRules:{...current.levelRules,[level]:{...rule,paths}}}
    })
  }

  const editSignal=(index:number,patch:Partial<RiskSignalDefinition>)=>{
    setCfg(current=>{
      const old=current.riskSignals?.[index]
      if (!old) return current
      const riskSignals=current.riskSignals!.map((signal,i)=>i===index?{...signal,...patch}:signal)
      if (patch.code===undefined || !old.code || patch.code===old.code) return {...current,riskSignals}
      const levelRules=Object.fromEntries(Object.entries(current.levelRules).map(([level,rule])=>[
        level,{...rule,paths:rule.paths.map(path=>({...path,riskConditions:path.riskConditions?.map(condition=>
          condition.signal===old.code?{...condition,signal:patch.code as string}:condition
        )}))},
      ]))
      return {...current,riskSignals,levelRules}
    })
  }

  const save = async () => {
    if (!cfg.brandId.trim()) { showToast('Brand ID is required', false); return }
    setSaving(true)
    try {
      const riskSignals=signals.map(signal=>signal.type==='ENUM' ? {
        code:signal.code.trim(),type:signal.type,allowedValues:signal.allowedValues?.map(value=>value.trim()).filter(Boolean),
      } : {code:signal.code.trim(),type:signal.type,min:signal.min,max:signal.max})
      const updated = { ...cfg, brandId: cfg.brandId.trim(), riskSignals }
      if (isNew && (await getBrands()).some(item => item.brandId.toUpperCase() === updated.brandId.toUpperCase())) {
        showToast('This brand ID already exists. Open it from Brands to edit it.', false)
        return
      }
      await saveBrand(updated)
      if (isNew) {
        onCreate(updated.brandId)
        return
      }
      setSaved(updated)
      setCfg(updated)
      showToast(`Brand "${cfg.brandId}" saved`, true)
    } catch (error) {
      showToast(error instanceof Error ? error.message : 'Could not save the brand.', false)
    } finally {
      setSaving(false)
    }
  }

  // ── Styles ───────────────────────────────────────────────────────────────────

  const tokenChip = (active: boolean) => cn(
    'inline-flex items-center rounded-lg px-3 py-1.5 text-xs font-bold cursor-pointer transition-colors select-none border',
    active
      ? 'bg-indigo-600 text-white border-indigo-600 shadow-sm'
      : 'bg-white dark:bg-slate-800 text-slate-500 dark:text-slate-400 border-slate-200 dark:border-slate-700 hover:border-indigo-300 hover:text-indigo-600'
  )

  const tabBtn = (t: string) => cn(
    'flex items-center gap-2 px-2.5 sm:px-4 py-2.5 rounded-lg text-sm font-semibold transition-colors',
    tab === t
      ? 'bg-white dark:bg-slate-800 text-slate-900 dark:text-slate-100 shadow-sm border border-slate-200 dark:border-slate-700'
      : 'text-slate-500 dark:text-slate-400 hover:text-slate-700'
  )

  if (loadFailed) return <div className="workspace" role="alert">
    Could not open this brand. <a className="row-action" href={linkTo('brands')}>Return to brands</a>
  </div>

  if (loading) {
    return (
      <div className="flex-1 flex items-center justify-center">
        <div className="text-sm text-slate-500 dark:text-slate-400 animate-pulse">Loading brand config…</div>
      </div>
    )
  }

  return (
    <div className="workspace max-w-5xl relative">
      {/* Toast */}
      {toast && (
        <div role="status" className={cn(
          'fixed bottom-6 right-6 max-w-[85vw] rounded-xl px-5 py-3 text-sm font-semibold shadow-xl z-50 transition-all',
          toast.ok ? 'bg-slate-900 text-white' : 'bg-red-600 text-white'
        )}>
          {toast.msg}
        </div>
      )}

      <header className="page-heading">
        <div className="min-w-0">
          <a href={linkTo('brands')} className="row-action"><ArrowLeft size={15}/>Brands</a>
          <h1 className="break-words">{brandId || 'New brand'}</h1>
        </div>
        <div className="flex items-center gap-4 flex-wrap">
          {dirty ? <span className="text-sm text-amber-700 dark:text-amber-300">Unsaved changes</span> :
            !isNew && <a className="row-action" href={linkTo('path-simulator', brandId)}><Route size={16}/>Simulate paths</a>}
          <button onClick={save} disabled={saving || !dirty} className="primary">
            <Save size={15}/>{saving ? 'Saving…' : 'Save brand'}
          </button>
        </div>
      </header>
      {/* Tabs */}
      <div className="mb-5">
        <div className="flex gap-1 bg-slate-100 dark:bg-slate-900 rounded-xl p-1 w-fit">
          <button onClick={() => setTab('rules')} className={tabBtn('rules')}>
            <Settings2 size={14} />Rules
          </button>
          <button onClick={() => setTab('flow')} className={tabBtn('flow')}>
            <GitBranch size={14} />Flow
          </button>
          <button onClick={() => setTab('json')} className={tabBtn('json')}>
            <Terminal size={14} />JSON
          </button>
        </div>
      </div>

      {/* Content */}
      <div className="min-w-0">
        <div className="space-y-5">

          {/* ── Rules tab ── */}
          {tab === 'rules' && (
            <fieldset disabled={saving} className="min-w-0 space-y-5">
              {/* Brand ID */}
              <div className="bg-white dark:bg-slate-800 rounded-xl border border-slate-200 dark:border-slate-700 shadow-sm p-5 space-y-3">
                <label htmlFor="brand-id" className="text-sm font-bold text-slate-700 dark:text-slate-200">Brand ID</label>
                <input
                  className={inputCls}
                  id="brand-id"
                  value={cfg.brandId}
                  onChange={e => setCfg(c => ({ ...c, brandId: e.target.value }))}
                  placeholder="e.g. BRAND_C"
                  disabled={!!cfg._existing}
                />
                {cfg._existing && (
                  <p className="text-xs text-slate-500 dark:text-slate-400 flex items-center gap-1">
                    <Lock size={10} />Brand ID is locked for existing brands
                  </p>
                )}

                <label className="flex items-start gap-2.5 pt-2 cursor-pointer select-none">
                  <input
                    type="checkbox"
                    checked={!!cfg.identificationOnly}
                    onChange={e => setCfg(c => ({ ...c, identificationOnly: e.target.checked }))}
                    className="mt-0.5 rounded border-slate-300 text-indigo-600 dark:text-indigo-300 focus:ring-indigo-500"
                  />
                  <span className="text-sm">
                    <span className="font-semibold text-slate-700 dark:text-slate-200">Identification only</span>
                    <span className="block text-xs text-slate-500 dark:text-slate-400">
                      No authentication levels — resolve caller to a single party. Optionally collect identity tokens under NONE level rules to confirm identity.
                    </span>
                  </span>
                </label>
              </div>

              <RiskSignalDefinitions signals={signals} inUse={inUse}
                onAdd={()=>setCfg(c=>({...c,riskSignals:[...(c.riskSignals ?? []),{code:'',type:'ENUM'}]}))}
                onEdit={editSignal}
                onRemove={index=>setCfg(c=>({...c,riskSignals:c.riskSignals?.filter((_,i)=>i!==index)}))}/>

              {cfg.identificationOnly ? (
                <>
                <div className="bg-emerald-50 rounded-xl border border-emerald-200 p-4">
                  <p className="text-sm text-emerald-800">
                    <span className="font-semibold">Identification-only mode.</span> Optionally define tokens
                    to collect under <span className="font-semibold">NONE</span> level — these are matched against
                    the resolved party's fields to confirm caller identity. Without rules, the flow finalizes
                    immediately after party resolution.
                  </p>
                </div>

                {/* NONE level editor for identification-only brands */}
                <LevelRuleCard
                  level="NONE"
                  rule={cfg.levelRules['NONE']}
                  inputCls={inputCls}
                  tokenChip={tokenChip}
                  signals={signals}
                  setRiskChecks={setRiskChecks}
                  labels={{
                    add: '+ Add Identity Tokens',
                    remove: 'Remove Rules',
                    lockout: 'Lockout (sec)',
                    paths: 'Identity Paths',
                  }}
                  onAddLevel={addLevel}
                  onRemoveLevel={removeLevel}
                  setLevelField={setLevelField}
                  addPath={addPath}
                  removePath={removePath}
                  setPathDesc={setPathDesc}
                  toggleToken={toggleToken}
                  toggleBackup={toggleBackup}
                />
                </>
              ) : (
              <>
              <div>
                <h2 className="font-semibold">Authentication levels</h2>
                <p className="text-sm text-slate-500 dark:text-slate-400 mt-1">Choose a level, then select tokens in the order callers should provide them. Add fallback paths for other ways to reach the same level.</p>
              </div>
              {LEVELS.map(lvl => (
                <LevelRuleCard
                  key={lvl}
                  level={lvl}
                  rule={cfg.levelRules[lvl]}
                  inputCls={inputCls}
                  tokenChip={tokenChip}
                  signals={signals}
                  setRiskChecks={setRiskChecks}
                  labels={{
                    add: '+ Add level',
                    remove: 'Remove',
                    lockout: 'Redirect to Agent after (sec)',
                    paths: 'Auth Paths',
                  }}
                  onAddLevel={addLevel}
                  onRemoveLevel={removeLevel}
                  setLevelField={setLevelField}
                  addPath={addPath}
                  removePath={removePath}
                  setPathDesc={setPathDesc}
                  toggleToken={toggleToken}
                  toggleBackup={toggleBackup}
                />
              ))}
              </>
              )}
            </fieldset>
          )}

          {/* ── Flow tab ── */}
          {tab === 'flow' && <FlowVisualizer levelRules={cfg.levelRules} />}

          {/* ── JSON tab ── */}
          {tab === 'json' && (
            <div className="bg-white dark:bg-slate-800 rounded-xl border border-slate-200 dark:border-slate-700 shadow-sm p-5">
              <p className="text-xs font-semibold text-slate-500 dark:text-slate-400 mb-3 uppercase tracking-wider">Config Preview (read-only)</p>
              <pre className="bg-slate-900 text-slate-200 rounded-lg p-4 text-xs font-mono overflow-auto max-h-[600px] leading-relaxed">
                {JSON.stringify(cfg, (key, val) => key === '_existing' ? undefined : val, 2)}
              </pre>
            </div>
          )}
        </div>
      </div>
    </div>
  )
}
