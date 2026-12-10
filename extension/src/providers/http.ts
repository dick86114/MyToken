/**
 * Fetch wrapper shared by all eight adapters. It never echoes credentials and
 * classifies failures exactly like `mapHTTPStatus` in
 * `docker/backend/internal/providers/base.go`.
 */

export const DEFAULT_REQUEST_TIMEOUT_MS = 15_000
export const COMMAND_CODE_SUBSCRIPTIONS_TIMEOUT_MS = 30_000
const MAX_RESPONSE_BYTES = 8 * 1024 * 1024

export type ProviderErrorKind =
  | 'unauthorized'
  | 'rate_limited'
  | 'unavailable'
  | 'invalid'
  | 'network'
  | 'timeout'
  | 'forbidden'

export class ProviderRequestError extends Error {
  readonly kind: ProviderErrorKind
  readonly status: number
  readonly retryAfterSeconds: number

  constructor(
    kind: ProviderErrorKind,
    message: string,
    options: { status?: number; retryAfterSeconds?: number } = {},
  ) {
    super(message)
    this.name = 'ProviderRequestError'
    this.kind = kind
    this.status = options.status ?? 0
    this.retryAfterSeconds = options.retryAfterSeconds ?? 0
  }

  get isAuthenticationFailure(): boolean {
    return this.kind === 'unauthorized' || this.kind === 'forbidden'
  }

  get isRateLimited(): boolean {
    return this.kind === 'rate_limited'
  }
}

/** Accepts delta-seconds or an HTTP-date, mirroring `parseRetryAfter`. */
export function parseRetryAfter(value: string | null, now = Date.now()): number {
  const raw = (value ?? '').trim()
  if (!raw) return 0
  if (/^\d+$/.test(raw)) {
    const seconds = Number(raw)
    return seconds > 0 ? seconds : 0
  }
  const date = Date.parse(raw)
  if (Number.isNaN(date)) return 0
  const remaining = Math.floor((date - now) / 1000)
  return remaining > 0 ? remaining : 0
}

export function mapHTTPStatus(status: number, response: Response, now = Date.now()): ProviderRequestError {
  if (status === 401 || status === 403) {
    return new ProviderRequestError('unauthorized', 'upstream rejected the credential', { status })
  }
  if (status === 429) {
    return new ProviderRequestError('rate_limited', 'upstream rate limited', {
      status,
      retryAfterSeconds: parseRetryAfter(response.headers.get('Retry-After'), now),
    })
  }
  if (status >= 500 && status <= 599) {
    return new ProviderRequestError('unavailable', 'upstream unavailable', { status })
  }
  return new ProviderRequestError('invalid', `upstream returned HTTP ${status}`, { status })
}

export interface FetchOptions {
  method?: string
  headers?: Record<string, string>
  body?: string
  timeoutMs?: number
}

/** Performs one upstream request. `Host` must never be passed here. */
export async function upstreamFetch(url: string, options: FetchOptions = {}): Promise<Response> {
  const timeoutMs = options.timeoutMs ?? DEFAULT_REQUEST_TIMEOUT_MS
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), timeoutMs)
  const headers: Record<string, string> = { ...(options.headers ?? {}) }
  delete headers.Host
  delete headers.host
  try {
    const response = await fetch(url, {
      method: options.method ?? 'GET',
      headers,
      body: options.body,
      signal: controller.signal,
      cache: 'no-store',
      credentials: 'omit',
      redirect: 'follow',
    })
    if (response.status < 200 || response.status > 299) {
      throw mapHTTPStatus(response.status, response)
    }
    return response
  } catch (error) {
    if (error instanceof ProviderRequestError) throw error
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw new ProviderRequestError('timeout', 'upstream request timed out')
    }
    throw new ProviderRequestError('network', 'upstream request failed')
  } finally {
    clearTimeout(timer)
  }
}

export async function requestText(url: string, options: FetchOptions = {}): Promise<string> {
  const response = await upstreamFetch(url, options)
  const text = await response.text()
  if (text.length > MAX_RESPONSE_BYTES) {
    throw new ProviderRequestError('invalid', 'upstream response is too large', {
      status: response.status,
    })
  }
  return text
}

export async function requestJson<T>(url: string, options: FetchOptions = {}): Promise<T> {
  const text = await requestText(url, options)
  try {
    return JSON.parse(text) as T
  } catch {
    throw new ProviderRequestError('invalid', 'upstream returned invalid JSON')
  }
}

export function joinURL(base: string, path: string): string {
  const trimmedBase = base.replace(/\/+$/, '')
  const trimmedPath = path.replace(/^\/+/, '')
  return trimmedPath ? `${trimmedBase}/${trimmedPath}` : trimmedBase
}

export function withQuery(target: string, values: Record<string, string | number>): string {
  const url = new URL(target)
  for (const [key, value] of Object.entries(values)) {
    url.searchParams.set(key, String(value))
  }
  return url.toString()
}
