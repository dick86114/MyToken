// @vitest-environment jsdom
import { act, useState } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ThemeProvider } from '../theme/ThemeProvider'
import { ALL_NAV_ITEMS, NAV_GROUPS, Sidebar, navItemForRoute } from './Sidebar'

vi.mock('../auth/AuthProvider', () => ({
  useAuth: () => ({ mock: false, version: '0.0.5' }),
}))

vi.mock('../data/SummaryProvider', () => ({
  useSummary: () => ({
    summary: {
      version: '0.0.5',
      kpis: { activeAlerts: 0, syncSuccessRate24h: 0.958, syncTotal24h: 24, syncFailed24h: 1 },
      accounts: [],
    },
    streamStatus: 'open',
    nextRefreshSeconds: 60,
  }),
}))

vi.mock('../hooks/useHashRoute', () => ({
  useHashRoute: () => 'dashboard',
  navigateTo: () => undefined,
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

function SidebarHarness() {
  const [collapsed, setCollapsed] = useState(false)
  return (
    <ThemeProvider>
      <Sidebar collapsed={collapsed} onToggleCollapse={() => setCollapsed((v) => !v)} />
    </ThemeProvider>
  )
}

describe('Sidebar right-edge collapse toggle', () => {
  it('positions toggle on the right divider edge and switches expanded/collapsed states cleanly', async () => {
    await act(async () => {
      root.render(<SidebarHarness />)
    })

    const aside = container.querySelector('aside[aria-label="桌面侧边栏"]')
    const toggle = aside?.querySelector(
      'button[data-testid="sidebar-collapse-toggle"]',
    ) as HTMLButtonElement | null
    expect(toggle).not.toBeNull()
    expect(toggle?.className).toContain('-right-3')
    expect(toggle?.getAttribute('aria-label')).toBe('收起侧边栏')
    expect(toggle?.getAttribute('aria-expanded')).toBe('true')
    expect(aside?.getAttribute('data-collapsed')).toBe('false')
    expect(aside?.querySelector('[data-testid="app-version-badge"]')?.textContent).toBe('v0.0.5')
    expect(aside?.textContent).toContain('24h 同步 · 成功率')
    expect(aside?.textContent).toContain('95.8%')
    expect(aside?.textContent).not.toContain('缓存命中')

    await act(async () => {
      toggle?.click()
    })

    expect(aside?.getAttribute('data-collapsed')).toBe('true')
    expect(toggle?.getAttribute('aria-label')).toBe('展开侧边栏')
    expect(toggle?.getAttribute('aria-expanded')).toBe('false')
    expect(aside?.querySelector('[data-testid="app-version-badge"]')?.textContent).toBe('v0.0.5')
  })
})

describe('Sidebar navigation groups', () => {
  it('adds 选型指南 to the monitor group with the guide route', () => {
    const monitor = NAV_GROUPS.find((group) => group.id === 'monitor')
    expect(monitor?.label).toBe('监控与洞察')
    const guide = monitor?.items.find((item) => item.route === 'guide')
    expect(guide).toMatchObject({
      label: '选型指南',
      shortLabel: '选型',
      icon: 'compass',
      route: 'guide',
      description: '平台优缺点与模型选型建议',
    })
    expect(ALL_NAV_ITEMS.some((item) => item.route === 'guide')).toBe(true)
    expect(navItemForRoute('guide').label).toBe('选型指南')
  })

  it('renders the 选型指南 entry', async () => {
    await act(async () => {
      root.render(<SidebarHarness />)
    })
    const aside = container.querySelector('aside[aria-label="桌面侧边栏"]')
    expect(aside?.textContent).toContain('选型指南')
    expect(aside?.textContent).toContain('监控与洞察')
  })

  it('adds 支持 as the last desktop navigation entry after 系统设置', async () => {
    const system = NAV_GROUPS.find((group) => group.id === 'system')
    expect(system?.items.map((item) => item.route)).toEqual([
      'alerts',
      'migration',
      'settings',
      'support',
    ])
    const support = ALL_NAV_ITEMS[ALL_NAV_ITEMS.length - 1]
    expect(support).toMatchObject({
      label: '支持',
      shortLabel: '支持',
      icon: 'heart',
      route: 'support',
    })
    expect(support.description).toBe('')
    expect(navItemForRoute('support').label).toBe('支持')

    await act(async () => {
      root.render(<SidebarHarness />)
    })
    const aside = container.querySelector('aside[aria-label="桌面侧边栏"]')
    const entries = Array.from(aside?.querySelectorAll('nav button') ?? [])
    expect(entries[entries.length - 1]?.textContent?.trim()).toBe('支持')
    expect(entries[entries.length - 2]?.textContent?.trim()).toBe('系统设置')
  })
})
