import { cn } from '../../lib/utils'
import { Plus, Trash2, ShieldAlert } from 'lucide-react'
import { type RiskFactorDefinition } from '../../lib/api'
import { editorInputCls as inputCls } from '../../lib/styles'
import { type BrandConfig } from '../../domain/policy/types'
import { factorCodeIssue } from '../../domain/policy/edits'

export interface RiskPolicyHandlers {
  setRiskAction: (action: 'CAP' | 'REDIRECT_TO_AGENT') => void
  addFactor: () => void
  updateFactor: (index: number, update: (factor: RiskFactorDefinition) => RiskFactorDefinition) => void
  removeFactor: (index: number) => void
}

/** Editable brand-level risk policy: unmet-requirement action + declared factors. */
export function BrandRiskPolicyCard({ config, risk }: { config: BrandConfig; risk: RiskPolicyHandlers }) {
  const policy = config.risk ?? {}
  const factors = policy.factors ?? []
  const action = policy.onUnmetRequirement ?? 'CAP'
  const routingRules = (config.levelDetermination?.rules ?? []).filter(
    (r) => (r.riskConditions?.length ?? 0) > 0,
  )

  const fieldLabel = 'block text-[10px] font-semibold text-slate-500 uppercase tracking-wide mb-1'

  return (
    <div className="bg-white rounded-xl border border-slate-200 shadow-sm p-5 space-y-5">
      <div className="flex items-start gap-2.5">
        <div className="w-7 h-7 rounded-lg bg-sky-50 flex items-center justify-center shrink-0">
          <ShieldAlert size={14} className="text-sky-600" />
        </div>
        <div className="min-w-0">
          <h2 className="text-sm font-bold text-slate-800">Risk policy</h2>
          <p className="text-[11px] text-slate-400">
            Gate levels and token paths on trust signals. Built-in factors{' '}
            <code className="font-mono">TRUST_ID</code>, <code className="font-mono">SLX_SCORE</code> and{' '}
            <code className="font-mono">ANI_MATCH</code> are always available.
          </p>
        </div>
      </div>

      {/* Reaction when a level's or path's risk requirements are unmet */}
      <div className="flex flex-wrap items-end gap-3 rounded-xl border border-slate-200 bg-slate-50/60 p-3">
        <label>
          <span className={fieldLabel}>When risk requirements are unmet</span>
          <select
            className={cn(inputCls, 'w-auto min-w-[20rem] py-1.5 text-sm')}
            value={action}
            onChange={(e) =>
              risk.setRiskAction(e.target.value === 'REDIRECT_TO_AGENT' ? 'REDIRECT_TO_AGENT' : 'CAP')
            }
          >
            <option value="CAP">CAP — cap to the highest reachable level (default)</option>
            <option value="REDIRECT_TO_AGENT">REDIRECT_TO_AGENT — send the caller to an agent</option>
          </select>
        </label>
        <span className="pb-2 text-[11px] text-slate-400">
          {policy.onUnmetRequirement == null
            ? 'Using the default — nothing is stored until you change it.'
            : 'Stored explicitly in the brand config.'}
        </span>
      </div>

      {/* Declared custom factors */}
      <div>
        <div className="flex items-start justify-between gap-3 mb-2">
          <div>
            <p className="text-[11px] font-bold uppercase tracking-wider text-slate-500">Declared factors</p>
            <p className="text-[11px] text-slate-400">
              Extra signals this brand accepts, usable in every condition below.
            </p>
          </div>
          <button
            onClick={risk.addFactor}
            className="shrink-0 flex items-center gap-1 text-xs font-semibold text-indigo-600 hover:text-indigo-800 transition-colors"
          >
            <Plus size={12} />
            Add factor
          </button>
        </div>

        {factors.length === 0 ? (
          <p className="text-xs text-slate-400 italic">No custom factors — the built-ins cover most rules.</p>
        ) : (
          <div className="space-y-2.5">
            {factors.map((factor, index) => {
              const issue = factorCodeIssue(factor, factors)
              const isNumeric = factor.valueType === 'NUMERIC'
              const allowed = factor.allowedValues ?? []
              return (
                <div
                  key={index}
                  className="rounded-xl border border-slate-200 bg-slate-50/50 p-3 space-y-2.5"
                >
                  <div className="flex flex-wrap items-end gap-2">
                    <label className="flex-1 min-w-[9rem]">
                      <span className={fieldLabel}>Code</span>
                      <input
                        className={cn(inputCls, 'py-1.5 text-xs font-mono')}
                        placeholder="DEVICE_TRUST"
                        value={factor.code ?? ''}
                        onChange={(e) => risk.updateFactor(index, (f) => ({ ...f, code: e.target.value }))}
                      />
                    </label>
                    <label className="flex-1 min-w-[9rem]">
                      <span className={fieldLabel}>Label</span>
                      <input
                        className={cn(inputCls, 'py-1.5 text-xs')}
                        placeholder="Device trust"
                        value={factor.label ?? ''}
                        onChange={(e) =>
                          risk.updateFactor(index, (f) => ({ ...f, label: e.target.value || undefined }))
                        }
                      />
                    </label>
                    <label className="w-36 shrink-0">
                      <span className={fieldLabel}>Type</span>
                      <select
                        className={cn(inputCls, 'py-1.5 text-xs')}
                        value={isNumeric ? 'NUMERIC' : 'ENUMERATED'}
                        onChange={(e) =>
                          risk.updateFactor(index, (f) =>
                            e.target.value === 'NUMERIC'
                              ? {
                                  ...f,
                                  valueType: 'NUMERIC',
                                  allowedValues: undefined,
                                  defaultValue: undefined,
                                }
                              : {
                                  ...f,
                                  valueType: 'ENUMERATED',
                                  minValue: undefined,
                                  maxValue: undefined,
                                  defaultValue: undefined,
                                },
                          )
                        }
                      >
                        <option value="ENUMERATED">ENUMERATED</option>
                        <option value="NUMERIC">NUMERIC</option>
                      </select>
                    </label>
                    <button
                      onClick={() => risk.removeFactor(index)}
                      title="Remove factor"
                      className="mb-1 rounded p-1 text-slate-400 hover:text-red-600 transition-colors shrink-0"
                    >
                      <Trash2 size={13} />
                    </button>
                  </div>

                  <div className="flex flex-wrap items-end gap-2">
                    {isNumeric ? (
                      <>
                        <label className="w-28">
                          <span className={fieldLabel}>Min</span>
                          <input
                            type="number"
                            step="any"
                            className={cn(inputCls, 'py-1.5 text-xs')}
                            placeholder="optional"
                            value={factor.minValue ?? ''}
                            onChange={(e) =>
                              risk.updateFactor(index, (f) => ({
                                ...f,
                                minValue: e.target.value === '' ? undefined : Number(e.target.value),
                              }))
                            }
                          />
                        </label>
                        <label className="w-28">
                          <span className={fieldLabel}>Max</span>
                          <input
                            type="number"
                            step="any"
                            className={cn(inputCls, 'py-1.5 text-xs')}
                            placeholder="optional"
                            value={factor.maxValue ?? ''}
                            onChange={(e) =>
                              risk.updateFactor(index, (f) => ({
                                ...f,
                                maxValue: e.target.value === '' ? undefined : Number(e.target.value),
                              }))
                            }
                          />
                        </label>
                      </>
                    ) : (
                      <label className="flex-1 min-w-[12rem]">
                        <span className={fieldLabel}>
                          Allowed values{' '}
                          <span className="normal-case font-normal text-slate-400">(comma-separated)</span>
                        </span>
                        <input
                          className={cn(inputCls, 'py-1.5 text-xs')}
                          placeholder="LOW, HIGH"
                          value={allowed.join(', ')}
                          onChange={(e) => {
                            const next = e.target.value
                              .split(',')
                              .map((v) => v.trim())
                              .filter((v) => v !== '')
                            risk.updateFactor(index, (f) => {
                              const currentDefault = f.defaultValue
                              const keepDefault =
                                currentDefault != null &&
                                next.some((v) => v.toUpperCase() === currentDefault.toUpperCase())
                              return {
                                ...f,
                                allowedValues: next.length > 0 ? next : undefined,
                                defaultValue: keepDefault ? currentDefault : undefined,
                              }
                            })
                          }}
                        />
                      </label>
                    )}

                    <label className="w-40">
                      <span className={fieldLabel}>Default</span>
                      {!isNumeric && allowed.length > 0 ? (
                        <select
                          className={cn(inputCls, 'py-1.5 text-xs')}
                          value={factor.defaultValue ?? ''}
                          onChange={(e) =>
                            risk.updateFactor(index, (f) => ({
                              ...f,
                              defaultValue: e.target.value || undefined,
                            }))
                          }
                        >
                          <option value="">(none)</option>
                          {allowed.map((value) => (
                            <option key={value} value={value}>
                              {value}
                            </option>
                          ))}
                        </select>
                      ) : (
                        <input
                          type={isNumeric ? 'number' : 'text'}
                          step={isNumeric ? 'any' : undefined}
                          className={cn(inputCls, 'py-1.5 text-xs')}
                          placeholder="(none)"
                          value={factor.defaultValue ?? ''}
                          onChange={(e) =>
                            risk.updateFactor(index, (f) => ({
                              ...f,
                              defaultValue: e.target.value || undefined,
                            }))
                          }
                        />
                      )}
                    </label>
                  </div>

                  {issue && <p className="text-[10px] font-semibold text-red-500">{issue}</p>}
                  {!isNumeric && allowed.length === 0 && (
                    <p className="text-[10px] font-semibold text-amber-600">
                      ENUMERATED factors need at least one allowed value.
                    </p>
                  )}
                  {isNumeric &&
                    factor.minValue != null &&
                    factor.maxValue != null &&
                    factor.minValue > factor.maxValue && (
                      <p className="text-[10px] font-semibold text-red-500">
                        Min must not be greater than max.
                      </p>
                    )}
                </div>
              )
            })}
          </div>
        )}
      </div>

      <p className="border-t border-slate-100 pt-3 text-[10px] text-slate-400">
        Select a level to edit its risk requirements, paths and waivers.
      </p>

      {routingRules.length > 0 && (
        <p className="text-[10px] text-slate-400">
          This brand also uses risk conditions in <code className="font-mono">levelDetermination</code> — edit
          these in Decision rules.
        </p>
      )}
    </div>
  )
}

// ── Level rule editor (shared by the NONE / identification-only branch and the
//    standard auth-level branch — only the labels differ) ──────────────────────
