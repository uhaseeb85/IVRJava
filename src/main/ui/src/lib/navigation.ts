export const policyPages = [
  ['overview', 'Overview'],
  ['tokens', 'Tokens'],
  ['signals', 'Risk signals'],
  ['library', 'Auth levels'],
  ['rules', 'Rules'],
  ['flow', 'Flow'],
  ['scenarios', 'Test'],
  ['impact', 'Review'],
] as const

export const releasePages = [
  ['impact', 'Review summary'],
  ['discussion', 'Discussion'],
  ['history', 'Request history'],
] as const

export const simulatorPages = [
  ['simulator', 'Try a call'],
  ['sessions', 'Simulation history'],
] as const

export const operationsPages = [
  ['active', 'Active sessions'],
  ['transfers', 'Transfer policies'],
  ['lookups', 'Lookup services'],
] as const

const policyIds = new Set<string>([...policyPages, ...releasePages].map(([page]) => page))
const simulatorIds = new Set<string>(simulatorPages.map(([page]) => page))
const operationsIds = new Set<string>(operationsPages.map(([page]) => page))

export function areaFor(page: string) {
  if (policyIds.has(page)) return 'policy'
  if (simulatorIds.has(page)) return 'simulator'
  if (operationsIds.has(page)) return 'operations'
  return 'brands'
}

export function routeFromHash(hash: string) {
  const [path,query] = hash.split('?')
  const params = new URLSearchParams(query)
  const request = params.get('request')
  const thread = params.get('thread')
  const from = params.get('from')
  const [page = '', brand = '', section = ''] = path.replace(/^#/, '').split('/')
  if (['home','requests','deployments','notifications','users','audit'].includes(page)) return {page,brand:'',section:''}
  if (page !== 'new' && areaFor(page) === 'brands') return { page: 'brands', brand: '', section: '' }
  try {
    return {
      page,
      ...(areaFor(page)==='policy' && request ? {request} : {}),
      ...(page==='discussion' && request && thread ? {thread} : {}),
      ...(request && isQueueLink(from) ? {from} : {}),
      ...(page==='overview' && params.get('start')==='1' ? {start:true} : {}),
      brand: decodeURIComponent(brand),
      section: page === 'library' ? decodeURIComponent(section) : '',
    }
  } catch {
    return { page: 'brands', brand: '', section: '' }
  }
}

export function isQueueLink(value: string | null): value is string {
  return !!value && /^#(?:requests|deployments)(?:\?[^#]*)?$/.test(value)
}

export function pageHref(page: string, brand = '', section = '', context: {request?:string; thread?:string; from?:string; start?:boolean} = {}) {
  const area = areaFor(page)
  const scopedBrand = area === 'policy' || area === 'simulator' || page === 'new' ? brand : ''
  const path = scopedBrand ? '#' + page + '/' + encodeURIComponent(scopedBrand) : '#' + page
  const target = page === 'library' && scopedBrand && section ? path + '/' + encodeURIComponent(section) : path
  const params = new URLSearchParams()
  if (area==='policy' && context.request) {
    params.set('request',context.request)
    if (page==='discussion' && context.thread) params.set('thread',context.thread)
    if (isQueueLink(context.from || null)) params.set('from',context.from!)
  }
  if (page==='overview' && !context.request && context.start) params.set('start','1')
  return params.size ? target+'?'+params : target
}

export function policyStep(page: string, section = '') {
  if (page==='library' && ['tokens','signals'].includes(section)) return section
  return releasePages.some(([id])=>id===page) ? 'impact' : page
}

export function switchedBrandHref(brand: string, inSimulator: boolean) {
  return pageHref(inSimulator ? 'simulator' : 'overview',brand)
}
