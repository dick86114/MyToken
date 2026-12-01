import { useHashRoute, navigateTo, type Route } from '../hooks/useHashRoute'
import { useTheme } from '../theme/ThemeProvider'
import { Icon, type IconName } from './Icons'

interface MobileNavItem {
  label: string
  shortLabel: string
  icon: IconName
  route?: Route
  phase?: string
}

const ITEMS: MobileNavItem[] = [
  { label: '总览', shortLabel: '总览', icon: 'dashboard', route: 'dashboard' },
  { label: '趋势', shortLabel: '趋势', icon: 'trends', route: 'trends' },
  { label: 'MCP & API', shortLabel: 'MCP', icon: 'mcp', route: 'mcp' },
  { label: '告警', shortLabel: '告警', icon: 'alerts', route: 'alerts' },
  { label: '迁移', shortLabel: '迁移', icon: 'migration', route: 'migration' },
  { label: '设置', shortLabel: '设置', icon: 'settings', route: 'settings' },
]

export function MobileNav() {
  const { palette } = useTheme()
  const route = useHashRoute()

  return (
    <nav
      aria-label="快捷导航"
      className="grid grid-cols-6 gap-1 border-t border-line px-2 py-1.5"
      style={{ background: palette.sidebar }}
    >
      {ITEMS.map((item) => {
        const active = item.route !== undefined && item.route === route
        const disabled = item.route === undefined
        return (
          <button
            key={item.label}
            type="button"
            disabled={disabled}
            title={item.phase ? `${item.phase} 提供` : undefined}
            aria-current={active ? 'page' : undefined}
            onClick={() => item.route && navigateTo(item.route)}
            className={`flex min-w-0 flex-col items-center gap-0.5 rounded-lg py-1 text-xs font-medium transition-colors ${
              disabled ? 'cursor-not-allowed opacity-40' : ''
            }`}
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
    </nav>
  )
}
