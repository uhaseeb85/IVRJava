import { useState, useEffect, useCallback, useRef } from 'react'
import { Copy, Check, RotateCcw } from 'lucide-react'
import { type SessionRecord, type SessionStep, upsertSession, loadSessions } from '../lib/sessions'
import { LEVEL_ORDER, TOKEN_DEFAULTS, SAMPLE_CALLERS, tokenLabel, levelsForBrand } from '../lib/ivrMeta'
import { type BrandSummary, type RiskFactorDefinition, getBrands, getRiskFactors } from '../lib/api'
import StatusBadge from '../components/StatusBadge'
import CallSetupCard from '../components/dashboard/CallSetupCard'
import ErrorBanner from '../components/dashboard/ErrorBanner'
import OnCallCard from '../components/dashboard/OnCallCard'
import DevDetailsPanel from '../components/dashboard/DevDetailsPanel'
import RecentSessionsList from '../components/dashboard/RecentSessionsList'

// The resolved risk profile arrives as a flat factor → value map on every auth
// response. Normalise it to string chips, dropping blank entries; null when the
// backend supplied nothing (e.g. a brand with no risk policy).
function readRiskProfile(data: Record<string, unknown> | null | undefined): Record<string, string> | null {
  const raw = data?.riskProfile
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null
  const entries = Object.entries(raw as Record<string, unknown>)
    .filter(([, v]) => v != null && String(v) !== '')
    .map(([k, v]) => [k, String(v)] as const)
  return entries.length > 0 ? Object.fromEntries(entries) : null
}

// Only the factors the user actually filled in go on the wire. Null means
// "omit the field entirely" — never send an empty riskSignals object.
function riskSignalsPayload(signals: Record<string, string>): Record<string, string> | null {
  const entries = Object.entries(signals)
    .filter(([code, value]) => code.trim() !== '' && String(value).trim() !== '')
    .map(([code, value]) => [code, String(value)] as const)
  return entries.length > 0 ? Object.fromEntries(entries) : null
}

// Test Console orchestrator: owns all session/form/UI state and the API
// handlers, and composes the three stages (setup → on-call → dev details)
// from components/dashboard/.
export default function Dashboard({ brandId }: { brandId: string }) {
  const [session, setSession] = useState<SessionRecord | null>(null)
  const [response, setResponse] = useState<Record<string, unknown> | null>(null)
  const [error, setError] = useState('')
  const [errorBody, setErrorBody] = useState('')
  const [form, setForm] = useState<Record<string, string>>({ brandId, callerId: SAMPLE_CALLERS[0].ani })
  const [loading, setLoading] = useState(false)
  const [copied, setCopied] = useState(false)
  const [copiedId, setCopiedId] = useState(false)
  const [showRaw, setShowRaw] = useState(false)
  const [showRequest, setShowRequest] = useState(false)
  const [showDev, setShowDev] = useState(false)
  const [showAdvanced, setShowAdvanced] = useState(false)
  const [lastRequest, setLastRequest] = useState<Record<string, unknown> | null>(null)
  const [lastTiming, setLastTiming] = useState<number | null>(null)
  // Ref so steps always capture their own timing (useState update is async/stale in closures)
  const timingRef = useRef<number>(0)
  const [stats, setStats] = useState({ brands: [] as BrandSummary[] })
  const [recentSessions, setRecentSessions] = useState<SessionRecord[]>([])
  const [showRecent, setShowRecent] = useState(false)
  const [showProcLog, setShowProcLog] = useState(true)
  // Risk: factors available for the selected brand, the values the user typed
  // (blank = "use provider/default"), and the profile the backend resolved.
  const [riskFactors, setRiskFactors] = useState<RiskFactorDefinition[]>([])
  const [riskSignals, setRiskSignals] = useState<Record<string, string>>({})
  const [riskProfile, setRiskProfile] = useState<Record<string, string> | null>(null)

  useEffect(() => {
    const all = loadSessions().filter(rec => rec.brandId === brandId)
    setRecentSessions(all.slice(0, 5))
    getBrands()
      .then(brands => setStats(s => ({ ...s, brands: brands.filter(b => b.brandId === brandId) })))
      .catch(() => setError('Unable to load this brand. Please reload the page.'))
  }, [])

  // Risk factors are brand-specific (built-ins + the brand's declared factors).
  // Risk is optional: when the catalog call fails, silently show no controls.
  useEffect(() => {
    if (!form.brandId) {
      setRiskFactors([])
      setRiskSignals({})
      return
    }
    let cancelled = false
    getRiskFactors(form.brandId)
      .then(factors => { if (!cancelled) setRiskFactors(factors) })
      .catch(() => { if (!cancelled) setRiskFactors([]) })
    // Factor codes are brand-scoped — drop stale values when the brand changes.
    setRiskSignals({})
    return () => { cancelled = true }
  }, [form.brandId])

  const post = useCallback(async (body: Record<string, unknown>): Promise<Record<string, unknown> | null> => {
    setError('')
    setErrorBody('')
    setLoading(true)
    setLastRequest('tokenValue' in body ? { ...body, tokenValue: '[hidden]' } : body)
    setShowRequest(false)
    const start = performance.now()
    try {
      const res = await fetch('/ivr/authenticate', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(body),
      })
      const elapsed = performance.now() - start
      setLastTiming(elapsed)
      timingRef.current = elapsed   // synchronous — available immediately after await post()
      const data = await res.json()
      if (!res.ok) {
        setError(data.message || res.statusText)
        setErrorBody(JSON.stringify(data, null, 2))
        return null
      }
      return data as Record<string, unknown>
    } catch {
      setError('Network error — is the backend running?')
      return null
    } finally {
      setLoading(false)
    }
  }, [])

  const placeCall = async () => {
    if (session) return
    const payload: Record<string, unknown> = {
      brandId: form.brandId,
      callerId: form.callerId || SAMPLE_CALLERS[0].ani,
    }
    if (form.transfer === 'yes') {
      payload.sourceSystemId = 'LEGACY_IVR'
      payload.currentLevel = 'NONE'
      payload.validatedTokens = ['ACCOUNT_NUMBER']
      payload.targetLevel = form.transferLevel || brandLevels[0] || 'STANDARD'
    } else if (needsTargetLevel) {
      // Brands without levelDetermination rules cannot derive a level — the backend
      // rejects the call unless the caller supplies one.
      payload.targetLevel = chosenTargetLevel
    }
    // Optional risk signals (start and transfer both accept them). Omitted when blank.
    const risk = riskSignalsPayload(riskSignals)
    if (risk) payload.riskSignals = risk
    const data = await post(payload)
    if (!data) return
    setResponse(data)
    const resolvedRisk = readRiskProfile(data)
    if (resolvedRisk) setRiskProfile(resolvedRisk)
    const derived = data.targetLevel ? ` → system requires ${String(data.targetLevel)}` : ''
    const step: SessionStep = {
      at: new Date().toISOString(),
      type: 'start',
      label: `Call placed${derived}${form.transfer === 'yes' ? ' (transfer)' : ''}`,
      response: data,
      status: String(data.status ?? 'COLLECTING'),
      timing: timingRef.current || undefined,
    }
    const rec: SessionRecord = {
      id: String(data.sessionId ?? `local-${Date.now()}`),
      brandId: String(payload.brandId),
      callerId: String(payload.callerId),
      targetLevel: String(data.targetLevel ?? 'NONE'),
      startedAt: new Date().toISOString(),
      finalStatus: String(data.status ?? 'COLLECTING'),
      riskProfile: resolvedRisk,
      steps: [step],
    }
    setSession(rec)
    upsertSession(rec)
    setRecentSessions(loadSessions().filter(rec => rec.brandId === brandId).slice(0, 5))
  }

  const appendStep = (step: SessionStep, data: Record<string, unknown>) => {
    if (!session) return
    // The risk profile is fixed once resolved, but carry the latest one forward so
    // chips survive token/escalation steps and a restored session.
    const resolvedRisk = readRiskProfile(data) ?? session.riskProfile ?? null
    if (resolvedRisk) setRiskProfile(resolvedRisk)
    const updated: SessionRecord = {
      ...session,
      targetLevel: String(data.targetLevel ?? session.targetLevel),
      riskProfile: resolvedRisk,
      steps: [...session.steps, step],
      finalStatus: String(data.status ?? session.finalStatus),
    }
    setSession(updated)
    upsertSession(updated)
    setRecentSessions(loadSessions().filter(rec => rec.brandId === brandId).slice(0, 5))
  }

  const submitToken = async () => {
    if (!session || loading) return
    const payload = {
      sessionId: session.id,
      tokenType: form.tokenType || 'PIN',
      tokenValue: form.tokenValue || '',
    }

    // Snapshot the current nextRequiredToken *before* the request so we can tell
    // whether the server kept asking for the same token (= rejection) or advanced.
    const prevStep = session.steps[session.steps.length - 1]
    const prevRequired = prevStep?.response?.nextRequiredToken as string | undefined

    const data = await post(payload)
    if (!data) return
    setResponse(data)
    if (data.processingLog) setShowProcLog(true)   // auto-expand log for every token response

    const currRequired = data.nextRequiredToken as string | undefined
    const remaining = data.remainingAttempts as number | undefined

    // Rejection: the server is still asking for the same required token
    const wasFailure = data.status === 'COLLECTING'
      && currRequired != null
      && currRequired === prevRequired

    const label = wasFailure
      ? `${tokenLabel(payload.tokenType)} not accepted${remaining != null
          ? ` — ${remaining} ${remaining === 1 ? 'try' : 'tries'} left`
          : ''}`
      : `Provided ${tokenLabel(payload.tokenType)}`

    appendStep({
      at: new Date().toISOString(),
      type: 'token',
      label,
      response: data,
      status: String(data.status ?? 'COLLECTING'),
      timing: timingRef.current || undefined,
      failed: wasFailure || undefined,
      remainingAttempts: wasFailure ? remaining : undefined,
    }, data)
  }

  const escalate = async (lvlArg?: string) => {
    if (!session) return
    const level = lvlArg || form.escalateLevel || 'ELEVATED'
    const data = await post({ sessionId: session.id, targetLevel: level })
    if (!data) return
    setResponse(data)
    appendStep({
      at: new Date().toISOString(),
      type: 'escalate',
      label: `Asked for more access → ${level}`,
      response: data,
      status: String(data.status ?? 'COLLECTING'),
      timing: timingRef.current || undefined,
    }, data)
  }

  const reset = () => {
    setSession(null)
    setResponse(null)
    setError('')
    setErrorBody('')
    setLastRequest(null)
    setLastTiming(null)
    setShowAdvanced(false)
    setRiskSignals({})
    setRiskProfile(null)
    setForm(f => ({ brandId: f.brandId, callerId: f.callerId || SAMPLE_CALLERS[0].ani }))
  }

  const restoreSession = (rec: SessionRecord) => {
    reset()
    setForm({ brandId: rec.brandId, callerId: rec.callerId })
    setSession(rec)
    const last = rec.steps.length > 0 ? rec.steps[rec.steps.length - 1].response : null
    if (last) setResponse(last)
    const rp = rec.riskProfile ?? readRiskProfile(last)
    if (rp) setRiskProfile(rp)
  }

  const copyJSON = () => {
    navigator.clipboard.writeText(JSON.stringify(response, null, 2))
    setCopied(true)
    setTimeout(() => setCopied(false), 2000)
  }

  const copyId = () => {
    if (!session) return
    navigator.clipboard.writeText(session.id)
    setCopiedId(true)
    setTimeout(() => setCopiedId(false), 2000)
  }

  const currentStatus = session?.finalStatus?.toUpperCase() ?? 'IDLE'
  const isDone = ['AUTHENTICATED', 'FAILED', 'REDIRECT_TO_AGENT'].includes(currentStatus)
  const sessionActive = !!session && !isDone

  // Drive the token input from the server: auto-select the token it's asking for
  // and pre-fill a valid sample value so the caller never has to guess.
  const nextRequired = response?.nextRequiredToken as string | undefined
  useEffect(() => {
    if (sessionActive && nextRequired) {
      setForm(f => ({ ...f, tokenType: nextRequired, tokenValue: TOKEN_DEFAULTS[nextRequired] ?? '' }))
    }
  }, [nextRequired, sessionActive])

  // Ctrl+Enter shortcut
  useEffect(() => {
    const handler = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key === 'Enter' && sessionActive) {
        e.preventDefault()
        submitToken()
      }
    }
    window.addEventListener('keydown', handler)
    return () => window.removeEventListener('keydown', handler)
  })

  const selectedBrand = stats.brands.find(b => b.brandId === form.brandId)
  const brandLevels = levelsForBrand(selectedBrand)
  const idOnly = !!selectedBrand?.identificationOnly
  // Legacy brands (no levelDetermination) need an explicit target level from the caller.
  const needsTargetLevel = !idOnly && !!selectedBrand && !selectedBrand.levelDetermination
  const chosenTargetLevel = form.targetLevel && brandLevels.includes(form.targetLevel)
    ? form.targetLevel
    : (brandLevels[0] ?? 'STANDARD')
  const canPlaceCall = !!selectedBrand && !loading

  const acceptedTokens = (response?.acceptedTokens as string[] | undefined) ?? []
  const activeToken = form.tokenType || nextRequired || 'PIN'
  const alternatives = acceptedTokens.filter(t => t !== activeToken)

  const currentLevel = String(response?.currentLevel ?? 'NONE')
  const higherLevels = brandLevels.filter(l => LEVEL_ORDER.indexOf(l as typeof LEVEL_ORDER[number]) > LEVEL_ORDER.indexOf(currentLevel.toUpperCase() as typeof LEVEL_ORDER[number]))
  // Identification-only result: the caller was resolved to a single party, no auth level granted.
  const identified = currentStatus === 'AUTHENTICATED' && (idOnly || currentLevel.toUpperCase() === 'NONE')

  const procLog = response?.processingLog as Array<{ level: string; message: string }> | undefined

  // Prefer the freshest resolved profile; fall back to the one stored on the session record.
  const currentRiskProfile = riskProfile ?? session?.riskProfile ?? null

  return (
    <div className="flex flex-col min-h-full">
      {/* Page header */}
      <div className="bg-white dark:bg-slate-800 border-b border-slate-200 dark:border-slate-700 px-8 py-4 flex items-center gap-6 shrink-0">
        <div className="flex-1 min-w-0">
          <p className="text-sm text-slate-500 dark:text-slate-400">Simulate a caller phoning in and getting verified — step by step</p>
        </div>

        {/* Active session pill */}
        {session && (
          <div className="flex items-center gap-3 pl-4 border-l border-slate-200 dark:border-slate-700">
            <div className="flex items-center gap-2 bg-slate-50 dark:bg-slate-700 border border-slate-200 dark:border-slate-600 rounded-lg px-3 py-1.5">
              <span className="text-[10px] text-slate-400 dark:text-slate-500 font-bold uppercase tracking-wider">Call</span>
              <code className="text-xs font-mono text-indigo-600 dark:text-indigo-400">{session.id.slice(0, 10)}…</code>
              <button onClick={copyId} className="text-slate-400 dark:text-slate-500 hover:text-indigo-600 dark:hover:text-indigo-400 transition-colors">
                {copiedId ? <Check size={11} className="text-emerald-500" /> : <Copy size={11} />}
              </button>
            </div>
            <StatusBadge status={currentStatus} />
            <button
              onClick={reset}
              className="flex items-center gap-1.5 text-xs text-slate-500 hover:text-slate-900 transition-colors font-medium"
            >
              <RotateCcw size={12} />New call
            </button>
          </div>
        )}
      </div>

      {/* Content */}
      <div className="flex-1 p-8 overflow-auto">
        <div className="max-w-3xl mx-auto space-y-5">

          {/* STAGE 1 — Who's calling? */}
          {!session && (
            <CallSetupCard
              brands={stats.brands}
              form={form}
              setForm={setForm}
              idOnly={idOnly}
              brandLevels={brandLevels}
              needsTargetLevel={needsTargetLevel}
              targetLevel={chosenTargetLevel}
              canPlaceCall={canPlaceCall}
              loading={loading}
              showAdvanced={showAdvanced}
              setShowAdvanced={setShowAdvanced}
              riskFactors={riskFactors}
              riskSignals={riskSignals}
              setRiskSignals={setRiskSignals}
              onPlaceCall={placeCall}
            />
          )}

          {/* Network / server error (always prominent) */}
          {error && (
            <ErrorBanner error={error} errorBody={errorBody} setErrorBody={setErrorBody} />
          )}

          {/* STAGE 2 — On the call */}
          {session && (
            <OnCallCard
              session={session}
              response={response}
              form={form}
              setForm={setForm}
              loading={loading}
              idOnly={idOnly}
              currentStatus={currentStatus}
              currentLevel={currentLevel}
              sessionActive={sessionActive}
              identified={identified}
              higherLevels={higherLevels}
              activeToken={activeToken}
              alternatives={alternatives}
              riskProfile={currentRiskProfile}
              onSubmitToken={submitToken}
              onEscalate={escalate}
              onReset={reset}
            />
          )}

          {/* STAGE 3 — Developer details */}
          {(session || response) && (
            <DevDetailsPanel
              session={session}
              response={response}
              lastRequest={lastRequest}
              lastTiming={lastTiming}
              procLog={procLog}
              showDev={showDev}
              setShowDev={setShowDev}
              showRequest={showRequest}
              setShowRequest={setShowRequest}
              showRaw={showRaw}
              setShowRaw={setShowRaw}
              showProcLog={showProcLog}
              setShowProcLog={setShowProcLog}
              copied={copied}
              onCopyJSON={copyJSON}
            />
          )}

          {/* Recent sessions (only on the setup stage) */}
          {!session && recentSessions.length > 0 && (
            <RecentSessionsList
              sessions={recentSessions}
              show={showRecent}
              setShow={setShowRecent}
              onRestore={restoreSession}
            />
          )}
        </div>
      </div>
    </div>
  )
}
