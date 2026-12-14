import { loadDraft, editDraft, acknowledgeSave, moveInHistory, canAutoSave } from '../domain/policy/draft'
import { useEffect, useRef, useState, type RefObject } from 'react'
import { sourceDocument, studioRequest, type Action, type Document, type Review } from '../lib/policyReview'

export function useWorkspace(brand: string, dirty: RefObject<boolean>, ticket: string) {
  const [review, setReview] = useState<Review>()
  const [draft, setDraft] = useState(() => loadDraft())
  const { current: doc, saved, past, future } = draft
  const [busy, setBusy] = useState(false)
  const [problem, setProblem] = useState('')
  const version = useRef(0)
  const inFlight = useRef(false)
  const pending = doc !== saved
  const locked = !review?.actions?.includes('SAVE')

  function install(next: Review, submitted?: Document) {
    setReview(next)
    if (submitted) setDraft((state) => acknowledgeSave(state, submitted))
    else setDraft(loadDraft(sourceDocument(next)))
  }

  async function request(action?: Action, fields: object = {}, discardEdits = false) {
    if (inFlight.current || (!action && pending && !discardEdits)) return
    inFlight.current = true
    const sequence = ++version.current
    const submitted = action === 'SAVE' ? doc : undefined
    setBusy(true)
    setProblem('')
    try {
      const response = await studioRequest(
        brand,
        action,
        action ? { revision: review?.workspace.revision, ...submitted, ...fields } : undefined,
        ticket,
      )
      if (version.current === sequence) {
        if (
          !action &&
          !discardEdits &&
          review &&
          !problem &&
          review.workspace.revision === response.workspace.revision
        )
          setReview(response)
        else install(response, submitted)
        return response
      }
    } catch (e) {
      if (sequence === version.current) setProblem(e instanceof Error ? e.message : 'Unable to save changes.')
    } finally {
      if (sequence === version.current) {
        inFlight.current = false
        setBusy(false)
      }
    }
  }
  useEffect(() => {
    request()
    return () => {
      version.current++
      inFlight.current = false
      dirty.current = false
    }
  }, [])
  useEffect(() => {
    dirty.current = pending
    if (!pending) return
    const protect = (e: BeforeUnloadEvent) => {
      e.preventDefault()
      e.returnValue = true
    }
    window.addEventListener('beforeunload', protect)
    return () => window.removeEventListener('beforeunload', protect)
  }, [pending])
  useEffect(() => {
    if (!canAutoSave(pending, busy, problem, locked)) return
    const timeout = setTimeout(() => request('SAVE'), 550)
    return () => clearTimeout(timeout)
  }, [doc, pending, busy, problem, locked])

  function change(next: Document) {
    if (!doc || locked) return
    setDraft((state) => editDraft(state, next))
  }
  function move(back: boolean) {
    if (!locked) setDraft((state) => moveInHistory(state, back))
  }
  return {
    review,
    doc,
    busy,
    pending,
    problem,
    locked: locked || (busy && !pending),
    request,
    change,
    undo: () => move(true),
    redo: () => move(false),
    canUndo: past.length > 0,
    canRedo: future.length > 0,
  }
}
