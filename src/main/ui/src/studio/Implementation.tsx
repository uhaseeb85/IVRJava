import { Code2, Download } from 'lucide-react'
import type { Document, Review } from '../lib/policyReview'

interface Props {
  doc: Document
  review: Review
  page: string
  selectedRule: number
  scenario: string
  pending: boolean
}

export default function Implementation({doc,review,page,selectedRule,scenario,pending}: Props) {
  const {policy,scenarios} = doc
  const {workspace} = review
  const current = workspace.versions.at(-1)
  const version=review.request?.activated || ((current?.number || 0) + (workspace.draft || pending ? 1 : 0))
  const stage=review.request?.status||workspace.stage
  const rule = policy.levelDetermination?.rules?.[selectedRule]
  const result = pending ? undefined : review.proposed.find(r=>r.scenario.id === scenario)
  const focus = page === 'rules' && rule ? {
    location:'levelDetermination.rules[' + selectedRule + ']',
    data:rule,
  } : (page === 'scenarios' || page === 'flow') && result ? {
    location:'Scenario · '+result.scenario.title,
    data:result,
  } : { location:'Brand configuration', data:policy }

  function download() {
    const bundle = {
      brandId:policy.brandId, version, revision:workspace.revision, stage, request:review.request?.id,
      policy, scenarios, results:review.proposed, issues:review.issues,
    }
    const url = URL.createObjectURL(new Blob([JSON.stringify(bundle,null,2)], {type:'application/json'}))
    const anchor = document.createElement('a')
    anchor.download = policy.brandId+'-v'+version+'-'+stage.toLowerCase()+'.json'
    anchor.href = url
    anchor.click()
    URL.revokeObjectURL(url)
  }

  return <section className="box pad stack implementation">
    <div className="line">
      <Code2 size={18}/><strong>Implementation details</strong>
      <code>Revision {workspace.revision}</code>
      <button className="secondary push" disabled={pending} onClick={download}><Download/>Export policy &amp; tests</button>
    </div>
    <details>
      <summary>{focus.location}</summary>
      <pre className="overflow-auto text-xs max-h-72 mt-3">{JSON.stringify(focus.data,null,2)}</pre>
    </details>
    {page === 'rules' && rule && <p className="sub">
      {rule.requirementId || 'No requirement ID'} · {rule.ruleId || 'No rule ID'} · {rule.level} · {scenarios.filter(s=>s.requirementId && s.requirementId === rule.requirementId).length} scenarios linked by requirement
    </p>}
  </section>
}
