import { X } from 'lucide-react'
import { label, type PolicyOutcome, type Review } from '../lib/policyReview'
import type { BrandConfig } from '../domain/policy/types'
import { tokenLabel } from '../lib/ivrMeta'

interface Props {
  policy: BrandConfig
  review: Review
  value?: PolicyOutcome | null
  change: (value: PolicyOutcome | null) => void
}

export default function Expectation({policy, review, value, change}: Props) {
  const initial = policy.identificationOnly ? 'NONE' : policy.levelDetermination?.defaultLevel || Object.keys(policy.levelRules)[0] || 'NONE'
  const paths = Object.values(policy.levelRules).flatMap(level => level.paths)
  const waivers = paths.flatMap(path => path.riskWaivers || [])
  const rules = policy.levelDetermination?.rules || []
  if (!value) return <button className="secondary" onClick={() => change({
    selectedLevel:initial, effectiveTarget:initial, achievedLevel:initial, status:'AUTHENTICATED',
    prompts:[], ruleId:null, pathId:null, waiverIds:[],
  })}>Define expected result</button>
  const update = (patch: Partial<PolicyOutcome>) => change({ ...value,...patch })
  const levelFields = [['selectedLevel','Selected level'],['effectiveTarget','Effective target'],['achievedLevel','Achieved level']] as const
  const refs = [
    ['ruleId','Expected rule', rules.map(r => ({ id:r.ruleId, name:r.description }))],
    ['pathId','Expected path', paths.map(p => ({ id:p.pathId, name:p.description }))],
  ] as const
  return <details>
    <summary>Expected result from the requirement</summary>
    <div className="stack mt-3">
      <div className="fields">
        {levelFields.map(([key,title]) => <label className="field" key={key}>{title}
          <select value={value[key] ?? ''} onChange={e=>update({[key]:e.target.value || null})}>
            {key === 'effectiveTarget' && <option value="">Blocked before collection</option>}
            {review.levels.map(l=><option key={l} value={l}>{label(l)}</option>)}
          </select>
        </label>)}
        <label className="field">Final status<select value={value.status} onChange={e=>update({status:e.target.value})}>
          {['AUTHENTICATED','REDIRECT_TO_AGENT','FAILED'].map(status=><option key={status} value={status}>{label(status)}</option>)}
        </select></label>
        {refs.map(([key,title,choices]) => <label key={key} className="field">{title}
          <select value={value[key] || ''} onChange={e=>update({[key]:e.target.value || null})}>
            <option value="">No reference</option>
            {value[key] && !choices.some(c=>c.id===value[key]) && <option value={value[key]!}>Removed · {value[key]}</option>}
            {choices.map(c=>c.id && <option value={c.id} key={c.id}>{c.name || c.id}</option>)}
          </select>
        </label>)}
      </div>
      <div className="line"><strong>Prompts in order</strong>
        {value.prompts.map((t,i)=><button key={i} className="tag" aria-label={'Remove prompt '+(i+1)+' '+tokenLabel(t)}
          onClick={()=>update({prompts:value.prompts.filter((_,n)=>n!==i)})}>{i+1}. {tokenLabel(t)} <X size={13}/></button>)}
        <select aria-label="Append expected prompt" value="" onChange={e=>update({prompts:[...value.prompts,e.target.value]})}>
          <option value="" disabled>Add prompt</option>
          {Object.entries(review.tokens).map(([id,name])=><option key={id} value={id}>{name}</option>)}
        </select>
      </div>
      <div className="line">{[...new Set([...waivers.flatMap(w=>w.waiverId ? [w.waiverId] : []), ...value.waiverIds])].map(id=>
        <label key={id}><input type="checkbox" checked={value.waiverIds.includes(id)} onChange={e=>update({
          waiverIds:e.target.checked ? [...value.waiverIds,id] : value.waiverIds.filter(w=>w!==id)
        })}/> Apply {waivers.find(w=>w.waiverId===id)?.description || id}</label>)}</div>
      <button className="link danger" onClick={()=>change(null)}>Clear expectation</button>
    </div>
  </details>
}
