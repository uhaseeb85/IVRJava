import { movePath } from '../domain/policy/paths'
import { useState } from 'react'
import { ArrowDown, ArrowUp, Search } from 'lucide-react'
import BrandEditor from '../pages/BrandEditor'
import type { BrandConfig } from '../domain/policy/types'
import { describeGroup, label, type Review } from '../lib/policyReview'

interface Props {
  developer: boolean
  policy: BrandConfig
  update: (policy: BrandConfig) => void
  section: string
  choose: (section: string) => void
  editRule: (index: number) => void
  locked: boolean
  review: Review
}
export default function Library({
  developer,
  policy,
  update,
  section,
  choose,
  editRule,
  locked,
  review,
}: Props) {
  const [search, setSearch] = useState('')
  const levels = policy.identificationOnly ? ['NONE'] : review.levels.filter((l) => l !== 'NONE')
  if (section === 'json' && !developer) section = levels.find((l) => policy.levelRules[l]) || levels[0]
  const current = policy.levelRules[section]
  const catalog = section === 'signals' || section === 'tokens'
  const conditions = [
    ...(policy.levelDetermination?.rules || []).flatMap((r, index) =>
      [r, ...(r.alternatives || [])].map((group, i) => ({
        name:
          (r.description || 'Rule ' + (index + 1)) +
          (i ? ' · Alternative ' + i : '') +
          (r.requirementId ? ' · ' + r.requirementId : ''),
        text: describeGroup(group),
        open: () => editRule(index),
      })),
    ),
    ...Object.entries(policy.levelRules).flatMap(([level, rule]) => {
      const entry = (name: string, riskConditions: typeof rule.riskRequirements) =>
        riskConditions?.length
          ? [
              {
                name: label(level) + ' · ' + name,
                text: describeGroup({ riskConditions }),
                open: () => choose(level),
              },
            ]
          : []
      return [
        ...entry('Level requirements', rule.riskRequirements),
        ...rule.paths.flatMap((path, i) => [
          ...entry(path.description || 'Path ' + (i + 1), path.riskConditions),
          ...(path.riskWaivers || []).flatMap((w) =>
            entry('Waiver · ' + (w.description || path.description), w.when),
          ),
        ]),
      ]
    }),
  ].filter((c) => (c.name + ' ' + c.text).toLowerCase().includes(search.toLowerCase()))
  function move(index: number, direction: number) {
    const paths = movePath(current.paths, index, direction)
    update({ ...policy, levelRules: { ...policy.levelRules, [section]: { ...current, paths } } })
  }
  return (
    <div className="stack">
      {!catalog && (
        <div className="line tabs" role="group" aria-label="Authentication level sections">
          {[...levels, 'conditions', ...(developer ? ['json'] : [])].map((l) => (
            <button key={l} aria-pressed={section === l} onClick={() => choose(l)}>
              {({ NONE: 'Identification', conditions: 'Conditions', json: 'JSON' } as Record<string, string>)[
                l
              ] || label(l)}
            </button>
          ))}
        </div>
      )}
      {section === 'tokens' && (
        <p className="sub">
          Assign supported tokens to primary or backup positions in{' '}
          {policy.identificationOnly ? 'Identification' : 'Auth levels'}. A new token type requires a
          registered validator.
        </p>
      )}
      {section === 'signals' && (
        <button className="link" onClick={() => choose('conditions')}>
          See where risk signals are used
        </button>
      )}
      {section === 'json' ? (
        <pre className="box pad overflow-auto text-xs">{JSON.stringify(policy, null, 2)}</pre>
      ) : section === 'tokens' || section === 'conditions' ? (
        <div className="box pad stack">
          <div className="line">
            <Search size={17} />
            <input
              placeholder="Filter the library"
              aria-label="Filter the library"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
            />
          </div>
          {section === 'tokens' ? (
            Object.entries(review.tokens)
              .filter(([id, name]) => (name + id).toLowerCase().includes(search.toLowerCase()))
              .map(([id, name]) => {
                const used = Object.entries(policy.levelRules).filter(([, rule]) =>
                  rule.paths.some(
                    (path) =>
                      path.requiredTokens.some((code) => code === id) ||
                      Object.values(path.backupTokens || {})
                        .flat()
                        .some((code) => code === id),
                  ),
                )
                return (
                  <div key={id} className="line row-border">
                    <strong>{name}</strong>
                    <code>{id}</code>
                    <span className="grow" />
                    {used.length ? (
                      used.map(([l]) => (
                        <button key={l} className="tag" onClick={() => choose(l)}>
                          {label(l)}
                        </button>
                      ))
                    ) : (
                      <small>Unused</small>
                    )}
                  </div>
                )
              })
          ) : conditions.length ? (
            conditions.map((c, i) => (
              <button key={i} className="choice" onClick={c.open}>
                <span>
                  <strong>{c.name}</strong>
                  <small>{c.text}</small>
                </span>
              </button>
            ))
          ) : (
            <p className="sub">
              No matching conditions. Add a decision rule or risk requirement to see it here.
            </p>
          )}
        </div>
      ) : (
        <fieldset className="stack library" disabled={locked}>
          <BrandEditor draft={policy} section={section} changeDraft={(next) => update(next(policy))} />
          {section === 'signals' && (
            <div className="box pad stack">
              <h2>Built-in signals</h2>
              {review.factors
                .filter((f) => f.builtIn)
                .map((f) => (
                  <div className="row-border" key={f.code}>
                    <strong>{f.label}</strong>
                    <p>{f.description}</p>
                    <small>Default · {f.defaultValue ?? 'Missing'}</small>
                  </div>
                ))}
            </div>
          )}
          {current && (
            <div className="box pad stack">
              <h2>Path order and attempt limits</h2>
              {current.paths.map((path, i) => (
                <div className="line" key={i}>
                  <span>
                    {i + 1}. {path.description || 'Untitled path'}
                  </span>
                  <button
                    className="icon push"
                    disabled={!i}
                    title="Earlier path"
                    onClick={() => move(i, -1)}
                  >
                    <ArrowUp />
                  </button>
                  <button
                    className="icon"
                    disabled={i === current.paths.length - 1}
                    title="Later path"
                    onClick={() => move(i, 1)}
                  >
                    <ArrowDown />
                  </button>
                </div>
              ))}
              <details>
                <summary>Override failed attempts by token</summary>
                <div className="fields mt-3">
                  {[...new Set(current.paths.flatMap((path) => path.requiredTokens))].map((t) => (
                    <label key={t} className="field">
                      {review.tokens[t]}
                      <input
                        type="number"
                        min="1"
                        placeholder={String(current.maxRetriesPerToken)}
                        value={current.tokenRetryLimits?.[t] ?? ''}
                        onChange={(e) => {
                          const limits = { ...current.tokenRetryLimits }
                          if (e.target.value) limits[t] = Math.max(1, Math.trunc(Number(e.target.value)))
                          else delete limits[t]
                          update({
                            ...policy,
                            levelRules: {
                              ...policy.levelRules,
                              [section]: { ...current, tokenRetryLimits: limits },
                            },
                          })
                        }}
                      />
                    </label>
                  ))}
                </div>
              </details>
              <p className="sub">
                Exhausting validation attempts moves to the next eligible path. Exhausting all paths or the
                wrong-token attempts redirects to an agent.
              </p>
            </div>
          )}
        </fieldset>
      )}
    </div>
  )
}
