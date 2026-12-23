import { providerLabel } from '../api/providers'
import type { UsageMetric } from '../api/types'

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

interface ResolvedCurrency {
  rawCode: string
  code: string
  symbol: string | undefined
  known: boolean
}

function isKnownCurrencyKey(key: string): boolean {
  if (!key) return false
  if (key in CURRENCY_SYMBOLS || UNSYMBOLIZED_CURRENCY_CODES.has(key)) return true
  return /^[A-Z]{3}$/.test(key)
}

function resolveCurrency(currency: string | null | undefined): ResolvedCurrency {
  const rawCode = (currency ?? 'CNY').trim()
  const code = rawCode.toUpperCase()
  return {
    rawCode,
    code,
    symbol: code ? CURRENCY_SYMBOLS[code] : undefined,
    // An empty code keeps the pre-existing bare-amount fallback rather than compacting.
    known: code === '' || isKnownCurrencyKey(code),
  }
}

/** Whether a currency code is a known currency/unit rather than an unknown credit unit. */
export function isKnownCurrency(currency: string | null | undefined): boolean {
  return resolveCurrency(currency).known
}

interface DecimalParts {
  negative: boolean
  /** Absolute unscaled digits, e.g. "12850" for 128.50. */
  digits: string
  /** Number of fractional digits represented by `digits`. */
  scale: number
}

function parseDecimalString(input: string): DecimalParts | null {
  const match = /^([+-]?)(\d+)(?:\.(\d+))?(?:[eE]([+-]?\d+))?$/.exec(input.trim())
  if (!match) return null
  const [, sign, intPart, fracPart = '', expPart] = match
  let digits = intPart + fracPart
  let scale = fracPart.length - (expPart ? Number.parseInt(expPart, 10) : 0)
  if (scale < 0) {
    digits += '0'.repeat(-scale)
    scale = 0
  }
  return { negative: sign === '-', digits, scale }
}

function toDecimalParts(value: number | string): DecimalParts | null {
  return parseDecimalString(typeof value === 'string' ? value : String(value))
}

function pow10(exponent: number): bigint {
  return 10n ** BigInt(exponent)
}

/** Half-up rounding of a non-negative scaled integer: round(coeff / 10^shift). */
function roundHalfUp(coeff: bigint, shift: number): bigint {
  if (shift <= 0) return coeff * pow10(-shift)
  const divisor = pow10(shift)
  const quotient = coeff / divisor
  const remainder = coeff % divisor
  return remainder * 2n >= divisor ? quotient + 1n : quotient
}

/** Formats a scaled integer (in units of 10^-decimals), trimming trailing fractional zeros. */
function formatScaledInteger(scaled: bigint, decimals: number): string {
  if (decimals <= 0) return scaled.toString()
  const divisor = pow10(decimals)
  const integerPart = scaled / divisor
  const fractional = (scaled % divisor).toString().padStart(decimals, '0').replace(/0+$/, '')
  return fractional ? `${integerPart}.${fractional}` : integerPart.toString()
}

const UNIT_SUFFIX: Record<number, string> = { 3: 'k', 6: 'M', 9: 'B', 12: 'T' }

/**
 * Compact credit-like number without a currency label:
 * k=10^3 / M=10^6 / B=10^9 / T=10^12, one decimal (half-up) for >=1000, up to
 * two decimals for <1000, trimming trailing zeros. Rounds up a unit when the
 * mantissa reaches 1000 (999.95→1k, 999,950→1M, 999,950,000,000→1T).
 * Tiny negatives that round to zero render as "0".
 */
export function formatCompactNumber(value: number | string | null | undefined): string {
  if (value === null || value === undefined || value === '') return '—'
  const numeric = typeof value === 'number' ? value : Number(value)
  if (!Number.isFinite(numeric)) return String(value)

  const parts = toDecimalParts(value)
  if (!parts) return String(value)
  const coeff = BigInt(parts.digits)
  if (coeff === 0n) return '0'

  const sign = parts.negative ? '-' : ''
  const isAtLeast = (power: number) => coeff >= pow10(power + parts.scale)

  if (!isAtLeast(3)) {
    // 999.95 rounds to 1000.0 at one decimal and carries to 1k.
    const tenths = roundHalfUp(coeff, parts.scale - 1)
    if (tenths >= 10000n) return `${sign}1k`
    const hundredths = roundHalfUp(coeff, parts.scale - 2)
    if (hundredths === 0n) return '0'
    if (hundredths >= 99999n) return `${sign}1k`
    return `${sign}${formatScaledInteger(hundredths, 2)}`
  }

  let unitPower: number = isAtLeast(12) ? 12 : isAtLeast(9) ? 9 : isAtLeast(6) ? 6 : 3
  for (;;) {
    // Mantissa with one decimal: round(value / 10^unitPower * 10).
    const tenths = roundHalfUp(coeff, parts.scale + unitPower - 1)
    if (tenths >= 10000n && unitPower < 12) {
      unitPower += 3
      continue
    }
    return `${sign}${formatScaledInteger(tenths, 1)}${UNIT_SUFFIX[unitPower]}`
  }
}

/**
 * Formats a monetary amount. Known currencies (CNY/USD/EUR…) keep their symbol
 * and two-decimal format; unknown credit-like units (e.g. Grsai「积分」) render
 * as a compact number without a unit label.
 */
export function formatMoney(
  amount: number | string | null | undefined,
  currency: string | null | undefined,
  options: { trimZero?: boolean } = {},
): string {
  if (amount === null || amount === undefined || amount === '') return '—'
  const numeric = typeof amount === 'number' ? amount : Number(amount)
  if (!Number.isFinite(numeric)) return String(amount)
  const { code, symbol, known } = resolveCurrency(currency)
  if (!symbol && known) {
    // Known unsymbolized codes (单位, ISO codes such as AUD) and the empty
    // fallback keep the legacy number presentation without compacting.
    const formatted = new Intl.NumberFormat('zh-CN', {
      minimumFractionDigits: 0,
      maximumFractionDigits: 2,
    }).format(numeric)
    return code ? `${code} ${formatted}` : formatted
  }
  if (!symbol) return formatCompactNumber(amount)
  // CNY/USD 等已知币种保留原有符号与小数格式。
  const formatted = new Intl.NumberFormat('zh-CN', {
    minimumFractionDigits: options.trimZero ? 0 : 2,
    maximumFractionDigits: 2,
  }).format(numeric)
  return `${symbol}${formatted}`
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
 * Exact value with its unit for tooltips, titles and aria labels, e.g.
 * `30,301,762 积分`. Known currencies return the normal monetary format.
 * When `context` already contains the unit, the unit is not appended twice.
 */
export function formatMoneyExact(
  amount: number | string | null | undefined,
  currency: string | null | undefined,
  context?: string | null,
): string {
  if (amount === null || amount === undefined || amount === '') return '—'
  const numeric = typeof amount === 'number' ? amount : Number(amount)
  if (!Number.isFinite(numeric)) return String(amount)
  const { rawCode, code, known } = resolveCurrency(currency)
  if (known) return formatMoney(amount, currency)
  const formatted = new Intl.NumberFormat('zh-CN', {
    minimumFractionDigits: 0,
    maximumFractionDigits: 2,
  }).format(numeric)
  const unit = rawCode || code
  if (!unit || (context && contextIncludesUnit(context, unit))) return formatted
  return `${formatted} ${unit}`
}

/**
 * Compact value with its unit for contexts where the unit must stay visible
 * (chart hover tooltips, aggregated multi-currency summaries). Known currencies
 * keep the normal monetary format.
 */
export function formatMoneyCompactWithUnit(
  amount: number | string | null | undefined,
  currency: string | null | undefined,
  context?: string | null,
): string {
  if (amount === null || amount === undefined || amount === '') return '—'
  const numeric = typeof amount === 'number' ? amount : Number(amount)
  if (!Number.isFinite(numeric)) return String(amount)
  const { rawCode, code, known } = resolveCurrency(currency)
  if (known) return formatMoney(amount, currency)
  const compact = formatCompactNumber(amount)
  const unit = rawCode || code
  if (!unit || (context && contextIncludesUnit(context, unit))) return compact
  return `${compact} ${unit}`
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

function formatMetricValueWith(metric: UsageMetric, exact: boolean): string {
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
        return exact
          ? formatMoneyExact(numeric, metric.currency)
          : formatMoney(numeric, metric.currency)
      }
    }
  }

  if (metric.detail) return metric.detail
  return formatNumber(rawValue)
}

/** Formats non-percent usage metric values cleanly with semantic units. */
export function formatMetricValue(metric: UsageMetric): string {
  return formatMetricValueWith(metric, false)
}

/** Exact metric value with unit for titles/aria labels (e.g. `30,301,762 积分`). */
export function formatMetricValueExact(metric: UsageMetric): string {
  return formatMetricValueWith(metric, true)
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
