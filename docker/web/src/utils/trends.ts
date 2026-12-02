import type { TrendPoint, TrendsResponse } from '../api/types'
import type { ResolvedMode } from '../theme/palettes'
import { formatMoney } from './format'

/** Segmented options for the legacy range switch. */
export const TREND_RANGE_OPTIONS = [
  { value: '24h', label: '24h' },
  { value: '7d', label: '7 天' },
  { value: '30d', label: '30 天' },
] as const

export const MIN_WINDOW_MINUTES = 30
export const MAX_WINDOW_MINUTES = 43200
export const DEFAULT_WINDOW_MINUTES = 1440

/** Compact windows offered by the overview inspector's mini trend card. */
export const INSPECTOR_TREND_WINDOWS = [
  { minutes: 30, label: '30m' },
  { minutes: 120, label: '2h' },
  { minutes: 1440, label: '24h' },
  { minutes: 4320, label: '3d' },
  { minutes: 10080, label: '7d' },
] as const

/** The inspector keeps the historical 7-day default. */
export const DEFAULT_INSPECTOR_WINDOW_MINUTES = 10080

export function trendWindowTitle(minutes: number): string {
  const m = clampWindowMinutes(minutes)
  if (m < 60) return `${m} 分钟趋势`
  if (m < 1440) {
    const hours = m / 60
    return `${Number.isInteger(hours) ? hours : hours.toFixed(1)} 小时趋势`
  }
  const days = m / 1440
  return `${Number.isInteger(days) ? days : days.toFixed(1)} 日趋势`
}

export interface TimeAnchor {
  minutes: number
  label: string
}

export const TIME_ANCHORS: readonly TimeAnchor[] = [
  { minutes: 30, label: '30m' },
  { minutes: 120, label: '2h' },
  { minutes: 360, label: '6h' },
  { minutes: 1440, label: '24h' },
  { minutes: 4320, label: '3d' },
  { minutes: 10080, label: '7d' },
  { minutes: 20160, label: '14d' },
  { minutes: 43200, label: '30d' },
]

const LOG_RATIO = Math.log(MAX_WINDOW_MINUTES / MIN_WINDOW_MINUTES)

export function clampWindowMinutes(minutes: number): number {
  if (!Number.isFinite(minutes)) return DEFAULT_WINDOW_MINUTES
  return Math.max(MIN_WINDOW_MINUTES, Math.min(MAX_WINDOW_MINUTES, Math.round(minutes)))
}

export function minutesToProgress(minutes: number): number {
  const clamped = clampWindowMinutes(minutes)
  return Math.log(clamped / MIN_WINDOW_MINUTES) / LOG_RATIO
}

export function progressToMinutes(progress: number): number {
  const p = Math.max(0, Math.min(1, Number.isFinite(progress) ? progress : 0))
  for (const anchor of TIME_ANCHORS) {
    if (Math.abs(p - minutesToProgress(anchor.minutes)) <= 0.018) {
      return anchor.minutes
    }
  }
  const raw = MIN_WINDOW_MINUTES * Math.exp(p * LOG_RATIO)
  const step =
    raw < 120
      ? 5
      : raw < 360
        ? 15
        : raw < 1440
          ? 30
          : raw < 4320
            ? 60
            : raw < 10080
              ? 180
              : 360
  return clampWindowMinutes(Math.round(raw / step) * step)
}

export function formatWindowLabel(minutes: number): string {
  const m = clampWindowMinutes(minutes)
  if (m < 60) return `最近 ${m} 分钟`
  if (m < 1440) {
    const hours = m / 60
    return Number.isInteger(hours) ? `最近 ${hours} 小时` : `最近 ${hours.toFixed(1)} 小时`
  }
  const days = m / 1440
  return Number.isInteger(days) ? `最近 ${days} 天` : `最近 ${days.toFixed(1)} 天`
}

export function formatWindowShort(minutes: number): string {
  const m = clampWindowMinutes(minutes)
  if (m < 60) return `${m}m`
  if (m < 1440) {
    const hours = m / 60
    return Number.isInteger(hours) ? `${hours}h` : `${hours.toFixed(1)}h`
  }
  const days = m / 1440
  return Number.isInteger(days) ? `${days}d` : `${days.toFixed(1)}d`
}

const SERIES_COLORS_LIGHT = [
  '#2563EB', // Cobalt Blue
  '#0D9488', // Deep Teal
  '#EA580C', // Warm Tangerine
  '#7C3AED', // Iris Violet
  '#0284C7', // Cerulean Sky
  '#DB2777', // Berry Rose
  '#16A34A', // Forest Emerald
  '#D97706', // Amber Gold
] as const

const SERIES_COLORS_DARK = [
  '#60A5FA',
  '#2DD4BF',
  '#FB923C',
  '#A78BFA',
  '#38BDF8',
  '#F472B6',
  '#4ADE80',
  '#FBBF24',
] as const

export function seriesColorFor(index: number, mode: ResolvedMode): string {
  const palette = mode === 'dark' ? SERIES_COLORS_DARK : SERIES_COLORS_LIGHT
  const safe = ((index % palette.length) + palette.length) % palette.length
  return palette[safe]
}

export function nearestPointAtTime(
  points: TrendPoint[],
  targetT: number,
  maxDeltaSec: number,
): TrendPoint | null {
  if (points.length === 0) return null
  let lo = 0
  let hi = points.length - 1
  while (lo < hi) {
    const mid = (lo + hi) >> 1
    if (points[mid].t < targetT) lo = mid + 1
    else hi = mid
  }
  let best: TrendPoint | null = null
  let bestDist = Infinity
  for (const idx of [lo - 1, lo, lo + 1]) {
    if (idx < 0 || idx >= points.length) continue
    const dist = Math.abs(points[idx].t - targetT)
    if (dist <= maxDeltaSec && dist < bestDist) {
      bestDist = dist
      best = points[idx]
    }
  }
  return best
}

/** Cross-provider comparison is an explicit account-list entry. */
export const COMPARE_ACCOUNT_ID = '__compare__'

/** Balance drops smaller than this are not treated as a period reset. */
const PERCENT_RESET_DROP = 5

export type TrendChartMode = 'percent' | 'balance'

export function trendValue(point: TrendPoint, mode: TrendChartMode): number | null {
  return mode === 'percent' ? point.percent : point.balance
}

/**
 * Splits a series into drawable segments so a cycle reset is not rendered as a
 * steep diagonal: a utilization drop larger than PERCENT_RESET_DROP starts a
 * new segment, and null values break the line. Balance curves stay continuous.
 */
export function splitTrendSegments(points: TrendPoint[], mode: TrendChartMode): TrendPoint[][] {
  const segments: TrendPoint[][] = []
  let current: TrendPoint[] = []
  let previous: number | null = null

  for (const point of points) {
    const value = trendValue(point, mode)
    if (value === null) {
      if (current.length > 0) segments.push(current)
      current = []
      previous = null
      continue
    }
    if (
      mode === 'percent' &&
      previous !== null &&
      value < previous - PERCENT_RESET_DROP &&
      current.length > 0
    ) {
      segments.push(current)
      current = []
    }
    current.push(point)
    previous = value
  }
  if (current.length > 0) segments.push(current)
  return segments
}

export function formatEtaDays(days: number | null | undefined): string {
  if (days === null || days === undefined || !Number.isFinite(days)) return '—'
  return `${Math.max(0, Math.floor(days))} 天`
}

export function formatUptimePercent(ratio: number | null | undefined): string {
  if (ratio === null || ratio === undefined || !Number.isFinite(ratio)) return '—'
  return `${(ratio * 100).toFixed(1)}%`
}

export function formatBurnRate(amount: number | null | undefined, currency: string | null | undefined): string {
  if (amount === null || amount === undefined || !Number.isFinite(amount)) return '—'
  return `${formatMoney(amount, currency)}/天`
}

export function formatAlertWatermark(value: number | null | undefined): string {
  if (value === null || value === undefined || !Number.isFinite(value)) return '—'
  return `${Math.round(value)}%`
}

/** A response is empty when it has neither series points, active accounts nor comparison rows. */
export function trendIsEmpty(response: TrendsResponse | null): boolean {
  if (!response) return true
  return (
    response.empty ||
    (response.points.length === 0 &&
      (response.accounts?.length ?? 0) === 0 &&
      response.compareRows.length === 0)
  )
}

export function trendModeFor(metricSemantic: string | null | undefined, hasBalancePoints: boolean): TrendChartMode {
  if (metricSemantic === 'balance') return 'balance'
  if (hasBalancePoints && metricSemantic !== 'usedQuota') return 'balance'
  return 'percent'
}
