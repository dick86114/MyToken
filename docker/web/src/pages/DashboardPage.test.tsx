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
let mockedSummary: SummaryResponse | null
let mockedLoading = false
let mockedError: string | null = null

const { reloadMock } = vi.hoisted(() => ({ reloadMock: vi.fn(async () => {}) }))

vi.mock('../hooks/useViewportProfile', () => ({
  useViewportProfile: () => mockedViewport,
}))

vi.mock('../data/SummaryProvider', () => ({
  useSummary: () => ({
    summary: mockedSummary,
    loading: mockedLoading,
    error: mockedError,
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

function rowByAccountId(id: string): HTMLElement {
  const row = container.querySelector(`[data-account-id="${id}"]`)
  expect(row).not.toBeNull()
  return row as HTMLElement
}

function rowMainByAccountId(id: string): HTMLElement {
  const main = rowByAccountId(id).querySelector<HTMLElement>(':scope > .ledger-row-main')
  expect(main).not.toBeNull()
  return main as HTMLElement
}

function rowOrder(): (string | null)[] {
  return Array.from(container.querySelectorAll('[data-ledger-row="active"]')).map((row) =>
    row.getAttribute('data-account-id'),
  )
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
  const source = rowByAccountId(sourceId)
  const target = rowByAccountId(targetId)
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

async function renderDashboard() {
  await act(async () => {
    root.render(
      <ThemeProvider>
        <DashboardPage />
      </ThemeProvider>,
    )
  })
}

function providerChip(label: string): HTMLButtonElement {
  const chip = Array.from(
    container.querySelectorAll<HTMLButtonElement>('.ledger-provider-row button'),
  ).find((button) => button.textContent?.trim() === label)
  expect(chip, `provider chip ${label}`).toBeTruthy()
  return chip as HTMLButtonElement
}

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  vi.useFakeTimers()
  vi.setSystemTime(new Date(2026, 11, 2, 10, 30, 0))
  window.localStorage.clear()
  stubPointerFine(false)
  reloadMock.mockClear()
  mockedViewport = '16:9'
  mockedLoading = false
  mockedError = null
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
  vi.spyOn(api, 'getAccount').mockImplementation(async (id: string) => {
    const found = mockedSummary?.accounts.find((account) => account.id === id)
    return found ?? mockedSummary!.accounts[0]
  })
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
  it('renders the ledger list without density toggle or provider chips in TopBar and shows 24h sync success rate', async () => {
    window.localStorage.setItem('mytoken.inspectorOpen', '1')
    await renderDashboard()

    expect(container.querySelector('#theme-select')).toBeNull()
    expect(container.querySelector('#appearance-select')).toBeNull()
    expect(container.querySelector('[aria-label="卡片密度"]')).toBeNull()
    expect(container.querySelector('.masonry-grid')).toBeNull()
    expect(container.querySelector('.ledger-panel')).not.toBeNull()

    const header = container.querySelector('header')
    expect(header).not.toBeNull()
    const headerButtons = Array.from(header?.querySelectorAll('button') ?? []).map((b) =>
      b.textContent?.trim(),
    )
    expect(headerButtons).not.toContain('收起')
    expect(headerButtons).not.toContain('详情')
    expect(header?.querySelector('.ledger-provider-row')).toBeNull()
    expect(header?.querySelectorAll('.ledger-provider-chip').length).toBe(0)
    // Provider chips now live in the ledger toolbar second row, outside the header.
    expect(providerChip('GLM').closest('header')).toBeNull()
    expect(providerChip('全部').getAttribute('aria-pressed')).toBe('true')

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

  it('defaults the wide-screen Inspector to collapsed and opens it when a row is selected', async () => {
    await renderDashboard()

    expect(container.querySelector('aside[aria-label="账户详情检查器"]')).toBeNull()
    expect(container.querySelector('aside[aria-label="详情侧边栏入口"]')).not.toBeNull()
    expect(container.querySelectorAll('[data-ledger-row="active"]')).toHaveLength(2)

    const deepseekRow = rowMainByAccountId('cred-2')
    expect(deepseekRow.getAttribute('aria-pressed')).toBe('false')
    expect(deepseekRow.getAttribute('role')).toBe('button')
    await act(async () => {
      deepseekRow.click()
    })

    expect(container.querySelector('aside[aria-label="账户详情检查器"]')).not.toBeNull()
    expect(rowMainByAccountId('cred-2').getAttribute('aria-pressed')).toBe('true')
    expect(rowMainByAccountId('cred-1').getAttribute('aria-pressed')).toBe('false')
    expect(window.localStorage.getItem('mytoken.inspectorOpen')).toBe('1')
  })

  it('keeps an explicitly stored inspectorOpen=true preference', async () => {
    window.localStorage.setItem('mytoken.inspectorOpen', '1')
    await renderDashboard()
    expect(container.querySelector('aside[aria-label="账户详情检查器"]')).not.toBeNull()
    expect(container.querySelector('aside[aria-label="详情侧边栏入口"]')).toBeNull()
  })

  it('renders loading skeleton rows and a non-blocking cached reload error notice', async () => {
    mockedSummary = null
    mockedLoading = true
    await renderDashboard()
    expect(container.querySelectorAll('.ledger-skeleton-row')).toHaveLength(6)

    mockedSummary = {
      version: '0.0.5',
      kpis: {
        totalAccounts: 2,
        enabledAccounts: 2,
        alertCount: 0,
        balances: [{ currency: 'CNY', amount: 36.8 }],
        syncSuccessRate24h: 0.958,
        syncTotal24h: 24,
        syncFailed24h: 1,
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
          metrics: [{ id: 'fiveHour', label: '5 小时', semantic: 'usedQuota', percent: 35 }],
        },
      ],
    }
    mockedLoading = false
    mockedError = '网络请求失败'
    await renderDashboard()
    const notice = Array.from(container.querySelectorAll('[role="status"]')).find((el) =>
      el.textContent?.includes('刷新失败'),
    )
    expect(notice).toBeTruthy()
    expect(notice?.textContent).toContain('刷新失败，正在显示上次缓存数据：网络请求失败')
    expect(rowByAccountId('cred-1')).toBeTruthy()
  })

  it('keeps the cached reload error notice visible when the cached summary has no accounts', async () => {
    mockedSummary = {
      ...mockedSummary!,
      kpis: {
        ...mockedSummary!.kpis,
        totalAccounts: 0,
        enabledAccounts: 0,
        alertCount: 0,
        balances: [],
        lastSyncAt: null,
      },
      accounts: [],
    }
    mockedError = '网络请求失败'
    await renderDashboard()
    const notice = Array.from(container.querySelectorAll('[role="status"]')).find((el) =>
      el.textContent?.includes('刷新失败'),
    )
    expect(notice).toBeTruthy()
    expect(notice?.textContent).toContain('刷新失败，正在显示上次缓存数据：网络请求失败')
    expect(container.textContent).toContain('暂无凭证')
  })

  it('renders empty, warning (<95%), and critical (<80%) thresholds for 24h 同步成功率', async () => {
    mockedSummary = {
      ...mockedSummary!,
      kpis: {
        ...mockedSummary!.kpis,
        syncSuccessRate24h: null,
        syncTotal24h: 0,
        syncFailed24h: 0,
      },
    }
    await renderDashboard()
    expect(container.textContent).toContain('暂无同步记录')
    expect(container.textContent).not.toContain('0%')

    mockedSummary = {
      ...mockedSummary!,
      kpis: {
        ...mockedSummary!.kpis,
        syncSuccessRate24h: 0.875,
        syncTotal24h: 16,
        syncFailed24h: 2,
      },
    }
    await renderDashboard()
    expect(container.textContent).toContain('87.5%')
    expect(container.textContent).toContain('24h 16 次 · 2 失败')
    expect(container.innerHTML).toContain('var(--mt-warn)')

    mockedSummary = {
      ...mockedSummary!,
      kpis: {
        ...mockedSummary!.kpis,
        syncSuccessRate24h: 0.5,
        syncTotal24h: 4,
        syncFailed24h: 2,
      },
    }
    await renderDashboard()
    expect(container.textContent).toContain('50%')
    expect(container.textContent).toContain('24h 4 次 · 2 失败')
    expect(container.innerHTML).toContain('var(--mt-crit)')
  })

  it('anchors collapse and expand buttons directly to the right inspector panel in 16:9', async () => {
    window.localStorage.setItem('mytoken.inspectorOpen', '1')
    await renderDashboard()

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

  it('opens the 4:3 InspectorDrawer when a ledger row is selected on narrow profiles', async () => {
    mockedViewport = '4:3'
    await renderDashboard()

    expect(container.querySelector('[role="dialog"]')).toBeNull()
    const row = rowMainByAccountId('cred-2')
    await act(async () => {
      row.click()
    })
    expect(container.querySelector('[role="dialog"]')).not.toBeNull()
    expect(rowMainByAccountId('cred-2').getAttribute('aria-pressed')).toBe('true')
  })

  it('opens and collapses InspectorDrawer from the right edge rail in 4:3', async () => {
    mockedViewport = '4:3'
    await renderDashboard()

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

describe('DashboardPage ledger drag reorder (#165)', () => {
  it('highlights drag source and drop target, then persists the full ordered id list', async () => {
    stubPointerFine(true)
    const reorderSpy = vi.spyOn(api, 'reorderCredentials').mockResolvedValue([])
    await renderDashboard()

    const source = rowByAccountId('cred-1')
    const target = rowByAccountId('cred-2')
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
    expect(rowOrder()).toEqual(['cred-2', 'cred-1'])
    expect(container.querySelector('[data-dragging="true"]')).toBeNull()
    expect(container.querySelector('[data-drop-target="true"]')).toBeNull()
  })

  it('sends every account id in the new order when three rows are present', async () => {
    stubPointerFine(true)
    mockedSummary = {
      ...mockedSummary!,
      accounts: [
        ...mockedSummary!.accounts,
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
    expect(rowOrder()).toEqual(['cred-1', 'cred-2'])
    const alert = container.querySelector('[role="alert"]')
    expect(alert?.textContent).toContain('排序保存失败')
    expect(alert?.textContent).toContain('boom')
    expect(reloadMock).toHaveBeenCalled()
  })

  it('disables dragging while a provider filter or non-default sort/filter is active and restores it', async () => {
    stubPointerFine(true)
    await renderDashboard()
    expect(rowByAccountId('cred-1').getAttribute('draggable')).toBe('true')

    await act(async () => {
      providerChip('GLM').click()
    })
    expect(container.querySelectorAll('[draggable="true"]').length).toBe(0)
    const filteredRow = rowByAccountId('cred-1')
    expect(filteredRow.hasAttribute('draggable')).toBe(false)
    expect(filteredRow.className).not.toContain('is-draggable')
    expect(
      filteredRow
        .querySelector<HTMLButtonElement>('[data-move="down"]')
        ?.getAttribute('aria-disabled'),
    ).toBe('true')

    await act(async () => {
      providerChip('全部').click()
    })
    expect(rowByAccountId('cred-1').getAttribute('draggable')).toBe('true')
    expect(
      rowByAccountId('cred-1')
        .querySelector<HTMLButtonElement>('[data-move="down"]')
        ?.getAttribute('aria-disabled'),
    ).toBe('false')

    const select = container.querySelector('select[aria-label="排序"]') as HTMLSelectElement
    await act(async () => {
      select.value = 'usage'
      select.dispatchEvent(new Event('change', { bubbles: true }))
    })
    expect(rowByAccountId('cred-1').hasAttribute('draggable')).toBe(false)
    expect(
      rowByAccountId('cred-1')
        .querySelector<HTMLButtonElement>('[data-move="down"]')
        ?.getAttribute('aria-disabled'),
    ).toBe('true')

    await act(async () => {
      select.value = 'default'
      select.dispatchEvent(new Event('change', { bubbles: true }))
    })
    expect(rowByAccountId('cred-1').getAttribute('draggable')).toBe('true')

    const search = container.querySelector('input[aria-label="搜索凭证"]') as HTMLInputElement
    await act(async () => {
      const setter = Object.getOwnPropertyDescriptor(
        window.HTMLInputElement.prototype,
        'value',
      )?.set
      setter?.call(search, 'glm')
      search.dispatchEvent(new Event('input', { bubbles: true }))
    })
    expect(rowByAccountId('cred-1').hasAttribute('draggable')).toBe(false)
  })

  it('supports keyboard reorder on rows via Alt+ArrowUp/ArrowDown', async () => {
    stubPointerFine(true)
    const reorderSpy = vi.spyOn(api, 'reorderCredentials').mockResolvedValue([])
    await renderDashboard()

    const target = rowMainByAccountId('cred-2')
    await act(async () => {
      target.dispatchEvent(
        new KeyboardEvent('keydown', { key: 'ArrowUp', altKey: true, bubbles: true }),
      )
      await Promise.resolve()
      await Promise.resolve()
    })
    expect(reorderSpy).toHaveBeenCalledWith(['cred-2', 'cred-1'])
    expect(rowOrder()).toEqual(['cred-2', 'cred-1'])
  })

  it('does not bind draggable on coarse pointers', async () => {
    stubPointerFine(false)
    const reorderSpy = vi.spyOn(api, 'reorderCredentials').mockResolvedValue([])
    await renderDashboard()

    const row = rowByAccountId('cred-1')
    expect(row.hasAttribute('draggable')).toBe(false)
    expect(row.className).not.toContain('is-draggable')
    await act(async () => {
      row.dispatchEvent(new Event('dragstart', { bubbles: true, cancelable: true }))
    })
    expect(row.getAttribute('data-dragging')).toBeNull()
    expect(reorderSpy).not.toHaveBeenCalled()

    const down = row.querySelector<HTMLButtonElement>('[data-move="down"]')!
    expect(down).not.toBeNull()
    expect(down.tagName).toBe('BUTTON')
    expect(down.getAttribute('aria-disabled')).toBe('false')
    expect(down.disabled).toBe(false)
    expect(down.getAttribute('aria-label')).toBe('下移 GLM 主号')
    await act(async () => {
      down.click()
      await Promise.resolve()
      await Promise.resolve()
      await Promise.resolve()
    })
    expect(reorderSpy).toHaveBeenCalledWith(['cred-2', 'cred-1'])
    expect(rowOrder()).toEqual(['cred-2', 'cred-1'])
  })

  it('keeps focus on the still-enabled counterpart when a row reaches a boundary', async () => {
    stubPointerFine(false)
    const reorderSpy = vi.spyOn(api, 'reorderCredentials').mockResolvedValue([])
    await renderDashboard()

    const up = rowByAccountId('cred-2').querySelector<HTMLButtonElement>('[data-move="up"]')!
    up.focus()
    expect(document.activeElement).toBe(up)
    await act(async () => {
      up.click()
      await Promise.resolve()
      await Promise.resolve()
      await Promise.resolve()
    })
    expect(reorderSpy).toHaveBeenLastCalledWith(['cred-2', 'cred-1'])
    expect(rowOrder()).toEqual(['cred-2', 'cred-1'])

    const movedDown = rowByAccountId('cred-2').querySelector<HTMLButtonElement>(
      '[data-move="down"]',
    )!
    expect(movedDown.getAttribute('aria-disabled')).toBe('false')
    expect(document.activeElement).toBe(movedDown)
    expect(document.activeElement).not.toBe(document.body)
    expect(container.querySelector('.ledger-panel')?.contains(document.activeElement)).toBe(
      true,
    )

    await act(async () => {
      movedDown.click()
      await Promise.resolve()
      await Promise.resolve()
      await Promise.resolve()
    })
    expect(reorderSpy).toHaveBeenLastCalledWith(['cred-1', 'cred-2'])
    expect(rowOrder()).toEqual(['cred-1', 'cred-2'])
    const movedUp = rowByAccountId('cred-2').querySelector<HTMLButtonElement>(
      '[data-move="up"]',
    )!
    expect(movedUp.getAttribute('aria-disabled')).toBe('false')
    expect(document.activeElement).toBe(movedUp)
  })

  it('keeps row click selection working when drag is enabled', async () => {
    stubPointerFine(true)
    await renderDashboard()

    const target = rowMainByAccountId('cred-2')
    await act(async () => {
      target.dispatchEvent(new MouseEvent('click', { bubbles: true, detail: 0 }))
    })
    expect(rowMainByAccountId('cred-2').getAttribute('aria-pressed')).toBe('true')
    expect(rowMainByAccountId('cred-1').getAttribute('aria-pressed')).toBe('false')
  })
})
