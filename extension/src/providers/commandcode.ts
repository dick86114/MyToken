import type { AccountSnapshot, Credential, NormalizedMetric } from '../domain/types'
import { providerMetadata } from '../domain/metadata'
import { healthForBalance, healthFromMetrics, worseHealth } from '../domain/health'
import {
  COMMAND_CODE_SUBSCRIPTIONS_TIMEOUT_MS,
  DEFAULT_REQUEST_TIMEOUT_MS,
  joinURL,
  requestJson,
  withQuery,
} from './http'
import {
  type AdapterOptions,
  finalizeSnapshot,
  firstNonEmpty,
  flexibleNumber,
  maxFloat,
  millisToUnix,
  numberField,
  parseISOTime,
  percentOf,
  requireKind,
  snapshotWith,
  stringField,
  valueMetric,
} from './shared'

const COMMAND_CODE_DEFAULT_BASE_URL = 'https://api.commandcode.ai'

interface CreditsResponse {
  credits?: {
    planId?: string
    monthlyCredits?: number | string
    purchasedCredits?: number | string
    freeCredits?: number | string
  }
  windowLimits?: {
    /** 仅表示账号受窗口约束而非「正在限流」，保留解码，不参与窗口指标过滤。 */
    limited?: boolean | string
    fiveHour?: { used?: number | string; cap?: number | string; resetAt?: number | string }
    weekly?: { used?: number | string; cap?: number | string; resetAt?: number | string }
  }
}

interface SubscriptionResponse {
  data?: {
    planId?: string
    status?: string
    currentPeriodStart?: string
    currentPeriodEnd?: string
  }
}

interface UsageSummary {
  totalCost?: number | string
  totalCount?: number | string
}

interface ModelsResponse {
  data?: Array<{ id?: string }>
}

interface PlanInfo {
  name: string
  monthlyCredits: number | null
}

function planInfo(planID: string): PlanInfo {
  switch (planID) {
    case 'individual-go':
      return { name: 'Go', monthlyCredits: 10 }
    case 'individual-goat':
      return { name: 'GOAT', monthlyCredits: 70 }
    case 'individual-pro':
      return { name: 'Pro', monthlyCredits: 30 }
    case 'individual-pro-v1':
      return { name: 'Pro', monthlyCredits: 80 }
    case 'individual-provider':
      return { name: 'Provider', monthlyCredits: 15 }
    case 'individual-max':
      return { name: 'Max', monthlyCredits: 150 }
    case 'individual-ultra':
      return { name: 'Ultra', monthlyCredits: 300 }
    case 'teams-pro':
      return { name: 'Teams Pro', monthlyCredits: 40 }
    case '':
      return { name: '', monthlyCredits: null }
    default:
      return { name: planID, monthlyCredits: null }
  }
}

function statusText(status: string): string {
  switch (status) {
    case 'active':
      return '有效'
    case 'trialing':
      return '试用中'
    case 'past_due':
      return '逾期'
    case 'canceled':
    case 'cancelled':
      return '已取消'
    default:
      return status
  }
}

// 只要接口返回有效的滚动窗口就输出 5 小时/周指标。
// windowLimits.limited 表示账号受窗口约束而非「正在限流」：
// 真实响应在用量为 0% 时也返回 limited: true 与两份窗口，
// 且不限流/占位响应也可能携带窗口字段；窗口是否适用由 cap > 0 判定。
function windowMetrics(limits: CreditsResponse['windowLimits']): NormalizedMetric[] {
  if (!limits) return []
  const metrics: NormalizedMetric[] = []
  const windows: Array<{ id: string; label: string; data?: { used?: number | string; cap?: number | string; resetAt?: number | string } }> = [
    { id: 'five-hour', label: '5 小时', data: limits.fiveHour },
    { id: 'weekly', label: '周', data: limits.weekly },
  ]
  for (const window of windows) {
    if (!window.data) continue
    const cap = maxFloat(0, flexibleNumber(window.data.cap) ?? 0)
    if (cap <= 0) continue
    const used = maxFloat(0, flexibleNumber(window.data.used) ?? 0)
    metrics.push({
      id: window.id,
      label: window.label,
      semantic: 'usedQuota',
      usedPercent: percentOf(used, cap),
      balanceValue: null,
      value: null,
      currency: '$',
      resetAt: millisToUnix(numberField(window.data, 'resetAt')),
    })
  }
  return metrics
}

export async function fetchCommandCode(
  credential: Credential,
  secret: string,
  options: AdapterOptions = {},
): Promise<AccountSnapshot> {
  requireKind(credential, 'commandCode', 'bearerAPIKey')
  const metadata = providerMetadata('commandCode', credential.metadata, options.allowPrivate ?? true)
  const now = options.now ?? new Date()
  const baseURL = firstNonEmpty(options.baseURL, COMMAND_CODE_DEFAULT_BASE_URL)
  const headers = { Authorization: `Bearer ${secret}`, Accept: 'application/json' }

  async function getJSON<T>(
    path: string,
    query: Record<string, string | number> | undefined,
    timeoutMs: number,
  ): Promise<T> {
    const target = query ? withQuery(joinURL(baseURL, path), query) : joinURL(baseURL, path)
    const payload = await requestJson<T | { success?: boolean | string }>(target, {
      headers,
      timeoutMs,
    })
    if (payload && typeof payload === 'object' && 'success' in payload) {
      const success = (payload as { success?: boolean | string }).success
      if (success === false || success === 'false') {
        throw new Error('Command Code: request returned failure')
      }
    }
    return payload as T
  }

  const whoami = await getJSON<{ org?: { id?: string } }>('/alpha/whoami', { limits: '1' }, DEFAULT_REQUEST_TIMEOUT_MS)
  const orgID = stringField(whoami.org, 'id')

  const creditsQuery = orgID ? { orgId: orgID } : undefined
  const creditsResponse = await getJSON<CreditsResponse>(
    '/alpha/billing/credits',
    creditsQuery,
    DEFAULT_REQUEST_TIMEOUT_MS,
  )
  if (!creditsResponse.credits) throw new Error('Command Code: credits response is empty')

  const subscriptionResponse = await getJSON<SubscriptionResponse>(
    '/alpha/billing/subscriptions',
    creditsQuery,
    COMMAND_CODE_SUBSCRIPTIONS_TIMEOUT_MS,
  )
  const subscription = subscriptionResponse.data
  const periodStart = subscription?.currentPeriodStart ?? ''
  const periodEnd = subscription?.currentPeriodEnd ?? ''
  const status = subscription?.status ?? ''
  let planID = creditsResponse.credits.planId ?? ''
  if (subscription?.planId) planID = subscription.planId

  const summaryQuery: Record<string, string | number> = {}
  if (orgID) summaryQuery.orgId = orgID
  if (periodStart) summaryQuery.since = periodStart
  const summary = await getJSON<UsageSummary>(
    '/alpha/usage/summary',
    Object.keys(summaryQuery).length ? summaryQuery : undefined,
    DEFAULT_REQUEST_TIMEOUT_MS,
  )

  let allowedModels: string[] = []
  try {
    const models = await getJSON<ModelsResponse>('/provider/v1/models', undefined, DEFAULT_REQUEST_TIMEOUT_MS)
    allowedModels = (models.data ?? []).map((model) => (model.id ?? '').trim()).filter(Boolean)
  } catch {
    allowedModels = []
  }

  const credits = creditsResponse.credits
  const monthlyRemaining = maxFloat(0, flexibleNumber(credits.monthlyCredits) ?? 0)
  const purchasedRemaining = maxFloat(0, flexibleNumber(credits.purchasedCredits) ?? 0)
  const freeRemaining = maxFloat(0, flexibleNumber(credits.freeCredits) ?? 0)
  const totalRemaining = monthlyRemaining + purchasedRemaining + freeRemaining
  const totalSpent = maxFloat(0, flexibleNumber(summary.totalCost) ?? 0)
  const plan = planInfo(planID)
  const isActivePlan = status === 'active' || status === 'trialing'

  let totalPool = totalSpent + totalRemaining
  if (isActivePlan && plan.monthlyCredits !== null) {
    totalPool = maxFloat(plan.monthlyCredits, monthlyRemaining) + purchasedRemaining + freeRemaining
  }
  const totalUsed = maxFloat(0, totalPool - totalRemaining)

  const metrics: NormalizedMetric[] = [
    {
      id: 'credit-progress',
      label: '月',
      semantic: 'usedQuota',
      usedPercent: percentOf(totalUsed, totalPool),
      balanceValue: null,
      value: null,
      currency: '$',
      resetAt: parseISOTime(periodEnd),
    },
    valueMetric('credit-balance', '剩余额度', totalRemaining, '$'),
    valueMetric('monthly-remaining', '月度剩余', monthlyRemaining, '$'),
    valueMetric('purchased-remaining', '购买剩余', purchasedRemaining, '$'),
    valueMetric('free-remaining', '赠送剩余', freeRemaining, '$'),
    valueMetric('period-spent', '本周期消费', totalSpent, '$'),
    valueMetric('request-count', '累计请求', flexibleNumber(summary.totalCount) ?? 0),
    ...windowMetrics(creditsResponse.windowLimits),
  ]

  const balanceHealth = healthForBalance(totalRemaining, metadata.balanceWarningThreshold, true)
  const health = worseHealth(balanceHealth, healthFromMetrics(metrics))

  return finalizeSnapshot(
    snapshotWith(credential, {
      kind: 'periodic',
      planName: plan.name,
      statusText: statusText(status),
      billingMode: status,
      allowedModels,
      subscriptionEndAt: parseISOTime(periodEnd),
      metrics,
    }, now, health),
    now,
  )
}

