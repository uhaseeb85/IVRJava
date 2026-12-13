import { ArrowRight } from 'lucide-react'
import { requestLink, type Member, type Ticket } from '../../lib/staff'
import { label, timeLabel } from '../../lib/policyReview'
import { requestTask } from '../../lib/requestTask'

export function RequestRow({
  ticket,
  me,
  from,
  resume,
}: {
  ticket: Ticket
  me: Member
  from?: string
  resume?: Record<string, string>
}) {
  const task = requestTask(ticket, me)
  const url =
    (task.page === 'overview' && resume?.[ticket.id]) ||
    requestLink(ticket.id, ticket.brand, task.page, { from, thread: task.thread })
  return (
    <a className="ticket-row" href={url}>
      <div>
        <small>
          {ticket.brand} · {ticket.id} · r{ticket.revision}
        </small>
        <strong>{ticket.title}</strong>
        <small>{ticket.owner}</small>
      </div>
      <div>
        <span
          className={'pill ' + (ticket.status === 'LIVE' ? 'Pass' : task.group === 'mine' ? 'changed' : '')}
        >
          {label(ticket.status)}
        </span>
        <small>{task.detail}</small>
      </div>
      <div>
        <strong>{task.label}</strong>
        <small>{timeLabel(ticket.updated)}</small>
      </div>
      <ArrowRight size={16} />
    </a>
  )
}
