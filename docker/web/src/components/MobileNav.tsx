import { useState } from 'react'
import { useHashRoute, navigateTo, type Route } from '../hooks/useHashRoute'
import { useTheme } from '../theme/ThemeProvider'
import { Icon, type IconName } from './Icons'

interface MobileNavItem {
  label: string
  shortLabel: string
  icon: IconName
  route: Route
}

const ITEMS: MobileNavItem[] = [
  { label: '总览', shortLabel: '总览', icon: 'dashboard', route: 'dashboard' },
  { label: '趋势', shortLabel: '趋势', icon: 'trends', route: 'trends' },
  { label: 'MCP & API', shortLabel: 'MCP', icon: 'mcp', route: 'mcp' },
  { label: '告警', shortLabel: '告警', icon: 'alerts', route: 'alerts' },
  { label: '嵌入分享', shortLabel: '嵌入', icon: 'embed', route: 'embed' },
]

const MORE_ITEMS: MobileNavItem[] = [
  { label: '凭证', shortLabel: '凭证', icon: 'key', route: 'credentials' },
  { label: '迁移', shortLabel: '迁移', icon: 'migration', route: 'migration' },
  { label: '设置', shortLabel: '设置', icon: 'settings', route: 'settings' },
]

export function MobileNav() {
  const { palette } = useTheme()
  const route = useHashRoute()
  const [moreOpen, setMoreOpen] = useState(false)
  const moreActive = MORE_ITEMS.some((item) => item.route === route)

  const go = (target: Route) => {
    setMoreOpen(false)
    navigateTo(target)
  }

  return (
    <div className="relative">
      {moreOpen ? (
        <>
          <button
            type="button"
            aria-label="关闭更多导航"
            className="fixed inset-0 z-30 cursor-default bg-black/30"
            onClick={() => setMoreOpen(false)}
          />
          <div
            role="menu"
            aria-label="更多导航"
            className="absolute inset-x-2 bottom-full z-40 mb-1 space-y-1 rounded-xl border border-line p-1.5 shadow-lg"
            style={{ background: palette.card, color: palette.ink }}
          >
            {MORE_ITEMS.map((item) => {
              const active = item.route === route
              return (
                <button
                  key={item.label}
                  type="button"
                  role="menuitem"
                  onClick={() => go(item.route)}
                  className="flex w-full items-center gap-2 rounded-lg px-2.5 py-1.5 text-left text-xs font-medium"
                  style={{
                    color: active ? palette.accent : palette.ink,
                    background: active ? `${palette.accent}14` : 'transparent',
                  }}
                >
                  <Icon name={item.icon} size={16} />
                  <span className="truncate">{item.label}</span>
                </button>
              )
            })}
          </div>
        </>
      ) : null}
      <nav
        aria-label="快捷导航"
        className="grid grid-cols-6 gap-1 border-t border-line px-2 py-1.5"
        style={{ background: palette.sidebar }}
      >
        {ITEMS.map((item) => {
          const active = item.route === route
          return (
            <button
              key={item.label}
              type="button"
              aria-current={active ? 'page' : undefined}
              onClick={() => go(item.route)}
              className="flex min-w-0 flex-col items-center gap-0.5 rounded-lg py-1 text-xs font-medium transition-colors"
              style={{
                color: active ? palette.accent : palette.sub,
                background: active ? `${palette.accent}14` : 'transparent',
              }}
            >
              <Icon name={item.icon} size={17} />
              <span className="truncate">{item.shortLabel}</span>
            </button>
          )
        })}
        <button
          type="button"
          aria-haspopup="menu"
          aria-expanded={moreOpen}
          aria-current={moreActive ? 'page' : undefined}
          onClick={() => setMoreOpen((open) => !open)}
          className="flex min-w-0 flex-col items-center gap-0.5 rounded-lg py-1 text-xs font-medium transition-colors"
          style={{
            color: moreActive ? palette.accent : palette.sub,
            background: moreActive ? `${palette.accent}14` : 'transparent',
          }}
        >
          <Icon name="more" size={17} />
          <span className="truncate">更多</span>
        </button>
      </nav>
    </div>
  )
}
