import { describe, expect, it } from 'vitest'
import { buildTrendQueryString } from './client'
import { normalizeTrends } from './normalize'

const backendPayload = {
  account: {
    id: 'acct-1',
    name: 'GLM Coding',
    providerId: 'glm',
    healthStatus: 'warning',
    kind: 'periodic',
  },
  metric: {
    id: 'fiveHour',
    label: '5 小时',
    semantic: 'usedQuota',
    usedPercent: 96,
    balanceValue: null,
    value: null,
    currency: '',
    resetAt: 1796100000,
  },
  range: '7d',
  from: 1795500000,
  to: 1796100000,
  bucketSec: 3600,
  points: [
    {
      t: 1795500000,
      percent: 42.5,
      minPercent: 40,
      maxPercent: 45,
      balance: null,
      minBalance: null,
      maxBalance: null,
      count: 12,
    },
    {
      t: 1795503600,
      percent: 61,
      minPercent: 58,
      maxPercent: 63,
      balance: null,
      minBalance: null,
      maxBalance: null,
      count: 12,
    },
  ],
  dataSource: 'hourly',
  referenceLines: [
    { value: 80, label: '80%' },
    { value: 95, label: '95%' },
  ],
  hitCount: 2,
  hitWindowDays: 7,
  eta: null,
  dailyBurn: [],
  uptime: { ratio: 0.9976, successes: 2494, attempts: 2500, windowHours: 24 },
  anomalies: [{ at: 1796090000, status: 'rate_limited', httpStatus: 429 }],
  compareRows: [
    {
      accountId: 'acct-2',
      name: 'DeepSeek',
      providerId: 'deepseek',
      healthStatus: 'normal',
      metricId: 'balance',
      metricLabel: '余额',
      semantic: 'balance',
      percent: null,
      balance: 42.5,
      currency: 'CNY',
      uptime24h: 1,
    },
  ],
  empty: false,
}

describe('normalizeTrends', () => {
  it('maps the trends contract into render-ready fields', () => {
    const trends = normalizeTrends(backendPayload)
    expect(trends.account?.id).toBe('acct-1')
    expect(trends.account?.healthStatus).toBe('warning')
    expect(trends.metric?.semantic).toBe('usedQuota')
    expect(trends.range).toBe('7d')
    expect(trends.bucketSec).toBe(3600)
    expect(trends.points).toHaveLength(2)
    expect(trends.points[0].percent).toBe(42.5)
    expect(trends.points[1].count).toBe(12)
    expect(trends.referenceLines.map((line) => line.value)).toEqual([80, 95])
    expect(trends.hitCount).toBe(2)
    expect(trends.uptime.ratio).toBeCloseTo(0.9976)
    expect(trends.anomalies[0].httpStatus).toBe(429)
    expect(trends.compareRows[0].semantic).toBe('balance')
    expect(trends.empty).toBe(false)
  })

  it('accepts snake_case transport aliases', () => {
    const trends = normalizeTrends({
      metric: { id: 'balance', label: '余额', semantic: 'balance', balance_value: 12.5, currency: 'CNY' },
      points: [
        { sampled_at: 10, balance_value: 12.5, min_balance: 12, max_balance: 13, sample_count: 3 },
      ],
      reference_lines: [{ value: 80 }],
      hit_count: 1,
      hit_window_days: 7,
      eta: {
        daily_burn: 2.5,
        estimated_remaining_days: 5,
        current_balance: 12.5,
        currency: 'CNY',
        recharge_delta_7d: 0,
        consumed_7d: 17.5,
      },
      daily_burn: [{ day_start: 0, consumed: 2.5, recharge: 0 }],
      uptime: { ratio: 99.5, successes: 199, attempts: 200 },
      compare_rows: [{ account_id: 'b', name: 'B', provider_id: 'glm', percent: 30 }],
    })
    expect(trends.metric?.balanceValue).toBe(12.5)
    expect(trends.points[0].t).toBe(10)
    expect(trends.points[0].count).toBe(3)
    expect(trends.referenceLines[0].label).toBe('80%')
    expect(trends.eta?.dailyBurn).toBe(2.5)
    expect(trends.eta?.estimatedRemainingDays).toBe(5)
    expect(trends.dailyBurn[0].consumed).toBe(2.5)
    expect(trends.uptime.ratio).toBeCloseTo(0.995)
    expect(trends.compareRows[0].accountId).toBe('b')
  })

  it('defaults missing collections and computes the empty flag', () => {
    const trends = normalizeTrends({})
    expect(trends.points).toEqual([])
    expect(trends.referenceLines).toEqual([])
    expect(trends.dailyBurn).toEqual([])
    expect(trends.compareRows).toEqual([])
    expect(trends.anomalies).toEqual([])
    expect(trends.metric).toBeNull()
    expect(trends.range).toBe('24h')
    expect(trends.empty).toBe(true)
  })
})

describe('buildTrendQueryString', () => {
  it('encodes the selected account, range and metric', () => {
    const params = new URLSearchParams(
      buildTrendQueryString({ accountId: 'acct 1', range: '7d', metricId: 'fiveHour', compare: true }),
    )
    expect(params.get('account_id')).toBe('acct 1')
    expect(params.get('range')).toBe('7d')
    expect(params.get('metric_id')).toBe('fiveHour')
    expect(params.get('compare')).toBe('1')
  })

  it('omits optional parameters for the comparison view', () => {
    const params = new URLSearchParams(buildTrendQueryString({ range: '24h' }))
    expect(params.get('range')).toBe('24h')
    expect(params.has('account_id')).toBe(false)
    expect(params.has('metric_id')).toBe(false)
    expect(params.has('compare')).toBe(false)
  })

  it('encodes windowMinutes and scope=all for continuous multi-account trends', () => {
    const params = new URLSearchParams(
      buildTrendQueryString({ scope: 'all', windowMinutes: 120, compare: true }),
    )
    expect(params.get('scope')).toBe('all')
    expect(params.get('windowMinutes')).toBe('120')
    expect(params.get('compare')).toBe('1')
    expect(params.has('range')).toBe(false)
  })

  it('normalizes accounts[] series and windowMinutes from GET /api/v1/trends', () => {
    const res = normalizeTrends({
      range: '2h',
      windowMinutes: 120,
      from: 1000,
      to: 8200,
      accounts: [
        {
          account: { id: 'a1', name: 'GLM', providerId: 'glm', healthStatus: 'normal', kind: 'periodic' },
          metric: { id: 'fiveHour', label: '5 小时', semantic: 'usedQuota', usedPercent: 55 },
          points: [{ t: 8100, percent: 55 }],
          latestPercent: 55,
          peakPercent: 60,
          uptime24h: 0.99,
        },
      ],
    })
    expect(res.windowMinutes).toBe(120)
    expect(res.accounts).toHaveLength(1)
    expect(res.accounts[0].account.providerId).toBe('glm')
    expect(res.accounts[0].peakPercent).toBe(60)
    expect(res.empty).toBe(false)
  })
})
