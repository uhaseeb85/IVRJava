import test from 'node:test'
import assert from 'node:assert/strict'
import { brandList, requestLink, staffFetch } from '../src/lib/staff.ts'
import { routeFromHash } from '../src/lib/navigation.ts'
import { suggestedCases } from '../src/lib/policyReview.ts'
import { requestTask } from '../src/lib/requestTask.ts'

test('review links preserve a specific proposal and brand across reload', () => {
  assert.deepEqual(routeFromHash(requestLink('CR-123', 'BRAND_A', 'discussion')), {
    page: 'discussion',
    brand: 'BRAND_A',
    section: '',
    request: 'CR-123',
  })
  assert.deepEqual(brandList('A, B A'), ['A', 'B'])
})
test('action queue uses the actions available to the signed-in reviewer', () => {
  assert.equal(
    requestTask({ status: 'APPROVED', actions: ['PUBLISH'] }, { email: 'reviewer', role: 'DEVELOPER' })
      .group === 'mine',
    true,
  )
  assert.equal(
    requestTask({ status: 'APPROVED', actions: ['COMMENT'] }, { email: 'reviewer', role: 'DEVELOPER' })
      .group === 'mine',
    false,
  )
  assert.equal(
    requestTask({ status: 'LIVE', actions: [] }, { email: 'reviewer', role: 'DEVELOPER' }).group === 'mine',
    false,
  )
})
test('stale baselines, blockers and approval ownership determine the destination', () => {
  const editor = { email: 'editor@example.test', role: 'DEVELOPER' }
  assert.equal(requestTask({ status: 'SUBMITTED', actions: ['CLAIM'] }, editor).group, 'available')
  assert.equal(
    requestTask({ status: 'VALIDATION', actions: ['REVISE'], nextRole: 'INDEPENDENT_APPROVER' }, editor)
      .group,
    'waiting',
  )
  const stale = requestTask({ status: 'DRAFT', actions: ['REBASE'], outdated: true }, editor)
  assert.equal(stale.page, 'impact')
  assert.equal(stale.group, 'mine')
  const blocked = requestTask(
    { status: 'APPROVED', actions: ['COMMENT', 'PUBLISH'], blocked: true, blockingThread: 't1' },
    editor,
  )
  assert.equal(blocked.page, 'discussion')
  assert.equal(blocked.thread, 't1')
  assert.equal(blocked.group, 'waiting')
})
test('staff requests add the required header without dropping the body', async (t) => {
  t.mock.method(globalThis, 'fetch', async (url, init) => {
    assert.equal(init.headers['X-IVR-Studio'], '1')
    assert.equal(init.body, '{}')
    return Response.json({})
  })
  await staffFetch('/api/staff/logout', { method: 'POST', body: '{}' })
})
test('suggested cases cover missing signals and retry exhaustion, leaving expectations independent', () => {
  const policy = {
    levelDetermination: {
      rules: [
        {
          description: 'Preferred',
          riskConditions: [{ factor: 'TRUST_ID', operator: 'EQUALS', value: 'GREEN' }],
        },
      ],
    },
    levelRules: { STANDARD: { paths: [{ requiredTokens: ['PIN'] }], tokenRetryLimits: { PIN: 2 } } },
  }
  const cases = suggestedCases({ policy, scenarios: [] })
  assert.equal(
    cases.every((s) => !s.expected),
    true,
  )
  assert.deepEqual(cases.find((s) => s.title.includes('missing signals')).signals, {})
  assert.equal(cases.find((s) => s.failures).failures.PIN, 2)
  assert.equal(suggestedCases({ policy, scenarios: cases }).length, 0)
})

import { readFileSync } from 'node:fs'
test('shared Java decision examples yield the intended queue task', () => {
  const examples = JSON.parse(
    readFileSync(new URL('../../../test/resources/review-examples.json', import.meta.url), 'utf8'),
  )
  for (const { member, request, actions, nextRole, group } of examples) {
    assert.equal(
      requestTask({ ...request, actions, nextRole }, { email: member + '@example.test', role: 'DEVELOPER' })
        .group,
      group,
    )
  }
})
