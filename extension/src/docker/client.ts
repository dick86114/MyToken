import type {
  AccountSnapshot,
  Credential,
  CredentialKind,
  HealthStatus,
  MetricSemantic,
  ProviderID,
  SnapshotKind,
} from '../domain/types'
import { isCredentialKind, isProviderID } from '../domain/types'
import { redactSecret } from '../domain/redact'

/**
 * Read-only Docker companion client. Only `GET /api/v1/summary` and
 * `POST /api/v1/refresh` are ever called; the extension never contacts a
 * provider directly while in Docker mode.
 */

export interface DockerAccountDTO {
  id: string
  name: string
  providerId: string
  credentialKind: string
  enabled: boolean
  autoPaused: boolean
  pauseReason: string
  cooldownUntil: number | null
  keySuffix: string
  healthStatus: string
  kind: string
  planName: string
  statusText: string
  billingMode: string
  subscriptionEndAt: number | null
  fetchedAt: number
  lastError: string
  metadata: Record<string, string>
  refreshIntervalSec: number
  metrics: Array<{
    id: string
    label: string
    semantic: string
    usedPercent: number | null
    balanceValue: number | null
    value: number | null
    currency: string
    resetAt: number | null
  }>
}

export interface DockerSummaryDTO {
  accounts: DockerAccountDTO[]
  kpis?: Record<string, unknown>
  settings?: Record<string, unknown>
  refreshedAt: number
}

export interface DockerCredentials {
  baseUrl: string
  token: string
  /** Explicit user confirmation required before sending a token over http://. */
  allowInsecureLocalHttp?: boolean
}

export class DockerClientError extends Error {
  readonly code:
    | 'unauthorized'
    | 'insufficient_scope'
    | 'account_forbidden'
    | 'network'
    | 'invalid_response'
    | 'host_permission'
    | 'insecure_http'
    | 'server'
  readonly status: number
  constructor(code: DockerClientError['code'], message: string, status = 0) {
    super(message)
    this.name = 'DockerClientError'
    this.code = code
    this.status = status
  }
}

export interface RefreshResult {
  accepted: boolean
  reason: string
  cooldownRemainingSeconds: number
}

export const PLAIN_HTTP_NOT_CONFIRMED_MESSAGE =
  '明文 HTTP 连接未确认：请先勾选允许明文 HTTP，或改用 https:// 地址'

/** Only absolute http:// and https:// endpoints without embedded credentials are accepted. */
export function normalizeBaseUrl(raw: string): string {
  const trimmed = raw.trim().replace(/\/+$/, '')
  let parsed: URL
  try {
    parsed = new URL(trimmed)
  } catch {
    throw new DockerClientError('network', '服务地址必须是 http:// 或 https:// URL')
  }
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    throw new DockerClientError('network', '服务地址仅支持 http:// 或 https://')
  }
  if (parsed.username || parsed.password) {
    throw new DockerClientError('network', '服务地址不能包含账号或密码')
  }
  if (parsed.search || parsed.hash) {
    throw new DockerClientError('network', '服务地址不能包含查询参数或片段')
  }
  return trimmed
}

export function isInsecureHttpUrl(raw: string): boolean {
  const trimmed = raw.trim()
  if (!trimmed) return false
  try {
    return new URL(trimmed).protocol === 'http:'
  } catch {
    return /^http:\/\//i.test(trimmed)
  }
}

/** Persisted confirmation applies only to the exact http:// endpoint confirmed. */
export function confirmedInsecureHttp(baseUrl: string, allowInsecureLocalHttp: boolean): boolean {
  return allowInsecureLocalHttp === true && isInsecureHttpUrl(baseUrl)
}

export function dockerConnectionSettings(
  baseUrl: string,
  allowInsecureLocalHttp: boolean,
): { dockerBaseUrl: string; allowInsecureLocalHttp: boolean } {
  const canonical = baseUrl.trim().replace(/\/+$/, '')
  return {
    dockerBaseUrl: canonical,
    allowInsecureLocalHttp: confirmedInsecureHttp(canonical, allowInsecureLocalHttp),
  }
}

/**
 * Settings patches that change the Docker endpoint must not carry an earlier
 * plain-HTTP confirmation forward to the new URL.
 */
export function sanitizeDockerSettingsPatch(
  current: { dockerBaseUrl: string },
  patch: { dockerBaseUrl?: string; allowInsecureLocalHttp?: boolean },
): { dockerBaseUrl?: string; allowInsecureLocalHttp?: boolean } {
  if (patch.dockerBaseUrl === undefined) return {}
  const previousUrl = current.dockerBaseUrl.trim().replace(/\/+$/, '')
  const nextUrl = patch.dockerBaseUrl.trim().replace(/\/+$/, '')
  if (nextUrl === previousUrl) {
    return patch.allowInsecureLocalHttp === undefined
      ? { dockerBaseUrl: nextUrl }
      : { dockerBaseUrl: nextUrl, allowInsecureLocalHttp: patch.allowInsecureLocalHttp }
  }
  return { dockerBaseUrl: nextUrl, allowInsecureLocalHttp: false }
}

async function dockerFetch(
  credentials: DockerCredentials,
  path: string,
  init: RequestInit,
  timeoutMs = 15_000,
): Promise<Response> {
  const base = normalizeBaseUrl(credentials.baseUrl)
  if (isInsecureHttpUrl(base) && credentials.allowInsecureLocalHttp !== true) {
    throw new DockerClientError('insecure_http', PLAIN_HTTP_NOT_CONFIRMED_MESSAGE)
  }
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), timeoutMs)
  let response: Response
  try {
    response = await fetch(`${base}${path}`, {
      ...init,
      headers: {
        ...(init.headers ?? {}),
        Authorization: `Bearer ${credentials.token}`,
        Accept: 'application/json',
      },
      signal: controller.signal,
      cache: 'no-store',
      credentials: 'omit',
    })
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw new DockerClientError('network', 'Docker 服务连接超时')
    }
    throw new DockerClientError('network', '无法连接 Docker 服务（检查地址与站点权限）')
  } finally {
    clearTimeout(timer)
  }

  if (response.status === 401) {
    throw new DockerClientError('unauthorized', 'API Token 无效或已被撤销', 401)
  }
  if (response.status === 403) {
    let code = 'insufficient_scope'
    let message = 'Token 缺少 read 权限'
    try {
      const body = (await response.json()) as { error?: string }
      if (body?.error === 'account_forbidden') {
        code = 'account_forbidden'
        message = '当前 Token 受限，无法执行全量刷新'
      } else if (body?.error) {
        code = body.error
      }
    } catch {
      // keep default
    }
    throw new DockerClientError(code as DockerClientError['code'], message, 403)
  }
  if (response.status >= 500) {
    throw new DockerClientError('server', `Docker 服务错误（HTTP ${response.status}）`, response.status)
  }
  if (response.status < 200 || response.status > 299) {
    throw new DockerClientError('server', `Docker 请求失败（HTTP ${response.status}）`, response.status)
  }
  return response
}

export async function fetchDockerSummary(credentials: DockerCredentials): Promise<DockerSummaryDTO> {
  const response = await dockerFetch(credentials, '/api/v1/summary', { method: 'GET' })
  let payload: unknown
  try {
    payload = await response.json()
  } catch {
    throw new DockerClientError('invalid_response', 'Docker 返回内容不是合法 JSON')
  }
  const summary = payload as DockerSummaryDTO
  if (!summary || !Array.isArray(summary.accounts)) {
    throw new DockerClientError('invalid_response', 'Docker summary 缺少 accounts 数组')
  }
  return summary
}

export async function triggerDockerRefresh(
  credentials: DockerCredentials,
  credentialId?: string,
): Promise<RefreshResult> {
  const response = await dockerFetch(credentials, '/api/v1/refresh', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(credentialId ? { credentialId } : {}),
  })
  const payload = (await response.json().catch(() => ({}))) as Partial<RefreshResult>
  return {
    accepted: payload.accepted === true,
    reason: String(payload.reason ?? ''),
    cooldownRemainingSeconds: Number(payload.cooldownRemainingSeconds ?? 0) || 0,
  }
}

export interface TestConnectionResult {
  ok: boolean
  accountCount: number
  enabledCount: number
  error: string
  code: string
}

export async function testDockerConnection(
  credentials: DockerCredentials,
): Promise<TestConnectionResult> {
  try {
    const summary = await fetchDockerSummary(credentials)
    return {
      ok: true,
      accountCount: summary.accounts.length,
      enabledCount: summary.accounts.filter((account) => account.enabled).length,
      error: '',
      code: '',
    }
  } catch (error) {
    const dockerError =
      error instanceof DockerClientError
        ? error
        : new DockerClientError('network', '连接 Docker 失败')
    return {
      ok: false,
      accountCount: 0,
      enabledCount: 0,
      error: dockerError.message,
      code: dockerError.code,
    }
  }
}

const HEALTH_STATUSES: HealthStatus[] = [
  'normal',
  'warning',
  'critical',
  'stale',
  'auth_failed',
  'disabled',
]

function healthStatus(value: string): HealthStatus {
  return (HEALTH_STATUSES as string[]).includes(value) ? (value as HealthStatus) : 'stale'
}

function metricSemantic(value: string): MetricSemantic {
  return value === 'balance' || value === 'value' || value === 'status' ? value : 'usedQuota'
}

function snapshotKind(value: string): SnapshotKind {
  return value === 'periodic' || value === 'balance' || value === 'tokenPack' ? value : ''
}

export interface NormalizedSummary {
  credentials: Credential[]
  snapshots: Record<string, AccountSnapshot>
  refreshedAt: number
}

/** Converts the locked summary DTO into the extension's read-only model. */
export function normalizeDockerSummary(summary: DockerSummaryDTO): NormalizedSummary {
  const credentials: Credential[] = []
  const snapshots: Record<string, AccountSnapshot> = {}
  summary.accounts.forEach((account, index) => {
    if (!isProviderID(account.providerId)) return
    const providerId: ProviderID = account.providerId
    const credentialKind: CredentialKind = isCredentialKind(account.credentialKind)
      ? account.credentialKind
      : 'bearerAPIKey'
    credentials.push({
      id: account.id,
      name: account.name,
      providerId,
      credentialKind,
      isEnabled: Boolean(account.enabled),
      sortOrder: index,
      metadata: account.metadata ?? {},
      keySuffix: account.keySuffix ?? '',
    })
    snapshots[account.id] = {
      credentialId: account.id,
      providerId,
      kind: snapshotKind(account.kind),
      planName: account.planName ?? '',
      statusText: account.statusText ?? '',
      billingMode: account.billingMode ?? '',
      subscriptionEndAt: account.subscriptionEndAt ?? null,
      healthStatus: healthStatus(account.healthStatus),
      fetchedAt: account.fetchedAt ?? 0,
      allowedModels: [],
      metrics: (account.metrics ?? []).map((metric) => ({
        id: metric.id,
        label: metric.label,
        semantic: metricSemantic(metric.semantic),
        usedPercent: metric.usedPercent ?? null,
        balanceValue: metric.balanceValue ?? null,
        value: metric.value ?? null,
        currency: metric.currency ?? '',
        resetAt: metric.resetAt ?? null,
      })),
      lastError: redactSecret(account.lastError ?? ''),
      autoPaused: Boolean(account.autoPaused),
      pauseReason: redactSecret(account.pauseReason ?? ''),
      cooldownUntil: account.cooldownUntil ?? null,
    }
  })
  return {
    credentials,
    snapshots,
    refreshedAt: summary.refreshedAt ?? 0,
  }
}

export function dockerHostLabel(baseUrl: string): string {
  try {
    const url = new URL(baseUrl)
    return url.host
  } catch {
    return baseUrl.replace(/^https?:\/\//, '').replace(/\/.*$/, '')
  }
}
