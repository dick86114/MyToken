import { createElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { paletteFor } from '../theme/palettes'
import { AppVersionBadge, UpdateNotice, formatAppVersion } from './BrandLogo'
import { Sidebar } from './Sidebar'
import { TabletTopNav } from './TabletTopNav'
import { AppShell } from '../layout/AppShell'

let mockedSummaryVersion: string | undefined = '0.0.4'
let mockedAuthVersion: string | null = '0.0.4'
let mockedViewport: '16:9' | '4:3' | '1:1' | '3:4' | '9:16' = '16:9'

vi.mock('../auth/AuthProvider', () => ({
  useAuth: () => ({ mock: false, version: mockedAuthVersion }),
}))

vi.mock('../data/SummaryProvider', () => ({
  useSummary: () => ({
    summary: mockedSummaryVersion
      ? {
          version: mockedSummaryVersion,
          kpis: { activeAlerts: 0, syncSuccessRate24h: 1, syncTotal24h: 10, syncFailed24h: 0 },
          accounts: [],
        }
      : {
          kpis: { activeAlerts: 0, syncSuccessRate24h: 1, syncTotal24h: 10, syncFailed24h: 0 },
          accounts: [],
        },
    streamStatus: 'open',
    nextRefreshSeconds: 60,
  }),
}))

vi.mock('../theme/ThemeProvider', () => ({
  useTheme: () => ({
    palette: paletteFor('default', 'light'),
    mode: 'light',
    setAppearance: () => undefined,
  }),
}))

vi.mock('../hooks/useHashRoute', () => ({
  useHashRoute: () => 'dashboard',
  navigateTo: () => undefined,
}))

vi.mock('../hooks/useViewportProfile', () => ({
  useViewportProfile: () => mockedViewport,
}))

vi.mock('../pages/DashboardPage', () => ({
  DashboardPage: () => createElement('div', null, 'Dashboard'),
}))

describe('app version formatting & bottom-right BrandLogo version badge', () => {
  beforeEach(() => {
    mockedSummaryVersion = '0.0.4'
    mockedAuthVersion = '0.0.4'
    mockedViewport = '16:9'
  })

  it('formats numeric, prefixed, prerelease and dev version strings cleanly', () => {
    expect(formatAppVersion('0.0.4')).toBe('v0.0.4')
    expect(formatAppVersion('v0.0.4')).toBe('v0.0.4')
    expect(formatAppVersion('V1.2.3-beta.1')).toBe('v1.2.3-beta.1')
    expect(formatAppVersion('dev')).toBe('dev')
    expect(formatAppVersion(' DEV ')).toBe('dev')
    expect(formatAppVersion('')).toBeNull()
    expect(formatAppVersion(null)).toBeNull()
    expect(formatAppVersion(undefined)).toBeNull()
  })

  it('renders restrained 12px+ tabular-nums version pill and omits when empty', () => {
    const html = renderToStaticMarkup(createElement(AppVersionBadge, { version: '0.0.4' }))
    expect(html).toContain('data-testid="app-version-badge"')
    expect(html).toContain('v0.0.4')
    expect(html).toContain('tabular-nums')
    expect(html).toContain('text-xs')

    expect(renderToStaticMarkup(createElement(AppVersionBadge, { version: '' }))).toBe('')
  })

  it('renders a restrained update notice without an upgrade button', () => {
    const html = renderToStaticMarkup(createElement(UpdateNotice, { latest: '0.0.7' }))
    expect(html).toContain('data-testid="update-notice"')
    expect(html).toContain('有新版本 v0.0.7')
    expect(html).toContain('text-xs')
    expect(html).not.toContain('<button')
    expect(html).not.toContain('升级')

    expect(renderToStaticMarkup(createElement(UpdateNotice, { latest: null }))).toBe('')

    const compact = renderToStaticMarkup(
      createElement(UpdateNotice, { latest: 'v0.0.7', compact: true }),
    )
    expect(compact).toContain('aria-label="有新版本 v0.0.7"')
    expect(compact).toContain('rounded-full')
  })

  it('renders the version badge across expanded sidebar, collapsed 64px rail, 3:4 tablet, and 9:16 mobile header', () => {
    const expanded = renderToStaticMarkup(createElement(Sidebar, { collapsed: false }))
    expect(expanded).toContain('data-testid="app-version-badge"')
    expect(expanded).toContain('v0.0.4')
    expect(expanded).not.toContain('vv0.0.4')

    const collapsed = renderToStaticMarkup(createElement(Sidebar, { collapsed: true }))
    expect(collapsed).toContain('data-testid="app-version-badge"')
    expect(collapsed).toContain('max-w-[48px]')
    expect(collapsed).toContain('v0.0.4')

    const tablet = renderToStaticMarkup(createElement(TabletTopNav))
    expect(tablet).toContain('data-testid="app-version-badge"')
    expect(tablet).toContain('v0.0.4')

    mockedViewport = '9:16'
    mockedSummaryVersion = undefined
    mockedAuthVersion = 'v0.0.4'
    const mobile = renderToStaticMarkup(createElement(AppShell, { route: 'dashboard' }))
    expect(mobile).toContain('data-testid="app-version-badge"')
    expect(mobile).toContain('v0.0.4')
    expect(mobile).not.toContain('vv0.0.4')
  })
})
