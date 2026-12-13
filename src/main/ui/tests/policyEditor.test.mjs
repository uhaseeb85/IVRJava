import test from 'node:test'
import assert from 'node:assert/strict'
import { pruneFactorReferences } from '../src/domain/policy/edits.ts'
import { policyChecklist } from '../src/domain/policy/checklist.ts'
import { movePath, toggleAlternative } from '../src/domain/policy/paths.ts'
import {
  loadDraft,
  editDraft,
  acknowledgeSave,
  moveInHistory,
  canAutoSave,
} from '../src/domain/policy/draft.ts'
import { requestTask } from '../src/lib/requestTask.ts'
import { studioRequest } from '../src/lib/policyReview.ts'

test('removing a signal cleans all references and drops a waiver that loses its last guard', () => {
  const keep = { factor: 'ANI_MATCH' }
  const remove = { factor: 'DEVICE' }
  const riskConditions = [keep, remove]
  const path = {
    description: 'Preferred',
    riskConditions,
    riskWaivers: [{ when: [remove] }, { when: riskConditions }],
  }
  const policy = {
    levelRules: { STANDARD: { riskRequirements: riskConditions, paths: [path] } },
    levelDetermination: { rules: [{ riskConditions, alternatives: [{ riskConditions }] }] },
  }
  const edited = pruneFactorReferences(policy, ' device ')
  const level = edited.levelRules.STANDARD
  const rule = edited.levelDetermination.rules[0]
  for (const conditions of [
    level.riskRequirements,
    level.paths[0].riskConditions,
    rule.riskConditions,
    rule.alternatives[0].riskConditions,
  ])
    assert.deepEqual(conditions, [keep])
  assert.deepEqual(level.paths[0].riskWaivers, [{ when: [keep] }])
  assert.equal(level.paths[0].description, 'Preferred')
  assert.equal(path.riskWaivers.length, 2)
})
test('backup edits and path order survive undo, redo and a JSON reload', () => {
  const paths = [
    { pathId: 'primary', pathIndex: 0, backupTokens: null },
    { pathId: 'fallback', pathIndex: 1 },
  ]
  const first = toggleAlternative(paths[0], 'PIN', 'OTP')
  const reordered = movePath([first, paths[1]], 1, -1)
  assert.deepEqual(
    reordered.map((p) => [p.pathId, p.pathIndex]),
    [
      ['fallback', 0],
      ['primary', 1],
    ],
  )
  const edited = editDraft(loadDraft({ paths }), { paths: reordered })
  const undo = moveInHistory(edited, true)
  assert.equal(undo.current.paths, paths)
  const restored = loadDraft(JSON.parse(JSON.stringify(moveInHistory(undo, false).current)))
  assert.deepEqual(restored.current.paths[1].backupTokens, { PIN: ['OTP'] })
  assert.equal(toggleAlternative(first, 'PIN', 'OTP').backupTokens, null)
})
test('a delayed save acknowledges only the submitted version, including after undo', () => {
  const first = {},
    second = {},
    third = {}
  const draft = editDraft(editDraft(loadDraft(first), second), third)
  const result = acknowledgeSave(draft, second)
  assert.equal(result.current, third)
  assert.equal(result.saved, second)
  assert.equal(moveInHistory(result, true).current, result.saved)
  assert.equal(canAutoSave(true, true, '', false), false)
  assert.equal(canAutoSave(true, false, '', false), true)
})
test('a rejected edit waits for retry or intentional discard', () => {
  const original = {},
    changed = {}
  const draft = editDraft(loadDraft(original), changed)
  assert.equal(canAutoSave(true, false, 'revision conflict', false), false)
  assert.equal(draft.current, changed)
  const retry = acknowledgeSave(draft, changed)
  assert.equal(retry.saved, retry.current)
  const discard = loadDraft(original)
  assert.equal(discard.current, original)
  assert.deepEqual(discard.past, [])
})
test('checklist distinguishes identity, IVR, rule-selected, failing and stale requests', () => {
  const policy = { levelRules: { BASIC: { paths: [] } } }
  const review = { proposed: [{ passed: true }], issues: [], workspace: {} }
  const check = () =>
    policyChecklist({ policy, scenarios: [{ title: 'A', expected: {} }] }, review, false, false)
  assert.equal(check().checklist.rules.status, 'IVR selects level')
  policy.identificationOnly = true
  assert.equal(check().checklist.rules.status, 'Not applicable')
  assert.equal(check().defaultSection, 'NONE')
  policy.identificationOnly = false
  policy.levelDetermination = { rules: [] }
  assert.equal(check().checklist.rules.status, 'Configured')
  review.workspace.outdated = true
  assert.equal(check().checklist.impact.status, 'Needs attention')
  review.proposed[0].passed = false
  assert.equal(check().suggested, 'scenarios')
})
test('unfamiliar request states are read-only even with familiar actions', async (t) => {
  const data = { workspace: {}, request: { status: 'FUTURE' }, actions: ['SAVE'] }
  t.mock.method(globalThis, 'fetch', async () => Response.json(data))
  assert.deepEqual((await studioRequest('TEST')).actions, [])
  assert.equal(requestTask({ ...data.request, actions: data.actions }, { role: 'BUSINESS' }).group, 'waiting')
})
