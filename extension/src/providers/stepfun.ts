import type {
  AccountSnapshot,
  Credential,
  NormalizedMetric,
} from '../domain/types'
import { providerMetadata } from '../domain/metadata'
import { healthForBalance, healthFromMetrics } from '../domain/health'
import { ProviderRequestError, joinURL, requestJson } from './http'
import {
  type AdapterOptions,
  balanceMetric,
  finalizeSnapshot,
  firstNonEmpty,
  flexibleNumber,
  millisToUnix,
  percentOf,
  requireKind,
  snapshotWith,
  statusMetric,
  valueMetric,
} from './shared'

const STEPFUN_DEFAULT_BASE_URL = 'https://api.stepfun.com'
const STEPFUN_INSUFFICIENT_BALANCE = '阶跃星辰：账户余额不足，请充值'
const STEPFUN_UNSUBSCRIBED = '阶跃星辰：当前 API Key 未订阅 Step Plan，请切换为按量计费'
const STEPFUN_NO_QUOTA = '阶跃星辰：Step Plan 暂无可读额度'

interface StepFunAccountResponse {
  type?: string
  balance?: number | string
  total_cash_balance?: number | string
  total_voucher_balance?: number | string
}

interface StepFunModelsResponse {
  data?: Array<{ id?: string }>
}

interface StepFunPlanResponse {
  plan?: {
    state?: string
    name?: string
    subscription?: { id?: string; expires_at_ms?: number | string }
  }
  quota?: {
    allowed?: boolean
    reason?: string | null
    credit_buckets?: Array<{
      type?: string
      total?: number | string
      remaining?: number | string
      expires_at_ms?: number | string
    }>
  }
}

/** StepFun returns 402 for an exhausted balance; surface a readable message. */
async function requestStepFun<T>(url: string, secret: string): Promise<T> {
  try {
    return await requestJson<T>(url, {
      headers: { Authorization: `Bearer ${secret}`, Accept: 'application/json' },
    })
  } catch (error) {
    if (error instanceof ProviderRequestError && error.status === 402) {
      throw new Error(STEPFUN_INSUFFICIENT_BALANCE)
    }
    throw error
  }
}

function billingMode(planName: string | undefined): string {
  if (!planName) return ''
  if (planName.includes('季付')) return '季付'
  if (planName.includes('年付')) return '年付'
  if (planName.includes('月付')) return '月付'
  return ''
}

async function fetchAPIUsage(
  credential: Credential,
  secret: string,
  baseURL: string,
  now: Date,
  warningThreshold: number | null,
): Promise<AccountSnapshot> {
  const account = await requestStepFun<StepFunAccountResponse>(
    joinURL(baseURL, '/v1/accounts'),
    secret,
  )
  if (account.balance === undefined || account.balance === null) {
    throw new Error('stepfun: invalid account response')
  }

  let allowedModels: string[] = []
  try {
    const models = await requestStepFun<StepFunModelsResponse>(
      joinURL(baseURL, '/v1/models'),
      secret,
    )
    allowedModels = (models.data ?? [])
      .map((model) => (model.id ?? '').trim())
      .filter(Boolean)
  } catch {
    allowedModels = []
  }

  const isPostpaid = (account.type ?? '').trim().toLowerCase() === 'postpaid'
  const balance = flexibleNumber(account.balance) ?? 0
  const isAvailable = isPostpaid || balance > 0
  const health = isPostpaid
    ? 'normal'
    : healthForBalance(balance, warningThreshold, isAvailable)

  const metrics: NormalizedMetric[] = [
    balanceMetric('balance', '余额', balance, 'CNY'),
    valueMetric('toppedUpBalance', '充值余额', flexibleNumber(account.total_cash_balance) ?? 0, 'CNY'),
    valueMetric('grantedBalance', '赠金余额', flexibleNumber(account.total_voucher_balance) ?? 0, 'CNY'),
    statusMetric('availability', '账户状态', isAvailable ? 1 : 0),
  ]

  return finalizeSnapshot(
    snapshotWith(
      credential,
      {
        kind: 'balance',
        planName: 'API 余额',
        statusText: isAvailable ? '' : '余额不足',
        billingMode: isPostpaid ? '后付费' : '预付费',
        allowedModels,
        metrics,
      },
      now,
      health,
    ),
    now,
  )
}

async function fetchPlanUsage(
  credential: Credential,
  secret: string,
  baseURL: string,
  now: Date,
): Promise<AccountSnapshot> {
  const response = await requestStepFun<StepFunPlanResponse>(
    joinURL(baseURL, '/step_plan/v1/usage'),
    secret,
  )
  const plan = response.plan
  if (
    !plan ||
    !plan.subscription ||
    (plan.state ?? '').trim().toLowerCase() !== 'known'
  ) {
    throw new Error(STEPFUN_UNSUBSCRIBED)
  }

  const quota = response.quota
  const buckets = quota?.credit_buckets ?? []
  const allowed = quota?.allowed === true
  const reason = (quota?.reason ?? '').trim()
  const subscriptionEnd = millisToUnix(flexibleNumber(plan.subscription.expires_at_ms))

  let mainIndex = buckets.findIndex(
    (bucket) => (bucket.type ?? '').trim().toLowerCase() === 'subscription',
  )
  if (mainIndex < 0) {
    let earliest: number | null = null
    let found = false
    buckets.forEach((bucket, index) => {
      const total = flexibleNumber(bucket.total) ?? 0
      const remaining = flexibleNumber(bucket.remaining) ?? 0
      if (total <= 0 && remaining <= 0) return
      const expiry = millisToUnix(flexibleNumber(bucket.expires_at_ms))
      if (!found || (expiry !== null && (earliest === null || expiry < earliest))) {
        mainIndex = index
        earliest = expiry
        found = true
      }
    })
  }
  if (mainIndex < 0) throw new Error(STEPFUN_NO_QUOTA)

  const progress: Array<{ metric: NormalizedMetric; expiry: number | null }> = []
  buckets.forEach((bucket, index) => {
    const isMain = index === mainIndex
    const total = flexibleNumber(bucket.total) ?? 0
    const remaining = flexibleNumber(bucket.remaining) ?? 0
    if (!isMain && total <= 0 && remaining <= 0) return
    const expiry = millisToUnix(flexibleNumber(bucket.expires_at_ms)) ?? subscriptionEnd
    const used = Math.max(0, total - remaining)
    const type = (bucket.type ?? '').trim()
    progress.push({
      metric: {
        id: isMain ? 'plan-total' : `bonus-${type || 'unknown'}`,
        label: isMain ? '本月额度' : '加油包额度',
        semantic: 'usedQuota',
        usedPercent: percentOf(used, total),
        balanceValue: null,
        value: null,
        currency: '',
        resetAt: expiry,
      },
      expiry,
    })
  })
  progress.sort((left, right) => {
    if (left.expiry === null) return right.expiry === null ? 0 : 1
    if (right.expiry === null) return -1
    return left.expiry - right.expiry
  })

  const metrics: NormalizedMetric[] = [
    ...progress.map((entry) => entry.metric),
    statusMetric('plan-status', '订阅状态', allowed ? 1 : 0),
  ]
  const health = healthFromMetrics(progress.map((entry) => entry.metric))

  return finalizeSnapshot(
    snapshotWith(
      credential,
      {
        kind: 'periodic',
        planName: plan.name?.trim() || 'Step Plan',
        statusText: allowed ? '' : reason || '不可用',
        billingMode: billingMode(plan.name),
        subscriptionEndAt: subscriptionEnd,
        allowedModels: [],
        metrics,
      },
      now,
      health,
    ),
    now,
  )
}

/**
 * StepFun adapter, aligned with the macOS StepFunUsageProvider. Both billing
 * modes use the same Step API Key; `metadata.usageKind` selects `api` (default)
 * or `plan`.
 */
export async function fetchStepFun(
  credential: Credential,
  secret: string,
  options: AdapterOptions = {},
): Promise<AccountSnapshot> {
  requireKind(credential, 'stepfun', 'apiKey')
  const metadata = providerMetadata('stepfun', credential.metadata, options.allowPrivate ?? true)
  const now = options.now ?? new Date()
  const baseURL = firstNonEmpty(options.baseURL, STEPFUN_DEFAULT_BASE_URL)
  const key = secret.trim()
  if (!key) throw new Error('stepfun: API Key is required')

  const usageKind = (metadata.usageKind || 'api').toLowerCase()
  if (usageKind === 'plan') return fetchPlanUsage(credential, key, baseURL, now)
  if (usageKind === 'api') {
    return fetchAPIUsage(credential, key, baseURL, now, metadata.balanceWarningThreshold)
  }
  throw new Error('stepfun usageKind must be api|plan')
}
