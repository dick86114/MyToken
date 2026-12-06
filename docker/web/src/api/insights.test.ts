import { describe, expect, it } from 'vitest'
import { buildInsightsQueryString } from './client'
import { normalizeInsights } from './normalize'

describe('buildInsightsQueryString', () => {
  it('follows the current continuous window and comparison scope', () => {
    expect(buildInsightsQueryString({ windowMinutes: 360, scope: 'all' })).toBe(
      'windowMinutes=360&scope=all',
    )
  })

  it('sends the account filter, range and refresh flag', () => {
    expect(
      buildInsightsQueryString({ accountId: 'cred-1', range: '7d', refresh: true }),
    ).toBe('account_id=cred-1&range=7d&refresh=1')
  })

  it('defaults to the 24h range and rounds fractional minutes', () => {
    expect(buildInsightsQueryString({})).toBe('range=24h')
    expect(buildInsightsQueryString({ windowMinutes: 90.6 })).toBe('windowMinutes=91')
  })
})

describe('normalizeInsights', () => {
  it('normalizes the disabled contract', () => {
    const response = normalizeInsights({ enabled: false, reason: 'not_configured' })
    expect(response.enabled).toBe(false)
    expect(response.reason).toBe('not_configured')
    expect(response.summary).toBe('')
    expect(response.highlights).toEqual([])
    expect(response.cached).toBe(false)
  })

  it('clamps model output and drops malformed entries', () => {
    const response = normalizeInsights({
      enabled: true,
      provider: 'glm',
      model: 'glm-plan-model',
      generatedAt: 1765094400,
      dataWindow: {
        range: '24h',
        windowMinutes: 1440,
        from: 1765008000,
        to: 1765094400,
        bucketSec: 300,
        historyDays: 3.5,
      },
      summary: '总结',
      highlights: [
        { tone: 'warning', title: '配额告警', detail: '细节', account: 'GLM 主号' },
        { tone: 'unknown', title: '未知语气', detail: '', account: 42 },
        { tone: 'good', title: '' },
        ...Array.from({ length: 6 }, (_, index) => ({
          tone: 'info',
          title: `补充 ${index}`,
          detail: '细节',
          account: null,
        })),
      ],
      suggestions: [
        { priority: 'high', text: '建议', reason: '依据' },
        { priority: 'urgent', text: '未知优先级', reason: '' },
        { priority: 'low', text: '' },
        ...Array.from({ length: 6 }, (_, index) => ({
          priority: 'medium',
          text: `补充 ${index}`,
          reason: '',
        })),
      ],
      caveats: ['局限', '', ...Array.from({ length: 6 }, (_, index) => `补充 ${index}`)],
      cached: true,
    })

    expect(response.enabled).toBe(true)
    expect(response.provider).toBe('glm')
    expect(response.model).toBe('glm-plan-model')
    expect(response.generatedAt).toBe(1765094400)
    expect(response.dataWindow?.historyDays).toBe(3.5)
    expect(response.highlights).toHaveLength(5)
    expect(response.highlights[0]).toMatchObject({ tone: 'warning', account: 'GLM 主号' })
    expect(response.highlights[1]).toMatchObject({ tone: 'info', account: null })
    expect(response.suggestions).toHaveLength(5)
    expect(response.suggestions[0]).toMatchObject({ priority: 'high' })
    expect(response.suggestions[1]).toMatchObject({ priority: 'medium' })
    expect(response.caveats).toHaveLength(5)
    expect(response.caveats[0]).toBe('局限')
    expect(response.cached).toBe(true)
  })

  it('truncates overlong strings and treats a missing enabled flag as success', () => {
    const response = normalizeInsights({
      summary: '总'.repeat(1200),
      highlights: [{ tone: 'good', title: '标题', detail: '详'.repeat(700), account: null }],
    })
    expect(response.enabled).toBe(true)
    expect(response.summary).toHaveLength(1000)
    expect(response.highlights[0].detail).toHaveLength(500)
  })

  it('unwraps data envelopes and tolerates garbage', () => {
    expect(normalizeInsights({ data: { enabled: true, summary: '包起来的结果' } }).summary).toBe(
      '包起来的结果',
    )
    const garbage = normalizeInsights('not-json')
    expect(garbage.enabled).toBe(false)
    expect(garbage.highlights).toEqual([])
  })
})
