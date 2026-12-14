import { useEffect, useState } from 'react'
import { Plus, Trash2 } from 'lucide-react'
import { operatorLabels } from '../lib/policyReview'
import { cn } from '../lib/utils'
import { editorInputCls } from '../lib/styles'
import {
  getRiskFactors,
  type RiskCondition,
  type RiskFactorDefinition,
  type RiskOperator,
} from '../lib/api'

// Every operator the backend accepts. The ordering operators are NUMERIC-only, so
// they are disabled for enumerated factors instead of producing an invalid config.
const OPERATORS: RiskOperator[] = [
  'EQUALS', 'NOT_EQUALS', 'IN', 'NOT_IN',
  'GREATER_THAN', 'GREATER_OR_EQUAL', 'LESS_THAN', 'LESS_OR_EQUAL',
]
const LIST_OPERATORS: RiskOperator[] = ['IN', 'NOT_IN']
const NUMERIC_ONLY_OPERATORS: RiskOperator[] = ['GREATER_THAN', 'GREATER_OR_EQUAL', 'LESS_THAN', 'LESS_OR_EQUAL']

// Used only when GET /api/risk-factors is unavailable, so the editor keeps working
// against an older backend or a transient failure.
const FALLBACK_BUILT_INS: RiskFactorDefinition[] = [
  { code: 'TRUST_ID', label: 'Trust ID', valueType: 'ENUMERATED', allowedValues: ['RED', 'GREEN'], defaultValue: 'RED', builtIn: true },
  { code: 'SLX_SCORE', label: 'SLX Score', valueType: 'NUMERIC', minValue: -5, maxValue: 5, defaultValue: '0', builtIn: true },
  { code: 'ANI_MATCH', label: 'ANI Match', valueType: 'ENUMERATED', allowedValues: ['MATCH', 'PARTIAL', 'NO_MATCH'], builtIn: true },
]

// The built-in catalog is fetched once per page load and shared by every editor
// instance — a brand can have dozens of condition lists (levels, paths, waivers).
let builtInsCache: RiskFactorDefinition[] | null = null
let builtInsRequest: Promise<RiskFactorDefinition[]> | null = null

function loadBuiltIns(): Promise<RiskFactorDefinition[]> {
  if (builtInsCache) return Promise.resolve(builtInsCache)
  if (!builtInsRequest) {
    builtInsRequest = getRiskFactors()
      .then(factors => {
        builtInsCache = factors.length > 0 ? factors : FALLBACK_BUILT_INS
        return builtInsCache
      })
      .catch(() => {
        builtInsCache = FALLBACK_BUILT_INS
        return builtInsCache
      })
  }
  return builtInsRequest
}

const isListOperator = (operator: RiskOperator) => LIST_OPERATORS.includes(operator)
const numericOnly = (operator: RiskOperator) => NUMERIC_ONLY_OPERATORS.includes(operator)
const normalise = (code: string) => (code ?? '').trim().toUpperCase()

function parseValues(text: string): string[] {
  return text.split(',').map(value => value.trim()).filter(value => value !== '')
}

/** A condition for `factor`, seeded with a domain-appropriate starting value. */
function seedCondition(factor: RiskFactorDefinition | undefined, operator: RiskOperator): RiskCondition {
  const numericSeed =
    factor?.defaultValue ?? (factor?.minValue != null ? String(factor.minValue) : '')
  const first = factor?.valueType === 'ENUMERATED'
    ? (factor.allowedValues?.[0] ?? '')
    : numericSeed
  return isListOperator(operator)
    ? { factor: factor?.code ?? '', operator, value: undefined, values: first ? [first] : undefined }
    : { factor: factor?.code ?? '', operator, value: first || undefined, values: undefined }
}

/**
 * Editor for one `RiskCondition[]` list (a level's risk requirements, a path's
 * eligibility gate, or a waiver's `when` list). Values are kept as the strings the
 * REST API expects; empty lists are emitted as `undefined` so saved JSON stays clean.
 */
export default function RiskConditionEditor({
  conditions, onChange, factors, emptyLabel,
}: {
  conditions?: RiskCondition[] | null
  onChange: (next: RiskCondition[] | undefined) => void
  /** Brand-declared factors; the built-in catalog is fetched/merged automatically. */
  factors?: RiskFactorDefinition[] | null
  emptyLabel?: string
}) {
  const [builtIns, setBuiltIns] = useState<RiskFactorDefinition[]>(builtInsCache ?? [])

  useEffect(() => {
    let live = true
    loadBuiltIns().then(list => { if (live) setBuiltIns(list) })
    return () => { live = false }
  }, [])

  // Built-ins first, then the brand's declared factors (deduped; blank codes skipped).
  const catalog: RiskFactorDefinition[] = []
  const seen = new Set<string>()
  for (const factor of [...builtIns, ...(factors ?? [])]) {
    const code = (factor.code ?? '').trim()
    if (!code || seen.has(normalise(code))) continue
    seen.add(normalise(code))
    catalog.push(factor)
  }

  const findFactor = (code?: string | null) =>
    catalog.find(factor => normalise(factor.code) === normalise(code ?? ''))

  const list = conditions ?? []
  // Comma-separated inputs must keep their raw text while typing: re-deriving the
  // text from the parsed array would swallow the comma before the next value.
  const [listDrafts, setListDrafts] = useState<Record<number, string>>({})
  const clearListDraft = (index: number) => {
    setListDrafts(drafts => {
      if (!(index in drafts)) return drafts
      const next = { ...drafts }
      delete next[index]
      return next
    })
  }
  const resetDrafts = () => setListDrafts({})

  const emit = (next: RiskCondition[]) => onChange(next.length > 0 ? next : undefined)
  const replace = (index: number, next: RiskCondition) =>
    emit(list.map((condition, i) => (i === index ? next : condition)))

  const changeFactor = (index: number, code: string) => {
    const current = list[index]
    const factor = findFactor(code)
    // A numeric-only operator cannot survive a move to an enumerated factor.
    const operator = factor && factor.valueType !== 'NUMERIC' && numericOnly(current.operator)
      ? 'EQUALS'
      : current.operator
    // Reset the value: first allowed token for enumerated factors, blank otherwise.
    clearListDraft(index)
    replace(index, seedCondition(factor, operator))
  }

  const changeOperator = (index: number, operator: RiskOperator) => {
    const current = list[index]
    const factor = findFactor(current.factor)
    clearListDraft(index)
    if (isListOperator(operator)) {
      // single → list: carry the scalar value into the first list slot
      const seeded = current.values?.length
        ? current.values
        : current.value
          ? [current.value]
          : (factor?.valueType === 'ENUMERATED' && factor.allowedValues?.[0] ? [factor.allowedValues[0]] : [])
      replace(index, { ...current, operator, value: undefined, values: seeded.length > 0 ? seeded : undefined })
    } else {
      // list → single: keep the first list entry as the scalar value
      const seeded = current.value
        ?? current.values?.[0]
        ?? (factor?.valueType === 'ENUMERATED' ? factor.allowedValues?.[0] ?? '' : '')
      replace(index, { ...current, operator, value: seeded || undefined, values: undefined })
    }
  }

  const changeValue = (index: number, raw: string) => {
    replace(index, { ...list[index], value: raw === '' ? undefined : raw })
  }

  const changeValues = (index: number, raw: string) => {
    const parsed = parseValues(raw)
    replace(index, { ...list[index], value: undefined, values: parsed.length > 0 ? parsed : undefined })
  }

  const addCondition = () => {
    resetDrafts()
    emit([...list, seedCondition(catalog[0], 'EQUALS')])
  }

  const valueControl = (condition: RiskCondition, index: number, factor: RiskFactorDefinition | undefined) => {
    if (isListOperator(condition.operator)) {
      const placeholder = factor?.valueType === 'ENUMERATED' && factor.allowedValues?.length
        ? factor.allowedValues.join(', ')
        : 'value1, value2'
      return (
        <input
          className={cn(editorInputCls, 'w-auto min-w-[10rem] flex-1 py-1 text-sm')}
          placeholder={placeholder}
          aria-label="Signal values" value={listDrafts[index] ?? (condition.values ?? []).join(', ')}
          onChange={e => {
            setListDrafts(drafts => ({ ...drafts, [index]: e.target.value }))
            changeValues(index, e.target.value)
          }}
          onBlur={() => clearListDraft(index)}
        />
      )
    }
    if (factor?.valueType === 'NUMERIC') {
      const range = factor.minValue != null && factor.maxValue != null ? `${factor.minValue}…${factor.maxValue}` : 'number'
      return (
        <input
          type="number"
          step="any"
          min={factor.minValue ?? undefined}
          max={factor.maxValue ?? undefined}
          className={cn(editorInputCls, 'w-28 py-1 text-sm')}
          placeholder={range}
          aria-label="Signal value" value={condition.value ?? ''}
          onChange={e => changeValue(index, e.target.value)}
        />
      )
    }
    if (factor?.valueType === 'ENUMERATED' && factor.allowedValues && factor.allowedValues.length > 0) {
      return (
        <select
          className={cn(editorInputCls, 'w-36 py-1 text-sm')}
          aria-label="Signal value" value={condition.value ?? ''}
          onChange={e => changeValue(index, e.target.value)}
        >
          <option value="">(choose value)</option>
          {factor.allowedValues.map(value => (
            <option key={value} value={value}>{value}</option>
          ))}
        </select>
      )
    }
    return (
      <input
        className={cn(editorInputCls, 'w-auto min-w-[10rem] flex-1 py-1 text-sm')}
        placeholder="value"
        aria-label="Signal value" value={condition.value ?? ''}
        onChange={e => changeValue(index, e.target.value)}
      />
    )
  }

  return (
    <div className="space-y-2">
      {list.length === 0 && (
        <p className="text-sm italic text-slate-400">{emptyLabel ?? 'No conditions — always passes.'}</p>
      )}

      {list.map((condition, index) => {
        const factor = findFactor(condition.factor)
        return (
          <div key={index} className="flex flex-wrap items-center gap-1.5">
            <select
              className={cn(editorInputCls, 'w-44 py-1 text-sm')}
              aria-label="Risk signal" value={factor ? factor.code : (condition.factor ?? '')}
              onChange={e => changeFactor(index, e.target.value)}
            >
              {!factor && (
                <option value={condition.factor}>
                  {condition.factor ? `${condition.factor} (unknown)` : '(pick a factor)'}
                </option>
              )}
              {catalog.map(entry => (
                <option key={entry.code} value={entry.code}>
                  {entry.label || entry.code}
                </option>
              ))}
            </select>

            <select
              className={cn(editorInputCls, 'w-40 py-1 text-sm')}
              aria-label="Comparison" value={condition.operator ?? 'EQUALS'}
              onChange={e => changeOperator(index, e.target.value as RiskOperator)}
            >
              {OPERATORS.map(operator => (
                <option
                  key={operator}
                  value={operator}
                  disabled={numericOnly(operator) && factor?.valueType !== 'NUMERIC'}
                >
                  {operatorLabels[operator]}
                </option>
              ))}
            </select>

            {valueControl(condition, index, factor)}

            <button
              type="button"
              title="Remove condition"
              onClick={() => {
                resetDrafts()
                emit(list.filter((_, i) => i !== index))
              }}
              className="shrink-0 p-1 text-slate-500 hover:text-red-500 transition-colors"
            >
              <Trash2 size={15} />
            </button>
          </div>
        )
      })}

      <button
        type="button"
        onClick={addCondition}
        className="flex items-center gap-1 text-sm font-semibold text-indigo-600 dark:text-indigo-300 hover:text-indigo-800 transition-colors"
      >
        <Plus size={11} />Risk condition
      </button>
    </div>
  )
}
