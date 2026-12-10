import type { AccountSnapshot, Credential, NormalizedMetric } from '../domain/types'
import { providerMetadata } from '../domain/metadata'
import { joinURL, requestJson, withQuery } from './http'
import {
  type AdapterOptions,
  arrayField,
  finalizeSnapshot,
  firstNonEmpty,
  millisToUnix,
  numberField,
  objectField,
  percentOf,
  percentMetric,
  requireKind,
  snapshotWith,
  stringField,
  valueMetric,
} from './shared'

const GLM_DEFAULT_BASE_URL = 'https://api.z.ai'

function glmTimestamp(date: Date): string {
  const pad = (value: number) => String(value).padStart(2, '0')
  return (
    `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ` +
    `${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
  )
}

function startOfDay(date: Date): Date {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate(), 0, 0, 0, 0)
}

/** `glmWindowEnd`: today at hour:59:59 in local time. */
function windowEnd(date: Date): Date {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate(), date.getHours(), 59, 59, 0)
}

/** `glmActivityStart`: start of day, one year back. */
function activityStart(date: Date): Date {
  const start = startOfDay(date)
  start.setFullYear(start.getFullYear() - 1)
  return start
}

/** `glmActivityEnd`: tomorrow 00:00 minus one second. */
function activityEnd(date: Date): Date {
  const start = startOfDay(date)
  return new Date(start.getTime() + 24 * 60 * 60 * 1000 - 1000)
}

interface GLMContext {
  baseURL: string
  headers: Record<string, string>
}

async function glmObject(target: string, context: GLMContext): Promise<Record<string, unknown>> {
  const payload = await requestJson<unknown>(target, { headers: context.headers })
  if (!payload || typeof payload !== 'object' || Array.isArray(payload)) {
    throw new Error('glm: response is not an object')
  }
  return payload as Record<string, unknown>
}

function quotaMetrics(root: Record<string, unknown>): NormalizedMetric[] {
  const data = objectField(root, 'data')
  const limits = arrayField(data ?? root, 'limits')
  const source = limits.length ? limits : arrayField(root, 'limits')
  const metrics: NormalizedMetric[] = []
  let hasFiveHour = false
  let hasWeekly = false
  let hasZcode = false

  for (const item of source) {
    if (!item || typeof item !== 'object') continue
    const limit = item as Record<string, unknown>
    const percentage = numberField(limit, 'percentage')
    if (percentage === null) continue
    const limitType = (stringField(limit, 'type') || 'quota').toUpperCase()
    const unit = Math.trunc(numberField(limit, 'unit') ?? 0)
    const resetAt = millisToUnix(numberField(limit, 'nextResetTime'))

    if ((limitType === 'TOKENS_LIMIT' || limitType === 'CREDIT_LIMIT') && unit === 3) {
      if (!hasFiveHour) {
        metrics.push(percentMetric('five-hour', '5 小时用量', percentage, '', resetAt))
        hasFiveHour = true
      }
    } else if ((limitType === 'TOKENS_LIMIT' || limitType === 'CREDIT_LIMIT') && unit === 6) {
      if (!hasWeekly) {
        metrics.push(percentMetric('weekly', '每周用量', percentage, '', resetAt))
        hasWeekly = true
      }
    } else if (limitType === 'TIME_LIMIT') {
      if (hasZcode) continue
      const used = numberField(limit, 'currentValue') ?? percentage
      const limitValueRaw = numberField(limit, 'usage')
      const limitValue = limitValueRaw !== null && limitValueRaw > 0 ? limitValueRaw : 100
      const percent = percentOf(used, limitValue)
      if (percent === null) continue
      metrics.push({
        id: 'zcode-mcp',
        label: 'MCP 调用量',
        semantic: 'usedQuota',
        usedPercent: percent,
        balanceValue: null,
        value: null,
        currency: '',
        resetAt,
      })
      hasZcode = true
    }
  }
  return metrics
}

function modelCallMetric(root: Record<string, unknown>): NormalizedMetric | null {
  const totalUsage = objectField(objectField(root, 'data'), 'totalUsage')
  const count = numberField(totalUsage, 'totalModelCallCount')
  return count === null ? null : valueMetric('model-calls', '模型调用量', count)
}

function activityMetrics(root: Record<string, unknown> | null): NormalizedMetric[] {
  if (!root) return []
  const summary = objectField(objectField(root, 'data'), 'summary')
  if (!summary) return []
  const fields: Array<{ key: string; id: string; label: string }> = [
    { key: 'totalTokens', id: 'activity-total-tokens', label: '累计 Token 数' },
    { key: 'peakDailyTokens', id: 'activity-peak-tokens', label: '峰值 Token 数' },
    { key: 'totalUsageDurationMs', id: 'activity-usage-duration', label: '累计使用时长' },
    { key: 'currentStreakDays', id: 'activity-current-streak', label: '当前连续天数' },
    { key: 'longestStreakDays', id: 'activity-longest-streak', label: '最长连续天数' },
  ]
  const metrics: NormalizedMetric[] = []
  for (const field of fields) {
    const value = numberField(summary, field.key)
    if (value !== null) metrics.push(valueMetric(field.id, field.label, value))
  }
  return metrics
}

function allowedModels(payload: unknown): string[] {
  const root = payload && typeof payload === 'object' ? (payload as Record<string, unknown>) : null
  const items = root ? arrayField(root, 'data') : Array.isArray(payload) ? payload : []
  const models: string[] = []
  for (const item of items) {
    if (item && typeof item === 'object') {
      const id = stringField(item, 'id')
      if (id) models.push(id)
    }
  }
  return models
}

export async function fetchGLM(
  credential: Credential,
  secret: string,
  options: AdapterOptions = {},
): Promise<AccountSnapshot> {
  requireKind(credential, 'glm', 'apiKey')
  const metadata = providerMetadata('glm', credential.metadata, options.allowPrivate ?? true)
  const now = options.now ?? new Date()
  const baseURL = firstNonEmpty(metadata.baseURL, options.baseURL, GLM_DEFAULT_BASE_URL)
  const context: GLMContext = {
    baseURL,
    headers: {
      Authorization: secret,
      'Content-Type': 'application/json',
      'Accept-Language': 'en-US,en',
    },
  }

  const windowQuery = {
    startTime: glmTimestamp(new Date(now.getTime() - 24 * 60 * 60 * 1000)),
    endTime: glmTimestamp(windowEnd(now)),
  }
  const activityQuery = {
    startTime: glmTimestamp(activityStart(now)),
    endTime: glmTimestamp(activityEnd(now)),
    type: '1',
  }

  const quotaRoot = await glmObject(joinURL(baseURL, '/api/monitor/usage/quota/limit'), context)
  const modelRoot = await glmObject(
    withQuery(joinURL(baseURL, '/api/monitor/usage/model-usage'), windowQuery),
    context,
  )

  let activityRoot: Record<string, unknown> | null = null
  try {
    activityRoot = await glmObject(
      withQuery(joinURL(baseURL, '/api/monitor/credit-usage/activity'), activityQuery),
      context,
    )
  } catch {
    activityRoot = null
  }

  let models: string[] = []
  try {
    models = allowedModels(
      await requestJson<unknown>(joinURL(baseURL, '/api/coding/paas/v4/models'), {
        headers: context.headers,
      }),
    )
  } catch {
    models = []
  }

  // The reset-card endpoint has no DTO field but is queried to match the Swift
  // request set; failures are tolerated.
  try {
    await requestJson<unknown>(
      withQuery(joinURL(baseURL, '/api/biz/customer-package-reset/list'), { targetType: 'PERSONAL' }),
      { headers: context.headers },
    )
  } catch {
    // tolerated
  }

  // Keep the Go adapter's metric order: five-hour, weekly, model calls, MCP,
  // then activity aggregates.
  const quota = quotaMetrics(quotaRoot)
  const metrics: NormalizedMetric[] = []
  for (const id of ['five-hour', 'weekly']) {
    const metric = quota.find((item) => item.id === id)
    if (metric) metrics.push(metric)
  }
  const modelCalls = modelCallMetric(modelRoot)
  if (modelCalls) metrics.push(modelCalls)
  const zcode = quota.find((item) => item.id === 'zcode-mcp')
  if (zcode) metrics.push(zcode)
  metrics.push(...activityMetrics(activityRoot))
  if (metrics.length === 0) throw new Error('glm: response has no usable metrics')

  // GLM is periodic-only. There is deliberately no balance metric or
  // low-balance warning field anywhere in this adapter.
  return finalizeSnapshot(
    snapshotWith(credential, {
      kind: 'periodic',
      planName: 'Coding Plan',
      allowedModels: models,
      metrics,
    }, now),
    now,
  )
}
