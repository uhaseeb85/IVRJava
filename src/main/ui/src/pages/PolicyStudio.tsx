import { policyChecklist } from '../domain/policy/checklist'
import { useEffect, useState, type RefObject } from 'react'
import {
  ArrowRight,
  Check,
  ChevronRight,
  CircleAlert,
  Fingerprint,
  GitBranch,
  Layers,
  ListChecks,
  Pencil,
  Radio,
  Redo2,
  Route,
  ShieldCheck,
  Undo2,
  Waypoints,
} from 'lucide-react'
import { useWorkspace } from '../studio/useWorkspace'
import { label, type Action } from '../lib/policyReview'
import { pageHref, policyPages, policyStep, releasePages } from '../lib/navigation'
import Rules from '../studio/Rules'
import Implementation from '../studio/Implementation'
import Flow from '../studio/Flow'
import Library from '../studio/Library'
import Scenarios, { scenarioStatus, outcomeText } from '../studio/Scenarios'
import { requestLink, unconfirmedRelease, type Member, type Ticket } from '../lib/staff'
import { requestTask } from '../lib/requestTask'
import { Discussion } from '../studio/Collaboration'
import { Impact, Versions } from '../studio/Review'
import type { BrandConfig } from '../domain/policy/types'
import { validateBrand } from '../lib/api'

const titles = Object.fromEntries([...releasePages, ...policyPages])
const outcomes: Record<string, string> = {
  SUBMITTED: 'Submitted for technical review.',
  BUSINESS_REVIEW: 'Sent to business for review.',
  VALIDATION: 'Accepted by business. Independent technical approval is next.',
  APPROVED: 'Approved. Ready for activation.',
  VERIFYING: 'Activation is awaiting runtime confirmation.',
  LIVE: 'Runtime activation confirmed.',
  FAILED: 'Activation needs attention. Review the runtime and release history.',
  CHANGES_REQUESTED: 'Returned to the author with feedback.',
  IN_REVIEW: 'Technical review is in progress.',
  REJECTED: 'Request rejected.',
  WITHDRAWN: 'Request withdrawn.',
  DRAFT: 'Draft ready to edit.',
}
interface Props {
  remote?: Ticket
  ticket: string
  me: Member
  developer: boolean
  page: string
  brand: string
  section: string
  start: boolean
  thread?: string
  from?: string
  requests: Ticket[]
  go: (page: string, section?: string) => void
  dirty: RefObject<boolean>
  refresh: () => void
}
export default function PolicyStudio({
  me,
  ticket,
  remote,
  developer,
  page,
  brand,
  section,
  start,
  thread,
  from,
  requests,
  go,
  dirty,
  refresh,
}: Props) {
  const { review, doc, change, locked, pending, busy, request, problem, undo, redo, canUndo, canRedo } =
    useWorkspace(brand, dirty, ticket)
  const [rule, setRule] = useState(0)
  const [scenario, setScenario] = useState('')
  const [testing, setTesting] = useState<number>()
  const [message, setMessage] = useState('')
  const [creating, setCreating] = useState(false)
  useEffect(() => {
    if (start && !ticket) setCreating(true)
  }, [start, ticket])
  if (!review || !doc)
    return (
      <section className="studio">
        <p role="status">{problem || 'Loading policy…'}</p>
        {problem && (
          <div className="line">
            <button className="secondary" onClick={() => request()}>
              Retry
            </button>
            <a className="link" href={ticket ? from || '#requests' : '#brands'}>
              {ticket ? 'Back to requests' : 'Browse brands'}
            </a>
          </div>
        )}
      </section>
    )
  const w = review.workspace
  const cr = review.request
  const release = ['impact', 'discussion', 'history'].includes(page)
  const step = policyStep(page, section)
  const { policy, scenarios } = doc
  const selected = scenarios.find((s) => s.id === scenario)?.id || scenarios[0]?.id || ''
  const disabled = busy || pending
  const installed = w.versions.at(-1)
  const version = installed?.number ?? 0
  const installedRequest =
    installed?.requestId === cr?.id ? cr : requests.find((item) => item.id === installed?.requestId)
  const unconfirmed = unconfirmedRelease(installedRequest?.status)
  const publishedContext = (unconfirmed ? 'Installed v' : 'Live v') + version
  const remoteChanged = !!cr && !!remote && remote.revision > cr.revision
  const baselineChanged = !!cr && remote?.outdated === true && (remote.liveVersion || 0) > version
  const reloadNeeded = remoteChanged || baselineChanged
  const task = cr
    ? requestTask({ ...cr, ...review, actions: review.actions || [], blocked: !!review.blocked }, me)
    : undefined
  const { checklist, suggested, levels, paths, defaultSection, passed } = policyChecklist(
    doc,
    review,
    pending,
    reloadNeeded,
    task,
  )
  const policyContext =
    cr?.status === 'LIVE'
      ? (cr.activated === version ? 'Live release v' : 'Previously released v') + cr.activated
      : cr && installedRequest?.id === cr.id && unconfirmed
        ? 'Installed v' + version + ' · ' + unconfirmed
        : cr
          ? version
            ? 'Proposed policy · ' + publishedContext
            : 'Proposed policy · first release'
          : w.draft
            ? 'Legacy draft'
            : version
              ? unconfirmed
                ? publishedContext + ' · ' + unconfirmed
                : 'Live policy · v' + version
              : 'First release pending'
  const title =
    step === 'library' && policy.identificationOnly
      ? 'Identification'
      : titles[page === 'library' ? step : page]
  const update = (next: BrandConfig) => {
    setMessage('')
    change({ ...doc, policy: next })
  }
  const edit = (target: string, ruleIndex?: number) => {
    if (ruleIndex !== undefined && ruleIndex >= 0) setRule(ruleIndex)
    if (['rules', 'scenarios', 'tokens', 'signals'].includes(target)) go(target)
    else go('library', target)
  }
  const act = async (action: Action, fields?: object) => {
    setMessage('')
    const next = await request(action, fields)
    if (next) {
      if (action === 'DISCARD') {
        setMessage('Draft discarded.')
        location.hash = '#brands'
        return true
      }
      refresh()
      if ((action === 'START' || action === 'RESTORE') && next.request) {
        location.hash = pageHref(action === 'RESTORE' ? 'impact' : page, brand, section, {
          request: next.request.id,
          from,
        })
      } else if (action === 'COMMENT') setMessage('Discussion updated.')
      else if (action === 'SEEN') setMessage('Review point saved.')
      else if (action === 'ASSIGN') setMessage('Reviewer assigned.')
      else if (action === 'DETAILS' || action === 'SAVE') setMessage('Saved.')
      else setMessage(outcomes[next.request?.status || ''] || 'Updated.')
      return true
    }
    return false
  }
  const selectedLevel = policy.identificationOnly
    ? 'Customer identification'
    : policy.levelDetermination
      ? `${policy.levelDetermination.rules?.length || 0} ordered rules · Default to ${label(policy.levelDetermination.defaultLevel)}`
      : 'The IVR supplies the starting level'
  const tasks = [
    {
      name: 'Customer identification',
      description: policy.identificationOnly
        ? 'Resolve identity only'
        : 'Match the caller before authentication',
      Icon: Fingerprint,
      action: 'rules',
    },
    { name: 'Level selection', description: selectedLevel, Icon: GitBranch, action: 'rules' },
    {
      name: 'Risk assessment',
      description:
        review.factors.length +
        ' signals · ' +
        (policy.risk?.onUnmetRequirement === 'REDIRECT_TO_AGENT'
          ? 'Refer unmet requirements to an agent'
          : 'Cap at the highest eligible level'),
      Icon: ShieldCheck,
      action: 'signals',
    },
    {
      name: 'Authentication paths',
      description: paths.length + ' paths across ' + levels.length + ' configured levels',
      Icon: Route,
      action: defaultSection,
    },
    {
      name: 'Exception handling',
      description: 'Attempt limits, alternatives and fallback paths',
      Icon: Radio,
      action: defaultSection,
    },
  ]
  return (
    <div className="studio">
      {from && (
        <a className="link" href={from}>
          ← Back to {from.startsWith('#deployments') ? 'deployments' : 'requests'}
        </a>
      )}
      <header className="box pad stack policy-context">
        <div className="line">
          <div>
            <p className="sub">
              {brand} · {policyContext}
              {cr ? ' · ' + cr.id + ' · r' + cr.revision : ''}
            </p>
            <h1>{cr?.title || title}</h1>
          </div>
          {cr && (
            <span className={'pill push ' + (cr.status === 'LIVE' ? 'Pass' : 'changed')}>
              {label(cr.status)}
            </span>
          )}
        </div>
        <div className="line">
          {task?.detail && <strong>{task.detail}</strong>}
          <small role="status">
            {problem
              ? 'Attention required'
              : busy || pending
                ? 'Saving or evaluating…'
                : message || (cr ? 'Saved' : '')}
          </small>
          <span className="grow" />
          <button
            className="link"
            disabled={busy}
            onClick={async () => {
              setMessage('')
              try {
                const result = await validateBrand(doc.policy)
                setMessage(result.valid ? 'Policy checks out.' : result.message || 'Policy needs work.')
              } catch (err) {
                setMessage(err instanceof Error ? err.message : 'Could not validate the policy.')
              }
            }}
          >
            Check policy
          </button>
          {cr && (
            <>
              <a className="link" href={requestLink(cr.id, brand, 'discussion', { from })}>
                Discussion ({cr.threads.filter((t) => !t.resolved).length})
              </a>
              <a className="link" href={requestLink(cr.id, brand, 'history', { from })}>
                Request history
              </a>
            </>
          )}
          {cr &&
            (cr.status === 'DRAFT' || cr.status === 'CHANGES_REQUESTED') &&
            review.actions?.includes('DISCARD') && (
              <button
                className="link"
                disabled={busy}
                onClick={() => {
                  if (
                    confirm(
                      'Discard this draft permanently? Everyone working on it will lose the changes.',
                    )
                  )
                    void act('DISCARD')
                }}
              >
                Discard draft
              </button>
            )}
          <button
            className="icon"
            title="Undo"
            aria-label="Undo"
            disabled={locked || !canUndo}
            onClick={undo}
          >
            <Undo2 />
          </button>
          <button
            className="icon"
            title="Redo"
            aria-label="Redo"
            disabled={locked || !canRedo}
            onClick={redo}
          >
            <Redo2 />
          </button>
          {!cr && !creating && (
            <button
              className={requests.length ? 'secondary' : 'primary'}
              disabled={busy}
              onClick={() => setCreating(true)}
            >
              <Pencil />
              {requests.length ? 'Start separate change' : w.draft ? 'Continue as request' : 'Start a change'}
            </button>
          )}
          {task && task.page !== page && !reloadNeeded && (
            <a
              className="primary"
              href={requestLink(
                cr!.id,
                brand,
                task.page === 'overview' && page !== 'overview' && !release ? 'impact' : task.page,
                { from, thread: task.thread },
              )}
            >
              {task.page === 'overview' && !release ? 'Review draft' : task.label}
              <ArrowRight />
            </a>
          )}
          {task?.page === 'overview' && page === 'overview' && !reloadNeeded && (
            <button className="primary" onClick={() => go('impact')}>
              Review draft
              <ArrowRight />
            </button>
          )}
        </div>
      </header>
      {!cr && creating && (
        <form
          className="box pad stack"
          onSubmit={(e) => {
            e.preventDefault()
            const data = new FormData(e.currentTarget)
            void act('START', {
              title: String(data.get('title')).trim(),
              note: String(data.get('note')).trim(),
            })
          }}
        >
          <h2>{requests.length ? 'Start a separate change' : 'Start a change'}</h2>
          {requests.length > 0 && (
            <p className="sub">
              {requests.length} open{' '}
              {requests.length === 1 ? 'request already exists' : 'requests already exist'} for {brand}.
              Choose one below to continue it.
            </p>
          )}
          <label className="field">
            Request title
            <input
              name="title"
              required
              pattern={'.*\\S.*'}
              maxLength={150}
              placeholder="Update high-risk caller verification"
            />
          </label>
          <label className="field">
            Business requirement or note
            <textarea name="note" rows={3} maxLength={3000} />
          </label>
          <div className="line">
            <button className="primary" disabled={busy}>
              Create draft
            </button>
            <button
              className="secondary"
              type="button"
              onClick={() => {
                setCreating(false)
                if (start) go('overview')
              }}
            >
              Cancel
            </button>
          </div>
        </form>
      )}
      {!cr && requests.length > 0 && (
        <div className="box pad stack">
          <h2>Open requests</h2>
          {requests.map((item) => {
            const next = requestTask(item, me)
            return (
              <a
                className="choice"
                key={item.id}
                href={requestLink(item.id, brand, next.page, { thread: next.thread })}
              >
                <span>
                  <strong>{item.title}</strong>
                  <small>
                    {label(item.status)} · {next.label}
                  </small>
                </span>
                <ChevronRight />
              </a>
            )
          })}
        </div>
      )}
      {reloadNeeded && (
        <div className="alert line">
          {baselineChanged
            ? 'A newer policy went live. Reload to compare it with this request.'
            : 'Someone updated this request. Reload to review their changes.'}
          <button
            className="secondary"
            disabled={busy}
            onClick={() => {
              if (!pending || confirm('Reload and discard unsaved edits?')) request(undefined, {}, true)
            }}
          >
            Reload latest
          </button>
        </div>
      )}
      {cr?.status === 'VERIFYING' && page === 'impact' && (
        <div className="line">
          <button className="secondary" disabled={busy} onClick={() => request()}>
            Check runtime status
          </button>
          <small className="sub">Check again after the remaining runtimes load this version.</small>
        </div>
      )}
      {cr && page !== 'overview' && <h2>{title}</h2>}
      {release && (
        <nav className="release-tabs" aria-label="Release pages">
          {releasePages
            .filter(([id]) => cr || id !== 'discussion')
            .map(([id, title]) => (
              <a
                key={id}
                href={pageHref(id, brand, '', { request: ticket, from })}
                aria-current={page === id ? 'page' : undefined}
              >
                {!cr && id === 'history' ? 'Published versions' : title}
              </a>
            ))}
        </nav>
      )}
      {problem && (
        <div className="alert line" role="alert">
          {problem}
          {pending && (
            <button className="secondary" onClick={() => act('SAVE')}>
              Retry save
            </button>
          )}
          <button
            className="link"
            onClick={() => {
              if (!pending || confirm('Reload and discard unsaved edits?')) request(undefined, {}, true)
            }}
          >
            Reload
          </button>
        </div>
      )}
      {w.outdated && (
        <div className="alert">
          The live version changed. The request owner must compare both versions and confirm a new baseline in
          Review.
        </div>
      )}
      {!pending &&
        review.issues.map((issue, i) => (
          <div key={i} role="alert" className="alert line">
            <CircleAlert size={16} />
            {issue}
          </div>
        ))}
      {!cr && page !== 'overview' && (
        <p className="interpret">
          Start a change request to edit this policy. Live calls keep using the current release during review.
        </p>
      )}
      {page === 'discussion' && cr && (
        <Discussion
          key={thread || ''}
          thread={thread}
          review={review}
          disabled={disabled || reloadNeeded}
          act={act}
          me={me}
        />
      )}
      {developer && (
        <Implementation
          doc={doc}
          review={review}
          page={page}
          selectedRule={rule}
          scenario={selected}
          pending={pending}
        />
      )}
      {cr && page === 'overview' && (
        <section className="box policy-checklist">
          <div className="line pad">
            <h2>{version ? 'Policy checklist' : 'Prepare the first release'}</h2>
            {!locked && (
              <button className="link push" onClick={() => go(suggested)}>
                Next · {titles[suggested]}
                <ArrowRight />
              </button>
            )}
          </div>
          {policyPages
            .filter(([id]) => id !== 'overview')
            .map(([id, name]) => (
              <button className="task" key={id} onClick={() => go(id)}>
                <span>
                  <strong>{id === 'library' && policy.identificationOnly ? 'Identification' : name}</strong>
                  <small>{checklist[id].detail}</small>
                </span>
                <span
                  className={'pill push ' + (checklist[id].status === 'Needs attention' ? 'changed' : '')}
                >
                  {checklist[id].status}
                </span>
                <ChevronRight size={16} />
              </button>
            ))}
        </section>
      )}
      {page === 'overview' && (
        <>
          <div className="box metrics">
            {[
              { name: 'Auth levels', count: levels.length, Icon: Layers, target: defaultSection },
              { name: 'Paths', count: paths.length, Icon: Waypoints, target: defaultSection },
              {
                name: 'Token types',
                count: new Set(
                  paths.flatMap((p) => [...p.requiredTokens, ...Object.values(p.backupTokens || {}).flat()]),
                ).size,
                Icon: Fingerprint,
                target: 'tokens',
              },
              { name: 'Risk signals', count: review.factors.length, Icon: ShieldCheck, target: 'signals' },
            ].map(({ Icon, name, count, target }) => (
              <button key={name} onClick={() => edit(target)}>
                <Icon />
                <span>
                  <strong>{count}</strong>
                  {name}
                </span>
              </button>
            ))}
          </div>
          <div className="overview-columns">
            <section className="box">
              <div className="line pad">
                <h2>Authentication policy</h2>
                <button className="link push" onClick={() => go('flow')}>
                  <Waypoints />
                  View flow
                </button>
              </div>
              {tasks.map(({ name, description, Icon, action }) => (
                <button key={name} className="task" onClick={() => edit(action)}>
                  <i>
                    <Icon />
                  </i>
                  <span>
                    <strong>{name}</strong>
                    <small>{description}</small>
                  </span>
                  <ChevronRight className="push" />
                </button>
              ))}
            </section>
            <section className="box">
              <div className="line pad">
                <h2>Acceptance scenarios</h2>
                <ListChecks className="push" size={18} />
              </div>
              <div className="score">
                <strong>
                  {pending ? '…' : passed} / {scenarios.length}
                </strong>{' '}
                passing
                <div>
                  <span
                    style={{
                      width: (pending || !scenarios.length ? 0 : (passed / scenarios.length) * 100) + '%',
                    }}
                  />
                </div>
              </div>
              {!scenarios.length && (
                <p className="pad sub">Describe a customer and the expected outcome to test this policy.</p>
              )}
              {scenarios.slice(0, 5).map((s, i) => {
                const result = pending ? undefined : review.proposed[i]
                return (
                  <button
                    key={s.id}
                    className="task case"
                    onClick={() => {
                      setScenario(s.id)
                      setTesting(undefined)
                      go('scenarios')
                    }}
                  >
                    {result?.passed ? <Check className="ok" /> : <CircleAlert />}
                    <span>
                      {s.title || 'Untitled'}
                      <small>{result?.actual ? outcomeText(result.actual) : scenarioStatus(result)}</small>
                    </span>
                    <ChevronRight className="push" />
                  </button>
                )
              })}
              <div className="pad">
                <button
                  className="link"
                  onClick={() => {
                    setTesting(undefined)
                    go('scenarios')
                  }}
                >
                  {scenarios.length ? 'View all scenarios' : 'Create a scenario'}
                  <ArrowRight />
                </button>
              </div>
            </section>
          </div>
        </>
      )}
      {page === 'rules' && (
        <Rules
          developer={developer}
          configure={edit}
          policy={policy}
          update={update}
          selected={rule}
          select={setRule}
          locked={locked}
          test={(i) => {
            const row = policy.levelDetermination?.rules?.[i]
            const match = review.proposed.find(
              (r) =>
                (row?.ruleId && row.ruleId === r.actual?.ruleId) ||
                (row?.requirementId && row.requirementId === r.scenario.requirementId),
            )
            if (match) setScenario(match.scenario.id)
            setTesting(i)
            go('scenarios')
          }}
        />
      )}
      {['library', 'tokens', 'signals'].includes(page) && (
        <Library
          developer={developer}
          policy={policy}
          update={update}
          editRule={(index) => edit('rules', index)}
          section={
            page !== 'library'
              ? page
              : section &&
                  (!review.levels.includes(section) || (section === 'NONE') === !!policy.identificationOnly)
                ? section
                : defaultSection
          }
          choose={edit}
          review={review}
          locked={locked}
        />
      )}
      {page === 'flow' && (
        <Flow
          technical={developer}
          policy={policy}
          review={review}
          scenarios={scenarios}
          scenario={selected}
          select={setScenario}
          edit={edit}
          pending={pending}
        />
      )}
      {page === 'scenarios' && (
        <Scenarios
          doc={doc}
          review={review}
          selected={selected}
          select={setScenario}
          change={change}
          locked={locked}
          pending={pending}
          testingRule={testing}
          backToRule={() => {
            edit('rules', testing)
            setTesting(undefined)
          }}
          flow={() => go('flow')}
          run={async () => {
            const result = await request()
            if (result) setMessage('Scenarios evaluated at ' + new Date().toLocaleTimeString())
          }}
        />
      )}
      {page === 'impact' && (
        <Impact
          inspect={(id) => {
            setScenario(id)
            setTesting(undefined)
            go('scenarios')
          }}
          go={go}
          business={!developer}
          review={review}
          disabled={disabled || reloadNeeded}
          act={act}
        />
      )}
      {page === 'history' && (
        <Versions
          technical={developer}
          review={review}
          disabled={disabled}
          act={act}
          unconfirmed={unconfirmed}
        />
      )}
    </div>
  )
}
