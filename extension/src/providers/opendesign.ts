import type { AccountSnapshot, Credential, NormalizedMetric } from '../domain/types'
import { providerMetadata } from '../domain/metadata'
import { healthForBalance, healthFromMetrics, worseHealth } from '../domain/health'
import {
  ProviderRequestError,
  joinURL,
  parseRetryAfter,
  requestJsonResponse,
} from './http'
import {
  type AdapterOptions,
  arrayField,
  balanceMetric,
  boolField,
  firstNonEmpty,
  numberField,
  objectField,
  parseFlexibleTime,
  requireKind,
  snapshotWith,
  stringField,
  usedQuotaMetric,
} from './shared'

const OPENDESIGN_DEFAULT_BASE_URL = 'https://amr-api.open-design.ai'
const OPENDESIGN_CURRENT_WORKSPACE_PATH = '/api/v1/workspaces/current'
const OPENDESIGN_BILLING_SUMMARY_PATH = '/api/v1/billing/summary'
const OPENDESIGN_CONTROL_KEY_PREFIX = 'vela_ctrl_'

const OPENDESIGN_ACCEPT = 'application/json, text/plain, */*'
/** Browser-style UA mirrors the macOS adapter and avoids Cloudflare 1010. */
const OPENDESIGN_USER_AGENT =
  'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36'

const MANUAL_WORKSPACE_HINT =
  'OpenDesign：无法自动识别工作区，请在凭证设置中手动填写 Workspace ID'
const PAYMENT_REQUIRED_MESSAGE =
  'OpenDesign：额度或资金不足，或当前模型不适用（HTTP 402），这不是凭证失效'
const WORKSPACE_NOT_FOUND_MESSAGE =
  'OpenDesign：工作区不存在或无权访问，请检查凭证中的 Workspace ID'
const UNAUTHORIZED_MESSAGE =
  'OpenDesign：Control Key 无效或已失效（在 OpenDesign 桌面客户端登出或重新登录会使旧 Key 失效）；请重新登录桌面客户端并从 ~/.amr/config.json 复制新的 vela_ctrl_ 开头 Control Key 更新凭证'
const INELIGIBLE_STATUS_TEXT = 'Coding Plan 未开通或不可用'
const INVALID_SUMMARY_ERROR = 'opendesign: invalid billing summary response'

function headers(secret: string): Record<string, string> {
  return {
    Authorization: `Bearer ${secret}`,
    Accept: OPENDESIGN_ACCEPT,
    'User-Agent': OPENDESIGN_USER_AGENT,
  }
}

function mapStatus(status: number, retryAfterSeconds: number): void {
  if (status === 401 || status === 403) {
    throw new ProviderRequestError('unauthorized', UNAUTHORIZED_MESSAGE, {
      status,
    })
  }
  if (status === 402) {
    // Upstream rejection (quota/funds or model not covered), never a bad key.
    throw new Error(PAYMENT_REQUIRED_MESSAGE)
  }
  if (status === 404) throw new Error(WORKSPACE_NOT_FOUND_MESSAGE)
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

async function resolveWorkspaceID(baseURL: string, secret: string): Promise<string> {
  const { status, headers: responseHeaders, data } = await requestJsonResponse<unknown>(
    joinURL(baseURL, OPENDESIGN_CURRENT_WORKSPACE_PATH),
    { headers: headers(secret) },
  )
  if (status === 401 || status === 403) {
    throw new ProviderRequestError('unauthorized', UNAUTHORIZED_MESSAGE, {
      status,
    })
  }
  if (status === 429) {
    throw new ProviderRequestError('rate_limited', 'upstream rate limited', {
      status,
      retryAfterSeconds: parseRetryAfter(responseHeaders.get('Retry-After')),
    })
  }
  if (status >= 500 && status <= 599) {
    throw new ProviderRequestError('unavailable', 'upstream unavailable', { status })
  }
  if (status < 200 || status > 299) throw new Error(MANUAL_WORKSPACE_HINT)
  const active = stringField(data, 'activeWorkspaceId', 'workspaceId', 'id')
  if (!active) throw new Error(MANUAL_WORKSPACE_HINT)
  return active
}

function planName(tier: string): string {
  const raw = tier.trim()
  if (!raw) return 'OpenDesign'
  switch (raw.toLowerCase()) {
    case 'go':
      return 'OpenDesign Go'
    case 'plus':
    case 'go_plus':
    case 'go-plus':
    case 'go plus':
      return 'OpenDesign Go Plus'
    case 'pro':
    case 'go_pro':
    case 'go-pro':
    case 'go pro':
      return 'OpenDesign Go Pro'
    case 'max':
    case 'go_max':
    case 'go-max':
    case 'go max':
      return 'OpenDesign Go Max'
    default:
      return `OpenDesign ${raw}`
  }
}

function periodLabel(durationSeconds: number): string {
  if (durationSeconds % 86400 === 0) return `${durationSeconds / 86400} 天用量`
  if (durationSeconds % 3600 === 0) return `${durationSeconds / 3600} 小时用量`
  return `${durationSeconds} 秒用量`
}

function windowMetric(window: Record<string, unknown>): NormalizedMetric | null {
  const duration = numberField(window, 'durationSeconds')
  if (duration === null || duration <= 0) return null
  const limit = numberField(window, 'limitCredits')
  if (limit === null || limit <= 0) return null
  let used = numberField(window, 'usedCredits')
  if (used === null) {
    const remaining = numberField(window, 'remainingCredits')
    if (remaining === null) return null
    used = limit - remaining
  }
  const seconds = Math.trunc(duration)
  let id: string
  let label: string
  switch (seconds) {
    case 18000:
      id = 'five-hour'
      label = '5 小时用量'
      break
    case 604800:
      id = 'weekly'
      label = '每周用量'
      break
    default:
      id = `period-${seconds}`
      label = periodLabel(seconds)
  }
  return usedQuotaMetric(
    id,
    label,
    used,
    limit,
    'USD',
    parseFlexibleTime(window.resetsAt),
  )
}

/**
 * OpenDesign (Coding Plan) adapter, aligned with the macOS OpenDesignUsageProvider.
 * A single Control Key (`vela_ctrl_` prefix) reads the Coding Plan windows and
 * wallet balance through three community-discovered endpoints. Parsing is
 * defensive except creditsPerUsd, which is required (never guess the rate).
 */
export async function fetchOpenDesign(
  credential: Credential,
  secret: string,
  options: AdapterOptions = {},
): Promise<AccountSnapshot> {
  requireKind(credential, 'opendesign', 'apiKey')
  const metadata = providerMetadata('opendesign', credential.metadata, options.allowPrivate ?? true)
  const now = options.now ?? new Date()
  const baseURL = firstNonEmpty(options.baseURL, OPENDESIGN_DEFAULT_BASE_URL)
  const key = secret.trim()
  if (!key || !key.toLowerCase().startsWith(OPENDESIGN_CONTROL_KEY_PREFIX)) {
    throw new Error('opendesign: a Control Key starting with vela_ctrl_ is required')
  }

  let workspaceID = metadata.workspaceId
  if (!workspaceID) workspaceID = await resolveWorkspaceID(baseURL, key)

  const preflightResponse = await requestJsonResponse<unknown>(
    joinURL(baseURL, `/api/v1/workspaces/${encodeURIComponent(workspaceID)}/billing/preflight`),
    { headers: headers(key) },
  )
  mapStatus(
    preflightResponse.status,
    parseRetryAfter(preflightResponse.headers.get('Retry-After')),
  )
  const preflight = preflightResponse.data
  if (!preflight || typeof preflight !== 'object' || Array.isArray(preflight)) {
    throw new Error('opendesign: invalid preflight response')
  }
  const root = preflight as Record<string, unknown>

  const summaryResponse = await requestJsonResponse<unknown>(
    joinURL(baseURL, OPENDESIGN_BILLING_SUMMARY_PATH),
    { headers: headers(key) },
  )
  mapStatus(summaryResponse.status, parseRetryAfter(summaryResponse.headers.get('Retry-After')))
  const summary = summaryResponse.data
  if (!summary || typeof summary !== 'object' || Array.isArray(summary)) {
    throw new Error(INVALID_SUMMARY_ERROR)
  }
  const summaryRoot = summary as Record<string, unknown>
  const creditsPerUsd = numberField(summaryRoot, 'creditsPerUsd')
  if (creditsPerUsd === null || creditsPerUsd <= 0) throw new Error(INVALID_SUMMARY_ERROR)

  const codingPlan = objectField(root, 'codingPlan')
  const eligible = codingPlan ? boolField(codingPlan, 'eligible') === true : false
  const tier =
    (codingPlan && stringField(codingPlan, 'tier')) || stringField(summaryRoot, 'membershipTier')

  const metrics: NormalizedMetric[] = []
  if (eligible && codingPlan) {
    const seen = new Set<string>()
    for (const rawWindow of arrayField(codingPlan, 'windows')) {
      if (!rawWindow || typeof rawWindow !== 'object' || Array.isArray(rawWindow)) continue
      const metric = windowMetric(rawWindow as Record<string, unknown>)
      if (!metric || seen.has(metric.id)) continue
      seen.add(metric.id)
      metrics.push(metric)
    }
  }

  const windowMetricCount = metrics.length
  let balanceHealth: AccountSnapshot['healthStatus'] = 'normal'
  const balance = numberField(root, 'balanceUsd')
  if (balance !== null) {
    // Coding Plan users with active windows are funded through those windows;
    // a zero wallet balance is expected and must not add a Critical balance
    // metric or affect card health. Without any window metric the wallet is
    // the only usage signal, so keep the existing balance rules.
    if (windowMetricCount === 0 || balance > 0) {
      metrics.push(balanceMetric('balance', '可用余额', balance, 'USD'))
      balanceHealth = healthForBalance(balance, metadata.balanceWarningThreshold, true)
    }
  }

  const health = worseHealth(healthFromMetrics(metrics), balanceHealth)
  return snapshotWith(
    credential,
    {
      kind: 'periodic',
      planName: planName(tier),
      statusText: eligible ? '' : INELIGIBLE_STATUS_TEXT,
      allowedModels: [],
      metrics,
    },
    now,
    health,
  )
}
