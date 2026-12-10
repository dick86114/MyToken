import type { AccountSnapshot, Credential, NormalizedMetric, SnapshotKind } from '../domain/types'
import { providerMetadata } from '../domain/metadata'
import { requestJson, joinURL } from './http'
import {
  type AdapterOptions,
  finalizeSnapshot,
  firstNonEmpty,
  parseISOTime,
  positive,
  requireKind,
  resolveUsed,
  snapshotWith,
  usedQuotaMetric,
} from './shared'

const ROUTIN_DEFAULT_BASE_URL = 'https://api.routin.ai'

interface RoutinUsageResponse {
  planName?: string
  type?: number | string
  status?: number | string
  startAt?: string
  endAt?: string
  dailyLimitUsd?: number | string
  weeklyLimitUsd?: number | string
  dailyUsedUsd?: number | string
  weeklyUsedUsd?: number | string
  dailyRemainingUsd?: number | string
  weeklyRemainingUsd?: number | string
  dayWindowEndAt?: string
  weekWindowEndAt?: string
  totalTokens?: number | string
  consumedTokens?: number | string
  remainingTokens?: number | string
  allowedModels?: string[]
}

function numeric(value: number | string | undefined): number | null {
  if (value === undefined || value === null || value === '') return null
  const parsed = Number(value)
  return Number.isFinite(parsed) ? parsed : null
}

function routinWindowMetric(
  id: string,
  label: string,
  limit: number | null,
  used: number | null,
  remaining: number | null,
  resetAt: number | null,
): NormalizedMetric | null {
  if (!positive(limit)) return null
  const usedValue = resolveUsed(limit, used, remaining)
  if (usedValue === null) return null
  return usedQuotaMetric(id, label, usedValue, limit, 'USD', resetAt)
}

export async function fetchRoutin(
  credential: Credential,
  secret: string,
  options: AdapterOptions = {},
): Promise<AccountSnapshot> {
  requireKind(credential, 'routin', 'bearerAPIKey')
  providerMetadata('routin', credential.metadata, options.allowPrivate ?? true)
  const now = options.now ?? new Date()
  const baseURL = firstNonEmpty(options.baseURL, ROUTIN_DEFAULT_BASE_URL.replace(/\/$/, ''))
  const response = await requestJson<RoutinUsageResponse>(joinURL(baseURL, '/plan/v1/usage'), {
    headers: { Authorization: `Bearer ${secret}`, Accept: 'application/json' },
  })

  const usageType = numeric(response.type) ?? 0
  const dailyLimit = numeric(response.dailyLimitUsd)
  const weeklyLimit = numeric(response.weeklyLimitUsd)
  const totalTokens = numeric(response.totalTokens)
  const hasPeriodicLimit = positive(dailyLimit) || positive(weeklyLimit)
  const hasTokenLimit = positive(totalTokens)

  let kind: SnapshotKind
  if (hasTokenLimit && !hasPeriodicLimit) kind = 'tokenPack'
  else if (hasPeriodicLimit && usageType === 1) kind = 'periodic'
  else if (hasTokenLimit && hasPeriodicLimit && usageType !== 1) kind = 'tokenPack'
  else if (hasPeriodicLimit) kind = 'periodic'
  else throw new Error('routin: response has no usable limit')

  const metrics: NormalizedMetric[] = []
  if (kind === 'tokenPack') {
    const metric = routinWindowMetric(
      'token',
      'Token',
      totalTokens,
      numeric(response.consumedTokens),
      numeric(response.remainingTokens),
      null,
    )
    if (metric) {
      metric.currency = ''
      metrics.push(metric)
    }
  } else {
    const fiveHour = routinWindowMetric(
      'fiveHour',
      '5 小时',
      dailyLimit,
      numeric(response.dailyUsedUsd),
      numeric(response.dailyRemainingUsd),
      parseISOTime(response.dayWindowEndAt),
    )
    if (fiveHour) metrics.push(fiveHour)
    const weekly = routinWindowMetric(
      'weekly',
      '周',
      weeklyLimit,
      numeric(response.weeklyUsedUsd),
      numeric(response.weeklyRemainingUsd),
      parseISOTime(response.weekWindowEndAt),
    )
    if (weekly) metrics.push(weekly)
  }
  if (metrics.length === 0) throw new Error('routin: response has no usable metrics')

  return finalizeSnapshot(
    snapshotWith(credential, {
      kind,
      planName: response.planName ?? '',
      allowedModels: response.allowedModels ?? [],
      subscriptionEndAt: parseISOTime(response.endAt),
      metrics,
    }, now),
    now,
  )
}
