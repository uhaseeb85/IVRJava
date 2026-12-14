export const pages = {
  home: 'Home',
  brands: 'Brands',
  editor: 'Brand editor',
  transfers: 'Transfer policies',
  'lookup-services': 'Lookup services',
  'path-simulator': 'Path simulator',
  call: 'Test a call',
  'active-sessions': 'Active sessions',
  sessions: 'Session log',
}

export type Page = keyof typeof pages

export function linkTo(page: Page, brandId = '') {
  const base = page === 'editor' ? (brandId ? 'brands/edit' : 'brands/new') : page
  return '#/' + base + (brandId ? '/' + encodeURIComponent(brandId) : '')
}

export function readRoute(hash: string): { page: Page; brandId: string } {
  const [, page, arg, id] = hash.split('/')
  const home = { page: 'home', brandId: '' } as const
  if (!hash.startsWith('#/') || !Object.hasOwn(pages, page) || page === 'editor') return home
  try {
    if (page === 'brands' && arg === 'new') return { page: 'editor', brandId: '' }
    if (page === 'brands' && arg === 'edit' && id) return { page: 'editor', brandId: decodeURIComponent(id) }
    const scoped = page === 'call' || page === 'path-simulator'
    return { page: page as Page, brandId: scoped && arg ? decodeURIComponent(arg) : '' }
  } catch {
    return home
  }
}
