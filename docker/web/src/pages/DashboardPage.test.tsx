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

const { reloadMock } = vi.hoisted(() => ({ reloadMock: vi.fn(async () => {}) }))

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
    reload: reloadMock,
    refresh: vi.fn(async () => {}),
  }),
}))

let container: HTMLDivElement
let root: Root
const originalMatchMedia = window.matchMedia

function stubPointerFine(pointerFine: boolean) {
  Object.defineProperty(window, 'matchMedia', {
    writable: true,
    configurable: true,
    value: vi.fn((query: string) => ({
      matches: query === '(pointer:fine)' ? pointerFine : false,
      media: query,
      onchange: null,
      addListener: vi.fn(),
      removeListener: vi.fn(),
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
      dispatchEvent: vi.fn(),
    })),
  })
}

function cardByAccountId(id: string): HTMLButtonElement {
  const card = container.querySelector(`button.account-card[data-account-id="${id}"]`)
  expect(card).not.toBeNull()
  return card as HTMLButtonElement
}

function stubCardRect(card: HTMLElement, top: number, height: number) {
  vi.spyOn(card, 'getBoundingClientRect').mockReturnValue({
    top,
    bottom: top + height,
    height,
    left: 0,
    right: 300,
    width: 300,
    x: 0,
    y: top,
    toJSON: () => ({}),
  } as DOMRect)
}

async function dragCardTo(sourceId: string, targetId: string, clientY = 60) {
  const source = cardByAccountId(sourceId)
  const target = cardByAccountId(targetId)
  stubCardRect(target, 0, 80)
  await act(async () => {
    source.dispatchEvent(new Event('dragstart', { bubbles: true, cancelable: true }))
  })
  const over = new MouseEvent('dragover', { bubbles: true, cancelable: true, clientY })
  await act(async () => {
    target.dispatchEvent(over)
  })
  expect(over.defaultPrevented).toBe(true)
  const drop = new MouseEvent('drop', { bubbles: true, cancelable: true, clientY })
  await act(async () => {
    target.dispatchEvent(drop)
    await Promise.resolve()
    await Promise.resolve()
    await Promise.resolve()
  })
}

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  vi.useFakeTimers()
  vi.setSystemTime(new Date(2026, 11, 2, 10, 30, 0))
  window.localStorage.clear()
  stubPointerFine(false)
  reloadMock.mockClear()
  mockedViewport = '16:9'
  mockedSummary = {
    version: '0.0.5',
    kpis: {
      totalAccounts: 2,
      enabledAccounts: 2,
      alertCount: 0,
      activeAlerts: 0,
      syncSuccessRate24h: 0.958,
      syncTotal24h: 24,
      syncFailed24h: 1,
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
  Object.defineProperty(window, 'matchMedia', {
    writable: true,
    configurable: true,
    value: originalMatchMedia,
  })
})

describe('DashboardPage overview UX polish', () => {
  it('removes theme/appearance dropdowns and floating inspector toggle from TopBar and shows 24h sync success rate', async () => {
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

    expect(container.textContent).not.toContain('缓存命中')
    expect(container.textContent).toContain('24h 同步成功率')
    expect(container.textContent).toContain('95.8%')
    expect(container.textContent).toContain('24h 24 次 · 1 失败')
    const centerPane = container.querySelector('.center-pane')
    expect(centerPane?.textContent).not.toContain('1440m')
    expect(centerPane?.textContent).not.toContain('15m')
    expect(centerPane?.textContent).toContain('12/01 23:40')
    expect(container.querySelector('aside[aria-label="账户详情检查器"]')?.textContent).toContain(
      '采集周期1440m',
    )
  })

  it('renders empty, warning (<95%), and critical (<80%) thresholds for 24h 同步成功率', async () => {
    mockedSummary = {
      ...mockedSummary,
      kpis: {
        ...mockedSummary.kpis,
        syncSuccessRate24h: null,
        syncTotal24h: 0,
        syncFailed24h: 0,
      },
    }
    await act(async () => {
      root.render(
        <ThemeProvider>
          <DashboardPage />
        </ThemeProvider>,
      )
    })
    expect(container.textContent).toContain('暂无同步记录')
    expect(container.textContent).not.toContain('0%')

    mockedSummary = {
      ...mockedSummary,
      kpis: {
        ...mockedSummary.kpis,
        syncSuccessRate24h: 0.875,
        syncTotal24h: 16,
        syncFailed24h: 2,
      },
    }
    await act(async () => {
      root.render(
        <ThemeProvider>
          <DashboardPage />
        </ThemeProvider>,
      )
    })
    expect(container.textContent).toContain('87.5%')
    expect(container.textContent).toContain('24h 16 次 · 2 失败')
    expect(container.innerHTML).toContain('var(--mt-warn)')

    mockedSummary = {
      ...mockedSummary,
      kpis: {
        ...mockedSummary.kpis,
        syncSuccessRate24h: 0.5,
        syncTotal24h: 4,
        syncFailed24h: 2,
      },
    }
    await act(async () => {
      root.render(
        <ThemeProvider>
          <DashboardPage />
        </ThemeProvider>,
      )
    })
    expect(container.textContent).toContain('50%')
    expect(container.textContent).toContain('24h 4 次 · 2 失败')
    expect(container.innerHTML).toContain('var(--mt-crit)')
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

describe('DashboardPage card drag reorder (#165)', () => {
  async function renderDashboard() {
    await act(async () => {
      root.render(
        <ThemeProvider>
          <DashboardPage />
        </ThemeProvider>,
      )
    })
  }

  it('highlights drag source and drop target, then persists the full ordered id list', async () => {
    stubPointerFine(true)
    const reorderSpy = vi.spyOn(api, 'reorderCredentials').mockResolvedValue([])
    await renderDashboard()

    const source = cardByAccountId('cred-1')
    const target = cardByAccountId('cred-2')
    expect(source.getAttribute('draggable')).toBe('true')
    expect(target.getAttribute('draggable')).toBe('true')
    expect(source.className).toContain('is-draggable')

    await act(async () => {
      source.dispatchEvent(new Event('dragstart', { bubbles: true, cancelable: true }))
    })
    expect(source.getAttribute('data-dragging')).toBe('true')
    expect(source.className).toContain('is-dragging')

    stubCardRect(target, 0, 80)
    const over = new MouseEvent('dragover', { bubbles: true, cancelable: true, clientY: 60 })
    await act(async () => {
      target.dispatchEvent(over)
    })
    expect(over.defaultPrevented).toBe(true)
    expect(target.getAttribute('data-drop-target')).toBe('true')
    expect(target.getAttribute('data-drop-position')).toBe('after')
    expect(target.className).toContain('is-drop-target')
    expect(target.className).toContain('drop-after')

    const drop = new MouseEvent('drop', { bubbles: true, cancelable: true, clientY: 60 })
    await act(async () => {
      target.dispatchEvent(drop)
      await Promise.resolve()
      await Promise.resolve()
      await Promise.resolve()
    })

    expect(reorderSpy).toHaveBeenCalledTimes(1)
    expect(reorderSpy).toHaveBeenCalledWith(['cred-2', 'cred-1'])
    expect(reloadMock).toHaveBeenCalled()
    const order = Array.from(container.querySelectorAll('button.account-card')).map((card) =>
      card.getAttribute('data-account-id'),
    )
    expect(order).toEqual(['cred-2', 'cred-1'])
    expect(container.querySelector('[data-dragging="true"]')).toBeNull()
    expect(container.querySelector('[data-drop-target="true"]')).toBeNull()
  })

  it('sends every account id in the new order when three cards are present', async () => {
    stubPointerFine(true)
    mockedSummary = {
      ...mockedSummary,
      accounts: [
        ...mockedSummary.accounts,
        {
          id: 'cred-3',
          name: '火山方舟',
          providerId: 'volcengine',
          kind: 'progress',
          healthStatus: 'normal',
          enabled: true,
          metrics: [{ id: 'fiveHour', label: '5 小时', semantic: 'usedQuota', percent: 86 }],
        },
      ],
    }
    const reorderSpy = vi.spyOn(api, 'reorderCredentials').mockResolvedValue([])
    await renderDashboard()

    await dragCardTo('cred-1', 'cred-3', 60)

    expect(reorderSpy).toHaveBeenCalledTimes(1)
    expect(reorderSpy).toHaveBeenCalledWith(['cred-2', 'cred-3', 'cred-1'])
  })

  it('rolls back the optimistic order and shows a notice when reorder fails', async () => {
    stubPointerFine(true)
    const reorderSpy = vi
      .spyOn(api, 'reorderCredentials')
      .mockRejectedValueOnce(new Error('boom'))
    await renderDashboard()

    await dragCardTo('cred-1', 'cred-2', 60)

    expect(reorderSpy).toHaveBeenCalledWith(['cred-2', 'cred-1'])
    const order = Array.from(container.querySelectorAll('button.account-card')).map((card) =>
      card.getAttribute('data-account-id'),
    )
    expect(order).toEqual(['cred-1', 'cred-2'])
    const alert = container.querySelector('[role="alert"]')
    expect(alert?.textContent).toContain('排序保存失败')
    expect(alert?.textContent).toContain('boom')
    expect(reloadMock).toHaveBeenCalled()
  })

  it('disables dragging while a provider filter is active and restores it for 全部', async () => {
    stubPointerFine(true)
    await renderDashboard()
    expect(cardByAccountId('cred-1').getAttribute('draggable')).toBe('true')

    const filterButton = Array.from(container.querySelectorAll('header button')).find(
      (button) => button.textContent?.trim() === 'GLM',
    ) as HTMLButtonElement | undefined
    expect(filterButton).toBeTruthy()
    await act(async () => {
      filterButton?.click()
    })
    expect(container.querySelectorAll('[draggable="true"]').length).toBe(0)
    const filteredCard = cardByAccountId('cred-1')
    expect(filteredCard.hasAttribute('draggable')).toBe(false)
    expect(filteredCard.className).not.toContain('is-draggable')

    const allButton = Array.from(container.querySelectorAll('header button')).find(
      (button) => button.textContent?.trim() === '全部',
    ) as HTMLButtonElement | undefined
    expect(allButton).toBeTruthy()
    await act(async () => {
      allButton?.click()
    })
    expect(cardByAccountId('cred-1').getAttribute('draggable')).toBe('true')
  })

  it('does not bind draggable on coarse pointers', async () => {
    stubPointerFine(false)
    const reorderSpy = vi.spyOn(api, 'reorderCredentials').mockResolvedValue([])
    await renderDashboard()

    const card = cardByAccountId('cred-1')
    expect(card.hasAttribute('draggable')).toBe(false)
    expect(card.className).not.toContain('is-draggable')
    await act(async () => {
      card.dispatchEvent(new Event('dragstart', { bubbles: true, cancelable: true }))
    })
    expect(card.getAttribute('data-dragging')).toBeNull()
    expect(reorderSpy).not.toHaveBeenCalled()
  })

  it('keeps card click selection working when drag is enabled', async () => {
    stubPointerFine(true)
    await renderDashboard()

    const target = cardByAccountId('cred-2')
    await act(async () => {
      target.dispatchEvent(new MouseEvent('click', { bubbles: true, detail: 0 }))
    })
    expect(cardByAccountId('cred-2').getAttribute('aria-pressed')).toBe('true')
    expect(cardByAccountId('cred-1').getAttribute('aria-pressed')).toBe('false')
  })
})
