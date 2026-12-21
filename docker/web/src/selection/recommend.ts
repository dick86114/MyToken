import type {
  SelectionGuide,
  SelectionModel,
  SelectionPlatform,
  SelectionTierId,
  TierWeights,
} from './types'

export const TIER_IDS: readonly SelectionTierId[] = ['economy', 'balanced', 'quality']

/** Default tier weights: price / speed / quality (sum = 1). */
export const DEFAULT_TIER_WEIGHTS: Record<SelectionTierId, TierWeights> = {
  economy: { price: 0.6, speed: 0.25, quality: 0.15 },
  balanced: { price: 0.4, speed: 0.3, quality: 0.3 },
  quality: { price: 0.15, speed: 0.2, quality: 0.65 },
}

/** Neutral score for a missing speed/quality value (documented in reasons). */
export const NEUTRAL_SCORE = 50
/** A model missing its public price snapshot scores 0 on the price axis. */
export const MISSING_PRICE_SCORE = 0
/** Output speed that earns a full 100 speed score. */
export const SPEED_FULL_SCORE_TPS = 200
/** Weighted token price: output tokens dominate real billing. */
export const PRICE_INPUT_WEIGHT = 0.3
export const PRICE_OUTPUT_WEIGHT = 0.7
export const TOP_RECOMMENDATIONS = 3

const MEDIA_TASKS = new Set(['image', 'video'])

export interface ModelRecommendationQuery {
  task: string
  tier: SelectionTierId
  /**
   * Provider ids the user has connected. The knowledge pack does not maintain
   * a platform × model availability matrix, so this only adds an explicit
   * caveat to the reasons; it never removes models.
   */
  connectedProviderIds?: string[]
}

export interface RecommendationScore {
  total: number
  price: number
  speed: number
  quality: number
}

export interface Recommendation {
  rank: number
  modelId: string
  name: string
  vendor: string
  contextK: number
  notes: string | null
  price: {
    inputPerM: number
    outputPerM: number
    currency: string
    sourceRef: string
    asOf: string
  } | null
  speed: {
    tokensPerSecond: number
    sourceRef: string
    asOf: string
  } | null
  quality: {
    score: number
    scale: string
    sourceRef: string
    asOf: string
  } | null
  score: RecommendationScore
  reasons: string[]
  dataGaps: string[]
  sourceRefs: string[]
}

export interface PlatformAdvice extends SelectionPlatform {
  connected: boolean
  matchedProviderIds: string[]
  recommendedForTask: boolean
}

export interface PlatformRecommendationQuery {
  connectedProviderIds?: string[]
  task?: string
}

export const PLATFORM_AVAILABILITY_CAVEAT =
  '已按你对接的平台查看：知识包暂未维护平台×模型可用性矩阵，模型是否可用请以各平台实际模型列表为准。'

function clamp(value: number, min = 0, max = 100): number {
  if (!Number.isFinite(value)) return min
  return Math.min(max, Math.max(min, value))
}

function round1(value: number): number {
  return Math.round(value * 10) / 10
}

function formatNumber(value: number, maxDecimals = 4): string {
  if (!Number.isFinite(value)) return '—'
  return value
    .toFixed(maxDecimals)
    .replace(/\.0+$/, '')
    .replace(/(\.\d*?)0+$/, '$1')
}

function currencySymbol(currency: string): string {
  if (currency.toUpperCase() === 'USD') return '$'
  if (currency.toUpperCase() === 'CNY') return '¥'
  return `${currency} `
}

function normalizeProviderIds(ids: string[] | undefined): Set<string> {
  const set = new Set<string>()
  for (const raw of ids ?? []) {
    const normalized = raw.trim().toLowerCase()
    if (normalized) set.add(normalized)
  }
  return set
}

/** Task profiles may override the default tier weights per task. */
export function resolveTierWeights(
  guide: SelectionGuide,
  task: string,
  tier: SelectionTierId,
): TierWeights {
  const base = DEFAULT_TIER_WEIGHTS[tier]
  const override = guide.taskProfiles.find((profile) => profile.id === task)?.tierWeights?.[tier]
  const merged: TierWeights = {
    price: override?.price ?? base.price,
    speed: override?.speed ?? base.speed,
    quality: override?.quality ?? base.quality,
  }
  const sum = merged.price + merged.speed + merged.quality
  if (!Number.isFinite(sum) || sum <= 0) return { ...base }
  return {
    price: merged.price / sum,
    speed: merged.speed / sum,
    quality: merged.quality / sum,
  }
}

/** Image/video tasks match modalities; text tasks match the model's task list. */
export function matchesTask(model: SelectionModel, task: string): boolean {
  if (model.tasks.includes(task)) return true
  if (MEDIA_TASKS.has(task) && (model.modalities as string[]).includes(task)) return true
  return false
}

function effectiveTokenPrice(model: SelectionModel): number | null {
  const price = model.price
  if (!price) return null
  if (!Number.isFinite(price.inputPerM) || !Number.isFinite(price.outputPerM)) return null
  if (price.inputPerM < 0 || price.outputPerM < 0) return null
  return price.inputPerM * PRICE_INPUT_WEIGHT + price.outputPerM * PRICE_OUTPUT_WEIGHT
}

function priceScoreFor(effectivePrice: number | null, minPrice: number | null): number {
  if (effectivePrice === null) return MISSING_PRICE_SCORE
  if (effectivePrice <= 0) return 100
  if (minPrice === null || minPrice <= 0) return 100
  return clamp(100 / (1 + Math.log(effectivePrice / minPrice)))
}

function speedScoreFor(model: SelectionModel): number {
  const tps = model.speed?.tokensPerSecond
  if (tps === undefined || !Number.isFinite(tps) || tps <= 0) return NEUTRAL_SCORE
  return clamp((tps / SPEED_FULL_SCORE_TPS) * 100)
}

function qualityScoreFor(model: SelectionModel): number {
  const score = model.quality?.score
  if (score === undefined || !Number.isFinite(score)) return NEUTRAL_SCORE
  return clamp(score)
}

function buildReasons(
  model: SelectionModel,
  tierLabel: string,
  weights: TierWeights,
  score: RecommendationScore,
  dataGaps: string[],
  connected: boolean,
): string[] {
  const reasons: string[] = []
  if (model.price) {
    const symbol = currencySymbol(model.price.currency)
    reasons.push(
      `输入 ${symbol}${formatNumber(model.price.inputPerM)}/M、输出 ${symbol}${formatNumber(model.price.outputPerM)}/M（加权价 ${symbol}${formatNumber(
        model.price.inputPerM * PRICE_INPUT_WEIGHT + model.price.outputPerM * PRICE_OUTPUT_WEIGHT,
      )}/M，${model.price.sourceRef}，${model.price.asOf}），价格分 ${Math.round(score.price)}。`,
    )
  } else {
    reasons.push(`价格未知：知识包未提供公开价格快照，价格分按 ${MISSING_PRICE_SCORE} 计。`)
  }
  if (model.speed) {
    reasons.push(
      `速度约 ${formatNumber(model.speed.tokensPerSecond, 1)} tok/s（${model.speed.sourceRef}，${model.speed.asOf}），速度分 ${Math.round(score.speed)}（以 ${SPEED_FULL_SCORE_TPS} tok/s 为 100）。`,
    )
  } else {
    reasons.push(`速度数据不足，按中性分 ${NEUTRAL_SCORE} 计。`)
  }
  if (model.quality) {
    reasons.push(
      `质量分 ${round1(model.quality.score)}/100（${model.quality.scale}，${model.quality.sourceRef}，${model.quality.asOf}）。`,
    )
  } else {
    reasons.push(`质量数据不足，按中性分 ${NEUTRAL_SCORE} 计。`)
  }
  reasons.push(
    `权重（${tierLabel}）：价格 ${weights.price.toFixed(2)} / 速度 ${weights.speed.toFixed(2)} / 质量 ${weights.quality.toFixed(2)}，综合分 ${round1(score.total)}。`,
  )
  if (dataGaps.length > 0) {
    reasons.push(`数据不足：${dataGaps.join('、')}（未编造，仅以中性分或 0 分参与计算）。`)
  }
  if (connected) reasons.push(PLATFORM_AVAILABILITY_CAVEAT)
  return reasons
}

/**
 * Deterministic, offline model recommendation. Candidates are filtered by
 * task/modality, scored on 0–100 price/speed/quality axes and combined with
 * the tier weights (task profile overrides allowed). Returns the top 3.
 */
export function recommendModels(
  guide: SelectionGuide,
  query: ModelRecommendationQuery,
): Recommendation[] {
  const { task, tier } = query
  const weights = resolveTierWeights(guide, task, tier)
  const candidates = guide.models.filter((model) => matchesTask(model, task))
  if (candidates.length === 0) return []

  const priced = candidates
    .map((model) => effectiveTokenPrice(model))
    .filter((value): value is number => value !== null && value > 0)
  const minPrice = priced.length > 0 ? Math.min(...priced) : null

  const connected = normalizeProviderIds(query.connectedProviderIds).size > 0
  const tierLabel = guide.tiers[tier]?.label ?? tier

  const scored = candidates.map((model) => {
    const effectivePrice = effectiveTokenPrice(model)
    const price = priceScoreFor(effectivePrice, minPrice)
    const speed = speedScoreFor(model)
    const quality = qualityScoreFor(model)
    const total = round1(price * weights.price + speed * weights.speed + quality * weights.quality)
    return { model, price, speed, quality, total }
  })

  scored.sort((a, b) => {
    if (b.total !== a.total) return b.total - a.total
    if (b.quality !== a.quality) return b.quality - a.quality
    if (b.price !== a.price) return b.price - a.price
    return a.model.id.localeCompare(b.model.id)
  })

  return scored.slice(0, TOP_RECOMMENDATIONS).map((entry, index) => {
    const { model } = entry
    const dataGaps: string[] = []
    if (!model.price) dataGaps.push('价格未知')
    if (!model.speed) dataGaps.push('速度数据不足')
    if (!model.quality) dataGaps.push('质量数据不足')
    const score: RecommendationScore = {
      total: entry.total,
      price: round1(entry.price),
      speed: round1(entry.speed),
      quality: round1(entry.quality),
    }
    const sourceRefs = Array.from(
      new Set([
        ...model.sourceRefs,
        ...(model.price ? [model.price.sourceRef] : []),
        ...(model.speed ? [model.speed.sourceRef] : []),
        ...(model.quality ? [model.quality.sourceRef] : []),
      ]),
    )
    return {
      rank: index + 1,
      modelId: model.id,
      name: model.name,
      vendor: model.vendor,
      contextK: model.contextK,
      notes: model.notes ?? null,
      price: model.price
        ? {
            inputPerM: model.price.inputPerM,
            outputPerM: model.price.outputPerM,
            currency: model.price.currency,
            sourceRef: model.price.sourceRef,
            asOf: model.price.asOf,
          }
        : null,
      speed: model.speed
        ? {
            tokensPerSecond: model.speed.tokensPerSecond,
            sourceRef: model.speed.sourceRef,
            asOf: model.speed.asOf,
          }
        : null,
      quality: model.quality
        ? {
            score: model.quality.score,
            scale: model.quality.scale,
            sourceRef: model.quality.sourceRef,
            asOf: model.quality.asOf,
          }
        : null,
      score,
      reasons: buildReasons(model, tierLabel, weights, score, dataGaps, connected),
      dataGaps,
      sourceRefs,
    }
  })
}

/**
 * Returns platform profiles with connection state derived from the user's
 * provider ids. Connected platforms sort first; within each group the
 * editorial order of the guide is preserved.
 */
export function recommendPlatforms(
  guide: SelectionGuide,
  query: PlatformRecommendationQuery = {},
): PlatformAdvice[] {
  const connectedSet = normalizeProviderIds(query.connectedProviderIds)
  const advice = guide.platforms.map((platform) => {
    const matchedProviderIds = platform.providerIds.filter((id) =>
      connectedSet.has(id.trim().toLowerCase()),
    )
    return {
      ...platform,
      connected: matchedProviderIds.length > 0,
      matchedProviderIds,
      recommendedForTask: Boolean(query.task && platform.taskFocus?.includes(query.task)),
    }
  })
  // Array.prototype.sort is stable (ES2019+); connected group keeps guide order.
  return advice.sort((a, b) => Number(b.connected) - Number(a.connected))
}

/** Known connected provider ids from a list of accounts' providerIds. */
export function connectedProviderIdsFromAccounts(
  accounts: ReadonlyArray<{ providerId: string }> | null | undefined,
): string[] {
  const seen = new Set<string>()
  const ids: string[] = []
  for (const account of accounts ?? []) {
    const id = account.providerId?.trim()
    if (!id) continue
    const key = id.toLowerCase()
    if (seen.has(key)) continue
    seen.add(key)
    ids.push(id)
  }
  return ids
}
