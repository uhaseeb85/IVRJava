import { useState } from 'react'
import { ArrowRight, CheckCheck, RefreshCw } from 'lucide-react'
import { finished, type Member, type Ticket } from '../lib/staff'
import { label } from '../lib/policyReview'
import { requestTask } from '../lib/requestTask'
import { RequestRow } from '../features/work/RequestRow'

const releases = new Set(['APPROVED', 'ACTIVATING', 'VERIFYING', 'FAILED', 'LIVE'])

export function Work({
  me,
  tickets,
  deployment,
  refresh,
}: {
  me: Member
  tickets: Ticket[]
  deployment: boolean
  refresh: () => void
}) {
  const business = me.role === 'BUSINESS'
  const base = deployment ? '#deployments' : '#requests'
  const params = new URLSearchParams(location.hash.split('?')[1])
  const [search, setSearch] = useState(params.get('q') || '')
  const [brand, setBrand] = useState(params.get('brand') || '')
  const [sort, setSort] = useState(params.get('sort') === 'oldest' ? 'oldest' : 'newest')
  const [filter, setFilter] = useState(
    params.get('filter') || (deployment ? 'all' : business ? 'owned' : 'attention'),
  )
  const candidates = deployment ? tickets.filter((t) => releases.has(t.status)) : tickets
  const groups: Record<string, { name: string; rows: Ticket[] }> = deployment
    ? {
        all: { name: 'All deployments', rows: candidates },
        ...Object.fromEntries(
          [...releases].map((status) => [
            status,
            { name: label(status), rows: candidates.filter((t) => t.status === status) },
          ]),
        ),
      }
    : {
        attention: {
          name: 'Needs my attention',
          rows: candidates.filter((t) => !finished(t.status) && requestTask(t, me).group === 'mine'),
        },
        ...(!business
          ? {
              available: {
                name: 'Available to review',
                rows: candidates.filter((t) => requestTask(t, me).group === 'available'),
              },
            }
          : {}),
        waiting: {
          name: 'Waiting on others',
          rows: candidates.filter(
            (t) => t.owner === me.email && !finished(t.status) && requestTask(t, me).group === 'waiting',
          ),
        },
        owned: { name: 'My requests', rows: candidates.filter((t) => t.owner === me.email) },
        assigned: {
          name: 'Assigned to me',
          rows: candidates.filter((t) => t.assignee === me.email && !finished(t.status)),
        },
        open: { name: 'All open requests', rows: candidates.filter((t) => !finished(t.status)) },
        all: { name: 'All requests', rows: candidates },
      }
  const selected = Object.hasOwn(groups, filter) ? filter : 'all'
  function href(options: { filter?: string; q?: string; brand?: string; sort?: string } = {}) {
    return (
      base + '?' + new URLSearchParams({ filter: selected, q: search, brand, sort, ...options }).toString()
    )
  }
  function remember(options: Parameters<typeof href>[0]) {
    history.replaceState(null, '', href(options))
  }
  const rows = groups[selected].rows
    .filter(
      (t) =>
        (!brand || t.brand === brand) &&
        [t.title, t.brand, t.owner, t.id, t.assignee, label(t.status)]
          .join(' ')
          .toLowerCase()
          .includes(search.trim().toLowerCase()),
    )
    .sort((a, b) =>
      sort === 'oldest' ? a.updated.localeCompare(b.updated) : b.updated.localeCompare(a.updated),
    )
  return (
    <section className="studio">
      <header className="line">
        <h1>{deployment ? 'Deployments' : business ? 'My change requests' : 'Review queue'}</h1>
        <button className="icon push" onClick={refresh} aria-label="Refresh queue">
          <RefreshCw />
        </button>
      </header>
      <section className="box">
        <div className="line pad queue-filters">
          <input
            aria-label="Search requests"
            placeholder="Brand, person, ID or status"
            value={search}
            onChange={(e) => {
              setSearch(e.target.value)
              remember({ q: e.target.value })
            }}
          />
          <select
            aria-label="Filter requests"
            value={selected}
            onChange={(e) => {
              setFilter(e.target.value)
              remember({ filter: e.target.value })
            }}
          >
            {Object.entries(groups).map(([key, group]) => (
              <option key={key} value={key}>
                {group.name} ({group.rows.length})
              </option>
            ))}
          </select>
          <select
            aria-label="Filter by brand"
            value={brand}
            onChange={(e) => {
              setBrand(e.target.value)
              remember({ brand: e.target.value })
            }}
          >
            <option value="">All brands</option>
            {[...new Set(candidates.map((t) => t.brand))].sort().map((id) => (
              <option key={id}>{id}</option>
            ))}
          </select>
          <select
            aria-label="Sort requests"
            value={sort}
            onChange={(e) => {
              setSort(e.target.value)
              remember({ sort: e.target.value })
            }}
          >
            <option value="newest">Newest first</option>
            <option value="oldest">Oldest first</option>
          </select>
        </div>
        {!rows.length && (
          <div className="pad stack empty-work">
            <CheckCheck />
            <strong>No requests match this view.</strong>
            {tickets.length > 0 ? (
              <button
                className="link"
                onClick={() => {
                  setFilter('all')
                  setSearch('')
                  setBrand('')
                  remember({ filter: 'all', q: '', brand: '' })
                }}
              >
                Show all {deployment ? 'deployments' : 'requests'}
              </button>
            ) : (
              <a className="link" href="#brands">
                Browse brands
                <ArrowRight />
              </a>
            )}
          </div>
        )}
        {rows.map((ticket) => (
          <RequestRow key={ticket.id} ticket={ticket} me={me} from={href()} />
        ))}
      </section>
    </section>
  )
}
