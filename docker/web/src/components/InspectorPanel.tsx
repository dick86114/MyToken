import { useEffect, useMemo, useState, type ReactNode } from 'react'
import { api } from '../api/client'
import type { AccountDetail, AccountSummary, UsageMetric } from '../api/types'
import { useSummary } from '../data/SummaryProvider'
import { useCountdown } from '../hooks/useCountdown'
import { useTheme } from '../theme/ThemeProvider'
import { describeApiError } from '../utils/errors'
import { formatNumber, normalizeRatioPercent } from '../utils/format'
import { healthColor, healthLabel } from '../utils/health'
import { formatDateTime, formatDate, formatResetDuration, type Timestamp } from '../utils/time'
import { FocusRingGauge } from './FocusRingGauge'
import { Icon } from './Icons'
import { ProviderBadge } from './ProviderBadge'
import { StatusDot } from './StatusDot'

function metadataString(account: AccountSummary, key: string): string | null {
  const value = account.metadata?.[key]
  return typeof value === 'string' && value.trim() !== '' ? value : null
}

function metricTarget(metric: UsageMetric): Timestamp {
  if (metric.resetAt !== null && metric.resetAt !== undefined) return metric.resetAt
  if (metric.resetInSeconds !== null && metric.resetInSeconds !== undefined) {
    return Date.now() + metric.resetInSeconds * 1000
  }
  return null
}

function MetricRow({ metric }: { metric: UsageMetric }) {
  const { palette } = useTheme()
  const target = useMemo(() => metricTarget(metric), [metric])
  const seconds = useCountdown(target)
  const secondary =
    seconds !== null ? formatResetDuration(seconds) : (metric.detail ?? formatNumber(metric.value))

  if (metric.percent === null || metric.percent === undefined) {
    return (
      <div className="flex items-center justify-between gap-3 rounded-xl border border-line px-2.5 py-2 text-xs">
        <span className="min-w-0 truncate font-semibold" style={{ color: palette.ink }}>
          {metric.label}
        </span>
        <span className="shrink-0 font-mono tabular-nums" style={{ color: palette.sub }}>
          {secondary}
        </span>
      </div>
    )
  }

  return (
    <div className="flex items-center gap-2.5 rounded-xl border border-line px-2.5 py-2">
      <FocusRingGauge percent={metric.percent} tone={metric.tone} size={52} />
      <div className="min-w-0">
        <div className="truncate text-xs font-semibold" style={{ color: palette.ink }}>
          {metric.label}
        </div>
        <div className="truncate font-mono text-xs tabular-nums" style={{ color: palette.sub }}>
          {secondary}
        </div>
      </div>
    </div>
  )
}

function InfoRow({ label, children }: { label: string; children: ReactNode }) {
  const { palette } = useTheme()
  return (
    <div className="flex items-baseline justify-between gap-3 text-xs">
      <span className="shrink-0" style={{ color: palette.sub }}>
        {label}
      </span>
      <span className="min-w-0 truncate text-right font-medium" style={{ color: palette.ink }}>
        {children}
      </span>
    </div>
  )
}

export interface InspectorPanelProps {
  account: AccountSummary | null
  onClose?: () => void
  className?: string
}

export function InspectorPanel({ account, onClose, className = '' }: InspectorPanelProps) {
  const { palette, mode } = useTheme()
  const { refresh, refreshing, cooldownSeconds, refreshNotice } = useSummary()
  const [detail, setDetail] = useState<AccountDetail | null>(null)
  const [error, setError] = useState<string | null>(null)

  const accountId = account?.id ?? null
  const cooldownRemaining = useCountdown(detail?.cooldownUntil ?? account?.cooldownUntil ?? null)

  useEffect(() => {
    if (!accountId) {
      setDetail(null)
      setError(null)
      return
    }
    let cancelled = false
    setDetail(null)
    setError(null)
    api
      .getAccount(accountId)
      .then((next) => {
        if (!cancelled) setDetail(next)
      })
      .catch((cause: unknown) => {
        if (!cancelled) setError(describeApiError(cause))
      })
    return () => {
      cancelled = true
    }
  }, [accountId])

  if (!account) {
    return (
      <aside
        className={`flex flex-col border-line ${className}`}
        style={{ background: palette.sidebar }}
      >
        <div className="flex flex-1 items-center justify-center p-4 text-xs" style={{ color: palette.sub }}>
          选择账户
        </div>
      </aside>
    )
  }

  const data = detail ?? account
  const statusColor = healthColor(data.healthStatus, mode)
  const uptime = normalizeRatioPercent(data.uptime24h)
  const models = data.allowedModels ?? []
  const modelsLabel =
    models.length === 0
      ? '—'
      : models.length <= 2
        ? models.join(' · ')
        : `${models.slice(0, 2).join(' · ')} +${models.length - 2}`
  const region = metadataString(data, 'region')
  const baseURL = metadataString(data, 'baseURL')
  const disabled = refreshing || (cooldownSeconds !== null && cooldownSeconds > 0)

  return (
    <aside
      className={`flex min-h-0 flex-col border-line ${className}`}
      style={{ background: palette.sidebar }}
    >
      <div className="flex items-start justify-between gap-2 border-b border-line p-3">
        <div className="flex min-w-0 items-center gap-2.5">
          <ProviderBadge providerId={data.providerId} />
          <div className="min-w-0">
            <div className="truncate text-sm font-bold" style={{ color: palette.ink }}>
              {data.name}
            </div>
            <div className="truncate font-mono text-xs" style={{ color: palette.sub }}>
              {data.keyMasked ?? '—'}
            </div>
          </div>
        </div>
        {onClose ? (
          <button
            type="button"
            onClick={onClose}
            aria-label="关闭"
            className="rounded-lg border border-line p-1.5 hover:bg-tile"
            style={{ color: palette.sub }}
          >
            <Icon name="close" size={14} />
          </button>
        ) : null}
      </div>

      <div className="min-h-0 flex-1 space-y-3 overflow-y-auto p-3">
        <div className="space-y-1.5 rounded-2xl border border-line p-3" style={{ background: palette.card }}>
          <div className="flex items-center justify-between text-xs">
            <span style={{ color: palette.sub }}>状态</span>
            <span className="inline-flex items-center gap-1.5 font-medium" style={{ color: palette.ink }}>
              <StatusDot color={statusColor} />
              {healthLabel(data.healthStatus)}
            </span>
          </div>
          {data.refreshIntervalSec ? (
            <InfoRow label="采集周期">{Math.round(data.refreshIntervalSec / 60)}m</InfoRow>
          ) : null}
          {uptime !== null ? <InfoRow label="24h 可用率">{uptime.toFixed(1)}%</InfoRow> : null}
          {data.fetchedAt ? <InfoRow label="最近同步">{formatDateTime(data.fetchedAt)}</InfoRow> : null}
          {cooldownRemaining !== null && cooldownRemaining > 0 ? (
            <InfoRow label="冷却">{formatResetDuration(cooldownRemaining)}</InfoRow>
          ) : null}
        </div>

        {data.metrics.length > 0 ? (
          <div className="space-y-2">
            {data.metrics.map((metric) => (
              <MetricRow key={metric.id} metric={metric} />
            ))}
          </div>
        ) : null}

        {data.planName || data.subscriptionEndAt || region || baseURL || models.length > 0 ? (
          <div className="space-y-1.5 rounded-2xl border border-line p-3" style={{ background: palette.card }}>
            {data.planName ? <InfoRow label="套餐">{data.planName}</InfoRow> : null}
            {data.subscriptionEndAt ? (
              <InfoRow label="到期">{formatDate(data.subscriptionEndAt)}</InfoRow>
            ) : null}
            {region ? <InfoRow label="区域">{region}</InfoRow> : null}
            {baseURL ? <InfoRow label="地址">{baseURL}</InfoRow> : null}
            {models.length > 0 ? <InfoRow label="模型">{modelsLabel}</InfoRow> : null}
          </div>
        ) : null}

        {data.lastError ? (
          <div className="break-words rounded-xl border border-line p-2.5 text-xs" style={{ color: '#E15B5B' }}>
            {data.lastError}
          </div>
        ) : null}
        {error ? (
          <div className="break-words text-xs" style={{ color: '#E15B5B' }}>
            {error}
          </div>
        ) : null}

        <button
          type="button"
          onClick={() => void refresh(data.id)}
          disabled={disabled}
          className="w-full rounded-xl px-3 py-2 text-xs font-semibold text-white transition-opacity disabled:opacity-50"
          style={{ background: palette.accent }}
        >
          {refreshing
            ? '刷新中'
            : cooldownSeconds !== null && cooldownSeconds > 0
              ? `${cooldownSeconds}s`
              : '刷新'}
        </button>
        {refreshNotice ? (
          <div className="text-xs" style={{ color: palette.sub }}>
            {refreshNotice}
          </div>
        ) : null}
      </div>
    </aside>
  )
}
