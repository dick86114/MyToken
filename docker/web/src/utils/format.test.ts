import { describe, expect, it } from 'vitest'
import {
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

  it('promotes values that round up to the next unit', () => {
    expect(formatCompactNumber(999999999)).toBe('1B')
    expect(formatCompactNumber(999950000)).toBe('1B')
    expect(formatCompactNumber(999949999)).toBe('999.9M')
  })

  it('rounds half-up at the displayed precision', () => {
    expect(formatCompactNumber(1250)).toBe('1.3k')
    expect(formatCompactNumber(1249)).toBe('1.2k')
    expect(formatCompactNumber(1.005)).toBe('1.01')
    expect(formatCompactNumber(0.004)).toBe('0')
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

  it('keeps macOS/extension known codes (单位/￥/人民币/US$) in their original code+space format', () => {
    // Baseline behavior before compact display: never compact, keep original code + space + number.
    expect(formatMoney(3800, '单位')).toBe('单位 3,800')
    expect(formatMoney(3800, '单位', { trimZero: true })).toBe('单位 3,800')
    expect(formatMoney(30301762, '单位')).toBe('单位 30,301,762')
    expect(formatMoney(3800.5, '单位')).toBe('单位 3,800.5')
    expect(formatMoney(3800, '￥')).toBe('￥ 3,800')
    expect(formatMoney(3800, '人民币')).toBe('人民币 3,800')
    expect(formatMoney(3800, 'US$')).toBe('US$ 3,800')
    expect(formatMoney(3800, 'us$')).toBe('US$ 3,800')
    expect(formatMoney(3800, '单位')).not.toContain('3.8k')
    expect(formatMoney(30301762, '单位')).not.toContain('30.3M')
  })

  it('keeps the helper outputs consistent for known unsymbolized codes', () => {
    expect(isKnownCurrency('单位')).toBe(true)
    expect(isKnownCurrency('￥')).toBe(true)
    expect(isKnownCurrency('人民币')).toBe(true)
    expect(isKnownCurrency('US$')).toBe(true)
    expect(formatMoneyExact(30301762, '单位')).toBe('单位 30,301,762')
    expect(formatMoneyExact(3800, '单位')).toBe('单位 3,800')
    expect(formatMoneyExact(3800, '￥')).toBe('￥ 3,800')
    expect(formatMoneyExact(3800, '人民币')).toBe('人民币 3,800')
    expect(formatMoneyExact(3800, 'US$')).toBe('US$ 3,800')
    expect(formatMoneyCompactWithUnit(30301762, '单位')).toBe('单位 30,301,762')
    expect(formatMoneyCompactWithUnit(30301762, '￥')).toBe('￥ 30,301,762')
    expect(formatMoneyCompactWithUnit(30301762, '人民币')).toBe('人民币 30,301,762')
    expect(formatMoneyCompactWithUnit(30301762, 'US$')).toBe('US$ 30,301,762')
  })

  it('provides exact and compact-with-unit helpers for titles and tooltips', () => {
    expect(formatMoneyExact(30301762, '积分')).toBe('30,301,762 积分')
    expect(formatMoneyExact(3800, '积分')).toBe('3,800 积分')
    expect(formatMoneyExact(36.8, 'CNY')).toBe('¥36.80')
    expect(formatMoneyCompactWithUnit(30301762, '积分')).toBe('30.3M 积分')
    expect(formatMoneyCompactWithUnit(30301762, '人民币')).toBe('人民币 30,301,762')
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
