// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../api/client'
import { normalizeTrends } from '../api/normalize'
import type { SummaryResponse } from '../api/types'
import { ThemeProvider } from '../theme/ThemeProvider'
import { DashboardPage } from './DashboardPage'

let mockedViewport: '16:9' | '4:3' | '1:1' | '3:4' | '9:16' = '16:9'
let mockedSummary: SummaryResponse

vi.mock('../hooks/useViewportProfile', () => ({
  useViewportProfile: () => mockedViewport,
}))

vi.mock('../data/SummaryProvider', () => ({
  useSummary: () => ({
    summary: mockedSummary,
    loading: false,
    error: null,
    streamStatus: 'open',
    lastEventAt: null,
    refreshing: false,
    refreshNotice: null,
    cooldownSeconds: null,
    nextRefreshAt: null,
    nextRefreshSeconds: 120,
    reload: vi.fn(async () => {}),
    refresh: vi.fn(async () => {}),
  }),
}))

let container: HTMLDivElement
let root: Root

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  vi.useFakeTimers()
  vi.setSystemTime(new Date(2026, 11, 2, 10, 30, 0))
  window.localStorage.clear()
  mockedViewport = '16:9'
  mockedSummary = {
    version: '0.0.5',
    kpis: {
      totalAccounts: 2,
      enabledAccounts: 2,
      alertCount: 0,
      activeAlerts: 0,
      cacheHitRate: 0.912,
      balances: [{ currency: 'CNY', amount: 36.8 }],
      lastSyncAt: new Date(2026, 11, 2, 10, 12, 0).toISOString(),
    },
    accounts: [
      {
        id: 'cred-1',
        name: 'GLM 主号',
        providerId: 'glm',
        kind: 'progress',
        healthStatus: 'normal',
        enabled: true,
        fetchedAt: new Date(2026, 11, 2, 10, 12, 0).toISOString(),
        refreshIntervalSec: 86400,
        metrics: [{ id: 'fiveHour', label: '5 小时', semantic: 'usedQuota', percent: 35 }],
      },
      {
        id: 'cred-2',
        name: 'DeepSeek 主号',
        providerId: 'deepseek',
        kind: 'balance',
        healthStatus: 'normal',
        enabled: true,
        fetchedAt: new Date(2026, 11, 1, 23, 40, 0).toISOString(),
        refreshIntervalSec: 900,
        balance: { amount: 36.8, currency: 'CNY' },
        metrics: [],
      },
    ],
  }
  vi.spyOn(api, 'getAccount').mockResolvedValue(mockedSummary.accounts[0])
  vi.spyOn(api, 'getTrends').mockResolvedValue(normalizeTrends({ range: '7d', points: [] }))
  container = document.createElement('div')
  document.body.appendChild(container)
  root = createRoot(container)
})

afterEach(() => {
  act(() => root.unmount())
  container.remove()
  vi.useRealTimers()
  vi.restoreAllMocks()
})

describe('DashboardPage overview UX polish', () => {
  it('removes theme/appearance dropdowns and floating inspector toggle from TopBar while preserving 缓存命中', async () => {
    await act(async () => {
      root.render(
        <ThemeProvider>
          <DashboardPage />
        </ThemeProvider>,
      )
    })

    expect(container.querySelector('#theme-select')).toBeNull()
    expect(container.querySelector('#appearance-select')).toBeNull()

    const header = container.querySelector('header')
    expect(header).not.toBeNull()
    const headerButtons = Array.from(header?.querySelectorAll('button') ?? []).map((b) =>
      b.textContent?.trim(),
    )
    expect(headerButtons).not.toContain('收起')
    expect(headerButtons).not.toContain('详情')

    expect(container.textContent).toContain('缓存命中')
    expect(container.textContent).toContain('91.2%')
    const centerPane = container.querySelector('.center-pane')
    expect(centerPane?.textContent).not.toContain('1440m')
    expect(centerPane?.textContent).not.toContain('15m')
    expect(centerPane?.textContent).toContain('12/01 23:40')
    expect(container.querySelector('aside[aria-label="账户详情检查器"]')?.textContent).toContain(
      '采集周期1440m',
    )
  })

  it('anchors collapse and expand buttons directly to the right inspector panel in 16:9', async () => {
    await act(async () => {
      root.render(
        <ThemeProvider>
          <DashboardPage />
        </ThemeProvider>,
      )
    })

    const inspectorAside = container.querySelector('aside[aria-label="账户详情检查器"]')
    const collapseBtn = inspectorAside?.querySelector(
      'button[data-testid="inspector-collapse-toggle"]',
    ) as HTMLButtonElement | null
    expect(collapseBtn).not.toBeNull()
    expect(collapseBtn?.getAttribute('aria-label')).toBe('收起详情侧边栏')
    expect(collapseBtn?.textContent).toContain('收起详情')

    await act(async () => {
      collapseBtn?.click()
    })

    expect(container.querySelector('aside[aria-label="账户详情检查器"]')).toBeNull()
    const rightRail = container.querySelector('aside[aria-label="详情侧边栏入口"]')
    const expandBtn = rightRail?.querySelector(
      'button[data-testid="inspector-expand-toggle"]',
    ) as HTMLButtonElement | null
    expect(expandBtn).not.toBeNull()
    expect(expandBtn?.getAttribute('aria-label')).toBe('展开详情侧边栏')
    expect(expandBtn?.textContent).toContain('展开详情')

    await act(async () => {
      expandBtn?.click()
    })

    expect(container.querySelector('aside[aria-label="账户详情检查器"]')).not.toBeNull()
  })

  it('opens and collapses InspectorDrawer from the right edge rail in 4:3', async () => {
    mockedViewport = '4:3'
    await act(async () => {
      root.render(
        <ThemeProvider>
          <DashboardPage />
        </ThemeProvider>,
      )
    })

    const expandBtn = container.querySelector(
      'aside[aria-label="详情侧边栏入口"] button[data-testid="inspector-expand-toggle"]',
    ) as HTMLButtonElement | null
    expect(expandBtn).not.toBeNull()
    expect(container.querySelector('[role="dialog"]')).toBeNull()

    await act(async () => {
      expandBtn?.click()
    })

    const dialog = container.querySelector('[role="dialog"]')
    expect(dialog).not.toBeNull()
    const drawerCollapseBtn = dialog?.querySelector(
      'button[data-testid="inspector-collapse-toggle"]',
    ) as HTMLButtonElement | null
    expect(drawerCollapseBtn).not.toBeNull()

    await act(async () => {
      drawerCollapseBtn?.click()
    })

    expect(container.querySelector('[role="dialog"]')).toBeNull()
  })
})
