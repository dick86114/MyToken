const CURRENCY_SYMBOLS: Record<string, string> = {
  CNY: '¥',
  RMB: '¥',
  USD: '$',
  EUR: '€',
  GBP: '£',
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
  const code = (currency ?? 'CNY').toUpperCase()
  const symbol = CURRENCY_SYMBOLS[code]
  const formatted = new Intl.NumberFormat('zh-CN', {
    minimumFractionDigits: options.trimZero ? 0 : 2,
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

/** Cache-hit style ratio that may arrive as 0..1 or 0..100; returns 0..100. */
export function normalizeRatioPercent(value: number | null | undefined): number | null {
  if (value === null || value === undefined || !Number.isFinite(value)) return null
  return value >= 0 && value <= 1 ? value * 100 : value
}
