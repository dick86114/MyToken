import { useEffect, useState } from 'react'
import { useAuth } from '../auth/AuthProvider'
import { BrandLogo, AppVersionBadge, UpdateNotice } from '../components/BrandLogo'
import { Icon } from '../components/Icons'
import { MobileNav } from '../components/MobileNav'
import { navItemForRoute, Sidebar, streamLabel } from '../components/Sidebar'
import { StatusDot } from '../components/StatusDot'
import { TabletTopNav } from '../components/TabletTopNav'
import { useSummary } from '../data/SummaryProvider'
import type { Route } from '../hooks/useHashRoute'
import { useVersionCheck } from '../hooks/useVersionCheck'
import { useViewportProfile } from '../hooks/useViewportProfile'
import { AlertsPage } from '../pages/alerts/AlertsPage'
import { CredentialsPage } from '../pages/credentials/CredentialsPage'
import { DashboardPage } from '../pages/DashboardPage'
import { EmbedPage } from '../pages/embed/EmbedPage'
import { GuidePage } from '../pages/GuidePage'
import { McpPage } from '../pages/mcp/McpPage'
import { MigrationPage } from '../pages/MigrationPage'
import { SettingsPage } from '../pages/SettingsPage'
import { SupportPage } from '../pages/SupportPage'
import { TrendsPage } from '../pages/TrendsPage'
import { useTheme } from '../theme/ThemeProvider'

export function AppShell({ route }: { route: Route }) {
  const { palette, mode, setAppearance } = useTheme()
  const { summary, streamStatus } = useSummary()
  const { mock, version: authVersion = null } = useAuth()
  const appVersion = summary?.version ?? authVersion
  const versionCheck = useVersionCheck()
  const latestVersion = versionCheck?.updateAvailable ? versionCheck.latest : null
  const profile = useViewportProfile()
  const [desktopRailCollapsed, setDesktopRailCollapsed] = useState(false)
  const [compactRailExpanded, setCompactRailExpanded] = useState(false)
  const [scrolled, setScrolled] = useState(false)

  useEffect(() => {
    setScrolled(false)
  }, [route, profile])

  useEffect(() => {
    setCompactRailExpanded(false)
  }, [profile])

  const showSidebar = profile === '16:9' || profile === '4:3' || profile === '1:1'
  const sidebarCollapsed =
    profile === '16:9' ? desktopRailCollapsed : !compactRailExpanded
  const toggleSidebar = () => {
    if (profile === '16:9') setDesktopRailCollapsed((value) => !value)
    else setCompactRailExpanded((value) => !value)
  }

  const currentNav = navItemForRoute(route)
  const dotColor = mock
    ? palette.accent
    : streamStatus === 'open'
      ? mode === 'dark'
        ? '#45B48B'
        : '#2A9D74'
      : streamStatus === 'offline'
        ? '#D94B4B'
        : '#C9831B'

  return (
    <div
      data-viewport-profile={profile}
      className={`app-shell app-canvas flex h-[100dvh] min-h-0 flex-col overflow-hidden ${
        scrolled ? 'is-scrolled' : ''
      }`}
      style={{
        color: palette.ink,
      }}
    >
      {profile === '3:4' ? <TabletTopNav /> : null}

      {profile === '9:16' ? (
        <header className="mobile-topbar relative z-30 flex h-[54px] shrink-0 items-center justify-between gap-2 border-b border-line px-3.5">
          <div className="flex min-w-0 items-center gap-2">
            <BrandLogo size={28} />
            <div className="flex min-w-0 flex-col items-start justify-center gap-0.5">
              <span
                className="truncate text-[14px] font-bold leading-none tracking-[-0.02em]"
                style={{ color: palette.ink }}
              >
                {currentNav.label}
              </span>
              <div className="flex min-w-0 items-center gap-1.5">
                <AppVersionBadge version={appVersion} />
                <UpdateNotice latest={latestVersion} />
              </div>
            </div>
          </div>
          <div className="flex shrink-0 items-center gap-2">
            <span
              className="inline-flex h-7 items-center gap-1.5 rounded-full border border-line px-2 text-xs font-medium"
              style={{ background: palette.card, color: palette.sub }}
            >
              <StatusDot color={dotColor} size={7} pulse={!mock && streamStatus === 'open'} />
              <span>{streamLabel(mock, streamStatus)}</span>
            </span>
            <button
              type="button"
              onClick={() => setAppearance(mode === 'dark' ? 'light' : 'dark')}
              aria-label={mode === 'dark' ? '切换为浅色' : '切换为深色'}
              className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-line"
              style={{ background: palette.card, color: palette.ink }}
            >
              <Icon name={mode === 'dark' ? 'sun' : 'moon'} size={15} />
            </button>
          </div>
        </header>
      ) : null}

      <div className="flex min-h-0 flex-1 overflow-hidden">
        {showSidebar ? (
          <Sidebar collapsed={sidebarCollapsed} onToggleCollapse={toggleSidebar} />
        ) : null}
        <main
          className="flex min-h-0 min-w-0 flex-1 flex-col overflow-hidden"
          onScrollCapture={(event) => {
            const target = event.target
            if (target instanceof HTMLElement) {
              setScrolled(target.scrollTop > 8)
            }
          }}
        >
          <div className="min-h-0 flex-1 overflow-hidden">
            {route === 'credentials' ? (
              <CredentialsPage />
            ) : route === 'trends' ? (
              <TrendsPage />
            ) : route === 'guide' ? (
              <GuidePage />
            ) : route === 'mcp' ? (
              <McpPage />
            ) : route === 'alerts' ? (
              <AlertsPage />
            ) : route === 'embed' ? (
              <EmbedPage />
            ) : route === 'migration' ? (
              <MigrationPage />
            ) : route === 'settings' ? (
              <SettingsPage />
            ) : route === 'support' ? (
              <SupportPage />
            ) : (
              <DashboardPage />
            )}
          </div>
        </main>
      </div>

      {profile === '9:16' ? <MobileNav /> : null}
    </div>
  )
}
