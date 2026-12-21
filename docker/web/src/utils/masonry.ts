import type { AccountSummary } from '../api/types'
import type { ViewportProfile } from '../hooks/useViewportProfile'
import type { CardDensity } from '../theme/palettes'
import { compactVisibleMetrics } from './metricVisibility'

/**
 * Estimates structural vertical height (px) for an AccountSummary card so the
 * initial masonry layout balances tall and short cards on the very first paint
 * before ResizeObserver measures rendered heights.
 */
export function estimateAccountCardHeight(account: AccountSummary, density: CardDensity): number {
  const compact = density === 'compact'
  const disabled = account.enabled === false || account.healthStatus === 'disabled'
  const visibleMetrics = compact ? compactVisibleMetrics(account) : account.metrics
  const percentCount = visibleMetrics.filter(
    (m) => m.percent !== null && m.percent !== undefined,
  ).length
  const secondaryCount = visibleMetrics.filter(
    (m) => m.percent === null || m.percent === undefined,
  ).length

  let height = compact ? 104 : 114
  if (disabled && account.metrics.length === 0 && !account.balance) {
    return height + 46
  }
  if (account.kind === 'balance' && account.balance) {
    height += 62
    if (!compact && account.balance.composition) height += 20
    if (
      account.balance.estimatedRemainingDays !== null &&
      account.balance.estimatedRemainingDays !== undefined
    ) {
      height += 20
    }
    return height
  }
  if (account.kind === 'valueGrid') {
    height += 78
    if (!compact && secondaryCount > 0) {
      height += Math.ceil(Math.min(4, secondaryCount) / 2) * 52
    }
    return height
  }

  const displayedPercent = compact ? Math.min(3, percentCount) : percentCount
  if (displayedPercent === 1) height += 76
  else if (displayedPercent === 2) height += 82
  else if (displayedPercent >= 3) height += 164
  else height += 36

  if (!compact && secondaryCount > 0) {
    height += Math.ceil(secondaryCount / 2) * 52
  }
  return height
}

/**
 * Computes masonry column count matching our responsive breakpoints while
 * preserving single-column horizontal layout for 3:4 portrait tablets and
 * single-column stacks for 9:16 phones.
 */
export function masonryColumnCount(
  containerWidth: number,
  profile: ViewportProfile,
  inspectorOpen: boolean,
): 1 | 2 | 3 {
  if (profile === '3:4' || profile === '9:16') return 1
  if (containerWidth >= 900) return 3
  if (containerWidth >= 560) return 2
  if (containerWidth > 0) return 1
  return profile === '16:9' && !inspectorOpen ? 3 : 2
}

/**
 * Distributes items into `columnCount` vertical columns using greedy shortest-column
 * placement so tall and short cards interlock cleanly without horizontal row gaps.
 */
export function distributeMasonryColumns<T>(
  items: T[],
  columnCount: number,
  getHeight: (item: T) => number,
): T[][] {
  const safeCols = Math.max(1, Math.floor(columnCount))
  const columns: T[][] = Array.from({ length: safeCols }, () => [])
  if (safeCols === 1) {
    columns[0] = [...items]
    return columns
  }

  const heights = new Array<number>(safeCols).fill(0)
  for (const item of items) {
    let target = 0
    for (let col = 1; col < safeCols; col++) {
      if (heights[col] < heights[target]) {
        target = col
      }
    }
    columns[target].push(item)
    heights[target] += Math.max(40, getHeight(item)) + 12
  }
  return columns
}
