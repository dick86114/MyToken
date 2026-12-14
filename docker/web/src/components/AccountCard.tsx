import { useMemo, type ReactNode } from 'react'
import type { AccountSummary, UsageMetric } from '../api/types'
import type { CardDensity, ResolvedMode, ThemePalette } from '../theme/palettes'
import { useCountdown } from '../hooks/useCountdown'
import { formatMetricValue, formatMoney } from '../utils/format'
import { healthColor, healthLabel } from '../utils/health'
import { formatFullDateTime, formatResetDuration, formatSyncTime, type Timestamp } from '../utils/time'
import { FocusRingGaugeView } from './FocusRingGauge'
import { Icon } from './Icons'
import { ProviderBadge } from './ProviderBadge'
import { StatusDot } from './StatusDot'

function metadataString(account: AccountSummary, key: string): string | null {
  const value = account.metadata?.[key]
  return typeof value === 'string' && value.trim() !== '' ? value : null
}

function baseUrlLabel(value: string): string {
  try {
    const url = new URL(value)
    return url.host || value
  } catch {
    return value
  }
}

function usageKindLabel(providerId: string, usageKind: string): string {
  if (usageKind === 'plan') {
    if (providerId === 'minimax') return 'M Plan 套餐'
    return providerId === 'stepfun' ? 'Step Plan' : 'Token Plan'
  }
  if (usageKind === 'tokenPack') return 'Token Pack'
  if (usageKind === 'api') {
    if (providerId === 'minimax') return '按量余额'
    return providerId === 'stepfun' ? 'API 按量' : 'API'
  }
  return usageKind
}

/**
 * Subtitles carry only incremental information. Provider names and plan names
 * already present in the account title are suppressed.
 */
export function accountSubtitle(account: AccountSummary): string | null {
  const name = account.name.toLowerCase()
  const region = metadataString(account, 'region')
  const baseURL = metadataString(account, 'baseURL')
  const usageKind = metadataString(account, 'usageKind')
  const planType = metadataString(account, 'planType')
  // MiniMax credentials without an explicit usageKind default to M Plan.
  const usageLabel = usageKind
    ? usageKindLabel(account.providerId, usageKind)
    : account.providerId === 'minimax'
      ? 'M Plan 套餐'
      : null
  const planTypeLabel =
    planType === 'coding' ? 'Coding Plan' : planType === 'agent' ? 'Agent Plan' : planType

  const candidates = [
    account.subtitle,
    account.planName,
    region,
    baseURL ? baseUrlLabel(baseURL) : null,
    usageLabel,
    planTypeLabel,
  ]

  for (const candidate of candidates) {
    const trimmed = candidate?.trim()
    if (trimmed && !name.includes(trimmed.toLowerCase())) return trimmed
  }
  return null
}

function metricResetTarget(metric: UsageMetric): Timestamp {
  if (metric.resetAt !== null && metric.resetAt !== undefined) return metric.resetAt
  if (metric.resetInSeconds !== null && metric.resetInSeconds !== undefined) {
    return Date.now() + metric.resetInSeconds * 1000
  }
  return null
}

function MetricSecondary({ target, fallback }: { target: Timestamp; fallback: string | null }) {
  const seconds = useCountdown(target)
  const text = seconds === null ? (fallback ?? '—') : formatResetDuration(seconds)
  return <>{text}</>
}

function MetricCell({
  metric,
  palette,
}: {
  metric: UsageMetric
  palette: ThemePalette
}) {
  const target = useMemo(() => metricResetTarget(metric), [metric])
  const fallback = useMemo(() => formatMetricValue(metric), [metric])
  return (
    <div
      className="surface-tile flex min-w-0 items-center gap-2 rounded-xl border border-line px-2.5 py-2"
      style={{ background: palette.tile }}
    >
      {metric.percent !== null && metric.percent !== undefined ? (
        <FocusRingGaugeView
          percent={metric.percent}
          tone={metric.tone}
          palette={palette}
          size={52}
        />
      ) : null}
      <div className="min-w-0 flex-1">
        <div className="truncate text-xs font-semibold" style={{ color: palette.ink }}>
          {metric.label}
        </div>
        <div className="truncate font-mono text-xs tabular-nums" style={{ color: palette.sub }}>
          <MetricSecondary target={target} fallback={fallback} />
        </div>
      </div>
    </div>
  )
}

function ValueStatTile({
  metric,
  palette,
}: {
  metric: UsageMetric
  palette: ThemePalette
}) {
  const formatted = useMemo(() => formatMetricValue(metric), [metric])
  return (
    <div
      className="surface-tile min-w-0 rounded-xl border border-line px-2.5 py-1.5"
      style={{ background: palette.tile }}
    >
      <div className="truncate text-xs" style={{ color: palette.sub }}>
        {metric.label}
      </div>
      <div
        className="truncate font-mono text-xs font-semibold tabular-nums"
        style={{ color: palette.ink }}
      >
        {formatted}
      </div>
    </div>
  )
}

function metricGridClass(count: number): string {
  const sizeClass = count <= 1 ? 'metric-1' : count === 2 ? 'metric-2' : 'metric-3'
  return `metric-grid ${sizeClass}`
}

export interface AccountCardProps {
  account: AccountSummary
  palette: ThemePalette
  mode: ResolvedMode
  density: CardDensity
  selected?: boolean
  onSelect: (account: AccountSummary) => void
  /** Embedded/share boards render a static card without hover or focus chrome. */
  interactive?: boolean
}

export function AccountCard({
  account,
  palette,
  mode,
  density,
  selected = false,
  onSelect,
  interactive = true,
}: AccountCardProps) {
  const compact = density === 'compact'
  const disabled = account.enabled === false || account.healthStatus === 'disabled'
  const subtitle = accountSubtitle(account)
  const statusColor = healthColor(account.healthStatus, mode)
  const percentMetrics = account.metrics.filter(
    (metric) => metric.percent !== null && metric.percent !== undefined,
  )
  const secondaryMetrics = account.metrics.filter(
    (metric) => metric.percent === null || metric.percent === undefined,
  )
  const primaryMetric = percentMetrics[0] ?? account.metrics[0] ?? null
  const syncTimeLabel = formatSyncTime(account.fetchedAt)
  const fullSyncTime = formatFullDateTime(account.fetchedAt)
  const rawFooterText =
    account.statusText && !/^(active|ok|normal|enabled)$/i.test(account.statusText.trim())
      ? account.statusText
      : null
  const footerText = disabled ? '已停用' : rawFooterText

  let body: ReactNode = null
  if (disabled && account.metrics.length === 0 && !account.balance) {
    body = (
      <div
        className="surface-tile rounded-xl border border-line px-3 py-2 text-xs"
        style={{ background: palette.tile, color: palette.sub }}
      >
        已停用 · 暂停同步且不计入告警
      </div>
    )
  } else if (account.kind === 'balance' && account.balance) {
    body = (
      <div className="balance-block pt-0.5">
        <div
          className="type-display font-mono tabular-nums"
          style={{ color: disabled ? palette.sub : healthColor('normal', mode) }}
        >
          {formatMoney(account.balance.amount, account.balance.currency)}
        </div>
        <div className="min-w-0">
          {!compact && account.balance.composition ? (
            <div className="mt-1 truncate text-xs" style={{ color: palette.sub }}>
              {account.balance.composition}
            </div>
          ) : null}
          {account.balance.estimatedRemainingDays !== null &&
          account.balance.estimatedRemainingDays !== undefined ? (
            <div className="mt-1 text-xs font-semibold tabular-nums" style={{ color: palette.accent }}>
              预计可用 {account.balance.estimatedRemainingDays} 天
            </div>
          ) : null}
        </div>
      </div>
    )
  } else if (account.kind === 'valueGrid' && primaryMetric) {
    const extraStats = secondaryMetrics.filter((metric) => metric.id !== primaryMetric.id)
    body = (
      <div className="value-grid-wrap space-y-2">
        <div className="grid grid-cols-1 gap-2">
          <MetricCell metric={primaryMetric} palette={palette} />
        </div>
        {!compact && extraStats.length > 0 ? (
          <div className="grid grid-cols-2 gap-2">
            {extraStats.slice(0, 4).map((metric) => (
              <ValueStatTile key={metric.id} metric={metric} palette={palette} />
            ))}
          </div>
        ) : null}
      </div>
    )
  } else {
    const displayedPercent = compact ? percentMetrics.slice(0, 3) : percentMetrics
    const displayedSecondary = compact ? [] : secondaryMetrics
    const fallbackOnly =
      displayedPercent.length === 0 && account.metrics.length > 0
        ? [account.metrics[0]]
        : []
    const gaugeItems = displayedPercent.length > 0 ? displayedPercent : fallbackOnly

    body =
      gaugeItems.length > 0 || displayedSecondary.length > 0 ? (
        <div className="space-y-2">
          {gaugeItems.length > 0 ? (
            <div className={metricGridClass(gaugeItems.length)}>
              {gaugeItems.map((metric) => (
                <MetricCell key={metric.id} metric={metric} palette={palette} />
              ))}
            </div>
          ) : null}
          {displayedSecondary.length > 0 ? (
            <div className="grid grid-cols-2 gap-2">
              {displayedSecondary.map((metric) => (
                <ValueStatTile key={metric.id} metric={metric} palette={palette} />
              ))}
            </div>
          ) : null}
        </div>
      ) : (
        <div className="text-xs" style={{ color: palette.sub }}>
          {account.healthStatus === 'normal' ? '—' : healthLabel(account.healthStatus)}
        </div>
      )
  }

  const cardClass = `account-card flex w-full min-w-0 flex-col justify-between gap-2.5 rounded-2xl border p-3.5 text-left ${
    disabled ? 'opacity-80' : ''
  } ${
    interactive
      ? 'cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent'
      : ''
  }`
  const cardStyle = {
    background: palette.card,
    borderColor: selected ? palette.accent : palette.border,
    boxShadow: selected ? `0 0 0 1px ${palette.accent}` : 'none',
  }

  const syncTimeNode = (
    <span
      data-testid="account-sync-time"
      className="inline-flex shrink-0 items-center gap-1 whitespace-nowrap font-mono text-xs tabular-nums"
      style={{ color: palette.muted }}
      title={fullSyncTime ?? '未同步'}
      aria-label={fullSyncTime ? `最近同步 ${fullSyncTime}` : '未同步'}
    >
      <Icon name="clock" size={12} className="shrink-0 opacity-75" />
      <span>{syncTimeLabel}</span>
    </span>
  )

  const content = (
    <div className="card-inner-flow w-full">
      <div className="card-left-col">
        <div className="flex min-w-0 items-center gap-2.5">
          <ProviderBadge providerId={account.providerId} />
          <div className="min-w-0 flex-1">
            <div className="flex items-center gap-1.5">
              <span className="truncate text-sm font-semibold" style={{ color: palette.ink }}>
                {account.name}
              </span>
              <StatusDot color={statusColor} />
              {disabled ? (
                <span
                  className="shrink-0 rounded-md border border-line px-1.5 py-0.5 text-xs font-medium"
                  style={{ background: palette.tile, color: palette.sub }}
                >
                  已停用
                </span>
              ) : null}
            </div>
            {subtitle ? (
              <div className="truncate text-xs" style={{ color: palette.sub }}>
                {subtitle}
              </div>
            ) : null}
          </div>
        </div>
      </div>

      <div className="card-metrics-col">{body}</div>

      {compact ? (
        <div className="card-footer flex items-center justify-end gap-2 pt-0.5 text-xs">
          {syncTimeNode}
        </div>
      ) : (
        <div
          className="card-footer flex items-center justify-between gap-2 border-t pt-2 text-xs"
          style={{ borderColor: palette.border, color: palette.sub }}
        >
          <span className="min-w-0 truncate">{footerText ?? ''}</span>
          {syncTimeNode}
        </div>
      )}
    </div>
  )

  if (!interactive) {
    return (
      <div className={cardClass} style={cardStyle} title={healthLabel(account.healthStatus)}>
        {content}
      </div>
    )
  }
  return (
    <button
      type="button"
      onClick={() => onSelect(account)}
      aria-pressed={selected}
      title={healthLabel(account.healthStatus)}
      className={cardClass}
      style={cardStyle}
    >
      {content}
    </button>
  )
}
