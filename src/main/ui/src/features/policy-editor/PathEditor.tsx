import { cn } from '../../lib/utils'
import { Plus, Trash2, ShieldAlert } from 'lucide-react'
import { TOKENS, promptOrder, tokenLabel } from '../../lib/ivrMeta'
import RiskConditionEditor from '../../components/RiskConditionEditor'
import { type TokenType, type LevelRule } from '../../domain/policy/types'
import type { LevelRiskHandlers } from './LevelRuleCard'

interface PathEditorProps {
  level: string
  rule: LevelRule
  inputCls: string
  tokenChip: (active: boolean) => string
  risk: LevelRiskHandlers
  removePath: (lvl: string, pi: number) => void
  setPathDesc: (lvl: string, pi: number, desc: string) => void
  toggleToken: (lvl: string, pi: number, tok: TokenType) => void
  toggleBackup: (lvl: string, pi: number, req: TokenType, alt: TokenType) => void
  pathIndex: number
}
export function PathEditor({
  level,
  rule,
  inputCls,
  tokenChip,
  risk,
  removePath,
  setPathDesc,
  toggleToken,
  toggleBackup,
  pathIndex: pi,
}: PathEditorProps) {
  const path = rule.paths[pi]
  return (
    <div
      className={cn(
        'rounded-xl border p-4 space-y-4',
        pi === 0 ? 'border-indigo-100 bg-indigo-50/30' : 'border-slate-100 bg-slate-50/40',
      )}
    >
      <div className="flex items-center justify-between gap-2">
        <div className="flex items-baseline gap-2 min-w-0">
          <span className="text-xs font-bold text-slate-500 uppercase tracking-wide shrink-0">
            {pi === 0 ? 'Primary Path' : `Fallback ${pi}`}
          </span>
          {pi === 0 && rule.paths.length > 1 && (
            <span className="text-[10px] font-medium text-slate-400">preferred / lightest route</span>
          )}
        </div>
        {rule.paths.length > 1 && (
          <button
            onClick={() => removePath(level, pi)}
            className="text-slate-400 hover:text-red-600 transition-colors"
          >
            <Trash2 size={13} />
          </button>
        )}
      </div>

      <input
        className={inputCls}
        aria-label={pi === 0 ? 'Primary path description' : 'Fallback path ' + pi + ' description'}
        placeholder="Description (e.g. Account + PIN)"
        value={path.description || ''}
        onChange={(e) => setPathDesc(level, pi, e.target.value)}
      />

      <div>
        <label className="block text-xs font-semibold text-slate-500 mb-2">
          Required tokens in prompt order
        </label>
        <div className="flex flex-wrap gap-1.5">
          {TOKENS.map((t) => (
            <button
              type="button"
              key={t}
              aria-pressed={path.requiredTokens.includes(t)}
              className={tokenChip(path.requiredTokens.includes(t))}
              onClick={() => toggleToken(level, pi, t)}
            >
              {tokenLabel(t)}
            </button>
          ))}
        </div>
      </div>

      {promptOrder(path.requiredTokens).map((req) => (
        <div key={req} className="border-t border-slate-100 pt-3">
          <label className="block text-xs font-semibold text-slate-500 mb-2">
            Backup tokens for <span className="text-slate-700">{tokenLabel(req)}</span>
          </label>
          <div className="flex flex-wrap gap-x-4 gap-y-2">
            {TOKENS.filter((t) => t !== req).map((t) => {
              const checked = !!path.backupTokens?.[req]?.includes(t)
              return (
                <label
                  key={t}
                  className="flex items-center gap-2 text-xs text-slate-500 cursor-pointer hover:text-slate-800 select-none"
                >
                  <input
                    type="checkbox"
                    checked={checked}
                    onChange={() => toggleBackup(level, pi, req, t)}
                    className="rounded border-slate-300 text-indigo-600 focus:ring-indigo-500"
                  />
                  {tokenLabel(t)}
                </label>
              )
            })}
          </div>
        </div>
      ))}

      {/* Path eligibility — every condition must hold, otherwise the next path is tried */}
      <div className="rounded-xl border border-sky-100 bg-sky-50/40 p-3">
        <div className="flex items-center gap-1.5 mb-1">
          <ShieldAlert size={11} className="text-sky-500" />
          <span className="text-[11px] font-bold text-sky-700 uppercase tracking-wider">
            Path eligibility
          </span>
        </div>
        <p className="text-[11px] text-slate-500 mb-2">
          Used only when every condition holds; otherwise the next path is tried. If no path qualifies, the
          level is
          {risk.onUnmetAction === 'REDIRECT_TO_AGENT'
            ? ' redirected to an agent.'
            : ' capped to the highest reachable lower level.'}
        </p>
        <RiskConditionEditor
          conditions={path.riskConditions}
          factors={risk.factors}
          onChange={(next) => risk.setPathRiskConditions(level, pi, next)}
          emptyLabel="Always eligible — no risk gate."
        />
      </div>

      {/* Compensating waivers — waived tokens are optional while the conditions hold */}
      <div className="rounded-xl border border-amber-100 bg-amber-50/40 p-3">
        <div className="flex items-center justify-between gap-2 mb-1">
          <div className="flex items-center gap-1.5">
            <ShieldAlert size={11} className="text-amber-500" />
            <span className="text-[11px] font-bold text-amber-700 uppercase tracking-wider">
              Risk waivers
            </span>
          </div>
          <button
            onClick={() => risk.addWaiver(level, pi)}
            className="flex items-center gap-1 text-[11px] font-semibold text-indigo-600 hover:text-indigo-800 transition-colors"
          >
            <Plus size={11} />
            Add waiver
          </button>
        </div>
        <p className="text-[10px] text-slate-500 mb-2">
          Waived tokens are not required when the conditions hold. If every token on the path is waived, the
          level completes on risk alone.
        </p>

        {(path.riskWaivers ?? []).length === 0 ? (
          <p className="text-[11px] italic text-slate-400">
            No waivers — every required token must be provided.
          </p>
        ) : (
          <div className="space-y-2.5">
            {(path.riskWaivers ?? []).map((waiver, wi) => (
              <div key={wi} className="rounded-lg border border-slate-200 bg-white p-2.5 space-y-2">
                <div className="flex items-center gap-2">
                  <input
                    className={cn(inputCls, 'flex-1 py-1 text-xs')}
                    placeholder="Description (optional)"
                    value={waiver.description ?? ''}
                    onChange={(e) =>
                      risk.updateWaiver(level, pi, wi, { description: e.target.value || undefined })
                    }
                  />
                  <button
                    onClick={() => risk.removeWaiver(level, pi, wi)}
                    title="Remove waiver"
                    className="shrink-0 p-1 text-slate-400 hover:text-red-600 transition-colors"
                  >
                    <Trash2 size={12} />
                  </button>
                </div>

                <div>
                  <p className="text-[10px] font-bold uppercase tracking-wide text-slate-500 mb-1">When</p>
                  <RiskConditionEditor
                    conditions={waiver.when}
                    factors={risk.factors}
                    onChange={(next) => risk.setWaiverConditions(level, pi, wi, next)}
                    emptyLabel="Always applies — no conditions."
                  />
                </div>

                <div>
                  <p className="text-[10px] font-bold uppercase tracking-wide text-slate-500 mb-1">Waives</p>
                  {path.requiredTokens.length === 0 ? (
                    <p className="text-[10px] text-slate-400 italic">
                      Add required tokens to this path first.
                    </p>
                  ) : (
                    <div className="flex flex-wrap gap-1.5">
                      {promptOrder(path.requiredTokens).map((t) => (
                        <button
                          type="button"
                          key={t}
                          aria-pressed={(waiver.waivedTokens ?? []).includes(t)}
                          className={tokenChip((waiver.waivedTokens ?? []).includes(t))}
                          onClick={() => risk.toggleWaivedToken(level, pi, wi, t)}
                        >
                          {tokenLabel(t)}
                        </button>
                      ))}
                    </div>
                  )}
                  {(waiver.waivedTokens ?? []).length === 0 && (
                    <p className="mt-1 text-[10px] font-semibold text-amber-600">
                      Pick at least one token to waive.
                    </p>
                  )}
                </div>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  )
}
