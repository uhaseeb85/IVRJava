import { useState } from 'react'
import { ArrowRight } from 'lucide-react'
import { outcomeChanged, label, type Action, type Review } from '../lib/policyReview'
import { Decision } from './Decision'
import { Comparison, outcomeText } from './Scenarios'
import { summarizePolicy } from '../lib/policySummary'
import { differences } from '../domain/policy/differences'

export interface ReleaseProps {
  review: Review
  disabled: boolean
  act: (action: Action, fields?: object) => Promise<boolean>
}

export function Impact({
  review,
  disabled,
  act,
  inspect,
  go,
  business,
}: ReleaseProps & {
  inspect: (id: string) => void
  go: (page: string, section?: string) => void
  business: boolean
}) {
  const p = review.request
  const [chosen, setCompare] = useState<string>()
  const compare = chosen || (business && p?.submitted && !review.outdated ? 'submitted' : 'live')
  const revisions = (review.history || []).filter((item) => item.snapshot.policy)
  const selected =
    compare === 'submitted' ? p?.submitted : compare === 'seen' ? review.lastSeen : Number(compare)
  const baseline = revisions.find((r) => r.revision === selected)?.snapshot
  const w = review.workspace
  const last = w.versions.at(-1)
  const nextVersion = (last?.number ?? 0) + 1
  const policy = w.draft || last!.policy
  const changed = review.proposed.filter((_, i) => outcomeChanged(review, i)).length
  const failures = review.proposed.filter((r) => !r.passed).length
  const changes = differences(baseline?.policy || last?.policy || {}, policy)
  const summary = summarizePolicy(baseline?.policy || last?.policy, policy)
  const cases = differences(baseline?.scenarios || last?.scenarios || [], w.scenarios)
  const changedPolicy =
    !last ||
    differences(last.policy, policy).length > 0 ||
    differences(last.scenarios, w.scenarios).length > 0
  const oldFailures = (review.regression || []).filter((r) => !r.passed)
  const paths = Object.values(policy.levelRules || {}).flatMap((l) => l.paths)
  const formatOnly = review.formatOnly?.filter((t) =>
    paths.some(
      (p) =>
        p.requiredTokens.some((code) => code === t) ||
        Object.values(p.backupTokens || {})
          .flat()
          .some((code) => code === t),
    ),
  )
  const validationIssues = [
    ...(w.outdated ? ['Compare the latest live policy and update the baseline.'] : []),
    ...(!changedPolicy && review.actions?.includes('SUBMIT')
      ? ['Make a policy or scenario change before submitting.']
      : []),
    ...(!w.scenarios.length ? ['Add a test scenario and its expected result.'] : []),
    ...(w.scenarios.some((s) => !s.title?.trim()) ? ['Name each acceptance scenario.'] : []),
    ...(failures ? ['Resolve failed or missing expectations in Test.'] : []),
    ...(review.issues.length ? ['Resolve the policy validation issues shown above.'] : []),
  ]
  const requirement = review.history?.find((event) => ['CREATE', 'RESTORE'].includes(event.action))?.note
  const awaitingConfirmation = p?.status === 'VERIFYING' || p?.status === 'ACTIVATING'
  const releaseTitle = p?.activated
    ? (awaitingConfirmation ? 'Installed v' : 'Activated v') + p.activated
    : last
      ? 'Version ' + last.number + (w.draft ? ' → ' + nextVersion : '')
      : 'First release · version 1'
  return (
    <div className="stack">
      {p && (
        <Decision
          key={p.id + ':' + p.status}
          review={review}
          disabled={disabled}
          act={act}
          issues={validationIssues}
        />
      )}
      {!!review.pendingReaders?.length && (
        <p className="alert">Waiting for runtime confirmation from {review.pendingReaders.join(', ')}.</p>
      )}
      {failures > 0 && (
        <div className="line">
          {review.proposed
            .filter((result) => !result.passed)
            .map((result) => (
              <button className="link" key={result.scenario.id} onClick={() => inspect(result.scenario.id)}>
                Inspect {result.scenario.title || 'untitled scenario'}
              </button>
            ))}
        </div>
      )}
      <div className="box pad stack">
        <div className="line">
          <h2>{releaseTitle}</h2>
          <span className="pill push">{label(p?.status || w.stage)}</span>
        </div>
        {requirement && requirement !== p?.title && (
          <p>
            <strong>Original request</strong> · {requirement}
          </p>
        )}
        {p && (
          <div className="line">
            <label>
              Compare fields with{' '}
              <select value={compare} onChange={(e) => setCompare(e.target.value)}>
                <option value="live">{last ? 'Current live version' : 'Empty starting point'}</option>
                {!!p.submitted && <option value="submitted">Submitted policy · r{p.submitted}</option>}
                {!!review.lastSeen && <option value="seen">My last review · r{review.lastSeen}</option>}
                {revisions.map((r) => (
                  <option value={r.revision} key={r.revision}>
                    r{r.revision} · {r.actor}
                  </option>
                ))}
              </select>
            </label>
            <button className="secondary push" disabled={disabled} onClick={() => act('SEEN')}>
              Mark r{p.content} reviewed
            </button>
          </div>
        )}
        <div className="metrics">
          <div>
            <strong>{changes.length}</strong>Policy changes
          </div>
          <div>
            <strong>{cases.length}</strong>Scenario edits
          </div>
          <div>
            <strong>{last ? changed : review.proposed.length}</strong>
            {last ? 'Changed journeys' : 'Test journeys'}
          </div>
          <div>
            <strong>{failures}</strong>Need review
          </div>
        </div>
        <section className="stack" aria-label="Policy behavior changes">
          <h3>{baseline || last ? 'What changed' : 'Proposed caller behavior'}</h3>
          {!summary.length && (
            <p className="sub">
              {changes.length
                ? 'Review the policy details below for changes such as labels and references.'
                : 'The policies match.'}
            </p>
          )}
          {summary.map(({ label, from, to, page, section }, index) => (
            <div className="row-border" key={label + '-' + index}>
              <strong>{label}</strong>
              <p>
                {(baseline || last) && (
                  <>
                    <span className="sub">Before</span> {from} ·{' '}
                  </>
                )}
                <span className="sub">Proposed</span> {to}
              </p>
              <button className="link" onClick={() => go(page, section)}>
                Open policy section
                <ArrowRight />
              </button>
            </div>
          ))}
        </section>
        <p className="sub">
          {last
            ? 'The same customer inputs run against both policies. Review changes to the acceptance criteria separately.'
            : 'This brand will become available to callers after publication.'}
        </p>
        {!w.scenarios.length && (
          <button className="link" onClick={() => go('scenarios')}>
            Add an acceptance scenario
            <ArrowRight />
          </button>
        )}
        {w.draft && !changedPolicy && (
          <p className="sub">The configuration and scenarios match the current release.</p>
        )}
        {w.scenarios.some((s) => !s.title?.trim()) && (
          <p className="alert">Give each scenario a name before submission.</p>
        )}
        {!business && !!formatOnly?.length && (
          <p className="alert">
            No backend lookup is bound for {formatOnly.map(label).join(', ')}. Scenario tests use simulated
            outcomes.
          </p>
        )}
        {Object.entries(policy.levelRules || {}).map(
          ([level, rule]) =>
            rule.paths.length === 1 && (
              <small key={level}>
                {label(level)} has a single path. Review what happens when attempts run out.
              </small>
            ),
        )}
        {!!review.regression?.length && (
          <details open={oldFailures.length > 0}>
            <summary>
              Published regression suite · {review.regression.length - oldFailures.length}/
              {review.regression.length} passing against this revision
            </summary>
            {oldFailures.map((r) => (
              <p className="danger" key={r.scenario.id}>
                {r.scenario.title} · {outcomeText(r.actual)} · previously expected{' '}
                {outcomeText(r.scenario.expected)}
              </p>
            ))}
          </details>
        )}
        {review.proposed.map((result, i) => (
          <details key={result.scenario.id} className="row-border">
            <summary>
              <span>
                {result.scenario.title} · {last && outcomeText(review.published[i]?.actual || null) + ' → '}
                {outcomeText(result.actual)}
              </span>
              {outcomeChanged(review, i) && <span className="pill changed ml-2">Changed</span>}
            </summary>
            <Comparison draft={result} published={review.published[i]} />
            <button className="link mt-3" onClick={() => inspect(result.scenario.id)}>
              Inspect scenario <ArrowRight />
            </button>
            {result.error && <p className="danger">{result.error}</p>}
          </details>
        ))}
        {[
          { title: 'Policy changes', rows: changes },
          { title: 'Scenario edits and expected results', rows: cases },
        ].map(({ title, rows }) => (
          <details key={title} open={!!last && !!rows.length && (!business || title.startsWith('Scenario'))}>
            <summary>
              {title} ({rows.length})
            </summary>
            {rows.map((change) => (
              <div key={change.path} className="row-border">
                <small>{change.path}</small>
                <div className="line break-all">
                  <span>{change.from}</span>
                  <ArrowRight size={14} />
                  <b>{change.to}</b>
                </div>
              </div>
            ))}
          </details>
        ))}
      </div>
      {!!policy.levelDetermination?.rules?.length && (
        <div className="box pad stack">
          <h2>Requirement coverage</h2>
          {policy.levelDetermination.rules.map((rule, i) => {
            const hits = review.proposed.filter((r) => !!rule.ruleId && rule.ruleId === r.actual?.ruleId)
            const linked = w.scenarios.filter(
              (s) => rule.requirementId && s.requirementId === rule.requirementId,
            )
            return (
              <div key={i} className="row-border">
                <strong>
                  {rule.requirementId || 'No requirement ID'} · {rule.description || 'Rule ' + (i + 1)}
                </strong>
                <small>
                  {label(rule.level)} · {linked.length} linked ·{' '}
                  {rule.ruleId
                    ? hits.length + ' exercised this rule'
                    : 'Add a rule ID for runtime traceability'}
                </small>
                {hits.map((r) => (
                  <button className="link" key={r.scenario.id} onClick={() => inspect(r.scenario.id)}>
                    {r.scenario.title} → {r.pathDescription || label(r.actual?.achievedLevel)}
                  </button>
                ))}
              </div>
            )
          })}
        </div>
      )}
    </div>
  )
}

export { Versions } from './Versions'
