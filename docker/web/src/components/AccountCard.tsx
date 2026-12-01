import { useMemo, type ReactNode } from 'react'
import type { AccountSummary, UsageMetric } from '../api/types'
import type { CardDensity, ResolvedMode, ThemePalette } from '../theme/palettes'
import { useCountdown } from '../hooks/useCountdown'
import { formatMoney, formatNumber } from '../utils/format'
import { healthColor, healthLabel } from '../utils/health'
import { formatRelativeTime, formatResetDuration, type Timestamp } from '../utils/time'
import { FocusRingGaugeView } from './FocusRingGauge'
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
  const usageLabel =
    usageKind === 'plan'
      ? 'Token Plan'
      : usageKind === 'tokenPack'
        ? 'Token Pack'
        : usageKind === 'api'
          ? 'API'
          : usageKind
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
  return (
    <div
      className="flex min-w-0 items-center gap-2 rounded-xl border border-line px-2 py-2"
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
      <div className="min-w-0">
        <div className="truncate text-xs font-semibold" style={{ color: palette.ink }}>
          {metric.label}
        </div>
        <div className="truncate font-mono text-xs tabular-nums" style={{ color: palette.sub }}>
          <MetricSecondary
            target={target}
            fallback={
              metric.detail ??
              (metric.value !== null && metric.value !== undefined
                ? formatNumber(metric.value)
                : null)
            }
          />
        </div>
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
  const subtitle = accountSubtitle(account)
  const statusColor = healthColor(account.healthStatus, mode)
  const percentMetrics = account.metrics.filter(
    (metric) => metric.percent !== null && metric.percent !== undefined,
  )
  const valueMetrics = account.metrics.filter(
    (metric) =>
      (metric.percent === null || metric.percent === undefined) &&
      metric.value !== null &&
      metric.value !== undefined,
  )
  const primaryMetric = percentMetrics[0] ?? account.metrics[0] ?? null
  const refreshMinutes = account.refreshIntervalSec
    ? account.refreshIntervalSec >= 60
      ? `${Math.round(account.refreshIntervalSec / 60)}m`
      : `${account.refreshIntervalSec}s`
    : null
  const footerText =
    account.statusText && !/^(active|ok|normal|enabled)$/i.test(account.statusText.trim())
      ? account.statusText
      : null

  let body: ReactNode = null
  if (account.kind === 'balance' && account.balance) {
    body = (
      <div className="pt-1">
        <div
          className="text-2xl font-bold font-mono tabular-nums"
          style={{ color: healthColor('normal', mode) }}
        >
          {formatMoney(account.balance.amount, account.balance.currency)}
        </div>
        {!compact && account.balance.composition ? (
          <div className="mt-1.5 text-xs" style={{ color: palette.sub }}>
            {account.balance.composition}
          </div>
        ) : null}
        {account.balance.estimatedRemainingDays !== null &&
        account.balance.estimatedRemainingDays !== undefined ? (
          <div className="mt-1 text-xs font-medium" style={{ color: palette.accent }}>
            预计可用 {account.balance.estimatedRemainingDays} 天
          </div>
        ) : null}
      </div>
    )
  } else if (account.kind === 'valueGrid' && primaryMetric) {
    body = (
      <div className="space-y-2">
        <div className="grid grid-cols-1 gap-2">
          <MetricCell metric={primaryMetric} palette={palette} />
        </div>
        {!compact && valueMetrics.some((metric) => metric.id !== primaryMetric.id) ? (
          <div className="grid grid-cols-2 gap-2">
            {valueMetrics
              .filter((metric) => metric.id !== primaryMetric.id)
              .slice(0, 2)
              .map((metric) => (
              <div
                key={metric.id}
                className="min-w-0 rounded-xl border border-line px-2.5 py-1.5"
                style={{ background: palette.tile }}
              >
                <div className="truncate text-xs" style={{ color: palette.sub }}>
                  {metric.label}
                </div>
                <div
                  className="truncate font-mono text-xs font-bold tabular-nums"
                  style={{ color: palette.ink }}
                >
                  {formatNumber(metric.value)}
                </div>
              </div>
            ))}
          </div>
        ) : null}
      </div>
    )
  } else {
    const metrics = account.metrics.length > 0 ? account.metrics : primaryMetric ? [primaryMetric] : []
    body =
      metrics.length > 0 ? (
        <div className={metricGridClass(metrics.length)}>
          {metrics.map((metric) => (
            <MetricCell key={metric.id} metric={metric} palette={palette} />
          ))}
        </div>
      ) : (
        <div className="text-xs" style={{ color: palette.sub }}>
          {account.healthStatus === 'normal' ? '—' : healthLabel(account.healthStatus)}
        </div>
      )
  }

  const cardClass = `account-card flex min-w-0 flex-col justify-between rounded-2xl border p-3.5 text-left ${
    interactive
      ? 'glass-card-hover cursor-pointer transition-all focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent'
      : ''
  }`
  const cardStyle = {
    background: palette.card,
    borderColor: selected ? palette.accent : palette.border,
    boxShadow: selected ? `0 0 0 1px ${palette.accent}` : 'none',
  }
  const content = (
    <>
      <div className="min-w-0">
        <div className="mb-2.5 flex items-start justify-between gap-2">
          <div className="flex min-w-0 items-center gap-2.5">
            <ProviderBadge providerId={account.providerId} />
            <div className="min-w-0">
              <div className="flex items-center gap-1.5">
                <span className="truncate text-sm font-semibold" style={{ color: palette.ink }}>
                  {account.name}
                </span>
                <StatusDot color={statusColor} />
              </div>
              {subtitle ? (
                <div className="truncate text-xs" style={{ color: palette.sub }}>
                  {subtitle}
                </div>
              ) : null}
            </div>
          </div>
          <span
            className="shrink-0 font-mono text-xs tabular-nums opacity-75"
            style={{ color: palette.sub }}
            title={account.fetchedAt ? String(account.fetchedAt) : undefined}
          >
            {formatRelativeTime(account.fetchedAt)}
          </span>
        </div>
        {body}
      </div>

      {!compact && (footerText || refreshMinutes) ? (
        <div
          className="mt-2 flex items-center justify-between gap-2 border-t pt-2 text-xs"
          style={{ borderColor: palette.border, color: palette.sub }}
        >
          <span className="truncate">{footerText ?? ''}</span>
          {refreshMinutes ? (
            <span className="shrink-0 font-mono tabular-nums">{refreshMinutes}</span>
          ) : null}
        </div>
      ) : null}
    </>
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
