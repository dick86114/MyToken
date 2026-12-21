/**
 * Schema for the bundled selection-guide knowledge pack
 * (`src/data/selection-guide.json`). Everything here is public,
 * editorially curated or snapshot data with explicit source + date
 * references; no user data or credentials belong in this pack.
 */

export type PlatformCategory = 'relay' | 'official' | 'plan'

export type ModelModality = 'text' | 'image' | 'video'

export type SelectionTierId = 'economy' | 'balanced' | 'quality'

export interface SelectionSource {
  id: string
  name: string
  url: string | null
  accessedAt: string
}

export interface SelectionPlatform {
  id: string
  /** Provider ids (from shared provider contracts) this platform backs. */
  providerIds: string[]
  name: string
  category: PlatformCategory
  tagline: string
  billing: string
  pros: string[]
  cons: string[]
  bestFor: string[]
  /** Tasks this platform is editorially associated with (optional). */
  taskFocus?: string[]
  website: string
  pricingUrl: string | null
  sourceRefs: string[]
  updatedAt: string
}

export interface ModelPrice {
  /** USD per million input tokens. */
  inputPerM: number
  /** USD per million output tokens. */
  outputPerM: number
  currency: string
  sourceRef: string
  asOf: string
}

export interface ModelSpeed {
  /** Output tokens per second, from a public benchmark snapshot. */
  tokensPerSecond: number
  sourceRef: string
  asOf: string
}

export interface ModelQuality {
  /** 0–100 normalized score; `scale` names the public benchmark. */
  score: number
  scale: string
  sourceRef: string
  asOf: string
}

export interface SelectionModel {
  id: string
  name: string
  vendor: string
  /** Output/content modalities the model produces. */
  modalities: ModelModality[]
  /** Task ids from `taskProfiles`. */
  tasks: string[]
  /** Context window in thousands of tokens, rounded. */
  contextK: number
  price?: ModelPrice
  speed?: ModelSpeed
  quality?: ModelQuality
  notes?: string
  sourceRefs: string[]
}

export interface TierWeights {
  price: number
  speed: number
  quality: number
}

export interface TaskProfile {
  id: string
  label: string
  description: string
  /** Optional per-tier weight overrides for this task. */
  tierWeights?: Partial<Record<SelectionTierId, Partial<TierWeights>>>
}

export interface SelectionTier {
  label: string
  description?: string
}

export interface SelectionGuide {
  schemaVersion: number
  updatedAt: string
  sources: SelectionSource[]
  platforms: SelectionPlatform[]
  models: SelectionModel[]
  taskProfiles: TaskProfile[]
  tiers: Record<SelectionTierId, SelectionTier>
}
