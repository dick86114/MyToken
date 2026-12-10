import type {
  AccountSnapshot,
  Credential,
  NormalizedMetric,
  ProviderID,
  SnapshotKind,
} from '../domain/types'
import { healthFromMetrics, healthForBalance } from '../domain/health'

export interface AdapterOptions {
  now?: Date
  /** Overrides the endpoint origin (tests / self-hosted). */
  baseURL?: string
  allowPrivate?: boolean
}

export interface Adapter {
  providerId: ProviderID
  fetch(credential: Credential, secret: string, options?: AdapterOptions): Promise<AccountSnapshot>
}

export function percentOf(used: number, limit: number): number | null {
  if (!Number.isFinite(limit) || limit <= 0) return null
  return (used / limit) * 100
}

export function usedQuotaMetric(
  id: string,
  label: string,
  used: number,
  limit: number,
  currency: string,
  resetAt: number | null,
): NormalizedMetric {
  return {
    id,
    label,
    semantic: 'usedQuota',
    usedPercent: percentOf(used, limit),
    balanceValue: null,
    value: null,
    currency,
    resetAt,
  }
}

export function percentMetric(
  id: string,
  label: string,
  percent: number,
  currency: string,
  resetAt: number | null,
): NormalizedMetric {
  return {
    id,
    label,
    semantic: 'usedQuota',
    usedPercent: percent,
    balanceValue: null,
    value: null,
    currency,
    resetAt,
  }
}

export function balanceMetric(
  id: string,
  label: string,
  balance: number,
  currency: string,
): NormalizedMetric {
  return {
    id,
    label,
    semantic: 'balance',
    usedPercent: null,
    balanceValue: balance,
    value: null,
    currency,
    resetAt: null,
  }
}

export function valueMetric(
  id: string,
  label: string,
  value: number,
  currency = '',
): NormalizedMetric {
  return {
    id,
    label,
    semantic: 'value',
    usedPercent: null,
    balanceValue: null,
    value,
    currency,
    resetAt: null,
  }
}

export function statusMetric(id: string, label: string, value: number): NormalizedMetric {
  return {
    id,
    label,
    semantic: 'status',
    usedPercent: null,
    balanceValue: null,
    value,
    currency: '',
    resetAt: null,
  }
}

export function emptySnapshot(credential: Credential): AccountSnapshot {
  return {
    credentialId: credential.id,
    providerId: credential.providerId,
    kind: '',
    planName: '',
    statusText: '',
    billingMode: '',
    subscriptionEndAt: null,
    healthStatus: 'normal',
    fetchedAt: 0,
    allowedModels: [],
    metrics: [],
    lastError: '',
    autoPaused: false,
    pauseReason: '',
    cooldownUntil: null,
  }
}

export function finalizeSnapshot(snapshot: AccountSnapshot, now: Date): AccountSnapshot {
  snapshot.fetchedAt = Math.floor(now.getTime() / 1000)
  if (!snapshot.kind) snapshot.kind = 'periodic'
  return snapshot
}

export function snapshotWith(
  credential: Credential,
  fields: Partial<AccountSnapshot> & { kind: SnapshotKind },
  now: Date,
  health?: AccountSnapshot['healthStatus'],
): AccountSnapshot {
  const snapshot = { ...emptySnapshot(credential), ...fields }
  snapshot.fetchedAt = Math.floor(now.getTime() / 1000)
  snapshot.healthStatus = health ?? healthFromMetrics(snapshot.metrics)
  return snapshot
}

export function balanceHealth(
  balance: number,
  threshold: number | null | undefined,
  available = true,
): AccountSnapshot['healthStatus'] {
  return healthForBalance(balance, threshold, available)
}

/** JSON number or numeric string (including "1,234.5" and "42%"). */
export function flexibleNumber(value: unknown): number | null {
  if (typeof value === 'number') return Number.isFinite(value) ? value : null
  if (typeof value !== 'string') return null
  const cleaned = value.trim().replace(/,/g, '').replace(/%$/, '').trim()
  if (!cleaned) return null
  const parsed = Number(cleaned)
  return Number.isFinite(parsed) ? parsed : null
}

export function numberField(object: unknown, ...keys: string[]): number | null {
  if (!object || typeof object !== 'object') return null
  const record = object as Record<string, unknown>
  for (const key of keys) {
    const value = flexibleNumber(record[key])
    if (value !== null) return value
  }
  return null
}

export function stringField(object: unknown, ...keys: string[]): string {
  if (!object || typeof object !== 'object') return ''
  const record = object as Record<string, unknown>
  for (const key of keys) {
    const value = record[key]
    if (typeof value === 'string' && value.trim()) return value.trim()
  }
  return ''
}

export function boolField(object: unknown, ...keys: string[]): boolean | null {
  if (!object || typeof object !== 'object') return null
  const record = object as Record<string, unknown>
  for (const key of keys) {
    const value = record[key]
    if (typeof value === 'boolean') return value
    if (typeof value === 'string') {
      const normalized = value.trim().toLowerCase()
      if (normalized === 'true' || normalized === '1' || normalized === 'yes') return true
      if (normalized === 'false' || normalized === '0' || normalized === 'no' || normalized === '') {
        return false
      }
    }
    if (typeof value === 'number') return value !== 0
  }
  return null
}

export function objectField(object: unknown, ...keys: string[]): Record<string, unknown> | null {
  if (!object || typeof object !== 'object') return null
  const record = object as Record<string, unknown>
  for (const key of keys) {
    const value = record[key]
    if (value && typeof value === 'object' && !Array.isArray(value)) {
      return value as Record<string, unknown>
    }
  }
  return null
}

export function arrayField(object: unknown, ...keys: string[]): unknown[] {
  if (!object || typeof object !== 'object') return []
  const record = object as Record<string, unknown>
  for (const key of keys) {
    const value = record[key]
    if (Array.isArray(value)) return value
  }
  return []
}

export function unwrapData(root: Record<string, unknown>): Record<string, unknown> {
  return objectField(root, 'data') ?? objectField(root, 'result') ?? root
}

export function parseISOTime(value: unknown): number | null {
  if (typeof value !== 'string' || !value.trim()) return null
  const normalized = value.trim()
  const milliseconds = Date.parse(normalized)
  if (!Number.isNaN(milliseconds)) return Math.floor(milliseconds / 1000)
  // Naive UTC timestamp used by a few vendor dashboards.
  const naive = Date.parse(`${normalized.replace(' ', 'T')}Z`)
  if (!Number.isNaN(naive)) return Math.floor(naive / 1000)
  return null
}

export function parseFlexibleTime(value: unknown): number | null {
  if (typeof value === 'number' && Number.isFinite(value)) return normalizeEpoch(value)
  if (typeof value === 'string') {
    const trimmed = value.trim()
    if (!trimmed) return null
    const numeric = flexibleNumber(trimmed)
    if (numeric !== null && /^\d+(\.\d+)?$/.test(trimmed)) return normalizeEpoch(numeric)
    return parseISOTime(trimmed)
  }
  return null
}

export function normalizeEpoch(value: number): number | null {
  if (!Number.isFinite(value) || value <= 0) return null
  if (value >= 1_000_000_000_000 || value <= -1_000_000_000_000) return Math.floor(value / 1000)
  return Math.floor(value)
}

export function millisToUnix(value: number | null): number | null {
  if (value === null || value <= 0) return null
  return Math.floor(value / 1000)
}

export function secondsToUnix(value: number | null): number | null {
  if (value === null || value <= 0) return null
  return Math.floor(value)
}

export function requireKind(credential: Credential, expected: ProviderID, kind: string): void {
  if (credential.providerId !== expected) {
    throw new Error(`credential does not belong to provider ${expected}`)
  }
  if (credential.credentialKind !== kind) {
    throw new Error(`unsupported credential kind for ${expected}`)
  }
}

export function firstNonEmpty(...values: Array<string | undefined>): string {
  for (const value of values) if (value) return value
  return ''
}

export function maxFloat(left: number, right: number): number {
  return left > right ? left : right
}

export function resolveUsed(
  limit: number,
  used: number | null,
  remaining: number | null,
): number | null {
  if (used !== null) return used
  if (remaining !== null) return limit - remaining
  return null
}

export function positive(value: number | null): value is number {
  return value !== null && value > 0
}
