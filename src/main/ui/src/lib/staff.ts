import type { NextRole, RequestStatus, ReviewAction } from '../domain/workflow/actions.ts'
import type { Document, Result } from './policyReview'
import { pageHref } from './navigation.ts'

export type Member = {
  email: string
  name: string
  department: string
  role: 'BUSINESS' | 'DEVELOPER' | 'ADMIN'
  status: string
  brands: string[]
  reason: string
  decision: string
  delegate: boolean
}
export type Session = {
  member: Member | null
  setup: boolean
  verification: boolean
  keyRequired: boolean
  environment: string
}
export type Activity = {
  id: number
  occurred: string
  actor: string
  role: string
  action: string
  brand: string
  ticket: string
  revision: number
  note: string
  seen: number
  thread?: string
}
export type Revision = Activity & {
  snapshot: Partial<Document> & { content: number; status: string; tests?: Result[] }
}
export type NextStep = {
  actions?: ReviewAction[]
  blocked?: boolean
  outdated?: boolean
  liveVersion?: number
  nextActor?: string | null
  nextRole?: NextRole | null
  attentionReason?: string | null
  blockingThread?: string
  pendingReaders?: string[]
}
export type RequestSummary = {
  id: string
  title: string
  brand: string
  status: RequestStatus
  priority: string
  revision: number
  updated: string
  owner: string
  assignee: string | null
}
export type Ticket = RequestSummary & NextStep & { actions: ReviewAction[]; blocked: boolean }
export type Proposal = RequestSummary &
  Document & {
    editor: string
    submitted: number
    content: number
    base: number
    business: string | null
    technical: string | null
    activated: number
    threads: {
      id: string
      author: string
      context: string
      revision: number
      blocking: boolean
      resolved: boolean
      replies: { author: string; date: string; text: string }[]
    }[]
  }
export const finished = (status: string) => ['REJECTED', 'WITHDRAWN', 'LIVE'].includes(status)
export function unconfirmedRelease(status?: string) {
  if (status === 'VERIFYING') return 'Awaiting runtime confirmation'
  if (status === 'ACTIVATING') return 'Activation in progress'
  if (status === 'FAILED') return 'Activation needs attention'
  return ''
}
export const requestLink = (
  id: string,
  brand: string,
  page = 'impact',
  options: { from?: string; thread?: string; section?: string } = {},
) => pageHref(page, brand, options.section, { request: id, from: options.from, thread: options.thread })
export function brandList(text: string) {
  return [...new Set(text.split(/[,\s]+/).filter(Boolean))]
}
export { staffFetch, call, bindMember } from '../services/api/staff.ts'
