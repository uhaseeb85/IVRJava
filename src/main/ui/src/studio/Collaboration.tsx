import { useEffect, useRef } from 'react'
import type { Member } from '../lib/staff'
import { label, timeLabel } from '../lib/policyReview'
import type { ReleaseProps } from './Review'

type Props = ReleaseProps & { me: Member }
export function Discussion({ review, me, act, disabled, thread }: Props & { thread?: string }) {
  const p = review.request!
  const selected = useRef<HTMLDivElement>(null)
  useEffect(() => {
    selected.current?.focus({ preventScroll: true })
    selected.current?.scrollIntoView({ block: 'center' })
  }, [thread])
  const policy = review.workspace.draft!
  const canComment = review.actions?.includes('COMMENT')
  const contexts = [
    'General',
    ...(policy.levelDetermination?.rules || []).map(
      (r, i) => 'Rule ' + (i + 1) + ' · ' + (r.description || r.ruleId || '') + ' ' + (r.requirementId || ''),
    ),
    ...Object.entries(policy.levelRules || {}).flatMap(([level, rule]) => [
      label(level),
      ...rule.paths.flatMap((path) => [
        label(level) + ' · ' + path.description,
        ...path.requiredTokens.map((t) => label(level) + ' · ' + path.description + ' · ' + label(t)),
      ]),
    ]),
    ...review.factors.map((f) => 'Risk · ' + f.label),
    ...review.workspace.scenarios.map((s) => 'Test · ' + s.title),
  ]
  return (
    <div className="stack">
      {thread && !p.threads.some((t) => t.id === thread) && (
        <p className="alert">This discussion link is no longer available.</p>
      )}
      {canComment && (
        <form
          className="box pad stack"
          onSubmit={async (e) => {
            e.preventDefault()
            const form = e.currentTarget,
              data = new FormData(form)
            if (
              await act('COMMENT', {
                context: data.get('context'),
                blocking: data.has('blocking'),
                note: data.get('note'),
              })
            )
              form.reset()
          }}
        >
          <h2>Start a discussion</h2>
          <label className="field">
            About
            <select name="context">
              {contexts.map((name, i) => (
                <option key={i}>{name}</option>
              ))}
            </select>
          </label>
          <label className="field">
            Comment
            <textarea
              name="note"
              rows={3}
              required
              placeholder="Describe the issue. Use @email to mention a teammate. Use synthetic examples only."
            />
          </label>
          <div className="line">
            <label>
              <input type="checkbox" name="blocking" /> Block approval until resolved
            </label>
            <select
              aria-label="Mention teammate"
              defaultValue=""
              onChange={(e) => {
                const field = e.target.form!.elements.namedItem('note') as HTMLTextAreaElement
                if (e.target.value) field.value += ' @' + e.target.value + ' '
                e.target.value = ''
                field.focus()
              }}
            >
              <option value="">Mention teammate</option>
              {review.participants?.map((email) => <option key={email}>{email}</option>)}
            </select>
            <button disabled={disabled} className="primary push">
              Post comment
            </button>
          </div>
        </form>
      )}
      {!p.threads.length && <p className="box pad sub">No discussions on this request.</p>}
      {[...p.threads].reverse().map((t) => (
        <div
          className={'box pad stack' + (t.id === thread ? ' selected-thread' : '')}
          key={t.id}
          ref={t.id === thread ? selected : undefined}
          tabIndex={t.id === thread ? -1 : undefined}
        >
          <div className="line">
            <strong>{t.context}</strong>
            <small>r{t.revision}</small>
            <span className={'pill ' + (t.resolved ? 'Pass' : 'changed')}>
              {t.resolved ? 'Resolved' : t.blocking ? 'Blocking' : 'Open'}
            </span>
            {canComment &&
              (me.email === t.author || me.role === 'ADMIN' || (!t.blocking && me.role === 'DEVELOPER')) && (
                <button
                  className="secondary push"
                  disabled={disabled}
                  onClick={() => act('COMMENT', { thread: t.id })}
                >
                  {t.resolved ? 'Reopen' : 'Resolve'}
                </button>
              )}
          </div>
          {t.replies.map((r, i) => (
            <div key={i} className="row-border">
              <small>
                {r.author} · {timeLabel(r.date)}
              </small>
              <p>{r.text}</p>
            </div>
          ))}
          {canComment && !t.resolved && (
            <form
              className="line"
              onSubmit={async (e) => {
                e.preventDefault()
                const form = e.currentTarget
                const note = String(new FormData(form).get('reply') || '').trim()
                if (note && (await act('COMMENT', { thread: t.id, note }))) form.reset()
              }}
            >
              <input
                name="reply"
                aria-label="Reply"
                placeholder="Reply to this discussion"
                required
                className="grow"
              />
              <button className="secondary" disabled={disabled}>
                Reply
              </button>
            </form>
          )}
        </div>
      ))}
    </div>
  )
}
