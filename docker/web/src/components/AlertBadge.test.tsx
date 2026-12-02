// @vitest-environment jsdom
import type { ReactElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it, vi } from 'vitest'
import type { SummaryResponse } from '../api/types'
import { ThemeProvider } from '../theme/ThemeProvider'
import { MobileNav } from './MobileNav'
import { Sidebar } from './Sidebar'
import { TabletTopNav } from './TabletTopNav'

let mockSummaryValue: SummaryResponse

vi.mock('../auth/AuthProvider', () => ({
  useAuth: () => ({ mock: false }),
}))

vi.mock('../data/SummaryProvider', () => ({
  useSummary: () => ({
    summary: mockSummaryValue,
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

function render(node: ReactElement): string {
  return renderToStaticMarkup(<ThemeProvider>{node}</ThemeProvider>)
}

function buildSummary(activeAlerts: number): SummaryResponse {
  return {
    kpis: {
      totalAccounts: 2,
      enabledAccounts: 2,
      alertCount: 2, // snapshot warnings/criticals — must NOT trigger Alert Center badge!
      activeAlerts,
      alertHistoryCount: activeAlerts,
      latestAlertId: activeAlerts,
      syncSuccessRate24h: 0.95,
      syncTotal24h: 20,
      syncFailed24h: 1,
    },
    accounts: [
      {
        id: 'a1',
        name: 'GLM',
        providerId: 'glm',
        kind: 'progress',
        healthStatus: 'warning',
        metrics: [],
        enabled: true,
      },
      {
        id: 'a2',
        name: 'DeepSeek',
        providerId: 'deepseek',
        kind: 'balance',
        healthStatus: 'critical',
        metrics: [],
        enabled: true,
      },
    ],
  }
}

describe('Alert Center navigation badge (#6)', () => {
  it('shows zero badge and no indicator dot across Sidebar, TabletTopNav and MobileNav when activeAlerts is 0', () => {
    mockSummaryValue = buildSummary(0)

    const sidebarHtml = render(<Sidebar />)
    const tabletHtml = render(<TabletTopNav />)
    const mobileHtml = render(<MobileNav />)

    expect(sidebarHtml).toContain('告警中心')
    expect(sidebarHtml).not.toContain('var(--mt-warn-soft)')
    expect(tabletHtml).toContain('告警')
    expect(tabletHtml).not.toContain('var(--mt-warn-soft)')
    expect(mobileHtml).toContain('告警')
    expect(mobileHtml).not.toContain('background:var(--mt-warn)')
  })

  it('shows exact activeAlerts count and mobile dot when persisted alert history has active alerts', () => {
    mockSummaryValue = buildSummary(3)

    const sidebarHtml = render(<Sidebar />)
    const tabletHtml = render(<TabletTopNav />)
    const mobileHtml = render(<MobileNav />)

    expect(sidebarHtml).toContain('>3<')
    expect(tabletHtml).toContain('>3<')
    expect(mobileHtml).toContain('var(--mt-warn)')
  })
})
