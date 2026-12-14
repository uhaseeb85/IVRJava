import { linkTo } from '../lib/navigation'
import { useEffect, useState } from 'react'
import { CheckCircle2, ListChecks, Loader2, Play } from 'lucide-react'
import { describeRiskCondition, RiskValueFields } from '../components/RiskSignals'
import { getBrands, simulatePaths, type BrandSummary, type PathSimulation } from '../lib/api'
import { LEVEL_ORDER, tokenLabel } from '../lib/ivrMeta'
import { editorInputCls } from '../lib/styles'
import { cn } from '../lib/utils'

const card = 'rounded-xl border border-slate-200 bg-white p-5 shadow-sm dark:border-slate-700 dark:bg-slate-800'
const field = 'block space-y-1 text-sm font-semibold text-slate-700 dark:text-slate-200'
const muted = 'text-sm text-slate-500 dark:text-slate-400'
const outcomes = {
  REACHES_TARGET: 'Reaches target',
  BLOCKED_BY_RISK: 'Blocked by risk checks',
  CONFLICTING_CHECKS: 'Conflicting risk checks',
}
type PathResult = PathSimulation['paths'][number]

function PathResultCard({path}: {path: PathResult}) {
  const reached = path.outcome === 'REACHES_TARGET'
  return <article className={card+' space-y-4'} aria-label={'Path '+path.pathNumber}>
    <header className="flex flex-wrap items-start justify-between gap-3">
      <div>
        <p className={muted}>{path.pathNumber===1?'Primary path':'Fallback '+(path.pathNumber-1)}</p>
        <h3 className="text-base font-bold">{path.description || 'Path '+path.pathNumber}</h3>
      </div>
      <span className={cn('rounded-full px-2.5 py-1 text-xs font-semibold',
        reached?'bg-emerald-50 text-emerald-800 dark:bg-emerald-900/40 dark:text-emerald-200':
          'bg-amber-50 text-amber-900 dark:bg-amber-900/40 dark:text-amber-200')}>
        {outcomes[path.outcome]}
      </span>
    </header>
    {path.outcome==='CONFLICTING_CHECKS' && <p className={muted}>No valid signal values satisfy all checks on this path.</p>}
    {Object.keys(path.riskSignals).length>0 && <p className={muted}>
      Tested with {Object.entries(path.riskSignals).map(([code,value])=>code+' = '+value).join(', ')}
    </p>}
    {path.checks.length>0 && <ul className="space-y-1 text-sm">
      {path.checks.map(({condition,actual,matched},index)=><li key={index}>
        {describeRiskCondition(condition)}
        {path.outcome!=='CONFLICTING_CHECKS' && <span className={cn('ml-2 text-xs font-semibold',
          matched?'text-emerald-700 dark:text-emerald-300':'text-amber-800 dark:text-amber-300')}>
          {matched?'Passed':actual==null?'Missing':'Did not pass'}
        </span>}
      </li>)}
    </ul>}
    {!!path.earlierPaths.length && <div className="rounded-lg bg-slate-50 p-3 text-sm dark:bg-slate-900/50">
      <h4 className="font-semibold">How the call gets here</h4>
      <ul className="mt-1 space-y-1">
        {path.earlierPaths.map(earlier=><li key={earlier.pathNumber}>
          <strong>{earlier.description || 'Path '+earlier.pathNumber}</strong>{' '}
          {earlier.failedPrompt ? (
            <span className={muted}>runs out of attempts after {earlier.failedAttempts} failed {tokenLabel(earlier.failedPrompt)} {earlier.failedAttempts===1?'submission':'submissions'}.</span>
          ) : <span className={muted}>is skipped because its risk checks fail.</span>}
        </li>)}
      </ul>
    </div>}
    {reached && <div>
      <h4 className="text-sm font-semibold">Prompts in order</h4>
      <ol className="mt-2 space-y-2 text-sm">
        {path.prompts.map((prompt,index)=><li key={index}
          className="flex flex-wrap items-center gap-x-2 gap-y-1 rounded-lg border border-slate-200 px-3 py-2 dark:border-slate-700">
          <span className="font-semibold">{index+1}. {tokenLabel(prompt.token)}</span>
          <span className={muted}>{prompt.maxAttempts} {prompt.maxAttempts===1?'attempt':'attempts'}</span>
          {prompt.alternatives.length>0 && <span className={muted}>
            · Also accepts {prompt.alternatives.map(tokenLabel).join(', ')}
          </span>}
        </li>)}
      </ol>
    </div>}
  </article>
}

export default function PathSimulator({ initialBrand }: { initialBrand: string }) {
  const [brands,setBrands]=useState<BrandSummary[]>([])
  const [brandId,setBrandId]=useState(initialBrand)
  const [target,setTarget]=useState('')
  const [values,setValues]=useState<Record<string,string>>({})
  const [custom,setCustom]=useState(false)
  const [result,setResult]=useState<PathSimulation>()
  const [error,setError]=useState('')
  const [loading,setLoading]=useState(true)
  const [running,setRunning]=useState(false)

  useEffect(()=>{
    let mounted=true
    getBrands().then(items=>{if(mounted)setBrands(items)})
      .catch(error=>{if(mounted)setError(error instanceof Error?error.message:'Could not load brands.')})
      .finally(()=>{if(mounted)setLoading(false)})
    return ()=>{mounted=false}
  },[])

  const brand=brands.find(item=>item.brandId===brandId)
  const levels=LEVEL_ORDER.filter(level=>Boolean(brand?.levelRules?.[level]) &&
    (!brand?.identificationOnly || level==='NONE'))
  const targetLevel=levels.includes(target as typeof LEVEL_ORDER[number])?target:levels[0] || ''
  const signals=brand?.riskSignals ?? []

  function clearResult() {
    setResult(undefined)
    setError('')
  }

  async function run() {
    if (!brand || !targetLevel) return
    clearResult()
    setRunning(true)
    try {
      const supplied=custom ? Object.fromEntries(Object.entries(values).filter(([,value])=>value!=='')) : undefined
      setResult(await simulatePaths(brand.brandId,targetLevel,supplied))
    } catch (error) {
      setError(error instanceof Error?error.message:'Could not simulate the paths.')
    } finally {
      setRunning(false)
    }
  }

  return <div className="workspace max-w-4xl space-y-5">
    <header>
      <h1 className="text-2xl font-bold">Path simulator</h1>
      <p className={muted+' mt-1'}>Test every configured path with sample inputs. No call session is created.</p>
    </header>
    <fieldset className={card+' space-y-4'} disabled={running || loading}>
      <div className="grid gap-3 sm:grid-cols-2">
        <label className={field}>Brand
          <select className={editorInputCls} value={brandId} onChange={event=>{
            setBrandId(event.target.value)
            setTarget('')
            setValues({})
            setCustom(false)
            clearResult()
          }}>
            <option value="">{loading?'Loading brands…':'Choose a brand'}</option>
            {brands.map(item=><option key={item.brandId} value={item.brandId}>{item.brandId}</option>)}
          </select>
        </label>
        <label className={field}>Target level
          <select className={editorInputCls} value={targetLevel} disabled={!levels.length}
            onChange={event=>{setTarget(event.target.value);clearResult()}}>
            {!levels.length && <option value="">{brand ? 'No paths to simulate' : 'Select a brand first'}</option>}
            {levels.map(level=><option key={level} value={level}>{level==='NONE'?'Identification':level}</option>)}
          </select>
        </label>
      </div>
      {brand && !levels.length && <p className={muted}>This brand has no configured token paths.</p>}
      {!!signals.length && <div className="space-y-3">
        <label className="flex items-center gap-2 text-sm font-medium">
          <input type="checkbox" checked={custom} onChange={event=>{setCustom(event.target.checked);clearResult()}}/> Use the same risk values for every path
        </label>
        {custom && <RiskValueFields signals={signals} getValue={code=>values[code] || ''}
          onChange={(code,value)=>{setValues(current=>({...current,[code]:value}));clearResult()}}/>}
      </div>}
      <div className="flex items-center gap-x-5 gap-y-2 flex-wrap">
      <button type="button" disabled={!targetLevel || running} onClick={run}
        className="inline-flex items-center gap-2 rounded-lg bg-indigo-600 px-4 py-2.5 text-sm font-bold text-white hover:bg-indigo-500 disabled:opacity-50">
        {running?<Loader2 size={15} className="animate-spin"/>:<Play size={15}/>} {running?'Simulating…':'Simulate all paths'}
      </button>
      {brand && <a href={linkTo('editor', brandId)} className="row-action">Edit brand</a>}
      {brand && <a href={linkTo('call', brandId)} className="row-action">Test a call</a>}
      </div>
    </fieldset>
    {error && <p className="rounded-lg bg-red-50 px-4 py-3 text-sm text-red-800 dark:bg-red-900/40 dark:text-red-200" role="alert">{error}</p>}
    {result && <section className="space-y-3" aria-label="Simulation results">
      <div className="flex flex-wrap items-center justify-between gap-2" role="status">
        <h2 className="flex items-center gap-2 text-base font-bold"><ListChecks size={17}/> {result.brandId} · {result.targetLevel}</h2>
        <p className="flex items-center gap-1.5 text-sm font-medium">
          {result.paths.every(path=>path.outcome==='REACHES_TARGET') && <CheckCircle2 size={15} className="text-emerald-600"/>} {result.paths.filter(path=>path.outcome==='REACHES_TARGET').length} of {result.paths.length} reach the target
        </p>
      </div>
      <p className={muted}>Each case starts after caller identification. The final path uses successful token submissions.</p>
      {result.paths.map(path=><PathResultCard path={path} key={path.pathNumber}/>)}
    </section>}
  </div>
}
