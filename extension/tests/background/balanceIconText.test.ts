import { describe, expect, it } from 'vitest'
import type { AccountSnapshot, NormalizedMetric } from '../../src/domain/types'
import { balanceIconText } from '../../src/background/index'

function snapshot(metrics: NormalizedMetric[]): AccountSnapshot {
  return {
    credentialId: 'cred-1',
    providerId: 'grsai',
    kind: 'balance',
    planName: 'Grsai',
    statusText: '',
    billingMode: '',
    subscriptionEndAt: null,
    healthStatus: 'normal',
    fetchedAt: 1_797_000_000,
    allowedModels: [],
    metrics,
    lastError: '',
    autoPaused: false,
    pauseReason: '',
    cooldownUntil: null,
  }
}

function balance(value: number | null, currency: string): NormalizedMetric {
  return {
    id: 'balance',
    label: '余额',
    semantic: 'balance',
    usedPercent: null,
    balanceValue: value,
    value: null,
    currency,
    resetAt: null,
  }
}

describe('toolbar balance icon text', () => {
  it('uses compact unitless numbers for unknown units regardless of hideUnits', () => {
    const credits = snapshot([balance(30301762, '积分')])
    expect(balanceIconText(credits, false)).toBe('30.3M')
    expect(balanceIconText(credits, true)).toBe('30.3M')

    const compactSmall = snapshot([balance(3800, '积分')])
    expect(balanceIconText(compactSmall, false)).toBe('3.8k')
    expect(balanceIconText(compactSmall, true)).toBe('3.8k')

    const zero = snapshot([balance(0, '积分')])
    expect(balanceIconText(zero, false)).toBe('0')
    expect(balanceIconText(zero, true)).toBe('0')
  })

  it('keeps known currency formatting and hideUnits behavior unchanged', () => {
    const cny = snapshot([balance(3800.4, 'CNY')])
    expect(balanceIconText(cny, false)).toBe('¥3800')
    expect(balanceIconText(cny, true)).toBe('3800')

    const usd = snapshot([balance(0.64, 'USD')])
    expect(balanceIconText(usd, false)).toBe('$1')
    expect(balanceIconText(usd, true)).toBe('1')

    const bare = snapshot([balance(123.6, '')])
    expect(balanceIconText(bare, false)).toBe('124')
    expect(balanceIconText(bare, true)).toBe('124')
  })

  it('keeps the empty placeholder when balance data is missing', () => {
    expect(balanceIconText(snapshot([]), false)).toBe('—%')
    expect(balanceIconText(snapshot([]), true)).toBe('—')
    expect(balanceIconText(snapshot([balance(null, '积分')]), false)).toBe('—%')
    expect(balanceIconText(snapshot([balance(null, '积分')]), true)).toBe('—')
  })
})
