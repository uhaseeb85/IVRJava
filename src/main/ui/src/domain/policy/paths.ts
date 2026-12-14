import type { AuthPath, TokenType } from './types'

/** Moves a token within a path's prompt order. */
export function moveToken(tokens: TokenType[], index: number, direction: number): TokenType[] {
  const next = [...tokens]
  next.splice(index + direction, 0, ...next.splice(index, 1))
  return next
}

/** Moves a whole route (primary / alternative N) earlier or later. */
export function movePath(paths: AuthPath[], index: number, direction: number) {
  const next = [...paths]
  next.splice(index + direction, 0, ...next.splice(index, 1))
  return next
}
export function toggleAlternative(path: AuthPath, required: TokenType, alternative: TokenType): AuthPath {
  const backupTokens = { ...path.backupTokens }
  const current = backupTokens[required] || []
  const next = current.includes(alternative)
    ? current.filter((token) => token !== alternative)
    : [...current, alternative]
  if (next.length) backupTokens[required] = next
  else delete backupTokens[required]
  return { ...path, backupTokens: Object.keys(backupTokens).length ? backupTokens : null }
}
