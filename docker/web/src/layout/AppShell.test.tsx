// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Route } from '../hooks/useHashRoute'
import { AppShell } from './AppShell'

vi.mock('../auth/AuthProvider', () => ({
  useAuth: () => ({ mock: false, version: '1.0.0' }),
}))

vi.mock('../data/SummaryProvider', () => ({
  useSummary: () => ({
    summary: { version: '1.0.0', kpis: {}, accounts: [] },
    streamStatus: 'open',
  }),
}))

vi.mock('../theme/ThemeProvider', () => ({
  useTheme: () => ({
    palette: {
      accent: '#0071e3',
      accentSoft: 'rgba(0,113,227,0.1)',
      accentFg: '#ffffff',
      ink: '#111318',
      sub: '#5a6270',
      muted: '#6e7785',
      card: '#ffffff',
      tile: '#f2f4f7',
    },
    mode: 'light',
    setAppearance: () => undefined,
  }),
}))

vi.mock('../hooks/useVersionCheck', () => ({
  useVersionCheck: () => null,
}))

vi.mock('../hooks/useViewportProfile', () => ({
  useViewportProfile: () => '16:9',
}))

vi.mock('../components/Sidebar', () => ({
  Sidebar: () => <aside data-testid="sidebar-stub" />,
  navItemForRoute: (route: string) => ({ label: `nav-${route}` }),
  streamLabel: () => '实时连接',
}))

vi.mock('../components/MobileNav', () => ({ MobileNav: () => null }))
vi.mock('../components/TabletTopNav', () => ({ TabletTopNav: () => null }))
vi.mock('../components/StatusDot', () => ({ StatusDot: () => <span /> }))
vi.mock('../components/BrandLogo', () => ({
  BrandLogo: () => <span />,
  AppVersionBadge: () => null,
  UpdateNotice: () => null,
}))

vi.mock('../pages/DashboardPage', () => ({
  DashboardPage: () => <div data-testid="page-dashboard" />,
}))
vi.mock('../pages/GuidePage', () => ({
  GuidePage: () => <div data-testid="page-guide" />,
}))
vi.mock('../pages/TrendsPage', () => ({ TrendsPage: () => <div data-testid="page-trends" /> }))
vi.mock('../pages/credentials/CredentialsPage', () => ({
  CredentialsPage: () => <div data-testid="page-credentials" />,
}))
vi.mock('../pages/mcp/McpPage', () => ({ McpPage: () => <div data-testid="page-mcp" /> }))
vi.mock('../pages/alerts/AlertsPage', () => ({ AlertsPage: () => <div data-testid="page-alerts" /> }))
vi.mock('../pages/embed/EmbedPage', () => ({ EmbedPage: () => <div data-testid="page-embed" /> }))
vi.mock('../pages/MigrationPage', () => ({
  MigrationPage: () => <div data-testid="page-migration" />,
}))
vi.mock('../pages/SettingsPage', () => ({
  SettingsPage: () => <div data-testid="page-settings" />,
}))
vi.mock('../pages/SupportPage', () => ({
  SupportPage: () => <div data-testid="page-support" />,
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
})

async function renderRoute(route: Route) {
  await act(async () => {
    root.render(<AppShell route={route} />)
  })
}

describe('AppShell routing', () => {
  it('renders GuidePage for the guide route', async () => {
    await renderRoute('guide')
    expect(container.querySelector('[data-testid="page-guide"]')).not.toBeNull()
    expect(container.querySelector('[data-testid="page-dashboard"]')).toBeNull()
  })

  it('keeps dashboard as the default page', async () => {
    await renderRoute('dashboard')
    expect(container.querySelector('[data-testid="page-dashboard"]')).not.toBeNull()
    expect(container.querySelector('[data-testid="page-guide"]')).toBeNull()
  })

  it('renders SupportPage on its own route without merging into settings', async () => {
    await renderRoute('support')
    expect(container.querySelector('[data-testid="page-support"]')).not.toBeNull()
    expect(container.querySelector('[data-testid="page-settings"]')).toBeNull()
    expect(container.querySelector('[data-testid="page-dashboard"]')).toBeNull()

    await renderRoute('settings')
    expect(container.querySelector('[data-testid="page-settings"]')).not.toBeNull()
    expect(container.querySelector('[data-testid="page-support"]')).toBeNull()
  })
})
