import type { AccountSnapshot, Credential } from '../domain/types'
import { redactError } from '../domain/redact'
import { ProviderRequestError } from '../providers/http'

/**
 * Standalone collection scheduler: a four-worker pool, per-credential in-flight
 * coalescing, Retry-After-aware 429 backoff (`2m → 5m → 15m → 30m`) and a 401
 * circuit breaker that pauses a credential until the user edits it.
 */

export const MAX_CONCURRENCY = 4
export const BACKOFF_LADDER_SECONDS = [120, 300, 900, 1800] as const

export type Fetcher = (credential: Credential, secret: string) => Promise<AccountSnapshot>

export interface RefreshPlan {
  credential: Credential
  secret: string | null
}

export interface RefreshOutcome {
  credentialId: string
  snapshot: AccountSnapshot | null
  skipped?: 'disabled' | 'cooldown' | 'auto_paused' | 'no_secret'
  error?: string
}

function cloneSnapshot(snapshot: AccountSnapshot): AccountSnapshot {
  return { ...snapshot, metrics: snapshot.metrics.map((metric) => ({ ...metric })) }
}

export function nextBackoffSeconds(retryCount: number, retryAfterSeconds: number): number {
  if (retryAfterSeconds > 0) return retryAfterSeconds
  const index = Math.min(Math.max(0, retryCount), BACKOFF_LADDER_SECONDS.length - 1)
  return BACKOFF_LADDER_SECONDS[index]
}

export function shouldSkip(
  credential: Credential,
  previous: AccountSnapshot | undefined,
  nowSeconds: number,
  force = false,
): RefreshOutcome['skipped'] | null {
  if (!credential.isEnabled) return 'disabled'
  if (previous?.autoPaused) return 'auto_paused'
  // A manual refresh bypasses only the transient 429 cooldown; a paused
  // credential (401 circuit breaker) still requires the user to edit or test it.
  if (!force && previous?.cooldownUntil && previous.cooldownUntil > nowSeconds) return 'cooldown'
  return null
}

export function applyFailure(
  credential: Credential,
  previous: AccountSnapshot | undefined,
  error: unknown,
  nowSeconds: number,
  knownSecrets: string[],
): AccountSnapshot {
  const base: AccountSnapshot =
    previous ??
    {
      credentialId: credential.id,
      providerId: credential.providerId,
      kind: '',
      planName: '',
      statusText: '',
      billingMode: '',
      subscriptionEndAt: null,
      healthStatus: 'stale',
      fetchedAt: 0,
      allowedModels: [],
      metrics: [],
      lastError: '',
      autoPaused: false,
      pauseReason: '',
      cooldownUntil: null,
      retryCount: 0,
    }
  const snapshot = cloneSnapshot(base)
  const message = redactError(error, knownSecrets)
  snapshot.lastError = message

  if (error instanceof ProviderRequestError && error.isAuthenticationFailure) {
    snapshot.autoPaused = true
    snapshot.pauseReason = '上游拒绝了凭证；已自动暂停刷新，请修改凭证或测连恢复'
    snapshot.healthStatus = 'auth_failed'
    return snapshot
  }
  if (error instanceof ProviderRequestError && error.isRateLimited) {
    const retryCount = snapshot.retryCount ?? 0
    const delay = nextBackoffSeconds(retryCount, error.retryAfterSeconds)
    snapshot.cooldownUntil = nowSeconds + delay
    snapshot.retryCount = retryCount + 1
    snapshot.healthStatus = 'stale'
    return snapshot
  }
  snapshot.healthStatus = 'stale'
  return snapshot
}

const inFlight = new Map<string, Promise<AccountSnapshot>>()

/** Coalesces concurrent triggers for the same credential into one request. */
export function coalesce(
  credentialId: string,
  operation: () => Promise<AccountSnapshot>,
): Promise<AccountSnapshot> {
  const existing = inFlight.get(credentialId)
  if (existing) return existing
  const promise = operation().finally(() => {
    inFlight.delete(credentialId)
  })
  inFlight.set(credentialId, promise)
  return promise
}

async function runWithConcurrency<T>(
  items: T[],
  limit: number,
  worker: (item: T) => Promise<void>,
): Promise<void> {
  const queue = [...items]
  const workers = Array.from({ length: Math.min(limit, queue.length) }, async () => {
    while (queue.length > 0) {
      const item = queue.shift() as T
      await worker(item)
    }
  })
  await Promise.all(workers)
}

export interface RunRefreshOptions {
  plans: RefreshPlan[]
  previous: Record<string, AccountSnapshot>
  fetcher: Fetcher
  nowSeconds?: number
  knownSecrets?: string[]
  concurrency?: number
  /** Manual user action bypasses the 429 cooldown (but not the 401 breaker). */
  force?: boolean
}

export interface RunRefreshResult {
  snapshots: Record<string, AccountSnapshot>
  outcomes: RefreshOutcome[]
}

export async function runStandaloneRefresh(
  options: RunRefreshOptions,
): Promise<RunRefreshResult> {
  const nowSeconds = options.nowSeconds ?? Math.floor(Date.now() / 1000)
  const snapshots: Record<string, AccountSnapshot> = { ...options.previous }
  const outcomes: RefreshOutcome[] = []
  const knownSecrets = options.knownSecrets ?? []

  await runWithConcurrency(options.plans, options.concurrency ?? MAX_CONCURRENCY, async (plan) => {
    const { credential, secret } = plan
    const previous = options.previous[credential.id]
    const skip = shouldSkip(credential, previous, nowSeconds, options.force === true)
    if (skip) {
      outcomes.push({ credentialId: credential.id, snapshot: previous ?? null, skipped: skip })
      return
    }
    if (!secret) {
      outcomes.push({ credentialId: credential.id, snapshot: previous ?? null, skipped: 'no_secret' })
      return
    }
    try {
      const snapshot = await coalesce(credential.id, () => options.fetcher(credential, secret))
      snapshots[credential.id] = { ...snapshot, retryCount: 0 }
      outcomes.push({ credentialId: credential.id, snapshot, skipped: undefined })
    } catch (error) {
      const failed = applyFailure(credential, previous, error, nowSeconds, knownSecrets)
      snapshots[credential.id] = failed
      outcomes.push({ credentialId: credential.id, snapshot: failed, error: failed.lastError })
    }
  })

  return { snapshots, outcomes }
}

/** Clears local backoff/pause state after the user edits a credential. */
export function resetCredentialHealth(snapshot: AccountSnapshot | undefined): AccountSnapshot | undefined {
  if (!snapshot) return snapshot
  return {
    ...snapshot,
    autoPaused: false,
    pauseReason: '',
    cooldownUntil: null,
    retryCount: 0,
    healthStatus: snapshot.metrics.length ? 'normal' : 'stale',
    lastError: '',
  }
}
