import { useRef, useState, type FormEvent } from 'react'
import { Copy, FilePlus2, Upload, ArrowRight } from 'lucide-react'
import { copyPublished, createDraft, initialPolicy, parsePolicyImport, type DirectoryEntry, type Prompt, type StartMode } from '../lib/onboarding'
import { label, studioRequest, type Document } from '../lib/policyReview'
import { LEVELS, TOKENS, promptOrder, tokenLabel } from '../lib/ivrMeta'

interface Props {
  entries: DirectoryEntry[]
  source?: string
  onCreated: (brand: string,id:string) => Promise<void>
}

export default function Onboard({entries,source,onCreated}: Props) {
  const [method,setMethod] = useState(source ? 'copy' : 'guided')
  const [from,setFrom] = useState(source || '')
  const [id,setId] = useState('')
  const [mode,setMode] = useState<StartMode>('automatic')
  const [level,setLevel] = useState('STANDARD')
  const [prompts,setPrompts] = useState<Prompt[]>(['ACCOUNT_NUMBER','PIN'])
  const [requirement,setRequirement] = useState('')
  const [imported,setImported] = useState<Document>()
  const [error,setError] = useState('')
  const [busy,setBusy] = useState(false)
  const submitting=useRef(false)
  const brand = id.trim()
  const existing = entries.find(entry=>entry.policy.brandId.toLowerCase() === brand.toLowerCase())
  const validId = /^[a-zA-Z0-9_-]{1,100}$/.test(brand)
  const identity = mode === 'identity'
  const ready = validId && !existing && !busy &&
    (method === 'guided' ? identity || prompts.length > 0 : method === 'copy' ? !!from : !!imported)

  async function readFile(file?: File) {
    setImported(undefined)
    setError('')
    if (!file) return
    setBusy(true)
    try {
      const document=parsePolicyImport(await file.text())
      setImported(document)
      setId(document.policy.brandId)
    } catch {
      setError('Select a brand policy JSON file containing a brandId.')
    } finally { setBusy(false) }
  }

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!ready || submitting.current) return
    submitting.current=true
    setBusy(true)
    setError('')
    try {
      let requestId:string
      if (method === 'copy') {
        requestId=await createDraft(copyPublished(await studioRequest(from),brand))
      } else if (method === 'import' && imported) {
        requestId=await createDraft({ policy:{...imported.policy,brandId:brand},scenarios:imported.scenarios })
      } else {
        requestId=await createDraft(initialPolicy(brand,mode,level,prompts,requirement.trim()))
      }
      await onCreated(brand,requestId)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Could not create the draft.')
    } finally { submitting.current=false;setBusy(false) }
  }

  return <form className="studio onboarding" onSubmit={submit}>
    <div><h1>New brand</h1><p className="sub mt-2">Start a draft. Your first release goes live after testing, approval and publication.</p></div>
    <fieldset disabled={busy} className="stack">
      <div className="start-options">
        {[{key:'guided', title:'Guided setup',Icon:FilePlus2}, {key:'copy',title:'Copy a brand',Icon:Copy},
          {key:'import',title:'Import JSON',Icon:Upload}].map(({key,title,Icon})=>
            <button type="button" className="choice" key={key} aria-pressed={method === key} onClick={()=>{
              if (key !== method) setImported(undefined)
              setMethod(key)
              setError('')
            }}><Icon/>{title}</button>)}
      </div>
      <div className="box pad stack">
        {method === 'copy' && <>
          <label className="field">Source brand<select value={from} onChange={e=>setFrom(e.target.value)}>
            <option value="">Choose a published brand</option>
            {entries.filter(e=>e.published).map(({policy})=><option key={policy.brandId}>{policy.brandId}</option>)}
          </select></label>
          <p className="sub">Copies the latest published policy and its acceptance scenarios. The new brand has its own version history.</p>
        </>}
        {method === 'import' && <label className="field">Policy file<input type="file" accept=".json" onChange={e=>readFile(e.target.files?.[0])}/>
          {imported&&<small>{imported.scenarios.length?imported.scenarios.length+' acceptance scenarios included.':'Add an acceptance scenario in Test before submitting.'}</small>}
        </label>}
        <label className="field">Brand ID<input autoComplete="off" maxLength={100} placeholder="e.g. NORTH_BANK" value={id} onChange={e=>setId(e.target.value)}/></label>
        {existing ? <p className="alert">This ID is in use. <a className="underline" href={'#overview/'+encodeURIComponent(existing.policy.brandId)}>Open existing policy</a></p>
          : <p className={brand && !validId ? 'danger' : 'sub'}>Use letters, numbers, underscores or hyphens. This ID identifies the brand in IVR calls.</p>}
        {method === 'guided' && <>
          <div className="fields">
            <label className="field">Starting level<select value={mode} onChange={e=>setMode(e.target.value as StartMode)}>
              <option value="automatic">Use a default and decision rules</option>
              <option value="requested">Let the IVR request a level</option>
              <option value="identity">Identify the caller only</option>
            </select></label>
            {!identity && <label className="field">{mode === 'automatic' ? 'Default level' : 'First supported level'}
              <select value={level} onChange={e=>setLevel(e.target.value)}>{LEVELS.map(l=><option key={l} value={l}>{label(l)}</option>)}</select>
            </label>}
            <label className="field">Requirement ID (optional)<input value={requirement} placeholder="AUTH-104" onChange={e=>setRequirement(e.target.value)}/></label>
          </div>
          {!identity && <div className="stack"><strong>What should the caller provide?</strong>
            <div className="line tabs">{TOKENS.map(t=><button type="button" key={t} aria-pressed={prompts.includes(t)}
              onClick={()=>setPrompts(prompts.includes(t) ? prompts.filter(p=>p!==t) : promptOrder([...prompts,t]))}>{tokenLabel(t)}</button>)}</div>
            <p className="sub">The engine asks for selected prompts in the order shown. Each step starts with three attempts. Adjust retries and fallback paths in Auth levels.</p>
          </div>}
        </>}
      </div>
      {method === 'guided' && <div className="interpret">
        <strong>First acceptance scenario</strong>
        <p>{identity ? 'A matched caller is identified without further prompts.' : prompts.length ?
          'An active customer completes '+prompts.map(tokenLabel).join(' → ')+' and reaches '+label(level)+'.' : 'Choose at least one prompt.'}</p>
      </div>}
      {error && <p role="alert" className="alert">{error}</p>}
      <div className="line"><a className="secondary" href="#brands">Cancel</a>
        <button type="submit" disabled={!ready} className="primary push">{busy ? 'Working…' : 'Create draft'}<ArrowRight/></button>
      </div>
    </fieldset>
  </form>
}
