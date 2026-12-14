import type { Document, Review } from '../../lib/policyReview'
import { isEmptyGroup } from '../../lib/api.ts'

export function policyChecklist(
  { policy, scenarios }: Document,
  review: Review,
  pending: boolean,
  reloadNeeded: boolean,
  task?: { detail: string },
) {
  const w = review.workspace
  const levels = Object.keys(policy.levelRules)
  const paths = Object.values(policy.levelRules).flatMap((rule) => rule.paths)
  const defaultSection = policy.identificationOnly ? 'NONE' : levels.find((l) => l !== 'NONE') || 'BASIC'
  const passed = review.proposed.filter((r) => r.passed).length
  const missingExpectations = scenarios.some((s) => !s.expected || !s.title?.trim())
  const testReady = scenarios.length > 0 && !missingExpectations && passed === scenarios.length
  const testStatus = pending ? 'Checking' : testReady ? 'Ready' : 'Needs attention'
  const configuredSignals =
    !!policy.risk?.factors?.length ||
    Object.values(policy.levelRules).some(
      (level) =>
        !isEmptyGroup(level.riskRequirements) ||
        level.paths.some(
          (path) => !isEmptyGroup(path.riskConditions) || (path.riskWaivers?.length ?? 0) > 0,
        ),
    ) ||
    policy.levelDetermination?.rules?.some(
      (rule) =>
        rule.riskConditions?.length || rule.alternatives?.some((group) => group.riskConditions?.length),
    )
  const checklist: Record<string, { status: string; detail: string }> = {
    tokens: {
      status: paths.length ? 'Configured' : policy.identificationOnly ? 'Optional' : 'Needs attention',
      detail: paths.length
        ? 'Review the tokens used on each path'
        : 'Choose verification tokens for the caller',
    },
    signals: {
      status: configuredSignals ? 'Configured' : 'Optional',
      detail: 'Review signal sources, conditions and defaults',
    },
    library: {
      status: policy.identificationOnly
        ? 'Identification only'
        : levels.length
          ? 'Configured'
          : 'Needs attention',
      detail: 'Set required and backup tokens, retries and fallback paths',
    },
    rules: {
      status: policy.identificationOnly
        ? 'Not applicable'
        : policy.levelDetermination
          ? 'Configured'
          : 'IVR selects level',
      detail: 'Review rule order and the starting level',
    },
    flow: { status: 'Available', detail: 'Inspect the caller journey' },
    scenarios: {
      status: testStatus,
      detail: scenarios.length
        ? passed + ' of ' + scenarios.length + ' scenarios passing'
        : 'Add a named scenario with an expected result',
    },
    impact: {
      status: pending
        ? 'Checking'
        : reloadNeeded || w.outdated || review.blocked || review.issues.length || !testReady
          ? 'Needs attention'
          : 'Ready to review',
      detail: task?.detail || 'Compare behavior and review readiness',
    },
  }
  let suggested = 'impact'
  if (!testReady) suggested = 'scenarios'
  if (review.issues.length) suggested = levels.length && !policy.identificationOnly ? 'rules' : 'library'

  return { checklist, suggested, levels, paths, defaultSection, passed }
}
