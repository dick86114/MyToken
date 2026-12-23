import { describe, expect, it } from 'vitest'
import type { AccountSummary, SummaryResponse } from './types'
import {
  DEFAULT_EMBED_OPTIONS,
  buildBadgeUrl,
  buildEmbedQuery,
  buildEmbedUrl,
  buildIframeCode,
  normalizeEmbedOptions,
  parseEmbedSearch,
  readEmbedToken,
  sanitizeAccountsForHideBalance,
  sanitizeSummaryForHideBalance,
} from './embed'

describe('embed options', () => {
  it('normalizes valid query options', () => {
    const options = parseEmbedSearch(
      '?theme=fjord&mode=dark&density=compact&cols=3&transparent=true&hideBalance=true&ids=a,b,a',
    )
    expect(options).toEqual({
      theme: 'fjord',
      mode: 'dark',
      density: 'compact',
      cols: 3,
      transparent: true,
      hideBalance: true,
      ids: ['a', 'b'],
    })
  })

  it('falls back on invalid values and accepts aliases', () => {
    const options = normalizeEmbedOptions({
      theme: 'neon',
      mode: 'system',
      density: 'dense',
      cols: 9,
      transparent: 'maybe',
      hideBalance: '1',
      ids: ['x', 'x'],
    })
    expect(options).toEqual({
      ...DEFAULT_EMBED_OPTIONS,
      mode: 'auto',
      hideBalance: true,
      ids: ['x'],
    })
  })

  it('builds the canonical URL, iframe snippet and badge URL', () => {
    const options = {
      ...DEFAULT_EMBED_OPTIONS,
      theme: 'celadon' as const,
      mode: 'auto' as const,
      cols: 1 as const,
      transparent: true,
      hideBalance: true,
      ids: ['cred-a'],
    }
    const query = buildEmbedQuery(options)
    expect(query).toBe(
      'theme=celadon&mode=auto&density=full&cols=1&transparent=true&hideBalance=true&ids=cred-a',
    )
    const url = buildEmbedUrl('https://token.example/', options)
    expect(url).toBe(`https://token.example/embed?${query}`)
    expect(buildIframeCode(url)).toBe(
      `<iframe src="${url}" width="100%" height="260" frameborder="0" style="border-radius:16px;"></iframe>`,
    )
    expect(buildBadgeUrl('https://token.example/', 'summary', false)).toBe(
      'https://token.example/badge/summary.svg',
    )
    expect(buildBadgeUrl('https://token.example', 'cred-a', true)).toBe(
      'https://token.example/badge/cred-a.svg?hideBalance=true',
    )
  })

  it('reads the embed token from the shell query without adding it to data URLs', () => {
    expect(readEmbedToken('?theme=fjord&token=mt_embed_abc')).toBe('mt_embed_abc')
    expect(readEmbedToken('?token=%20mt_trimmed%20')).toBe('mt_trimmed')
    expect(readEmbedToken('')).toBe('')
    expect(readEmbedToken('?theme=fjord')).toBe('')
    const options = { ...DEFAULT_EMBED_OPTIONS }
    expect(buildEmbedQuery(options)).not.toContain('token')
  })
})

function account(overrides: Partial<AccountSummary>): AccountSummary {
  return {
    id: 'cred-a',
    name: 'GLM',
    providerId: 'glm',
    kind: 'progress',
    healthStatus: 'normal',
    metrics: [],
    ...overrides,
  }
}

describe('hideBalance sanitization', () => {
  it('removes monetary metrics, status prose and balance objects', () => {
    const accounts = sanitizeAccountsForHideBalance([
      account({
        id: 'cred-balance',
        kind: 'balance',
        statusText: '日均 ¥2.62',
        balance: { amount: 36.8, currency: 'CNY', composition: '充值 ¥30.00' },
        metrics: [
          { id: 'balance', label: '余额', semantic: 'balance', balance: 36.8, currency: 'CNY' },
          {
            id: 'toppedUpBalance',
            label: '充值余额',
            semantic: 'value',
            value: 30,
            currency: 'CNY',
          },
          { id: 'request-count', label: '请求', semantic: 'value', value: 128 },
          { id: 'fiveHour', label: '5 小时', semantic: 'usedQuota', percent: 32 },
        ],
      }),
    ])
    expect(accounts[0].balance).toBeNull()
    expect(accounts[0].statusText).toBeNull()
    expect(accounts[0].metrics.map((metric) => metric.id)).toEqual([
      'request-count',
      'fiveHour',
    ])
  })

  it('drops aggregate balances from the KPI block', () => {
    const summary: SummaryResponse = {
      kpis: { balances: [{ currency: 'CNY', amount: 36.8 }], totalAccounts: 1 },
      accounts: [account({ balance: { amount: 36.8, currency: 'CNY' } })],
    }
    const sanitized = sanitizeSummaryForHideBalance(summary)
    expect(sanitized.kpis.balances).toEqual([])
    expect(sanitized.accounts[0].balance).toBeNull()
  })
})
