import { describe, expect, it } from 'vitest'
import type { AccountSummary } from '../api/types'
import {
  distributeMasonryColumns,
  estimateAccountCardHeight,
  masonryColumnCount,
} from './masonry'

function makeAccount(id: string, patch: Partial<AccountSummary> = {}): AccountSummary {
  return {
    id,
    name: id,
    providerId: 'glm',
    kind: 'progress',
    healthStatus: 'normal',
    metrics: [],
    enabled: true,
    ...patch,
  }
}

describe('masonry layout helpers (#5)', () => {
  it('enforces single column on 3:4 portrait tablet and 9:16 mobile regardless of width', () => {
    expect(masonryColumnCount(980, '3:4', false)).toBe(1)
    expect(masonryColumnCount(980, '9:16', false)).toBe(1)
    expect(masonryColumnCount(950, '16:9', false)).toBe(3)
    expect(masonryColumnCount(680, '16:9', true)).toBe(2)
    expect(masonryColumnCount(480, '1:1', false)).toBe(1)
  })

  it('estimates taller cards accurately and balances shortest columns to eliminate voids', () => {
    const tallGlm = makeAccount('glm-tall', {
      kind: 'progress',
      metrics: [
        { id: 'm1', label: '5h', semantic: 'usedQuota', percent: 45 },
        { id: 'm2', label: '周', semantic: 'usedQuota', percent: 30 },
        { id: 'm3', label: 'MCP', semantic: 'usedQuota', percent: 15 },
        { id: 's1', label: 'Tokens', semantic: 'value', value: '12K' },
      ],
    })
    const shortBal1 = makeAccount('ds-1', {
      kind: 'balance',
      balance: { amount: 42, currency: 'CNY' },
    })
    const shortBal2 = makeAccount('xiaomi-2', {
      kind: 'balance',
      balance: { amount: 18, currency: 'CNY' },
    })
    const mediumCard = makeAccount('volc-3', {
      kind: 'progress',
      metrics: [{ id: 'm1', label: '5h', semantic: 'usedQuota', percent: 70 }],
    })

    const hTall = estimateAccountCardHeight(tallGlm, 'full')
    const hShort = estimateAccountCardHeight(shortBal1, 'full')
    expect(hTall).toBeGreaterThan(hShort + 80)

    const columns = distributeMasonryColumns(
      [tallGlm, shortBal1, shortBal2],
      2,
      (item) => estimateAccountCardHeight(item, 'full'),
    )
    // Col 0 gets tallGlm; Col 1 gets shortBal1 AND shortBal2 because Col 1 remains shorter!
    expect(columns[0].map((c) => c.id)).toEqual(['glm-tall'])
    expect(columns[1].map((c) => c.id)).toEqual(['ds-1', 'xiaomi-2'])

    const cols3 = distributeMasonryColumns(
      [tallGlm, shortBal1, shortBal2, mediumCard],
      3,
      (item) => estimateAccountCardHeight(item, 'full'),
    )
    // 4th card packs under shortest column (col 1 or 2, NOT under tall col 0)
    expect(cols3[0].map((c) => c.id)).toEqual(['glm-tall'])
    expect(cols3[1].map((c) => c.id)).toEqual(['ds-1', 'volc-3'])
    expect(cols3[2].map((c) => c.id)).toEqual(['xiaomi-2'])
  })
})
