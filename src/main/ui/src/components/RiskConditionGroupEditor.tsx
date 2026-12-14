import { GitBranch, Plus, Trash2 } from 'lucide-react'
import {
  asConditionGroup,
  type ConditionMatch,
  type RiskCondition,
  type RiskConditionGroup,
  type RiskConditionSpec,
  type RiskFactorDefinition,
} from '../lib/api'
import { cn } from '../lib/utils'
import RiskConditionEditor from './RiskConditionEditor'

/** How deep the editor lets authors nest groups. The backend supports more. */
const MAX_DEPTH = 2

/** A complete starting condition so a new group is valid before the first edit. */
function seedCondition(): RiskCondition {
  return { factor: 'TRUST_ID', operator: 'EQUALS', value: 'GREEN' }
}

/**
 * Editor for a `RiskConditionGroup`: a list of conditions combined with ALL (and) or ANY (or),
 * plus nested groups so `(A and B) or C` can be expressed.
 *
 * The value may arrive as the legacy flat array (the backend still writes simple `ALL` groups
 * that way); it is normalised on read and always emitted as a group object.
 */
export default function RiskConditionGroupEditor({
  value,
  onChange,
  factors,
  emptyLabel,
  depth = 0,
}: {
  value?: RiskConditionSpec | null
  onChange: (next: RiskConditionGroup | undefined) => void
  factors?: RiskFactorDefinition[] | null
  emptyLabel?: string
  depth?: number
}) {
  const group = asConditionGroup(value)

  if (!group) {
    return (
      <div className="space-y-2">
        <p className="text-sm italic text-slate-400">
          {emptyLabel ?? 'No conditions — always passes.'}
        </p>
        <div className="flex flex-wrap gap-3">
          <button
            type="button"
            onClick={() => onChange({ match: 'ALL', conditions: [seedCondition()] })}
            className="flex items-center gap-1 text-sm font-semibold text-indigo-600 dark:text-indigo-300 hover:text-indigo-800 transition-colors"
          >
            <Plus size={11} />
            Add condition
          </button>
          <button
            type="button"
            onClick={() => onChange({ match: 'ANY', conditions: [seedCondition()] })}
            className="flex items-center gap-1 text-sm font-semibold text-indigo-600 dark:text-indigo-300 hover:text-indigo-800 transition-colors"
          >
            <GitBranch size={11} />
            Add either/or group
          </button>
        </div>
      </div>
    )
  }

  const match: ConditionMatch = group.match ?? 'ALL'
  const nested = group.groups ?? []

  const emit = (patch: Partial<RiskConditionGroup>) => {
    const merged = { ...group, ...patch }
    const conditions = merged.conditions?.length ? merged.conditions : undefined
    const groups = merged.groups?.filter(Boolean) as RiskConditionGroup[] | undefined
    if (!conditions && !groups?.length) {
      onChange(undefined)
      return
    }
    onChange({ match: merged.match ?? 'ALL', conditions, groups })
  }

  return (
    <div
      className={cn(
        'space-y-2.5 rounded-lg border p-2.5',
        depth === 0 ? 'border-slate-200 bg-white/60' : 'border-indigo-100 bg-indigo-50/30',
      )}
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div
          className="inline-flex overflow-hidden rounded-md border border-slate-200 text-[11px] font-semibold"
          role="group"
          aria-label="How conditions combine"
        >
          {(['ALL', 'ANY'] as ConditionMatch[]).map((option) => (
            <button
              key={option}
              type="button"
              aria-pressed={match === option}
              title={
                option === 'ALL'
                  ? 'Every condition must hold'
                  : 'At least one condition must hold'
              }
              onClick={() => emit({ match: option })}
              className={cn(
                'px-2 py-1 transition-colors',
                match === option
                  ? 'bg-indigo-600 text-white'
                  : 'text-slate-600 hover:bg-slate-50 dark:text-slate-300',
              )}
            >
              {option === 'ALL' ? 'Match all (AND)' : 'Match any (OR)'}
            </button>
          ))}
        </div>
        <span className="text-[10px] uppercase tracking-wide text-slate-400">
          {match === 'ALL' ? 'every condition must hold' : 'at least one must hold'}
        </span>
      </div>

      <RiskConditionEditor
        conditions={group.conditions ?? undefined}
        factors={factors}
        onChange={(conditions) => emit({ conditions })}
        emptyLabel={
          match === 'ALL'
            ? 'No conditions yet — add one below.'
            : 'No conditions yet — an OR group needs at least one.'
        }
      />

      {nested.map((child, index) => (
        <div key={index} className="space-y-1 border-l-2 border-indigo-200 pl-3">
          <div className="flex items-center justify-between gap-2">
            <span className="text-[10px] font-bold uppercase tracking-wide text-slate-500">
              Group {index + 1}
            </span>
            <button
              type="button"
              title="Remove group"
              onClick={() => emit({ groups: nested.filter((_, i) => i !== index) })}
              className="p-1 text-slate-400 transition-colors hover:text-red-600"
            >
              <Trash2 size={12} />
            </button>
          </div>
          <RiskConditionGroupEditor
            depth={depth + 1}
            value={child}
            factors={factors}
            emptyLabel="Empty group — add a condition."
            onChange={(next) => {
              const groups = nested
                .map((existing, i) => (i === index ? next : existing))
                .filter(Boolean) as RiskConditionGroup[]
              emit({ groups })
            }}
          />
        </div>
      ))}

      {depth < MAX_DEPTH && (
        <button
          type="button"
          onClick={() => emit({ groups: [...nested, { match: 'ANY', conditions: [seedCondition()] }] })}
          className="flex items-center gap-1 text-xs font-semibold text-indigo-600 hover:text-indigo-800 transition-colors"
        >
          <GitBranch size={11} />
          Add nested group
        </button>
      )}
    </div>
  )
}
