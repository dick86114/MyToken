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
  /**
   * Defaults to true. Set to false only to read a vendor error envelope (for
   * example MiniMax Admin's `403 token_type_mismatch`) instead of throwing on
   * the status alone; the caller then owns the status-to-error mapping.
   */
  throwOnHTTPError?: boolean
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
    if (options.throwOnHTTPError !== false && (response.status < 200 || response.status > 299)) {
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

export interface JsonResponse<T> {
  status: number
  headers: Headers
  /** Undefined only when a non-2xx response had no JSON body. */
  data: T | undefined
}

/**
 * Like `requestJson`, but returns the status and body of 4xx/5xx responses so
 * an adapter can read an actionable vendor error code before classifying it.
 * A 2xx response must still be valid JSON.
 */
export async function requestJsonResponse<T>(
  url: string,
  options: FetchOptions = {},
): Promise<JsonResponse<T>> {
  const response = await upstreamFetch(url, { ...options, throwOnHTTPError: false })
  const text = await response.text()
  if (text.length > MAX_RESPONSE_BYTES) {
    throw new ProviderRequestError('invalid', 'upstream response is too large', {
      status: response.status,
    })
  }
  const ok = response.status >= 200 && response.status <= 299
  try {
    return { status: response.status, headers: response.headers, data: JSON.parse(text) as T }
  } catch {
    if (!ok) return { status: response.status, headers: response.headers, data: undefined }
    throw new ProviderRequestError('invalid', 'upstream returned invalid JSON', {
      status: response.status,
    })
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
