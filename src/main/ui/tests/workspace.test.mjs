import assert from 'node:assert/strict'
import test from 'node:test'
import { linkTo, pages, readRoute } from '../src/lib/navigation.ts'
import { brandOverview } from '../src/lib/brandOverview.ts'

test('the root and unknown locations return home', () => {
  for (const hash of ['', '#/missing', '#/constructor', '#/brands/edit/%C3']) {
    assert.deepEqual(readRoute(hash), { page: 'home', brandId: '' })
  }
})

test('navigation links reopen the same page on refresh', () => {
  for (const page of Object.keys(pages)) {
    assert.deepEqual(readRoute(linkTo(page)), { page, brandId: '' })
  }
})

test('saved brands stay distinct from new brand and retain their ID across testing tools', () => {
  for (const brandId of ['new', 'RISK_DEMO', 'A & B', 'BRAND#1']) {
    for (const page of ['editor', 'path-simulator', 'call']) {
      assert.deepEqual(readRoute(linkTo(page, brandId)), { page, brandId })
    }
  }
})

test('the overview counts fallback paths across levels and risk definitions', () => {
  const brand = { brandId: 'BRAND_A', riskSignals: [{code: 'TRUST_ID'}],
    levelRules: { BASIC: { paths: [{}] }, STANDARD: { paths: [{}, {}] } } }
  assert.deepEqual(brandOverview(brand), {
    initials: 'BA', levels: ['BASIC', 'STANDARD'], pathCount: 3, riskCount: 1,
  })
})

test('identification brands only count their optional identity paths', () => {
  const brand = { brandId: 'ID', identificationOnly: true }
  assert.deepEqual(brandOverview(brand), { initials: 'ID', levels: ['ID only'], pathCount: 0, riskCount: 0 })
  assert.equal(brandOverview({ ...brand, levelRules: { NONE: { paths: [{}] }, BASIC: { paths: [{}] } } }).pathCount, 1)
})
