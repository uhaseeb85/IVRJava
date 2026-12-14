import { useState } from 'react'
import { Plus, Search, Pencil, Download, Copy, GitBranch, ChevronRight } from 'lucide-react'
import { exportBrandJson } from '../lib/api'
import { pageHref } from '../lib/navigation'
import { label } from '../lib/policyReview'
import {requestLink,finished,unconfirmedRelease,type Member,type Ticket} from '../lib/staff'
import {requestTask} from '../lib/requestTask'
import { type DirectoryEntry } from '../lib/onboarding'

interface Props {
  entries: DirectoryEntry[]
  tickets: Ticket[]
  developer:boolean
  me:Member
  resume:Record<string,string>
  onCreate: (source?: string) => void
}

export default function Brands({entries,tickets,developer,me,resume,onCreate}: Props) {
  const [search,setSearch] = useState('')
  const [error,setError] = useState('')
  const filtered = entries.filter(e=>e.policy.brandId.toLowerCase().includes(search.trim().toLowerCase()))

  async function download(id: string) {
    try {
      const url = URL.createObjectURL(await exportBrandJson(id))
      const a = document.createElement('a')
      a.href = url
      a.download = id.toLowerCase()+'.json'
      a.click()
      URL.revokeObjectURL(url)
    } catch { setError('Could not export the published policy.') }
  }

  return <div className="studio">
    <header className="line"><h1>Brands</h1>
      <button className="primary push" onClick={()=>onCreate()}><Plus/>New brand</button>
    </header>
    <div className="line"><Search size={17}/><input aria-label="Search brands" placeholder="Search brands" value={search} onChange={e=>setSearch(e.target.value)}/>
      <span className="sub">{filtered.length} of {entries.length} brands</span>
    </div>
    {error && <p className="alert" role="alert">{error}</p>}
    {!filtered.length && <p className="box pad">{search ? 'No matching brands.' : 'Create your first brand with guided setup or import a JSON policy.'}</p>}
    <div className="brand-grid">
      {filtered.map(entry=>{
        const {policy,stage,published} = entry
        const id = policy.brandId
        const levels = Object.keys(policy.levelRules || {})
        const count = policy.levelDetermination?.rules?.length || 0
        const requests=tickets.filter(t=>t.brand===id&&!finished(t.status))
        const onlyRequest=requests.length===1?requests[0]:undefined
        const pendingRelease=requests.find(t=>t.status==='VERIFYING'||t.status==='ACTIVATING')
        const releaseStatus=unconfirmedRelease(pendingRelease?.status)
        const url=(page:string,section='')=>pageHref(page,id,section,{request:!published?onlyRequest?.id:undefined})
        const start=pageHref('overview',id,'',{start:true})
        const workLink=(t:Ticket)=>{
          const task=requestTask(t,me)
          return <a className={onlyRequest?'primary':'choice'} key={t.id}
            href={(task.page==='overview'&&resume[t.id]) || requestLink(t.id,id,task.page,{thread:task.thread})}>
            <span><strong>{task.label} · {t.title}</strong><small>{label(t.status)} · {t.owner}</small></span><ChevronRight size={16}/>
          </a>
        }
        return <article key={id} className="box pad stack">
          <div className="line"><h2><a href={url('overview')}>{id}</a></h2>
            <span className={'pill push '+(published&&!releaseStatus?'Pass':'changed')}>{releaseStatus||(published?'Published':'First release pending')}</span></div>
          <div className="line sub"><GitBranch size={15}/>{policy.identificationOnly ? 'Identification only' :
            policy.levelDetermination ? count+' decision '+(count===1?'rule':'rules')+' · Default '+label(policy.levelDetermination.defaultLevel) : 'IVR selects the level'}</div>
          <div className="line">{levels.map(l=><a key={l} className="tag" href={url('library',l)}>{l==='NONE'?'Identity':label(l)}</a>)}
            {!published && <span className="sub">Awaiting first release</span>}</div>
          {onlyRequest&&workLink(onlyRequest)}
          {requests.length>1&&<details><summary>Choose a request ({requests.length})</summary>
            <div className="stack mt-2">{requests.map(workLink)}</div></details>}
          <div className="line row-border mt-auto">
            {(published||!requests.length)&&<a className={requests.length?'link':'primary'} href={start}><Pencil/>
              {requests.length?'Start separate change':stage==='DRAFT'?'Continue as request':'Start a change'}</a>}
            {published&&<a className="link" href={url('overview')}>{releaseStatus?'View installed policy':'View live policy'}<ChevronRight/></a>}
            <span className="grow"/>
            {published && <>
              <button className="icon" title="Copy published policy" aria-label={'Copy '+id} onClick={()=>onCreate(id)}><Copy/></button>
              {developer && <button className="icon" title="Export published JSON" aria-label={'Export '+id} onClick={()=>download(id)}><Download/></button>}
            </>}

          </div>
        </article>
      })}
    </div>
  </div>
}
