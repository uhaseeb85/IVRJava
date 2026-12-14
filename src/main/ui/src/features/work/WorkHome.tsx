import { useEffect, useState } from 'react'
import { ArrowRight, Plus } from 'lucide-react'
import { call, finished, type Member, type Ticket } from '../../lib/staff'
import { requestTask } from '../../lib/requestTask'
import { RequestRow } from './RequestRow'

type WorkProps = { me: Member; tickets: Ticket[]; resume: Record<string, string> }
export function WorkHome({ me, tickets, resume }: WorkProps) {
  const manages = me.role === 'ADMIN' || me.delegate
  const [accessCount, setAccessCount] = useState<number>()
  useEffect(() => {
    if (!manages) return
    let current = true
    void call<Member[]>('staff/users')
      .then((users) => {
        if (current) setAccessCount(users.filter((user) => user.status === 'PENDING').length)
      })
      .catch(() => {})
    return () => {
      current = false
    }
  }, [manages])
  const active = tickets.filter((t) => !finished(t.status))
  const priority = [
    'FAILED',
    'CHANGES_REQUESTED',
    'BUSINESS_REVIEW',
    'VALIDATION',
    'IN_REVIEW',
    'SUBMITTED',
    'APPROVED',
    'DRAFT',
  ]
  const rank = (status: string) => (priority.includes(status) ? priority.indexOf(status) : priority.length)
  const assigned = active
    .filter((t) => requestTask(t, me).group === 'mine')
    .sort((a, b) => rank(a.status) - rank(b.status))
  const available =
    me.role === 'BUSINESS' ? [] : active.filter((t) => requestTask(t, me).group === 'available')
  const waiting = active.filter((t) => t.owner === me.email && requestTask(t, me).group === 'waiting')
  const groups = [
    { title: 'Needs my attention', rows: assigned, filter: 'attention', empty: 'You’re caught up.' },
    ...(me.role === 'BUSINESS'
      ? []
      : [
          {
            title: 'Available to review',
            rows: available,
            filter: 'available',
            empty: 'No unassigned reviews are available.',
          },
        ]),
    {
      title: 'Waiting on others',
      rows: waiting,
      filter: 'waiting',
      empty: 'None of your requests are waiting on someone else.',
    },
  ]
  return (
    <section className="studio">
      <header className="line home-heading">
        <div>
          <h1>Welcome, {me.name.split(' ')[0]}</h1>
          <p className="sub">Pick up an IVR change or start a new one.</p>
        </div>
        <div className="line push">
          <a className="secondary" href="#brands">
            Change a brand
          </a>
          <a className="primary" href="#new">
            <Plus />
            New brand
          </a>
        </div>
      </header>
      {manages && !!accessCount && (
        <aside className="box pad line">
          <strong>
            {accessCount} pending access {accessCount === 1 ? 'request' : 'requests'}
          </strong>
          <a className="link push" href="#users">
            Review access
            <ArrowRight />
          </a>
        </aside>
      )}
      {groups.map(({ title, rows, filter, empty }) => (
        <section className="box" key={filter}>
          <div className="line pad">
            <h2>{title}</h2>
            {rows.length > 0 && (
              <a className="link push" href={'#requests?filter=' + filter}>
                View all ({rows.length})<ArrowRight />
              </a>
            )}
          </div>
          {rows.length === 0 && <p className="pad sub">{empty}</p>}
          {rows.slice(0, 4).map((ticket) => (
            <RequestRow key={ticket.id} ticket={ticket} me={me} resume={resume} />
          ))}
        </section>
      ))}
    </section>
  )
}
