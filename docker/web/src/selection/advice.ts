import type {
  SelectionAdviceModelFact,
  SelectionAdvicePlatformFact,
  SelectionAdviceRequest,
} from '../api/types'
import type {
  PlatformAdvice,
  Recommendation,
} from './recommend'
import type { SelectionGuide, SelectionTierId } from './types'

/** Backend request body ceiling (bytes); the builder keeps a safe margin. */
export const MAX_ADVICE_REQUEST_BYTES = 32 * 1024

const MAX_PLATFORMS = 12
const MAX_PROS = 3
const MAX_CONS = 3
const MAX_PRO_CHARS = 48
const MAX_BILLING_CHARS = 96
const MAX_NAME_CHARS = 40
const MAX_VENDOR_CHARS = 40
const MAX_FACT_CHARS = 80

export interface AdviceRequestInput {
  task: string
  tier: SelectionTierId
  recommendations: Recommendation[]
  platforms: PlatformAdvice[]
  /** When true only connected platform profiles are sent (falls back to all). */
  onlyConnected?: boolean
}

function clip(value: string, max: number): string {
  const trimmed = value.trim()
  if (trimmed.length <= max) return trimmed
  return `${trimmed.slice(0, Math.max(0, max - 1))}…`
}

function priceText(rec: Recommendation): string {
  if (!rec.price) return '价格未知'
  return `输入 ${formatPrice(rec.price.inputPerM)}/M、输出 ${formatPrice(rec.price.outputPerM)}/M（${rec.price.currency}）`
}

function formatPrice(value: number): string {
  if (!Number.isFinite(value)) return '—'
  return `$${value
    .toFixed(4)
    .replace(/\.0+$/, '')
    .replace(/(\.\d*?)0+$/, '$1')}`
}

function speedText(rec: Recommendation): string {
  if (!rec.speed) return '速度数据未知'
  return `约 ${rec.speed.tokensPerSecond.toFixed(0)} tok/s`
}

function qualityText(rec: Recommendation): string {
  if (!rec.quality) return '质量数据未知'
  return `质量分 ${rec.quality.score}/100（${rec.quality.scale}）`
}

function sourceText(rec: Recommendation): string {
  const dates = [rec.price?.asOf, rec.speed?.asOf, rec.quality?.asOf].filter(
    (value): value is string => Boolean(value),
  )
  const datesText = Array.from(new Set(dates)).join('/')
  return `${rec.sourceRefs.join('、')}（${datesText}）`
}

function platformFact(platform: PlatformAdvice): SelectionAdvicePlatformFact {
  return {
    name: clip(platform.name, MAX_NAME_CHARS),
    pros: platform.pros.slice(0, MAX_PROS).map((item) => clip(item, MAX_PRO_CHARS)),
    cons: platform.cons.slice(0, MAX_CONS).map((item) => clip(item, MAX_PRO_CHARS)),
    billing: clip(platform.billing, MAX_BILLING_CHARS),
  }
}

function modelFact(rec: Recommendation): SelectionAdviceModelFact {
  return {
    name: clip(rec.name, MAX_NAME_CHARS),
    vendor: clip(rec.vendor, MAX_VENDOR_CHARS),
    priceText: clip(priceText(rec), MAX_FACT_CHARS),
    speedText: clip(speedText(rec), MAX_FACT_CHARS),
    qualityText: clip(qualityText(rec), MAX_FACT_CHARS),
    sourceText: clip(sourceText(rec), MAX_FACT_CHARS),
  }
}

/**
 * Builds the bounded, structured summary sent to POST /api/v1/selection/advice:
 * the chosen task/tier, the current top candidates and platform profiles.
 * All user-entered or free-form values are omitted; every string is clipped.
 */
export function buildSelectionAdviceRequest(
  _guide: SelectionGuide,
  input: AdviceRequestInput,
): SelectionAdviceRequest {
  const connected = input.platforms.filter((platform) => platform.connected)
  const platformPool =
    input.onlyConnected && connected.length > 0 ? connected : input.platforms
  return {
    task: clip(input.task, MAX_NAME_CHARS),
    tier: input.tier,
    modelIds: input.recommendations.slice(0, 3).map((item) => item.modelId),
    platformFacts: platformPool.slice(0, MAX_PLATFORMS).map(platformFact),
    modelFacts: input.recommendations.slice(0, 3).map(modelFact),
  }
}

/** UTF-8 byte length of the serialized request, for the 32 KB guard. */
export function adviceRequestBytes(request: SelectionAdviceRequest): number {
  return new TextEncoder().encode(JSON.stringify(request)).length
}
