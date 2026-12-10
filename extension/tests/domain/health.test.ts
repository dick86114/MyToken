import { describe, expect, it } from 'vitest'
import type { AccountSnapshot, Credential, NormalizedMetric } from '../../src/domain/types'
import {
  alertForSnapshot,
  alertText,
  formatResetRelative,
  healthForBalance,
  healthForUsedPercent,
  mostUrgentCredential,
  orderedCredentials,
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
