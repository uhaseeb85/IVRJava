import { useState } from 'react'
import { CheckCircle } from 'lucide-react'
import type { ReleaseProps } from './Review'
import { decisionLabels, type ReviewAction } from '../domain/workflow/actions'

export function Decision({ review, disabled, act, issues }: ReleaseProps & { issues: string[] }) {
  const proposal = review.request!
  const [note, setNote] = useState('')
  const [assignee, setAssignee] = useState(proposal.assignee || '')
  const [title, setTitle] = useState(proposal.title)
  const [priority, setPriority] = useState(proposal.priority)
  const allowed = review.actions || []
  const blocking = proposal.threads.some((t) => t.blocking && !t.resolved)
  const canEdit = allowed.includes('DETAILS')
  const options = (Object.keys(decisionLabels) as (keyof typeof decisionLabels)[]).filter((k) =>
    allowed.includes(k),
  )
  const reason = ['REVISE', 'RETURN', 'WITHDRAW', 'REJECT']
  async function perform(action: ReviewAction) {
    if (
      action === 'PUBLISH' &&
      !confirm(
        'Activate ' +
          proposal.brand +
          ' v' +
          (proposal.base + 1) +
          ' in ' +
          review.environment +
          ' for new calls? Current sessions keep their original policy.',
      )
    )
      return
    if (
      action === 'REBASE' &&
      !confirm(
        'Keep this proposal against the latest live version? Check for changes to merge before resubmitting. All approvals will be cleared.',
      )
    )
      return
    if (
      (action === 'REJECT' || action === 'WITHDRAW') &&
      !confirm(decisionLabels[action] + ' ' + proposal.id + '? Its history will be retained.')
    )
      return
    if (await act(action, { note, assignee, title, priority })) setNote('')
  }
  return (
    <div className="box pad stack">
      <div className="line">
        <h2>Review decision</h2>
        <span className="pill push">{review.environment}</span>
      </div>
      <div className="fields">
        <div>
          <strong>Business sign-off</strong>
          <small>{proposal.business || 'Pending'}</small>
        </div>
        <div>
          <strong>Technical sign-off</strong>
          <small>{proposal.technical || 'Pending'}</small>
        </div>
        <div>
          <strong>Policy revision</strong>
          <small>
            r{proposal.content} · {proposal.editor}
          </small>
        </div>
      </div>
      {canEdit && (
        <details>
          <summary>Request title and priority</summary>
          <div className="fields mt-3">
            <label className="field">
              Title
              <input value={title} onChange={(e) => setTitle(e.target.value)} />
            </label>
            <label className="field">
              Priority
              <select value={priority} onChange={(e) => setPriority(e.target.value)}>
                {['Normal', 'High', 'Urgent'].map((x) => (
                  <option key={x}>{x}</option>
                ))}
              </select>
            </label>
          </div>
          <button
            className="secondary mt-3"
            disabled={!title.trim() || disabled}
            onClick={() => perform('DETAILS')}
          >
            Save details
          </button>
        </details>
      )}
      {allowed.includes('ASSIGN') && (
        <div className="line">
          <select aria-label="Reviewer" value={assignee} onChange={(e) => setAssignee(e.target.value)}>
            <option value="">Choose reviewer</option>
            {review.reviewers?.map((email) => <option key={email}>{email}</option>)}
          </select>
          <button
            className="secondary"
            disabled={disabled || !assignee || assignee === proposal.assignee}
            onClick={() => perform('ASSIGN')}
          >
            Assign reviewer
          </button>
        </div>
      )}
      {allowed.includes('PUBLISH') && (
        <div className="interpret">
          <strong>
            Activate {proposal.brand} · v{proposal.base + 1}
          </strong>
          <p>
            {review.proposed.filter((r) => r.passed).length} of {review.proposed.length} scenarios pass.
            Configuration, token validators and approvals are checked again on activation.
          </p>
          <p>New calls use this version. Current calls keep their original policy.</p>
        </div>
      )}
      {options.length > 0 && (
        <>
          {blocking && (
            <p className="danger">
              Resolve the blocking discussion before submitting, approving or activating.
            </p>
          )}
          {issues.map((issue) => (
            <p className="danger" key={issue}>
              {issue}
            </p>
          ))}
          <label className="field">
            Decision note
            <textarea
              rows={2}
              value={note}
              onChange={(e) => setNote(e.target.value)}
              placeholder="Required when requesting changes, rejecting or withdrawing"
            />
          </label>
          <div className="line">
            {options.map((action) => {
              const gated = ['SUBMIT', 'PROPOSE', 'ACCEPT', 'APPROVE', 'PUBLISH'].includes(action)
              return (
                <button
                  className={gated || action === 'CLAIM' ? 'primary' : 'secondary'}
                  key={action}
                  disabled={
                    disabled ||
                    (gated && (issues.length > 0 || blocking)) ||
                    (action === 'CONFIRM' && !!review.pendingReaders?.length) ||
                    (reason.includes(action) && !note.trim())
                  }
                  onClick={() => perform(action)}
                >
                  {decisionLabels[action]}
                </button>
              )
            })}
          </div>
        </>
      )}
      {proposal.status === 'LIVE' && (
        <a className="link" href={'#overview/' + encodeURIComponent(proposal.brand)}>
          <CheckCircle />
          View current release
        </a>
      )}
    </div>
  )
}
