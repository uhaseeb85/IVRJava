import { test } from 'node:test'
import assert from 'node:assert/strict'
import { describeRule, outcomeChanged, sourceDocument, studioRequest } from '../src/lib/policyReview.ts'
import { summarizePolicy } from '../src/lib/policySummary.ts'
import { unconfirmedRelease } from '../src/lib/staff.ts'

test('review names the changed risk, verification and fallback behavior', () => {
  const path = {
    pathId: 'phone',
    pathIndex: 0,
    description: 'Verify caller',
    requiredTokens: ['PIN'],
    backupTokens: null,
  }
  const level = { paths: [path], maxRetriesPerToken: 3, lockoutSeconds: 0 }
  const before = { brandId: 'A', levelRules: { STANDARD: level } }
  const after = {
    ...before,
    levelRules: {
      STANDARD: {
        ...level,
        maxRetriesPerToken: 2,
        paths: [
          {
            ...path,
            requiredTokens: ['OTP'],
            backupTokens: { OTP: ['PIN'] },
            riskConditions: [{ factor: 'DEVICE_TRUST', operator: 'EQUALS', value: 'HIGH' }],
          },
        ],
      },
    },
  }
  const changes = summarizePolicy(before, after)
  assert.deepEqual(
    changes.map((change) => change.label),
    [
      'Standard retry limits',
      'Standard · Verify caller · Required tokens',
      'Standard · Verify caller · Backup tokens',
      'Standard · Verify caller · Risk conditions',
    ],
  )
  assert.equal(changes[1].section, 'STANDARD')
  assert.match(changes[3].to, /Device trust is HIGH/)
  assert.deepEqual(summarizePolicy(after, after), [])
})

test('runtime installation states have visible labels distinct from Live', () => {
  assert.equal(unconfirmedRelease('VERIFYING'), 'Awaiting runtime confirmation')
  assert.equal(unconfirmedRelease('FAILED'), 'Activation needs attention')
  assert.equal(unconfirmedRelease('LIVE'), '')
})

test('business interpretation preserves AND groups and their alternatives', () => {
  const rule = {
    level: 'ELEVATED',
    conditions: [{ type: 'PARTY_ACTIVE' }],
    riskConditions: [{ factor: 'SLX_SCORE', operator: 'GREATER_OR_EQUAL', value: '3' }],
    alternatives: [{ conditions: [{ type: 'PARTY_ATTRIBUTE', key: 'segment', value: 'Premium' }] }],
  }
  assert.equal(
    describeRule(rule),
    'Account is active and SLX score is at least 3 OR segment is Premium → Elevated',
  )
})

test('a different decision path matters even when authentication ends at the same level', () => {
  const published = { actual: { achievedLevel: 'STANDARD', pathId: 'main' } }
  const draft = { actual: { ...published.actual, pathId: 'backup' } }
  assert.equal(outcomeChanged({ published: [published], proposed: [draft] }, 0), true)
  assert.equal(outcomeChanged({ published: [published], proposed: [published] }, 0), false)
})

test('edits use the draft when present and support identification without any levels', () => {
  const workspace = { versions: [{ policy: { identificationOnly: true } }], scenarios: [] }
  assert.deepEqual(sourceDocument({ workspace }).policy.levelRules, {})
  workspace.draft = { levelRules: { BASIC: {} } }
  assert.deepEqual(sourceDocument({ workspace }).policy, workspace.draft)
  assert.equal(workspace.versions[0].policy.levelRules, undefined)
})

test('stale saves keep the conflict explanation available to the editor', async (t) => {
  t.mock.method(globalThis, 'fetch', async (url, init) => {
    assert.equal(url, '/api/policy-studio/brands/RISK_DEMO/SAVE')
    assert.equal(JSON.parse(init.body).revision, 4)
    return Response.json({ message: 'Reload before continuing.' }, { status: 409 })
  })
  await assert.rejects(studioRequest('RISK_DEMO', 'SAVE', { revision: 4 }), /Reload before continuing/)
})
