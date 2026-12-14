import { History, RotateCcw } from 'lucide-react'
import { label, timeLabel } from '../lib/policyReview'
import { outcomeText } from './Scenarios'
import type { ReleaseProps } from './Review'

export function Versions({
  review,
  disabled,
  act,
  technical,
  unconfirmed,
}: ReleaseProps & { technical: boolean; unconfirmed: string }) {
  const w = review.workspace
  return (
    <div className="stack">
      {review.request && (
        <div className="box pad stack">
          <h2>Request history</h2>
          {review.history?.map((e) => (
            <div key={e.revision} className="row-border">
              <strong>
                {label(e.action)} · r{e.revision}
              </strong>
              <small>
                {e.actor} · {label(e.role)} · {timeLabel(e.occurred)} · Policy r{e.snapshot.content}
              </small>
              <p>{e.note}</p>
              {e.snapshot.tests && (
                <details>
                  <summary>Acceptance results · {e.snapshot.tests.length}</summary>
                  {e.snapshot.tests.map((r) => (
                    <p key={r.scenario.id}>
                      {r.scenario.title} · {outcomeText(r.actual)} · {r.passed ? 'Passed' : 'Failed'}
                    </p>
                  ))}
                </details>
              )}
            </div>
          ))}
        </div>
      )}
      <div className="box pad stack">
        <h2>Published versions</h2>
        {!w.versions.length && <p className="sub">Version 1 will appear here after publication.</p>}
        {[...w.versions].reverse().map((v, i) => (
          <div key={v.number} className="row-border">
            <div className="line">
              <History size={18} />
              <strong>Version {v.number}</strong>
              <small>{timeLabel(v.date)}</small>
              {i === 0 ? (
                <span className={'pill push ' + (unconfirmed ? 'changed' : 'Pass')}>
                  {unconfirmed || 'Live'}
                </span>
              ) : (
                <button
                  className="secondary push"
                  disabled={disabled || (!!w.draft && !review.request?.activated)}
                  onClick={() => act('RESTORE', { version: v.number })}
                >
                  <RotateCcw />
                  Start rollback request
                </button>
              )}
            </div>
            {technical ? (
              <details className="mt-2">
                <summary>Policy and scenarios</summary>
                <pre className="overflow-auto text-xs max-h-96">{JSON.stringify(v, null, 2)}</pre>
              </details>
            ) : (
              <small>
                {Object.keys(v.policy.levelRules || {}).length} levels · {v.scenarios.length} scenarios
              </small>
            )}
          </div>
        ))}
      </div>
      <div className="box pad stack">
        <h2>Activity</h2>
        {!w.events.length && <p className="sub">Review and publication events appear here.</p>}
        {[...w.events].reverse().map((e, i) => (
          <div key={i} className="row-border">
            <strong>
              {label(e.action)} · v{e.version}
            </strong>{' '}
            {e.reviewer}
            <small>{timeLabel(e.date)}</small>
            <p>{e.note}</p>
          </div>
        ))}
      </div>
    </div>
  )
}
