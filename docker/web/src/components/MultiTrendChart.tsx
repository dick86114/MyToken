import { useEffect, useId, useRef, useState, type PointerEvent, type RefObject } from 'react'
import type { TrendAccountSeries, TrendPoint, TrendReferenceLine } from '../api/types'
import type { ResolvedMode, ThemePalette } from '../theme/palettes'
import {
  formatMoney,
  formatMoneyCompactWithUnit,
  formatMoneyExact,
  isKnownCurrency,
} from '../utils/format'
import { HEALTH_CRITICAL_COLOR, HEALTH_WARNING_COLOR } from '../utils/health'
import { nearestPointAtTime, seriesColorFor, splitTrendSegments } from '../utils/trends'
import { ProviderBadge } from './ProviderBadge'

const FONT_FAMILY = 'ui-monospace, SFMono-Regular, "SF Mono", Menlo, monospace'
const FONT_SIZE = 12

interface Coordinate {
  x: number
  y: number
}

function useContainerWidth(): [RefObject<HTMLDivElement>, number] {
  const ref = useRef<HTMLDivElement>(null)
  const [width, setWidth] = useState(720)

  useEffect(() => {
    const el = ref.current
    if (!el) return
    const update = () => setWidth(Math.max(280, Math.floor(el.clientWidth)))
    update()
    if (typeof ResizeObserver === 'undefined') {
      window.addEventListener('resize', update)
      return () => window.removeEventListener('resize', update)
    }
    const observer = new ResizeObserver(update)
    observer.observe(el)
    return () => observer.disconnect()
  }, [])

  return [ref, width]
}

function linePath(coords: Coordinate[]): string {
  return coords
    .map((pt, idx) => `${idx === 0 ? 'M' : 'L'}${pt.x.toFixed(1)} ${pt.y.toFixed(1)}`)
    .join(' ')
}

function areaPath(coords: Coordinate[], baseline: number): string {
  if (coords.length < 2) return ''
  const first = coords[0]
  const last = coords[coords.length - 1]
  return `${linePath(coords)} L${last.x.toFixed(1)} ${baseline.toFixed(1)} L${first.x.toFixed(1)} ${baseline.toFixed(1)} Z`
}

function formatAxisTime(unix: number, span: number): string {
  const date = new Date(unix * 1000)
  if (span <= 48 * 3600) {
    return `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`
  }
  return `${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`
}

function formatTooltipTime(unix: number, span: number): string {
  const date = new Date(unix * 1000)
  const hh = String(date.getHours()).padStart(2, '0')
  const mm = String(date.getMinutes()).padStart(2, '0')
  if (span <= 24 * 3600) return `${hh}:${mm}`
  const mo = String(date.getMonth() + 1).padStart(2, '0')
  const dd = String(date.getDate()).padStart(2, '0')
  return `${mo}-${dd} ${hh}:${mm}`
}

function referenceColor(value: number): string {
  if (value >= 95) return HEALTH_CRITICAL_COLOR
  if (value >= 80) return HEALTH_WARNING_COLOR
  return '#64748B'
}

export interface MultiTrendSeriesItem {
  series: TrendAccountSeries
  colorIndex: number
}

export interface MultiTrendChartProps {
  items: MultiTrendSeriesItem[]
  referenceLines?: TrendReferenceLine[]
  from: number
  to: number
  height?: number
  hoveredId?: string | null
  focusedIds?: string[]
  palette: ThemePalette
  mode: ResolvedMode
  onSelectAccount?: (accountId: string) => void
}

interface HoverRow {
  accountId: string
  providerId: string
  name: string
  color: string
  value: number
  formatted: string
  exactLabel?: string
  point: TrendPoint
  y: number
}

export function MultiTrendChart({
  items,
  referenceLines = [],
  from,
  to,
  height = 356,
  hoveredId = null,
  focusedIds = [],
  palette,
  mode,
  onSelectAccount,
}: MultiTrendChartProps) {
  const uid = useId().replace(/:/g, '')
  const [containerRef, width] = useContainerWidth()
  const [pointerX, setPointerX] = useState<number | null>(null)

  const pad = { top: 20, right: 16, bottom: 28, left: 48 }
  const plotWidth = Math.max(40, width - pad.left - pad.right)
  const plotHeight = Math.max(80, height - pad.top - pad.bottom)

  const hasQuota = items.some((item) => item.series.metric?.semantic !== 'balance')
  const domainMin = to > from ? from : Math.floor(Date.now() / 1000) - 3600
  const domainMax = to > from ? to : domainMin + 3600
  const span = Math.max(1, domainMax - domainMin)

  let yMin = 0
  let yMax = 100
  let yTicks: number[] = [0, 25, 50, 75, 100]
  let currency = ''

  if (hasQuota) {
    let highest = 100
    for (const { series } of items) {
      if (series.metric?.semantic === 'balance') continue
      for (const point of series.points) {
        const val = point.maxPercent ?? point.percent
        if (val !== null && val > highest) highest = val
      }
    }
    for (const ref of referenceLines) {
      if (ref.value > highest) highest = ref.value
    }
    yMax = Math.max(100, Math.ceil(highest / 10) * 10)
    yTicks = yMax > 100 ? [0, 50, 100, yMax] : [0, 25, 50, 75, 100]
  } else {
    const vals: number[] = []
    for (const { series } of items) {
      if (!currency && series.currency) currency = series.currency
      for (const pt of series.points) {
        if (pt.balance !== null) vals.push(pt.balance)
      }
    }
    const low = vals.length > 0 ? Math.min(...vals) : 0
    const high = vals.length > 0 ? Math.max(...vals) : 100
    const delta = Math.max(1, high - low)
    yMin = Math.max(0, low - delta * 0.1)
    yMax = high + delta * 0.1
    yTicks = [yMin, (yMin + yMax) / 2, yMax]
  }

  const xScale = (t: number) => pad.left + ((t - domainMin) / span) * plotWidth
  const yScale = (val: number) =>
    pad.top + (1 - (val - yMin) / Math.max(1e-9, yMax - yMin)) * plotHeight
  const baseline = yScale(yMin)

  const activeFocusSet = new Set(focusedIds)
  const visibleItems = items.filter((item) =>
    activeFocusSet.size > 0 ? activeFocusSet.has(item.series.account.id) : true,
  )

  const xTickCount = width < 480 ? 4 : 5
  const xTicks = Array.from(
    { length: xTickCount },
    (_, idx) => domainMin + (span * idx) / (xTickCount - 1),
  )

  const maxDeltaSec = Math.max(300, Math.round(span / 18))
  const clampedPointerX =
    pointerX !== null ? Math.max(pad.left, Math.min(pad.left + plotWidth, pointerX)) : null
  const hoverUnix =
    clampedPointerX !== null
      ? Math.round(domainMin + ((clampedPointerX - pad.left) / plotWidth) * span)
      : null

  const hoverRows: HoverRow[] = []
  let snappedUnix = hoverUnix
  if (hoverUnix !== null) {
    let bestDist = Infinity
    for (const { series, colorIndex } of visibleItems) {
      const point = nearestPointAtTime(series.points, hoverUnix, maxDeltaSec)
      if (!point) continue
      const isBalance = series.metric?.semantic === 'balance'
      const rawVal = isBalance ? point.balance : point.percent
      if (rawVal === null) continue
      const dist = Math.abs(point.t - hoverUnix)
      if (dist < bestDist) {
        bestDist = dist
        snappedUnix = point.t
      }
      const color = seriesColorFor(colorIndex, mode)
      const unknownBalanceCurrency = isBalance && !isKnownCurrency(series.currency)
      hoverRows.push({
        accountId: series.account.id,
        providerId: series.account.providerId,
        name: series.account.name,
        color,
        value: rawVal,
        formatted: isBalance
          ? unknownBalanceCurrency
            ? formatMoneyCompactWithUnit(rawVal, series.currency)
            : formatMoney(rawVal, series.currency)
          : `${Math.round(rawVal)}%`,
        exactLabel: unknownBalanceCurrency
          ? formatMoneyExact(rawVal, series.currency)
          : undefined,
        point,
        y: yScale(rawVal),
      })
    }
    hoverRows.sort((a, b) => b.value - a.value)
  }

  const crosshairX =
    snappedUnix !== null
      ? Math.max(pad.left, Math.min(pad.left + plotWidth, xScale(snappedUnix)))
      : clampedPointerX

  const updatePointer = (event: PointerEvent<SVGSVGElement>) => {
    const rect = event.currentTarget.getBoundingClientRect()
    const scaleX = rect.width > 0 ? width / rect.width : 1
    const localX = (event.clientX - rect.left) * scaleX
    if (localX < pad.left - 12 || localX > pad.left + plotWidth + 12) {
      setPointerX(null)
      return
    }
    setPointerX(localX)
  }

  const showRightTooltip = crosshairX !== null && crosshairX < width * 0.56

  return (
    <div ref={containerRef} className="relative w-full select-none">
      <svg
        width={width}
        height={height}
        viewBox={`0 0 ${width} ${height}`}
        role="img"
        aria-label="全部在用凭证多曲线趋势图"
        className="block touch-pan-y"
        onPointerMove={updatePointer}
        onPointerDown={updatePointer}
        onPointerLeave={() => setPointerX(null)}
      >
        <defs>
          {visibleItems.map(({ series, colorIndex }) => {
            const color = seriesColorFor(colorIndex, mode)
            const gradId = `${uid}-area-${series.account.id.replace(/[^a-zA-Z0-9_-]/g, '')}`
            return (
              <linearGradient key={gradId} id={gradId} x1="0" y1="0" x2="0" y2="1">
                <stop offset="0%" stopColor={color} stopOpacity={mode === 'dark' ? 0.24 : 0.18} />
                <stop offset="100%" stopColor={color} stopOpacity={0.01} />
              </linearGradient>
            )
          })}
        </defs>

        {/* Horizontal grid lines */}
        {yTicks.map((tick) => (
          <g key={`y-${tick}`}>
            <line
              x1={pad.left}
              x2={pad.left + plotWidth}
              y1={yScale(tick)}
              y2={yScale(tick)}
              stroke={palette.border}
              strokeWidth={1}
            />
            <text
              x={pad.left - 8}
              y={yScale(tick) + 4}
              textAnchor="end"
              fontFamily={FONT_FAMILY}
              fontSize={FONT_SIZE}
              fill={palette.sub}
              style={{ fontVariantNumeric: 'tabular-nums' }}
            >
              {hasQuota ? `${tick}%` : formatMoney(tick, currency, { trimZero: true })}
            </text>
          </g>
        ))}

        {/* 80% / 95% threshold reference lines */}
        {hasQuota
          ? referenceLines.map((line) => (
              <g key={`ref-${line.value}`}>
                <line
                  x1={pad.left}
                  x2={pad.left + plotWidth}
                  y1={yScale(line.value)}
                  y2={yScale(line.value)}
                  stroke={referenceColor(line.value)}
                  strokeWidth={1}
                  strokeDasharray="5 4"
                  opacity={0.72}
                />
                <text
                  x={pad.left + plotWidth - 4}
                  y={yScale(line.value) - 5}
                  textAnchor="end"
                  fontFamily={FONT_FAMILY}
                  fontSize={FONT_SIZE}
                  fill={referenceColor(line.value)}
                  style={{ fontVariantNumeric: 'tabular-nums' }}
                >
                  {line.label}
                </text>
              </g>
            ))
          : null}

        {/* Multi-provider curves */}
        {visibleItems.map(({ series, colorIndex }, orderIdx) => {
          const id = series.account.id
          const color = seriesColorFor(colorIndex, mode)
          const gradId = `${uid}-area-${id.replace(/[^a-zA-Z0-9_-]/g, '')}`
          const isBalance = series.metric?.semantic === 'balance'
          const curveMode = isBalance ? 'balance' : 'percent'
          const isHovered = hoveredId === id
          const dimmed = hoveredId !== null && !isHovered
          const opacity = dimmed ? 0.2 : 1
          const strokeWidth = isHovered ? 2.8 : visibleItems.length <= 2 ? 2.3 : 2
          const showArea = isHovered || (hoveredId === null && orderIdx === 0)

          const segments = splitTrendSegments(series.points, curveMode).map((segment) =>
            segment.map((pt) => {
              const v = isBalance ? pt.balance : pt.percent
              return { x: xScale(pt.t), y: yScale(v ?? 0) }
            }),
          )

          return (
            <g
              key={id}
              style={{
                opacity,
                transition: 'opacity 160ms ease',
              }}
            >
              {segments.map((coords, segIdx) =>
                coords.length > 1 ? (
                  <g key={`${id}-seg-${segIdx}`}>
                    {showArea ? <path d={areaPath(coords, baseline)} fill={`url(#${gradId})`} /> : null}
                    <path
                      d={linePath(coords)}
                      fill="none"
                      stroke={color}
                      strokeWidth={strokeWidth}
                      strokeLinecap="round"
                      strokeLinejoin="round"
                    />
                  </g>
                ) : coords.length === 1 ? (
                  <circle key={`${id}-pt-${segIdx}`} cx={coords[0].x} cy={coords[0].y} r={3} fill={color} />
                ) : null,
              )}
            </g>
          )
        })}

        {/* Vertical optical crosshair */}
        {crosshairX !== null ? (
          <g className="pointer-events-none">
            <line
              x1={crosshairX}
              x2={crosshairX}
              y1={pad.top}
              y2={pad.top + plotHeight}
              stroke={palette.borderStrong}
              strokeWidth={1}
              strokeDasharray="3 3"
            />
            {hoverRows.map((row) => (
              <g key={`dot-${row.accountId}`}>
                <circle
                  cx={Math.max(pad.left, Math.min(pad.left + plotWidth, xScale(row.point.t)))}
                  cy={row.y}
                  r={5.5}
                  fill={row.color}
                  opacity={0.22}
                />
                <circle
                  cx={Math.max(pad.left, Math.min(pad.left + plotWidth, xScale(row.point.t)))}
                  cy={row.y}
                  r={3.5}
                  fill={palette.card}
                  stroke={row.color}
                  strokeWidth={2}
                />
              </g>
            ))}
          </g>
        ) : null}

        {/* X-axis ticks */}
        {xTicks.map((tick, idx) => (
          <text
            key={`x-${idx}`}
            x={xScale(tick)}
            y={height - 6}
            textAnchor={idx === 0 ? 'start' : idx === xTicks.length - 1 ? 'end' : 'middle'}
            fontFamily={FONT_FAMILY}
            fontSize={FONT_SIZE}
            fill={palette.sub}
            style={{ fontVariantNumeric: 'tabular-nums' }}
          >
            {formatAxisTime(tick, span)}
          </text>
        ))}
      </svg>

      {/* Glass Tooltip */}
      {crosshairX !== null && hoverRows.length > 0 && snappedUnix !== null ? (
        <div
          className="trend-tooltip pointer-events-none absolute top-3 z-20 min-w-[192px] max-w-[260px] rounded-xl border border-line p-2.5 text-xs"
          style={{
            left: showRightTooltip ? `${Math.min(width - 210, crosshairX + 12)}px` : undefined,
            right: showRightTooltip ? undefined : `${Math.max(12, width - crosshairX + 12)}px`,
            color: palette.ink,
          }}
        >
          <div
            className="mb-1.5 flex items-center justify-between gap-2 border-b border-line pb-1 font-mono text-xs font-semibold tabular-nums"
            style={{ color: palette.sub }}
          >
            <span>{formatTooltipTime(snappedUnix, span)}</span>
            {onSelectAccount ? <span>点击胶囊看详情</span> : null}
          </div>
          <div className="space-y-1.5">
            {hoverRows.map((row) => (
              <div key={row.accountId} className="flex items-center justify-between gap-2">
                <div className="flex min-w-0 items-center gap-1.5">
                  <span
                    className="h-2 w-2 shrink-0 rounded-full"
                    style={{ background: row.color }}
                  />
                  <ProviderBadge providerId={row.providerId} size={20} />
                  <span className="truncate font-medium" style={{ color: palette.ink }}>
                    {row.name}
                  </span>
                </div>
                <span
                  className="shrink-0 font-mono font-semibold tabular-nums"
                  style={{ color: palette.ink }}
                  title={row.exactLabel}
                  aria-label={row.exactLabel}
                >
                  {row.formatted}
                </span>
              </div>
            ))}
          </div>
        </div>
      ) : null}
    </div>
  )
}
