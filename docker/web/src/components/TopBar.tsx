import { useOptionalAuth } from '../auth/AuthProvider'
import { useSummary } from '../data/SummaryProvider'
import type { ViewportProfile } from '../hooks/useViewportProfile'
import { useTheme } from '../theme/ThemeProvider'
import { Icon } from './Icons'
import { SessionMenu } from './SessionMenu'

export interface TopBarProps {
  title: string
  profile?: ViewportProfile
}

export function TopBar({ title, profile = '16:9' }: TopBarProps) {
  const { palette } = useTheme()
  const auth = useOptionalAuth()
  const { refresh, refreshing, cooldownSeconds, refreshNotice } = useSummary()
  const cooling = cooldownSeconds !== null && cooldownSeconds > 0
  const disabled = refreshing || cooling
  const isMobile = profile === '9:16'

  if (isMobile) {
    return (
      <header className="sticky-topbar space-y-2 border-b border-line px-3.5 py-2.5">
        <div className="flex items-center justify-end gap-2">
          <button
            type="button"
            onClick={() => void refresh()}
            disabled={disabled}
            aria-label={refreshing ? '刷新中' : cooling ? `${cooldownSeconds}秒冷却` : '刷新'}
            className="inline-flex h-8 shrink-0 items-center gap-1 rounded-xl px-2.5 text-xs font-semibold tabular-nums transition-opacity disabled:opacity-50"
            style={{ background: palette.accent, color: palette.accentFg }}
          >
            <Icon name="refresh" size={14} className={refreshing ? 'animate-spin' : undefined} />
            {cooling ? `${cooldownSeconds}s` : refreshing ? '刷新中' : '刷新'}
          </button>
        </div>
        <div className="flex flex-wrap items-center gap-1.5">
          <SessionMenu
            user={auth?.user}
            workspace={auth?.workspace}
            workspaces={auth?.workspaces}
            onSwitchWorkspace={auth?.switchWorkspace}
            onLogout={auth?.logout}
          />
          {refreshNotice ? (
            <span className="text-xs" style={{ color: 'var(--mt-crit-text)' }}>
              {refreshNotice}
            </span>
          ) : null}
        </div>
      </header>
    )
  }

  return (
    <header className="sticky-topbar border-b border-line px-6 py-3.5">
      <div className="center-inner">
        <div className="flex flex-wrap items-center justify-between gap-2.5">
          <h1 className="type-title" style={{ color: palette.ink }}>
            {title}
          </h1>
          <div className="flex flex-wrap items-center justify-end gap-2">
            <SessionMenu
              user={auth?.user}
              workspace={auth?.workspace}
              workspaces={auth?.workspaces}
              onSwitchWorkspace={auth?.switchWorkspace}
              onLogout={auth?.logout}
            />
            <button
              type="button"
              onClick={() => void refresh()}
              disabled={disabled}
              className="inline-flex h-8 shrink-0 items-center gap-1.5 rounded-xl px-3 text-xs font-semibold tabular-nums transition-opacity disabled:opacity-50"
              style={{ background: palette.accent, color: palette.accentFg }}
            >
              <Icon name="refresh" size={14} className={refreshing ? 'animate-spin' : undefined} />
              <span>{refreshing ? '刷新中' : cooling ? `${cooldownSeconds}s` : '刷新'}</span>
            </button>
            {refreshNotice ? (
              <span className="text-xs" style={{ color: 'var(--mt-crit-text)' }}>
                {refreshNotice}
              </span>
            ) : null}
          </div>
        </div>
      </div>
    </header>
  )
}
