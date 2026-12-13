import { useState } from 'react'
import { ArrowRight, CheckCircle2, Copy, Plus, Trash2, Play, CircleAlert } from 'lucide-react'
import { suggestedCases, exampleForRule, label, makeId, operatorLabels, type Document, type PolicyOutcome, type Result, type Review, type Scenario } from '../lib/policyReview'
import Expectation from './Expectation'
import { tokenLabel } from '../lib/ivrMeta'

export const steps = (tokens: string[]) => tokens.map(tokenLabel).join(' → ') || 'No prompts'
export function outcomeText(outcome?: PolicyOutcome | null) {
  return outcome ? (outcome.status === 'AUTHENTICATED' ? outcome.achievedLevel === 'NONE' ? 'Identified' : label(outcome.achievedLevel) : label(outcome.status)) : 'Unavailable'
}
export function scenarioStatus(row?: Result) {
  if (!row) return 'Pending'
  if (row.error) return 'Error'
  return row.scenario.expected ? row.passed ? 'Pass' : 'Fail' : 'Explore'
}
export function explain(row: Result, review: Review) {
  const actual = row.actual
  if (!actual) return row.error
  const reasons = row.unmetRequirements.map(text => {
    const [factor, op, ...value] = text.split(' ')
    const def = review.factors.find(f => f.code === factor)
    const observed = row.resolvedSignals?.values[factor]
    const source = row.resolvedSignals?.sources[factor]
    const comparison = operatorLabels[op as keyof typeof operatorLabels]
    if (!def || !comparison) return text
    return `${def.label || label(factor)} ${source === 'DEFAULT' ? 'was missing and defaulted to' : 'was'} ${observed || 'unavailable'}. The requirement is “${def.label || label(factor)} ${comparison} ${value.join(' ')}”.`
  })
  const cap = actual.selectedLevel !== actual.effectiveTarget && actual.effectiveTarget
  return [`Selected ${label(actual.selectedLevel)} · ${row.selectionReason}.`,
    ...reasons, cap ? `The effective target became ${label(actual.effectiveTarget)}.` : '',
    actual.waiverIds.length ? 'Applied ' + actual.waiverIds.map(id => {
      const cfg = review.workspace.draft || review.workspace.versions.at(-1)!.policy
      return Object.values(cfg.levelRules || {}).flatMap(rule => rule.paths).flatMap(path => path.riskWaivers || [])
        .find(w => w.waiverId === id)?.description || id
    }).join(', ') + '.' : ''].filter(Boolean).join(' ')
}

const fields: [string,(outcome: PolicyOutcome) => string][] = [
  ['Selected level',o => label(o.selectedLevel)], ['Effective target',o => o.effectiveTarget ? label(o.effectiveTarget) : 'Blocked'],
  ['Prompts',o => steps(o.prompts)], ['Achieved level',o => label(o.achievedLevel)], ['Status',o => label(o.status)],
  ['Rule',o => o.ruleId || '—'], ['Path',o => o.pathId || '—'], ['Waivers',o => o.waiverIds.join(', ') || 'None'],
]
export function Comparison({ draft, published }: { draft: Result; published?: Result }) {
  return <div className="table-wrap"><table><thead><tr><th>Decision</th>{published && <th>Published</th>}<th>Draft preview</th><th>Expected</th></tr></thead>
    <tbody>{fields.map(([name,render]) => {
      const actual = draft.actual && render(draft.actual)
      const before = published?.actual && render(published.actual)
      const expected = draft.scenario.expected && render(draft.scenario.expected)
      return <tr key={name}><th>{name}</th>{published && <td>{before ?? '—'}</td>}
        <td className={published && before !== actual ? 'changed' : ''}>{actual ?? '—'}</td>
        <td className={expected && expected !== actual ? 'danger' : ''}>{expected ?? '—'}</td></tr>
    })}</tbody></table></div>
}

interface Props {
  doc: Document
  review: Review
  selected: string
  select: (id: string) => void
  change: (doc: Document) => void
  locked: boolean
  pending: boolean
  run: () => void
  flow: () => void
  testingRule?: number
  backToRule: () => void
}
export default function Scenarios({ doc, review, selected, select, change, locked, pending, run, flow, testingRule, backToRule }: Props) {
  const { scenarios, policy } = doc
  const suggestions=locked?[]:suggestedCases(doc)
  const [editing,setEditing] = useState(false)
  const [search,setSearch] = useState('')
  const i = Math.max(0,scenarios.findIndex(s => s.id === selected))
  const s = scenarios[i]
  const row = pending ? undefined : review.proposed[i]
  const actual = row?.actual
  const rule = testingRule == null ? undefined : policy.levelDetermination?.rules?.[testingRule]
  const levels = Object.keys(policy.levelRules)
  const attributes = new Set((policy.levelDetermination?.rules || []).flatMap(rule =>
    [rule, ...rule.alternatives || []].flatMap(g => (g.conditions || []).map(c => c.key).filter((key): key is string => !!key))))
  Object.keys(s?.attributes || {}).forEach(key => attributes.add(key))
  function add(copy?: Scenario) {
    const id = makeId()
    const next: Scenario = copy ? { ...copy, title: copy.title + ' copy', id } : rule ? { ...exampleForRule(rule), id } : {
      id, title: 'New scenario', signals: {}, requirementId: '', active: true,
      primaryAni: true, requestedLevel: levels[0],
    }
    change({ ...doc, scenarios: [...scenarios,next] })
    select(id)
    setEditing(true)
    setSearch('')
  }
  function update(patch: Partial<Scenario>) {
    change({ ...doc, scenarios: scenarios.map(item => item === s ? { ...s, ...patch } : item) })
  }
  function setSignal(code: string, value: string) {
    const signals = {...s.signals}
    if (value) signals[code] = value
    else delete signals[code]
    update({signals})
  }
  return <div className="split">
    <div className="box pad stack">
      <div className="line"><h2>Scenarios</h2>{!rule && <button className="secondary push" onClick={() => add()} disabled={locked}><Plus/>New</button>}</div>
      {!rule&&!!suggestions.length&&<details><summary>Suggested scenarios · {suggestions.length}</summary>
        <small>Check inputs and define the expected outcome for each example you add.</small>
        {suggestions.map(example=><button className="link mt-2" key={example.title} onClick={()=>{
          change({...doc,scenarios:[...scenarios,example]});select(example.id);setEditing(true);setSearch('')
        }}><Plus/>{example.title}</button>)}
      </details>}
      <input aria-label="Search scenarios" placeholder="Search name or requirement ID" value={search} onChange={e => setSearch(e.target.value)}/>
      {scenarios.map((item,n) => {
        if (!((item.title || '') + ' ' + (item.requirementId || '')).toLowerCase().includes(search.toLowerCase())) return null
        const status = scenarioStatus(pending ? undefined : review.proposed[n])
        return <button key={item.id} className="choice" aria-pressed={n === i} onClick={() => { select(item.id); setEditing(false) }}>
          <span><strong>{item.title || 'Untitled'}</strong><small>{item.requirementId}</small></span>
          <span className={'pill push ' + status}>{status}</span>
        </button>
      })}
      {rule && <button className="link" onClick={backToRule}>Back to decision rule</button>}
      {rule && !locked && <button className="secondary" onClick={()=>add()}>Create example for {rule.description || 'this rule'}</button>}
      {!scenarios.length && <p className="sub">Add a synthetic customer to test this brand.</p>}
      <button className="primary" disabled={pending || !scenarios.length} onClick={run}><Play/>Run scenarios</button>
    </div>
    {s ? <section className="box pad stack">
      <div className="line"><h2>{s.title}</h2><span className="grow"/>
        <button className="secondary" onClick={() => setEditing(!editing)}>{editing ? 'View results' : locked ? 'View inputs' : 'Edit inputs'}</button>
        {!locked && <><button className="icon" title="Duplicate scenario" onClick={() => add(s)}><Copy/></button>
        <button className="icon danger" title="Delete scenario" onClick={() => {
          if (confirm('Remove this scenario from the draft?')) change({ ...doc, scenarios: scenarios.filter(item => item !== s) })
        }}><Trash2/></button></>}
      </div>
      {rule && <div className="interpret">Testing {rule.description || 'rule ' + (testingRule!+1)} · {actual && (rule.ruleId ? rule.ruleId === actual.ruleId : row?.selectionReason?.includes('"' + rule.description + '"')) ? 'Matched first' : 'Inspect the selected rule below'}</div>}
      {editing && <fieldset disabled={locked} className="inset stack">
        <div className="fields">
          <label className="field">Scenario name<input value={s.title} onChange={e => update({ title:e.target.value })}/></label>
          <label className="field">Requirement ID<input value={s.requirementId || ''} onChange={e => update({ requirementId:e.target.value })}/></label>
          <label className="field">Account status<select value={s.active === false ? 'inactive' : 'active'} onChange={e => update({active:e.target.value === 'active'})}><option value="active">Active</option><option value="inactive">Inactive</option></select></label>
          <label className="field">Calling number<select value={s.primaryAni === false ? 'other' : 'primary'} onChange={e => update({primaryAni:e.target.value === 'primary'})}><option value="primary">Primary</option><option value="other">Other matched number</option></select></label>
          {!policy.identificationOnly && !policy.levelDetermination && <label className="field">Requested target<select value={s.requestedLevel || ''} onChange={e => update({requestedLevel:e.target.value})}><option value="">Choose level</option>{levels.map(l => <option key={l} value={l}>{label(l)}</option>)}</select></label>}
          {[...attributes].map(key => <label className="field" key={key}>{label(key)}<input value={s.attributes?.[key] || ''} onChange={e => update({attributes:{ ...s.attributes,[key]:e.target.value }})}/></label>)}
          {review.factors.map(f => <label key={f.code} className="field">{f.label || f.code}
            {f.valueType === 'ENUMERATED' ? <select value={s.signals[f.code] || ''} onChange={e => setSignal(f.code,e.target.value)}>
              <option value="">Missing {f.defaultValue && '· defaults to ' + f.defaultValue}</option>
              {f.allowedValues?.map(v => <option key={v}>{v}</option>)}</select> :
              <input type="number" step="any" value={s.signals[f.code] ?? ''} placeholder={'Default ' + (f.defaultValue ?? 'missing')} onChange={e => setSignal(f.code,e.target.value)}/>}
          </label>)}
        </div>
        <details><summary>Customer preferences and simulated failures</summary>
          <p className="sub">Enter the number of failed checks before success. Use synthetic data only.</p>
          {policy.levelDetermination && <label className="field">Maximum level<select value={s.preferences?.maxAllowedLevel || ''} onChange={e => update({preferences:{...s.preferences,maxAllowedLevel:e.target.value || null}})}><option value="">No cap</option>{levels.map(l => <option key={l} value={l}>{label(l)}</option>)}</select></label>}
          {Object.entries(review.tokens).map(([code,name]) => {
            const blocked = s.preferences?.blockedTokens || []
            return <div className="line mt-2" key={code}><span>{name}</span>
              <label className="push"><input type="checkbox" checked={blocked.includes(code)} onChange={e => update({preferences:{...s.preferences,blockedTokens:e.target.checked ? [...blocked,code] : blocked.filter(t => t !== code)}})}/> Block</label>
              <input style={{width:80}} aria-label={'Failures for '+name} type="number" min="0" max="100" value={s.failures?.[code] ?? 0} onChange={e => update({failures:{...s.failures,[code]:Number(e.target.value)}})}/>
            </div>
          })}
        </details>
        <Expectation policy={policy} review={review} value={s.expected} change={expected=>update({expected})}/>
      </fieldset>}
      {row?.error && <p className="alert">{row.error}</p>}
      {row && actual && <>
        <div className="interpret stack" aria-live="polite">
          <div className="line"><strong>{outcomeText(actual)}</strong><span className={'pill '+scenarioStatus(row)}>{scenarioStatus(row)}</span></div>
          <p>{explain(row, review)}</p>
          <div className="line"><b>Prompts</b>{steps(actual.prompts)}</div>
          <button className="link" onClick={flow}>Trace on flow <ArrowRight/></button>
        </div>
        <div className="line">{Object.entries(row.resolvedSignals?.values || {}).map(([key,value]) =>
          <span key={key} className="tag">{label(key)} · {value}{row.resolvedSignals?.sources[key] === 'DEFAULT' && ' (default)'}</span>)}</div>
        <Comparison draft={row} published={review.published[i]}/>
        {!locked && <div className="line">
          <button className="secondary" onClick={() => {
            if (confirm('Use the displayed draft outcome, prompts and rule references as the expected result for this scenario?')) update({expected:actual})
          }}><CheckCircle2/>{s.expected ? 'Use draft as expectation' : 'Use preview as expectation'}</button>
          {s.expected && !row.passed && <span className="danger line"><CircleAlert/>Expected outcome differs</span>}
        </div>}
      </>}
      {pending && <p role="status">Updating preview…</p>}
      <p className="sub">This preview starts with one matched customer. It uses synthetic verification results. The call simulator runs published policies through the IVR API.</p>
    </section> : <div className="box pad">Add a customer example and record the outcome required by the business.</div>}
  </div>
}
