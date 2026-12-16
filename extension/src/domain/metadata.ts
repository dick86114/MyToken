import type { ProviderID } from './types'

/**
 * Strict nine-key allowlist mirrored from `transfer/types.go` and
 * `providers/metadata.go`. Anything else is rejected by the adapter path and
 * dropped with a warning by the backup importer.
 */
export const METADATA_ALLOWLIST = [
  'accessKeyID',
  'balanceWarningThreshold',
  'baseURL',
  'region',
  'planType',
  'usageKind',
  'userID',
  'websiteURL',
  'workspaceId',
] as const

export type MetadataKey = (typeof METADATA_ALLOWLIST)[number]

export interface ParsedMetadata {
  baseURL: string
  userID: number
  userIDRaw: string
  region: string
  planType: string
  usageKind: string
  accessKeyID: string
  balanceWarningThreshold: number | null
  websiteURL: string
  workspaceId: string
}

export class MetadataError extends Error {
  readonly code = 'invalid_metadata'
  constructor(message: string) {
    super(message)
    this.name = 'MetadataError'
  }
}

export function isMetadataKey(key: string): key is MetadataKey {
  return (METADATA_ALLOWLIST as readonly string[]).includes(key)
}

export function filterMetadata(metadata: Record<string, unknown>): {
  kept: Record<string, string>
  dropped: string[]
} {
  const kept: Record<string, string> = {}
  const dropped: string[] = []
  for (const [key, value] of Object.entries(metadata ?? {})) {
    if (isMetadataKey(key) && typeof value === 'string') kept[key] = value
    else dropped.push(key)
  }
  dropped.sort()
  return { kept, dropped }
}

/**
 * Normalizes a user-supplied base URL the way `resolveBaseURL` does: absolute
 * http(s) only, no embedded credentials, no query/fragment, no trailing slash,
 * and a bare `/api` suffix is removed.
 */
export function normalizeBaseURL(raw: string, allowPrivate = true): string {
  const value = raw.trim()
  if (!value) throw new MetadataError('baseURL must not be empty')
  let parsed: URL
  try {
    parsed = new URL(value)
  } catch {
    throw new MetadataError('baseURL must be an absolute http(s) URL')
  }
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    throw new MetadataError('baseURL must use http or https')
  }
  if (parsed.username || parsed.password) {
    throw new MetadataError('baseURL must not contain credentials')
  }
  if (!allowPrivate && isPrivateHostname(parsed.hostname)) {
    throw new MetadataError('baseURL points to a private address')
  }
  parsed.search = ''
  parsed.hash = ''
  let path = parsed.pathname.replace(/\/+$/, '')
  if (path === '/api') path = ''
  const origin = `${parsed.protocol}//${parsed.host}`
  return path ? origin + path : origin
}

export function isPrivateHostname(hostname: string): boolean {
  const host = hostname.toLowerCase().replace(/\.$/, '')
  if (!host) return true
  if (host === 'localhost' || host.endsWith('.localhost') || host.endsWith('.local')) return true
  if (!host.includes('.') && !host.includes(':')) return true
  if (/^(10\.|127\.|192\.168\.|169\.254\.)/.test(host)) return true
  if (/^172\.(1[6-9]|2\d|3[01])\./.test(host)) return true
  return false
}

/** Returns the Chrome origin pattern for a custom endpoint. */
export function originPatternFor(raw: string): string | null {
  try {
    const parsed = new URL(raw.trim())
    if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return null
    return `${parsed.protocol}//${parsed.host}/*`
  } catch {
    return null
  }
}

export function parseMetadata(
  metadata: Record<string, unknown>,
  options: { allowPrivate?: boolean; strict?: boolean } = {},
): ParsedMetadata {
  const allowPrivate = options.allowPrivate ?? true
  const strict = options.strict ?? true

  if (strict) {
    for (const key of Object.keys(metadata ?? {})) {
      if (!isMetadataKey(key)) throw new MetadataError(`metadata.${key} is not allowed`)
    }
  }

  const parsed: ParsedMetadata = {
    baseURL: '',
    userID: 0,
    userIDRaw: '',
    region: '',
    planType: '',
    usageKind: '',
    accessKeyID: '',
    balanceWarningThreshold: null,
    websiteURL: '',
    workspaceId: '',
  }

  const threshold = String(metadata?.balanceWarningThreshold ?? '').trim()
  if (threshold) {
    const value = Number(threshold)
    if (!Number.isFinite(value) || value < 0) {
      throw new MetadataError('balanceWarningThreshold must be a non-negative number')
    }
    parsed.balanceWarningThreshold = value
  }

  const baseURL = String(metadata?.baseURL ?? '').trim()
  if (baseURL) parsed.baseURL = normalizeBaseURL(baseURL, allowPrivate)

  const userID = String(metadata?.userID ?? '').trim()
  if (userID) {
    if (!/^\d+$/.test(userID) || Number(userID) <= 0) {
      throw new MetadataError('userID must be a positive integer')
    }
    parsed.userID = Number(userID)
    parsed.userIDRaw = userID
  }

  parsed.region = String(metadata?.region ?? '').trim()
  parsed.planType = String(metadata?.planType ?? '').trim().toLowerCase()
  parsed.usageKind = String(metadata?.usageKind ?? '').trim()
  parsed.accessKeyID = String(metadata?.accessKeyID ?? '').trim()
  parsed.websiteURL = String(metadata?.websiteURL ?? '').trim()
  parsed.workspaceId = String(metadata?.workspaceId ?? '').trim()

  if (parsed.websiteURL) {
    try {
      const url = new URL(parsed.websiteURL)
      if (url.protocol !== 'http:' && url.protocol !== 'https:') {
        throw new Error('bad scheme')
      }
    } catch {
      throw new MetadataError('websiteURL must be an absolute http(s) URL')
    }
  }

  return parsed
}

export function validateProviderMetadata(providerId: ProviderID, parsed: ParsedMetadata): void {
  switch (providerId) {
    case 'newAPI':
      if (!parsed.baseURL) throw new MetadataError('newAPI requires metadata.baseURL')
      if (parsed.userID <= 0) throw new MetadataError('newAPI requires a positive metadata.userID')
      break
    case 'volcengine':
      if (!parsed.accessKeyID) throw new MetadataError('volcengine requires metadata.accessKeyID')
      if (!parsed.region) throw new MetadataError('volcengine requires metadata.region')
      if (parsed.planType !== 'agent' && parsed.planType !== 'coding') {
        throw new MetadataError('volcengine requires metadata.planType agent|coding')
      }
      break
    case 'xiaomi':
      if (parsed.usageKind && parsed.usageKind !== 'api' && parsed.usageKind !== 'plan') {
        throw new MetadataError('xiaomi usageKind must be api|plan')
      }
      break
    case 'stepfun':
      if (parsed.usageKind && parsed.usageKind !== 'api' && parsed.usageKind !== 'plan') {
        throw new MetadataError('stepfun usageKind must be api|plan')
      }
      break
    case 'minimax':
      if (parsed.usageKind && parsed.usageKind !== 'api' && parsed.usageKind !== 'plan') {
        throw new MetadataError('minimax usageKind must be api|plan')
      }
      break
    case 'routin':
      if (parsed.usageKind && parsed.usageKind !== 'periodic' && parsed.usageKind !== 'tokenPack') {
        throw new MetadataError('routin usageKind must be periodic|tokenPack')
      }
      break
    default:
      break
  }
}

/** Parses and validates the whitelist in one step. */
export function providerMetadata(
  providerId: ProviderID,
  metadata: Record<string, unknown>,
  allowPrivate = true,
): ParsedMetadata {
  const parsed = parseMetadata(metadata, { allowPrivate })
  validateProviderMetadata(providerId, parsed)
  return parsed
}

export function keySuffix(secret: string): string {
  const value = (secret ?? '').trim()
  return value.length < 4 ? '' : value.slice(-4)
}

export function maskSecret(secret: string): string {
  const value = (secret ?? '').trim()
  if (!value) return ''
  if (value.length <= 8) return '•'.repeat(value.length)
  return `${value.slice(0, 3)}${'•'.repeat(Math.min(12, value.length - 6))}${value.slice(-3)}`
}
