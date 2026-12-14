import { useRef, useState, type FormEvent } from 'react'
import { ArrowDown, ArrowRight, ArrowUp, Copy, FilePlus2, Plus, Trash2, Upload } from 'lucide-react'
import {
  buildDocument,
  copyPublished,
  createDraft,
  parsePolicyImport,
  type DirectoryEntry,
  type OnboardingLevel,
  type OnboardingRoute,
  type Prompt,
  type StartMode,
} from '../lib/onboarding'
import { label, studioRequest, type Document } from '../lib/policyReview'
import { LEVELS, TOKENS, tokenLabel } from '../lib/ivrMeta'
import RiskConditionGroupEditor from '../components/RiskConditionGroupEditor'

const MODES: { key: StartMode; title: string; text: string }[] = [
  { key: 'automatic', title: 'Rules pick the level', text: 'A fallback level, refined by decision rules you can add later.' },
  { key: 'requested', title: 'The IVR sends the level', text: 'The phone system decides which level to verify.' },
  { key: 'identity', title: 'Identify the caller only', text: 'No authentication level — just match the caller.' },
]

const newRoute = (tokens: Prompt[] = []): OnboardingRoute => ({
  pathId: crypto.randomUUID(),
  description: '',
  tokens,
  risk: undefined,
})

const newLevel = (level = 'STANDARD'): OnboardingLevel => ({
  level,
  routes: [newRoute(['ACCOUNT_NUMBER', 'PIN'])],
  risk: undefined,
})

function moveItem<T>(items: T[], index: number, direction: -1 | 1): T[] {
  const next = [...items]
  next.splice(index + direction, 0, ...next.splice(index, 1))
  return next
}

interface Props {
  entries: DirectoryEntry[]
  source?: string
  onCreated: (brand: string, id: string) => Promise<void>
}

export default function Onboard({ entries, source, onCreated }: Props) {
  const [method, setMethod] = useState(source ? 'copy' : 'guided')
  const [from, setFrom] = useState(source || '')
  const [id, setId] = useState('')
  const [mode, setMode] = useState<StartMode>('automatic')
  const [levels, setLevels] = useState<OnboardingLevel[]>([newLevel()])
  const [requirement, setRequirement] = useState('')
  const [imported, setImported] = useState<Document>()
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const submitting = useRef(false)
  const brand = id.trim()
  const existing = entries.find((entry) => entry.policy.brandId.toLowerCase() === brand.toLowerCase())
  const validId = /^[a-zA-Z0-9_-]{1,100}$/.test(brand)
  const identity = mode === 'identity'
  const configured = levels.some((entry) => entry.routes.some((route) => route.tokens.length > 0))
  const duplicates = duplicateLevels(levels)
  const ready =
    validId &&
    !existing &&
    !busy &&
    (method === 'guided'
      ? identity || (configured && duplicates.length === 0)
      : method === 'copy'
        ? !!from
        : !!imported)

  async function readFile(file?: File) {
    setImported(undefined)
    setError('')
    if (!file) return
    setBusy(true)
    try {
      const document = parsePolicyImport(await file.text())
      setImported(document)
      setId(document.policy.brandId)
    } catch {
      setError('Select a brand policy JSON file containing a brandId.')
    } finally {
      setBusy(false)
    }
  }

  const patchLevel = (index: number, patch: Partial<OnboardingLevel>) =>
    setLevels((current) => current.map((entry, i) => (i === index ? { ...entry, ...patch } : entry)))

  const patchRoute = (levelIndex: number, routeIndex: number, patch: Partial<OnboardingRoute>) =>
    patchLevel(levelIndex, {
      routes: levels[levelIndex].routes.map((route, i) => (i === routeIndex ? { ...route, ...patch } : route)),
    })

  const toggleToken = (levelIndex: number, routeIndex: number, token: Prompt) => {
    const route = levels[levelIndex].routes[routeIndex]
    const tokens = route.tokens.includes(token)
      ? route.tokens.filter((t) => t !== token)
      : [...route.tokens, token]
    patchRoute(levelIndex, routeIndex, { tokens })
  }

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (!ready || submitting.current) return
    submitting.current = true
    setBusy(true)
    setError('')
    try {
      let requestId: string
      if (method === 'copy') {
        requestId = await createDraft(copyPublished(await studioRequest(from), brand))
      } else if (method === 'import' && imported) {
        requestId = await createDraft({ policy: { ...imported.policy, brandId: brand }, scenarios: imported.scenarios })
      } else {
        requestId = await createDraft(
          buildDocument({ brandId: brand, mode, levels, requirementId: requirement.trim() || undefined }),
        )
      }
      await onCreated(brand, requestId)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Could not create the draft.')
    } finally {
      submitting.current = false
      setBusy(false)
    }
  }

  return (
    <form className="studio onboarding" onSubmit={submit}>
      <div>
        <h1>New brand</h1>
        <p className="sub mt-2">
          Describe what a caller needs to reach each level. Your first release goes live after
          testing, approval and publication.
        </p>
      </div>
      <fieldset disabled={busy} className="stack">
        <div className="start-options">
          {[
            { key: 'guided', title: 'Guided setup', Icon: FilePlus2 },
            { key: 'copy', title: 'Copy a brand', Icon: Copy },
            { key: 'import', title: 'Import JSON', Icon: Upload },
          ].map(({ key, title, Icon }) => (
            <button
              type="button"
              className="choice"
              key={key}
              aria-pressed={method === key}
              onClick={() => {
                if (key !== method) setImported(undefined)
                setMethod(key)
                setError('')
              }}
            >
              <Icon />
              {title}
            </button>
          ))}
        </div>

        <div className="box pad stack">
          {method === 'copy' && (
            <>
              <label className="field">
                Source brand
                <select value={from} onChange={(e) => setFrom(e.target.value)}>
                  <option value="">Choose a published brand</option>
                  {entries
                    .filter((e) => e.published)
                    .map(({ policy }) => (
                      <option key={policy.brandId}>{policy.brandId}</option>
                    ))}
                </select>
              </label>
              <p className="sub">
                Copies the latest published policy and its acceptance scenarios. The new brand has its
                own version history.
              </p>
            </>
          )}
          {method === 'import' && (
            <label className="field">
              Policy file
              <input type="file" accept=".json" onChange={(e) => readFile(e.target.files?.[0])} />
              {imported && (
                <small>
                  {imported.scenarios.length
                    ? imported.scenarios.length + ' acceptance scenarios included.'
                    : 'Add an acceptance scenario in Test before submitting.'}
                </small>
              )}
            </label>
          )}
          <label className="field">
            Brand ID
            <input
              autoComplete="off"
              maxLength={100}
              placeholder="e.g. NORTH_BANK"
              value={id}
              onChange={(e) => setId(e.target.value)}
            />
          </label>
          {existing ? (
            <p className="alert">
              This ID is in use.{' '}
              <a className="underline" href={'#overview/' + encodeURIComponent(existing.policy.brandId)}>
                Open existing policy
              </a>
            </p>
          ) : (
            <p className={brand && !validId ? 'danger' : 'sub'}>
              Use letters, numbers, underscores or hyphens. This ID identifies the brand in IVR calls.
            </p>
          )}
        </div>

        {method === 'guided' && (
          <div className="box pad stack">
            <div className="stack">
              <strong>How does a caller get a level?</strong>
              <div className="start-options">
                {MODES.map((option) => (
                  <button
                    type="button"
                    key={option.key}
                    className="choice"
                    aria-pressed={mode === option.key}
                    onClick={() => setMode(option.key)}
                  >
                    <span>
                      <strong>{option.title}</strong>
                      <small>{option.text}</small>
                    </span>
                  </button>
                ))}
              </div>
            </div>

            {identity ? (
              <p className="sub">
                Identification only: the caller is matched by the tokens you add to the{' '}
                <code>NONE</code> level later in Auth levels. No authentication level is granted.
              </p>
            ) : (
              <div className="stack">
                <div className="line">
                  <strong>What gets a caller to each level?</strong>
                  <span className="grow" />
                  <button
                    type="button"
                    className="link"
                    onClick={() =>
                      setLevels((current) => [
                        ...current,
                        newLevel(LEVELS.find((l) => !current.some((e) => e.level === l)) ?? 'ELEVATED'),
                      ])
                    }
                  >
                    <Plus size={13} /> Add level
                  </button>
                </div>

                {levels.map((entry, levelIndex) => (
                  <div key={levelIndex} className="box pad stack">
                    <div className="line">
                      <label className="field">
                        Level
                        <select
                          value={entry.level}
                          onChange={(e) => patchLevel(levelIndex, { level: e.target.value })}
                        >
                          {LEVELS.map((option) => (
                            <option key={option} value={option}>
                              {label(option)}
                            </option>
                          ))}
                        </select>
                      </label>
                      <span className="grow" />
                      {levels.length > 1 && (
                        <button
                          type="button"
                          className="link"
                          title="Remove level"
                          onClick={() =>
                            setLevels((current) => current.filter((_, i) => i !== levelIndex))
                          }
                        >
                          <Trash2 size={13} /> Remove level
                        </button>
                      )}
                    </div>

                    {entry.routes.map((route, routeIndex) => (
                      <div key={routeIndex} className="rounded-xl border border-slate-200 p-3 stack">
                        <div className="line">
                          <strong className="text-xs uppercase tracking-wide text-slate-500">
                            {routeIndex === 0 ? 'Primary route' : `Alternative route ${routeIndex}`}
                          </strong>
                          <span className="grow" />
                          <button
                            type="button"
                            className="icon"
                            title="Try earlier"
                            aria-label="Move route up"
                            disabled={routeIndex === 0}
                            onClick={() =>
                              patchLevel(levelIndex, {
                                routes: moveItem(entry.routes, routeIndex, -1),
                              })
                            }
                          >
                            <ArrowUp size={13} />
                          </button>
                          <button
                            type="button"
                            className="icon"
                            title="Try later"
                            aria-label="Move route down"
                            disabled={routeIndex === entry.routes.length - 1}
                            onClick={() =>
                              patchLevel(levelIndex, {
                                routes: moveItem(entry.routes, routeIndex, 1),
                              })
                            }
                          >
                            <ArrowDown size={13} />
                          </button>
                          {entry.routes.length > 1 && (
                            <button
                              type="button"
                              className="icon"
                              title="Remove route"
                              aria-label="Remove route"
                              onClick={() =>
                                patchLevel(levelIndex, {
                                  routes: entry.routes.filter((_, i) => i !== routeIndex),
                                })
                              }
                            >
                              <Trash2 size={13} />
                            </button>
                          )}
                        </div>

                        <p className="text-xs text-slate-500">
                          Tokens in the order the IVR should ask for them:
                        </p>
                        {route.tokens.length === 0 ? (
                          <p className="text-xs italic text-slate-400">No tokens yet.</p>
                        ) : (
                          <ol className="stack">
                            {route.tokens.map((token, tokenIndex) => (
                              <li key={token} className="line rounded-lg border border-slate-200 px-2 py-1">
                                <span className="w-4 text-center text-xs font-bold text-slate-400">
                                  {tokenIndex + 1}
                                </span>
                                <span className="grow text-sm">{tokenLabel(token)}</span>
                                <button
                                  type="button"
                                  className="icon"
                                  title="Ask earlier"
                                  aria-label={`Move ${tokenLabel(token)} earlier`}
                                  disabled={tokenIndex === 0}
                                  onClick={() =>
                                    patchRoute(levelIndex, routeIndex, {
                                      tokens: moveItem(route.tokens, tokenIndex, -1),
                                    })
                                  }
                                >
                                  <ArrowUp size={12} />
                                </button>
                                <button
                                  type="button"
                                  className="icon"
                                  title="Ask later"
                                  aria-label={`Move ${tokenLabel(token)} later`}
                                  disabled={tokenIndex === route.tokens.length - 1}
                                  onClick={() =>
                                    patchRoute(levelIndex, routeIndex, {
                                      tokens: moveItem(route.tokens, tokenIndex, 1),
                                    })
                                  }
                                >
                                  <ArrowDown size={12} />
                                </button>
                                <button
                                  type="button"
                                  className="icon"
                                  title="Remove token"
                                  aria-label={`Remove ${tokenLabel(token)}`}
                                  onClick={() => toggleToken(levelIndex, routeIndex, token)}
                                >
                                  <Trash2 size={12} />
                                </button>
                              </li>
                            ))}
                          </ol>
                        )}
                        <div className="line tabs">
                          {TOKENS.filter((t) => !route.tokens.includes(t)).map((token) => (
                            <button
                              type="button"
                              key={token}
                              onClick={() => toggleToken(levelIndex, routeIndex, token)}
                            >
                              <Plus size={11} /> {tokenLabel(token)}
                            </button>
                          ))}
                        </div>

                        <details>
                          <summary className="text-xs font-semibold text-slate-500">
                            Only offer this route when risk signals match
                          </summary>
                          <div className="mt-2">
                            <RiskConditionGroupEditor
                              value={route.risk}
                              factors={[]}
                              onChange={(risk) => patchRoute(levelIndex, routeIndex, { risk })}
                              emptyLabel="Always offered — no risk gate."
                            />
                          </div>
                        </details>
                      </div>
                    ))}

                    <button
                      type="button"
                      className="link"
                      onClick={() =>
                        patchLevel(levelIndex, { routes: [...entry.routes, newRoute()] })
                      }
                    >
                      <Plus size={13} /> Add another route to {label(entry.level)}
                    </button>

                    <details>
                      <summary className="text-xs font-semibold text-slate-500">
                        Conditions to reach {label(entry.level)} (any route)
                      </summary>
                      <div className="mt-2">
                        <RiskConditionGroupEditor
                          value={entry.risk}
                          factors={[]}
                          onChange={(risk) => patchLevel(levelIndex, { risk })}
                          emptyLabel="No risk requirements — any caller can reach this level."
                        />
                      </div>
                    </details>
                  </div>
                ))}

                {duplicates.length > 0 && (
                  <p className="alert">
                    {duplicates.join(' and ')} ask for the same tokens, so the higher level can be
                    reached without proving anything new. Give each level a distinctive token or risk
                    condition.
                  </p>
                )}
              </div>
            )}

            <label className="field">
              Requirement ID (optional)
              <input value={requirement} placeholder="AUTH-104" onChange={(e) => setRequirement(e.target.value)} />
            </label>
          </div>
        )}

        {method === 'guided' && (
          <div className="interpret">
            <strong>First acceptance scenarios</strong>
            {identity ? (
              <p>A matched caller is identified without further prompts.</p>
            ) : configured ? (
              levels
                .filter((entry) => entry.routes.some((route) => route.tokens.length > 0))
                .map((entry, index) => (
                  <p key={index}>
                    To reach {label(entry.level)}:{' '}
                    {entry.routes
                      .filter((route) => route.tokens.length > 0)
                      .map((route) => route.tokens.map(tokenLabel).join(' → '))
                      .join(' or ')}
                    .
                  </p>
                ))
            ) : (
              <p>Add at least one token to a route.</p>
            )}
          </div>
        )}

        {error && (
          <p role="alert" className="alert">
            {error}
          </p>
        )}
        <div className="line">
          <a className="secondary" href="#brands">
            Cancel
          </a>
          <button type="submit" disabled={!ready} className="primary push">
            {busy ? 'Working…' : 'Create draft'}
            <ArrowRight />
          </button>
        </div>
      </fieldset>
    </form>
  )
}

/** Pairs of levels whose route token sets are identical (a free promotion). */
function duplicateLevels(levels: OnboardingLevel[]): string[] {
  const fingerprint = (entry: OnboardingLevel) => {
    const tokens = new Set(entry.routes.flatMap((route) => route.tokens))
    return [...tokens].sort().join('|')
  }
  const seen = new Map<string, string>()
  const clashes: string[] = []
  for (const entry of levels) {
    const tokens = fingerprint(entry)
    if (!tokens) continue
    const previous = seen.get(tokens)
    if (previous) clashes.push(previous + ' and ' + label(entry.level))
    else seen.set(tokens, label(entry.level))
  }
  return clashes
}
