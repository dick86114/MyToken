// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../api/client'
import type { AccountDetail, AccountSummary, TrendsResponse } from '../api/types'
import { ThemeProvider } from '../theme/ThemeProvider'
import { InspectorPanel } from './InspectorPanel'

vi.mock('../data/SummaryProvider', () => ({
  useSummary: () => ({
    refresh: vi.fn(),
    refreshing: false,
    cooldownSeconds: null,
    refreshNotice: null,
  }),
}))

vi.mock('../hooks/useHashRoute', () => ({
  navigateTo: vi.fn(),
}))

let container: HTMLDivElement
let root: Root

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  container = document.createElement('div')
  document.body.appendChild(container)
  root = createRoot(container)
})

afterEach(() => {
  act(() => root.unmount())
  container.remove()
  vi.restoreAllMocks()
})

const account: AccountSummary = {
  id: 'account-a',
  name: 'GLM Coding',
  providerId: 'glm',
  enabled: true,
  healthStatus: 'normal',
  kind: 'progress',
  metrics: [],
  metadata: {},
  fetchedAt: '2026-12-02T02:00:00Z',
  refreshIntervalSec: 300,
}

const detail: AccountDetail = {
  ...account,
  recentEvents: [],
  uptime24h: 1,
}

function trendsResponse(windowMinutes: number): TrendsResponse {
  return {
    account: {
      id: account.id,
      name: account.name,
      providerId: account.providerId,
      healthStatus: 'normal',
      kind: 'progress',
    },
    metric: {
      id: 'fiveHour',
      label: '5 小时',
      semantic: 'usedQuota',
      usedPercent: 40,
      balanceValue: null,
      value: null,
      currency: '',
      resetAt: null,
    },
    range: windowMinutes === 10080 ? '7d' : '24h',
    windowMinutes,
    from: 1,
    to: 2,
    bucketSec: 60,
    points: [
      { t: 1, percent: 30, minPercent: 30, maxPercent: 30, balance: null, minBalance: null, maxBalance: null, count: 1 },
      { t: 2, percent: 40, minPercent: 40, maxPercent: 40, balance: null, minBalance: null, maxBalance: null, count: 1 },
    ],
    accounts: [],
    dataSource: 'raw',
    referenceLines: [],
    hitCount: 0,
    hitWindowDays: 7,
    eta: null,
    dailyBurn: [],
    uptime: { ratio: 1, successes: 1, attempts: 1, windowHours: 24 },
    anomalies: [],
    compareRows: [],
    empty: false,
  }
}

describe('InspectorPanel mini trend windows', () => {
  it('defaults to 7d and refetches when 30m/2h/24h/3d are selected', async () => {
    vi.spyOn(api, 'getAccount').mockResolvedValue(detail)
    const trendsSpy = vi
      .spyOn(api, 'getTrends')
      .mockImplementation(async (query) => trendsResponse(query.windowMinutes ?? 1440))

    await act(async () => {
      root.render(
        <ThemeProvider>
          <InspectorPanel account={account} />
        </ThemeProvider>,
      )
    })

    expect(trendsSpy).toHaveBeenCalledWith(
      expect.objectContaining({ accountId: account.id, windowMinutes: 10080 }),
      expect.any(AbortSignal),
    )
    expect(container.textContent).toContain('7 日趋势')
    for (const label of ['30m', '2h', '24h', '3d', '7d']) {
      expect(container.textContent).toContain(label)
    }

    const selectWindow = async (label: string, minutes: number) => {
      const button = Array.from(container.querySelectorAll('button')).find(
        (candidate) => candidate.textContent?.trim() === label,
      )
      expect(button).toBeDefined()
      await act(async () => {
        button?.click()
      })
      expect(trendsSpy).toHaveBeenLastCalledWith(
        expect.objectContaining({ accountId: account.id, windowMinutes: minutes }),
        expect.any(AbortSignal),
      )
    }

    await selectWindow('30m', 30)
    await selectWindow('2h', 120)
    await selectWindow('24h', 1440)
    await selectWindow('3d', 4320)
    expect(container.textContent).toContain('3 日趋势')
  })
})


describe('InspectorPanel GRSai details', () => {
  it('shows the account credits and key-remaining fact rows in 积分', async () => {
    const grsai: AccountSummary = {
      id: 'account-grsai',
      name: 'Grsai 主力',
      providerId: 'grsai',
      enabled: true,
      healthStatus: 'normal',
      kind: 'balance',
      balance: { amount: 3800, currency: '积分' },
      metadata: { balanceWarningThreshold: '500' },
      fetchedAt: '2026-12-02T02:00:00Z',
      refreshIntervalSec: 900,
      metrics: [
        { id: 'balance', label: '剩余积分', semantic: 'balance', balance: 3800, currency: '积分' },
        { id: 'key-remaining', label: '本 Key 剩余积分', semantic: 'value', value: 1200 },
      ],
    }
    vi.spyOn(api, 'getAccount').mockResolvedValue({ ...grsai, recentEvents: [] })
    vi.spyOn(api, 'getTrends').mockRejectedValue(new Error('not available'))

    await act(async () => {
      root.render(
        <ThemeProvider>
          <InspectorPanel account={grsai} />
        </ThemeProvider>,
      )
    })

    expect(container.textContent).toContain('Grsai')
    expect(container.textContent).toContain('剩余积分')
    expect(container.textContent).toContain('3.8k')
    expect(container.innerHTML).toContain('3,800 积分')
    expect(container.textContent).not.toContain('积分 3,800')
    expect(container.textContent).toContain('本 Key 剩余积分')
    expect(container.textContent).toContain('1,200')
  })
})
