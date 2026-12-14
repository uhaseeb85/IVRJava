import test from 'node:test'
import assert from 'node:assert/strict'
import { promptOrder } from '../src/lib/ivrMeta.ts'
import { buildDocument, initialPolicy, copyPublished, parsePolicyImport } from '../src/lib/onboarding.ts'
import { exampleForRule, sourceDocument } from '../src/lib/policyReview.ts'

test('guided onboarding keeps the authored token order and a separate expected result', () => {
  const doc = initialPolicy('NEW', 'automatic', 'STANDARD', ['PIN', 'ACCOUNT_NUMBER'], 'AUTH-123')
  const path = doc.policy.levelRules.STANDARD.paths[0]
  assert.equal(doc.policy.levelDetermination.defaultLevel, 'STANDARD')
  assert.deepEqual(path.requiredTokens, ['PIN', 'ACCOUNT_NUMBER'])
  assert.equal(doc.scenarios[0].expected.pathId, path.pathId)
  assert.equal(doc.scenarios[0].requirementId, 'AUTH-123')
  path.requiredTokens.pop()
  assert.deepEqual(doc.scenarios[0].expected.prompts, ['PIN', 'ACCOUNT_NUMBER'])
})

test('the level ladder builds each level with ordered routes and a scenario per level', () => {
  const doc = buildDocument({
    brandId: 'LADDER',
    mode: 'automatic',
    levels: [
      {
        level: 'BASIC',
        routes: [{ pathId: 'basic-1', description: '', tokens: ['ACCOUNT_NUMBER'] }],
      },
      {
        level: 'STANDARD',
        risk: { match: 'ANY', conditions: [{ factor: 'TRUST_ID', operator: 'EQUALS', value: 'GREEN' }] },
        routes: [
          { pathId: 'std-1', description: 'Account + PIN', tokens: ['ACCOUNT_NUMBER', 'PIN'] },
          { pathId: 'std-2', description: 'Account + DOB', tokens: ['ACCOUNT_NUMBER', 'DATE_OF_BIRTH'] },
        ],
      },
      { level: 'ELEVATED', routes: [{ description: 'Empty', tokens: [] }] },
    ],
  })
  assert.deepEqual(Object.keys(doc.policy.levelRules), ['BASIC', 'STANDARD'])
  assert.equal(doc.policy.levelRules.STANDARD.paths.length, 2)
  assert.deepEqual(doc.policy.levelRules.STANDARD.paths[1].requiredTokens, ['ACCOUNT_NUMBER', 'DATE_OF_BIRTH'])
  assert.equal(doc.policy.levelRules.STANDARD.riskRequirements.match, 'ANY')
  assert.equal(doc.policy.levelDetermination.defaultLevel, 'BASIC')
  assert.equal(doc.scenarios.length, 2)
  assert.equal(doc.scenarios[1].expected.achievedLevel, 'STANDARD')
})

test('identity-only and IVR-target setups can be resumed before version one', () => {
  const doc = initialPolicy('NEW', 'identity', 'BASIC', ['ACCOUNT_NUMBER'], '')
  const saved = sourceDocument({ workspace: { draft: doc.policy, scenarios: doc.scenarios, versions: [] } })
  assert.deepEqual(saved.policy.levelRules, {})
  assert.deepEqual(saved.scenarios[0].expected.prompts, [])
  assert.equal(saved.scenarios[0].expected.achievedLevel, 'NONE')
  const requested = initialPolicy('OTHER', 'requested', 'BASIC', ['ACCOUNT_NUMBER'], '')
  assert.equal(requested.scenarios[0].requestedLevel, 'BASIC')
  assert.equal(requested.policy.levelDetermination, null)
})

test('copying selects the last release and carries its scenarios', () => {
  const published = initialPolicy('A', 'automatic', 'BASIC', ['ACCOUNT_NUMBER'], 'A-1')
  const copy = copyPublished(
    { workspace: { versions: [published], draft: { brandId: 'A', identificationOnly: true } } },
    'B',
  )
  assert.equal(copy.policy.brandId, 'B')
  assert.equal(published.policy.brandId, 'A')
  assert.deepEqual(copy.policy.levelRules, published.policy.levelRules)
  assert.deepEqual(copy.scenarios, published.scenarios)
  assert.throws(() => copyPublished({ workspace: { versions: [] } }, 'C'))
})

test('import preserves scenarios in a policy document and supports a standalone policy', () => {
  const policy = { brandId: 'BRAND_A', identificationOnly: true }
  const scenarios = [{ id: 'identity', title: 'Identify the caller' }]
  assert.deepEqual(parsePolicyImport(JSON.stringify({ policy, scenarios })), { policy, scenarios })
  assert.deepEqual(parsePolicyImport(JSON.stringify(policy)), { policy, scenarios: [] })
  assert.throws(
    () => parsePolicyImport(JSON.stringify({ policy, scenarios: { id: 'identity' } })),
    /Invalid brand policy/,
  )
  assert.throws(() => parsePolicyImport(JSON.stringify({ brandId: '' })), /Invalid brand policy/)
})

test('a rule example carries business context and leaves approval to the author', () => {
  const scenario = exampleForRule({
    description: 'Priority',
    requirementId: 'P-7',
    conditions: [{ type: 'PARTY_ATTRIBUTE', key: 'segment', value: 'premium' }],
    riskConditions: [{ factor: 'SLX_SCORE', operator: 'GREATER_OR_EQUAL', value: '3' }],
  })
  assert.equal(scenario.attributes.segment, 'premium')
  assert.equal(scenario.signals.SLX_SCORE, '3')
  assert.equal(scenario.requirementId, 'P-7')
  assert.equal(scenario.expected, undefined)
})

test('the flow and editor present required prompts once in the authored order without changing the imported list', () => {
  const tokens = ['DATE_OF_BIRTH', 'PIN', 'SSN_LAST4', 'PIN', 'OTP', 'ACCOUNT_NUMBER']
  assert.deepEqual(promptOrder(tokens), [
    'DATE_OF_BIRTH',
    'PIN',
    'SSN_LAST4',
    'OTP',
    'ACCOUNT_NUMBER',
  ])
  assert.equal(tokens[0], 'DATE_OF_BIRTH')
  assert.equal(tokens.length, 6)
})
