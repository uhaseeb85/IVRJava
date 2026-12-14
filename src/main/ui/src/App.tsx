import { useEffect, useLayoutEffect, useState } from 'react'
import Navigation from './components/Navigation'
import { linkTo, pages, readRoute } from './lib/navigation'
import Dashboard from './pages/Dashboard'
import PathSimulator from './pages/PathSimulator'
import Brands from './pages/Brands'
import BrandEditor from './pages/BrandEditor'
import SessionLog from './pages/SessionLog'
import TransferPolicies from './pages/TransferPolicies'
import ActiveSessions from './pages/ActiveSessions'
import LookupServices from './pages/LookupServices'

export default function App() {
  const [hash, setHash] = useState(location.hash)
  const { page, brandId } = readRoute(hash)
  const [dirty, setDirty] = useState(false)
  const [dark, setDark] = useState(() => localStorage.getItem('ivr-dark-mode') === 'true')

  useLayoutEffect(() => {
    localStorage.setItem('ivr-dark-mode', String(dark))
    document.documentElement.classList.toggle('dark', dark)
  }, [dark])

  useEffect(() => {
    function navigate() {
      if (dirty && !window.confirm('Discard your unsaved brand changes?')) {
        history.pushState(null, '', hash)
        return
      }
      setDirty(false)
      setHash(location.hash)
    }
    function warn(event: BeforeUnloadEvent) {
      event.preventDefault()
      event.returnValue = true
    }
    window.addEventListener('hashchange', navigate)
    if (dirty) window.addEventListener('beforeunload', warn)
    return () => {
      window.removeEventListener('hashchange', navigate)
      window.removeEventListener('beforeunload', warn)
    }
  }, [dirty, hash])

  useEffect(() => {
    document.title = pages[page] + ' · IVR Auth'
    window.scrollTo(0, 0)
    document.getElementById('content')?.focus({ preventScroll: true })
  }, [page, brandId])

  function brandCreated(id: string) {
    const saved = linkTo('editor', id)
    history.replaceState(null, '', saved)
    setDirty(false)
    setHash(saved)
  }

  return <Navigation page={page} dark={dark} toggleTheme={() => setDark(!dark)}>
    {page === 'home' && <Brands overview/>}
    {page === 'brands' && <Brands/>}
    {page === 'editor' && <BrandEditor key={brandId} brandId={brandId} onDirty={setDirty} onCreate={brandCreated}/>}
    {page === 'path-simulator' && <PathSimulator key={brandId} initialBrand={brandId}/>}
    {page === 'call' && <Dashboard key={brandId} initialBrand={brandId}/>}
    {page === 'sessions' && <SessionLog/>}
    {page === 'transfers' && <TransferPolicies/>}
    {page === 'active-sessions' && <ActiveSessions/>}
    {page === 'lookup-services' && <LookupServices/>}
  </Navigation>
}
