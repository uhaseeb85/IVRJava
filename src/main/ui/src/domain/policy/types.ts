import { type RiskCondition, type RiskConditionSpec, type RiskPolicy, type RiskWaiver } from '../../lib/api'
import { type TOKENS } from '../../lib/ivrMeta'

export type TokenType = (typeof TOKENS)[number]

export interface AuthPath {
  pathId?: string
  description: string
  /** Tokens every caller must provide, in the order the IVR should offer them. */
  requiredTokens: TokenType[]
  backupTokens: Record<string, TokenType[]> | null
  /** Risk predicates that make this path eligible (omitted = always). */
  riskConditions?: RiskConditionSpec | null
  riskWaivers?: RiskWaiver[] | null
}

export interface LevelRule {
  tokenRetryLimits?: Record<string, number> | null
  paths: AuthPath[]
  maxRetriesPerToken: number
  lockoutSeconds: number
  riskRequirements?: RiskConditionSpec | null
}

export interface PartyCondition {
  type: string
  key?: string
  value?: string
}
export interface Group {
  conditions?: PartyCondition[] | null
  riskConditions?: RiskCondition[] | null
}
export interface LevelDeterminationRule extends Group {
  ruleId?: string
  /** Optional author label shown in the rule list (not used by the engine). */
  requirementId?: string
  description?: string
  level: string
  alternatives?: Group[] | null
}

export interface BrandConfig {
  brandId: string
  identificationOnly?: boolean
  levelRules: Record<string, LevelRule>
  risk?: RiskPolicy | null
  levelDetermination?: { defaultLevel: string; rules?: LevelDeterminationRule[] | null } | null
}
