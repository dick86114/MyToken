import {
  useMemo,
  useRef,
  type DragEvent as ReactDragEvent,
  type MouseEvent as ReactMouseEvent,
  type PointerEvent as ReactPointerEvent,
  type ReactNode,
} from 'react'
import { providerLabel } from '../api/providers'
import type { AccountSummary, UsageMetric } from '../api/types'
import type { CardDensity, ResolvedMode, ThemePalette } from '../theme/palettes'
import { useCountdown } from '../hooks/useCountdown'
import {
  formatMetricValue,
  formatMetricValueExact,
  formatMoney,
  formatMoneyExact,
  isKnownCurrency,
} from '../utils/format'
import { healthColor, healthLabel } from '../utils/health'
import { compactVisibleMetrics } from '../utils/metricVisibility'
import { formatFullDateTime, formatResetDuration, formatSyncTime, type Timestamp } from '../utils/time'
import { clampPercent, FocusRingGaugeView } from './FocusRingGauge'
import { Icon } from './Icons'
import { MetricProgressBarView } from './MetricProgressBar'
import { ProviderBadge } from './ProviderBadge'
import { StatusDot } from './StatusDot'

const CLICK_SUPPRESS_AFTER_DRAG_MS = 300
const DRAG_DISTANCE_THRESHOLD_PX = 6
const DEFAULT_RING_SIZE = 52
/** Compact CommandCode cells shrink the ring so the row stays 70px tall. */
export const COMPACT_VERTICAL_RING_SIZE = 36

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
  if (account.providerId === 'grsai') {
    const unit =
      account.balance?.currency?.trim() ||
      account.metrics.find((metric) => metric.currency?.trim())?.currency?.trim() ||
      '积分'
    return `${providerLabel(account.providerId)} · ${unit}`
  }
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

function MetricText({
  metric,
  palette,
  vertical = false,
}: {
  metric: UsageMetric
  palette: ThemePalette
  vertical?: boolean
}) {
  const target = useMemo(() => metricResetTarget(metric), [metric])
  const fallback = useMemo(() => formatMetricValue(metric), [metric])
  const exact = useMemo(() => formatMetricValueExact(metric), [metric])
  const exactLabel = metric.currency?.trim() && !isKnownCurrency(metric.currency) ? exact : undefined
  return (
    <div className={vertical ? 'w-full min-w-0' : 'min-w-0 flex-1'}>
      <div
        className={`truncate font-semibold ${vertical ? 'text-[10px] leading-[13px]' : 'text-xs'}`}
        style={{ color: palette.ink }}
      >
        {metric.label}
      </div>
      <div
        className={`truncate font-mono tabular-nums ${
          vertical ? 'text-[10px] leading-[13px]' : 'text-xs'
        }`}
        style={{ color: palette.sub }}
        title={exactLabel}
        aria-label={exactLabel}
      >
        <MetricSecondary target={target} fallback={fallback} />
      </div>
    </div>
  )
}

/** Compact percent cell: ring + text horizontally, or ring over text on CommandCode. */
function RingMetricCell({
  metric,
  palette,
  vertical,
}: {
  metric: UsageMetric
  palette: ThemePalette
  vertical: boolean
}) {
  return (
    <div
      className={`surface-tile metric-cell ${
        vertical
          ? 'metric-cell-vertical flex min-w-0 flex-col items-center justify-center gap-0.5 rounded-xl border border-line px-1.5 py-0.5 text-center'
          : 'metric-cell-horizontal flex min-w-0 items-center gap-2 rounded-xl border border-line px-2.5 py-2'
      }`}
      style={{ background: palette.tile }}
      data-metric-cell={vertical ? 'vertical' : 'horizontal'}
    >
      <FocusRingGaugeView
        percent={metric.percent}
        tone={metric.tone}
        palette={palette}
        size={vertical ? COMPACT_VERTICAL_RING_SIZE : DEFAULT_RING_SIZE}
      />
      <MetricText metric={metric} palette={palette} vertical={vertical} />
    </div>
  )
}

/** Full percent cell: macOS-style label row, progress bar and reset row. */
function ProgressMetricCell({
  metric,
  palette,
}: {
  metric: UsageMetric
  palette: ThemePalette
}) {
  const target = useMemo(() => metricResetTarget(metric), [metric])
  const fallback = useMemo(() => formatMetricValue(metric), [metric])
  const exact = useMemo(() => formatMetricValueExact(metric), [metric])
  const exactLabel = metric.currency?.trim() && !isKnownCurrency(metric.currency) ? exact : undefined
  const rounded = Math.round(clampPercent(metric.percent))
  return (
    <div
      className="surface-tile metric-cell metric-progress-cell flex min-w-0 flex-col gap-1.5 rounded-xl border border-line px-2.5 py-2"
      style={{ background: palette.tile }}
      data-metric-cell="progress"
    >
      <div className="flex min-w-0 items-baseline justify-between gap-2">
        <span className="truncate text-xs font-semibold" style={{ color: palette.ink }}>
          {metric.label}
        </span>
        <span
          className="shrink-0 font-mono text-xs font-semibold tabular-nums"
          style={{ color: palette.ink }}
          data-metric-percent
        >
          {rounded}%
        </span>
      </div>
      <MetricProgressBarView
        percent={metric.percent}
        palette={palette}
        tone={metric.tone}
        ariaLabel={`${metric.label} ${rounded}%`}
      />
      <div
        className="flex min-w-0 items-center gap-1 font-mono text-xs tabular-nums"
        style={{ color: palette.sub }}
      >
        <Icon name="clock" size={11} className="shrink-0 opacity-75" />
        <span className="truncate" title={exactLabel} aria-label={exactLabel}>
          {target !== null ? '重置 ' : ''}
          <MetricSecondary target={target} fallback={fallback} />
        </span>
      </div>
    </div>
  )
}

function MetricCell({
  metric,
  palette,
  density,
  vertical = false,
}: {
  metric: UsageMetric
  palette: ThemePalette
  density: CardDensity
  vertical?: boolean
}) {
  if (metric.percent === null || metric.percent === undefined) {
    return (
      <div
        className="surface-tile metric-cell flex min-w-0 items-center gap-2 rounded-xl border border-line px-2.5 py-2"
        style={{ background: palette.tile }}
        data-metric-cell="text"
      >
        <MetricText metric={metric} palette={palette} />
      </div>
    )
  }
  if (density === 'compact') {
    return <RingMetricCell metric={metric} palette={palette} vertical={vertical} />
  }
  return <ProgressMetricCell metric={metric} palette={palette} />
}

function ValueStatTile({
  metric,
  palette,
}: {
  metric: UsageMetric
  palette: ThemePalette
}) {
  const formatted = useMemo(() => formatMetricValue(metric), [metric])
  const exact = useMemo(() => formatMetricValueExact(metric), [metric])
  const exactLabel = metric.currency?.trim() && !isKnownCurrency(metric.currency) ? exact : undefined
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
        title={exactLabel}
        aria-label={exactLabel}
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

export interface AccountCardDragProps {
  draggable?: boolean
  dragging?: boolean
  dropTarget?: boolean
  dropPosition?: 'before' | 'after' | null
  onDragStart?: (event: ReactDragEvent<HTMLButtonElement>) => void
  onDragOver?: (event: ReactDragEvent<HTMLButtonElement>) => void
  onDragLeave?: (event: ReactDragEvent<HTMLButtonElement>) => void
  onDrop?: (event: ReactDragEvent<HTMLButtonElement>) => void
  onDragEnd?: (event: ReactDragEvent<HTMLButtonElement>) => void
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
  /** HTML5 drag-reorder wiring; only honoured on interactive cards. */
  drag?: AccountCardDragProps
}

export function AccountCard({
  account,
  palette,
  mode,
  density,
  selected = false,
  onSelect,
  interactive = true,
  drag,
}: AccountCardProps) {
  const compact = density === 'compact'
  const compactVertical = compact && account.providerId === 'commandCode'
  const dragEnabled = interactive && Boolean(drag?.draggable)
  const draggedRef = useRef(false)
  const suppressClickUntilRef = useRef(0)
  const pointerDownRef = useRef<{ x: number; y: number } | null>(null)
  const disabled = account.enabled === false || account.healthStatus === 'disabled'
  const subtitle = accountSubtitle(account)
  const statusColor = healthColor(account.healthStatus, mode)
  const visibleMetrics = compact ? compactVisibleMetrics(account) : account.metrics
  const percentMetrics = visibleMetrics.filter(
    (metric) => metric.percent !== null && metric.percent !== undefined,
  )
  const secondaryMetrics = visibleMetrics.filter(
    (metric) => metric.percent === null || metric.percent === undefined,
  )
  const primaryMetric = percentMetrics[0] ?? visibleMetrics[0] ?? null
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
    const balanceExact = formatMoneyExact(account.balance.amount, account.balance.currency)
    const balanceExactLabel = isKnownCurrency(account.balance.currency) ? undefined : balanceExact
    body = (
      <div className="balance-block pt-0.5">
        <div
          className="type-display font-mono tabular-nums"
          style={{ color: disabled ? palette.sub : healthColor('normal', mode) }}
          title={balanceExactLabel}
          aria-label={balanceExactLabel}
        >
          {formatMoney(account.balance.amount, account.balance.currency)}
        </div>
        <div className="min-w-0">
          {!compact && account.balance.composition ? (
            <div
              className="mt-1 truncate text-xs"
              style={{ color: palette.sub }}
              title={balanceExactLabel}
            >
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
          <MetricCell
            metric={primaryMetric}
            palette={palette}
            density={density}
            vertical={compactVertical}
          />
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
      displayedPercent.length === 0 && visibleMetrics.length > 0
        ? [visibleMetrics[0]]
        : []
    const gaugeItems = displayedPercent.length > 0 ? displayedPercent : fallbackOnly
    const verticalCells = compactVertical && gaugeItems.some((metric) => metric.percent != null)
    const gaugeGridClass = `${metricGridClass(gaugeItems.length)}${
      verticalCells ? ' metric-vertical' : ''
    }`

    body =
      gaugeItems.length > 0 || displayedSecondary.length > 0 ? (
        <div className="space-y-2">
          {gaugeItems.length > 0 ? (
            <div className={gaugeGridClass}>
              {gaugeItems.map((metric) => (
                <MetricCell
                  key={metric.id}
                  metric={metric}
                  palette={palette}
                  density={density}
                  vertical={compactVertical}
                />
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

  const handlePointerDown = (event: ReactPointerEvent<HTMLButtonElement>) => {
    if (event.button !== 0) return
    pointerDownRef.current = { x: event.clientX, y: event.clientY }
  }

  const handleClick = (event: ReactMouseEvent<HTMLButtonElement>) => {
    const down = pointerDownRef.current
    pointerDownRef.current = null
    if (dragEnabled && (draggedRef.current || Date.now() < suppressClickUntilRef.current)) {
      event.preventDefault()
      event.stopPropagation()
      return
    }
    if (
      dragEnabled &&
      event.detail > 0 &&
      down &&
      (Math.abs(event.clientX - down.x) > DRAG_DISTANCE_THRESHOLD_PX ||
        Math.abs(event.clientY - down.y) > DRAG_DISTANCE_THRESHOLD_PX)
    ) {
      return
    }
    onSelect(account)
  }

  const handleDragStart = (event: ReactDragEvent<HTMLButtonElement>) => {
    draggedRef.current = true
    drag?.onDragStart?.(event)
  }

  const handleDragEnd = (event: ReactDragEvent<HTMLButtonElement>) => {
    draggedRef.current = false
    suppressClickUntilRef.current = Date.now() + CLICK_SUPPRESS_AFTER_DRAG_MS
    drag?.onDragEnd?.(event)
  }

  const handleDrop = (event: ReactDragEvent<HTMLButtonElement>) => {
    suppressClickUntilRef.current = Date.now() + CLICK_SUPPRESS_AFTER_DRAG_MS
    drag?.onDrop?.(event)
  }

  const dragClass = dragEnabled
    ? [
        'is-draggable',
        drag?.dragging ? 'is-dragging' : '',
        drag?.dropTarget ? 'is-drop-target' : '',
        drag?.dropTarget && drag?.dropPosition === 'before' ? 'drop-before' : '',
        drag?.dropTarget && drag?.dropPosition === 'after' ? 'drop-after' : '',
      ]
        .filter(Boolean)
        .join(' ')
    : ''
  const cardClass = `account-card flex w-full min-w-0 flex-col justify-between gap-2.5 rounded-2xl border p-3.5 text-left ${
    disabled ? 'opacity-80' : ''
  } ${
    interactive
      ? 'cursor-pointer focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent'
      : ''
  } ${dragClass}`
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
      <div
        data-account-id={account.id}
        className={cardClass}
        style={cardStyle}
        title={healthLabel(account.healthStatus)}
      >
        {content}
      </div>
    )
  }
  return (
    <button
      type="button"
      data-account-id={account.id}
      onClick={handleClick}
      onPointerDown={dragEnabled ? handlePointerDown : undefined}
      draggable={dragEnabled ? true : undefined}
      data-dragging={dragEnabled && drag?.dragging ? 'true' : undefined}
      data-drop-target={dragEnabled && drag?.dropTarget ? 'true' : undefined}
      data-drop-position={
        dragEnabled && drag?.dropTarget && drag?.dropPosition ? drag.dropPosition : undefined
      }
      {...(dragEnabled
        ? {
            onDragStart: handleDragStart,
            onDragOver: (event: ReactDragEvent<HTMLButtonElement>) => drag?.onDragOver?.(event),
            onDragLeave: (event: ReactDragEvent<HTMLButtonElement>) => drag?.onDragLeave?.(event),
            onDrop: handleDrop,
            onDragEnd: handleDragEnd,
          }
        : {})}
      aria-pressed={selected}
      title={healthLabel(account.healthStatus)}
      className={cardClass}
      style={cardStyle}
    >
      {content}
    </button>
  )
}
