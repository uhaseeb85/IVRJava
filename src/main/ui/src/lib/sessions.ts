export interface SessionStep {
  at: string
  type: 'start' | 'token' | 'escalate'
  label: string
  response: Record<string, unknown>
  status: string
  timing?: number
  /** true when the submitted token was rejected and the session stayed on the same required token */
  failed?: boolean
  /** remaining attempts as of this step (only set when failed=true) */
  remainingAttempts?: number
}

export interface SessionRecord {
  id: string
  brandId: string
  callerId: string
  targetLevel: string
  startedAt: string
  finalStatus: string
  /** Risk signals resolved for the session, so chips survive a restore (optional). */
  riskProfile?: Record<string, string> | null
  steps: SessionStep[]
}

const KEY = 'ivr_sessions_v1'

export function loadSessions(): SessionRecord[] {
  try { return JSON.parse(localStorage.getItem(KEY) ?? '[]') } catch { return [] }
}

export function upsertSession(s: SessionRecord): void {
  const all = loadSessions()
  const i = all.findIndex(x => x.id === s.id)
  if (i >= 0) all[i] = s; else all.unshift(s)
  localStorage.setItem(KEY, JSON.stringify(all.slice(0, 200)))
}

export function clearSessions(brandId?: string): void {
  if (brandId) {
    localStorage.setItem(KEY, JSON.stringify(loadSessions().filter(session => session.brandId !== brandId)))
    return
  }
  localStorage.removeItem(KEY)
}
