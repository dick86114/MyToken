import { useEffect, useMemo, useState, type ReactNode } from 'react'
import { api } from '../api/client'
import { providerLabel } from '../api/providers'
import type {
  AccountDetail,
  AccountEvent,
  AccountSummary,
  TrendsResponse,
  UsageMetric,
} from '../api/types'
import { useSummary } from '../data/SummaryProvider'
import { useCountdown } from '../hooks/useCountdown'
import { navigateTo } from '../hooks/useHashRoute'
import type { ThemePalette } from '../theme/palettes'
import { useTheme } from '../theme/ThemeProvider'
import { describeApiError } from '../utils/errors'
import {
  formatMetricValue,
  formatMetricValueExact,
  formatMoney,
  formatMoneyExact,
  isKnownCurrency,
  normalizeRatioPercent,
} from '../utils/format'
import { healthColor, healthLabel } from '../utils/health'
import { formatDate, formatDateTime, formatResetDuration, type Timestamp } from '../utils/time'
import {
  DEFAULT_INSPECTOR_WINDOW_MINUTES,
  INSPECTOR_TREND_WINDOWS,
  trendModeFor,
  trendWindowTitle,
} from '../utils/trends'
import { FocusRingGauge } from './FocusRingGauge'
import { Icon } from './Icons'
import { ProviderBadge } from './ProviderBadge'
import { Segmented } from './Segmented'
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
  const fallback = useMemo(() => formatMetricValue(metric), [metric])
  const exact = useMemo(() => formatMetricValueExact(metric), [metric])
  const exactLabel = metric.currency?.trim() && !isKnownCurrency(metric.currency) ? exact : undefined
  const secondary = seconds !== null ? formatResetDuration(seconds) : fallback

  if (metric.percent === null || metric.percent === undefined) {
    return (
      <div
        className="surface-card flex items-center justify-between gap-3 rounded-xl border border-line px-3 py-2 text-xs"
        style={{ background: palette.card }}
      >
        <span className="min-w-0 truncate font-semibold" style={{ color: palette.ink }}>
          {metric.label}
        </span>
        <span
          className="shrink-0 font-mono tabular-nums"
          style={{ color: palette.sub }}
          title={exactLabel}
          aria-label={exactLabel}
        >
          {secondary}
        </span>
      </div>
    )
  }

  return (
    <div
      className="surface-card flex items-center gap-2.5 rounded-xl border border-line px-3 py-2"
      style={{ background: palette.card }}
    >
      <FocusRingGauge percent={metric.percent} tone={metric.tone} size={52} />
      <div className="min-w-0 flex-1">
        <div className="truncate text-xs font-semibold" style={{ color: palette.ink }}>
          {metric.label}
        </div>
        <div
          className="truncate font-mono text-xs tabular-nums"
          style={{ color: palette.sub }}
          title={exactLabel}
          aria-label={exactLabel}
        >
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

function MiniTrendCard({
  trends,
  loading,
  palette,
  windowMinutes,
  onWindowChange,
}: {
  trends: TrendsResponse | null
  loading: boolean
  palette: ThemePalette
  windowMinutes: number
  onWindowChange: (minutes: number) => void
}) {
  const mode = trendModeFor(
    trends?.metric?.semantic,
    trends?.points.some((point) => point.balance !== null) ?? false,
  )
  const validPoints = useMemo(() => {
    const pts = trends?.points ?? []
    return pts.filter((p) => (mode === 'balance' ? p.balance !== null : p.percent !== null))
  }, [trends, mode])

  const width = 280
  const height = 74
  const pad = { top: 8, right: 6, bottom: 8, left: 6 }
  const plotW = width - pad.left - pad.right
  const plotH = height - pad.top - pad.bottom

  let lineD = ''
  let areaD = ''
  let statLeft = '—'
  let statRight = '—'
  let statLeftTitle: string | undefined
  let statRightTitle: string | undefined
  let y80: number | null = null
  let y95: number | null = null

  if (validPoints.length > 0) {
    const values = validPoints.map((p) => (mode === 'balance' ? (p.balance ?? 0) : (p.percent ?? 0)))
    const minVal = mode === 'percent' ? 0 : Math.min(...values)
    const maxVal = mode === 'percent' ? Math.max(100, ...values) : Math.max(...values)
    const spanY = Math.max(1e-6, maxVal - minVal)
    const tMin = validPoints[0].t
    const tMax = validPoints[validPoints.length - 1].t
    const spanT = Math.max(1, tMax - tMin)

    const coords = validPoints.map((point, index) => {
      const val = mode === 'balance' ? (point.balance ?? 0) : (point.percent ?? 0)
      const x =
        validPoints.length === 1
          ? pad.left + plotW / 2
          : pad.left + ((point.t - tMin) / spanT) * plotW
      const y = pad.top + (1 - (val - minVal) / spanY) * plotH
      return { x, y, val, index }
    })

    lineD = coords.map((c, idx) => `${idx === 0 ? 'M' : 'L'}${c.x.toFixed(1)} ${c.y.toFixed(1)}`).join(' ')
    if (coords.length > 1) {
      const first = coords[0]
      const last = coords[coords.length - 1]
      const baseline = pad.top + plotH
      areaD = `${lineD} L${last.x.toFixed(1)} ${baseline.toFixed(1)} L${first.x.toFixed(1)} ${baseline.toFixed(1)} Z`
    }

    if (mode === 'percent') {
      const avg = values.reduce((acc, v) => acc + v, 0) / values.length
      const peak = Math.max(...values)
      statLeft = `均值 ${Math.round(avg)}%`
      statRight = `峰值 ${Math.round(peak)}%`
      y80 = pad.top + (1 - (80 - minVal) / spanY) * plotH
      y95 = pad.top + (1 - (95 - minVal) / spanY) * plotH
    } else {
      const currency = trends?.metric?.currency || trends?.eta?.currency || 'CNY'
      const latest = values[values.length - 1]
      const unknownCurrency = !isKnownCurrency(currency)
      statLeft = `当前 ${formatMoney(latest, currency)}`
      statLeftTitle = unknownCurrency ? `当前 ${formatMoneyExact(latest, currency)}` : undefined
      statRight = trends?.eta
        ? `7日消耗 ${formatMoney(trends.eta.consumed7d, currency)}`
        : trendWindowTitle(windowMinutes)
      statRightTitle = trends?.eta && unknownCurrency
        ? `7日消耗 ${formatMoneyExact(trends.eta.consumed7d, currency)}`
        : undefined
    }
  }

  return (
    <div
      className="surface-card space-y-2 rounded-2xl border border-line p-3"
      style={{ background: palette.card }}
    >
      <div className="flex items-center justify-between gap-2">
        <span className="text-xs font-semibold" style={{ color: palette.ink }}>
          {trendWindowTitle(windowMinutes)}
        </span>
        <button
          type="button"
          onClick={() => navigateTo('trends')}
          className="text-xs font-medium hover:underline"
          style={{ color: palette.accent }}
        >
          完整趋势 →
        </button>
      </div>

      <Segmented
        ariaLabel="趋势区间"
        value={String(windowMinutes)}
        onChange={(value) => onWindowChange(Number(value))}
        options={INSPECTOR_TREND_WINDOWS.map((option) => ({
          value: String(option.minutes),
          label: option.label,
        }))}
      />

      {loading ? (
        <div
          className="h-[74px] animate-pulse rounded-xl"
          style={{ background: palette.tile }}
          aria-hidden="true"
        />
      ) : validPoints.length < 2 ? (
        <div
          className="flex h-[68px] items-center justify-center rounded-xl border border-line text-xs"
          style={{ background: palette.tile, color: palette.sub }}
        >
          该区间暂无足够采样点
        </div>
      ) : (
        <>
          <div
            className="overflow-hidden rounded-xl border border-line px-1 py-1"
            style={{ background: palette.tile }}
          >
            <svg
              viewBox={`0 0 ${width} ${height}`}
              className="h-[74px] w-full"
              role="img"
              aria-label={`${trendWindowTitle(windowMinutes)}迷你趋势图`}
            >
              {y80 !== null ? (
                <line
                  x1={pad.left}
                  x2={width - pad.right}
                  y1={y80}
                  y2={y80}
                  stroke="#C9831B"
                  strokeWidth={1}
                  strokeDasharray="4 3"
                  opacity={0.7}
                />
              ) : null}
              {y95 !== null ? (
                <line
                  x1={pad.left}
                  x2={width - pad.right}
                  y1={y95}
                  y2={y95}
                  stroke="#D94B4B"
                  strokeWidth={1}
                  strokeDasharray="4 3"
                  opacity={0.75}
                />
              ) : null}
              {areaD ? <path d={areaD} fill={palette.accent} opacity={0.14} /> : null}
              <path
                d={lineD}
                fill="none"
                stroke={palette.accent}
                strokeWidth={2}
                strokeLinecap="round"
                strokeLinejoin="round"
              />
            </svg>
          </div>
          <div
            className="flex items-center justify-between font-mono text-xs tabular-nums"
            style={{ color: palette.sub }}
          >
            <span title={statLeftTitle} aria-label={statLeftTitle}>{statLeft}</span>
            <span title={statRightTitle} aria-label={statRightTitle}>{statRight}</span>
          </div>
        </>
      )}
    </div>
  )
}

function eventDotColor(event: AccountEvent): string {
  if (event.severity === 'critical' || event.kind === 'unauthorized') return 'var(--mt-crit)'
  if (event.severity === 'warning' || event.kind === 'rate_limited') return 'var(--mt-warn)'
  return 'var(--mt-ok)'
}

function RecentEventsCard({
  events,
  palette,
}: {
  events: AccountEvent[]
  palette: ThemePalette
}) {
  return (
    <div
      className="surface-card space-y-2 rounded-2xl border border-line p-3"
      style={{ background: palette.card }}
    >
      <div className="text-xs font-semibold" style={{ color: palette.ink }}>
        最近事件
      </div>
      {events.length === 0 ? (
        <div className="text-xs" style={{ color: palette.sub }}>
          近 7 日暂无异常或告警事件
        </div>
      ) : (
        <div className="divide-y divide-line">
          {events.slice(0, 4).map((event) => (
            <div key={event.id} className="flex items-start gap-2.5 py-2 first:pt-0 last:pb-0">
              <StatusDot color={eventDotColor(event)} size={7} className="mt-1.5" />
              <div className="min-w-0 flex-1">
                <div className="flex items-baseline justify-between gap-2 text-xs">
                  <span className="truncate font-semibold" style={{ color: palette.ink }}>
                    {event.title}
                  </span>
                  <span
                    className="shrink-0 font-mono text-xs tabular-nums"
                    style={{ color: palette.muted }}
                  >
                    {formatDateTime(event.timestamp)}
                  </span>
                </div>
                {event.detail ? (
                  <div className="mt-0.5 break-words text-xs" style={{ color: palette.sub }}>
                    {event.detail}
                  </div>
                ) : null}
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  )
}

export interface InspectorPanelProps {
  account: AccountSummary | null
  onCollapse?: () => void
  onClose?: () => void
  className?: string
  translucent?: boolean
}

export function InspectorPanel({
  account,
  onCollapse,
  onClose,
  className = '',
  translucent = false,
}: InspectorPanelProps) {
  const { palette, mode } = useTheme()
  const { refresh, refreshing, cooldownSeconds, refreshNotice } = useSummary()
  const [detail, setDetail] = useState<AccountDetail | null>(null)
  const [trends, setTrends] = useState<TrendsResponse | null>(null)
  const [trendsLoading, setTrendsLoading] = useState(false)
  const [trendWindowMinutes, setTrendWindowMinutes] = useState(DEFAULT_INSPECTOR_WINDOW_MINUTES)
  const [error, setError] = useState<string | null>(null)

  const accountId = account?.id ?? null
  const cooldownRemaining = useCountdown(detail?.cooldownUntil ?? account?.cooldownUntil ?? null)

  useEffect(() => {
    if (!accountId) {
      setDetail(null)
      setTrends(null)
      setError(null)
      setTrendsLoading(false)
      return
    }
    const controller = new AbortController()
    setDetail(null)
    setTrends(null)
    setError(null)
    setTrendsLoading(true)

    api
      .getAccount(accountId, controller.signal)
      .then((next) => {
        if (!controller.signal.aborted) setDetail(next)
      })
      .catch((cause: unknown) => {
        if (controller.signal.aborted) return
        if (cause instanceof DOMException && cause.name === 'AbortError') return
        setError(describeApiError(cause))
      })

    api
      .getTrends({ accountId, windowMinutes: trendWindowMinutes }, controller.signal)
      .then((next) => {
        if (!controller.signal.aborted) setTrends(next)
      })
      .catch(() => {
        if (!controller.signal.aborted) setTrends(null)
      })
      .finally(() => {
        if (!controller.signal.aborted) setTrendsLoading(false)
      })

    return () => {
      controller.abort()
    }
  }, [accountId, trendWindowMinutes])

  const collapseBar = onCollapse ? (
    <div className="flex items-center justify-between gap-2 border-b border-line px-3 py-2">
      <button
        type="button"
        onClick={onCollapse}
        data-testid="inspector-collapse-toggle"
        aria-label="收起详情侧边栏"
        title="收起详情侧边栏"
        className="inline-flex h-7 shrink-0 items-center gap-1.5 rounded-lg border border-line bg-card px-2.5 text-xs font-medium transition-colors hover:border-[var(--mt-border-strong)] hover:bg-tile"
        style={{ color: palette.ink }}
      >
        <Icon name="panelRightClose" size={15} />
        <span>收起详情</span>
      </button>
      <span className="type-eyebrow truncate">账户详情</span>
    </div>
  ) : null

  if (!account) {
    return (
      <aside
        aria-label="账户详情检查器"
        className={`flex flex-col border-line ${translucent ? '' : 'surface-sidebar'} ${className}`}
        style={{ background: translucent ? 'transparent' : palette.sidebar }}
      >
        {collapseBar}
        <div className="flex flex-1 items-center justify-center p-4 text-xs" style={{ color: palette.sub }}>
          选择账户查看详情
        </div>
      </aside>
    )
  }

  const data = detail ?? account
  const isDisabled = data.enabled === false || data.healthStatus === 'disabled'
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
  const recentEvents = detail?.recentEvents ?? []
  const refreshDisabled = isDisabled || refreshing || (cooldownSeconds !== null && cooldownSeconds > 0)

  return (
    <aside
      aria-label="账户详情检查器"
      className={`flex min-h-0 flex-col border-line ${translucent ? '' : 'surface-sidebar'} ${className}`}
      style={{ background: translucent ? 'transparent' : palette.sidebar }}
    >
      {collapseBar}
      <div className="flex items-start justify-between gap-2.5 border-b border-line px-4 py-3">
        <div className="flex min-w-0 items-center gap-2.5">
          <ProviderBadge providerId={data.providerId} />
          <div className="min-w-0">
            <div className="truncate text-sm font-bold" style={{ color: palette.ink }}>
              {data.name}
            </div>
            <div className="truncate font-mono text-xs tabular-nums" style={{ color: palette.sub }}>
              {providerLabel(data.providerId)} · {data.keyMasked ?? '—'}
            </div>
          </div>
        </div>
        {onClose && !onCollapse ? (
          <button
            type="button"
            onClick={onClose}
            aria-label="关闭"
            className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-lg border border-line hover:bg-tile"
            style={{ background: palette.card, color: palette.sub }}
          >
            <Icon name="close" size={14} />
          </button>
        ) : null}
      </div>

      <div className="min-h-0 flex-1 space-y-3 overflow-y-auto p-3.5">
        {data.autoPaused ? (
          <div
            className="space-y-2 rounded-2xl border p-3 text-xs"
            style={{
              background: 'var(--mt-crit-soft)',
              borderColor: 'rgba(217, 75, 75, 0.30)',
              color: palette.ink,
            }}
          >
            <div className="flex items-center gap-1.5 font-semibold" style={{ color: 'var(--mt-crit)' }}>
              <Icon name="warning" size={14} />
              <span>已触发 401 自动熔断</span>
            </div>
            <div className="break-words" style={{ color: palette.sub }}>
              {data.pauseReason || data.lastError || '上游返回认证失效，已暂停后台自动同步。'}
            </div>
            <button
              type="button"
              onClick={() => navigateTo('credentials')}
              className="rounded-lg px-2.5 py-1 text-xs font-semibold"
              style={{ background: palette.accent, color: palette.accentFg }}
            >
              前往凭证管理修复 →
            </button>
          </div>
        ) : null}

        {cooldownRemaining !== null && cooldownRemaining > 0 ? (
          <div
            className="space-y-1.5 rounded-2xl border p-3 text-xs"
            style={{
              background: 'var(--mt-warn-soft)',
              borderColor: 'rgba(201, 131, 27, 0.28)',
              color: palette.ink,
            }}
          >
            <div
              className="flex items-center justify-between gap-2 font-semibold"
              style={{ color: 'var(--mt-warn)' }}
            >
              <span className="inline-flex items-center gap-1.5">
                <Icon name="clock" size={14} />
                <span>429 限流退避中</span>
              </span>
              <span className="font-mono tabular-nums">{formatResetDuration(cooldownRemaining)}</span>
            </div>
            <div style={{ color: palette.sub }}>
              退避期间已保留最近一次有效快照，倒计时结束后自动恢复采集。
            </div>
          </div>
        ) : null}

        {isDisabled ? (
          <div
            className="space-y-2 rounded-2xl border border-line p-3 text-xs"
            style={{ background: palette.tile, color: palette.sub }}
          >
            <div className="font-semibold" style={{ color: palette.ink }}>
              凭证已停用
            </div>
            <div>已暂停后台调度采集且不计入告警统计。</div>
            <button
              type="button"
              onClick={() => navigateTo('credentials')}
              className="font-semibold hover:underline"
              style={{ color: palette.accent }}
            >
              前往凭证管理启用 →
            </button>
          </div>
        ) : null}

        <div className="surface-card space-y-1.5 rounded-2xl border border-line p-3" style={{ background: palette.card }}>
          <div className="flex items-center justify-between text-xs">
            <span style={{ color: palette.sub }}>状态</span>
            <span className="inline-flex items-center gap-1.5 font-medium" style={{ color: palette.ink }}>
              <StatusDot color={statusColor} />
              {healthLabel(data.healthStatus)}
            </span>
          </div>
          {data.refreshIntervalSec ? (
            <InfoRow label="采集周期">
              <span className="font-mono tabular-nums">{Math.round(data.refreshIntervalSec / 60)}m</span>
            </InfoRow>
          ) : null}
          {uptime !== null ? (
            <InfoRow label="24h 可用率">
              <span className="font-mono tabular-nums">{uptime.toFixed(1)}%</span>
            </InfoRow>
          ) : null}
          {data.fetchedAt ? (
            <InfoRow label="最近同步">
              <span className="font-mono tabular-nums">{formatDateTime(data.fetchedAt)}</span>
            </InfoRow>
          ) : null}
          {cooldownRemaining !== null && cooldownRemaining > 0 ? (
            <InfoRow label="退避剩余">
              <span className="font-mono tabular-nums">{formatResetDuration(cooldownRemaining)}</span>
            </InfoRow>
          ) : null}
        </div>

        <MiniTrendCard
          trends={trends}
          loading={trendsLoading}
          palette={palette}
          windowMinutes={trendWindowMinutes}
          onWindowChange={setTrendWindowMinutes}
        />

        {data.metrics.length > 0 ? (
          <div className="space-y-2">
            {data.metrics.map((metric) => (
              <MetricRow key={metric.id} metric={metric} />
            ))}
          </div>
        ) : null}

        {data.planName || data.subscriptionEndAt || region || baseURL || models.length > 0 ? (
          <div className="surface-card space-y-1.5 rounded-2xl border border-line p-3" style={{ background: palette.card }}>
            {data.planName ? <InfoRow label="套餐">{data.planName}</InfoRow> : null}
            {data.subscriptionEndAt ? (
              <InfoRow label="到期">
                <span className="font-mono tabular-nums">{formatDate(data.subscriptionEndAt)}</span>
              </InfoRow>
            ) : null}
            {region ? <InfoRow label="区域">{region}</InfoRow> : null}
            {baseURL ? <InfoRow label="地址">{baseURL}</InfoRow> : null}
            {models.length > 0 ? <InfoRow label="模型">{modelsLabel}</InfoRow> : null}
          </div>
        ) : null}

        <RecentEventsCard events={recentEvents} palette={palette} />

        {data.lastError ? (
          <div
            className="break-words rounded-xl border p-2.5 text-xs"
            style={{
              borderColor: 'rgba(217, 75, 75, 0.30)',
              background: 'var(--mt-crit-soft)',
              color: 'var(--mt-crit)',
            }}
          >
            {data.lastError}
          </div>
        ) : null}
        {error ? (
          <div className="break-words text-xs" style={{ color: 'var(--mt-crit)' }}>
            {error}
          </div>
        ) : null}

        <button
          type="button"
          onClick={() => void refresh(data.id)}
          disabled={refreshDisabled}
          className="w-full rounded-xl px-3 py-2 text-xs font-semibold tabular-nums transition-opacity disabled:opacity-50"
          style={{ background: palette.accent, color: palette.accentFg }}
        >
          {isDisabled
            ? '凭证已停用（不可刷新）'
            : refreshing
              ? '刷新中'
              : cooldownSeconds !== null && cooldownSeconds > 0
                ? `${cooldownSeconds}s`
                : '立即刷新'}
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
