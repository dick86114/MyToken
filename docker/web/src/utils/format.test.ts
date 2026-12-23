import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'
import {
  contextIncludesUnit,
  formatCompactNumber,
  formatMetricValue,
  formatMetricValueExact,
  formatMoney,
  formatMoneyCompactWithUnit,
  formatMoneyExact,
  isKnownCurrency,
} from './format'

describe('formatCompactNumber', () => {
  const cases: Array<[number | string, string]> = [
    [0, '0'],
    [0.5, '0.5'],
    [128.5, '128.5'],
    ['128.50', '128.5'],
    ['128.00', '128'],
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
  ]

  for (const [input, expected] of cases) {
    it(`formats ${String(input)} as ${expected}`, () => {
      expect(formatCompactNumber(input)).toBe(expected)
    })
  }

  it('promotes values that round up to the next unit through T', () => {
    expect(formatCompactNumber(999999999)).toBe('1B')
    expect(formatCompactNumber(999950000)).toBe('1B')
    expect(formatCompactNumber(999949999)).toBe('999.9M')
    expect(formatCompactNumber(999949000000)).toBe('999.9B')
    expect(formatCompactNumber(999950000000)).toBe('1T')
    expect(formatCompactNumber(1000000000000)).toBe('1T')
    expect(formatCompactNumber(1500000000000)).toBe('1.5T')
    expect(formatCompactNumber(-999950000000)).toBe('-1T')
  })

  it('rounds half-up at the displayed precision', () => {
    expect(formatCompactNumber(1250)).toBe('1.3k')
    expect(formatCompactNumber(1249)).toBe('1.2k')
    expect(formatCompactNumber(1.005)).toBe('1.01')
    expect(formatCompactNumber(0.004)).toBe('0')
    expect(formatCompactNumber(0.005)).toBe('0.01')
    expect(formatCompactNumber(999.94)).toBe('999.94')
    expect(formatCompactNumber(999.95)).toBe('1k')
    expect(formatCompactNumber(-0.001)).toBe('0')
    expect(formatCompactNumber(-0.004)).toBe('0')
    expect(formatCompactNumber(-0.005)).toBe('-0.01')
  })

  it('keeps signs, decimals and zero clean', () => {
    expect(formatCompactNumber(-0.5)).toBe('-0.5')
    expect(formatCompactNumber(-0)).toBe('0')
    expect(formatCompactNumber(-999)).toBe('-999')
    expect(formatCompactNumber(-1234567)).toBe('-1.2M')
    expect(formatCompactNumber(null)).toBe('—')
    expect(formatCompactNumber(undefined)).toBe('—')
  })
})

describe('formatMoney currency handling', () => {
  it('uses compact credit display for unknown currencies (积分)', () => {
    expect(formatMoney(3800, '积分')).toBe('3.8k')
    expect(formatMoney(3800, '积分', { trimZero: true })).toBe('3.8k')
    expect(formatMoney(3800.5, '积分')).toBe('3.8k')
    expect(formatMoney(30301762, '积分')).toBe('30.3M')
    expect(formatMoney(1000, '积分')).toBe('1k')
    expect(formatMoney(100000000, '积分')).toBe('100M')
  })

  it('keeps known currencies unchanged', () => {
    expect(formatMoney(36.8, 'CNY')).toBe('¥36.80')
    expect(formatMoney(0.64, 'USD')).toBe('$0.64')
    expect(formatMoney(1234.5, 'EUR')).toBe('€1,234.50')
    expect(formatMoney(3800, '¥')).toBe('¥3,800.00')
    expect(formatMoney(3800, 'RMB')).toBe('¥3,800.00')
    expect(formatMoney(3800, '$')).toBe('$3,800.00')
    expect(formatMoney(3800, '€')).toBe('€3,800.00')
    expect(formatMoney(128, 'CNY', { trimZero: true })).toBe('¥128')
    expect(formatMoney(null, 'CNY')).toBe('—')
    expect(isKnownCurrency('CNY')).toBe(true)
    expect(isKnownCurrency('积分')).toBe(false)
  })

  it('keeps known unsymbolized codes and maps aliases and ISO codes to the shared contract', () => {
    // Known unsymbolized codes (单位 / other ISO codes) keep code + space + number, never compact.
    expect(formatMoney(3800, '单位')).toBe('单位 3,800')
    expect(formatMoney(3800, '单位', { trimZero: true })).toBe('单位 3,800')
    expect(formatMoney(30301762, '单位')).toBe('单位 30,301,762')
    expect(formatMoney(3800.5, '单位')).toBe('单位 3,800.5')
    expect(formatMoney(100, 'AUD')).toBe('AUD 100')
    expect(formatMoney(3800, '￥')).toBe('¥3,800.00')
    expect(formatMoney(3800, '人民币')).toBe('¥3,800.00')
    expect(formatMoney(3800, '元')).toBe('¥3,800.00')
    expect(formatMoney(3800, 'US$')).toBe('$3,800.00')
    expect(formatMoney(3800, 'us$')).toBe('$3,800.00')
    expect(formatMoney(3800, 'GBP')).toBe('£3,800.00')
    expect(formatMoney(3800, '£')).toBe('£3,800.00')
    expect(formatMoney(3800, 'JPY')).toBe('JP¥3,800.00')
    expect(formatMoney(3800, 'hkd')).toBe('HK$3,800.00')
    expect(formatMoney(100, '')).toBe('100')
    expect(formatMoney(3800, '单位')).not.toContain('3.8k')
    expect(formatMoney(30301762, '单位')).not.toContain('30.3M')
  })

  it('keeps the helper outputs consistent for known unsymbolized codes', () => {
    expect(isKnownCurrency('单位')).toBe(true)
    expect(isKnownCurrency('￥')).toBe(true)
    expect(isKnownCurrency('人民币')).toBe(true)
    expect(isKnownCurrency('US$')).toBe(true)
    expect(isKnownCurrency('GBP')).toBe(true)
    expect(isKnownCurrency('£')).toBe(true)
    expect(isKnownCurrency('JPY')).toBe(true)
    expect(isKnownCurrency('HKD')).toBe(true)
    expect(isKnownCurrency('hkd')).toBe(true)
    expect(isKnownCurrency('AUD')).toBe(true)
    expect(formatMoneyExact(30301762, '单位')).toBe('单位 30,301,762')
    expect(formatMoneyExact(3800, '单位')).toBe('单位 3,800')
    expect(formatMoneyExact(3800, '￥')).toBe('¥3,800.00')
    expect(formatMoneyExact(3800, '人民币')).toBe('¥3,800.00')
    expect(formatMoneyExact(3800, 'US$')).toBe('$3,800.00')
    expect(formatMoneyCompactWithUnit(30301762, '单位')).toBe('单位 30,301,762')
    expect(formatMoneyCompactWithUnit(30301762, '￥')).toBe('¥30,301,762.00')
    expect(formatMoneyCompactWithUnit(30301762, '人民币')).toBe('¥30,301,762.00')
    expect(formatMoneyCompactWithUnit(30301762, 'US$')).toBe('$30,301,762.00')
  })

  it('deduplicates units in context with case-insensitive word boundaries', () => {
    expect(contextIncludesUnit('余额（HKD）', 'hkd')).toBe(true)
    expect(contextIncludesUnit('  hkd 余额  ', 'HKD')).toBe(true)
    expect(contextIncludesUnit('余额 HKDX', 'HKD')).toBe(false)
    expect(contextIncludesUnit('本 Key 剩余积分', '分')).toBe(false)
    expect(contextIncludesUnit('余额（分）', '分')).toBe(true)
    expect(contextIncludesUnit(' 剩余积分 ', '积分')).toBe(true)
    expect(contextIncludesUnit('余额', '积分')).toBe(false)
    expect(formatMoneyExact(30301762, '积分', ' 剩余积分 ')).toBe('30,301,762')
    expect(formatMoneyExact(30301762, '积分', '余额')).toBe('30,301,762 积分')
    expect(formatMoneyCompactWithUnit(30301762, '积分', '剩余积分')).toBe('30.3M')
    expect(formatMoneyCompactWithUnit(30301762, '积分', '余额')).toBe('30.3M 积分')
  })

  it('matches shared/currency-contracts/currency-format-v1.json', () => {
    const canon = JSON.parse(
      readFileSync(
        resolve(process.cwd(), '../../shared/currency-contracts/currency-format-v1.json'),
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
      expect(formatMoney(100, code), `symbol ${code}`).toBe(`${symbol}100.00`)
    }
    for (const code of canon.knownCurrencies.unsymbolizedCodes) {
      expect(formatMoney(100, code), `prefix ${code}`).toBe(`${code} 100`)
    }
    for (const [input, expected] of Object.entries(canon.unknownCurrency.examples)) {
      expect(formatCompactNumber(input), `compact ${input}`).toBe(expected)
    }
    for (const item of canon.unitDeduplication.cases) {
      expect(contextIncludesUnit(item.context, item.code), `${item.context}/${item.code}`).toBe(
        item.includesUnit,
      )
    }
    for (const vector of canon.currencyVectors) {
      expect(isKnownCurrency(vector.input ?? ''), `known ${String(vector.input)}`).toBe(
        !vector.unknown,
      )
      if (vector.input === null) continue
      if (vector.kind === 'known-symbol') {
        expect(formatMoney(100, vector.input)).toBe(`${vector.symbol}100.00`)
      } else if (vector.kind === 'known-code-prefix') {
        expect(formatMoney(100, vector.input)).toBe(`${vector.normalized} 100`)
      } else if (vector.kind === 'empty-legacy') {
        expect(formatMoney(100, vector.input)).toBe('100')
      }
    }
  })

  it('provides exact and compact-with-unit helpers for titles and tooltips', () => {
    expect(formatMoneyExact(30301762, '积分')).toBe('30,301,762 积分')
    expect(formatMoneyExact(3800, '积分')).toBe('3,800 积分')
    expect(formatMoneyExact(36.8, 'CNY')).toBe('¥36.80')
    expect(formatMoneyCompactWithUnit(30301762, '积分')).toBe('30.3M 积分')
    expect(formatMoneyCompactWithUnit(30301762, '人民币')).toBe('¥30,301,762.00')
    expect(formatMoneyCompactWithUnit(30301762, '积分')).not.toContain('积分 积分')
  })

  it('formats metric values compactly and exposes exact titles', () => {
    const balanceMetric = {
      id: 'balance',
      label: '剩余积分',
      semantic: 'balance' as const,
      balance: 30301762,
      currency: '积分',
    }
    expect(formatMetricValue(balanceMetric)).toBe('30.3M')
    expect(formatMetricValueExact(balanceMetric)).toBe('30,301,762 积分')
    expect(
      formatMetricValue({ id: 'key-remaining', label: '本 Key 剩余积分', semantic: 'value', value: 1200 }),
    ).toBe('1,200')
    expect(
      formatMetricValue({
        id: 'balance',
        label: '可用余额',
        semantic: 'balance',
        balance: 128.4,
        currency: 'CNY',
      }),
    ).toBe('¥128.40')
  })
})
