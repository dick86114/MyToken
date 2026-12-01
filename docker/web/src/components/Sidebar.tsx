import { useAuth } from '../auth/AuthProvider'
import { useSummary } from '../data/SummaryProvider'
import { useHashRoute, navigateTo, type Route } from '../hooks/useHashRoute'
import { useTheme } from '../theme/ThemeProvider'
import { normalizeRatioPercent } from '../utils/format'
import { formatClock } from '../utils/time'
import { Icon, type IconName } from './Icons'
import { StatusDot } from './StatusDot'

interface NavItem {
  label: string
  icon: IconName
  route?: Route
  phase?: string
}

const NAV_ITEMS: NavItem[] = [
  { label: '总览', icon: 'dashboard', route: 'dashboard' },
  { label: '凭证', icon: 'key', route: 'credentials' },
  { label: '趋势', icon: 'trends', route: 'trends' },
  { label: 'MCP & API', icon: 'mcp', route: 'mcp' },
  { label: '告警', icon: 'alerts', route: 'alerts' },
  { label: '嵌入分享', icon: 'embed', route: 'embed' },
  { label: '迁移', icon: 'migration', route: 'migration' },
  { label: '设置', icon: 'settings', route: 'settings' },
]

function streamLabel(mock: boolean, status: string): string {
  if (mock) return '演示数据'
  if (status === 'open') return '实时连接'
  if (status === 'connecting' || status === 'reconnecting') return '连接中'
  return '未连接'
}

export function Sidebar() {
  const { palette, mode } = useTheme()
  const { summary, streamStatus, nextRefreshSeconds } = useSummary()
  const { mock } = useAuth()
  const route = useHashRoute()
  const cacheHit = normalizeRatioPercent(summary?.kpis.cacheHitRate)
  const dotColor = mock
    ? palette.accent
    : streamStatus === 'open'
      ? mode === 'dark'
        ? '#45B48B'
        : '#2F9E78'
      : streamStatus === 'offline'
        ? '#E15B5B'
        : '#D9932E'

  return (
    <aside
      className="flex w-[180px] shrink-0 flex-col justify-between gap-4 border-r border-line p-3"
      style={{ background: palette.sidebar }}
    >
      <div className="space-y-4">
        <div className="flex items-center gap-2 px-1.5 pt-0.5">
          <span
            className="flex h-7 w-7 items-center justify-center rounded-lg text-xs font-bold"
            style={{ background: palette.badgeBg, color: palette.badgeFg }}
          >
            MT
          </span>
          <span className="text-sm font-bold leading-tight" style={{ color: palette.ink }}>
            MyToken
          </span>
        </div>

        <nav className="space-y-1" aria-label="主导航">
          {NAV_ITEMS.map((item) => {
            const active = item.route !== undefined && item.route === route
            const disabled = item.route === undefined
            return (
              <button
                key={item.label}
                type="button"
                disabled={disabled}
                title={item.phase ? `${item.phase} 提供` : undefined}
                onClick={() => item.route && navigateTo(item.route)}
                aria-current={active ? 'page' : undefined}
                className={`flex w-full items-center gap-2 rounded-xl px-2.5 py-2 text-left text-xs font-medium transition-colors ${
                  disabled ? 'cursor-not-allowed opacity-40' : ''
                }`}
                style={{
                  background: active ? palette.accent : 'transparent',
                  color: active ? '#FFFFFF' : palette.ink,
                }}
              >
                <Icon name={item.icon} size={15} />
                <span className="truncate">{item.label}</span>
              </button>
            )
          })}
        </nav>
      </div>

      <div
        className="space-y-1.5 rounded-xl border border-line p-2.5 text-xs"
        style={{ background: palette.tile, color: palette.ink }}
      >
        <div className="flex items-center gap-1.5 font-semibold">
          <StatusDot color={dotColor} pulse={!mock && streamStatus === 'open'} />
          <span>{streamLabel(mock, streamStatus)}</span>
        </div>
        <div className="space-y-1 opacity-85">
          <div className="flex justify-between gap-2">
            <span>缓存命中</span>
            <span className="font-mono font-semibold tabular-nums">
              {cacheHit === null ? '—' : `${cacheHit.toFixed(1)}%`}
            </span>
          </div>
          <div className="flex justify-between gap-2">
            <span>下次同步</span>
            <span className="font-mono font-semibold tabular-nums">
              {formatClock(nextRefreshSeconds)}
            </span>
          </div>
        </div>
      </div>
    </aside>
  )
}
