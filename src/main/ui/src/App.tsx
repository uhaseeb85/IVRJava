import { useEffect, useState } from 'react'
import { SignIn } from './pages/Access'
import { call, bindMember, type Session } from './lib/staff'
import './studio/studio.css'
import './studio/team.css'
import { Workspace, resumeKey } from './app/Workspace'

export default function App() {
  const [session, setSession] = useState<Session>()
  const [error, setError] = useState('')
  useEffect(() => {
    const load = () =>
      call<Session>('staff/session')
        .then(setSession)
        .catch((e) => setError(e instanceof Error ? e.message : 'Request failed.'))
    load()
    const end = () => {
      sessionStorage.removeItem(resumeKey)
      bindMember('')
      setSession(undefined)
      load()
    }
    window.addEventListener('signed-out', end)
    return () => window.removeEventListener('signed-out', end)
  }, [])
  if (!session)
    return (
      <div className="p-8">
        {error || 'Opening Studio…'} {error && <button onClick={() => location.reload()}>Retry</button>}
      </div>
    )
  if (!session.member)
    return (
      <SignIn
        session={session}
        enter={(member) => {
          if (!location.hash || session.setup) location.hash = '#home'
          setSession({ ...session, setup: false, member })
        }}
      />
    )
  return <Workspace key={session.member.email} me={session.member} environment={session.environment} />
}
