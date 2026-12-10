import type { AccountSnapshot, Credential, NormalizedMetric } from '../domain/types'
import { providerMetadata } from '../domain/metadata'
import { healthForBalance } from '../domain/health'
import { joinURL, requestJson, withQuery } from './http'
import {
  type AdapterOptions,
  finalizeSnapshot,
  flexibleNumber,
  percentOf,
  requireKind,
  snapshotWith,
  valueMetric,
} from './shared'

interface NewAPIEnvelope<T> {
  success?: boolean | string
  message?: string
  data?: T
}

interface NewAPIStatus {
  quota_per_unit?: number | string
  quota_display_type?: string
  usd_exchange_rate?: number | string
  custom_currency_exchange_rate?: number | string
  custom_currency_symbol?: string
}

interface NewAPIUser {
  quota?: number | string
  used_quota?: number | string
  request_count?: number | string
  group?: string
}

interface NewAPITokenSummary {
  token_used?: number | string
  count?: number | string
  quota?: number | string
}

interface NewAPIStat {
  quota?: number | string
  rpm?: number | string
  tpm?: number | string
}

interface DisplayUnit {
  quotaPerUnit: number
  exchangeRate: number
  symbol: string
  displaysRawQuota: boolean
}

function displayUnit(status: NewAPIStatus | undefined): DisplayUnit {
  let quotaPerUnit = 500_000
  let exchangeRate = 1
  let symbol = '$'
  let displaysRawQuota = false
  let displayType = 'USD'
  if (status) {
    const perUnit = flexibleNumber(status.quota_per_unit)
    if (perUnit !== null && perUnit > 0) quotaPerUnit = perUnit
    displayType = (status.quota_display_type ?? '').trim().toUpperCase() || 'USD'
  }
  switch (displayType) {
    case 'CNY': {
      exchangeRate = 1
      const rate = status ? flexibleNumber(status.usd_exchange_rate) : null
      if (rate !== null && rate > 0) exchangeRate = rate
      symbol = '¥'
      break
    }
    case 'CUSTOM': {
      exchangeRate = 1
      const rate = status ? flexibleNumber(status.custom_currency_exchange_rate) : null
      if (rate !== null && rate > 0) exchangeRate = rate
      symbol = status?.custom_currency_symbol?.trim() || '单位'
      break
    }
    case 'TOKENS':
      exchangeRate = 1
      symbol = '额度'
      displaysRawQuota = true
      break
    default:
      break
  }
  return { quotaPerUnit, exchangeRate, symbol, displaysRawQuota }
}

function convert(unit: DisplayUnit, raw: number): number {
  return unit.displaysRawQuota ? raw : (raw / unit.quotaPerUnit) * unit.exchangeRate
}

function successIsFalse(envelope: { success?: boolean | string }): boolean {
  return envelope.success === false || envelope.success === 'false'
}

export async function fetchNewAPI(
  credential: Credential,
  secret: string,
  options: AdapterOptions = {},
): Promise<AccountSnapshot> {
  requireKind(credential, 'newAPI', 'bearerAPIKey')
  const metadata = providerMetadata('newAPI', credential.metadata, options.allowPrivate ?? true)
  if (!metadata.baseURL) throw new Error('newAPI requires metadata.baseURL')
  const now = options.now ?? new Date()
  const baseURL = metadata.baseURL
  const headers = {
    Authorization: `Bearer ${secret}`,
    'New-Api-User': metadata.userIDRaw,
    Accept: 'application/json',
  }

  async function getJSON<T>(path: string, query?: Record<string, string | number>): Promise<T> {
    const target = query ? withQuery(joinURL(baseURL, path), query) : joinURL(baseURL, path)
    return requestJson<T>(target, { headers })
  }

  const statusEnvelope = await getJSON<NewAPIEnvelope<NewAPIStatus>>('/api/status')
  const userEnvelope = await getJSON<NewAPIEnvelope<NewAPIUser>>('/api/user/self')
  if (successIsFalse(userEnvelope)) throw new Error('newAPI: user endpoint returned failure')
  const user = userEnvelope.data
  if (!user) throw new Error('newAPI: user response is incomplete')

  const unit = displayUnit(statusEnvelope.data)
  const nowSeconds = Math.floor(now.getTime() / 1000)
  const todayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime() / 1000
  const earliest = nowSeconds - 30 * 24 * 60 * 60
  const windows: Array<{ start: number; id: string; label: string }> = [
    { start: todayStart, id: 'today', label: '今日' },
    { start: nowSeconds - 24 * 60 * 60, id: 'one-day', label: '近 24 小时' },
    { start: nowSeconds - 7 * 24 * 60 * 60, id: 'seven-day', label: '近 7 天' },
    { start: nowSeconds - 30 * 24 * 60 * 60, id: 'thirty-day', label: '近 30 天' },
  ]

  const summaries: Array<{ id: string; label: string; tokenUsed: number; quota: number }> = []
  for (const window of windows) {
    const start = Math.max(Math.floor(window.start), earliest)
    const envelope = await getJSON<NewAPIEnvelope<NewAPITokenSummary[]>>('/api/data/self', {
      start_timestamp: start,
      end_timestamp: nowSeconds,
    })
    if (successIsFalse(envelope)) throw new Error('newAPI: data endpoint returned failure')
    let tokenUsed = 0
    let quota = 0
    for (const item of envelope.data ?? []) {
      tokenUsed += flexibleNumber(item.token_used) ?? 0
      quota += flexibleNumber(item.quota) ?? 0
    }
    summaries.push({ id: window.id, label: window.label, tokenUsed, quota })
  }

  const statEnvelope = await getJSON<NewAPIEnvelope<NewAPIStat>>('/api/log/self/stat', {
    start_timestamp: nowSeconds - 60,
    end_timestamp: nowSeconds,
    type: 2,
  })
  if (successIsFalse(statEnvelope)) throw new Error('newAPI: stat endpoint returned failure')
  const stat = statEnvelope.data ?? {}

  const used = convert(unit, flexibleNumber(user.used_quota) ?? 0)
  const remaining = convert(unit, Math.max(0, flexibleNumber(user.quota) ?? 0))
  const total = used + remaining
  const threshold =
    metadata.balanceWarningThreshold === null
      ? null
      : convert(unit, metadata.balanceWarningThreshold)
  const health = healthForBalance(remaining, threshold, true)
  const group = (user.group ?? '').trim()
  const planName = group ? `New API · ${group}` : 'New API'

  const metrics: NormalizedMetric[] = [
    {
      id: 'quota-progress',
      label: '账户额度',
      semantic: 'usedQuota',
      usedPercent: percentOf(used, total),
      balanceValue: null,
      value: null,
      currency: unit.symbol,
      resetAt: null,
    },
  ]
  for (const summary of summaries) {
    metrics.push(valueMetric(`${summary.id}-token`, `${summary.label} Token`, summary.tokenUsed))
  }
  for (const summary of summaries) {
    metrics.push(
      valueMetric(
        `${summary.id}-token-cost`,
        `${summary.label}消费`,
        convert(unit, summary.quota),
        unit.symbol,
      ),
    )
  }
  metrics.push(
    valueMetric('rpm', '近 60 秒 RPM', flexibleNumber(stat.rpm) ?? 0),
    valueMetric('tpm', '近 60 秒 TPM', flexibleNumber(stat.tpm) ?? 0),
    valueMetric('request-count', '账户累计请求', flexibleNumber(user.request_count) ?? 0),
  )

  return finalizeSnapshot(
    snapshotWith(credential, {
      kind: 'periodic',
      planName,
      allowedModels: [],
      metrics,
    }, now, health),
    now,
  )
}
