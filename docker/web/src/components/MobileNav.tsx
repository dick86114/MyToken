import { useState } from 'react'
import { useAuth } from '../auth/AuthProvider'
import { useSummary } from '../data/SummaryProvider'
import { navigateTo, useHashRoute, type Route } from '../hooks/useHashRoute'
import { THEMES, THEME_IDS } from '../theme/palettes'
import { useTheme } from '../theme/ThemeProvider'
import { formatSyncSuccessRate } from '../utils/format'
import { formatClock } from '../utils/time'
import { Icon, type IconName } from './Icons'
import { streamLabel } from './Sidebar'
import { SpringBottomSheet } from './SpringBottomSheet'
import { StatusDot } from './StatusDot'

interface MobileTabItem {
  label: string
  shortLabel: string
  icon: IconName
  route: Route
  description?: string
}

const PRIMARY_TABS: MobileTabItem[] = [
  { label: '概览', shortLabel: '概览', icon: 'dashboard', route: 'dashboard' },
  { label: '历史趋势', shortLabel: '趋势', icon: 'trends', route: 'trends' },
  { label: '凭证管理', shortLabel: '凭证', icon: 'credentials', route: 'credentials' },
  { label: '告警中心', shortLabel: '告警', icon: 'alerts', route: 'alerts' },
]

const MORE_ITEMS: MobileTabItem[] = [
  {
    label: '选型指南',
    shortLabel: '选型',
    icon: 'compass',
    route: 'guide',
    description: '平台优缺点与模型选型建议',
  },
  {
    label: 'MCP & API',
    shortLabel: 'MCP',
    icon: 'mcp',
    route: 'mcp',
    description: 'Token 作用域、配置与在线调试',
  },
  {
    label: '嵌入与分享',
    shortLabel: '嵌入',
    icon: 'embed',
    route: 'embed',
    description: '公开嵌入策略、分享链接与徽章',
  },
  {
    label: '备份与迁移',
    shortLabel: '迁移',
    icon: 'migration',
    route: 'migration',
    description: 'Mac 局域网加密拉取与 JSON 导入导出',
  },
  {
    label: '系统设置',
    shortLabel: '设置',
    icon: 'settings',
    route: 'settings',
    description: '7 套主题、改密与脱敏诊断日志',
  },
  {
    label: '支持',
    shortLabel: '支持',
    icon: 'heart',
    route: 'support',
  },
]

export function MobileNav() {
  const { palette, mode, themeId, setThemeId, setAppearance } = useTheme()
  const { summary, streamStatus, nextRefreshSeconds } = useSummary()
  const { mock } = useAuth()
  const route = useHashRoute()
  const [moreOpen, setMoreOpen] = useState(false)

  const moreActive = MORE_ITEMS.some((item) => item.route === route)
  const alertCount = summary?.kpis.activeAlerts ?? 0
  const syncRateLabel = formatSyncSuccessRate(
    summary?.kpis.syncSuccessRate24h,
    summary?.kpis.syncTotal24h,
  )
  const dotColor = mock
    ? palette.accent
    : streamStatus === 'open'
      ? mode === 'dark'
        ? '#45B48B'
        : '#2A9D74'
      : streamStatus === 'offline'
        ? '#D94B4B'
        : '#C9831B'

  const go = (target: Route) => {
    setMoreOpen(false)
    navigateTo(target)
  }

  return (
    <>
      <SpringBottomSheet open={moreOpen} onClose={() => setMoreOpen(false)} ariaLabel="更多功能与外观">
        <div className="flex items-center justify-between border-b border-line px-4 pb-3 pt-1">
          <div className="min-w-0">
            <div className="text-[15px] font-bold" style={{ color: palette.ink }}>
              更多功能与外观
            </div>
            <div
              className="mt-0.5 flex items-center gap-1.5 font-mono text-xs tabular-nums"
              style={{ color: palette.sub }}
            >
              <StatusDot color={dotColor} size={7} pulse={!mock && streamStatus === 'open'} />
              <span>{streamLabel(mock, streamStatus)}</span>
              <span aria-hidden="true">·</span>
              <span>24h 同步 · 成功率 {syncRateLabel}</span>
              <span aria-hidden="true">·</span>
              <span>{formatClock(nextRefreshSeconds)}</span>
            </div>
          </div>
          <button
            type="button"
            aria-label="关闭"
            onClick={() => setMoreOpen(false)}
            className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-line"
            style={{ background: palette.card, color: palette.ink }}
          >
            <Icon name="close" size={15} />
          </button>
        </div>

        <div className="min-h-0 flex-1 space-y-3 overflow-y-auto p-4">
          <div className="space-y-1.5" role="menu" aria-label="更多导航">
            {MORE_ITEMS.map((item) => {
              const active = item.route === route
              return (
                <button
                  key={item.route}
                  type="button"
                  role="menuitem"
                  onClick={() => go(item.route)}
                  className="surface-card flex w-full items-center gap-3 rounded-2xl border px-3.5 py-2.5 text-left transition-colors"
                  style={{
                    background: active ? palette.accentSoft : palette.card,
                    borderColor: active ? palette.accent : palette.border,
                    color: palette.ink,
                  }}
                >
                  <span style={{ color: active ? palette.accent : palette.sub }}>
                    <Icon name={item.icon} size={18} active={active} />
                  </span>
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-[13px] font-semibold">{item.label}</span>
                    {item.description ? (
                      <span className="block truncate text-xs" style={{ color: palette.sub }}>
                        {item.description}
                      </span>
                    ) : null}
                  </span>
                  <span style={{ color: palette.muted }}>
                    <Icon name="chevronRight" size={14} />
                  </span>
                </button>
              )
            })}
          </div>

          <div
            className="space-y-2.5 rounded-2xl border border-line p-3.5"
            style={{ background: palette.card }}
          >
            <div className="flex items-center justify-between gap-2">
              <span className="type-eyebrow">快速切换主题与明暗</span>
              <button
                type="button"
                onClick={() => setAppearance(mode === 'dark' ? 'light' : 'dark')}
                className="inline-flex h-7 items-center gap-1.5 rounded-lg border border-line px-2.5 text-xs font-medium"
                style={{ background: palette.tile, color: palette.ink }}
              >
                <Icon name={mode === 'dark' ? 'sun' : 'moon'} size={14} />
                <span>{mode === 'dark' ? '浅色模式' : '深色模式'}</span>
              </button>
            </div>
            <div className="flex flex-wrap gap-1.5">
              {THEME_IDS.map((id) => {
                const active = themeId === id
                return (
                  <button
                    key={id}
                    type="button"
                    aria-pressed={active}
                    onClick={() => setThemeId(id)}
                    className="h-7 rounded-full border px-2.5 text-xs font-medium transition-colors"
                    style={
                      active
                        ? {
                            background: palette.accent,
                            borderColor: palette.accent,
                            color: palette.accentFg,
                            fontWeight: 600,
                          }
                        : {
                            background: palette.tile,
                            borderColor: palette.border,
                            color: palette.sub,
                          }
                    }
                  >
                    {THEMES[id].name}
                  </button>
                )
              })}
            </div>
          </div>
        </div>
      </SpringBottomSheet>

      <nav
        aria-label="快捷导航"
        className="mobile-tabbar z-30 grid shrink-0 grid-cols-5 gap-1 border-t border-line px-2 pb-[calc(0.5rem+env(safe-area-inset-bottom,0px))] pt-1.5"
      >
        {PRIMARY_TABS.map((item) => {
          const active = item.route === route
          const showDot = item.route === 'alerts' && alertCount > 0
          return (
            <button
              key={item.route}
              type="button"
              aria-current={active ? 'page' : undefined}
              onClick={() => go(item.route)}
              className="relative flex min-w-0 flex-col items-center gap-0.5 rounded-[10px] py-1.5 text-xs transition-colors"
              style={{
                color: active ? palette.accent : palette.sub,
                background: active ? palette.accentSoft : 'transparent',
                fontWeight: active ? 600 : 500,
              }}
            >
              <Icon name={item.icon} size={18} active={active} />
              <span className="truncate">{item.shortLabel}</span>
              {showDot ? (
                <span
                  aria-hidden="true"
                  className="absolute right-4 top-1.5 h-2 w-2 rounded-full"
                  style={{ background: 'var(--mt-warn)' }}
                />
              ) : null}
            </button>
          )
        })}
        <button
          type="button"
          aria-haspopup="dialog"
          aria-expanded={moreOpen}
          aria-current={moreActive ? 'page' : undefined}
          onClick={() => setMoreOpen((open) => !open)}
          className="flex min-w-0 flex-col items-center gap-0.5 rounded-[10px] py-1.5 text-xs transition-colors"
          style={{
            color: moreActive ? palette.accent : palette.sub,
            background: moreActive ? palette.accentSoft : 'transparent',
            fontWeight: moreActive ? 600 : 500,
          }}
        >
          <Icon name="more" size={18} />
          <span className="truncate">更多</span>
        </button>
      </nav>
    </>
  )
}
