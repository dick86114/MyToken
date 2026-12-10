import type { AccountSnapshot, Credential, NormalizedMetric } from '../domain/types'
import { providerMetadata } from '../domain/metadata'
import { requestJson } from './http'
import { signVolcengineRequest } from './signing'
import {
  type AdapterOptions,
  boolField,
  finalizeSnapshot,
  flexibleNumber,
  millisToUnix,
  numberField,
  objectField,
  parseFlexibleTime,
  percentOf,
  requireKind,
  secondsToUnix,
  snapshotWith,
  stringField,
  arrayField,
} from './shared'

const VOLCENGINE_DEFAULT_ENDPOINT = 'https://ark.cn-beijing.volcengineapi.com/'

interface UsageWindow {
  Quota?: number | string
  Used?: number | string
  ResetTime?: number | string
  SubscribeTime?: number | string
}

interface QuotaItem {
  Level?: string
  Percent?: number | string
  ResetTimestamp?: number | string
}

interface VolcengineUsageResult {
  AFPFiveHour?: UsageWindow
  AFPWeekly?: UsageWindow
  AFPMonthly?: UsageWindow
  AFPDaily?: UsageWindow
  PlanType?: string
  QuotaUsage?: QuotaItem[]
}

function codingMetric(level: string | undefined): [string, string] | null {
  switch ((level ?? '').trim().toLowerCase()) {
    case 'session':
    case '5h':
    case 'fivehour':
    case 'five_hour':
    case 'five-hour':
      return ['fiveHour', '近 5 小时用量']
    case 'weekly':
    case 'week':
    case '1w':
    case '7d':
    case 'seven_day':
      return ['weekly', '近一周用量']
    case 'monthly':
    case 'month':
    case '1m':
    case '30d':
      return ['monthly', '近一月用量']
    default:
      return null
  }
}

async function signedPost(
  endpoint: string,
  action: string,
  body: string,
  credential: { accessKeyID: string; secretAccessKey: string; region: string },
  now: Date,
): Promise<unknown> {
  const target = new URL(endpoint)
  target.searchParams.set('Action', action)
  target.searchParams.set('Version', '2024-01-01')
  const signed = await signVolcengineRequest({
    method: 'POST',
    target,
    headers: { 'Content-Type': 'application/json' },
    body,
    credential,
    date: now,
    service: 'ark',
    requestType: 'request',
  })
  return requestJson<unknown>(target.toString(), {
    method: 'POST',
    headers: signed.headers,
    body,
  })
}

export async function fetchVolcengine(
  credential: Credential,
  secret: string,
  options: AdapterOptions = {},
): Promise<AccountSnapshot> {
  requireKind(credential, 'volcengine', 'accessKeyPair')
  const metadata = providerMetadata('volcengine', credential.metadata, options.allowPrivate ?? true)
  const now = options.now ?? new Date()
  const endpoint = options.baseURL ?? VOLCENGINE_DEFAULT_ENDPOINT
  const access = {
    accessKeyID: metadata.accessKeyID,
    secretAccessKey: secret,
    region: metadata.region,
  }
  const isCoding = metadata.planType === 'coding'
  const requestedPlan = isCoding ? 'CodingPlan' : 'AgentPlan'

  const planBody = JSON.stringify({ Plan: requestedPlan })
  const planPayload = await signedPost(endpoint, 'GetPersonalPlan', planBody, access, now)
  const plan = objectField(planPayload, 'Result')
  if (!plan) throw new Error('volcengine: personal plan was not found')

  const usageAction = isCoding ? 'GetCodingPlanUsage' : 'GetAFPUsage'
  const modelAction = isCoding ? 'ListArkCodingPlanModel' : 'ListArkAgentPlanModel'
  const usagePayload = await signedPost(endpoint, usageAction, '{}', access, now)
  const usage = objectField(usagePayload, 'Result') as VolcengineUsageResult | null
  if (!usage) throw new Error('volcengine: usage response is empty')

  const modelPayload = await signedPost(endpoint, modelAction, planBody, access, now)
  const modelResult = objectField(modelPayload, 'Result')
  const allowedModels = arrayField(modelResult, 'Datas')
    .map((item) => stringField(item, 'ModelID'))
    .filter(Boolean)

  const metrics: NormalizedMetric[] = []
  const windows: Array<{ id: string; label: string; data?: UsageWindow }> = [
    { id: 'fiveHour', label: '近 5 小时用量', data: usage.AFPFiveHour },
    { id: 'weekly', label: '近一周用量', data: usage.AFPWeekly },
    { id: 'monthly', label: '近一月用量', data: usage.AFPMonthly },
  ]
  for (const window of windows) {
    if (!window.data) continue
    const quota = flexibleNumber(window.data.Quota) ?? 0
    if (quota <= 0) continue
    const used = flexibleNumber(window.data.Used) ?? 0
    metrics.push({
      id: window.id,
      label: window.label,
      semantic: 'usedQuota',
      usedPercent: percentOf(used, quota),
      balanceValue: null,
      value: null,
      currency: '',
      resetAt: millisToUnix(numberField(window.data, 'ResetTime')),
    })
  }
  const quotaUsage = Array.isArray(usage.QuotaUsage) ? usage.QuotaUsage : []
  if (metrics.length === 0 && quotaUsage.length > 0) {
    quotaUsage.forEach((item, index) => {
      const mapped = codingMetric(item.Level)
      const id = mapped?.[0] ?? `coding-${index}`
      const label = mapped?.[1] ?? (item.Level || 'Coding Plan')
      metrics.push({
        id,
        label,
        semantic: 'usedQuota',
        usedPercent: flexibleNumber(item.Percent) ?? 0,
        balanceValue: null,
        value: null,
        currency: '',
        resetAt: secondsToUnix(numberField(item, 'ResetTimestamp')),
      })
    })
  }
  if (metrics.length === 0) throw new Error('volcengine: usage response has no quota windows')

  const configuredPlan = isCoding ? 'Coding Plan' : 'Agent Plan'
  const planType = stringField(plan, 'PlanType') || stringField(usage, 'PlanType')
  const planName = planType ? `${planType} Plan` : configuredPlan
  const autoRenew = boolField(plan, 'AutoRenew')
  const billingMode =
    autoRenew === null ? '' : autoRenew ? '自动续费' : '单次订阅'

  return finalizeSnapshot(
    snapshotWith(credential, {
      kind: 'periodic',
      planName,
      statusText: stringField(plan, 'Status'),
      billingMode,
      allowedModels,
      subscriptionEndAt: parseFlexibleTime(plan.EndTime),
      metrics,
    }, now),
    now,
  )
}

