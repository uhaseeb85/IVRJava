import { staffFetch } from './staff.ts'
import { promptOrder } from './ivrMeta.ts'
import type { AuthPath, BrandConfig } from '../domain/policy/types'
import type { Document, Review } from './policyReview'

export interface DirectoryEntry {
  policy: BrandConfig
  stage: Review['workspace']['stage']
  published: boolean
  revision: number
}

const endpoint = '/api/policy-studio/brands'

export async function directory(): Promise<DirectoryEntry[]> {
  const response = await staffFetch(endpoint, { cache:'no-store' })
  if (!response.ok) throw new Error('Could not load brand workspaces.')
  return response.json()
}

export async function createDraft(doc: Document) {
  const response = await staffFetch(endpoint, {
    method:'POST', headers:{ 'Content-Type':'application/json' }, body:JSON.stringify(doc),
  })
  if (!response.ok) {
    const data = await response.json().catch(() => null)
    throw new Error(data?.message || 'Check the brand ID and policy settings.')
  }
  const data = await response.json()
  return data.request.id as string
}

export function parsePolicyImport(content: string):Document {
  const data=JSON.parse(content)
  const policy=data?.policy??data
  if (typeof policy?.brandId!=='string'||!policy.brandId.trim()
      || (data?.policy && data.scenarios!=null && !Array.isArray(data.scenarios))) {
    throw new Error('Invalid brand policy file.')
  }
  return {policy,scenarios:data?.policy?data.scenarios??[]:[]}
}

export type StartMode = 'automatic' | 'requested' | 'identity'
export type Prompt = AuthPath['requiredTokens'][number]

export function initialPolicy(brandId: string, mode: StartMode, level: string, prompts: Prompt[], requirementId: string): Document {
  const identity = mode === 'identity'
  const target = identity ? 'NONE' : level
  const pathId = identity ? null : crypto.randomUUID()
  const required = identity ? [] : promptOrder(prompts)
  const policy: BrandConfig = {
    brandId,
    identificationOnly: identity,
    levelDetermination: mode === 'automatic' ? { defaultLevel:level, rules:[] } : null,
    levelRules: pathId ? {
      [level]: {
        maxRetriesPerToken:3, lockoutSeconds:0,
        paths:[{ pathId, pathIndex:0, description:'Primary verification', requiredTokens:required, backupTokens:null }],
      },
    } : {},
  }
  return {
    policy,
    scenarios:[{
      id:crypto.randomUUID(), title:identity ? 'Identify a matched caller' : 'Verify an active customer',
      requirementId, active:true, primaryAni:true, signals:{},
      requestedLevel:mode === 'requested' ? level : undefined,
      expected:{
        selectedLevel:target, effectiveTarget:target, achievedLevel:target, status:'AUTHENTICATED',
        ruleId:null, pathId, waiverIds:[], prompts:[...required],
      },
    }],
  }
}

export function copyPublished(review: Review, brandId: string): Document {
  const source = review.workspace.versions.at(-1)
  if (!source) throw new Error('Choose a brand with a published version.')
  return { policy:{...source.policy,brandId}, scenarios:source.scenarios }
}
