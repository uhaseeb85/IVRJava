export const decisionLabels = {
  CONFIRM: 'Verify runtime confirmations',
  SUBMIT: 'Submit for review',
  CLAIM: 'Start technical review',
  PROPOSE: 'Send to business',
  ACCEPT: 'Accept changes',
  APPROVE: 'Approve implementation',
  PUBLISH: 'Activate',
  RETURN: 'Return to author',
  REVISE: 'Request technical changes',
  REJECT: 'Reject',
  WITHDRAW: 'Withdraw',
  DISCARD: 'Discard draft',
  REOPEN: 'Reopen as draft',
  REBASE: 'Update baseline',
}

export type ReviewAction = keyof typeof decisionLabels | 'DETAILS' | 'COMMENT' | 'ASSIGN' | 'SEEN' | 'SAVE'
export type Action = ReviewAction | 'START' | 'RESTORE'
export const statuses = [
  'DRAFT',
  'CHANGES_REQUESTED',
  'SUBMITTED',
  'IN_REVIEW',
  'BUSINESS_REVIEW',
  'VALIDATION',
  'APPROVED',
  'FAILED',
  'ACTIVATING',
  'VERIFYING',
  'LIVE',
  'REJECTED',
  'WITHDRAWN',
] as const
export type RequestStatus = (typeof statuses)[number]
export const knownStatus = (status: string): status is RequestStatus =>
  statuses.some((value) => value === status)
export const destinations = [
  ['CLAIM', decisionLabels.CLAIM, 'impact'],
  ['ACCEPT', 'Review developer changes', 'impact'],
  ['APPROVE', 'Review for approval', 'impact'],
  ['PUBLISH', 'Review activation', 'impact'],
  ['CONFIRM', decisionLabels.CONFIRM, 'impact'],
  ['PROPOSE', 'Review technical changes', 'impact'],
  ['SAVE', 'Resume editing', 'overview'],
] as const satisfies readonly (readonly [ReviewAction, string, string])[]

export type NextRole =
  | 'AUTHOR'
  | 'DEVELOPER'
  | 'BUSINESS'
  | 'INDEPENDENT_APPROVER'
  | 'RELEASE_OPERATOR'
  | 'DISCUSSION'
