import type { TrendPoint, TrendsResponse } from '../api/types'
import { formatMoney } from './format'

/** Segmented options for the range switch. */
export const TREND_RANGE_OPTIONS = [
  { value: '24h', label: '24h' },
  { value: '7d', label: '7 天' },
  { value: '30d', label: '30 天' },
] as const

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

/** A response is empty when it has neither series points nor comparison rows. */
export function trendIsEmpty(response: TrendsResponse | null): boolean {
  if (!response) return true
  return response.empty || (response.points.length === 0 && response.compareRows.length === 0)
}

export function trendModeFor(metricSemantic: string | null | undefined, hasBalancePoints: boolean): TrendChartMode {
  if (metricSemantic === 'balance') return 'balance'
  if (hasBalancePoints && metricSemantic !== 'usedQuota') return 'balance'
  return 'percent'
}
