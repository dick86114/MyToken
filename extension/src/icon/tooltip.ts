import type { AccountSnapshot, Credential } from '../domain/types'
import {
  balanceMetric,
  formatClock,
  formatCurrencyExact,
  formatResetRelative,
  gaugeMetric,
  isUnknownCurrency,
  resolveThresholds,
  severity,
} from '../domain/health'

export interface TooltipInput {
  credentials: Credential[]
  snapshots: Record<string, AccountSnapshot>
  refreshAt: number
  mode: 'standalone' | 'docker'
  now?: number
  maxRows?: number
}

function shortLabel(label: string): string {
  const value = label.trim()
  if (value.includes('5 小时') || value.includes('5小时')) return '5h'
  if (value.includes('周')) return '周'
  if (value.includes('月')) return '月'
  if (value.toLowerCase().includes('token')) return 'Token'
  return value
}

function summaryLine(snapshot: AccountSnapshot, now: number): string {
  const gauge = gaugeMetric(snapshot.metrics)
  if (gauge) {
    const used = Math.round(gauge.usedPercent ?? 0)
    const reset = gauge.resetAt ? ` · ${formatResetRelative(gauge.resetAt, now)}重置` : ''
    return `${shortLabel(gauge.label)} 已用 ${used}%${reset}`
  }
  const balance = balanceMetric(snapshot.metrics)
  if (balance && balance.balanceValue !== null) {
    const amount = formatCurrencyExact(balance.balanceValue, balance.currency)
    const reset = snapshot.subscriptionEndAt
      ? ` · ${formatResetRelative(snapshot.subscriptionEndAt, now)}`
      : ''
    return `余额 ${amount}${reset}`
  }
  const value = snapshot.metrics.find((metric) => metric.semantic === 'value' && metric.value !== null)
  if (value) {
    if (isUnknownCurrency(value.currency)) {
      return `${value.label} ${formatCurrencyExact(value.value ?? 0, value.currency)}`
    }
    return `${value.label} ${value.value}`
  }
  return snapshot.planName || '暂无数据'
}

/**
 * Native toolbar tooltip: first three enabled credentials with data, then the
 * actual clock time of the last refresh. No fake live indicator.
 */
export function buildTooltip(input: TooltipInput): string {
  const now = input.now ?? Date.now()
  const thresholds = { warning: 80, critical: 95 }
  const rows = input.credentials
    .filter((credential) => credential.isEnabled)
    .map((credential) => ({ credential, snapshot: input.snapshots[credential.id] }))
    .filter((row): row is { credential: Credential; snapshot: AccountSnapshot } => Boolean(row.snapshot))
    .sort((left, right) => {
      const severityDiff =
        severity(resolveThresholds(right.snapshot, thresholds)) -
        severity(resolveThresholds(left.snapshot, thresholds))
      if (severityDiff !== 0) return severityDiff
      const leftPercent = gaugeMetric(left.snapshot.metrics)?.usedPercent ?? 0
      const rightPercent = gaugeMetric(right.snapshot.metrics)?.usedPercent ?? 0
      return rightPercent - leftPercent
    })

  const clock = formatClock(input.refreshAt)
  const source = input.mode === 'docker' ? 'Docker 缓存' : '单机本地'
  const header = input.refreshAt
    ? `MyToken · ${clock} 更新`
    : `MyToken · ${source}`
  const maxRows = input.maxRows ?? 3
  const visible = rows.slice(0, maxRows)
  const hidden = rows.length - visible.length
  const lines = visible.map(
    ({ credential, snapshot }) => `${credential.name}：${summaryLine(snapshot, now)}`,
  )
  if (hidden > 0) lines.push(`其余 ${hidden} 个在用凭证 · ${source}`)
  return [header, ...lines].join('\n')
}
