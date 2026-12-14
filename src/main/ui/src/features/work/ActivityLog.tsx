import { useState } from 'react'
import { ArrowRight, CheckCheck } from 'lucide-react'
import { call, requestLink, type Activity } from '../../lib/staff'
import { label, timeLabel } from '../../lib/policyReview'

export function ActivityLog({
  rows,
  inbox,
  refresh,
}: {
  rows: Activity[]
  inbox: boolean
  refresh: () => void
}) {
  const [search, setSearch] = useState('')
  const [error, setError] = useState('')
  const filtered = rows.filter((row) =>
    [row.ticket, row.actor, row.brand, row.action, row.note]
      .join(' ')
      .toLowerCase()
      .includes(search.toLowerCase()),
  )
  return (
    <section className="studio">
      <div className="line">
        <h1>{inbox ? 'Notifications' : 'Activity history'}</h1>
        <input
          className="push"
          aria-label="Search activity"
          placeholder="Search activity"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
        />
        {inbox && rows.some((r) => !r.seen) && (
          <button
            className="secondary"
            onClick={async () => {
              try {
                await call('staff/seen/' + rows[0].id, {})
                refresh()
              } catch (e) {
                setError(e instanceof Error ? e.message : 'Request failed.')
              }
            }}
          >
            <CheckCheck />
            Mark all read
          </button>
        )}
      </div>
      {error && <p className="alert">{error}</p>}
      <div className="box">
        {!filtered.length && <p className="pad sub">No activity to show.</p>}
        {filtered.map((r) => (
          <a
            className="ticket-row"
            href={
              r.ticket
                ? requestLink(r.ticket, r.brand, r.action === 'COMMENT' ? 'discussion' : 'impact', {
                    thread: r.thread,
                  })
                : '#users'
            }
            key={r.id}
            onClick={() => {
              if (inbox && !r.seen)
                void call('staff/seen/' + r.id + '?only=true', {})
                  .then(refresh)
                  .catch((e) => setError(String(e)))
            }}
          >
            <div>
              <strong>
                {inbox && !r.seen ? '● ' : ''}
                {label(r.action)} · {r.ticket || 'Account access'}
              </strong>
              <small>
                {r.brand} {r.note}
              </small>
            </div>
            <div>
              {r.actor}
              <small>
                {label(r.role)} {r.revision ? ' · r' + r.revision : ''}
              </small>
            </div>
            <small>{timeLabel(r.occurred)}</small>
            <ArrowRight size={16} />
          </a>
        ))}
      </div>
    </section>
  )
}
