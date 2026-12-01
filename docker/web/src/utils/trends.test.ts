import { describe, expect, it } from 'vitest'
import type { TrendPoint, TrendsResponse } from '../api/types'
import {
  formatBurnRate,
  formatEtaDays,
  formatUptimePercent,
  splitTrendSegments,
  trendIsEmpty,
} from './trends'

function point(t: number, percent: number | null, balance: number | null = null): TrendPoint {
  return {
    t,
    percent,
    minPercent: percent,
    maxPercent: percent,
    balance,
    minBalance: balance,
    maxBalance: balance,
    count: 1,
  }
}

function response(overrides: Partial<TrendsResponse>): TrendsResponse {
  return {
    account: null,
    metric: null,
    range: '24h',
    from: 0,
    to: 0,
    bucketSec: 300,
    points: [],
    dataSource: 'raw',
    referenceLines: [],
    hitCount: 0,
    hitWindowDays: 7,
    eta: null,
    dailyBurn: [],
    uptime: { ratio: null, successes: 0, attempts: 0, windowHours: 24 },
    anomalies: [],
    compareRows: [],
    empty: true,
    ...overrides,
  }
}

describe('splitTrendSegments', () => {
  it('breaks a utilization line at a cycle reset', () => {
    const segments = splitTrendSegments(
      [point(1, 10), point(2, 40), point(3, 96), point(4, 6), point(5, 20)],
      'percent',
    )
    expect(segments).toHaveLength(2)
    expect(segments[0].map((entry) => entry.t)).toEqual([1, 2, 3])
    expect(segments[1].map((entry) => entry.t)).toEqual([4, 5])
  })

  it('breaks on null values and ignores empty segments', () => {
    const segments = splitTrendSegments(
      [point(1, null), point(2, 30), point(3, null), point(4, 40)],
      'percent',
    )
    expect(segments).toHaveLength(2)
    expect(segments[0]).toHaveLength(1)
    expect(segments[1]).toHaveLength(1)
  })

  it('keeps a balance curve continuous through declines and recharges', () => {
    const segments = splitTrendSegments(
      [point(1, null, 100), point(2, null, 80), point(3, null, 180)],
      'balance',
    )
    expect(segments).toHaveLength(1)
    expect(segments[0]).toHaveLength(3)
  })
})

describe('trend formatting', () => {
  it('formats ETA days', () => {
    expect(formatEtaDays(12)).toBe('12 天')
    expect(formatEtaDays(0)).toBe('0 天')
    expect(formatEtaDays(null)).toBe('—')
    expect(formatEtaDays(undefined)).toBe('—')
    expect(formatEtaDays(Number.NaN)).toBe('—')
  })

  it('formats 24h uptime ratios', () => {
    expect(formatUptimePercent(0.9976)).toBe('99.8%')
    expect(formatUptimePercent(1)).toBe('100.0%')
    expect(formatUptimePercent(null)).toBe('—')
  })

  it('formats the weighted daily burn with currency', () => {
    expect(formatBurnRate(4.2, 'CNY')).toBe('¥4.20/天')
    expect(formatBurnRate(4.2, 'USD')).toBe('$4.20/天')
    expect(formatBurnRate(null, 'CNY')).toBe('—')
  })
})

describe('trendIsEmpty', () => {
  it('treats missing, empty and flag-marked responses as empty', () => {
    expect(trendIsEmpty(null)).toBe(true)
    expect(trendIsEmpty(response({}))).toBe(true)
    expect(trendIsEmpty(response({ empty: true, points: [point(1, 10)] }))).toBe(true)
  })

  it('keeps a comparison-only response non-empty', () => {
    const compared = response({
      empty: false,
      compareRows: [
        {
          accountId: 'a',
          name: 'A',
          providerId: 'glm',
          healthStatus: 'normal',
          metricId: 'fiveHour',
          metricLabel: '5 小时',
          semantic: 'usedQuota',
          percent: 30,
          balance: null,
          currency: '',
          uptime24h: 1,
        },
      ],
    })
    expect(trendIsEmpty(compared)).toBe(false)
  })
})
