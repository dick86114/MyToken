import { useAuth } from '../auth/AuthProvider'
import { useSummary } from '../data/SummaryProvider'
import { navigateTo, useHashRoute, type Route } from '../hooks/useHashRoute'
import { useTheme } from '../theme/ThemeProvider'
import { useVersionCheck } from '../hooks/useVersionCheck'
import { formatSyncSuccessRate, syncSuccessTone } from '../utils/format'
import { formatClock } from '../utils/time'
import { BrandLogo, AppVersionBadge, UpdateNotice } from './BrandLogo'
import { Icon, type IconName } from './Icons'
import { SessionMenu } from './SessionMenu'
import { StatusDot } from './StatusDot'

export interface NavItem {
  label: string
  shortLabel: string
  icon: IconName
  route: Route
  description: string
}

export interface NavGroup {
  id: string
  label: string
  items: NavItem[]
}

export const NAV_GROUPS: NavGroup[] = [
  {
    id: 'monitor',
    label: '监控与洞察',
    items: [
      { label: '概览', shortLabel: '概览', icon: 'dashboard', route: 'dashboard', description: '实时配额与健康态势' },
      { label: '历史趋势', shortLabel: '趋势', icon: 'trends', route: 'trends', description: '多周期用量与消耗趋势' },
      { label: '选型指南', shortLabel: '选型', icon: 'compass', route: 'guide', description: '平台优缺点与模型选型建议' },
    ],
  },
  {
    id: 'access',
    label: '凭证与接入',
    items: [
      { label: '凭证管理', shortLabel: '凭证', icon: 'credentials', route: 'credentials', description: '新增、测连、排序与启停' },
      { label: 'MCP & API', shortLabel: 'MCP', icon: 'mcp', route: 'mcp', description: 'Token 作用域、配置与在线调试' },
      { label: '嵌入与分享', shortLabel: '嵌入', icon: 'embed', route: 'embed', description: '公开嵌入策略、分享链接与徽章' },
    ],
  },
  {
    id: 'system',
    label: '自动化与系统',
    items: [
      { label: '告警中心', shortLabel: '告警', icon: 'alerts', route: 'alerts', description: '通知渠道、触发规则与投递记录' },
      { label: '备份与迁移', shortLabel: '迁移', icon: 'migration', route: 'migration', description: 'Mac 局域网拉取与 JSON 备份' },
      { label: '系统设置', shortLabel: '设置', icon: 'settings', route: 'settings', description: '主题外观、改密与诊断导出' },
      { label: '支持', shortLabel: '支持', icon: 'heart', route: 'support', description: '' },
    ],
  },
]

export const ALL_NAV_ITEMS: NavItem[] = NAV_GROUPS.flatMap((group) => group.items)

export function navItemForRoute(route: Route): NavItem {
  return ALL_NAV_ITEMS.find((item) => item.route === route) ?? ALL_NAV_ITEMS[0]
}

export function streamLabel(mock: boolean, status: string): string {
  if (mock) return '演示数据'
  if (status === 'open') return '实时连接'
  if (status === 'connecting' || status === 'reconnecting') return '连接中'
  return '未连接'
}

export function Sidebar({
  collapsed = false,
  onToggleCollapse,
}: {
  collapsed?: boolean
  onToggleCollapse?: () => void
}) {
  const { palette, mode } = useTheme()
  const { summary, streamStatus, nextRefreshSeconds } = useSummary()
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
  const syncRateLabel = formatSyncSuccessRate(
    summary?.kpis.syncSuccessRate24h,
    summary?.kpis.syncTotal24h,
  )
  const syncTone = syncSuccessTone(summary?.kpis.syncSuccessRate24h, summary?.kpis.syncTotal24h)
  const syncRateColor =
    syncTone === 'warning'
      ? 'var(--mt-warn)'
      : syncTone === 'critical'
        ? 'var(--mt-crit)'
        : palette.ink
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
    <aside
      aria-label="桌面侧边栏"
      data-collapsed={collapsed ? 'true' : 'false'}
      className={`surface-sidebar relative z-20 flex shrink-0 flex-col justify-between gap-3 border-r border-line transition-[width,padding] duration-300 ${
        collapsed ? 'w-[64px] px-2 py-3.5' : 'w-[228px] px-2.5 py-3.5'
      }`}
      style={{ background: palette.sidebar }}
    >
      {onToggleCollapse ? (
        <button
          type="button"
          onClick={onToggleCollapse}
          data-testid="sidebar-collapse-toggle"
          aria-label={collapsed ? '展开侧边栏' : '收起侧边栏'}
          title={collapsed ? '展开侧边栏' : '收起侧边栏'}
          aria-expanded={!collapsed}
          className={`absolute -right-3 z-30 inline-flex h-6 w-6 items-center justify-center rounded-full border border-line bg-card transition-colors hover:border-[var(--mt-border-strong)] hover:bg-tile ${
            collapsed ? 'top-[16px]' : 'top-[18px]'
          }`}
          style={{ color: palette.sub }}
        >
          <Icon name={collapsed ? 'chevronRight' : 'chevronLeft'} size={14} />
        </button>
      ) : null}

      <div className="flex min-h-0 flex-1 flex-col gap-3">
        <div
          className={`flex items-center ${
            collapsed ? 'justify-center px-0 pb-1' : 'gap-2.5 px-1.5 pb-1'
          }`}
        >
          {collapsed ? (
            <div className="flex w-full min-w-0 flex-col items-center gap-1">
              <BrandLogo size={28} />
              <AppVersionBadge version={appVersion} compact />
              <UpdateNotice latest={latestVersion} compact />
            </div>
          ) : (
            <div className="flex min-w-0 items-center gap-2.5">
              <BrandLogo size={32} />
              <div className="flex min-w-0 flex-col items-start justify-center gap-0.5">
                <span
                  className="truncate text-[15px] font-bold leading-[1.08] tracking-[-0.02em]"
                  style={{ color: palette.ink }}
                >
                  MyToken
                </span>
                <AppVersionBadge version={appVersion} />
                <UpdateNotice latest={latestVersion} />
              </div>
            </div>
          )}
        </div>

        <nav className="min-h-0 flex-1 space-y-3.5 overflow-y-auto pr-0.5" aria-label="主导航">
          {NAV_GROUPS.map((group) => (
            <div key={group.id} className="space-y-1">
              {collapsed ? null : (
                <div className="type-eyebrow truncate px-2.5 pb-0.5">{group.label}</div>
              )}
              <div className="space-y-0.5">
                {group.items.map((item) => {
                  const active = item.route === route
                  const showAlertBadge = item.route === 'alerts' && alertCount > 0
                  return (
                    <button
                      key={item.route}
                      type="button"
                      title={collapsed ? item.label : undefined}
                      onClick={() => navigateTo(item.route)}
                      aria-current={active ? 'page' : undefined}
                      className={`relative flex items-center rounded-[10px] text-[13px] transition-colors ${
                        collapsed
                          ? 'mx-auto h-10 w-11 justify-center px-0'
                          : 'h-9 w-full gap-2.5 px-2.5 text-left'
                      }`}
                      style={{
                        background: active ? palette.accentSoft : 'transparent',
                        color: active ? palette.accent : palette.sub,
                        fontWeight: active ? 600 : 500,
                      }}
                    >
                      <Icon name={item.icon} size={18} active={active} />
                      {collapsed ? null : <span className="min-w-0 flex-1 truncate">{item.label}</span>}
                      {showAlertBadge && !collapsed ? (
                        <span
                          className="inline-flex h-5 min-w-[20px] items-center justify-center rounded-full px-1.5 font-mono text-xs font-semibold tabular-nums"
                          style={{
                            background: 'var(--mt-warn-soft)',
                            color: 'var(--mt-warn)',
                          }}
                        >
                          {alertCount}
                        </span>
                      ) : null}
                      {showAlertBadge && collapsed ? (
                        <span
                          aria-hidden="true"
                          className="absolute right-1.5 top-1.5 h-2 w-2 rounded-full"
                          style={{ background: 'var(--mt-warn)' }}
                        />
                      ) : null}
                    </button>
                  )
                })}
              </div>
            </div>
          ))}
        </nav>
      </div>

      {collapsed ? (
        <div className="flex flex-col items-center gap-2">
          <SessionMenu
            compact
            stacked
            user={user}
            workspace={workspace}
            workspaces={workspaces}
            onSwitchWorkspace={switchWorkspace}
            onLogout={logout}
          />
          <div
            className="surface-tile flex flex-col items-center gap-1.5 rounded-xl border border-line py-2 text-xs"
            style={{ background: palette.tile, color: palette.ink }}
            title={`${streamLabel(mock, streamStatus)} · 24h 同步成功率 ${syncRateLabel} · 下次同步 ${formatClock(nextRefreshSeconds)}`}
          >
            <StatusDot color={dotColor} pulse={!mock && streamStatus === 'open'} />
            <span className="font-mono text-xs font-semibold tabular-nums" style={{ color: palette.sub }}>
              {formatClock(nextRefreshSeconds)}
            </span>
          </div>
        </div>
      ) : (
        <div className="space-y-2">
          <SessionMenu
            user={user}
            workspace={workspace}
            workspaces={workspaces}
            onSwitchWorkspace={switchWorkspace}
            onLogout={logout}
          />
          <div
            className="surface-tile space-y-1.5 rounded-xl border border-line px-3 py-2.5 text-xs"
            style={{ background: palette.tile, color: palette.ink }}
          >
            <div className="flex items-center justify-between gap-2 font-semibold">
              <span className="inline-flex items-center gap-1.5">
                <StatusDot color={dotColor} pulse={!mock && streamStatus === 'open'} />
                <span>{streamLabel(mock, streamStatus)}</span>
              </span>
            </div>
            <div className="space-y-1" style={{ color: palette.sub }}>
              <div className="flex justify-between gap-2">
                <span>24h 同步 · 成功率</span>
                <span className="font-mono font-semibold tabular-nums" style={{ color: syncRateColor }}>
                  {syncRateLabel}
                </span>
              </div>
              <div className="flex justify-between gap-2">
                <span>下次同步</span>
                <span className="font-mono font-semibold tabular-nums" style={{ color: palette.ink }}>
                  {formatClock(nextRefreshSeconds)}
                </span>
              </div>
            </div>
          </div>
        </div>
      )}
    </aside>
  )
}
