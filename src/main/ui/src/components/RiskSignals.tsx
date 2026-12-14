import { Plus, Trash2 } from 'lucide-react'
import { editorInputCls as inputCls } from '../lib/styles'
import type { RiskCondition, RiskSignalDefinition } from '../lib/api'

const operatorLabels = {EQUALS: 'Equals', AT_LEAST: 'At least', AT_MOST: 'At most'} as const
const field = 'block space-y-1 text-xs font-semibold text-slate-600 dark:text-slate-300'

export function describeRiskCondition(condition: RiskCondition) {
  return [condition.signal, operatorLabels[condition.operator]?.toLowerCase(), condition.value].join(' ')
}

export function RiskSignalDefinitions({signals, inUse, onAdd, onEdit, onRemove}: {
  signals: RiskSignalDefinition[]
  inUse: (code: string) => boolean
  onAdd: () => void
  onEdit: (index: number, patch: Partial<RiskSignalDefinition>) => void
  onRemove: (index: number) => void
}) {
  return <section className="bg-white dark:bg-slate-800 rounded-xl border border-slate-200 dark:border-slate-700 shadow-sm p-5 space-y-3">
    <div className="flex items-center justify-between gap-3 flex-wrap">
      <h2 className="text-sm font-bold text-slate-800 dark:text-slate-100">Risk signals</h2>
      <button type="button" onClick={onAdd} className="inline-flex items-center gap-1.5 text-xs font-semibold text-indigo-700 dark:text-indigo-300">
        <Plus size={14}/> Add risk signal
      </button>
    </div>
    <p className="text-xs text-slate-500 dark:text-slate-400">Define values the IVR can supply. Add risk checks to a path to control when it is offered.</p>
    {signals.map((signal,index)=><div className="rounded-lg border border-slate-200 dark:border-slate-700 p-3 space-y-3" key={index}>
      <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
        <label className={field}>Signal ID
          <input className={inputCls} value={signal.code} maxLength={40} placeholder="TRUST_ID"
            onChange={event=>onEdit(index,{code:event.target.value.toUpperCase().replace(/[^A-Z0-9_]/g,'')})}/>
        </label>
        <label className={field}>Value type
          <select className={inputCls} value={signal.type}
            onChange={event=>onEdit(index,{type:event.target.value as RiskSignalDefinition['type']})}>
            <option value="ENUM">List of values</option>
            <option value="NUMBER">Number range</option>
          </select>
        </label>
      </div>
      {signal.type==='ENUM' ? <label className={field}>Allowed values
        <input className={inputCls} value={(signal.allowedValues ?? []).join(',')} placeholder="RED, GREEN"
          onChange={event=>onEdit(index,{allowedValues:event.target.value.split(',')})}/>
        <small className="block font-normal text-slate-500 dark:text-slate-400">Separate values with commas.</small>
      </label> : <div className="grid grid-cols-2 gap-3">
        {(['min','max'] as const).map(bound=><label className={field} key={bound}>{bound==='min'?'Minimum':'Maximum'}
          <input className={inputCls} type="number" step="any" value={signal[bound] ?? ''} placeholder={bound==='min'?'-5':'5'}
            onChange={event=>onEdit(index,{[bound]:event.target.value===''?null:event.target.valueAsNumber})}/>
        </label>)}
      </div>}
      <button type="button" disabled={inUse(signal.code)} onClick={()=>onRemove(index)}
        className="inline-flex items-center gap-1 text-xs font-semibold text-red-600 disabled:text-slate-400">
        <Trash2 size={12}/> Remove signal
      </button>
      {inUse(signal.code) && <span className="text-xs text-slate-500 dark:text-slate-400 ml-3">Remove its path checks first.</span>}
    </div>)}
  </section>
}

export function PathRiskChecks({signals, conditions, onChange}: {
  signals: RiskSignalDefinition[]
  conditions: RiskCondition[]
  onChange: (conditions:RiskCondition[]) => void
}) {
  const available=signals.filter(signal=>signal.code.trim())
  if (!available.length && !conditions.length) return null
  const replace=(index:number, next:RiskCondition)=>onChange(conditions.map((condition,i)=>i===index?next:condition))
  return <div className="space-y-2 border-t border-slate-200 dark:border-slate-700 pt-3">
    <p className="text-xs font-bold text-slate-600 dark:text-slate-300">Risk checks</p>
    <p className="text-xs text-slate-500 dark:text-slate-400">
      {conditions.length ? 'Every check must pass for this path to be offered.' : 'This path is available with any risk profile.'}
    </p>
    {conditions.map((condition,index)=>{
      const signal=available.find(item=>item.code===condition.signal)
      const numeric=signal?.type==='NUMBER'
      return <div className="flex flex-wrap items-end gap-2" key={index}>
        <label className={field+' min-w-28 flex-1'}>Signal
          <select className={inputCls} value={condition.signal} onChange={event=>replace(index,{
            signal:event.target.value,operator:'EQUALS',value:'',
          })}>
            <option value="">Choose signal</option>
            {available.map((item,i)=><option key={i} value={item.code}>{item.code}</option>)}
          </select>
        </label>
        <label className={field+' min-w-28 flex-1'}>Comparison
          <select className={inputCls} value={condition.operator} onChange={event=>replace(index,{
            ...condition,operator:event.target.value as RiskCondition['operator'],
          })}>
            <option value="EQUALS">Equals</option>
            {numeric && <><option value="AT_LEAST">At least</option><option value="AT_MOST">At most</option></>}
          </select>
        </label>
        <label className={field+' min-w-28 flex-1'}>Value
          {numeric ? <input className={inputCls} type="number" step="any" min={signal.min ?? undefined}
            max={signal.max ?? undefined} value={condition.value} onChange={event=>replace(index,{...condition,value:event.target.value})}/>
            : <select className={inputCls} value={condition.value} disabled={!signal}
              onChange={event=>replace(index,{...condition,value:event.target.value})}>
              <option value="">Choose value</option>
              {signal?.allowedValues?.map(value=>value.trim()).filter(Boolean).map((value,i)=><option key={i} value={value}>{value}</option>)}
            </select>}
        </label>
        <button type="button" aria-label={'Remove risk check '+(index+1)} className="text-slate-500 dark:text-slate-400 hover:text-red-600 p-2"
          onClick={()=>onChange(conditions.filter((_,i)=>i!==index))}><Trash2 size={15}/></button>
      </div>
    })}
    <button type="button" disabled={!available.length}
      className="inline-flex items-center gap-1.5 text-xs font-semibold text-indigo-700 dark:text-indigo-300 disabled:text-slate-400"
      onClick={()=>onChange([...conditions,{signal:'',operator:'EQUALS',value:''}])}><Plus size={13}/> Add risk check</button>
  </div>
}


export function RiskValueFields({signals, getValue, onChange}: {
  signals: RiskSignalDefinition[]
  getValue: (code: string) => string
  onChange: (code: string, value: string) => void
}) {
  return <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
    {signals.map(signal=><label className={field} key={signal.code}>
      {signal.code}
      {signal.type==='NUMBER' ? <input className={inputCls} type="number" step="any"
        min={signal.min ?? undefined} max={signal.max ?? undefined}
        placeholder={signal.min+' to '+signal.max} value={getValue(signal.code)}
        onChange={event=>onChange(signal.code,event.target.value)}/>
        : <select className={inputCls} value={getValue(signal.code)} onChange={event=>onChange(signal.code,event.target.value)}>
          <option value="">Missing</option>
          {signal.allowedValues?.map(value=><option key={value} value={value}>{value}</option>)}
        </select>}
    </label>)}
  </div>
}
