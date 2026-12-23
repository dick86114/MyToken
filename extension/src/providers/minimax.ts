import type { AccountSnapshot, Credential, NormalizedMetric } from '../domain/types'
import { providerMetadata } from '../domain/metadata'
import { healthForBalance } from '../domain/health'
import { sanitizeMessage } from '../domain/redact'
import {
  ProviderRequestError,
  joinURL,
  parseRetryAfter,
  requestJson,
  requestJsonResponse,
} from './http'
import {
  type AdapterOptions,
  balanceMetric,
  finalizeSnapshot,
  firstNonEmpty,
  flexibleNumber,
  millisToUnix,
  numberField,
  percentMetric,
  requireKind,
  snapshotWith,
  statusMetric,
  stringField,
  valueMetric,
} from './shared'

const MINIMAX_DEFAULT_BASE_URL = 'https://api.minimax.cn'
const MINIMAX_PLAN_PATH = '/backend/account/token_plan/remains_percent'
const MINIMAX_BALANCE_PATH = '/v1/admin/balance'

/**
 * macOS `MiniMaxUsageProvider.defaultUsageKind` is `plan`: M Plan has no Beta
 * gate, so a fresh credential should not silently ask for an Admin Key.
 */
const MINIMAX_DEFAULT_USAGE_KIND = 'plan'

const KEY_TYPE_MISMATCH =
  'MiniMax：Key 类型不匹配，按量余额需要 Admin Key，M Plan 套餐需要订阅 Key'
const PLAN_PERMISSION_DENIED =
  'MiniMax：该 Key 没有 M Plan 额度权限，请使用 M Plan / Token Plan 订阅 Key'

/** Both modes use a standard Bearer credential; only the endpoint differs. */
interface MiniMaxBaseResp {
  status_code?: number | string
  status_msg?: string
}

interface MiniMaxPlanRemain {
  model_name?: string
  current_interval_used_percent?: number | string | null
  current_interval_status?: number | string | null
  end_time?: number | string | null
  current_weekly_used_percent?: number | string | null
  current_weekly_status?: number | string | null
  weekly_end_time?: number | string | null
}

interface MiniMaxPlanResponse {
  base_resp?: MiniMaxBaseResp
  model_remains?: MiniMaxPlanRemain[]
}

interface MiniMaxErrorBody {
  type?: string
  code?: string
  message?: string
}

interface MiniMaxErrorEnvelope {
  error?: MiniMaxErrorBody
}

interface MiniMaxBalanceResponse {
  available_amount?: number | string
  cash_balance?: number | string
  voucher_balance?: number | string
  overdraft_limit?: number | string
  owed_amount?: number | string
  currency?: string
  balance_as_of?: number | string
}

function headers(secret: string): Record<string, string> {
  return { Authorization: `Bearer ${secret}`, Accept: 'application/json' }
}

/**
 * The plan endpoint reports business errors inside a successful HTTP 200, so
 * `base_resp.status_code` must be checked before trusting `model_remains`.
 */
function planMetrics(entry: MiniMaxPlanRemain): NormalizedMetric[] {
  const metrics: NormalizedMetric[] = []

  // status 3 means this window is not applied to the user's plan (e.g. Scale),
  // so omitting the five-hour metric is correct rather than showing 0%.
  const intervalStatus = flexibleNumber(entry.current_interval_status)
  const intervalUsed = flexibleNumber(entry.current_interval_used_percent)
  if (intervalStatus !== 3 && intervalUsed !== null) {
    metrics.push(
      percentMetric(
        'five-hour',
        '5 小时用量',
        intervalUsed,
        '',
        millisToUnix(flexibleNumber(entry.end_time)),
      ),
    )
  }

  const weeklyUsed = flexibleNumber(entry.current_weekly_used_percent)
  if (weeklyUsed !== null) {
    metrics.push(
      percentMetric(
        'weekly',
        '每周用量',
        weeklyUsed,
        '',
        millisToUnix(flexibleNumber(entry.weekly_end_time)),
      ),
    )
  }

  return metrics
}

async function fetchPlanUsage(
  credential: Credential,
  secret: string,
  baseURL: string,
  now: Date,
): Promise<AccountSnapshot> {
  const payload = await requestJson<unknown>(joinURL(baseURL, MINIMAX_PLAN_PATH), {
    headers: headers(secret),
  })
  if (!payload || typeof payload !== 'object') {
    throw new Error('minimax: invalid plan response')
  }
  const response = payload as MiniMaxPlanResponse

  const statusCode = Math.trunc(numberField(response.base_resp, 'status_code') ?? 0)
  const statusMessage = stringField(response.base_resp, 'status_msg')
  if (statusCode === 1016) {
    throw new ProviderRequestError('unauthorized', 'MiniMax：订阅 Key 无效或已失效', {
      status: 401,
    })
  }
  if (statusCode === 1003) throw new Error(PLAN_PERMISSION_DENIED)
  if (statusCode !== 0) {
    if (statusMessage) throw new Error(`MiniMax：${sanitizeMessage(statusMessage, secret)}`)
    throw new Error(`minimax: plan request failed with base_resp ${statusCode}`)
  }

  const remains = Array.isArray(response.model_remains) ? response.model_remains : []
  const entry = remains.find((item) => (item?.model_name ?? '').trim() === 'general') ?? remains[0]
  if (!entry || typeof entry !== 'object') {
    throw new Error('minimax: plan response has no model_remains')
  }

  const metrics = planMetrics(entry)
  if (metrics.length === 0) {
    throw new Error('minimax: plan response has no usable metrics')
  }

  // The API exposes percentages only: never synthesise absolute quota, plan
  // tier or subscription expiry data it does not return.
  return finalizeSnapshot(
    snapshotWith(
      credential,
      { kind: 'periodic', planName: 'M Plan', allowedModels: [], metrics },
      now,
    ),
    now,
  )
}

function mapBalanceStatus(
  status: number,
  retryAfterSeconds: number,
  payload: unknown,
): void {
  if (status === 401) {
    throw new ProviderRequestError('unauthorized', 'MiniMax：Admin Key 无效或已失效', {
      status,
    })
  }
  if (status === 403) {
    const envelope = (payload ?? {}) as MiniMaxErrorEnvelope
    const code = stringField(envelope.error, 'code')
    if (code === 'token_type_mismatch') throw new Error(KEY_TYPE_MISMATCH)
    throw new ProviderRequestError('unauthorized', 'MiniMax：Admin API 拒绝了该凭证', {
      status,
    })
  }
  if (status === 429) {
    throw new ProviderRequestError('rate_limited', 'upstream rate limited', {
      status,
      retryAfterSeconds,
    })
  }
  if (status >= 500 && status <= 599) {
    throw new ProviderRequestError('unavailable', 'upstream unavailable', { status })
  }
  if (status < 200 || status > 299) {
    throw new ProviderRequestError('invalid', `upstream returned HTTP ${status}`, { status })
  }
}

async function fetchBalance(
  credential: Credential,
  secret: string,
  baseURL: string,
  now: Date,
  warningThreshold: number | null,
): Promise<AccountSnapshot> {
  const { status, headers: responseHeaders, data } = await requestJsonResponse<unknown>(
    joinURL(baseURL, MINIMAX_BALANCE_PATH),
    { headers: headers(secret) },
  )
  mapBalanceStatus(
    status,
    parseRetryAfter(responseHeaders.get('Retry-After')),
    data,
  )

  if (!data || typeof data !== 'object') throw new Error('minimax: invalid balance response')
  const payload = data as MiniMaxBalanceResponse
  const available = flexibleNumber(payload.available_amount)
  if (available === null) throw new Error('minimax: balance response has no available_amount')

  const currency = stringField(payload, 'currency').toUpperCase() || 'CNY'
  const owed = flexibleNumber(payload.owed_amount) ?? 0
  const isOwed = owed > 0 || available < 0
  const health = isOwed ? 'critical' : healthForBalance(available, warningThreshold, true)

  const extraMetrics: NormalizedMetric[] = [
    valueMetric('cashBalance', '现金余额', flexibleNumber(payload.cash_balance) ?? 0, currency),
    valueMetric('voucherBalance', '代金券', flexibleNumber(payload.voucher_balance) ?? 0, currency),
    valueMetric('overdraftLimit', '授信额度', flexibleNumber(payload.overdraft_limit) ?? 0, currency),
    valueMetric('owedAmount', '欠费金额', owed, currency),
  ]

  // Zero-valued extras are noise; the main balance and status always stay.
  const metrics: NormalizedMetric[] = [
    balanceMetric('balance', '可用余额', available, currency),
    ...extraMetrics.filter((metric) => (metric.value ?? 0) !== 0),
    statusMetric('availability', '账户状态', isOwed ? 0 : 1),
  ]

  return finalizeSnapshot(
    snapshotWith(
      credential,
      {
        kind: 'balance',
        planName: '按量余额',
        statusText: isOwed ? '欠费或可用余额为负' : '',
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
 * MiniMax adapter, aligned with the macOS MiniMaxUsageProvider. One provider
 * id carries two independent credentials: `usageKind=plan` (default) reads the
 * M Plan / Token Plan windows with the subscription Key, `usageKind=api` reads
 * the pay-as-you-go balance with a Beta Admin Key. The two Keys are not
 * interchangeable, so the modes never share a credential.
 */
export async function fetchMiniMax(
  credential: Credential,
  secret: string,
  options: AdapterOptions = {},
): Promise<AccountSnapshot> {
  requireKind(credential, 'minimax', 'apiKey')
  const metadata = providerMetadata('minimax', credential.metadata, options.allowPrivate ?? true)
  const now = options.now ?? new Date()
  const baseURL = firstNonEmpty(options.baseURL, MINIMAX_DEFAULT_BASE_URL)
  const key = secret.trim()
  if (!key) throw new Error('minimax: API Key is required')

  const usageKind = (metadata.usageKind || MINIMAX_DEFAULT_USAGE_KIND).toLowerCase()
  if (usageKind === 'plan') return fetchPlanUsage(credential, key, baseURL, now)
  if (usageKind === 'api') {
    return fetchBalance(credential, key, baseURL, now, metadata.balanceWarningThreshold)
  }
  throw new Error('minimax usageKind must be api|plan')
}
