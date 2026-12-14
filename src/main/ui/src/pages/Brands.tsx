import { useEffect, useState, useRef } from 'react'
import Welcome from '../components/Welcome'
import { linkTo } from '../lib/navigation'
import { brandOverview } from '../lib/brandOverview'
import { Plus, Trash2, Shield, Search, Pencil, ArrowRight, Route, Download, Upload, Copy } from 'lucide-react'
import { cn } from '../lib/utils'
import { type BrandSummary as Brand, getBrands, deleteBrand as apiDeleteBrand, cloneBrand, exportBrandJson, importBrandFromJson } from '../lib/api'
import EmptyState from '../components/EmptyState'

const levelColors: Record<string, string> = {
  BASIC: 'bg-slate-100 text-slate-600 dark:bg-slate-700 dark:text-slate-200',
  STANDARD: 'bg-blue-50 text-blue-700 dark:bg-blue-500/20 dark:text-blue-200',
  ELEVATED: 'bg-violet-50 text-violet-700 dark:bg-violet-500/20 dark:text-violet-200',
  ADMIN: 'bg-orange-50 text-orange-800 dark:bg-orange-500/20 dark:text-orange-200',
  'ID only': 'bg-teal-50 text-teal-800 dark:bg-teal-500/20 dark:text-teal-200',
}
const avatars = [
  'bg-blue-100 text-blue-800', 'bg-violet-100 text-violet-800', 'bg-amber-100 text-amber-800',
  'bg-teal-100 text-teal-800', 'bg-rose-100 text-rose-800',
]

function BrandRow({ brand, actions }: { brand: Brand; actions?: React.ReactNode }) {
  const { brandId } = brand
  const { initials, levels, pathCount, riskCount } = brandOverview(brand)
  const color = Array.from(brandId).reduce((sum, char) => sum + char.charCodeAt(0), 0) % avatars.length
  return <li className="brand-row hover:bg-slate-50/70 dark:hover:bg-slate-700/40">
    <a href={linkTo('editor', brandId)} className="flex items-center gap-3 font-semibold min-w-0 hover:text-indigo-600">
      <span className={cn('rounded-lg grid place-items-center w-9 h-9 text-xs shrink-0', avatars[color])} aria-hidden="true">{initials}</span>
      <span className="break-words min-w-0">{brandId}</span>
    </a>
    <div className="flex flex-wrap gap-1.5">
      {levels.length ? levels.map(level =>
        <span key={level} className={cn('rounded-md text-[11px] font-semibold px-2 py-1', levelColors[level] ?? levelColors.BASIC)}>
          {level === 'ID only' ? level : level[0] + level.slice(1).toLowerCase()}
        </span>) : <span className="text-slate-500">No levels</span>}
    </div>
    <div className="text-slate-600 dark:text-slate-300">{pathCount}<span className="row-label">{pathCount === 1 ? ' path' : ' paths'}</span></div>
    <div className="text-slate-600 dark:text-slate-300">{riskCount}<span className="row-label">{riskCount === 1 ? ' risk signal' : ' risk signals'}</span></div>
    <div className="flex flex-wrap items-center gap-2 sm:gap-4">
      <a className="row-action" aria-label={'Edit ' + brandId} href={linkTo('editor', brandId)}><Pencil size={14}/>Edit</a>
      {pathCount > 0 && <a className="row-action" aria-label={'Simulate ' + brandId} href={linkTo('path-simulator', brandId)}><Route size={15}/>Simulate</a>}
      {actions}
    </div>
  </li>
}

export default function Brands({ overview = false }: { overview?: boolean }) {
  const cloneModal = useRef<HTMLDialogElement>(null)
  const [brands, setBrands] = useState<Brand[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [search, setSearch] = useState('')
  const [toast, setToast] = useState<{ msg: string; ok: boolean } | null>(null)
  const [cloneDialog, setCloneDialog] = useState<string | null>(null)
  const [cloneName, setCloneName] = useState('')
  const fileInputRef = useRef<HTMLInputElement>(null)

  const showToast = (msg: string, ok: boolean) => {
    setToast({ msg, ok })
    setTimeout(() => setToast(null), 3000)
  }

  const load = async () => {
    setLoading(true)
    setError('')
    try { setBrands((await getBrands()).sort((a,b) => a.brandId.localeCompare(b.brandId))) }
    catch { setError('Failed to load brands — is the backend running?') }
    finally { setLoading(false) }
  }

  useEffect(() => { load() }, [])
  useEffect(() => {
    if (cloneDialog) cloneModal.current?.showModal()
    else cloneModal.current?.close()
  }, [cloneDialog])

  const deleteBrand = async (id: string) => {
    if (!confirm(`Delete brand "${id}"? This cannot be undone.`)) return
    try {
      await apiDeleteBrand(id)
      setBrands(prev => prev.filter(b => b.brandId !== id))
    } catch (e) {
      showToast(e instanceof Error ? e.message : 'Delete failed', false)
    }
  }

  const handleClone = async () => {
    if (!cloneDialog || !cloneName.trim()) return
    try {
      await cloneBrand(cloneDialog, cloneName.trim())
      showToast(`Brand "${cloneName}" created from clone`, true)
      setCloneDialog(null)
      setCloneName('')
      load()
    } catch (e) {
      showToast(e instanceof Error ? e.message : 'Clone failed', false)
    }
  }

  const handleExport = async (id: string) => {
    try {
      const blob = await exportBrandJson(id)
      const url = URL.createObjectURL(blob)
      const a = document.createElement('a')
      a.href = url
      a.download = `${id.toLowerCase()}.json`
      a.click()
      URL.revokeObjectURL(url)
      showToast(`Exported "${id}"`, true)
    } catch {
      showToast('Export failed', false)
    }
  }

  const handleImport = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0]
    if (!file) return
    try {
      const text = await file.text()
      await importBrandFromJson(text)
      showToast(`Imported "${file.name}"`, true)
      load()
    } catch (err) {
      showToast(err instanceof Error ? err.message : 'Import failed', false)
    }
    if (fileInputRef.current) fileInputRef.current.value = ''
  }

  const filtered = brands.filter(b =>
    !search || b.brandId.toLowerCase().includes(search.toLowerCase())
  )

  const Heading = overview ? 'h2' : 'h1'
  const visible = overview && !search ? filtered.slice(0, 5) : filtered

  return (
    <div className="workspace">
      {toast && (
        <div className={cn(
          'fixed bottom-6 right-6 rounded-xl px-5 py-3 text-sm font-semibold shadow-xl z-50 transition-all',
          toast.ok ? 'bg-slate-900 dark:bg-slate-700 text-white' : 'bg-red-600 text-white'
        )}>
          {toast.msg}
        </div>
      )}

      {/* Clone dialog */}
      <dialog ref={cloneModal} aria-labelledby="clone-title" onCancel={() => setCloneDialog(null)}
        className="surface text-inherit p-6 w-96 max-w-[92%] backdrop:bg-black/50">
            <h3 id="clone-title" className="font-bold mb-1">Clone brand</h3>
            <p className="text-sm text-slate-500 dark:text-slate-400 mb-4">
              Create a copy of <span className="font-semibold text-slate-700 dark:text-slate-300">{cloneDialog}</span> with a new ID:
            </p>
            <input
              className="w-full rounded-lg border border-slate-200 dark:border-slate-600 bg-white dark:bg-slate-700 px-3 py-2.5 text-sm dark:text-slate-200 placeholder:text-slate-400 focus:outline-none focus:ring-2 focus:ring-indigo-500/30 mb-4"
              aria-label="New brand ID" placeholder="e.g. BRAND_C"
              value={cloneName}
              autoFocus
              onChange={e => setCloneName(e.target.value)}
              onKeyDown={e => e.key === 'Enter' && handleClone()}
            />
            <div className="flex justify-end gap-3">
              <button
                onClick={() => setCloneDialog(null)}
                className="px-4 py-2 text-sm font-semibold text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-slate-200 transition-colors"
              >
                Cancel
              </button>
              <button
                onClick={handleClone}
                disabled={!cloneName.trim()}
                className="px-4 py-2 rounded-lg bg-indigo-600 text-sm font-bold text-white hover:bg-indigo-500 disabled:opacity-50 transition-colors"
              >
                Clone
              </button>
            </div>
      </dialog>

      {/* Hidden file input for import */}
      <input
        ref={fileInputRef}
        type="file"
        accept=".json"
        className="hidden"
        onChange={handleImport}
      />

      {overview && <Welcome/>}
      <div className="mb-4 flex flex-wrap gap-3 items-center justify-between">
        <Heading className="text-xl font-bold tracking-tight flex items-center gap-2">
          Brands
          {!loading && !error && <span className="text-xs bg-slate-200/70 text-slate-600 dark:bg-slate-700 dark:text-slate-200 rounded-full px-2 py-0.5">{brands.length}</span>}
        </Heading>
        <div className="flex flex-wrap items-center gap-3 sm:gap-5">
          {(brands.length > 0 || search) && <label className="relative">
            <Search size={15} className="absolute left-3 top-1/2 -translate-y-1/2 text-slate-400 pointer-events-none"/>
            <input className="w-44 sm:w-56 rounded-lg border border-slate-200 dark:border-slate-600 bg-white dark:bg-slate-800 pl-9 pr-3 py-2 text-sm"
              type="search" placeholder="Search brands" aria-label="Search brands"
              value={search} onChange={e => setSearch(e.target.value)}/>
          </label>}
          {overview ? <a href={linkTo('brands')} className="row-action text-sm">View all <ArrowRight size={15}/></a> :
            <>
              <button onClick={() => fileInputRef.current?.click()} className="row-action text-sm"><Upload size={15}/>Import</button>
              <a className="primary" href={linkTo('editor')}><Plus size={16}/>New brand</a>
            </>}
        </div>
      </div>
      <section className="surface overflow-hidden" aria-label="Configured brands">
        {error ? <div className="p-6" role="alert">{error} <button className="row-action" onClick={load}>Retry</button></div> :
          loading ? <p role="status" className="p-6 text-sm animate-pulse">Loading brands…</p> :
          visible.length === 0 ? <EmptyState icon={Shield}
            title={search ? 'No brands match “' + search + '”' : 'No brands configured'}
            subtitle={search ? 'Try a different search term' : 'Create your first brand to get started'}>
            {search ? <button onClick={() => setSearch('')} className="row-action mt-3">Clear search</button> :
              <a href={linkTo('editor')} className="primary mt-4"><Plus size={15}/>New brand</a>}
          </EmptyState> :
          <div className={overview ? 'brand-table' : 'brand-table manage'}>
            <div aria-hidden="true" className="brand-row headings">
              <span>Brand</span><span>Auth levels</span><span>Paths</span><span>Risk signals</span><span>Actions</span>
            </div>
            <ul className="divide-y divide-slate-100 dark:divide-slate-700">
              {visible.map(brand => <BrandRow key={brand.brandId} brand={brand} actions={!overview &&
                <div className="flex items-center border-l pl-2 border-slate-200 dark:border-slate-600">
                  <button className="icon-button" onClick={() => { setCloneDialog(brand.brandId); setCloneName('') }}
                    title="Clone brand" aria-label={'Clone ' + brand.brandId}><Copy size={15}/></button>
                  <button className="icon-button" onClick={() => handleExport(brand.brandId)}
                    title="Export JSON" aria-label={'Export ' + brand.brandId}><Download size={15}/></button>
                  <button className="icon-button hover:text-red-600" onClick={() => deleteBrand(brand.brandId)}
                    title="Delete brand" aria-label={'Delete ' + brand.brandId}><Trash2 size={15}/></button>
                </div>
              }/>)}
            </ul>
            {visible.length < filtered.length && <div className="border-t border-slate-100 dark:border-slate-700 px-5 py-3 text-xs text-slate-500 dark:text-slate-400">
              Showing {visible.length} of {filtered.length} brands
            </div>}
          </div>}
      </section>
    </div>
  )
}
