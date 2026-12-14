let actor = ''
export function bindMember(email: string) {
  actor = email
}

export async function staffFetch(url: string, options: RequestInit = {}) {
  const response = await fetch(url, {
    ...options,
    headers: { ...options.headers, 'X-IVR-Studio': '1', ...(actor ? { 'X-Studio-Actor': actor } : {}) },
    cache: 'no-store',
  })
  if (response.status === 401 && typeof window !== 'undefined') window.dispatchEvent(new Event('signed-out'))
  return response
}
export async function call<T>(path: string, body?: object): Promise<T> {
  const r = await staffFetch(
    '/api/' + path,
    body
      ? { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) }
      : {},
  )
  const data = await r.json().catch(() => null)
  if (!r.ok) throw new Error(data?.message || 'The service could not process this request.')
  return data
}
