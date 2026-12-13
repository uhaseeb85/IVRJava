import type { Dispatch, SetStateAction } from 'react'
import {
  Phone, PhoneCall, ShieldCheck, Sparkles, ChevronDown, ChevronUp, Loader2, ShieldAlert,
} from 'lucide-react'
import { cn } from '../../lib/utils'
import { inputCls } from '../../lib/styles'
import { SAMPLE_CALLERS, levelsForBrand } from '../../lib/ivrMeta'
import type { BrandSummary, RiskFactorDefinition } from '../../lib/api'

// Placeholder for a numeric factor: its default (if any) plus the allowed range,
// so the user can see what the backend will fall back to.
function numericPlaceholder(f: RiskFactorDefinition): string {
  const range = f.minValue != null && f.maxValue != null ? `${f.minValue}…${f.maxValue}` : null
  if (f.defaultValue != null && f.defaultValue !== '') {
    return range ? `${f.defaultValue} (${range})` : f.defaultValue
  }
  return range ?? 'value'
}

// Stage 1 — "Who's calling?": brand picker, caller number, and the advanced
// transfer toggle. For brands with levelDetermination rules the required auth
// level is derived by the backend from call conditions, just like a real IVR
// flow. Legacy brands without those rules require an explicit level, so the
// caller picks one here (defaulting to the brand's lowest level).
//
// The optional risk-signal controls live under Advanced: they are discoverable
// when needed but never clutter the primary flow, and blank values are simply
// omitted from the request so the backend's provider/default applies.
export default function CallSetupCard({
  brands, form, setForm, idOnly, brandLevels, needsTargetLevel, targetLevel, canPlaceCall, loading,
  showAdvanced, setShowAdvanced, riskFactors, riskSignals, setRiskSignals, onPlaceCall,
}: {
  brands: BrandSummary[]
  form: Record<string, string>
  setForm: Dispatch<SetStateAction<Record<string, string>>>
  idOnly: boolean
  brandLevels: string[]
  needsTargetLevel: boolean
  targetLevel: string
  canPlaceCall: boolean
  loading: boolean
  showAdvanced: boolean
  setShowAdvanced: Dispatch<SetStateAction<boolean>>
  riskFactors: RiskFactorDefinition[]
  riskSignals: Record<string, string>
  setRiskSignals: Dispatch<SetStateAction<Record<string, string>>>
  onPlaceCall: () => void
}) {
  const suppliedRiskCount = Object.values(riskSignals).filter(v => v != null && String(v).trim() !== '').length

  return (
    <div className="bg-white dark:bg-slate-800 rounded-2xl border border-slate-200 dark:border-slate-700 shadow-sm p-6 space-y-6">
      <div className="flex items-center gap-3">
        <div className="w-10 h-10 rounded-xl bg-indigo-50 dark:bg-indigo-900/50 flex items-center justify-center">
          <Phone size={18} className="text-indigo-600 dark:text-indigo-400" />
        </div>
        <div>
          <h2 className="text-base font-bold text-slate-900 dark:text-slate-100">Start a call</h2>
          <p className="text-sm text-slate-500 dark:text-slate-400">Pick who's calling — the system decides what they need to verify.</p>
        </div>
      </div>

      {/* Brand picker */}
      <div>
        <p className="text-xs font-bold text-slate-500 dark:text-slate-400 uppercase tracking-wider mb-2">1 · Which brand are they calling?</p>
        {brands.length === 0 ? (
          <p className="text-sm text-slate-400 dark:text-slate-500 italic">No brands configured yet — add one on the Brands page first.</p>
        ) : (
          <div className="grid grid-cols-1 sm:grid-cols-3 gap-2.5">
            {brands.map(b => {
              const levels = levelsForBrand(b)
              const selected = form.brandId === b.brandId
              return (
                <button
                  key={b.brandId}
                  onClick={() => setForm(f => ({ ...f, brandId: b.brandId }))}
                  className={cn(
                    'text-left rounded-xl border p-3 transition-all',
                    selected
                      ? 'border-indigo-400 dark:border-indigo-500 bg-indigo-50/60 dark:bg-indigo-900/30 ring-1 ring-indigo-200 dark:ring-indigo-700'
                      : 'border-slate-200 dark:border-slate-600 bg-white dark:bg-slate-700 hover:border-indigo-200 dark:hover:border-indigo-600 hover:bg-slate-50 dark:hover:bg-slate-600'
                  )}
                >
                  <div className="flex items-center gap-1.5">
                    <ShieldCheck size={14} className={selected ? 'text-indigo-600 dark:text-indigo-400' : 'text-slate-400 dark:text-slate-500'} />
                    <span className="text-sm font-bold text-slate-800 dark:text-slate-200 truncate">{b.brandId}</span>
                  </div>
                  <div className="flex flex-wrap gap-1 mt-2">
                    {b.identificationOnly
                      ? <span className="bg-sky-100 dark:bg-sky-900/40 text-sky-600 dark:text-sky-400 rounded px-1.5 py-0.5 text-[10px] font-semibold">ID ONLY</span>
                      : levels.map(l => (
                          <span key={l} className="bg-slate-100 dark:bg-slate-600 text-slate-500 dark:text-slate-300 rounded px-1.5 py-0.5 text-[10px] font-semibold">{l}</span>
                        ))}
                  </div>
                </button>
              )
            })}
          </div>
        )}
      </div>

      {/* How the auth level is decided */}
      {form.brandId && (idOnly ? (
        <div className="rounded-xl border border-sky-200 dark:border-sky-800 bg-sky-50/60 dark:bg-sky-900/20 p-3">
          <p className="text-xs font-bold text-sky-700 dark:text-sky-400 uppercase tracking-wider mb-1">2 · Identification only</p>
          <p className="text-sm text-sky-700 dark:text-sky-300">
            This brand just identifies the caller — no auth level is granted. The call ends once a single party is resolved (access level stays NONE).
          </p>
        </div>
      ) : needsTargetLevel ? (
        <div className="rounded-xl border border-amber-200 dark:border-amber-800/60 bg-amber-50/60 dark:bg-amber-900/20 p-3">
          <p className="text-xs font-bold text-amber-700 dark:text-amber-400 uppercase tracking-wider mb-1">2 · Required auth level</p>
          <p className="text-sm text-slate-600 dark:text-slate-300 mb-2.5">
            This brand has no automatic level rules, so the level must be chosen here. Start at the
            lowest level and escalate during the call to exercise progressive authentication.
          </p>
          <div className="flex items-center gap-2">
            <span className="text-xs font-semibold text-slate-500 dark:text-slate-400">Target level:</span>
            <select
              className={cn(inputCls, 'w-auto py-1.5 text-sm')}
              value={targetLevel}
              onChange={e => setForm(f => ({ ...f, targetLevel: e.target.value }))}
            >
              {brandLevels.map(l => (
                <option key={l} value={l}>{l}</option>
              ))}
            </select>
          </div>
        </div>
      ) : (
        <div className="rounded-xl border border-indigo-100 dark:border-indigo-900/40 bg-indigo-50/50 dark:bg-indigo-900/20 p-3 flex items-start gap-3">
          <Sparkles size={16} className="text-indigo-500 dark:text-indigo-400 shrink-0 mt-0.5" />
          <div>
            <p className="text-xs font-bold text-indigo-700 dark:text-indigo-300 uppercase tracking-wider mb-1">2 · Automatic auth level</p>
            <p className="text-sm text-slate-600 dark:text-slate-300">
              Like a real call, the system derives the required level from the brand's rules and call
              conditions (ANI match, party attributes, preferences). No level choice needed — you'll
              see the outcome in the processing log.
            </p>
          </div>
        </div>
      ))}

      {/* Caller */}
      {form.brandId && (
        <div>
          <p className="text-xs font-bold text-slate-500 uppercase tracking-wider mb-2">3 · Calling from</p>
          <input
            className={inputCls}
            placeholder={SAMPLE_CALLERS[0].ani}
            value={form.callerId || ''}
            onChange={e => setForm(f => ({ ...f, callerId: e.target.value }))}
          />
          <div className="flex flex-wrap items-center gap-1.5 mt-2">
            <span className="text-[11px] text-slate-400">any number works in test mode —</span>
            {SAMPLE_CALLERS.map(c => (
              <button
                key={c.ani}
                onClick={() => setForm(f => ({ ...f, callerId: c.ani }))}
                title={c.label}
                className={cn(
                  'inline-flex items-center gap-1.5 rounded-full border px-2.5 py-0.5 text-[11px] font-medium transition-colors',
                  form.callerId === c.ani
                    ? 'border-indigo-300 dark:border-indigo-500 bg-indigo-50 dark:bg-indigo-900/30 text-indigo-600 dark:text-indigo-400'
                    : 'border-slate-200 dark:border-slate-600 bg-white dark:bg-slate-700 text-slate-500 dark:text-slate-300 hover:border-indigo-300 hover:text-indigo-600'
                )}
              >
                {c.label.split(' (')[0]} · {c.ani}
                {c.hint && (
                  <span className={cn(
                    'rounded-full px-1.5 py-px text-[9px] font-bold uppercase tracking-wide',
                    c.tone === 'trust'
                      ? 'bg-emerald-100 dark:bg-emerald-900/40 text-emerald-700 dark:text-emerald-300'
                      : 'bg-red-100 dark:bg-red-900/40 text-red-700 dark:text-red-300'
                  )}>
                    {c.hint}
                  </span>
                )}
              </button>
            ))}
          </div>
        </div>
      )}

      {/* Advanced: transfer + optional risk signals */}
      {form.brandId && (
        <div className="border-t border-slate-100 dark:border-slate-700 pt-3">
          <button
            onClick={() => setShowAdvanced(v => !v)}
            className="flex items-center gap-1.5 text-xs font-semibold text-slate-500 dark:text-slate-400 hover:text-slate-800 dark:hover:text-slate-200 transition-colors"
          >
            {showAdvanced ? <ChevronUp size={13} /> : <ChevronDown size={13} />}
            Advanced
            {riskFactors.length > 0 && (
              <span className="ml-1 rounded-full bg-sky-100 dark:bg-sky-900/40 text-sky-700 dark:text-sky-300 px-1.5 py-px text-[9px] font-bold uppercase tracking-wide">
                risk signals{suppliedRiskCount > 0 ? ` · ${suppliedRiskCount}` : ''}
              </span>
            )}
          </button>
          {showAdvanced && (
            <div className="space-y-3 mt-2.5">
              <label className="flex items-center gap-2 text-sm text-slate-600 dark:text-slate-300 cursor-pointer">
                <input
                  type="checkbox"
                  checked={form.transfer === 'yes'}
                  onChange={e => setForm(f => ({ ...f, transfer: e.target.checked ? 'yes' : '' }))}
                  className="rounded border-slate-300 text-indigo-600 focus:ring-indigo-500/30"
                />
                Simulate a transfer from a legacy system (caller already verified their account number)
              </label>
              {form.transfer === 'yes' && (
                <div className="flex items-center gap-2">
                  <span className="text-xs font-semibold text-slate-500 dark:text-slate-400">Level the caller needs to reach:</span>
                  <select
                    className={cn(inputCls, 'w-auto py-1.5 text-sm')}
                    value={form.transferLevel || brandLevels[0] || ''}
                    onChange={e => setForm(f => ({ ...f, transferLevel: e.target.value }))}
                  >
                    {brandLevels.map(l => (
                      <option key={l} value={l}>{l}</option>
                    ))}
                  </select>
                </div>
              )}

              {/* Risk signals: brand-specific factors (built-ins + declared). Blank = provider/default. */}
              {riskFactors.length > 0 && (
                <div className="rounded-xl border border-slate-200 dark:border-slate-600 bg-slate-50/70 dark:bg-slate-700/40 p-3 space-y-2.5">
                  <div className="flex items-start justify-between gap-2">
                    <div className="flex items-center gap-1.5 min-w-0">
                      <ShieldAlert size={13} className="text-sky-500 dark:text-sky-400 shrink-0" />
                      <span className="text-[11px] font-bold text-slate-600 dark:text-slate-300 uppercase tracking-wider">Risk signals</span>
                      <span className="text-[10px] text-slate-400 dark:text-slate-500 truncate">
                        optional — blank uses the provider / default
                      </span>
                    </div>
                    {suppliedRiskCount > 0 && (
                      <button
                        onClick={() => setRiskSignals({})}
                        className="shrink-0 text-[10px] font-semibold text-slate-400 hover:text-slate-700 dark:hover:text-slate-200 transition-colors"
                      >
                        Clear
                      </button>
                    )}
                  </div>

                  <div className="grid grid-cols-1 sm:grid-cols-2 gap-x-3 gap-y-2.5">
                    {riskFactors.map(f => {
                      const control = cn(inputCls, 'py-1.5 text-xs')
                      return (
                        <label key={f.code} className="block min-w-0" title={f.description || f.code}>
                          <span className="flex items-baseline gap-1.5 mb-1 min-w-0">
                            <span className="text-[11px] font-semibold text-slate-600 dark:text-slate-300 truncate">
                              {f.label || f.code}
                            </span>
                            <span className="text-[9px] font-mono text-slate-400 dark:text-slate-500 truncate">{f.code}</span>
                          </span>
                          {f.valueType === 'ENUMERATED' ? (
                            <select
                              className={control}
                              value={riskSignals[f.code] ?? ''}
                              onChange={e => setRiskSignals(s => ({ ...s, [f.code]: e.target.value }))}
                            >
                              <option value="">
                                {f.defaultValue ? `(use provider/default: ${f.defaultValue})` : '(use provider/default)'}
                              </option>
                              {(f.allowedValues ?? []).map(v => (
                                <option key={v} value={v}>{v}</option>
                              ))}
                            </select>
                          ) : (
                            <input
                              type="number"
                              step="any"
                              className={control}
                              min={f.minValue ?? undefined}
                              max={f.maxValue ?? undefined}
                              placeholder={numericPlaceholder(f)}
                              value={riskSignals[f.code] ?? ''}
                              onChange={e => setRiskSignals(s => ({ ...s, [f.code]: e.target.value }))}
                            />
                          )}
                        </label>
                      )
                    })}
                  </div>
                </div>
              )}
            </div>
          )}
        </div>
      )}

      {/* Place call */}
      <button
        onClick={onPlaceCall}
        disabled={!canPlaceCall}
        className="w-full rounded-xl bg-indigo-600 px-4 py-3 text-sm font-bold text-white hover:bg-indigo-500 disabled:opacity-50 disabled:cursor-not-allowed transition-colors flex items-center justify-center gap-2 shadow-sm"
      >
        {loading ? <Loader2 size={16} className="animate-spin" /> : <PhoneCall size={16} />}
        Place call
      </button>
    </div>
  )
}
