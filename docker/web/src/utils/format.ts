import { providerLabel } from '../api/providers'
import type { UsageMetric } from '../api/types'

const CURRENCY_SYMBOLS: Record<string, string> = {
  CNY: '¥',
  RMB: '¥',
  '¥': '¥',
  USD: '$',
  '$': '$',
  EUR: '€',
  '€': '€',
  GBP: '£',
  '£': '£',
  JPY: 'JP¥',
  HKD: 'HK$',
}

export function formatMoney(
  amount: number | string | null | undefined,
  currency: string | null | undefined,
  options: { trimZero?: boolean } = {},
): string {
  if (amount === null || amount === undefined || amount === '') return '—'
  const numeric = typeof amount === 'number' ? amount : Number(amount)
  if (!Number.isFinite(numeric)) return String(amount)
  const rawCode = (currency ?? 'CNY').trim()
  const code = rawCode.toUpperCase()
  const symbol = CURRENCY_SYMBOLS[rawCode] ?? CURRENCY_SYMBOLS[code]
  // 未知币种（如 GRSai 的「积分」）按「单位 数值」显示，整数不补 .00；CNY/USD 等仍保留两位小数。
  const formatted = new Intl.NumberFormat('zh-CN', {
    minimumFractionDigits: symbol ? (options.trimZero ? 0 : 2) : 0,
    maximumFractionDigits: 2,
  }).format(numeric)
  return symbol ? `${symbol}${formatted}` : `${code} ${formatted}`
}

export function formatNumber(value: number | string | null | undefined): string {
  if (value === null || value === undefined || value === '') return '—'
  const numeric = typeof value === 'number' ? value : Number(value)
  if (!Number.isFinite(numeric)) return String(value)
  return new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 2 }).format(numeric)
}

export function formatPercent(value: number | null | undefined): string {
  if (value === null || value === undefined || !Number.isFinite(value)) return '—'
  return `${Math.round(value)}%`
}

/** Formats duration in milliseconds into human-readable spans (e.g. `11天 3小时`, `1h 30m`). */
export function formatDurationMs(ms: number | string | null | undefined): string {
  if (ms === null || ms === undefined || ms === '') return '—'
  const numeric = typeof ms === 'number' ? ms : Number(ms)
  if (!Number.isFinite(numeric) || numeric < 0) return String(ms)
  if (numeric < 1000) return `${Math.round(numeric)}ms`
  const totalSeconds = Math.floor(numeric / 1000)
  if (totalSeconds < 60) return `${totalSeconds}s`
  const totalMinutes = Math.floor(totalSeconds / 60)
  if (totalMinutes < 60) return `${totalMinutes}m`
  const totalHours = Math.floor(totalMinutes / 60)
  const minutes = totalMinutes % 60
  if (totalHours < 24) {
    return minutes > 0 ? `${totalHours}h ${minutes}m` : `${totalHours}h`
  }
  const days = Math.floor(totalHours / 24)
  const hours = totalHours % 24
  return hours > 0 ? `${days}天 ${hours}小时` : `${days}天`
}

/** Formats non-percent usage metric values cleanly with semantic units. */
export function formatMetricValue(metric: UsageMetric): string {
  const idLower = metric.id.toLowerCase()
  const label = metric.label
  const rawValue = metric.value ?? metric.balance

  if (
    idLower === 'activity-usage-duration' ||
    idLower.includes('durationms') ||
    idLower.includes('duration_ms') ||
    label.includes('使用时长')
  ) {
    return formatDurationMs(rawValue)
  }

  if (metric.semantic === 'status' || idLower === 'plan-status' || label === '订阅状态') {
    if (rawValue === 1 || rawValue === '1' || String(rawValue).toLowerCase() === 'active') {
      return '有效'
    }
    if (rawValue === 0 || rawValue === '0' || String(rawValue).toLowerCase() === 'expired') {
      return '已过期'
    }
    if (metric.detail) return metric.detail
    if (rawValue !== null && rawValue !== undefined && rawValue !== '') return String(rawValue)
    return '—'
  }

  if (idLower === 'activity-current-streak' || idLower === 'activity-longest-streak') {
    if (rawValue === null || rawValue === undefined || rawValue === '') return '—'
    return `${formatNumber(rawValue)} 天`
  }

  if (metric.currency && metric.currency.trim() !== '') {
    if (rawValue !== null && rawValue !== undefined && rawValue !== '') {
      const numeric = typeof rawValue === 'number' ? rawValue : Number(rawValue)
      if (Number.isFinite(numeric)) {
        return formatMoney(numeric, metric.currency)
      }
    }
  }

  if (metric.detail) return metric.detail
  return formatNumber(rawValue)
}

/** Uniform account label for selectors/pickers so duplicate names stay distinct. */
export function formatAccountOptionLabel(account: {
  name: string
  providerId: string
  enabled?: boolean
  healthStatus?: string
}): string {
  const disabled = account.enabled === false || account.healthStatus === 'disabled'
  const base = `${account.name} · ${providerLabel(account.providerId)}`
  return disabled ? `${base}（已停用）` : base
}

/** Cache-hit / rate ratio that may arrive as 0..1 or 0..100; returns 0..100. */
export function normalizeRatioPercent(value: number | null | undefined): number | null {
  if (value === null || value === undefined || !Number.isFinite(value)) return null
  return value >= 0 && value <= 1 ? value * 100 : value
}

export type SyncHealthTone = 'none' | 'ok' | 'warning' | 'critical'

/** Formats 24h sync success rate (`100%`, `99.6%`, `87.5%`, or `—` when empty). */
export function formatSyncSuccessRate(
  rate: number | null | undefined,
  total?: number,
): string {
  if (total !== undefined && total <= 0) return '—'
  const pct = normalizeRatioPercent(rate)
  if (pct === null) return '—'
  const clamped = Math.max(0, Math.min(100, pct))
  if (clamped >= 99.95 || Math.abs(clamped - Math.round(clamped)) < 0.05) {
    return `${Math.round(clamped)}%`
  }
  return `${clamped.toFixed(1)}%`
}

/** Semantic health tone for 24h sync success rate thresholds. */
export function syncSuccessTone(
  rate: number | null | undefined,
  total?: number,
): SyncHealthTone {
  if (total !== undefined && total <= 0) return 'none'
  const pct = normalizeRatioPercent(rate)
  if (pct === null) return 'none'
  if (pct >= 95) return 'ok'
  if (pct >= 80) return 'warning'
  return 'critical'
}
