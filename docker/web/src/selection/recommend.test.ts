import { describe, expect, it } from 'vitest'
import {
  DEFAULT_TIER_WEIGHTS,
  MISSING_PRICE_SCORE,
  NEUTRAL_SCORE,
  PLATFORM_AVAILABILITY_CAVEAT,
  SPEED_FULL_SCORE_TPS,
  TOP_RECOMMENDATIONS,
  connectedProviderIdsFromAccounts,
  recommendModels,
  recommendPlatforms,
  resolveTierWeights,
} from './recommend'
import type { SelectionGuide, SelectionModel, SelectionPlatform } from './types'

function model(overrides: Partial<SelectionModel> & { id: string }): SelectionModel {
  return {
    name: overrides.id,
    vendor: 'Test Vendor',
    modalities: ['text'],
    tasks: ['coding'],
    contextK: 128,
    price: {
      inputPerM: 1,
      outputPerM: 4,
      currency: 'USD',
      sourceRef: 'openrouter-models',
      asOf: '2026-12-21',
    },
    speed: { tokensPerSecond: 100, sourceRef: 'artificial-analysis', asOf: '2026-12-21' },
    quality: {
      score: 50,
      scale: 'test-scale',
      sourceRef: 'openrouter-models',
      asOf: '2026-12-21',
    },
    sourceRefs: ['openrouter-models', 'artificial-analysis'],
    ...overrides,
  }
}

function platform(overrides: Partial<SelectionPlatform> & { id: string }): SelectionPlatform {
  return {
    providerIds: [overrides.id],
    name: overrides.id,
    category: 'official',
    tagline: 'tagline',
    billing: 'billing',
    pros: ['pro'],
    cons: ['con'],
    bestFor: ['best'],
    website: 'https://example.com',
    pricingUrl: null,
    sourceRefs: ['editorial'],
    updatedAt: '2026-12-21',
    ...overrides,
  }
}

function makeGuide(overrides: Partial<SelectionGuide> = {}): SelectionGuide {
  return {
    schemaVersion: 1,
    updatedAt: '2026-12-21',
    sources: [],
    platforms: [platform({ id: 'glm', providerIds: ['glm'] }), platform({ id: 'deepseek', providerIds: ['deepseek'] })],
    models: [
      // Cheap, slow, low quality.
      model({
        id: 'cheap',
        price: { inputPerM: 0.1, outputPerM: 0.2, currency: 'USD', sourceRef: 'openrouter-models', asOf: '2026-12-21' },
        speed: { tokensPerSecond: 20, sourceRef: 'artificial-analysis', asOf: '2026-12-21' },
        quality: { score: 20, scale: 'test-scale', sourceRef: 'openrouter-models', asOf: '2026-12-21' },
      }),
      // Middle.
      model({
        id: 'mid',
        price: { inputPerM: 1, outputPerM: 4, currency: 'USD', sourceRef: 'openrouter-models', asOf: '2026-12-21' },
        speed: { tokensPerSecond: 200, sourceRef: 'artificial-analysis', asOf: '2026-12-21' },
        quality: { score: 50, scale: 'test-scale', sourceRef: 'openrouter-models', asOf: '2026-12-21' },
      }),
      // Expensive, slower, high quality.
      model({
        id: 'premium',
        price: { inputPerM: 10, outputPerM: 40, currency: 'USD', sourceRef: 'openrouter-models', asOf: '2026-12-21' },
        speed: { tokensPerSecond: 60, sourceRef: 'artificial-analysis', asOf: '2026-12-21' },
        quality: { score: 95, scale: 'test-scale', sourceRef: 'openrouter-models', asOf: '2026-12-21' },
      }),
      // Image model.
      model({
        id: 'image-model',
        tasks: ['image'],
        modalities: ['image'],
        price: { inputPerM: 2, outputPerM: 12, currency: 'USD', sourceRef: 'openrouter-models', asOf: '2026-12-21' },
        speed: undefined,
        quality: undefined,
        sourceRefs: ['openrouter-models'],
      }),
      // Video model.
      model({
        id: 'video-model',
        tasks: ['video'],
        modalities: ['text', 'video'],
        price: { inputPerM: 1.5, outputPerM: 9, currency: 'USD', sourceRef: 'openrouter-models', asOf: '2026-12-21' },
        speed: undefined,
        quality: undefined,
        sourceRefs: ['openrouter-models'],
      }),
    ],
    taskProfiles: [
      { id: 'coding', label: '写代码', description: 'coding' },
      { id: 'chat', label: '对话', description: 'chat' },
      { id: 'image', label: '图像', description: 'image' },
      { id: 'video', label: '视频', description: 'video' },
    ],
    tiers: {
      economy: { label: '经济' },
      balanced: { label: '均衡' },
      quality: { label: '效果' },
    },
    ...overrides,
  }
}

describe('resolveTierWeights', () => {
  it('uses the documented economy / balanced / quality weights', () => {
    const guide = makeGuide()
    expect(resolveTierWeights(guide, 'coding', 'economy')).toEqual({
      price: 0.6,
      speed: 0.25,
      quality: 0.15,
    })
    expect(resolveTierWeights(guide, 'coding', 'balanced')).toEqual({
      price: 0.4,
      speed: 0.3,
      quality: 0.3,
    })
    expect(resolveTierWeights(guide, 'coding', 'quality')).toEqual({
      price: 0.15,
      speed: 0.2,
      quality: 0.65,
    })
    expect(DEFAULT_TIER_WEIGHTS.economy.price).toBeGreaterThan(DEFAULT_TIER_WEIGHTS.quality.price)
  })

  it('applies task profile overrides and normalizes them', () => {
    const guide = makeGuide({
      taskProfiles: [
        {
          id: 'chat',
          label: '对话',
          description: 'chat',
          tierWeights: { economy: { price: 0.1, speed: 0.8, quality: 0.1 } },
        },
      ],
    })
    expect(resolveTierWeights(guide, 'chat', 'economy')).toEqual({
      price: 0.1,
      speed: 0.8,
      quality: 0.1,
    })
    // Other tiers keep defaults.
    expect(resolveTierWeights(guide, 'chat', 'quality')).toEqual(DEFAULT_TIER_WEIGHTS.quality)
  })
})

describe('recommendModels', () => {
  it('ranks economy, balanced and quality tiers differently by weight', () => {
    const guide = makeGuide()
    const economy = recommendModels(guide, { task: 'coding', tier: 'economy' })
    const quality = recommendModels(guide, { task: 'coding', tier: 'quality' })
    const balanced = recommendModels(guide, { task: 'coding', tier: 'balanced' })

    expect(economy[0].modelId).toBe('cheap')
    expect(quality[0].modelId).toBe('premium')
    expect(balanced.length).toBe(3)
    // The balanced order differs from at least one extreme tier ordering.
    expect(balanced.map((item) => item.modelId)).not.toEqual(quality.map((item) => item.modelId))
    expect(balanced[0].modelId).toBe('mid')
  })

  it('returns at most three recommendations with rank, score and reasons', () => {
    const guide = makeGuide()
    const results = recommendModels(guide, { task: 'coding', tier: 'balanced' })
    expect(results).toHaveLength(TOP_RECOMMENDATIONS)
    expect(results.map((item) => item.rank)).toEqual([1, 2, 3])
    for (const item of results) {
      expect(item.score.total).toBeGreaterThanOrEqual(0)
      expect(item.score.total).toBeLessThanOrEqual(100)
      expect(item.score.price).toBeGreaterThanOrEqual(0)
      expect(item.score.price).toBeLessThanOrEqual(100)
      expect(item.reasons.join('\n')).toContain('权重（均衡）')
      expect(item.sourceRefs).toContain('openrouter-models')
      expect(item.sourceRefs).toContain('artificial-analysis')
    }
    const top = results[0]
    expect(top.price).toEqual({
      inputPerM: 1,
      outputPerM: 4,
      currency: 'USD',
      sourceRef: 'openrouter-models',
      asOf: '2026-12-21',
    })
    expect(top.speed?.tokensPerSecond).toBe(200)
    expect(top.quality?.score).toBe(50)
    expect(top.reasons.join('\n')).toContain('openrouter-models，2026-12-21')
    expect(top.reasons.join('\n')).toContain('artificial-analysis，2026-12-21')
  })

  it('filters candidates by task and modality', () => {
    const guide = makeGuide()
    const image = recommendModels(guide, { task: 'image', tier: 'balanced' })
    expect(image.map((item) => item.modelId)).toEqual(['image-model'])
    const video = recommendModels(guide, { task: 'video', tier: 'balanced' })
    expect(video.map((item) => item.modelId)).toEqual(['video-model'])
    const chat = recommendModels(guide, { task: 'chat', tier: 'balanced' }).map((item) => item.modelId)
    expect(chat).not.toContain('image-model')
    expect(chat).not.toContain('video-model')
  })

  it('handles missing price with 0 score and missing speed/quality with neutral 50', () => {
    const guide = makeGuide({
      models: [
        model({
          id: 'unknown-price',
          price: undefined,
          speed: undefined,
          quality: undefined,
          sourceRefs: ['editorial'],
        }),
      ],
    })
    const [result] = recommendModels(guide, { task: 'coding', tier: 'economy' })
    expect(result.price).toBeNull()
    expect(result.speed).toBeNull()
    expect(result.quality).toBeNull()
    expect(result.score.price).toBe(MISSING_PRICE_SCORE)
    expect(result.score.speed).toBe(NEUTRAL_SCORE)
    expect(result.score.quality).toBe(NEUTRAL_SCORE)
    expect(result.dataGaps).toEqual(['价格未知', '速度数据不足', '质量数据不足'])
    const text = result.reasons.join('\n')
    expect(text).toContain('价格未知')
    expect(text).toContain(`价格分按 ${MISSING_PRICE_SCORE} 计`)
    expect(text).toContain(`速度数据不足，按中性分 ${NEUTRAL_SCORE} 计`)
    expect(text).toContain(`质量数据不足，按中性分 ${NEUTRAL_SCORE} 计`)
    expect(text).toContain('数据不足：价格未知、速度数据不足、质量数据不足')
  })

  it('keeps models with missing price eligible behind priced candidates when quality dominates', () => {
    const guide = makeGuide({
      models: [
        model({
          id: 'priced',
          price: { inputPerM: 2, outputPerM: 8, currency: 'USD', sourceRef: 'openrouter-models', asOf: '2026-12-21' },
          speed: { tokensPerSecond: 50, sourceRef: 'artificial-analysis', asOf: '2026-12-21' },
          quality: { score: 30, scale: 'test-scale', sourceRef: 'openrouter-models', asOf: '2026-12-21' },
        }),
        model({
          id: 'unpriced-strong',
          price: undefined,
          speed: { tokensPerSecond: 200, sourceRef: 'artificial-analysis', asOf: '2026-12-21' },
          quality: { score: 100, scale: 'test-scale', sourceRef: 'openrouter-models', asOf: '2026-12-21' },
        }),
      ],
    })
    const quality = recommendModels(guide, { task: 'coding', tier: 'quality' })
    expect(quality[0].modelId).toBe('unpriced-strong')
    expect(quality[0].dataGaps).toEqual(['价格未知'])
    const economy = recommendModels(guide, { task: 'coding', tier: 'economy' })
    expect(economy[0].modelId).toBe('priced')
  })

  it('marks missing quality/speed without fabricating numbers', () => {
    const guide = makeGuide({
      models: [
        model({
          id: 'partial',
          speed: undefined,
          quality: undefined,
        }),
      ],
    })
    const [result] = recommendModels(guide, { task: 'coding', tier: 'balanced' })
    expect(result.speed).toBeNull()
    expect(result.quality).toBeNull()
    expect(result.dataGaps).toEqual(['速度数据不足', '质量数据不足'])
    expect(result.score.speed).toBe(NEUTRAL_SCORE)
    expect(result.score.quality).toBe(NEUTRAL_SCORE)
  })

  it('does not remove models when connected providers are supplied but adds the caveat', () => {
    const guide = makeGuide()
    const without = recommendModels(guide, { task: 'coding', tier: 'balanced' })
    const withConnected = recommendModels(guide, {
      task: 'coding',
      tier: 'balanced',
      connectedProviderIds: ['GLM'],
    })
    expect(withConnected.map((item) => item.modelId)).toEqual(without.map((item) => item.modelId))
    expect(withConnected.map((item) => item.score)).toEqual(without.map((item) => item.score))
    expect(withConnected[0].reasons).toContain(PLATFORM_AVAILABILITY_CAVEAT)
    expect(without[0].reasons).not.toContain(PLATFORM_AVAILABILITY_CAVEAT)
  })

  it('returns an empty array for an unknown task', () => {
    expect(recommendModels(makeGuide(), { task: 'translation', tier: 'balanced' })).toEqual([])
  })

  it('is deterministic for identical input', () => {
    const guide = makeGuide()
    const first = recommendModels(guide, { task: 'coding', tier: 'balanced' })
    const second = recommendModels(guide, { task: 'coding', tier: 'balanced' })
    expect(second).toEqual(first)
    expect(JSON.stringify(second)).toBe(JSON.stringify(first))
  })

  it('normalizes speed against the documented full-score reference', () => {
    const guide = makeGuide({
      models: [
        model({
          id: 'full-speed',
          speed: { tokensPerSecond: SPEED_FULL_SCORE_TPS, sourceRef: 'artificial-analysis', asOf: '2026-12-21' },
        }),
      ],
    })
    const [result] = recommendModels(guide, { task: 'coding', tier: 'balanced' })
    expect(result.score.speed).toBe(100)
  })
})

describe('recommendPlatforms', () => {
  it('marks connected platforms and sorts them first', () => {
    const guide = makeGuide()
    const advice = recommendPlatforms(guide, {
      connectedProviderIds: ['deepseek'],
      task: 'coding',
    })
    expect(advice.map((item) => item.id)).toEqual(['deepseek', 'glm'])
    expect(advice[0]).toMatchObject({ connected: true, matchedProviderIds: ['deepseek'] })
    expect(advice[1]).toMatchObject({ connected: false, matchedProviderIds: [] })
    expect(advice.every((item) => item.recommendedForTask === false)).toBe(true)
  })

  it('matches provider ids case-insensitively and supports multi-provider platforms', () => {
    const guide = makeGuide({
      platforms: [
        platform({ id: 'xiaomi', providerIds: ['xiaomi'] }),
        platform({ id: 'relay', providerIds: ['newAPI', 'grsai'] }),
      ],
    })
    const advice = recommendPlatforms(guide, {
      connectedProviderIds: ['newapi', 'GRSAI'],
    })
    expect(advice[0].id).toBe('relay')
    expect(advice[0].connected).toBe(true)
    expect(advice[0].matchedProviderIds).toEqual(['newAPI', 'grsai'])
    expect(advice[1].connected).toBe(false)
  })

  it('keeps the guide order when nothing is connected and flags task focus', () => {
    const guide = makeGuide({
      platforms: [
        platform({ id: 'a', taskFocus: ['coding'] }),
        platform({ id: 'b', taskFocus: ['chat'] }),
      ],
    })
    const advice = recommendPlatforms(guide, { task: 'coding' })
    expect(advice.map((item) => item.id)).toEqual(['a', 'b'])
    expect(advice.map((item) => item.recommendedForTask)).toEqual([true, false])
  })

  it('derives unique connected provider ids from summary accounts', () => {
    expect(
      connectedProviderIdsFromAccounts([
        { providerId: 'glm' },
        { providerId: 'GLM' },
        { providerId: 'deepseek' },
        { providerId: '' },
      ]),
    ).toEqual(['glm', 'deepseek'])
    expect(connectedProviderIdsFromAccounts(null)).toEqual([])
  })
})
