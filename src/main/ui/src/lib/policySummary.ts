import type { AuthPath, BrandConfig } from '../domain/policy/types'
import { describeRisk, describeRule, label } from './policyReview.ts'
import { isEmptyGroup } from './api.ts'

export type PolicyChange = {label:string; from:string; to:string; page:string; section?:string}

export function summarizePolicy(before:BrandConfig|undefined, after:BrandConfig):PolicyChange[] {
  const changes:PolicyChange[]=[]
  const add=(label:string,from:string,to:string,page:string,section?:string)=>{
    if(from!==to) changes.push({label,from,to,page,section})
  }
  const describeStart=(policy?:BrandConfig)=>{
    if (!policy) return '—'
    if (policy.identificationOnly) return 'Identify the caller'
    if (!policy.levelDetermination) return 'The IVR supplies the target level'
    return 'First matching rule, otherwise '+label(policy.levelDetermination.defaultLevel)
  }
  const conditions=(path:AuthPath)=>isEmptyGroup(path.riskConditions)?'Always eligible':describeRisk(path.riskConditions)
  const tokens=(list:string[])=>list.map(label).join(' → ')||'No tokens'
  const backups=(path:AuthPath)=>Object.entries(path.backupTokens||{}).sort(([a],[b])=>a.localeCompare(b))
    .map(([required,choices])=>label(required)+': '+choices.map(label).join(', ')).join(' · ')||'No backup tokens'
  const waivers=(path:AuthPath)=>(path.riskWaivers||[]).map(waiver=>
    'Skip '+waiver.waivedTokens.map(label).join(', ')+' when '+(isEmptyGroup(waiver.when)?'always':describeRisk(waiver.when))).join(' · ')||'No token waivers'
  add('Starting level',describeStart(before),describeStart(after),'rules')
  const orderedRules=(policy?:BrandConfig)=>policy?.levelDetermination?.rules?.map(describeRule).join(' · ')||'No decision rules'
  add('Decision rule order and conditions',orderedRules(before),orderedRules(after),'rules')
  const riskFallback=(policy?:BrandConfig)=>!policy?'—':policy.risk?.onUnmetRequirement==='REDIRECT_TO_AGENT'
    ?'Transfer to an agent':'Cap at the highest eligible level'
  add('When a level’s risk requirements are unmet',riskFallback(before),riskFallback(after),'signals')
  const oldSignals=before?.risk?.factors||[]
  const newSignals=after.risk?.factors||[]
  for (const code of new Set([...oldSignals,...newSignals].map(signal=>signal.code))) {
    const old=oldSignals.find(signal=>signal.code===code)
    const next=newSignals.find(signal=>signal.code===code)
    const describe=(signal:typeof old)=>!signal?'Signal unavailable':[
      signal.allowedValues?.join(', ') || ('Range '+(signal.minValue??'unbounded')+' to '+(signal.maxValue??'unbounded')),
      signal.defaultValue==null?'No default when missing':'Default when missing: '+signal.defaultValue,
    ].join(' · ')
    add((next?.label||old?.label||label(code))+' signal',describe(old),describe(next),'signals')
  }
  for (const level of new Set([...Object.keys(before?.levelRules||{}),...Object.keys(after.levelRules||{})])) {
    const old=before?.levelRules?.[level]
    const next=after.levelRules?.[level]
    const describe=(rule:typeof old)=>rule
      ? rule.paths.map((path,i)=>path.description||'Path '+(i+1)).join(' → ')||'No paths'
      : 'Level unavailable'
    const levelName=level==='NONE'?'Identification':label(level)
    add(levelName+' path order',describe(old),describe(next),'library',level)
    const attempts=(rule:typeof old)=>rule
      ? [rule.maxRetriesPerToken+' attempts by default', ...Object.entries(rule.tokenRetryLimits||{}).sort(([a],[b])=>a.localeCompare(b))
        .map(([token,count])=>label(token)+': '+count+' attempts')].join(' · ')
      : 'Level unavailable'
    add(levelName+' retry limits',attempts(old),attempts(next),'library',level)
    const lockout=(rule:typeof old)=>rule?.lockoutSeconds?rule.lockoutSeconds+' seconds':'No lockout delay'
    add(levelName+' lockout delay',lockout(old),lockout(next),'library',level)
    if (!isEmptyGroup(old?.riskRequirements)||!isEmptyGroup(next?.riskRequirements)) {
      add(levelName+' requirements',describeRisk(old?.riskRequirements),
        describeRisk(next?.riskRequirements),'library',level)
    }
    const previousPaths=new Map((old?.paths||[]).map((path,index)=>[path.pathId||'position-'+index,path]))
    const proposedPaths=new Map((next?.paths||[]).map((path,index)=>[path.pathId||'position-'+index,path]))
    for (const id of new Set([...previousPaths.keys(),...proposedPaths.keys()])) {
      const previous=previousPaths.get(id)
      const proposed=proposedPaths.get(id)
      const name=levelName+' · '+(proposed?.description||previous?.description||'Verification path')
      add(name+' · Required tokens',previous?tokens(previous.requiredTokens):'Path unavailable',
        proposed?tokens(proposed.requiredTokens):'Path unavailable','library',level)
      add(name+' · Backup tokens',previous?backups(previous):'No backup tokens',
        proposed?backups(proposed):'No backup tokens','library',level)
      add(name+' · Risk conditions',previous?conditions(previous):'Always eligible',
        proposed?conditions(proposed):'Always eligible','library',level)
      add(name+' · Token waivers',previous?waivers(previous):'No token waivers',
        proposed?waivers(proposed):'No token waivers','library',level)
    }
  }
  return changes
}
