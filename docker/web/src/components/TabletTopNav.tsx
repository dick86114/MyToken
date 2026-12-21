import { useAuth } from '../auth/AuthProvider'
import { useSummary } from '../data/SummaryProvider'
import { navigateTo, useHashRoute } from '../hooks/useHashRoute'
import { useVersionCheck } from '../hooks/useVersionCheck'
import { useTheme } from '../theme/ThemeProvider'
import { BrandLogo, AppVersionBadge, UpdateNotice } from './BrandLogo'
import { Icon } from './Icons'
import { ALL_NAV_ITEMS, streamLabel } from './Sidebar'
import { SessionMenu } from './SessionMenu'
import { StatusDot } from './StatusDot'

/**
 * Floating translucent top navigation bar dedicated to the 3:4 portrait tablet
 * skeleton so cards use full vertical depth without a side rail or crowded footer.
 */
export function TabletTopNav() {
  const { palette, mode, setAppearance } = useTheme()
  const { summary, streamStatus } = useSummary()
  const {
    mock,
    version: authVersion = null,
    user,
    workspace,
    workspaces,
    switchWorkspace,
    logout,
  } = useAuth()
  const route = useHashRoute()
  const versionCheck = useVersionCheck()

  const alertCount = summary?.kpis.activeAlerts ?? 0
  const appVersion = summary?.version ?? authVersion
  const latestVersion = versionCheck?.updateAvailable ? versionCheck.latest : null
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
    <header className="tablet-topbar z-30 flex shrink-0 items-center justify-between gap-2 border-b border-line px-3 py-2">
      <div className="flex shrink-0 items-center gap-2">
        <BrandLogo size={28} />
        <div className="flex flex-col items-start justify-center gap-0.5">
          <span
            className="text-[13px] font-bold leading-none tracking-[-0.02em]"
            style={{ color: palette.ink }}
          >
            MyToken
          </span>
          <div className="flex items-center gap-1.5">
            <AppVersionBadge version={appVersion} />
            <UpdateNotice latest={latestVersion} />
          </div>
        </div>
      </div>

      <nav
        aria-label="平板顶部导航"
        className="flex min-w-0 flex-1 items-center gap-0.5 overflow-x-auto py-0.5"
        style={{ scrollbarWidth: 'none' }}
      >
        {ALL_NAV_ITEMS.map((item) => {
          const active = item.route === route
          const showBadge = item.route === 'alerts' && alertCount > 0
          return (
            <button
              key={item.route}
              type="button"
              onClick={() => navigateTo(item.route)}
              aria-current={active ? 'page' : undefined}
              className="inline-flex h-8 shrink-0 items-center gap-1 rounded-lg px-1.5 text-xs transition-colors"
              style={{
                background: active ? palette.accentSoft : 'transparent',
                color: active ? palette.accent : palette.sub,
                fontWeight: active ? 600 : 500,
              }}
            >
              <Icon name={item.icon} size={14} active={active} />
              <span>{item.shortLabel}</span>
              {showBadge ? (
                <span
                  className="inline-flex h-4 min-w-[16px] items-center justify-center rounded-full px-1 font-mono text-xs font-semibold tabular-nums"
                  style={{ background: 'var(--mt-warn-soft)', color: 'var(--mt-warn)' }}
                >
                  {alertCount}
                </span>
              ) : null}
            </button>
          )
        })}
      </nav>

      <div className="flex shrink-0 items-center gap-1.5">
        <SessionMenu
          compact
          user={user}
          workspace={workspace}
          workspaces={workspaces}
          onSwitchWorkspace={switchWorkspace}
          onLogout={logout}
        />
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
          title={mode === 'dark' ? '切换为浅色' : '切换为深色'}
          className="inline-flex h-8 w-8 items-center justify-center rounded-lg border border-line"
          style={{ background: palette.card, color: palette.ink }}
        >
          <Icon name={mode === 'dark' ? 'sun' : 'moon'} size={15} />
        </button>
      </div>
    </header>
  )
}
