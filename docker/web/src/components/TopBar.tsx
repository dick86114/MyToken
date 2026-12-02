import { providerLabel } from '../api/providers'
import { useSummary } from '../data/SummaryProvider'
import type { ViewportProfile } from '../hooks/useViewportProfile'
import { useTheme } from '../theme/ThemeProvider'
import { Icon } from './Icons'
import { ProviderBadge } from './ProviderBadge'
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
  profile?: ViewportProfile
}

export function TopBar({
  title,
  providerIds,
  providerFilter,
  onProviderFilter,
  showInspectorToggle = false,
  inspectorOpen = true,
  onToggleInspector,
  profile = '16:9',
}: TopBarProps) {
  const { palette, density, setDensity } = useTheme()
  const { refresh, refreshing, cooldownSeconds, refreshNotice } = useSummary()
  const cooling = cooldownSeconds !== null && cooldownSeconds > 0
  const disabled = refreshing || cooling
  const isMobile = profile === '9:16'

  if (isMobile) {
    return (
      <header className="sticky-topbar space-y-2 border-b border-line px-3.5 py-2.5">
        <div className="flex items-center justify-between gap-2">
          <select
            aria-label="供应商筛选"
            className="h-8 min-w-0 flex-1 rounded-lg border border-line bg-card px-2 text-xs font-medium text-ink"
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
          <Segmented
            ariaLabel="卡片密度"
            value={density}
            onChange={setDensity}
            options={[
              { value: 'full', label: '完整' },
              { value: 'compact', label: '简洁' },
            ]}
          />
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
        {refreshNotice ? (
          <div className="text-xs" style={{ color: 'var(--mt-crit)' }}>
            {refreshNotice}
          </div>
        ) : null}
      </header>
    )
  }

  return (
    <header className="sticky-topbar border-b border-line px-5 py-3.5">
      <div className="center-inner space-y-2.5">
        <div className="flex flex-wrap items-center justify-between gap-2.5">
          <h1 className="type-title" style={{ color: palette.ink }}>
            {title}
          </h1>
          <div className="flex flex-wrap items-center justify-end gap-2">
            {showInspectorToggle && onToggleInspector ? (
              <button
                type="button"
                onClick={onToggleInspector}
                className="inline-flex h-8 shrink-0 items-center gap-1.5 rounded-xl border border-line bg-card px-2.5 text-xs font-medium transition-colors hover:bg-tile"
                style={{ color: palette.ink }}
              >
                <Icon name="inspector" size={15} />
                <span>{inspectorOpen ? '收起' : '详情'}</span>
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
              className="inline-flex h-8 shrink-0 items-center gap-1.5 rounded-xl px-3 text-xs font-semibold tabular-nums transition-opacity disabled:opacity-50"
              style={{ background: palette.accent, color: palette.accentFg }}
            >
              <Icon name="refresh" size={14} className={refreshing ? 'animate-spin' : undefined} />
              <span>{refreshing ? '刷新中' : cooling ? `${cooldownSeconds}s` : '刷新'}</span>
            </button>
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-1.5">
          <div className="flex flex-wrap items-center gap-1.5">
            {['all', ...providerIds].map((id) => {
              const active = providerFilter === id
              return (
                <button
                  key={id}
                  type="button"
                  onClick={() => onProviderFilter(id)}
                  aria-pressed={active}
                  className={`inline-flex h-7 items-center gap-1.5 rounded-full border text-xs font-medium transition-colors ${
                    id === 'all' ? 'px-3' : 'pl-1.5 pr-3'
                  }`}
                  style={{
                    background: active ? palette.accent : palette.card,
                    color: active ? palette.accentFg : palette.sub,
                    borderColor: active ? palette.accent : palette.border,
                    fontWeight: active ? 600 : 500,
                  }}
                >
                  {id === 'all' ? null : <ProviderBadge providerId={id} size={20} />}
                  <span>{id === 'all' ? '全部' : providerLabel(id)}</span>
                </button>
              )
            })}
          </div>
          {refreshNotice ? (
            <span className="text-xs" style={{ color: 'var(--mt-crit)' }}>
              {refreshNotice}
            </span>
          ) : null}
        </div>
      </div>
    </header>
  )
}
