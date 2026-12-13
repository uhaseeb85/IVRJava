import type { Document } from '../../lib/policyReview'

export interface Draft {
  current?: Document
  saved?: Document
  past: Document[]
  future: Document[]
}

export function loadDraft(document?: Document): Draft {
  return { current: document, saved: document, past: [], future: [] }
}
export function editDraft(state: Draft, next: Document): Draft {
  if (!state.current) return state
  return { ...state, current: next, past: [...state.past.slice(-49), state.current], future: [] }
}
// The server acknowledges the snapshot it received. The editor may already be ahead of it.
export function acknowledgeSave(state: Draft, submitted: Document): Draft {
  return { ...state, saved: submitted }
}
export function moveInHistory(state: Draft, back: boolean): Draft {
  const { past, future, current } = state
  if (!current) return state
  if (back && past.length)
    return { ...state, current: past.at(-1), past: past.slice(0, -1), future: [...future, current] }
  if (!back && future.length)
    return { ...state, current: future.at(-1), past: [...past, current], future: future.slice(0, -1) }
  return state
}
export function canAutoSave(pending: boolean, busy: boolean, problem: string, locked: boolean) {
  return pending && !busy && !problem && !locked
}
