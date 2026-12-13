import { destinations, knownStatus, type ReviewAction } from '../domain/workflow/actions.ts'
import type { Member, Ticket } from './staff.ts'

const roles: Record<string, string> = {
  AUTHOR: 'the author',
  DEVELOPER: 'a developer',
  BUSINESS: 'business review',
  INDEPENDENT_APPROVER: 'an independent developer or admin',
  RELEASE_OPERATOR: 'a release operator',
  DISCUSSION: 'the discussion author or an admin',
}

export function requestTask(ticket: Ticket, member: Pick<Member, 'email' | 'role'>) {
  const { actions = [], nextActor, nextRole, status } = ticket
  const can = (action: ReviewAction) => actions.includes(action)
  const waiting =
    nextActor === member.email
      ? 'Your action is needed'
      : nextActor
        ? 'Waiting for ' + nextActor
        : nextRole
          ? 'Waiting for ' + (roles[nextRole] || 'a reviewer')
          : ''
  function task(
    label: string,
    page: string,
    detail: string,
    group: 'mine' | 'available' | 'waiting' = 'waiting',
    thread?: string,
  ) {
    return { label, page, detail, group, thread }
  }
  if (!knownStatus(status))
    return task('View request', 'impact', 'Unknown request state. Refresh to check for updates.')
  if (ticket.outdated)
    return task(
      'Compare with live policy',
      'impact',
      can('REBASE') ? 'Review the new live baseline before resubmitting' : waiting,
      can('REBASE') ? 'mine' : 'waiting',
    )
  if (ticket.blocked && can('COMMENT')) {
    const resolve = member.role === 'ADMIN' || nextActor === member.email
    return task(
      'Open blocking discussion',
      'discussion',
      resolve ? 'Resolve the blocking discussion' : waiting,
      resolve ? 'mine' : 'waiting',
      ticket.blockingThread,
    )
  }
  if (status === 'VERIFYING' && ticket.pendingReaders?.length) {
    return task('View activation progress', 'impact', 'Waiting for ' + ticket.pendingReaders.join(', '))
  }
  if (status === 'ACTIVATING') return task('View activation progress', 'impact', 'Activation in progress')
  if (status === 'FAILED')
    return task(
      'Inspect activation',
      'impact',
      'Activation needs attention',
      can('PUBLISH') ? 'mine' : 'waiting',
    )
  if (can('SAVE') && ['DRAFT', 'CHANGES_REQUESTED'].includes(status)) {
    return task(
      status === 'CHANGES_REQUESTED' ? 'Address feedback' : 'Resume draft',
      'overview',
      'Your draft needs review before submission',
      'mine',
    )
  }
  const destination = destinations.find(([action]) => can(action))
  if (destination) {
    const [action, label, page] = destination
    return task(label, page, 'Your action is needed', action === 'CLAIM' && !nextActor ? 'available' : 'mine')
  }
  return task('View request', status === 'REJECTED' || status === 'WITHDRAWN' ? 'history' : 'impact', waiting)
}
