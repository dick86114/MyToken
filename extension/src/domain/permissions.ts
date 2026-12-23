import { PROVIDERS } from './capabilities'
import { originPatternFor } from './metadata'
import type { ProviderID } from './types'

/**
 * Optional host permission helpers. Providers whose default origin is in
 * `host_permissions` are already granted; custom base URLs and on-demand hosts
 * (StepFun `https://api.stepfun.com/*`) are requested at runtime from a user
 * gesture on the options page.
 */

export interface OriginPermissionResult {
  ok: boolean
  pattern: string | null
  error: string
}

export interface OriginPermissionDeps {
  /** Injected for tests; defaults to `chrome.permissions.request`. */
  request?: (pattern: string) => Promise<boolean>
  /** Injected for tests; defaults to `chrome.permissions.contains`. */
  contains?: (pattern: string) => Promise<boolean>
}

/** Shown when the user dismissed or failed the runtime permission prompt. */
export function originPermissionDeniedMessage(pattern: string): string {
  return `未授予 ${pattern} 的站点访问权限，无法访问该供应商接口。请再次点击「保存」或「测连」，并在浏览器弹出的授权提示中选择「允许」。`
}

/** Shown when a background fetch lacks an origin permission it cannot request. */
export function originPermissionMissingMessage(pattern: string): string {
  return `缺少 ${pattern} 的站点访问权限，无法访问该供应商接口。请前往设置页「凭证管理」，点击该凭证的「测连」或重新保存以授权该站点。`
}

/**
 * Resolves the origin a credential's adapter will contact: an explicit custom
 * `metadata.baseURL` when the provider form exposes a Base URL field (GLM,
 * New API), otherwise the provider's default endpoint.
 */
export function providerOriginPattern(
  providerId: ProviderID,
  metadata?: Record<string, string>,
): string | null {
  const provider = PROVIDERS[providerId]
  const supportsBaseURL = provider?.fields.some((field) => field.key === 'baseURL') ?? false
  const baseURL = supportsBaseURL ? metadata?.baseURL?.trim() : ''
  if (baseURL) return originPatternFor(baseURL)
  const fallback = provider?.defaultBaseURL ?? ''
  return originPatternFor(fallback)
}

async function defaultRequestPermission(pattern: string): Promise<boolean> {
  if (typeof chrome === 'undefined' || !chrome.permissions?.request) return true
  try {
    return await chrome.permissions.request({ origins: [pattern] })
  } catch {
    return false
  }
}

/**
 * Requests an origin permission from a click handler. Must be called directly
 * from the user gesture so Chrome can show the prompt. Resolves `ok: false`
 * with a retry hint when the user denies or the request throws.
 */
export async function requestProviderOriginPermission(
  providerId: ProviderID,
  metadata?: Record<string, string>,
  deps: OriginPermissionDeps = {},
): Promise<OriginPermissionResult> {
  const pattern = providerOriginPattern(providerId, metadata)
  if (!pattern) return { ok: true, pattern: null, error: '' }
  const request = deps.request ?? defaultRequestPermission
  let granted = false
  try {
    granted = await request(pattern)
  } catch {
    granted = false
  }
  if (granted) return { ok: true, pattern, error: '' }
  return { ok: false, pattern, error: originPermissionDeniedMessage(pattern) }
}

async function hasOriginPermission(
  pattern: string,
  deps: OriginPermissionDeps,
): Promise<boolean> {
  let contains = deps.contains
  if (!contains) {
    if (typeof chrome === 'undefined' || !chrome.permissions?.contains) return true
    contains = (value) => chrome.permissions.contains({ origins: [value] })
  }
  try {
    return await contains(pattern)
  } catch {
    return false
  }
}

/**
 * Background-side check used before direct provider fetch. It never prompts;
 * it returns an actionable message when the required origin is not granted.
 */
export async function missingProviderOriginPermission(
  providerId: ProviderID,
  metadata?: Record<string, string>,
  deps: OriginPermissionDeps = {},
): Promise<string | null> {
  const pattern = providerOriginPattern(providerId, metadata)
  if (!pattern) return null
  if (await hasOriginPermission(pattern, deps)) return null
  return originPermissionMissingMessage(pattern)
}
