import { test } from 'node:test'
import assert from 'node:assert/strict'
import { areaFor, pageHref, policyStep, routeFromHash, switchedBrandHref } from '../src/lib/navigation.ts'

test('the brand directory is the home of the workspace', () => {
  assert.equal(routeFromHash('').page, 'brands')
  assert.equal(routeFromHash('#broken').page, 'brands')
  assert.equal(routeFromHash('#rules/%E0%A4%A').page, 'brands')
})

test('a policy settings link restores its brand and section on reload or back', () => {
  const link = pageHref('library', 'Brand / Test', 'STANDARD')
  assert.deepEqual(routeFromHash(link), { page: 'library', brand: 'Brand / Test', section: 'STANDARD' })
  assert.deepEqual(routeFromHash('#rules/BRAND_A'), { page: 'rules', brand: 'BRAND_A', section: '' })
  assert.deepEqual(routeFromHash('#rules/REMOVED'), { page: 'rules', brand: 'REMOVED', section: '' })
})

test('release and simulation history stay in their workflows', () => {
  assert.equal(areaFor('history'), 'policy')
  assert.equal(areaFor('sessions'), 'simulator')
  assert.equal(pageHref('sessions', 'BRAND_A'), '#sessions/BRAND_A')
  assert.equal(pageHref('lookups', 'BRAND_A'), '#lookups')
})

test('opening a discussion preserves its thread and filtered return link', () => {
  const url = pageHref('discussion', 'BRAND_A', '', {
    request: 'CR-123',
    thread: 'hello',
    from: '#requests?filter=owned&q=Brand+A',
  })
  assert.deepEqual(routeFromHash(url), {
    page: 'discussion',
    brand: 'BRAND_A',
    section: '',
    request: 'CR-123',
    thread: 'hello',
    from: '#requests?filter=owned&q=Brand+A',
  })
  assert.equal(routeFromHash(switchedBrandHref('BRAND_B', false)).request, undefined)
  assert.equal(switchedBrandHref('BRAND_B', false), '#overview/BRAND_B')
  assert.equal(policyStep('library', 'signals'), 'signals')
  assert.equal(policyStep('discussion'), 'impact')
  assert.equal(routeFromHash(pageHref('overview', 'BRAND_B', '', { start: true })).start, true)
})
