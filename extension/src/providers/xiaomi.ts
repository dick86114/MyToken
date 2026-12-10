import type { AccountSnapshot, Credential, NormalizedMetric } from '../domain/types'
import { providerMetadata } from '../domain/metadata'
import { healthForBalance, healthFromMetrics } from '../domain/health'
import { joinURL, requestJson, withQuery } from './http'
import {
  type AdapterOptions,
  arrayField,
  balanceMetric,
  boolField,
  finalizeSnapshot,
  firstNonEmpty,
  flexibleNumber,
  maxFloat,
  objectField,
  parseFlexibleTime,
  percentOf,
  requireKind,
  snapshotWith,
  statusMetric,
  stringField,
  unwrapData,
  valueMetric,
} from './shared'

const XIAOMI_OFFICIAL_BASE_URL = 'https://api.xiaomimimo.com/v1'
const XIAOMI_TOKEN_PLAN_BASE_URL = 'https://token-plan-cn.xiaomimimo.com/v1'
const XIAOMI_USAGE_EARLIEST_DATE = '2026-09-01'
const XIAOMI_DEFAULT_MODELS = [
  'mimo-v2.5-pro',
  'mimo-v2.5',
  'mimo-v2.5-asr',
  'mimo-v2.5-tts',
  'mimo-v2.5-tts-voicedesign',
  'mimo-v2.5-tts-voiceclone',
]

async function requestObject(target: string, secret: string): Promise<Record<string, unknown>> {
  const payload = await requestJson<unknown>(target, {
    headers: {
      Authorization: `Bearer ${secret}`,
      Accept: 'application/json, text/plain, */*',
      'Accept-Language': 'zh-CN,zh;q=0.9,en;q=0.8',
    },
  })
  if (!payload || typeof payload !== 'object' || Array.isArray(payload)) {
    throw new Error('xiaomi: response is not an object')
  }
  return payload as Record<string, unknown>
}

function firstObject(object: Record<string, unknown>, key: string): Record<string, unknown> | null {
  const items = arrayField(object, key)
  if (!items.length) return null
  const first = items[0]
  return first && typeof first === 'object' ? (first as Record<string, unknown>) : null
}

function firstNumber(object: Record<string, unknown> | null, ...keys: string[]): number {
  if (!object) return 0
  for (const key of keys) {
    const value = flexibleNumber(object[key])
    if (value !== null) return value
  }
  return 0
}

function firstNumberOptional(
  object: Record<string, unknown> | null,
  ...keys: string[]
): { value: number; found: boolean } {
  if (!object) return { value: 0, found: false }
  for (const key of keys) {
    const value = flexibleNumber(object[key])
    if (value !== null) return { value, found: true }
  }
  return { value: 0, found: false }
}

function capitalizeWords(value: string): string {
  return value
    .split(/\s+/)
    .filter(Boolean)
    .map((word) => word.charAt(0).toUpperCase() + word.slice(1))
    .join(' ')
}

function planName(planCode: string): string {
  if (!planCode.trim()) return 'Token Plan'
  const normalized = planCode.toLowerCase()
  for (const [suffix, label] of [
    ['_year', ' 年度套餐'],
    ['_month', ' 月度套餐'],
    ['_week', ' 周套餐'],
  ] as const) {
    if (normalized.endsWith(suffix)) {
      const base = normalized.slice(0, -suffix.length)
      return capitalizeWords(base.replace(/_/g, ' ')) + label
    }
  }
  return capitalizeWords(planCode.replace(/_/g, ' '))
}

function utcDate(date: Date): string {
  return date.toISOString().slice(0, 10)
}

async function fetchAPIUsage(
  credential: Credential,
  secret: string,
  baseURL: string,
  threshold: number | null,
  now: Date,
): Promise<AccountSnapshot> {
  const end = utcDate(now)
  const startCandidate = utcDate(new Date(now.getTime() - 30 * 24 * 60 * 60 * 1000))
  let start = startCandidate < XIAOMI_USAGE_EARLIEST_DATE ? XIAOMI_USAGE_EARLIEST_DATE : startCandidate
  if (start > end) start = end
  const usageURL = withQuery(joinURL(baseURL, '/platform/usage/daily'), {
    start_date: start,
    end_date: end,
  })

  const balancePayload = await requestObject(joinURL(baseURL, '/platform/balance'), secret)
  const usagePayload = await requestObject(usageURL, secret)

  const balanceRoot = unwrapData(balancePayload)
  const balanceInfo = firstObject(balanceRoot, 'balance_infos')
  if (!balanceInfo) throw new Error('xiaomi: balance response is incomplete')
  const currency = stringField(balanceInfo, 'currency').toUpperCase() || 'CNY'
  const cash = firstNumber(balanceInfo, 'cash_balance')
  const gift = firstNumber(balanceInfo, 'gift_balance')
  const availableRaw = firstNumberOptional(balanceInfo, 'total_available')
  const available = availableRaw.found ? availableRaw.value : cash + gift + firstNumber(balanceInfo, 'credit_available')
  const availability = boolField(balanceRoot, 'is_available')
  const isAvailable = availability === null ? available > 0 : availability
  const health = healthForBalance(available, threshold, isAvailable)

  const usageRoot = unwrapData(usagePayload)
  let records = arrayField(usageRoot, 'data')
  if (!records.length && Array.isArray(usagePayload.data)) records = usagePayload.data
  let totalCost = 0
  let totalTokens = 0
  let inputMiss = 0
  let output = 0
  let cache = 0
  for (const item of records) {
    if (!item || typeof item !== 'object') continue
    const record = item as Record<string, unknown>
    totalCost += firstNumber(record, 'consumed_amount')
    const recordCache = firstNumber(record, 'input_cache_hit_tokens')
    const recordMiss = firstNumber(record, 'input_cache_miss_tokens')
    const recordOutput = firstNumber(record, 'output_tokens')
    cache += recordCache
    inputMiss += recordMiss
    output += recordOutput
    totalTokens += maxFloat(firstNumber(record, 'total_tokens'), recordCache + recordMiss + recordOutput)
  }

  const metrics: NormalizedMetric[] = [
    balanceMetric('account-balance', '账户余额', available, currency),
    valueMetric('cash-balance', '现金余额', cash, currency),
    valueMetric('gift-balance', '赠送余额', gift, currency),
    valueMetric('total-consumption', '近 31 天消费', totalCost, currency),
    valueMetric('total-tokens', '近 31 天消耗', totalTokens),
    valueMetric('input-tokens', '未命中缓存', inputMiss),
    valueMetric('output-tokens', '输出', output),
    valueMetric('cache-tokens', '命中缓存', cache),
  ]

  return finalizeSnapshot(
    snapshotWith(credential, {
      kind: 'balance',
      planName: 'API 按量',
      statusText: '可用',
      billingMode: '按量计费',
      allowedModels: [...XIAOMI_DEFAULT_MODELS],
      metrics,
    }, now, health),
    now,
  )
}

async function fetchPlanUsage(
  credential: Credential,
  secret: string,
  baseURL: string,
  now: Date,
): Promise<AccountSnapshot> {
  const payload = await requestObject(joinURL(baseURL, '/platform/token_plan'), secret)
  const root = unwrapData(payload)
  const quota = objectField(root, 'quota')
  if (!quota) throw new Error('xiaomi: token plan response is incomplete')
  const totalCredits = firstNumber(quota, 'total_credits')
  const usedCredits = firstNumber(quota, 'used_credits')
  const remainingRaw = firstNumberOptional(quota, 'remaining_credits')
  const remaining = remainingRaw.found ? remainingRaw.value : maxFloat(0, totalCredits - usedCredits)
  const period = objectField(root, 'period')
  const periodEnd = parseFlexibleTime(period ? (period.end_at ?? period.endAt) : null)
  const expired = periodEnd !== null && periodEnd <= Math.floor(now.getTime() / 1000)
  const percent = percentOf(usedCredits, totalCredits)
  const autoRenew = boolField(root, 'auto_renew', 'autoRenew')
  const billingMode = autoRenew === null ? '' : autoRenew ? '自动续费' : '手动续费'

  const metrics: NormalizedMetric[] = [
    {
      id: 'plan-total',
      label: '套餐总量',
      semantic: 'usedQuota',
      usedPercent: percent,
      balanceValue: null,
      value: null,
      currency: '',
      resetAt: periodEnd,
    },
    statusMetric('plan-status', '订阅状态', expired ? 0 : 1),
  ]
  let health = expired ? 'critical' : healthFromMetrics(metrics)
  if (remaining <= 0 && totalCredits > 0 && !expired) health = 'critical'

  const planCode = stringField(root, 'plan_code') || stringField(root, 'planCode')
  return finalizeSnapshot(
    snapshotWith(credential, {
      kind: 'periodic',
      planName: planName(planCode),
      statusText: expired ? '已失效' : '有效',
      billingMode,
      allowedModels: [...XIAOMI_DEFAULT_MODELS],
      subscriptionEndAt: periodEnd,
      metrics,
    }, now, health),
    now,
  )
}

export async function fetchXiaomi(
  credential: Credential,
  secret: string,
  options: AdapterOptions = {},
): Promise<AccountSnapshot> {
  requireKind(credential, 'xiaomi', 'bearerAPIKey')
  const metadata = providerMetadata('xiaomi', credential.metadata, options.allowPrivate ?? true)
  const now = options.now ?? new Date()
  const key = secret.trim()
  const usageKind = metadata.usageKind || 'api'
  const lower = key.toLowerCase()

  if (lower.startsWith('sk-')) {
    if (usageKind !== 'api') {
      throw new Error('小米 MiMo：API 按量请使用 sk- 开头的普通 API Key')
    }
    const baseURL = firstNonEmpty(options.baseURL, XIAOMI_OFFICIAL_BASE_URL)
    return fetchAPIUsage(credential, key, baseURL, metadata.balanceWarningThreshold, now)
  }
  if (lower.startsWith('tp-')) {
    if (usageKind !== 'plan') {
      throw new Error('小米 MiMo：Token Plan 请使用 tp- 开头的专用 API Key')
    }
    const baseURL = firstNonEmpty(options.baseURL, XIAOMI_TOKEN_PLAN_BASE_URL)
    return fetchPlanUsage(credential, key, baseURL, now)
  }
  throw new Error('小米 MiMo：请使用官方 API Key（API 按量 sk-，Token Plan tp-）')

}
