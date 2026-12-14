import { useEffect, useRef, useState } from 'react'
import { directory, type DirectoryEntry } from '../lib/onboarding'
import { call, type Ticket, type Activity as ActivityEvent } from '../lib/staff'

export function useWorkspaceData(page: string) {
  const [tickets, setTickets] = useState<Ticket[]>([])
  const [notices, setNotices] = useState<ActivityEvent[]>([])
  const [audit, setAudit] = useState<ActivityEvent[]>([])
  const [entries, setEntries] = useState<DirectoryEntry[]>([])
  const refreshId = useRef(0)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  async function refresh() {
    const sequence = ++refreshId.current
    try {
      setError('')
      const [result, requests, messages] = await Promise.all([
        directory(),
        call<Ticket[]>('policy-studio/requests'),
        call<ActivityEvent[]>('staff/activity?inbox=true'),
      ])
      if (sequence === refreshId.current) {
        setTickets(requests)
        setNotices(messages)
      }
      if (sequence === refreshId.current)
        setEntries(result.sort((a, b) => a.policy.brandId.localeCompare(b.policy.brandId)))
    } catch {
      if (sequence === refreshId.current) setError('Could not load brands. Check the service and try again.')
    } finally {
      if (sequence === refreshId.current) setLoading(false)
    }
  }

  useEffect(() => {
    if (page === 'audit')
      call<ActivityEvent[]>('staff/activity')
        .then(setAudit)
        .catch((e) => setError(e instanceof Error ? e.message : 'Request failed.'))
  }, [page])
  useEffect(() => {
    const timer = setInterval(() => {
      if (!document.hidden) refresh()
    }, 45000)
    window.addEventListener('focus', refresh)
    return () => {
      clearInterval(timer)
      window.removeEventListener('focus', refresh)
    }
  }, [])
  return { tickets, notices, audit, entries, loading, error, setError, refresh }
}
