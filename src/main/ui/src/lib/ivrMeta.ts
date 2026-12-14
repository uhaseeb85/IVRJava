// Shared IVR metadata for the admin console and guided Test Console.
// Pure constants — no logic. Mirrors the small, stable backend enums plus
// human-friendly labels so a first-time user never needs to know the raw values.

export const LEVELS = ['BASIC', 'STANDARD', 'ELEVATED', 'ADMIN'] as const

// Full progression order including the implicit starting point.
export const LEVEL_ORDER = ['NONE', 'BASIC', 'STANDARD', 'ELEVATED', 'ADMIN'] as const

export const TOKENS = [
  'ACCOUNT_NUMBER', 'PIN', 'OTP', 'SSN_LAST4', 'VOICE_PRINT', 'DATE_OF_BIRTH', 'CARD_LAST4',
] as const

// The engine honours the order tokens are configured in, so this helper only removes duplicates
// while keeping the author's order.
export function promptOrder(tokens: readonly (typeof TOKENS)[number][]) {
  return tokens.filter((token, index) => tokens.indexOf(token) === index)
}

// Session statuses shown in the Active Sessions admin page (mirrors the SessionStatus enum).
export const STATUSES = ['COLLECTING', 'AUTHENTICATED', 'FAILED', 'REDIRECT_TO_AGENT', 'EXPIRED'] as const

// Sample values that all pass the (lenient stub) validators, so the user can
// complete a flow without knowing what a "valid" token looks like.
export const TOKEN_DEFAULTS: Record<string, string> = {
  ACCOUNT_NUMBER: '123456789',
  PIN: '1234',
  OTP: '123456',
  SSN_LAST4: '1234',
  DATE_OF_BIRTH: '1985-03-15',
  CARD_LAST4: '4242',
  VOICE_PRINT: 'voiceprint-sample',
}

// Human-readable name for each token, used in spoken-style prompts and labels.
const TOKEN_LABEL: Record<string, string> = {
  ACCOUNT_NUMBER: 'account number',
  PIN: 'PIN',
  OTP: 'one-time passcode',
  SSN_LAST4: 'last 4 digits of your SSN',
  VOICE_PRINT: 'voice print',
  DATE_OF_BIRTH: 'date of birth',
  CARD_LAST4: 'last 4 digits of your card',
}

// A few sample caller numbers. The stub party lookup accepts ANY number, so
// these are just convenient starting points. The last two resolve to special
// stub parties (PREMIUM / inactive) that exercise levelDetermination rules; the
// final two carry stub risk signals (high-trust / high-risk) so the Risk signals
// controls can be exercised without typing values by hand.
export interface SampleCaller {
  ani: string
  label: string
  /** Short tag shown beside the number in the test console (risk demo callers only). */
  hint?: string
  /** Colour tone for the hint tag. */
  tone?: 'trust' | 'risk'
}

export const SAMPLE_CALLERS: SampleCaller[] = [
  { ani: '5551234567', label: 'Standard caller' },
  { ani: '5557654321', label: 'Backup-token caller' },
  { ani: '5551112222', label: 'Fallback-path caller' },
  { ani: '5550000123', label: 'Premium caller' },
  { ani: '5550000999', label: 'Inactive caller' },
  { ani: '5550000200', label: 'High-trust caller (GREEN trust, SLX 5)', hint: 'high-trust', tone: 'trust' },
  { ani: '5550000300', label: 'High-risk caller (RED trust, SLX -4)', hint: 'high-risk', tone: 'risk' },
]

export function tokenLabel(t?: string | null): string {
  if (!t) return 'token'
  return TOKEN_LABEL[t] ?? t.toLowerCase().replace(/_/g, ' ')
}

// Levels a brand supports, in canonical order. Falls back to all levels if unknown.
export function levelsForBrand(brand?: { levelRules?: Record<string, unknown> }): string[] {
  const keys = brand?.levelRules ? Object.keys(brand.levelRules) : []
  const supported = keys.length > 0 ? keys.map(k => k.toUpperCase()) : [...LEVELS]
  return LEVEL_ORDER.filter(l => l !== 'NONE' && supported.includes(l))
}
