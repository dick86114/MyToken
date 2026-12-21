import { describe, expect, it } from 'vitest'
import guideJson from '../data/selection-guide.json'
import {
  MAX_ADVICE_REQUEST_BYTES,
  adviceRequestBytes,
  buildSelectionAdviceRequest,
} from './advice'
import { recommendModels, recommendPlatforms } from './recommend'
import type { SelectionGuide } from './types'

const guide = guideJson as unknown as SelectionGuide

function encodeLength(value: unknown): number {
  return new TextEncoder().encode(JSON.stringify(value)).length
}

describe('buildSelectionAdviceRequest', () => {
  it('builds a structured summary for the real guide under the 32 KB limit', () => {
    const recommendations = recommendModels(guide, { task: 'coding', tier: 'balanced' })
    const platforms = recommendPlatforms(guide, {
      connectedProviderIds: ['glm', 'deepSeek'],
      task: 'coding',
    })
    const request = buildSelectionAdviceRequest(guide, {
      task: 'coding',
      tier: 'balanced',
      recommendations,
      platforms,
    })
    expect(request.task).toBe('coding')
    expect(request.tier).toBe('balanced')
    expect(request.modelIds).toEqual(recommendations.map((item) => item.modelId))
    expect(request.modelFacts).toHaveLength(3)
    expect(request.platformFacts).toHaveLength(guide.platforms.length)
    expect(request.modelFacts[0]).toEqual({
      name: recommendations[0].name,
      vendor: recommendations[0].vendor,
      priceText: expect.stringContaining('输入 $'),
      speedText: expect.stringMatching(/tok\/s|速度数据未知/),
      qualityText: expect.stringMatching(/质量分|质量数据未知/),
      sourceText: expect.stringContaining('openrouter-models'),
    })
    expect(adviceRequestBytes(request)).toBeLessThan(MAX_ADVICE_REQUEST_BYTES)
    expect(encodeLength(request)).toBeLessThan(MAX_ADVICE_REQUEST_BYTES)
  })

  it('limits platform facts to connected platforms when onlyConnected is set and any exist', () => {
    const recommendations = recommendModels(guide, { task: 'coding', tier: 'economy' })
    const platforms = recommendPlatforms(guide, { connectedProviderIds: ['glm'] })
    const request = buildSelectionAdviceRequest(guide, {
      task: 'coding',
      tier: 'economy',
      recommendations,
      platforms,
      onlyConnected: true,
    })
    expect(request.platformFacts.map((item) => item.name)).toEqual(['智谱 GLM'])
    expect(request.modelIds).toHaveLength(3)
  })

  it('falls back to all platforms when onlyConnected is set but nothing is connected', () => {
    const recommendations = recommendModels(guide, { task: 'coding', tier: 'economy' })
    const platforms = recommendPlatforms(guide, { connectedProviderIds: [] })
    const request = buildSelectionAdviceRequest(guide, {
      task: 'coding',
      tier: 'economy',
      recommendations,
      platforms,
      onlyConnected: true,
    })
    expect(request.platformFacts.length).toBe(guide.platforms.length)
  })

  it('handles missing metrics and clips oversized editorial strings', () => {
    const huge = '很长的文案'.repeat(200)
    const project = {
      ...guide,
      platforms: [
        {
          ...guide.platforms[0],
          name: huge,
          billing: huge,
          pros: [huge, huge, huge, huge, huge],
          cons: [huge, huge, huge, huge],
        },
      ],
    }
    const recommendations = recommendModels(project, { task: 'image', tier: 'balanced' })
    const platforms = recommendPlatforms(project, {})
    const request = buildSelectionAdviceRequest(project, {
      task: 'image',
      tier: 'balanced',
      recommendations,
      platforms,
    })
    expect(request.platformFacts[0].name.length).toBeLessThanOrEqual(40)
    expect(request.platformFacts[0].billing.length).toBeLessThanOrEqual(96)
    expect(request.platformFacts[0].pros).toHaveLength(3)
    expect(request.platformFacts[0].cons).toHaveLength(3)
    for (const item of request.platformFacts[0].pros) {
      expect(item.length).toBeLessThanOrEqual(48)
    }
    // Image models have no speed/quality snapshots.
    const imageFact = request.modelFacts.find((fact) =>
      recommendations.some((rec) => rec.name === fact.name),
    )
    expect(imageFact?.speedText).toMatch(/tok\/s|速度数据未知/)
    expect(imageFact?.qualityText).toMatch(/质量分|质量数据未知/)
    expect(encodeLength(request)).toBeLessThan(MAX_ADVICE_REQUEST_BYTES)
  })

  it('is deterministic for identical inputs', () => {
    const recommendations = recommendModels(guide, { task: 'coding', tier: 'balanced' })
    const platforms = recommendPlatforms(guide, { connectedProviderIds: ['glm'] })
    const input = { task: 'coding', tier: 'balanced' as const, recommendations, platforms }
    expect(buildSelectionAdviceRequest(guide, input)).toEqual(
      buildSelectionAdviceRequest(guide, input),
    )
  })
})
