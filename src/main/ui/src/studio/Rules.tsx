import { useState } from 'react'
import { ArrowDown, ArrowUp, Copy, GripVertical, Plus, Trash2 } from 'lucide-react'
import RiskConditionEditor from '../components/RiskConditionEditor'
import type { BrandConfig, Group, LevelDeterminationRule, PartyCondition } from '../domain/policy/types'
import { describeRule, label, makeId, partyLabels } from '../lib/policyReview'

interface Props {
  developer: boolean
  configure: (level:string) => void
  policy: BrandConfig
  update: (p: BrandConfig) => void
  selected: number
  select: (index: number) => void
  test: (index: number) => void
  locked: boolean
}

export default function Rules({ developer, configure, policy, update, selected, select, test, locked }: Props) {
  const [drag, setDrag] = useState(-1)
  const levels = Object.keys(policy.levelRules).filter(level => level !== 'NONE')
  const det = policy.levelDetermination
  const rules = det?.rules || []
  const i = Math.min(selected, rules.length - 1)
  const rule = rules[i]
  const groups = rule ? [rule, ...rule.alternatives || []] : []
  function replace(next: LevelDeterminationRule[], focus: number) {
    if (!det) return
    update({ ...policy, levelDetermination: { ...det, rules: next } })
    select(Math.max(0,focus))
  }
  function edit(patch: Partial<LevelDeterminationRule>) {
    replace(rules.map((r, n) => n === i ? { ...r, ...patch } : r), i)
  }
  function editGroup(n: number, patch: Group) {
    if (n === 0) edit(patch)
    else edit({ alternatives: (rule.alternatives || []).map((group, index) => index + 1 === n ? { ...group, ...patch } : group) })
  }
  function move(from: number, to: number) {
    if (from < 0 || to < 0 || to >= rules.length || locked) return
    const next = [...rules]
    next.splice(to,0,...next.splice(from,1))
    replace(next, to)
  }
  function add(copy?: LevelDeterminationRule) {
    const newRule = copy ? { ...copy, description: (copy.description || 'Rule') + ' copy' }
      : { description: '', level: levels[0], conditions: [{ type: 'PARTY_ACTIVE' }] }
    replace([...rules, { ...newRule, ruleId: makeId() }], rules.length)
  }
  return <div className="stack">
    <fieldset disabled={locked} className="box pad line">
      <label className="field">How is the starting level chosen?
        <select value={policy.identificationOnly ? 'id' : det ? 'rules' : 'request'} onChange={e => {
          const choice = e.target.value
          if (choice === 'request' && det && !confirm('Remove automatic selection rules from the draft?')) return
          update({ ...policy, identificationOnly: choice === 'id', levelDetermination: choice === 'rules'
            ? det || { rules: [], defaultLevel: levels[0] || 'BASIC' } : choice === 'id' ? det : null })
        }}>
          <option value="rules">First matching rule</option><option value="request">IVR supplies the level</option>
          <option value="id">Identify customer only</option>
        </select>
      </label>
      {det && !policy.identificationOnly && <label className="field">If no rule matches
        <select value={det.defaultLevel} onChange={e => update({ ...policy, levelDetermination: { ...det, defaultLevel: e.target.value } })}>
          {levels.map(l => <option key={l} value={l}>{label(l)}</option>)}
        </select></label>}
      <button className="secondary" onClick={()=>configure(policy.identificationOnly ? 'NONE' : rule?.level || det?.defaultLevel || levels[0] || 'BASIC')}>
        {policy.identificationOnly ? 'Edit identity steps' : 'Edit levels and tokens'}
      </button>
      {det && !policy.identificationOnly && <button className="primary push" disabled={!levels.length} onClick={() => add()}><Plus/>Add rule</button>}
    </fieldset>
    {!det || policy.identificationOnly ? <div className="box pad">{policy.identificationOnly ? 'The call resolves the customer’s identity. Use Edit identity steps to configure optional verification.' : 'Each call uses the target requested by the IVR. Choose first matching rule to configure automatic selection.'}</div> :
    <div className="split">
      <div className="box pad stack">
        <h2>Evaluation order</h2>
        {rules.map((r,n) => <button key={n} className="choice" aria-pressed={i === n}
          draggable={!locked} onDragStart={() => setDrag(n)} onDragOver={e => e.preventDefault()}
          onDrop={() => move(drag,n)} onDragEnd={() => setDrag(-1)} onClick={() => select(n)}>
          <GripVertical/><span><strong>{n+1}. {r.description || 'Untitled rule'}</strong><small>{label(r.level)} {r.requirementId && ' · ' + r.requirementId}</small></span>
        </button>)}
        <p className="sub">The first matching rule wins. Otherwise use {label(det.defaultLevel)}.</p>
      </div>
      {rule ? <div className="box pad stack">
        <div className="line"><h2>Rule {i+1}</h2><span className="grow"/>
          <button className="secondary" onClick={() => test(i)}>Test rule</button>
        </div>
        <fieldset key={i} disabled={locked} className="stack">
          <div className="line">
            <button className="icon" title="Move up" disabled={i === 0} onClick={() => move(i,i-1)}><ArrowUp/></button>
            <button className="icon" title="Move down" disabled={i === rules.length-1} onClick={() => move(i,i+1)}><ArrowDown/></button>
            <button className="secondary" onClick={() => add(rule)}><Copy/>Duplicate</button>
            <button className="icon danger push" title="Delete rule" onClick={() => replace(rules.filter((_,n) => n !== i), i-1)}><Trash2/></button>
          </div>
          <div className="fields">
            {developer && <label className="field">Rule ID<input placeholder="Optional stable ID" value={rule.ruleId || ''} onChange={e=>edit({ruleId:e.target.value || undefined})}/></label>}
            <label className="field">Rule name<input value={rule.description || ''} placeholder="Premium customers" onChange={e => edit({ description:e.target.value })}/></label>
            <label className="field">Requirement ID<input value={rule.requirementId || ''} placeholder="AUTH-104" onChange={e => edit({ requirementId:e.target.value })}/></label>
          </div>
          {groups.map((group,n) => {
            const conditions = group.conditions || []
            const setConditions = (conditions: PartyCondition[]) => editGroup(n,{conditions})
            return <div key={n} className="inset stack">
              <div className="line"><strong>{n ? 'Or when' : 'When'} all conditions match</strong>
                {n > 0 && <button className="link push" onClick={() => edit({alternatives: rule.alternatives?.filter((_,j) => j+1 !== n)})}>Remove group</button>}
              </div>
              {conditions.map((condition,k) => {
                const set = (next: PartyCondition) => setConditions(conditions.map((c,j) => j === k ? next : c))
                return <div key={k} className="line">
                  <select aria-label="Customer condition" value={condition.type} onChange={e => set({type:e.target.value})}>
                    {Object.entries(partyLabels).map(([code,title]) => <option key={code} value={code}>{title}</option>)}
                  </select>
                  {condition.type === 'PARTY_ATTRIBUTE' && <>
                    <input aria-label="Attribute" placeholder="segment" value={condition.key || ''} onChange={e => set({...condition,key:e.target.value})}/>
                    <span>is</span><input aria-label="Attribute value" placeholder="PREMIUM" value={condition.value || ''} onChange={e => set({...condition,value:e.target.value})}/>
                  </>}
                  <button className="icon" title="Remove customer condition" onClick={() => setConditions(conditions.filter((_, j) => j !== k))}><Trash2/></button>
                </div>
              })}
              <button className="link" onClick={() => setConditions([...conditions,{ type:'PARTY_ATTRIBUTE' }])}><Plus/>Customer condition</button>
              <RiskConditionEditor conditions={group.riskConditions} factors={policy.risk?.factors}
                emptyLabel="Risk signals are optional." onChange={riskConditions => editGroup(n,{riskConditions})}/>
            </div>
          })}
          <button className="link" onClick={() => edit({alternatives:[...rule.alternatives || [], { conditions: [{type:'PARTY_ACTIVE'}] }]})}><Plus/>Add OR group</button>
          <label className="field">Then select
            <select value={rule.level} onChange={e => edit({level:e.target.value})}>{levels.map(l => <option key={l} value={l}>{label(l)}</option>)}</select>
          </label>
        </fieldset>
        <div className="interpret"><strong>Business interpretation</strong><p>{describeRule(rule)}</p>
          <button className="link mt-2" onClick={()=>configure(rule.level)}>View {label(rule.level)} verification steps</button>
        </div>
      </div> : <div className="box pad">Add the first decision rule to override the default level for specific customers.</div>}
    </div>}
  </div>
}
