import { useEffect, useRef, useState } from 'react'
import {
  Home,
  Inbox,
  Bell,
  Users,
  History,
  LogOut,
  Activity,
  AudioLines,
  Check,
  ChevronDown,
  ChevronRight,
  Menu,
  Moon,
  PanelLeft,
  PhoneCall,
  Search,
  Shield,
  Sun,
  X,
} from 'lucide-react'
import {
  areaFor,
  operationsPages,
  pageHref,
  policyPages,
  policyStep,
  releasePages,
  simulatorPages,
  switchedBrandHref,
} from '../lib/navigation'
import Dashboard from '../pages/Dashboard'
import Brands from '../pages/Brands'
import Onboard from '../pages/Onboard'
import SessionLog from '../pages/SessionLog'
import TransferPolicies from '../pages/TransferPolicies'
import ActiveSessions from '../pages/ActiveSessions'
import LookupServices from '../pages/LookupServices'
import PolicyStudio from '../pages/PolicyStudio'
import { Access } from '../pages/Access'
import { Work } from '../pages/Work'
import { WorkHome } from '../features/work/WorkHome'
import { ActivityLog } from '../features/work/ActivityLog'
import { call, finished, requestLink, bindMember, type Member } from '../lib/staff'
import { useWorkspaceData } from './useWorkspaceData'

import { readRoute, useRouteChanges } from './useRouteChanges'
export const resumeKey = 'ivr-draft-navigation'

function readResume(email: string): Record<string, string> {
  try {
    const saved = JSON.parse(sessionStorage.getItem(resumeKey) || 'null')
    return saved?.member === email ? saved.links : {}
  } catch {
    return {}
  }
}

export function Workspace({ me, environment }: { me: Member; environment: string }) {
  useEffect(() => {
    bindMember(me.email)
    return () => bindMember('')
  }, [me.email])
  const developer = me.role !== 'BUSINESS'
  const manages = me.role === 'ADMIN' || me.delegate
  const areas = [
    ['home', 'Home', Home],
    ['brands', 'Brands', Shield],
    ['requests', developer ? 'Review queue' : 'My change requests', Inbox],
    ['notifications', 'Notifications', Bell],
    ['audit', 'Activity history', History],
    ...(developer
      ? ([
          ['simulator', 'Call simulator', PhoneCall],
          ['deployments', 'Deployments', Check],
          ['active', 'Operations', Activity],
        ] as const)
      : []),
    ...(manages
      ? ([['users', me.role === 'ADMIN' ? 'People & access' : 'Access requests', Users]] as const)
      : []),
  ] as const
  const [place, setPlace] = useState(readRoute)
  const [resume, setResume] = useState(() => readResume(me.email))
  const [lastBrand, setLastBrand] = useState(() => localStorage.getItem('ivr-last-brand') || '')
  const [dark, setDark] = useState(() => localStorage.getItem('ivr-dark-mode') === 'true')
  const [collapsed, setCollapsed] = useState(false)
  const [open, setOpen] = useState(false)
  const [palette, setPalette] = useState<'brand' | 'search'>('search')
  const [query, setQuery] = useState('')
  const dialog = useRef<HTMLDialogElement>(null)
  const searchInput = useRef<HTMLInputElement>(null)
  const menuButton = useRef<HTMLButtonElement>(null)
  const closeMenuButton = useRef<HTMLButtonElement>(null)
  const main = useRef<HTMLElement>(null)
  const dirty = useRef(false)
  const permitted =
    (!developer &&
      (['operations', 'simulator'].includes(areaFor(place.page)) || place.page === 'deployments')) ||
    (place.page === 'users' && !manages)
      ? 'home'
      : place.page
  const { tickets, notices, audit, entries, loading, error, setError, refresh } = useWorkspaceData(permitted)
  const explicitTicket = place.request || ''
  const firstReleaseRequests =
    entries.find((e) => e.policy.brandId === place.brand)?.published === false
      ? tickets.filter((t) => t.brand === place.brand && !finished(t.status))
      : []
  const ticket = explicitTicket || (firstReleaseRequests.length === 1 ? firstReleaseRequests[0].id : '')
  const activeRequest = tickets.find((item) => item.id === ticket && item.brand === place.brand)
  const page = permitted === 'discussion' && !ticket ? 'overview' : permitted
  const unseen = notices.filter((n) => !n.seen).length
  const area = areaFor(page)
  const inPolicy = area === 'policy'
  const inSimulator = area === 'simulator'
  const scoped = inPolicy || inSimulator
  const published = entries.filter((entry) => entry.published).map((entry) => entry.policy)
  const brands = inSimulator ? published : entries.map((entry) => entry.policy)
  const simulatorBrand =
    published.find((b) => b.brandId === lastBrand)?.brandId || (lastBrand ? '' : published[0]?.brandId || '')
  const activeBrand = brands.find((b) => b.brandId === place.brand)
  const preferredBrand = inSimulator
    ? simulatorBrand
    : brands.find((b) => b.brandId === lastBrand)?.brandId || brands[0]?.brandId || ''
  const brand =
    place.brand && scoped ? activeBrand?.brandId || (inPolicy && ticket ? place.brand : '') : preferredBrand
  const selectedStep = policyStep(page, place.section)
  const brandEntry = entries.find((entry) => entry.policy.brandId === brand)
  const stepTitle = (id: string, title: string) =>
    id === 'library' && brandEntry?.policy.identificationOnly ? 'Identification' : title

  const href = (next: string, id = brand, section = '') =>
    pageHref(next, id, section, { request: id === brand ? ticket : undefined, from: place.from })
  function showPalette(type: 'brand' | 'search') {
    setOpen(false)
    setPalette(type)
    setQuery('')
    dialog.current?.showModal()
    searchInput.current?.focus()
  }

  function go(next: string, id = brand, section = '') {
    dialog.current?.close()
    setOpen(false)
    location.hash = href(next, id, section)
  }

  useRouteChanges({
    brand,
    preferredBrand,
    ticket,
    place,
    firstReleaseRequests,
    dirty,
    setOpen,
    setPlace,
    refresh,
  })

  useEffect(() => {
    const title =
      (inPolicy
        ? stepTitle(selectedStep, policyPages.find(([id]) => id === selectedStep)?.[1] || 'Policy')
        : areas.find(([id]) => id === page)?.[1]) || 'Workspace'
    document.title = [title, inPolicy ? brand : '', 'IVR Auth'].filter(Boolean).join(' · ')
  }, [page, selectedStep, brand, brandEntry])

  useEffect(() => {
    if (
      !inPolicy ||
      !ticket ||
      ['impact', 'history', 'discussion'].includes(page) ||
      !tickets.some((t) => t.id === ticket && t.brand === brand && t.actions.includes('SAVE'))
    )
      return
    const previousStep = pageHref(page, brand, place.section, { request: ticket })
    setResume((previous) =>
      previous[ticket] === previousStep ? previous : { ...previous, [ticket]: previousStep },
    )
  }, [inPolicy, ticket, page, brand, place.section, tickets])

  useEffect(() => {
    sessionStorage.setItem(resumeKey, JSON.stringify({ member: me.email, links: resume }))
  }, [me.email, resume])

  useEffect(() => {
    if (!scoped || !brand) return
    localStorage.setItem('ivr-last-brand', brand)
    setLastBrand(brand)
  }, [brand, scoped])

  useEffect(() => {
    refresh()
    function key(event: KeyboardEvent) {
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault()
        showPalette('search')
      }
      if (event.key === 'Escape' && matchMedia('(max-width:900px)').matches) {
        if (closeMenuButton.current === document.activeElement || document.activeElement?.closest('.rail')) {
          requestAnimationFrame(() => menuButton.current?.focus())
        }
        setOpen(false)
      }
    }
    const wide = matchMedia('(min-width:901px)')
    const closeDrawer = () => {
      if (wide.matches) setOpen(false)
    }
    wide.addEventListener('change', closeDrawer)
    window.addEventListener('keydown', key)
    return () => {
      window.removeEventListener('keydown', key)
      wide.removeEventListener('change', closeDrawer)
    }
  }, [])

  useEffect(() => {
    if (open) closeMenuButton.current?.focus()
  }, [open])

  useEffect(() => {
    localStorage.setItem('ivr-dark-mode', String(dark))
    document.documentElement.classList.toggle('dark', dark)
  }, [dark])

  function closeDrawer() {
    setOpen(false)
    requestAnimationFrame(() => menuButton.current?.focus())
  }

  const matches = (value: string) => value.toLowerCase().includes(query.trim().toLowerCase())
  const searchGroups = [
    {
      name: 'Workspace',
      items: [
        ...areas.map(([id, title]) => [id, title]),
        ...(developer ? [...simulatorPages, ...operationsPages] : []),
      ],
    },
    {
      name: 'Policy',
      items: brand
        ? [
            ...policyPages,
            ...releasePages.filter(([id]) => id !== 'impact' && (id !== 'discussion' || ticket)),
          ]
        : [],
    },
  ]
  const pagesFound = searchGroups.map((group) => ({
    ...group,
    items: group.items.filter(([, title]) => matches(title)),
  }))
  const brandOptions = brands.filter((b) => matches(b.brandId))
  const scopedTabs = inPolicy ? policyPages : inSimulator ? simulatorPages : operationsPages

  return (
    <div className={`console ${collapsed ? 'compact' : ''} ${open ? 'drawer-open' : ''}`}>
      <button className="skip-workspace" onClick={() => main.current?.focus()}>
        Skip to content
      </button>
      {open && <button className="scrim" aria-label="Close navigation" onClick={closeDrawer} />}
      <aside className="rail">
        <div className="wordmark">
          <a href="#home" onClick={() => setOpen(false)} aria-label="IVR Auth home">
            <b>
              <AudioLines size={22} />
            </b>
            <span>IVR Auth</span>
          </a>
          <button ref={closeMenuButton} className="mobile" aria-label="Close menu" onClick={closeDrawer}>
            <X size={20} />
          </button>
        </div>
        <nav aria-label="Main navigation">
          {areas.map(([id, title, Icon]) => {
            const active =
              id === 'brands'
                ? page === 'brands' || page === 'new' || inPolicy
                : id === 'simulator'
                  ? inSimulator
                  : id === 'active'
                    ? area === 'operations'
                    : id === page
            return (
              <a
                key={id}
                href={pageHref(id, simulatorBrand)}
                title={title}
                aria-label={title}
                aria-current={active ? 'location' : undefined}
                onClick={() => setOpen(false)}
              >
                <Icon size={17} />
                <span>
                  {title}
                  {id === 'notifications' && unseen > 0 ? ' (' + unseen + ')' : ''}
                </span>
              </a>
            )
          })}
        </nav>
        <div className="staff-badge">
          <strong>{me.name}</strong>
          <small>{me.email}</small>
          <small>
            {me.role} · {environment}
          </small>
        </div>
        <button
          className="rail-footer"
          title="Sign out"
          aria-label="Sign out"
          onClick={async () => {
            if (dirty.current && !confirm('Leave with unsaved edits?')) return
            try {
              await call('staff/logout', {})
              sessionStorage.removeItem(resumeKey)
              location.replace(location.pathname + '#home')
              location.reload()
            } catch (e) {
              setError(e instanceof Error ? e.message : 'Request failed.')
            }
          }}
        >
          <LogOut size={17} />
          <span>Sign out</span>
        </button>
        <button
          className="rail-footer"
          title="Toggle theme"
          aria-label="Toggle theme"
          onClick={() => setDark(!dark)}
        >
          {dark ? <Sun size={17} /> : <Moon size={17} />}
          <span>{dark ? 'Light mode' : 'Dark mode'}</span>
        </button>
      </aside>
      <div className="viewport" inert={open}>
        <div className="workspace-navigation">
          <header className="workspace-bar">
            <button
              className="icon desktop"
              aria-label="Toggle sidebar"
              aria-expanded={!collapsed}
              onClick={() => setCollapsed(!collapsed)}
            >
              <PanelLeft size={18} />
            </button>
            <button
              ref={menuButton}
              className="icon mobile"
              aria-label="Open menu"
              aria-expanded={open}
              onClick={() => setOpen(true)}
            >
              <Menu size={20} />
            </button>
            <div className="workspace-location">
              {inPolicy || page === 'new' ? (
                <a className="workspace-parent" href={pageHref('brands')}>
                  Brands
                </a>
              ) : (
                <span className="workspace-parent">
                  {inSimulator ? 'Call simulator' : area === 'operations' ? 'Operations' : 'Workspace'}
                </span>
              )}
              {page === 'new' && (
                <>
                  <ChevronRight size={13} />
                  <span>New brand</span>
                </>
              )}
              {scoped && (
                <>
                  <ChevronRight size={13} />
                  <button
                    className="brand-pick"
                    onClick={() => showPalette('brand')}
                    aria-label={brand ? `Switch brand, ${brand}` : 'Choose brand'}
                  >
                    <strong>{brand || place.brand || 'Choose brand'}</strong>
                    <ChevronDown size={14} />
                  </button>
                </>
              )}
            </div>
            <span className="grow" />
            <a
              className="inbox-icon icon"
              href="#notifications"
              aria-label={'Notifications, ' + unseen + ' unread'}
            >
              <Bell />
              {!!unseen && <b>{unseen}</b>}
            </a>
            <button
              className="search-pick"
              aria-label="Search pages and brands"
              onClick={() => showPalette('search')}
            >
              <Search size={16} />
              <span>Search</span>
              <kbd>Ctrl K</kbd>
            </button>
          </header>
          {(area === 'operations' || (scoped && brand)) && (
            <>
              <nav
                className={'workspace-tabs' + (inPolicy ? ' policy-tabs' : '')}
                aria-label={inPolicy ? 'Brand policy' : inSimulator ? 'Call simulator' : 'Operations'}
              >
                {scopedTabs.map(([id, title]) => (
                  <a
                    key={id}
                    href={href(id, brand, id === selectedStep ? place.section : '')}
                    aria-current={id === selectedStep ? 'page' : undefined}
                  >
                    {inPolicy ? stepTitle(id, title) : title}
                  </a>
                ))}
              </nav>
              {inPolicy && (
                <label className="policy-step-select">
                  Policy step
                  <select value={selectedStep} onChange={(e) => go(e.target.value)}>
                    {policyPages.map(([id, title]) => (
                      <option key={id} value={id}>
                        {stepTitle(id, title)}
                      </option>
                    ))}
                  </select>
                </label>
              )}
            </>
          )}
        </div>
        <main ref={main} tabIndex={-1}>
          {error && (
            <div className="alert">
              {error} <button onClick={refresh}>Retry</button>
            </div>
          )}
          {loading ? (
            <p className="p-8" role="status">
              Loading workspace…
            </p>
          ) : scoped && !brand ? (
            <section className="studio">
              <h1>{place.brand && !error ? 'Brand unavailable' : 'Choose a brand'}</h1>
              <p>
                {inSimulator
                  ? 'The call simulator uses published brands. Choose a live policy or use Test scenarios to evaluate a draft.'
                  : 'Choose a brand from the directory to continue.'}
              </p>
              <div className="line">
                {inSimulator && published.length > 0 && (
                  <button className="primary" onClick={() => showPalette('brand')}>
                    Choose published brand
                  </button>
                )}
                <a className="secondary" href={pageHref('brands')}>
                  Browse brands
                </a>
              </div>
            </section>
          ) : inPolicy && !ticket && firstReleaseRequests.length > 1 ? (
            <section className="studio">
              <h1>Choose a request for {brand}</h1>
              {firstReleaseRequests.map((t) => (
                <a className="choice" key={t.id} href={requestLink(t.id, brand, 'overview')}>
                  {t.title}
                </a>
              ))}
            </section>
          ) : inPolicy ? (
            <PolicyStudio
              developer={developer}
              key={brand + ':' + ticket}
              ticket={ticket}
              remote={activeRequest}
              me={me}
              page={page}
              brand={brand}
              section={place.section}
              start={!!place.start}
              thread={place.thread}
              from={place.from}
              requests={tickets.filter((t) => t.brand === brand && !finished(t.status))}
              go={(next, section) => go(next, brand, section)}
              dirty={dirty}
              refresh={refresh}
            />
          ) : inSimulator ? (
            page === 'sessions' ? (
              <SessionLog key={brand} brandId={brand} />
            ) : (
              <Dashboard key={brand} brandId={brand} />
            )
          ) : null}
          {!loading && page === 'home' && <WorkHome me={me} tickets={tickets} resume={resume} />}
          {!loading && ['requests', 'deployments'].includes(page) && (
            <Work
              key={page}
              me={me}
              deployment={page === 'deployments'}
              tickets={tickets}
              refresh={refresh}
            />
          )}
          {page === 'users' && manages && <Access me={me} />}
          {(page === 'notifications' || page === 'audit') && (
            <ActivityLog
              key={page}
              inbox={page === 'notifications'}
              rows={page === 'notifications' ? notices : audit}
              refresh={refresh}
            />
          )}
          {!loading && page === 'brands' && (
            <Brands
              entries={entries}
              tickets={tickets}
              developer={developer}
              me={me}
              resume={resume}
              onCreate={(source) => go('new', source || '')}
            />
          )}
          {!loading && page === 'new' && (
            <Onboard
              entries={entries}
              source={place.brand}
              onCreated={async (id, request) => {
                await refresh()
                location.hash = requestLink(request, id, 'overview')
              }}
            />
          )}
          {page === 'active' && (
            <ActiveSessions key={activeBrand?.brandId || ''} brandId={activeBrand?.brandId || ''} />
          )}
          {page === 'transfers' && <TransferPolicies />}
          {page === 'lookups' && <LookupServices />}
        </main>
      </div>
      <dialog
        ref={dialog}
        className="command"
        aria-label={palette === 'brand' ? 'Switch brand' : 'Workspace search'}
      >
        <div className="line">
          <Search size={18} />
          <input
            ref={searchInput}
            aria-label={palette === 'brand' ? 'Find a brand' : 'Search pages and brands'}
            placeholder={palette === 'brand' ? 'Find a brand' : 'Search pages and brands'}
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter') dialog.current?.querySelector<HTMLButtonElement>('.option')?.click()
            }}
          />
          <button aria-label="Close" onClick={() => dialog.current?.close()}>
            <X size={18} />
          </button>
        </div>
        {palette === 'search' &&
          pagesFound.map(
            (group) =>
              group.items.length > 0 && (
                <div key={group.name}>
                  <p>{group.name}</p>
                  {group.items.map(([id, title]) => (
                    <button
                      className="option"
                      key={id}
                      onClick={() => go(id, areaFor(id) === 'simulator' ? simulatorBrand : brand)}
                    >
                      <span>{title}</span>
                      <ChevronRight size={15} />
                    </button>
                  ))}
                </div>
              ),
          )}
        {brandOptions.length > 0 && <p>Brands</p>}
        {brandOptions.map((b) => (
          <button
            className="option"
            key={b.brandId}
            onClick={() => {
              dialog.current?.close()
              location.hash = switchedBrandHref(b.brandId, palette === 'brand' && inSimulator)
            }}
          >
            <Shield size={15} />
            {b.brandId}
            {scoped && brand === b.brandId && <Check size={16} />}
          </button>
        ))}
        {!(palette === 'search' && pagesFound.some((group) => group.items.length)) &&
          !brandOptions.length && <p>No matching results</p>}
      </dialog>
    </div>
  )
}
