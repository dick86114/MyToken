import type {
  AccountSnapshot,
  Credential,
  HealthStatus,
  MetricSemantic,
  NormalizedMetric,
} from './types'

export const DEFAULT_WARNING_PERCENT = 80
export const DEFAULT_CRITICAL_PERCENT = 95

export function clampPercent(value: number): number {
  if (!Number.isFinite(value)) return 0
  return Math.min(100, Math.max(0, value))
}

/** Used-percent health, identical to `model.HealthForUsedPercent`. */
export function healthForUsedPercent(
  usedPercent: number,
  warning = DEFAULT_WARNING_PERCENT,
  critical = DEFAULT_CRITICAL_PERCENT,
): HealthStatus {
  if (usedPercent >= critical) return 'critical'
  if (usedPercent >= warning) return 'warning'
  return 'normal'
}

export function healthFromMetrics(
  metrics: NormalizedMetric[],
  warning = DEFAULT_WARNING_PERCENT,
  critical = DEFAULT_CRITICAL_PERCENT,
): HealthStatus {
  let worst: HealthStatus = 'normal'
  for (const metric of metrics) {
    if (metric.semantic !== 'usedQuota' || metric.usedPercent === null) continue
    const health = healthForUsedPercent(metric.usedPercent, warning, critical)
    if (severity(health) > severity(worst)) worst = health
  }
  return worst
}

export function healthForBalance(
  balance: number,
  threshold: number | null | undefined,
  available = true,
  warning = DEFAULT_WARNING_PERCENT,
  critical = DEFAULT_CRITICAL_PERCENT,
): HealthStatus {
  if (!available) return 'critical'
  if (balance <= 0) return 'critical'
  if (threshold != null && threshold > 0 && balance < threshold) return 'warning'
  void warning
  void critical
  return 'normal'
}

export function severity(status: HealthStatus): number {
  switch (status) {
    case 'critical':
      return 3
    case 'warning':
      return 2
    case 'auth_failed':
      return 2
    case 'stale':
      return 1
    default:
      return 0
  }
}

export function worseHealth(a: HealthStatus, b: HealthStatus): HealthStatus {
  return severity(b) > severity(a) ? b : a
}

export interface Thresholds {
  warning: number
  critical: number
}

export function resolveThresholds(snapshot: AccountSnapshot, thresholds: Thresholds): HealthStatus {
  if (snapshot.healthStatus === 'disabled') return 'disabled'
  if (snapshot.autoPaused) return 'auth_failed'
  let health: HealthStatus = snapshot.healthStatus === 'stale' ? 'stale' : 'normal'
  for (const metric of snapshot.metrics) {
    if (metric.semantic !== 'usedQuota' || metric.usedPercent === null) continue
    const metricHealth = healthForUsedPercent(metric.usedPercent, thresholds.warning, thresholds.critical)
    health = worseHealth(health, metricHealth)
  }
  return health
}

/** Metrics with a used percentage, ordered as the adapters emit them. */
export function quotaMetrics(metrics: NormalizedMetric[]): NormalizedMetric[] {
  return metrics.filter((metric) => metric.semantic === 'usedQuota' && metric.usedPercent !== null)
}

export type QuotaCycle = 'fiveHour' | 'weekly' | 'monthly' | 'other'

/**
 * Ascending period. The focus ring takes the first entry, so a monthly window
 * can never displace a five-hour or weekly one, whichever order the adapter
 * emitted its metrics in. Non-period totals (plan quota, token packs, MCP
 * call counts) sort last.
 */
const QUOTA_CYCLE_RANK: Record<QuotaCycle, number> = {
  fiveHour: 0,
  weekly: 1,
  monthly: 2,
  other: 3,
}

const FIVE_HOUR_IDS = new Set(['fivehour', 'five-hour', '5h', '5-hour', 'session'])
const WEEKLY_IDS = new Set(['weekly', 'week', '7d', 'seven-day', 'seven_day'])
const MONTHLY_IDS = new Set(['monthly', 'month', '30d', 'thirty-day', 'credit-progress'])

export function quotaCycleOf(metric: NormalizedMetric): QuotaCycle {
  const id = metric.id.toLowerCase()
  if (FIVE_HOUR_IDS.has(id)) return 'fiveHour'
  if (WEEKLY_IDS.has(id)) return 'weekly'
  if (MONTHLY_IDS.has(id)) return 'monthly'
  // "套餐周期" contains 周 but names the plan period, not a weekly window.
  const label = metric.label.replace(/周期/g, '')
  if (/5\s*(小时|h\b)|five\s*-?\s*hour/i.test(label)) return 'fiveHour'
  if (/周|week|7\s*天/i.test(label)) return 'weekly'
  if (/月|month|30\s*天/i.test(label)) return 'monthly'
  return 'other'
}

/** All quota metrics, smallest period first; ties keep the adapter order. */
export function sortQuotaMetrics(metrics: NormalizedMetric[]): NormalizedMetric[] {
  return quotaMetrics(metrics)
    .map((metric, index) => ({ metric, index, rank: QUOTA_CYCLE_RANK[quotaCycleOf(metric)] }))
    .sort((left, right) => left.rank - right.rank || left.index - right.index)
    .map((entry) => entry.metric)
}

export function balanceMetric(metrics: NormalizedMetric[]): NormalizedMetric | null {
  return metrics.find((metric) => metric.semantic === 'balance') ?? null
}

/** The focus ring shows the five-hour window, else the smallest period present. */
export function gaugeMetric(metrics: NormalizedMetric[]): NormalizedMetric | null {
  return sortQuotaMetrics(metrics)[0] ?? null
}

/** Every remaining period gets its own horizontal bar, smallest first. */
export function secondaryQuotaMetrics(metrics: NormalizedMetric[]): NormalizedMetric[] {
  return sortQuotaMetrics(metrics).slice(1)
}

export interface AlertInfo {
  level: 'warning' | 'critical'
  metric: NormalizedMetric
  threshold: number
}

/**
 * One folded alert line per card. Disabled accounts never alert; stale
 * snapshots keep their last metrics but do not raise new threshold alerts.
 */
export function alertForSnapshot(
  snapshot: AccountSnapshot,
  credential: Credential | undefined,
  thresholds: Thresholds,
): AlertInfo | null {
  if (!credential?.isEnabled) return null
  if (credential.id !== snapshot.credentialId) return null
  const metric = metricTriggeringAlert(snapshot, thresholds)
  if (metric) {
    const percent = metric.usedPercent ?? 0
    return {
      level: percent >= thresholds.critical ? 'critical' : 'warning',
      metric,
      threshold: percent >= thresholds.critical ? thresholds.critical : thresholds.warning,
    }
  }
  const balance = balanceMetric(snapshot.metrics)
  const warningThreshold = Number(credential.metadata.balanceWarningThreshold ?? '')
  if (
    balance &&
    balance.balanceValue !== null &&
    Number.isFinite(warningThreshold) &&
    warningThreshold > 0 &&
    balance.balanceValue < warningThreshold
  ) {
    return { level: 'warning', metric: balance, threshold: warningThreshold }
  }
  return null
}

function metricTriggeringAlert(
  snapshot: AccountSnapshot,
  thresholds: Thresholds,
): NormalizedMetric | null {
  let worst: NormalizedMetric | null = null
  let worstPercent = -1
  for (const metric of quotaMetrics(snapshot.metrics)) {
    const percent = metric.usedPercent ?? 0
    if (percent >= thresholds.warning && percent > worstPercent) {
      worst = metric
      worstPercent = percent
    }
  }
  return worst
}

export function alertText(alert: AlertInfo): string {
  const percent = Math.round(alert.metric.usedPercent ?? 0)
  if (alert.metric.semantic === 'balance') {
    return `${alert.metric.label} ${formatCurrencyExact(alert.metric.balanceValue ?? 0, alert.metric.currency)}，低于预警阈值 ${formatCurrencyExact(alert.threshold, alert.metric.currency)}`
  }
  const levelLabel = alert.level === 'critical' ? '超过临界阈值' : '超过警告阈值'
  const relative = alert.metric.resetAt ? formatResetRelative(alert.metric.resetAt) : ''
  const reset = relative ? (relative === '即将重置' ? '，即将重置' : `，${relative}重置`) : ''
  return `${alert.metric.label}已用 ${percent}%，${levelLabel} ${alert.threshold}%${reset}`
}

/** Fixed display order: never reorders because of health or enabled state. */
export function orderedCredentials(
  credentials: Credential[],
  displayOrder: string[],
): Credential[] {
  const byId = new Map(credentials.map((credential) => [credential.id, credential]))
  const ordered: Credential[] = []
  const seen = new Set<string>()
  for (const id of displayOrder) {
    const credential = byId.get(id)
    if (credential && !seen.has(id)) {
      ordered.push(credential)
      seen.add(id)
    }
  }
  const rest = credentials
    .filter((credential) => !seen.has(credential.id))
    .sort((left, right) => left.sortOrder - right.sortOrder)
  return [...ordered, ...rest]
}

/** Picks the most urgent enabled credential for the toolbar icon. */
export function mostUrgentCredential(
  credentials: Credential[],
  snapshots: Record<string, AccountSnapshot>,
  thresholds: Thresholds,
): Credential | null {
  let best: Credential | null = null
  let bestScore = -Infinity
  let bestPercent = -Infinity
  for (const credential of credentials) {
    if (!credential.isEnabled) continue
    const snapshot = snapshots[credential.id]
    if (!snapshot) continue
    const health = resolveThresholds(snapshot, thresholds)
    const score = severity(health)
    const percent = displayPercent(snapshot)
    if (score > bestScore || (score === bestScore && percent > bestPercent)) {
      best = credential
      bestScore = score
      bestPercent = percent
    }
  }
  return best
}

export function displayPercent(snapshot: AccountSnapshot): number {
  const gauge = gaugeMetric(snapshot.metrics)
  if (gauge?.usedPercent != null) return clampPercent(gauge.usedPercent)
  return 0
}

// CURRENCY_CONTRACT_TABLE_BEGIN
/** 已知货币代码/别名到符号的映射；与 shared/currency-contracts/currency-format-v1.json 对齐。 */
const CURRENCY_SYMBOLS: Record<string, string> = {
  "CNY": "¥",
  "RMB": "¥",
  "¥": "¥",
  "￥": "¥",
  "人民币": "¥",
  "元": "¥",
  "USD": "$",
  "$": "$",
  "US$": "$",
  "EUR": "€",
  "€": "€",
  "GBP": "£",
  "£": "£",
  "JPY": "JP¥",
  "HKD": "HK$",
}
// CURRENCY_CONTRACT_TABLE_END

// CURRENCY_CONTRACT_UNSYMBOLIZED_BEGIN
/** 无符号但仍是已知单位的币种码，按「CODE + 空格 + 金额」显示，不进入紧凑格式。 */
const UNSYMBOLIZED_CURRENCY_CODES = new Set<string>([
  "单位",
])
// CURRENCY_CONTRACT_UNSYMBOLIZED_END

function normalizedCurrencyKey(currency: string | null | undefined): string {
  return (currency ?? '').trim().toUpperCase()
}

function isKnownCurrency(currency: string | null | undefined): boolean {
  const key = normalizedCurrencyKey(currency)
  if (!key) return false
  if (key in CURRENCY_SYMBOLS || UNSYMBOLIZED_CURRENCY_CODES.has(key)) return true
  return /^[A-Z]{3}$/.test(key)
}

/**
 * Unknown units such as Grsai credits ("积分") should use the compact credit
 * display instead of a currency prefix. Empty currency stays in the legacy
 * bare-amount branch.
 */
export function isUnknownCurrency(currency: string | null | undefined): boolean {
  const code = (currency ?? '').trim()
  return code !== '' && !isKnownCurrency(code)
}

function expandDecimal(value: number): string {
  const raw = value.toString()
  if (!/[eE]/.test(raw)) return raw
  const [mantissa, exponentText] = raw.toLowerCase().split('e')
  const exponent = Number.parseInt(exponentText, 10)
  const [integerPart, fractionPart = ''] = mantissa.split('.')
  const digits = `${integerPart}${fractionPart}`
  const pointIndex = integerPart.length + exponent
  if (pointIndex <= 0) return `0.${'0'.repeat(-pointIndex)}${digits}`
  if (pointIndex >= digits.length) return `${digits}${'0'.repeat(pointIndex - digits.length)}`
  return `${digits.slice(0, pointIndex)}.${digits.slice(pointIndex)}`
}

function decimalParts(value: number): { digits: bigint; scale: number } {
  const [integerPart, fractionPart = ''] = expandDecimal(value).split('.')
  const digits = `${integerPart}${fractionPart}`.replace(/^0+/, '')
  return { digits: BigInt(digits || '0'), scale: fractionPart.length }
}

function roundHalfUp(numerator: bigint, denominator: bigint): bigint {
  const quotient = numerator / denominator
  const remainder = numerator % denominator
  return remainder * 2n >= denominator ? quotient + 1n : quotient
}

/** Rounded half-up to `decimals` places, returned as an integer scaled by 10^decimals. */
function roundToDecimals(digits: bigint, scale: number, decimals: number): bigint {
  return roundHalfUp(digits * 10n ** BigInt(decimals), 10n ** BigInt(scale))
}

function formatScaled(value: bigint, decimals: number): string {
  if (decimals === 0) return value.toString()
  const text = value.toString().padStart(decimals + 1, '0')
  const integerPart = text.slice(0, -decimals)
  const fractionPart = text.slice(-decimals).replace(/0+$/, '')
  return fractionPart ? `${integerPart}.${fractionPart}` : integerPart
}

const COMPACT_UNITS = [
  { exponent: 12, suffix: 'T', threshold: 1e12 },
  { exponent: 9, suffix: 'B', threshold: 1e9 },
  { exponent: 6, suffix: 'M', threshold: 1e6 },
  { exponent: 3, suffix: 'k', threshold: 1e3 },
] as const

/**
 * Compact k/M/B/T number without a unit, using decimal-safe BigInt scaling.
 * At or above 1000 the mantissa keeps one decimal (half-up) and carries to
 * the next unit when it rounds to 1000; below 1000 it keeps up to two.
 * Tiny negatives that round to zero render as "0".
 */
export function formatCompactNumber(value: number): string {
  if (!Number.isFinite(value)) return String(value)
  if (value === 0) return '0'
  const sign = value < 0 ? '-' : ''
  const magnitude = Math.abs(value)
  const { digits, scale } = decimalParts(magnitude)

  if (magnitude < 1e3) {
    // 999.95 rounds to 1000.0 at one decimal, which carries to 1k.
    if (roundToDecimals(digits, scale, 1) >= 10_000n) return `${sign}1k`
    const hundredths = roundToDecimals(digits, scale, 2)
    if (hundredths === 0n) return '0'
    if (hundredths >= 100_000n) return `${sign}1k`
    return `${sign}${formatScaled(hundredths, 2)}`
  }

  let unitIndex = COMPACT_UNITS.findIndex((unit) => magnitude >= unit.threshold)
  while (unitIndex >= 0) {
    const unit = COMPACT_UNITS[unitIndex]
    const mantissaTenths = roundToDecimals(digits, scale + unit.exponent, 1)
    if (mantissaTenths >= 10_000n && unitIndex > 0) {
      unitIndex -= 1
      continue
    }
    return `${sign}${formatScaled(mantissaTenths, 1)}${unit.suffix}`
  }
  return `${sign}${formatScaled(roundToDecimals(digits, scale, 2), 2)}`
}

/** Grouped exact decimal value without a unit (e.g. `30,301,762`, `128.5`). */
export function formatExactNumber(value: number): string {
  if (!Number.isFinite(value)) return String(value)
  if (value === 0) return '0'
  const sign = value < 0 ? '-' : ''
  const [integerPart, fractionPart = ''] = expandDecimal(Math.abs(value)).split('.')
  const integer = integerPart.replace(/^0+(?=\d)/, '').replace(/\B(?=(\d{3})+(?!\d))/g, ',')
  const fraction = fractionPart.replace(/0+$/, '')
  return `${sign}${integer}${fraction ? `.${fraction}` : ''}`
}

/**
 * Full-precision value with its unit for tooltips, alerts and accessibility
 * (e.g. `30,301,762 积分`). Known currencies keep the existing format.
 * When `context` already contains the unit, the unit is not appended twice.
 */
export function formatCurrencyExact(
  value: number,
  currency: string | null | undefined,
  context?: string | null,
): string {
  const code = (currency ?? '').trim()
  if (!isUnknownCurrency(code)) return formatCurrency(value, currency)
  const grouped = formatExactNumber(value)
  if (!code || (context && contextIncludesUnit(context, code))) return grouped
  return `${grouped} ${code}`
}

/** Whether a display context already contains the currency/unit text. */
export function contextIncludesUnit(
  context: string | null | undefined,
  code: string | null | undefined,
): boolean {
  const trimmedContext = (context ?? '').trim()
  const trimmedCode = (code ?? '').trim()
  if (!trimmedContext || !trimmedCode) return false
  const lowerContext = trimmedContext.toLowerCase()
  const lowerCode = trimmedCode.toLowerCase()
  const hasAsciiAlphanumeric = /[A-Za-z0-9]/.test(trimmedCode)
  const singleCjkLetter = [...trimmedCode].length === 1 && /\p{L}/u.test(trimmedCode)
  let start = 0
  while (start <= lowerContext.length - lowerCode.length) {
    const index = lowerContext.indexOf(lowerCode, start)
    if (index < 0) return false
    const before = index > 0 ? lowerContext[index - 1] : null
    const after =
      index + lowerCode.length < lowerContext.length
        ? lowerContext[index + lowerCode.length]
        : null
    let allowed = true
    if (hasAsciiAlphanumeric) {
      allowed =
        !(before && /[A-Za-z0-9]/.test(before)) && !(after && /[A-Za-z0-9]/.test(after))
    } else if (singleCjkLetter) {
      allowed = !(before && /\p{L}/u.test(before)) && !(after && /\p{L}/u.test(after))
    }
    if (allowed) return true
    start = index + 1
  }
  return false
}

/**
 * Primary-value format: known currencies keep their symbol format (two
 * decimals, unsymbolized known codes as `CODE amount`); unknown units such as
 * "积分" render as compact k/M/B/T numbers without the unit.
 */
export function formatCurrency(
  value: number,
  currency: string | null | undefined,
): string {
  const code = (currency ?? '').trim()
  if (isUnknownCurrency(code)) return formatCompactNumber(value)
  const amount = value.toFixed(2)
  if (!code) return amount
  const key = code.toUpperCase()
  const symbol = CURRENCY_SYMBOLS[key]
  if (symbol) return `${symbol}${amount}`
  return `${key} ${amount}`
}

export function formatResetRelative(resetAt: number, now = Date.now()): string {
  const seconds = resetAt - Math.floor(now / 1000)
  if (!Number.isFinite(seconds) || seconds <= 0) return '即将重置'
  const minutes = Math.floor(seconds / 60)
  if (minutes < 60) return `${Math.max(1, minutes)}m`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return `${hours}h ${String(minutes % 60).padStart(2, '0')}m`
  const days = Math.floor(hours / 24)
  return `${days}d ${String(hours % 24).padStart(2, '0')}h`
}

export function formatClock(unixSeconds: number): string {
  if (!unixSeconds) return '—'
  const date = new Date(unixSeconds * 1000)
  return `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`
}

export function statusLabel(status: HealthStatus): string {
  switch (status) {
    case 'critical':
      return '临界'
    case 'warning':
      return '警告'
    case 'stale':
      return '陈旧'
    case 'auth_failed':
      return '认证失败'
    case 'disabled':
      return '已停用'
    default:
      return '正常'
  }
}

export function metricSemanticLabel(semantic: MetricSemantic): string {
  switch (semantic) {
    case 'usedQuota':
      return '已用额度'
    case 'balance':
      return '余额'
    case 'value':
      return '数值'
    default:
      return '状态'
  }
}
