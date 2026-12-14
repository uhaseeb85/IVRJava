import { useRef, useState } from 'react'
import {
  ArrowLeftRight, ArrowUpRight, BookOpen, Building2, ChevronRight, Headphones,
  History, House, Menu, Moon, PanelLeft, PhoneCall, Route, Sun, Unplug, X,
} from 'lucide-react'
import { linkTo, pages, type Page } from '../lib/navigation'
import { cn } from '../lib/utils'

const sections = [
  { title: '', items: [['home', House]] },
  { title: 'Configure', items: [['brands', Building2], ['transfers', ArrowLeftRight], ['lookup-services', Unplug]] },
  { title: 'Test', items: [['path-simulator', Route], ['call', Headphones]] },
  { title: 'Monitor', items: [['active-sessions', PhoneCall], ['sessions', History]] },
] as const

function Sidebar({ page, compact, close }: { page: Page; compact?: boolean; close?: () => void }) {
  return <>
    <div className="flex h-16 items-center px-5 gap-3">
      <a href={linkTo('home')} onClick={close} className="flex items-center gap-3" aria-label="IVR Auth home">
        <img alt="" className="w-9 h-9" src="/favicon.svg?v=ivr"/>
        {!compact && <span className="text-xl tracking-tight font-bold">IVR Auth</span>}
      </a>
      {close && <button onClick={close} aria-label="Close navigation" className="icon-button ml-auto"><X size={19}/></button>}
    </div>
    <nav aria-label="Main" className="p-3.5 space-y-6">
      {sections.map(section => <div key={section.title} className="space-y-1">
        {section.title && (compact ? <hr className="border-slate-200 dark:border-slate-700"/> :
          <h2 className="text-[11px] uppercase tracking-[0.1em] text-slate-500 dark:text-slate-400 font-semibold px-3 mb-2">{section.title}</h2>)}
        {section.items.map(([id, Icon]) => {
          const active = (page === 'editor' ? 'brands' : page) === id
          return <a key={id} href={linkTo(id)} onClick={close} aria-label={pages[id]}
            title={compact ? pages[id] : undefined} aria-current={active ? 'page' : undefined}
            className={cn('flex items-center gap-3 rounded-lg h-11 px-3 text-sm font-medium transition-colors',
              compact && 'justify-center',
              active ? 'bg-indigo-50 text-indigo-700 font-semibold dark:bg-indigo-500/20 dark:text-indigo-300' :
              'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800')}>
            <Icon size={18} strokeWidth={1.85} className="shrink-0"/>{!compact && pages[id]}
          </a>
        })}
      </div>)}
    </nav>
  </>
}

export default function Navigation({ page, dark, toggleTheme, children }: {
  page: Page; dark: boolean; toggleTheme: () => void; children: React.ReactNode
}) {
  const [compact, setCompact] = useState(false)
  const drawer = useRef<HTMLDialogElement>(null)
  const themeLabel = dark ? 'Light mode' : 'Dark mode'
  return <div className="flex min-h-dvh">
    <aside className={cn('hidden lg:block sticky top-0 h-dvh shrink-0 overflow-y-auto bg-white border-r border-slate-200 dark:border-slate-800 dark:bg-slate-950',
      compact ? 'w-[76px]' : 'w-60')}>
      <Sidebar page={page} compact={compact}/>
    </aside>
    <dialog ref={drawer} aria-label="Navigation" className="m-0 h-dvh max-h-none w-72 text-inherit backdrop:bg-slate-950/40 dark:bg-slate-900"
      onClick={event => { if (event.clientX > event.currentTarget.offsetWidth) drawer.current?.close() }}>
      <Sidebar page={page} close={() => drawer.current?.close()}/>
    </dialog>
    <div className="flex-1 min-w-0">
      <header className="flex items-center justify-between gap-2 h-16 px-3 sm:px-6 bg-white border-b border-slate-200 dark:border-slate-800 dark:bg-slate-950">
        <div className="flex items-center gap-3 text-sm">
          <button className="icon-button hidden lg:flex" aria-label={compact ? 'Expand sidebar' : 'Collapse sidebar'} onClick={() => setCompact(!compact)}><PanelLeft size={18}/></button>
          <button className="icon-button lg:hidden" aria-label="Open navigation" onClick={() => drawer.current?.showModal()}><Menu size={20}/></button>
          <div className="hidden sm:flex items-center gap-3 border-l pl-5 border-slate-200 dark:border-slate-700 text-slate-500 dark:text-slate-400">
            <a className="hover:underline" href={linkTo('home')}>Workspace</a><ChevronRight size={14}/>
          </div>
          <span className="font-semibold">{pages[page]}</span>
        </div>
        <div className="flex items-center gap-2 sm:gap-5">
          <a href="/swagger-ui.html" target="_blank" rel="noopener" aria-label="API docs (opens in new tab)"
            className="flex items-center gap-2 text-sm font-medium text-slate-600 dark:text-slate-300 hover:text-indigo-600">
            <BookOpen size={17}/><span className="hidden sm:inline">API docs</span><ArrowUpRight size={14} className="hidden sm:block"/>
          </a>
          <button className="icon-button" title={themeLabel} aria-label={themeLabel} onClick={toggleTheme}>
            {dark ? <Sun size={19}/> : <Moon size={18}/>}
          </button>
        </div>
      </header>
      <main id="content" tabIndex={-1} className="outline-none">{children}</main>
    </div>
  </div>
}
