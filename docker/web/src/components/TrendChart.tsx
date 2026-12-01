import { useEffect, useRef, useState, type RefObject } from 'react'
import type { TrendDailyBurn, TrendPoint, TrendReferenceLine } from '../api/types'
import type { ThemePalette } from '../theme/palettes'
import { formatMoney } from '../utils/format'
import { HEALTH_CRITICAL_COLOR, HEALTH_WARNING_COLOR } from '../utils/health'
import { splitTrendSegments, type TrendChartMode } from '../utils/trends'

const FONT_FAMILY = 'ui-monospace, SFMono-Regular, "SF Mono", Menlo, monospace'
const FONT_SIZE = 12

interface Coordinate {
  x: number
  y: number
}

function useChartWidth(): [RefObject<HTMLDivElement>, number] {
  const containerRef = useRef<HTMLDivElement>(null)
  const [width, setWidth] = useState(640)

  useEffect(() => {
    const element = containerRef.current
    if (!element) return
    const update = () => setWidth(Math.max(280, Math.floor(element.clientWidth)))
    update()
    if (typeof ResizeObserver === 'undefined') {
      window.addEventListener('resize', update)
      return () => window.removeEventListener('resize', update)
    }
    const observer = new ResizeObserver(update)
    observer.observe(element)
    return () => observer.disconnect()
  }, [])

  return [containerRef, width]
}

function linePath(coordinates: Coordinate[]): string {
  return coordinates
    .map((point, index) => `${index === 0 ? 'M' : 'L'}${point.x.toFixed(1)} ${point.y.toFixed(1)}`)
    .join(' ')
}

function areaPath(coordinates: Coordinate[], baseline: number): string {
  if (coordinates.length === 0) return ''
  const first = coordinates[0]
  const last = coordinates[coordinates.length - 1]
  return `${linePath(coordinates)} L${last.x.toFixed(1)} ${baseline.toFixed(1)} L${first.x.toFixed(1)} ${baseline.toFixed(1)} Z`
}

function referenceColor(value: number): string {
  if (value >= 95) return HEALTH_CRITICAL_COLOR
  if (value >= 80) return HEALTH_WARNING_COLOR
  return '#64748B'
}

function formatAxisTime(unix: number, span: number): string {
  const date = new Date(unix * 1000)
  if (span <= 48 * 3600) {
    return `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`
  }
  return `${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`
}

function formatCompactAmount(value: number, currency: string): string {
  const magnitude = Math.abs(value)
  if (magnitude >= 100) return formatMoney(Math.round(value), currency, { trimZero: true })
  if (magnitude >= 10) return formatMoney(Math.round(value * 10) / 10, currency, { trimZero: true })
  return formatMoney(value, currency, { trimZero: true })
}

function niceDomain(min: number, max: number): [number, number] {
  if (!Number.isFinite(min) || !Number.isFinite(max)) return [0, 1]
  if (max - min < 1e-9) return [min - 1, max + 1]
  const padding = (max - min) * 0.08
  return [min - padding, max + padding]
}

export interface TrendChartProps {
  points: TrendPoint[]
  mode: TrendChartMode
  referenceLines?: TrendReferenceLine[]
  currency?: string
  burn?: TrendDailyBurn[]
  from: number
  to: number
  height?: number
  palette: ThemePalette
}

export function TrendChart({
  points,
  mode,
  referenceLines = [],
  currency = '',
  burn = [],
  from,
  to,
  height = 300,
  palette,
}: TrendChartProps) {
  const [containerRef, width] = useChartWidth()

  if (points.length === 0) return null

  const pad = { top: 20, right: 14, bottom: 24, left: 52 }
  const burnHeight = mode === 'balance' && burn.length > 0 ? 62 : 0
  const burnGap = burnHeight > 0 ? 20 : 0
  const plotWidth = Math.max(40, width - pad.left - pad.right)
  const plotHeight = Math.max(60, height - pad.top - pad.bottom - burnHeight - burnGap)
  const burnTop = pad.top + plotHeight + burnGap

  const times = points.map((point) => point.t)
  const domainMin = to > from ? from : Math.min(...times)
  const domainMax = to > from ? to : Math.max(...times) + 1
  const span = Math.max(1, domainMax - domainMin)

  let yMin: number
  let yMax: number
  let yTicks: number[]
  if (mode === 'percent') {
    let highest = 100
    for (const point of points) {
      const candidate = point.maxPercent ?? point.percent
      if (candidate !== null && candidate > highest) highest = candidate
    }
    for (const line of referenceLines) {
      if (line.value > highest) highest = line.value
    }
    yMin = 0
    yMax = Math.max(100, Math.ceil(highest / 10) * 10)
    yTicks = [0, 50, 100].filter((tick) => tick <= yMax)
  } else {
    const values: number[] = []
    for (const point of points) {
      for (const value of [point.balance, point.minBalance, point.maxBalance]) {
        if (value !== null) values.push(value)
      }
    }
    const low = values.length > 0 ? Math.min(...values) : 0
    const high = values.length > 0 ? Math.max(...values) : 1
    ;[yMin, yMax] = niceDomain(low, high)
    yTicks = [yMin, (yMin + yMax) / 2, yMax]
  }

  const xScale = (t: number) => pad.left + ((t - domainMin) / span) * plotWidth
  const yScale = (value: number) => pad.top + (1 - (value - yMin) / (yMax - yMin)) * plotHeight

  const segments = splitTrendSegments(points, mode).map((segment) =>
    segment.map((point) => {
      const value = mode === 'percent' ? point.percent : point.balance
      return { x: xScale(point.t), y: yScale(value ?? 0) }
    }),
  )

  const xTicks = Array.from({ length: 4 }, (_, index) => domainMin + (span * index) / 3)
  const baseline = mode === 'percent' ? yScale(0) : yScale(yMin)

  const maxConsumed = burn.reduce((highest, entry) => Math.max(highest, entry.consumed), 0)
  const burnBarWidth = Math.max(2, Math.min(18, (plotWidth / Math.max(burn.length, 1)) * 0.62))

  return (
    <div ref={containerRef} className="w-full">
      <svg
        width={width}
        height={height}
        viewBox={`0 0 ${width} ${height}`}
        role="img"
        aria-label={mode === 'percent' ? '利用率趋势图' : '余额趋势图'}
        style={{ display: 'block' }}
      >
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
              {mode === 'percent' ? `${tick}%` : formatCompactAmount(tick, currency)}
            </text>
          </g>
        ))}

        {mode === 'percent'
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
                  opacity={0.75}
                />
                <text
                  x={pad.left + 5}
                  y={yScale(line.value) - 5}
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

        {segments.map((coordinates, index) =>
          coordinates.length > 1 ? (
            <g key={`segment-${index}`}>
              <path d={areaPath(coordinates, baseline)} fill={palette.accent} opacity={0.14} />
              <path
                d={linePath(coordinates)}
                fill="none"
                stroke={palette.accent}
                strokeWidth={2}
                strokeLinejoin="round"
                strokeLinecap="round"
              />
            </g>
          ) : coordinates.length === 1 ? (
            <circle
              key={`point-${index}`}
              cx={coordinates[0].x}
              cy={coordinates[0].y}
              r={2}
              fill={palette.accent}
            />
          ) : null,
        )}

        {burnHeight > 0 ? (
          <g>
            <text
              x={pad.left}
              y={burnTop - 6}
              fontFamily={FONT_FAMILY}
              fontSize={FONT_SIZE}
              fill={palette.sub}
            >
              净消耗
            </text>
            <text
              x={pad.left - 8}
              y={burnTop + 12}
              textAnchor="end"
              fontFamily={FONT_FAMILY}
              fontSize={FONT_SIZE}
              fill={palette.sub}
              style={{ fontVariantNumeric: 'tabular-nums' }}
            >
              {formatCompactAmount(maxConsumed, currency)}
            </text>
            <line
              x1={pad.left}
              x2={pad.left + plotWidth}
              y1={burnTop + burnHeight}
              y2={burnTop + burnHeight}
              stroke={palette.border}
              strokeWidth={1}
            />
            {burn.map((entry) => {
              if (entry.consumed <= 0) return null
              const center = xScale(entry.dayStart + 12 * 3600)
              const barHeight = Math.max(
                2,
                (entry.consumed / Math.max(maxConsumed, 1e-9)) * (burnHeight - 6),
              )
              return (
                <rect
                  key={`burn-${entry.dayStart}`}
                  x={center - burnBarWidth / 2}
                  y={burnTop + burnHeight - barHeight}
                  width={burnBarWidth}
                  height={barHeight}
                  rx={2}
                  fill={palette.sub}
                  opacity={0.35}
                />
              )
            })}
          </g>
        ) : null}

        {xTicks.map((tick, index) => (
          <text
            key={`x-${tick}`}
            x={xScale(tick)}
            y={height - 6}
            textAnchor={index === 0 ? 'start' : index === xTicks.length - 1 ? 'end' : 'middle'}
            fontFamily={FONT_FAMILY}
            fontSize={FONT_SIZE}
            fill={palette.sub}
            style={{ fontVariantNumeric: 'tabular-nums' }}
          >
            {formatAxisTime(tick, span)}
          </text>
        ))}
      </svg>
    </div>
  )
}
