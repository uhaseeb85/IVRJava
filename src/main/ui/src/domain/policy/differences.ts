import { label } from '../../lib/policyReview'
export function differences(
  left: unknown,
  right: unknown,
  key = '',
): { path: string; from: string; to: string }[] {
  if (left === right || (left == null && right == null)) return []
  if ((left && typeof left === 'object') || (right && typeof right === 'object')) {
    const old = (left && typeof left === 'object' ? left : {}) as Record<string, unknown>
    const next = (right && typeof right === 'object' ? right : {}) as Record<string, unknown>
    return [...new Set([...Object.keys(old), ...Object.keys(next)])].flatMap((field) => {
      const name = /^\d+$/.test(field)
        ? String(Number(field) + 1)
        : label(field.replace(/([a-z])([A-Z])/g, '$1 $2'))
      return differences(old[field], next[field], key ? key + ' › ' + name : name)
    })
  }
  const show = (value: unknown) =>
    value == null
      ? '—'
      : typeof value === 'string' && /^[A-Z][A-Z0-9_]+$/.test(value)
        ? label(value)
        : String(value)
  return [{ path: key, from: show(left), to: show(right) }]
}
