import { useEffect, useRef, useState } from 'react'
import { Minus, Plus, Maximize, GitBranch, UserRound, Fingerprint, ShieldCheck, Route, ChevronDown } from 'lucide-react'
import { describeRisk, label, type Review, type Scenario } from '../lib/policyReview'
import { isEmptyGroup } from '../lib/api'
import type { BrandConfig } from '../domain/policy/types'
import { steps, outcomeText } from './Scenarios'

interface FlowProps {
  technical: boolean
  policy: BrandConfig
  review: Review
  scenarios: Scenario[]
  scenario: string
  select: (value: string) => void
  edit: (section: string, ruleIndex?: number) => void
  pending: boolean
}
export default function Flow({ technical, policy, review, scenarios, scenario, select, edit, pending }: FlowProps) {
  const view = useRef<HTMLDivElement>(null)
  const pan = useRef<number[]>([])
  const [zoom,setZoom] = useState(1)
  const [collapsed,setCollapsed] = useState<string[]>([])
  const [trace,setTrace] = useState(true)
  const row = trace && !pending ? review.proposed.find(r => r.scenario.id === scenario) : undefined
  const actual = row?.actual
  const levels = policy.identificationOnly ? ['NONE'] : review.levels.filter(l => l !== 'NONE' && policy.levelRules[l])
  const heights = levels.map(l => collapsed.includes(l) ? 106 : Math.max(1,policy.levelRules[l]?.paths?.length || 0)*106)
  const height = Math.max(354, heights.reduce((a,b)=> a+b,0) + 60)
  const center = height/2
  const width = 922
  function fit() {
    if (view.current) setZoom(Math.max(.3, Math.min(1,(view.current.clientWidth-20)/width,(view.current.clientHeight-12)/height)))
  }
  useEffect(() => {
    const observer = new ResizeObserver(fit)
    if (view.current) observer.observe(view.current)
    return () => observer.disconnect()
  },[height])
  const selectedRule = policy.levelDetermination?.rules?.find(r => r.ruleId && r.ruleId === actual?.ruleId)
  const route = actual?.effectiveTarget
  function matchesPath(level: string, index: number) {
    if (level !== route || !actual) return false
    const paths = policy.levelRules[level]?.paths || []
    const matches = paths.filter(p => p.pathId ? p.pathId === actual.pathId : p.description === row?.pathDescription)
    return matches.length === 1 && matches[0] === paths[index]
  }
  const box = (x:number, y:number, title:string, subtitle:string, section:string, icon:React.ReactNode, active:boolean, tone:string) =>
    <button className={`node ${tone} ${active ? 'traced' : ''}`} style={{ left:x, top:y-39 }} onClick={() => edit(section, tone === 'decision' && selectedRule ? policy.levelDetermination?.rules?.indexOf(selectedRule) : undefined)}
      title={title + ' · ' + subtitle}>{icon}<span><strong>{title}</strong><small>{subtitle}</small></span></button>
  return <div className="box">
    <div className="line pad">
      <select aria-label="Highlight scenario" value={trace ? scenario : ''} onChange={e => {
        setTrace(!!e.target.value)
        if(e.target.value) select(e.target.value)
      }}><option value="">All routes</option>{scenarios.map(s => <option key={s.id} value={s.id}>{s.title}</option>)}</select>
      <div className="line push">
        <button className="icon" title="Zoom out" onClick={() => setZoom(Math.max(.3,zoom-.1))}><Minus/></button>
        <small>{Math.round(zoom*100)}%</small>
        <button className="icon" title="Zoom in" onClick={() => setZoom(Math.min(2,zoom+.1))}><Plus/></button>
        <button className="icon" title="Fit to screen" onClick={fit}><Maximize/></button>
      </div>
    </div>
    <div className="graph" ref={view} onPointerDown={e => {
      if ((e.target as HTMLElement).closest('button')) return
      const v = e.currentTarget
      pan.current = [e.clientX, e.clientY, v.scrollLeft, v.scrollTop]
      v.setPointerCapture(e.pointerId)
    }} onPointerMove={e => {
      const [x,y,left,top] = pan.current
      if (e.currentTarget.hasPointerCapture(e.pointerId) && pan.current.length) e.currentTarget.scrollTo(left+x-e.clientX, top+y-e.clientY)
    }} onLostPointerCapture={() => {pan.current=[]}}>
      <div style={{width:width*zoom,height:height*zoom,margin:'auto',flexShrink:0,overflow:'hidden'}}>
        <div style={{width,height,transform:'scale('+zoom+')',transformOrigin:'top left',position:'relative'}}>
          <svg aria-hidden="true" width={width} height={height} className="edges">
            <path className={actual ? 'lit' : ''} d={`M196 ${center} H239`}/>
            {levels.map((l,index) => {
              const start = 30 + heights.slice(0,index).reduce((a,b) => a+b,0)
              const mid = start+heights[index]/2
              return <g key={l}>
                <path className={route === l ? 'lit' : ''} d={`M420 ${center} C468 ${center} 453 ${mid} 496 ${mid}`}/>
                {Array.from({length:heights[index]/106},(_,k) => <path key={k} className={matchesPath(l,k) || (collapsed.includes(l) && route === l) ? 'lit' : ''} d={`M677 ${mid} C707 ${mid} 699 ${start+k*106+53} 724 ${start+k*106+53}`}/>)}
              </g>
            })}
          </svg>
          {box(15,center,'Customer',policy.identificationOnly ? 'Identification only' : 'Matched account','rules',<UserRound/>,!!actual,'')}
          {box(239,center,technical ? 'levelDetermination' : 'Select level',selectedRule?.description || (policy.identificationOnly ? 'Identity' : policy.levelDetermination ? 'First matching rule' : 'IVR target'),'rules',<GitBranch/>,!!actual,'decision')}
          {levels.map((l,index) => {
            const start = 30 + heights.slice(0,index).reduce((a,b)=>a+b,0)
            const mid = start+heights[index]/2
            const rule = policy.levelRules[l]
            const paths = rule?.paths || []
            const folded = collapsed.includes(l)
            const gate = isEmptyGroup(rule?.riskRequirements) ? 'No risk gate' : describeRisk(rule?.riskRequirements)
            return <div key={l}>
              {box(496,mid,l === 'NONE' ? 'Identity' : label(l),technical ? l : gate,l,<ShieldCheck/>,route === l,'level')}
              {paths.length > 1 && <button className="fold" style={{left:525,top:mid+40}} onClick={() => setCollapsed(folded ? collapsed.filter(v => v!==l) : [...collapsed,l])}>
                {folded ? 'Expand' : 'Collapse'} paths <ChevronDown size={13}/></button>}
              {folded || !paths.length ? box(724,mid,paths.length ? paths.length+' paths' : 'Identity resolved',paths.length ? 'Edit paths' : 'No prompts',l,<Route/>,route===l,'path') :
                paths.map((path,k) => {
                  const hit = matchesPath(l,k)
                  return <div key={k}>{box(724,start+k*106+53,technical ? path.pathId || 'path['+k+']' : path.description || (k ? 'Alternative '+k : 'Primary route'),
                    hit && actual ? steps(actual.prompts) : (!isEmptyGroup(path.riskConditions) ? describeRisk(path.riskConditions) : steps(path.requiredTokens)),l,<Fingerprint/>,!!hit,'path')}</div>
                })}
            </div>
          })}
        </div>
      </div>
    </div>
    <div className="pad line">{actual ? <><strong>{label(actual.selectedLevel)} → {outcomeText(actual)}</strong>
      <span className="sub">{steps(actual.prompts)}</span><button className="link push" onClick={() => edit('scenarios')}>Inspect journey</button></> :
      <p className="sub">{row?.error || 'Select a node to edit its policy. Drag the canvas to pan.'}</p>}</div>
  </div>
}
