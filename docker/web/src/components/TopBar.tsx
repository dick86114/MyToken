import { providerLabel } from '../api/providers'
import { useSummary } from '../data/SummaryProvider'
import { useTheme } from '../theme/ThemeProvider'
import { Icon } from './Icons'
import { Segmented } from './Segmented'
import { ThemeControls } from './ThemeControls'

export interface TopBarProps {
  title: string
  providerIds: string[]
  providerFilter: string
  onProviderFilter: (providerId: string) => void
  showInspectorToggle?: boolean
  inspectorOpen?: boolean
  onToggleInspector?: () => void
}

export function TopBar({
  title,
  providerIds,
  providerFilter,
  onProviderFilter,
  showInspectorToggle = false,
  inspectorOpen = true,
  onToggleInspector,
}: TopBarProps) {
  const { palette, density, setDensity } = useTheme()
  const { refresh, refreshing, cooldownSeconds, refreshNotice } = useSummary()
  const cooling = cooldownSeconds !== null && cooldownSeconds > 0
  const disabled = refreshing || cooling

  return (
    <header className="space-y-2.5 p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h1 className="text-base font-bold tracking-tight" style={{ color: palette.ink }}>
          {title}
        </h1>
        <div className="flex flex-wrap items-center justify-end gap-1.5">
          {showInspectorToggle && onToggleInspector ? (
            <button
              type="button"
              onClick={onToggleInspector}
              className="inline-flex h-8 shrink-0 items-center gap-1 rounded-xl border border-line bg-card px-2.5 text-xs font-medium"
              style={{ color: palette.ink }}
            >
              <Icon name={inspectorOpen ? 'chevronRight' : 'chevronLeft'} size={14} />
              {inspectorOpen ? '收起' : '详情'}
            </button>
          ) : null}
          <Segmented
            ariaLabel="卡片密度"
            value={density}
            onChange={setDensity}
            options={[
              { value: 'full', label: '完整' },
              { value: 'compact', label: '简洁' },
            ]}
          />
          <ThemeControls />
          <button
            type="button"
            onClick={() => void refresh()}
            disabled={disabled}
            className="inline-flex h-8 shrink-0 items-center gap-1.5 rounded-xl px-2.5 text-xs font-semibold text-white transition-opacity disabled:opacity-50"
            style={{ background: palette.accent }}
          >
            <Icon name="refresh" size={14} className={refreshing ? 'animate-spin' : undefined} />
            {refreshing ? '刷新中' : cooling ? `${cooldownSeconds}s` : '刷新'}
          </button>
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-1.5">
        <select
          aria-label="供应商筛选"
          className="h-8 rounded-lg border border-line bg-card px-2 text-xs font-medium text-ink sm:hidden"
          value={providerFilter}
          onChange={(event) => onProviderFilter(event.target.value)}
        >
          <option value="all">全部供应商</option>
          {providerIds.map((id) => (
            <option key={id} value={id}>
              {providerLabel(id)}
            </option>
          ))}
        </select>
        <div className="hidden flex-wrap items-center gap-1.5 sm:flex">
          {['all', ...providerIds].map((id) => {
            const active = providerFilter === id
            return (
              <button
                key={id}
                type="button"
                onClick={() => onProviderFilter(id)}
                aria-pressed={active}
                className="rounded-full border px-2.5 py-1 text-xs font-medium transition-colors"
                style={{
                  background: active ? palette.accent : palette.card,
                  color: active ? '#FFFFFF' : palette.sub,
                  borderColor: active ? palette.accent : palette.border,
                }}
              >
                {id === 'all' ? '全部' : providerLabel(id)}
              </button>
            )
          })}
        </div>
        {refreshNotice ? (
          <span className="text-xs" style={{ color: '#E15B5B' }}>
            {refreshNotice}
          </span>
        ) : null}
      </div>
    </header>
  )
}
