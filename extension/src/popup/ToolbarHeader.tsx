import type { Credential, RuntimeState } from '../domain/types'
import { formatClock } from '../domain/health'
import { PROVIDERS } from '../domain/capabilities'
import { openOptions } from './openOptions'

export function ToolbarHeader({
  state,
  credentials,
  filter,
  onFilter,
  onRefresh,
  refreshing,
  cooldownSeconds,
}: {
  state: RuntimeState
  credentials: Credential[]
  filter: string
  onFilter: (value: string) => void
  onRefresh: () => void
  refreshing: boolean
  cooldownSeconds: number
}) {
  const refreshAt = state.mode === 'docker' ? state.docker.refreshedAt : state.lastRefreshAt
  const providers = Array.from(new Set(credentials.map((credential) => credential.providerId)))
  const cooldown = cooldownSeconds

  return (
    <div className="mt-popup-topbar">
      <div className="mt-filter-borderless">
        <span className="mt-filter-label">
          {filter === 'all' ? '全部供应商' : PROVIDERS[filter as keyof typeof PROVIDERS]?.displayName ?? '全部供应商'}
        </span>
        <svg className="mt-filter-chevron" width="11" height="11" viewBox="0 0 12 12" fill="none" aria-hidden="true">
          <path d="M3 4.5 6 7.5 9 4.5" stroke="currentColor" strokeWidth="1.4" strokeLinecap="round" strokeLinejoin="round" />
        </svg>
        <select
          className="mt-filter-select"
          aria-label="供应商筛选"
          value={filter}
          onChange={(event) => onFilter(event.target.value)}
        >
          <option value="all">全部供应商</option>
          {providers.map((providerId) => (
            <option key={providerId} value={providerId}>
              {PROVIDERS[providerId].displayName}
            </option>
          ))}
        </select>
      </div>
      <div className="mt-popup-actions">
        <span className="mt-popup-clock mt-tnum" title={state.mode === 'docker' ? '服务端缓存快照时间' : '实际刷新时间'}>
          {formatClock(refreshAt)}
        </span>
        <button
          className="mt-icon-btn"
          type="button"
          title={
            state.mode === 'docker' && cooldown > 0
              ? `冷却中（${cooldown}s 后可触发服务端刷新）`
              : '立即刷新'
          }
          aria-label="刷新"
          disabled={refreshing || (state.mode === 'docker' && cooldown > 0)}
          onClick={onRefresh}
        >
          <RefreshIcon />
        </button>
        <button
          className="mt-icon-btn"
          type="button"
          title="打开设置页"
          aria-label="设置"
          onClick={() => openOptions()}
        >
          <GearIcon />
        </button>
      </div>
    </div>
  )
}

function RefreshIcon() {
  return (
    <svg width="13" height="13" viewBox="0 0 16 16" fill="none" aria-hidden="true">
      <path d="M13.5 8a5.5 5.5 0 1 1-1.35-3.6M13.5 2.8v2.7h-2.7" stroke="currentColor" strokeWidth="1.4" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  )
}

function GearIcon() {
  return (
    <svg width="13" height="13" viewBox="0 0 16 16" fill="none" aria-hidden="true">
      <circle cx="8" cy="8" r="2.2" stroke="currentColor" strokeWidth="1.35" />
      <path
        d="M8 2.1v1.3M8 12.6v1.3M2.1 8h1.3M12.6 8h1.3M3.8 3.8l.95.95M11.25 11.25l.95.95M12.2 3.8l-.95.95M4.75 11.25l-.95.95"
        stroke="currentColor"
        strokeWidth="1.3"
        strokeLinecap="round"
      />
    </svg>
  )
}
