import type { BrandSummary } from './api'

export function brandOverview(brand: BrandSummary) {
  const rules = brand.levelRules ?? {}
  const levels = Object.keys(rules).filter(level => !brand.identificationOnly || level === 'NONE')
  const pathCount = levels.reduce((total, level) => {
    const rule = rules[level] as { paths?: unknown[] } | null
    return total + (rule?.paths?.length ?? 0)
  }, 0)
  const initials = brand.brandId.split(/[_ -]+/).filter(Boolean).map(word => word[0]).join('')
  return {
    initials: (initials.length > 1 ? initials : brand.brandId).slice(0, 2).toUpperCase(),
    levels: brand.identificationOnly ? ['ID only'] : levels,
    pathCount,
    riskCount: brand.riskSignals?.length ?? 0,
  }
}
