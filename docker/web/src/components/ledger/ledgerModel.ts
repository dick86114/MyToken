import { providerLabel } from '../../api/providers'
import type { AccountBalance, AccountSummary, HealthStatus, UsageMetric } from '../../api/types'
import {
  formatMetricValue,
  formatMetricValueExact,
  formatMoney,
  formatMoneyExact,
  formatNumber,
  isKnownCurrency,
} from '../../utils/format'
import { isAlerting } from '../../utils/health'
import { accountSubtitle } from '../../utils/account'
import { toMillis, type Timestamp } from '../../utils/time'

export type LedgerStatusFilter = 'all' | 'attention' | 'auth_failed' | 'stale' | 'disabled'
export type LedgerSort = 'default' | 'usage' | 'name' | 'sync'

export interface LedgerStatusFilterOption {
  value: LedgerStatusFilter
  label: string
  countKey: LedgerStatusFilter
}

export const LEDGER_STATUS_FILTERS: readonly LedgerStatusFilterOption[] = [
  { value: 'all', label: '全部', countKey: 'all' },
  { value: 'attention', label: '需关注', countKey: 'attention' },
  { value: 'auth_failed', label: '认证失效', countKey: 'auth_failed' },
  { value: 'stale', label: '已陈旧', countKey: 'stale' },
  { value: 'disabled', label: '已停用', countKey: 'disabled' },
]

export interface LedgerSortOption {
  value: LedgerSort
  label: string
}

export const LEDGER_SORT_OPTIONS: readonly LedgerSortOption[] = [
  { value: 'default', label: '默认排序' },
  { value: 'usage', label: '用量最高优先' },
  { value: 'name', label: '按名称 A → Z' },
  { value: 'sync', label: '最近同步优先' },
]

export interface LedgerCounts {
  all: number
  attention: number
  auth_failed: number
  stale: number
  disabled: number
}

export interface LedgerOtherItem {
  id: string
  label: string
  value: string
  title: string
  exactLabel?: string
}

export interface LedgerBalanceView {
  /** Primary amount; unknown credit units render the exact value with unit. */
  amount: string
  exact: string
  /** Compact hint (e.g. `≈ 3.8k`) for unknown credit units. */
  compact?: string
  composition: string | null
  days: number | null
}

export interface LedgerMiniBalanceView {
  label: string
  amount: string
  exact: string
  compact?: string
}

export interface LedgerPrimaryValueView {
  label: string
  display: string
  exact: string
  detail: string | null
  /** Compact hint (e.g. `≈ 3.8k`) for unknown credit units. */
  compact?: string
}

export type LedgerUsageMode = 'windows' | 'balance' | 'valueGrid' | 'mixed' | 'value' | 'empty'

export interface LedgerUsageView {
  mode: LedgerUsageMode
  meters: UsageMetric[]
  balance: LedgerBalanceView | null
  mixedBalance: LedgerMiniBalanceView | null
  primaryValue: LedgerPrimaryValueView | null
  primaryMetricId: string | null
  balanceMetricId: string | null
}

/** Resolves a metric reset target from `resetAt` or a relative `resetInSeconds`. */
export function meterResetTarget(
  resetAt?: Timestamp,
  resetInSeconds?: number | null,
): Timestamp {
  if (resetAt !== null && resetAt !== undefined) return resetAt
  if (resetInSeconds !== null && resetInSeconds !== undefined) {
    return Date.now() + resetInSeconds * 1000
  }
  return null
}

/** Percent label used in the ledger: keeps one decimal for fractional values. */
export function formatMeterPercent(percent: number | null | undefined): string {
  if (percent === null || percent === undefined || !Number.isFinite(percent)) return '—'
  return Number.isInteger(percent) ? `${percent}%` : `${percent.toFixed(1)}%`
}

function isPercentMetric(metric: UsageMetric): boolean {
  return (
    metric.percent !== null &&
    metric.percent !== undefined &&
    Number.isFinite(metric.percent)
  )
}

function findBalanceMetric(metrics: UsageMetric[]): UsageMetric | null {
  return (
    metrics.find(
      (metric) =>
        !isPercentMetric(metric) &&
        (metric.semantic === 'balance' ||
          (metric.balance !== null &&
            metric.balance !== undefined &&
            metric.semantic !== 'value')),
    ) ?? null
  )
}

export function isDisabledAccount(account: AccountSummary): boolean {
  return account.enabled === false || account.healthStatus === 'disabled'
}

export function isStaleAccount(account: AccountSummary): boolean {
  if (isDisabledAccount(account)) return false
  return account.healthStatus === 'stale' || account.stale === true
}

/** Health status used by the ledger pill/filter, promoting `stale` flags. */
export function effectiveHealthStatus(account: AccountSummary): HealthStatus {
  if (isDisabledAccount(account)) return 'disabled'
  const status = account.healthStatus
  if (
    status === 'auth_failed' ||
    status === 'warning' ||
    status === 'critical' ||
    status === 'stale'
  ) {
    return status
  }
  if (isStaleAccount(account)) return 'stale'
  return status || 'normal'
}

export function isAttentionAccount(account: AccountSummary): boolean {
  if (isDisabledAccount(account)) return false
  return isAlerting(effectiveHealthStatus(account)) || isStaleAccount(account)
}

/** Inline auth-failure reason for `auth_failed` rows. */
export function authFailureReason(account: AccountSummary): string | null {
  if (effectiveHealthStatus(account) !== 'auth_failed') return null
  const error = account.lastError?.trim()
  const reason = account.pauseReason?.trim()
  if (error) return error
  if (reason) return reason
  return account.autoPaused
    ? '401 认证失败，已自动熔断并暂停采集'
    : '401 认证失败，请重新授权或更新密钥'
}

function staleAgeLabel(millis: number, now: number): string | null {
  const seconds = Math.max(0, Math.round((now - millis) / 1000))
  if (seconds < 60) return null
  if (seconds < 3600) return `${Math.floor(seconds / 60)} 分钟`
  if (seconds < 86400) {
    const hours = Math.floor(seconds / 3600)
    const minutes = Math.floor((seconds % 3600) / 60)
    return minutes > 0 ? `${hours} 小时 ${minutes} 分钟` : `${hours} 小时`
  }
  const days = Math.floor(seconds / 86400)
  const hours = Math.floor((seconds % 86400) / 3600)
  return hours > 0 ? `${days} 天 ${hours} 小时` : `${days} 天`
}

/** Inline amber note for `stale` rows. */
export function staleNotice(account: AccountSummary, now = Date.now()): string | null {
  if (!isStaleAccount(account)) return null
  const millis = toMillis(account.fetchedAt)
  const age = millis === null ? null : staleAgeLabel(millis, now)
  return age
    ? `数据已陈旧：最近 ${age}同步未成功，以下为最后已知值`
    : '数据已陈旧：以下为最后已知值'
}

export function meaningfulStatusText(account: AccountSummary): string | null {
  const text = account.statusText?.trim()
  if (!text) return null
  if (/^(active|ok|normal|enabled)$/i.test(text)) return null
  return text
}

/** Search by name, subtitle, provider and balance currency (case-insensitive). */
export function matchesLedgerSearch(account: AccountSummary, query: string): boolean {
  const trimmed = query.trim().toLowerCase()
  if (!trimmed) return true
  const metricCurrencies = (account.metrics ?? [])
    .filter(
      (metric) =>
        Boolean(metric.currency?.trim()) &&
        (metric.semantic === 'balance' ||
          (metric.balance !== null && metric.balance !== undefined)),
    )
    .map((metric) => metric.currency ?? '')
  const haystack = [
    account.name,
    accountSubtitle(account) ?? '',
    providerLabel(account.providerId),
    account.providerId,
    account.providerName ?? '',
    account.balance?.currency ?? '',
    account.balance?.composition ?? '',
    ...metricCurrencies,
  ]
    .join(' ')
    .toLowerCase()
  return trimmed.split(/\s+/).every((token) => haystack.includes(token))
}

export function maxPercent(account: AccountSummary): number {
  let max = -1
  for (const metric of account.metrics) {
    if (isPercentMetric(metric)) {
      max = Math.max(max, metric.percent as number)
    }
  }
  return max
}

/** Stable sort with explicit original-index tie-breaking. */
export function sortAccounts(
  accounts: readonly AccountSummary[],
  sort: LedgerSort,
): AccountSummary[] {
  const list = accounts.map((account, index) => ({ account, index }))
  if (sort === 'usage') {
    list.sort((a, b) => {
      const diff = maxPercent(b.account) - maxPercent(a.account)
      return diff !== 0 ? diff : a.index - b.index
    })
  } else if (sort === 'name') {
    list.sort((a, b) => {
      const diff = a.account.name.localeCompare(b.account.name, 'zh-Hans-CN')
      return diff !== 0 ? diff : a.index - b.index
    })
  } else if (sort === 'sync') {
    list.sort((a, b) => {
      const ta = toMillis(a.account.fetchedAt)
      const tb = toMillis(b.account.fetchedAt)
      if (ta === null && tb === null) return a.index - b.index
      if (ta === null) return 1
      if (tb === null) return -1
      if (ta !== tb) return tb - ta
      return a.index - b.index
    })
  }
  return list.map((entry) => entry.account)
}

export function filterActiveAccounts(
  accounts: readonly AccountSummary[],
  options: { query: string; statusFilter: LedgerStatusFilter; providerFilter: string },
): AccountSummary[] {
  return accounts.filter((account) => {
    if (isDisabledAccount(account)) return false
    if (options.providerFilter !== 'all' && account.providerId !== options.providerFilter) {
      return false
    }
    if (!matchesLedgerSearch(account, options.query)) return false
    switch (options.statusFilter) {
      case 'all':
        return true
      case 'attention':
        return isAttentionAccount(account)
      case 'auth_failed':
        return effectiveHealthStatus(account) === 'auth_failed'
      case 'stale':
        return isStaleAccount(account)
      case 'disabled':
        return false
    }
  })
}

export function filterDisabledAccounts(
  accounts: readonly AccountSummary[],
  options: { query: string; providerFilter: string },
): AccountSummary[] {
  return accounts.filter((account) => {
    if (!isDisabledAccount(account)) return false
    if (options.providerFilter !== 'all' && account.providerId !== options.providerFilter) {
      return false
    }
    return matchesLedgerSearch(account, options.query)
  })
}

export function ledgerCounts(accounts: readonly AccountSummary[]): LedgerCounts {
  const counts: LedgerCounts = {
    all: 0,
    attention: 0,
    auth_failed: 0,
    stale: 0,
    disabled: 0,
  }
  for (const account of accounts) {
    if (isDisabledAccount(account)) {
      counts.disabled += 1
      continue
    }
    counts.all += 1
    const status = effectiveHealthStatus(account)
    if (isAlerting(status) || isStaleAccount(account)) counts.attention += 1
    if (status === 'auth_failed') counts.auth_failed += 1
    if (isStaleAccount(account)) counts.stale += 1
  }
  return counts
}

function compactCreditHint(
  amount: number | string,
  currency: string,
): string | undefined {
  const compactNumber = formatMoney(amount, currency)
  const plainNumber = formatNumber(amount)
  return compactNumber !== plainNumber ? `≈ ${compactNumber}` : undefined
}

/** Balance display model; unknown credit units show the exact value + unit and a compact hint. */
export function ledgerBalanceView(balance: AccountBalance): LedgerBalanceView {
  const currency = balance.currency ?? ''
  const composition = balance.composition?.trim() || null
  const days = balance.estimatedRemainingDays ?? null
  if (!isKnownCurrency(currency)) {
    const exact = formatMoneyExact(balance.amount, currency)
    return {
      amount: exact,
      exact,
      compact: compactCreditHint(balance.amount, currency),
      composition,
      days,
    }
  }
  return {
    amount: formatMoney(balance.amount, currency),
    exact: formatMoneyExact(balance.amount, currency),
    composition,
    days,
  }
}

function ledgerPrimaryValueView(metric: UsageMetric): LedgerPrimaryValueView {
  const exact = formatMetricValueExact(metric)
  const display = formatMetricValue(metric)
  const unknownCurrency = Boolean(metric.currency && !isKnownCurrency(metric.currency))
  const showExact = unknownCurrency ? exact : display
  const rawValue = metric.value ?? metric.balance
  let compact: string | undefined
  if (
    unknownCurrency &&
    metric.currency &&
    rawValue !== null &&
    rawValue !== undefined &&
    rawValue !== ''
  ) {
    const numeric = typeof rawValue === 'number' ? rawValue : Number(rawValue)
    if (Number.isFinite(numeric)) compact = compactCreditHint(numeric, metric.currency)
  }
  return {
    label: metric.label,
    display: showExact,
    exact,
    detail: metric.detail?.trim() || null,
    ...(compact ? { compact } : {}),
  }
}

/** Concise screen-reader summary for a ledger row's usage cell. */
export function ledgerUsageSummary(usage: LedgerUsageView): string {
  if (usage.balance) {
    const parts = [usage.balance.amount]
    if (usage.balance.days !== null) parts.push(`预计可用 ${usage.balance.days} 天`)
    return parts.join('，')
  }
  const parts: string[] = []
  for (const metric of usage.meters) {
    parts.push(`${metric.label} ${formatMeterPercent(metric.percent)}`)
  }
  if (usage.mixedBalance) {
    parts.push(`${usage.mixedBalance.label} ${usage.mixedBalance.amount}`)
  }
  if (usage.primaryValue) {
    parts.push(`${usage.primaryValue.label} ${usage.primaryValue.display}`)
  }
  return parts.join('，')
}

function emptyUsage(): LedgerUsageView {
  return {
    mode: 'empty',
    meters: [],
    balance: null,
    mixedBalance: null,
    primaryValue: null,
    primaryMetricId: null,
    balanceMetricId: null,
  }
}

/** Derives the usage cell for every provider shape (windows/balance/valueGrid/mixed). */
export function ledgerUsage(account: AccountSummary): LedgerUsageView {
  const metrics = account.metrics ?? []
  const percentMetrics = metrics.filter(isPercentMetric)
  const balanceMetric = findBalanceMetric(metrics)

  if (account.kind === 'balance') {
    if (account.balance) {
      return {
        ...emptyUsage(),
        mode: 'balance',
        balance: ledgerBalanceView(account.balance),
        balanceMetricId: balanceMetric?.id ?? null,
      }
    }
    if (balanceMetric && balanceMetric.balance !== null && balanceMetric.balance !== undefined) {
      return {
        ...emptyUsage(),
        mode: 'balance',
        balance: ledgerBalanceView({
          amount: balanceMetric.balance,
          currency: balanceMetric.currency ?? '',
          composition: balanceMetric.detail ?? null,
        }),
        balanceMetricId: balanceMetric.id,
      }
    }
  }

  if (account.kind === 'valueGrid') {
    const primary = percentMetrics[0] ?? metrics[0] ?? null
    if (!primary) return emptyUsage()
    if (isPercentMetric(primary)) {
      return {
        ...emptyUsage(),
        mode: 'valueGrid',
        meters: [primary],
        primaryMetricId: primary.id,
      }
    }
    return {
      ...emptyUsage(),
      mode: 'value',
      primaryValue: ledgerPrimaryValueView(primary),
      primaryMetricId: primary.id,
    }
  }

  if (percentMetrics.length > 0) {
    const meters = percentMetrics.slice(0, 3)
    if (balanceMetric && balanceMetric.balance !== null && balanceMetric.balance !== undefined) {
      const view = ledgerBalanceView({
        amount: balanceMetric.balance,
        currency: balanceMetric.currency ?? '',
      })
      return {
        ...emptyUsage(),
        mode: 'mixed',
        meters,
        mixedBalance: {
          label: balanceMetric.label,
          amount: view.amount,
          exact: view.exact,
          compact: view.compact,
        },
        balanceMetricId: balanceMetric.id,
      }
    }
    return { ...emptyUsage(), mode: 'windows', meters }
  }

  if (balanceMetric && balanceMetric.balance !== null && balanceMetric.balance !== undefined) {
    return {
      ...emptyUsage(),
      mode: 'balance',
      balance: ledgerBalanceView({
        amount: balanceMetric.balance,
        currency: balanceMetric.currency ?? '',
        composition: balanceMetric.detail ?? null,
      }),
      balanceMetricId: balanceMetric.id,
    }
  }

  if (metrics.length > 0) {
    return {
      ...emptyUsage(),
      mode: 'value',
      primaryValue: ledgerPrimaryValueView(metrics[0]),
      primaryMetricId: metrics[0].id,
    }
  }
  return emptyUsage()
}

/** Non-usage metrics shown in the secondary column (max 2 rows + "+N 项"). */
export function ledgerOtherItems(
  account: AccountSummary,
  usage: LedgerUsageView = ledgerUsage(account),
): LedgerOtherItem[] {
  const consumed = new Set<string>()
  for (const metric of usage.meters) consumed.add(metric.id)
  if (usage.primaryMetricId) consumed.add(usage.primaryMetricId)
  if (
    (usage.mode === 'balance' || usage.mode === 'mixed') &&
    usage.balanceMetricId
  ) {
    consumed.add(usage.balanceMetricId)
  }

  const items: LedgerOtherItem[] = []
  for (const metric of account.metrics ?? []) {
    if (consumed.has(metric.id)) continue
    if (isPercentMetric(metric)) {
      const percent = formatMeterPercent(metric.percent)
      items.push({
        id: metric.id,
        label: metric.label,
        value: percent,
        title: `${metric.label} ${percent}`,
      })
      continue
    }
    const exact = formatMetricValueExact(metric)
    const formatted = formatMetricValue(metric)
    const unknownCurrency = Boolean(metric.currency && !isKnownCurrency(metric.currency))
    items.push({
      id: metric.id,
      label: metric.label,
      value: unknownCurrency ? exact : formatted,
      title: exact || formatted,
      exactLabel: unknownCurrency ? exact : undefined,
    })
  }

  const statusText = meaningfulStatusText(account)
  if (statusText) {
    items.push({
      id: 'status-text',
      label: '状态说明',
      value: statusText,
      title: statusText,
      exactLabel: statusText,
    })
  }
  return items
}
