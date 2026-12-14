import { cn } from '../../lib/utils'
import { Plus, ShieldAlert } from 'lucide-react'
import {
  type RiskConditionGroup,
  type RiskFactorDefinition,
  type RiskWaiver,
} from '../../lib/api'
import RiskConditionGroupEditor from '../../components/RiskConditionGroupEditor'
import { type TokenType, type LevelRule } from '../../domain/policy/types'
import { PathEditor } from './PathEditor'

const LEVEL_COLOR: Record<string, string> = {
  NONE: 'text-emerald-700 bg-emerald-50 border-emerald-200',
  BASIC: 'text-slate-700 bg-slate-100 border-slate-300',
  STANDARD: 'text-blue-700 bg-blue-50 border-blue-200',
  ELEVATED: 'text-violet-700 bg-violet-50 border-violet-200',
  ADMIN: 'text-orange-700 bg-orange-50 border-orange-200',
}

const LEVEL_LEFT: Record<string, string> = {
  NONE: 'border-l-emerald-500',
  BASIC: 'border-l-slate-400',
  STANDARD: 'border-l-blue-500',
  ELEVATED: 'border-l-violet-500',
  ADMIN: 'border-l-orange-500',
}

export interface LevelRuleCardLabels {
  add: string // button shown when the level has no rule yet
  remove: string // button shown when the level has a rule
  lockout: string // label for the second numeric field
  paths: string // heading above the path list
}

/** Risk handlers shared by every level card (level, path and waiver editing). */
export interface LevelRiskHandlers {
  factors: RiskFactorDefinition[]
  onUnmetAction: 'CAP' | 'REDIRECT_TO_AGENT'
  setLevelRiskRequirements: (level: string, conditions: RiskConditionGroup | undefined) => void
  setPathRiskConditions: (
    level: string,
    pathIndex: number,
    conditions: RiskConditionGroup | undefined,
  ) => void
  addWaiver: (level: string, pathIndex: number) => void
  updateWaiver: (level: string, pathIndex: number, waiverIndex: number, patch: Partial<RiskWaiver>) => void
  removeWaiver: (level: string, pathIndex: number, waiverIndex: number) => void
  setWaiverConditions: (
    level: string,
    pathIndex: number,
    waiverIndex: number,
    conditions: RiskConditionGroup | undefined,
  ) => void
  toggleWaivedToken: (level: string, pathIndex: number, waiverIndex: number, token: TokenType) => void
}

export function LevelRuleCard({
  level,
  rule,
  inputCls,
  tokenChip,
  labels,
  risk,
  onAddLevel,
  onRemoveLevel,
  setLevelField,
  addPath,
  removePath,
  movePath,
  setPathDesc,
  toggleToken,
  toggleBackup,
  moveToken,
}: {
  level: string
  rule: LevelRule | undefined
  inputCls: string
  tokenChip: (active: boolean) => string
  labels: LevelRuleCardLabels
  risk: LevelRiskHandlers
  onAddLevel: (lvl: string) => void
  onRemoveLevel: (lvl: string) => void
  setLevelField: (lvl: string, field: 'maxRetriesPerToken' | 'lockoutSeconds', val: number) => void
  addPath: (lvl: string) => void
  removePath: (lvl: string, pi: number) => void
  movePath: (lvl: string, pi: number, direction: -1 | 1) => void
  setPathDesc: (lvl: string, pi: number, desc: string) => void
  toggleToken: (lvl: string, pi: number, tok: TokenType) => void
  toggleBackup: (lvl: string, pi: number, req: TokenType, alt: TokenType) => void
  moveToken: (lvl: string, pi: number, ti: number, direction: -1 | 1) => void
}) {
  return (
    <div
      className={cn(
        'bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden',
        rule ? `border-l-4 ${LEVEL_LEFT[level] ?? 'border-l-slate-400'}` : '',
      )}
    >
      <div className="px-5 py-4 flex items-center justify-between">
        <div className="flex items-center gap-3">
          <span
            className={cn(
              'inline-flex rounded-full border px-2.5 py-0.5 text-xs font-bold',
              LEVEL_COLOR[level] ?? LEVEL_COLOR.BASIC,
            )}
          >
            {level}
          </span>
          {rule && (
            <span className="text-[10px] font-bold text-emerald-600 bg-emerald-50 px-2 py-0.5 rounded-full border border-emerald-200 uppercase tracking-wide">
              active
            </span>
          )}
        </div>
        {rule ? (
          <button
            onClick={() => onRemoveLevel(level)}
            className="text-xs text-slate-400 hover:text-red-600 transition-colors font-semibold"
          >
            {labels.remove}
          </button>
        ) : (
          <button
            onClick={() => onAddLevel(level)}
            className="text-xs text-indigo-600 hover:text-indigo-800 transition-colors font-semibold"
          >
            {labels.add}
          </button>
        )}
      </div>

      {rule && (
        <div className="border-t border-slate-100 px-5 pb-5 space-y-5 pt-4">
          {/* Settings row */}
          <div className="grid grid-cols-2 gap-3">
            <div>
              <label className="block text-xs font-semibold text-slate-500 mb-1.5">
                Failed attempts per step
              </label>
              <input
                type="number"
                min={1}
                aria-label="Failed attempts per step"
                className={inputCls}
                value={rule.maxRetriesPerToken}
                onChange={(e) => setLevelField(level, 'maxRetriesPerToken', parseInt(e.target.value) || 1)}
              />
            </div>
            <div>
              <label className="block text-xs font-semibold text-slate-500 mb-1.5">{labels.lockout}</label>
              <input
                type="number"
                min={0}
                aria-label={labels.lockout}
                className={inputCls}
                value={rule.lockoutSeconds}
                onChange={(e) => setLevelField(level, 'lockoutSeconds', parseInt(e.target.value) || 0)}
              />
            </div>
          </div>

          {/* Level-wide risk requirements */}
          <div className="rounded-xl border border-sky-100 bg-sky-50/40 p-3">
            <div className="flex items-center gap-1.5 mb-1">
              <ShieldAlert size={12} className="text-sky-500" />
              <span className="text-[11px] font-bold text-sky-700 uppercase tracking-wider">
                Risk requirements
              </span>
            </div>
            <p className="text-[11px] text-slate-500 mb-2">
              These conditions apply to the whole level. Combine them with AND/OR; if they fail,
              the brand's policy
              {risk.onUnmetAction === 'REDIRECT_TO_AGENT'
                ? ' redirects the caller to an agent.'
                : ' caps the level to the highest reachable lower level.'}
            </p>
            <RiskConditionGroupEditor
              value={rule.riskRequirements}
              factors={risk.factors}
              onChange={(next) => risk.setLevelRiskRequirements(level, next)}
              emptyLabel="No risk requirements — any caller can reach this level."
            />
          </div>

          {/* Paths — primary route plus alternatives, each with its own token order */}
          <div>
            <span className="text-xs font-bold text-slate-600 uppercase tracking-wider">
              {labels.paths}
            </span>

            <div className="space-y-3 mt-3">
              {rule.paths.map((_, pi) => (
                <PathEditor
                  key={pi}
                  pathIndex={pi}
                  pathCount={rule.paths.length}
                  {...{
                    level,
                    rule,
                    inputCls,
                    tokenChip,
                    risk,
                    removePath,
                    movePath,
                    setPathDesc,
                    toggleToken,
                    toggleBackup,
                    moveToken,
                  }}
                />
              ))}
            </div>

            <button
              onClick={() => addPath(level)}
              className="mt-3 flex items-center gap-1 text-xs font-semibold text-indigo-600 hover:text-indigo-800 transition-colors"
            >
              <Plus size={11} />
              Add alternative route
            </button>
          </div>
        </div>
      )}
    </div>
  )
}
