import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'
import type { AccountSnapshot, Credential, NormalizedMetric } from '../../src/domain/types'
import {
  alertForSnapshot,
  alertText,
  contextIncludesUnit,
  displayPercent,
  formatCompactNumber,
  formatCurrency,
  formatCurrencyExact,
  formatExactNumber,
  formatResetRelative,
  gaugeMetric,
  healthForBalance,
  healthForUsedPercent,
  isUnknownCurrency,
  mostUrgentCredential,
  orderedCredentials,
  quotaCycleOf,
  secondaryQuotaMetrics,
  sortQuotaMetrics,
} from '../../src/domain/health'
import { buildTooltip } from '../../src/icon/tooltip'

const metric = (id: string, label: string, usedPercent: number, resetAt: number | null = null): NormalizedMetric => ({
  id,
  label,
  semantic: 'usedQuota',
  usedPercent,
  balanceValue: null,
  value: null,
  currency: '',
  resetAt,
})

function snapshotFor(id: string, metrics: NormalizedMetric[]): AccountSnapshot {
  return {
    credentialId: id,
    providerId: 'volcengine',
    kind: 'periodic',
    planName: 'Coding Plan',
    statusText: '',
    billingMode: '',
    subscriptionEndAt: null,
    healthStatus: 'normal',
    fetchedAt: 1_796_090_000,
    allowedModels: [],
    metrics,
    lastError: '',
    autoPaused: false,
    pauseReason: '',
    cooldownUntil: null,
  }
}

function credentialFor(id: string, sortOrder: number, enabled = true): Credential {
  return {
    id,
    name: `credential ${id}`,
    providerId: 'volcengine',
    credentialKind: 'accessKeyPair',
    isEnabled: enabled,
    sortOrder,
    metadata: { region: 'cn-beijing', planType: 'coding' },
    keySuffix: 'abcd',
  }
}

describe('quota period selection', () => {
  it('classifies ids and labels into ascending periods', () => {
    expect(quotaCycleOf(metric('fiveHour', '5 小时', 10))).toBe('fiveHour')
    expect(quotaCycleOf(metric('five-hour', '5 小时用量', 10))).toBe('fiveHour')
    expect(quotaCycleOf(metric('weekly', '每周用量', 10))).toBe('weekly')
    expect(quotaCycleOf(metric('credit-progress', '月', 10))).toBe('monthly')
    expect(quotaCycleOf(metric('plan-total', '套餐周期', 10))).toBe('other')
    expect(quotaCycleOf(metric('quota-progress', '账户额度', 10))).toBe('other')
  })

  it('picks the five-hour window even when the month is emitted first (CommandCode)', () => {
    const metrics: NormalizedMetric[] = [
      metric('credit-progress', '月', 50),
      {
        id: 'credit-balance',
        label: '剩余额度',
        semantic: 'value',
        usedPercent: null,
        balanceValue: null,
        value: 24.6,
        currency: '$',
        resetAt: null,
      },
      metric('five-hour', '5 小时', 25),
      metric('weekly', '周', 40),
    ]
    expect(gaugeMetric(metrics)?.id).toBe('five-hour')
    expect(secondaryQuotaMetrics(metrics).map((item) => item.id)).toEqual([
      'weekly',
      'credit-progress',
    ])
    expect(sortQuotaMetrics(metrics).map((item) => item.id)).toEqual([
      'five-hour',
      'weekly',
      'credit-progress',
    ])
  })

  it('orders all three periods for OpenCode and never lets the month occupy the ring', () => {
    const metrics = [
      metric('fiveHour', '5 小时', 96),
      metric('weekly', '周', 88),
      metric('monthly', '月', 72),
    ]
    expect(gaugeMetric(metrics)?.id).toBe('fiveHour')
    expect(secondaryQuotaMetrics(metrics).map((item) => item.id)).toEqual(['weekly', 'monthly'])

    const withoutFiveHour = [metric('monthly', '月', 20), metric('weekly', '周', 40)]
    expect(gaugeMetric(withoutFiveHour)?.id).toBe('weekly')
    expect(secondaryQuotaMetrics(withoutFiveHour).map((item) => item.id)).toEqual(['monthly'])
  })

  it('falls back to the only period, including plan totals', () => {
    expect(gaugeMetric([metric('plan-total', '套餐周期', 54)])?.id).toBe('plan-total')
    expect(secondaryQuotaMetrics([metric('plan-total', '套餐周期', 54)])).toEqual([])
    expect(gaugeMetric([metric('quota-progress', '账户额度', 28)])?.id).toBe('quota-progress')
  })

  it('keeps OpenDesign dual windows on the gauge path even with a balance metric', () => {
    // 扩展按指标形态（usedQuota 窗口优先，无窗口才显示余额）选渲染，不看 snapshot.kind：
    // OpenDesign 同卡的 balance 指标不能把列表卡挤成纯余额或挤掉聚焦环。
    const metrics: NormalizedMetric[] = [
      metric('five-hour', '5 小时用量', 10, 1_797_397_200),
      metric('weekly', '每周用量', 5.45, 1_797_897_600),
      {
        id: 'balance',
        label: '可用余额',
        semantic: 'balance',
        usedPercent: null,
        balanceValue: 0.64,
        value: null,
        currency: 'USD',
        resetAt: null,
      },
    ]

    expect(gaugeMetric(metrics)?.id).toBe('five-hour')
    expect(secondaryQuotaMetrics(metrics).map((item) => item.id)).toEqual(['weekly'])
  })

  it('keeps StepFun plan-total as the ring even when the bonus bucket is emitted first', () => {
    const metrics: NormalizedMetric[] = [
      metric('bonus-bonus', '加油包额度', 43.75, 1_797_000_000),
      metric('plan-total', '本月额度', 63, 1_797_897_600),
      {
        id: 'plan-status',
        label: '订阅状态',
        semantic: 'status',
        usedPercent: null,
        balanceValue: null,
        value: 1,
        currency: '',
        resetAt: null,
      },
    ]

    expect(gaugeMetric(metrics)?.id).toBe('plan-total')
    expect(secondaryQuotaMetrics(metrics).map((item) => item.id)).toEqual(['bonus-bonus'])
  })

  it('routes MiniMax api balance metrics to the balance strip, not the gauge path', () => {
    const metrics: NormalizedMetric[] = [
      {
        id: 'balance',
        label: '可用余额',
        semantic: 'balance',
        usedPercent: null,
        balanceValue: 128.4,
        value: null,
        currency: 'CNY',
        resetAt: null,
      },
      {
        id: 'cashBalance',
        label: '现金余额',
        semantic: 'value',
        usedPercent: null,
        balanceValue: null,
        value: 100,
        currency: 'CNY',
        resetAt: null,
      },
      {
        id: 'voucherBalance',
        label: '代金券',
        semantic: 'value',
        usedPercent: null,
        balanceValue: null,
        value: 28.4,
        currency: 'CNY',
        resetAt: null,
      },
    ]

    expect(gaugeMetric(metrics)).toBeNull()
    expect(secondaryQuotaMetrics(metrics)).toEqual([])
  })

  it('drives the toolbar display percent from the five-hour window', () => {
    const snapshot = snapshotFor('c1', [
      metric('credit-progress', '月', 50),
      metric('five-hour', '5 小时', 25),
    ])
    expect(displayPercent(snapshot)).toBe(25)
  })
})

describe('health thresholds', () => {
  it('classifies used percent at 80 and 95', () => {
    expect(healthForUsedPercent(79)).toBe('normal')
    expect(healthForUsedPercent(80)).toBe('warning')
    expect(healthForUsedPercent(94.9)).toBe('warning')
    expect(healthForUsedPercent(95)).toBe('critical')
  })

  it('classifies balance thresholds', () => {
    expect(healthForBalance(0, 10, true)).toBe('critical')
    expect(healthForBalance(5, 10, true)).toBe('warning')
    expect(healthForBalance(50, 10, true)).toBe('normal')
    expect(healthForBalance(50, 10, false)).toBe('critical')
  })

  it('builds the folded alert line and ignores disabled credentials', () => {
    const snapshot = snapshotFor('c1', [metric('fiveHour', '5 小时', 86)])
    const credential = credentialFor('c1', 0)
    const alert = alertForSnapshot(snapshot, credential, { warning: 80, critical: 95 })
    expect(alert?.level).toBe('warning')
    expect(alertText(alert!)).toContain('5 小时已用 86%')
    expect(alertText(alert!)).toContain('超过警告阈值 80%')
    expect(
      alertForSnapshot(snapshot, { ...credential, isEnabled: false }, { warning: 80, critical: 95 }),
    ).toBeNull()

    const critical = alertForSnapshot(
      snapshotFor('c1', [metric('fiveHour', '5 小时', 96)]),
      credential,
      { warning: 80, critical: 95 },
    )
    expect(critical?.level).toBe('critical')
  })

  it('never reorders credentials because of health or disabled state', () => {
    const credentials = [
      credentialFor('a', 0),
      { ...credentialFor('b', 1), isEnabled: false },
      credentialFor('c', 2),
    ]
    const ordered = orderedCredentials(credentials, ['c', 'a', 'b'])
    expect(ordered.map((credential) => credential.id)).toEqual(['c', 'a', 'b'])

    const snapshots = {
      a: snapshotFor('a', [metric('fiveHour', '5 小时', 10)]),
      b: snapshotFor('b', [metric('fiveHour', '5 小时', 99)]),
      c: snapshotFor('c', [metric('fiveHour', '5 小时', 96)]),
    }
    expect(mostUrgentCredential(credentials, snapshots, { warning: 80, critical: 95 })?.id).toBe('c')
    expect(orderedCredentials(credentials, ['c', 'a', 'b']).map((item) => item.id)).toEqual([
      'c',
      'a',
      'b',
    ])
  })

  it('formats reset countdowns', () => {
    const now = 1_796_100_000_000
    expect(formatResetRelative(1_796_100_000 + 52 * 60, now)).toBe('52m')
    expect(formatResetRelative(1_796_100_000 + 3 * 3600 + 24 * 60, now)).toBe('3h 24m')
    expect(formatResetRelative(1_796_100_000 + 2 * 86400 + 11 * 3600, now)).toBe('2d 11h')
  })

  it('builds a native tooltip with the real clock and only three rows', () => {
    const credentials = ['a', 'b', 'c', 'd'].map((id, index) => credentialFor(id, index))
    const snapshots = Object.fromEntries(
      credentials.map((credential, index) => [
        credential.id,
        snapshotFor(credential.id, [metric('fiveHour', '5 小时', 50 + index)]),
      ]),
    )
    const tooltip = buildTooltip({
      credentials,
      snapshots,
      refreshAt: 1_796_090_520,
      mode: 'standalone',
      now: 1_796_090_520_000,
    })
    const lines = tooltip.split('\n')
    expect(lines[0]).toMatch(/^MyToken · \d{2}:\d{2} 更新$/)
    expect(lines).toHaveLength(5)
    expect(lines[4]).toContain('其余 1 个在用凭证')
  })
})

describe('credit compact formatting', () => {
  it.each([
    [0, '0'],
    [0.5, '0.5'],
    [128.5, '128.5'],
    [999, '999'],
    [999.99, '1k'],
    [1000, '1k'],
    [1234, '1.2k'],
    [12345, '12.3k'],
    [123456, '123.5k'],
    [999950, '1M'],
    [1000000, '1M'],
    [30301762, '30.3M'],
    [100000000, '100M'],
    [1250000000, '1.3B'],
    [-1500, '-1.5k'],
  ])('formats %s as %s', (value, expected) => {
    expect(formatCompactNumber(value)).toBe(expected)
  })

  it('rounds half-up at boundaries and carries into the next unit', () => {
    expect(formatCompactNumber(0.555)).toBe('0.56')
    expect(formatCompactNumber(12.34)).toBe('12.34')
    expect(formatCompactNumber(128)).toBe('128')
    expect(formatCompactNumber(-0.5)).toBe('-0.5')
    expect(formatCompactNumber(-0)).toBe('0')
    expect(formatCompactNumber(1250)).toBe('1.3k')
    expect(formatCompactNumber(999.95)).toBe('1k')
    expect(formatCompactNumber(999.94)).toBe('999.94')
    expect(formatCompactNumber(999999999)).toBe('1B')
    expect(formatCompactNumber(100005)).toBe('100k')
    expect(formatCompactNumber(100.005)).toBe('100.01')
    expect(formatCompactNumber(999949000000)).toBe('999.9B')
    expect(formatCompactNumber(999950000000)).toBe('1T')
    expect(formatCompactNumber(1000000000000)).toBe('1T')
    expect(formatCompactNumber(1500000000000)).toBe('1.5T')
    expect(formatCompactNumber(-0.001)).toBe('0')
    expect(formatCompactNumber(-0.004)).toBe('0')
    expect(formatCompactNumber(-0.005)).toBe('-0.01')
    expect(formatCompactNumber(-999950000000)).toBe('-1T')
  })

  it('applies compact display only to unknown units', () => {
    expect(isUnknownCurrency('积分')).toBe(true)
    expect(isUnknownCurrency('CNY')).toBe(false)
    expect(isUnknownCurrency('EUR')).toBe(false)
    expect(isUnknownCurrency('GBP')).toBe(false)
    expect(isUnknownCurrency('£')).toBe(false)
    expect(isUnknownCurrency('JPY')).toBe(false)
    expect(isUnknownCurrency('HKD')).toBe(false)
    expect(isUnknownCurrency('hkd')).toBe(false)
    expect(isUnknownCurrency('AUD')).toBe(false)
    expect(isUnknownCurrency('单位')).toBe(false)
    expect(isUnknownCurrency('')).toBe(false)

    expect(formatCurrency(3800, '积分')).toBe('3.8k')
    expect(formatCurrency(30301762, '积分')).toBe('30.3M')
    // Known currencies keep their existing symbol/precision rules.
    expect(formatCurrency(128.4, 'CNY')).toBe('¥128.40')
    expect(formatCurrency(1234, 'CNY')).toBe('¥1234.00')
    expect(formatCurrency(0.64, 'USD')).toBe('$0.64')
    expect(formatCurrency(3800, '单位')).toBe('单位 3800.00')
    expect(formatCurrency(100, 'EUR')).toBe('€100.00')
    expect(formatCurrency(12.36, 'GBP')).toBe('£12.36')
    expect(formatCurrency(12.36, '£')).toBe('£12.36')
    expect(formatCurrency(1200, 'JPY')).toBe('JP¥1200.00')
    expect(formatCurrency(12.3, 'hkd')).toBe('HK$12.30')
    expect(formatCurrency(12.36, '￥')).toBe('¥12.36')
    expect(formatCurrency(12.36, '人民币')).toBe('¥12.36')
    expect(formatCurrency(12.36, '元')).toBe('¥12.36')
    expect(formatCurrency(12.36, 'US$')).toBe('$12.36')
    expect(formatCurrency(100, 'AUD')).toBe('AUD 100.00')
    expect(formatCurrency(5, '')).toBe('5.00')
  })

  it('deduplicates units in context with case-insensitive word boundaries', () => {
    expect(contextIncludesUnit('余额（HKD）', 'hkd')).toBe(true)
    expect(contextIncludesUnit('  hkd 余额  ', 'HKD')).toBe(true)
    expect(contextIncludesUnit('余额 HKDX', 'HKD')).toBe(false)
    expect(contextIncludesUnit('本 Key 剩余积分', '分')).toBe(false)
    expect(contextIncludesUnit('余额（分）', '分')).toBe(true)
    expect(contextIncludesUnit(' 剩余积分 ', '积分')).toBe(true)
    expect(contextIncludesUnit('余额', '积分')).toBe(false)
    expect(formatCurrencyExact(3800, '积分', ' 剩余积分 ')).toBe('3,800')
    expect(formatCurrencyExact(3800, '积分', '余额')).toBe('3,800 积分')
  })

  it('matches shared/currency-contracts/currency-format-v1.json', () => {
    const canon = JSON.parse(
      readFileSync(
        resolve(process.cwd(), '../shared/currency-contracts/currency-format-v1.json'),
        'utf8',
      ),
    ) as {
      symbols: Record<string, string>
      knownCurrencies: { unsymbolizedCodes: string[] }
      unknownCurrency: { examples: Record<string, string> }
      unitDeduplication: {
        cases: Array<{ context: string; code: string; includesUnit: boolean }>
      }
      currencyVectors: Array<{
        input: string | null
        normalized: string
        unknown: boolean
        kind: string
        symbol: string | null
      }>
    }
    for (const [code, symbol] of Object.entries(canon.symbols)) {
      expect(formatCurrency(100, code), `symbol ${code}`).toBe(`${symbol}100.00`)
    }
    for (const code of canon.knownCurrencies.unsymbolizedCodes) {
      expect(formatCurrency(100, code), `prefix ${code}`).toBe(`${code} 100.00`)
    }
    for (const [input, expected] of Object.entries(canon.unknownCurrency.examples)) {
      expect(formatCompactNumber(Number(input)), `compact ${input}`).toBe(expected)
    }
    for (const item of canon.unitDeduplication.cases) {
      expect(contextIncludesUnit(item.context, item.code), `${item.context}/${item.code}`).toBe(
        item.includesUnit,
      )
    }
    for (const vector of canon.currencyVectors) {
      expect(isUnknownCurrency(vector.input), `unknown ${String(vector.input)}`).toBe(
        vector.unknown,
      )
      if (vector.input === null) continue
      if (vector.kind === 'known-symbol') {
        expect(formatCurrency(100, vector.input)).toBe(`${vector.symbol}100.00`)
      } else if (vector.kind === 'known-code-prefix') {
        expect(formatCurrency(100, vector.input)).toBe(`${vector.normalized} 100.00`)
      } else if (vector.kind === 'empty-legacy') {
        expect(formatCurrency(100, vector.input)).toBe('100.00')
      }
    }
  })

  it('formats exact grouped credit values with the unit', () => {
    expect(formatExactNumber(30301762)).toBe('30,301,762')
    expect(formatCurrencyExact(30301762, '积分')).toBe('30,301,762 积分')
    expect(formatCurrencyExact(3800, '积分')).toBe('3,800 积分')
    expect(formatCurrencyExact(128.5, '积分')).toBe('128.5 积分')
    expect(formatCurrencyExact(-1500, '积分')).toBe('-1,500 积分')
    expect(formatCurrencyExact(0, '积分')).toBe('0 积分')
    // Known currencies keep the existing display in tooltips and alerts.
    expect(formatCurrencyExact(128.4, 'CNY')).toBe('¥128.40')
    expect(formatCurrencyExact(0.64, 'USD')).toBe('$0.64')
  })

  it('shows exact credit values with units in balance alerts without changing thresholds', () => {
    const credits: NormalizedMetric = {
      id: 'balance',
      label: '剩余积分',
      semantic: 'balance',
      usedPercent: null,
      balanceValue: 30301762,
      value: null,
      currency: '积分',
      resetAt: null,
    }
    const snapshot = snapshotFor('c1', [credits])
    const credential = { ...credentialFor('c1', 0), metadata: { balanceWarningThreshold: '30301763' } }
    const alert = alertForSnapshot(snapshot, credential, { warning: 80, critical: 95 })
    expect(alert).not.toBeNull()
    expect(alertText(alert!)).toBe(
      '剩余积分 30,301,762 积分，低于预警阈值 30,301,763 积分',
    )

    const equalThreshold = { ...credential, metadata: { balanceWarningThreshold: '30301762' } }
    expect(alertForSnapshot(snapshot, equalThreshold, { warning: 80, critical: 95 })).toBeNull()
  })

  it('shows the exact credit amount with its unit in the toolbar tooltip', () => {
    const credentials = [credentialFor('c1', 0)]
    const snapshots = {
      c1: snapshotFor('c1', [
        {
          id: 'balance',
          label: '剩余积分',
          semantic: 'balance',
          usedPercent: null,
          balanceValue: 30301762,
          value: null,
          currency: '积分',
          resetAt: null,
        },
      ]),
    }
    const tooltip = buildTooltip({
      credentials,
      snapshots,
      refreshAt: 1_796_090_520,
      mode: 'standalone',
      now: 1_796_090_520_000,
    })
    expect(tooltip).toContain('余额 30,301,762 积分')
    expect(tooltip).not.toContain('余额 30.3M')
  })
})
