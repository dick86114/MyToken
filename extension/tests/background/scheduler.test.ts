import { describe, expect, it, vi } from 'vitest'
import type { AccountSnapshot, Credential } from '../../src/domain/types'
import { ProviderRequestError } from '../../src/providers/http'
import {
  BACKOFF_LADDER_SECONDS,
  coalesce,
  nextBackoffSeconds,
  runStandaloneRefresh,
  shouldSkip,
} from '../../src/background/scheduler'

function credential(index: number): Credential {
  return {
    id: `0000000${index}-0000-4000-8000-00000000000${index}`,
    name: `credential ${index}`,
    providerId: 'deepseek',
    credentialKind: 'apiKey',
    isEnabled: true,
    sortOrder: index,
    metadata: {},
    keySuffix: 'abcd',
  }
}

function snapshot(credentialId: string, fetchedAt = 100): AccountSnapshot {
  return {
    credentialId,
    providerId: 'deepseek',
    kind: 'balance',
    planName: 'API 余额',
    statusText: '',
    billingMode: '',
    subscriptionEndAt: null,
    healthStatus: 'normal',
    fetchedAt,
    allowedModels: [],
    metrics: [],
    lastError: '',
    autoPaused: false,
    pauseReason: '',
    cooldownUntil: null,
  }
}

describe('429 backoff ladder', () => {
  it('walks 2m → 5m → 15m → 30m and honors Retry-After', () => {
    expect(BACKOFF_LADDER_SECONDS).toEqual([120, 300, 900, 1800])
    expect(nextBackoffSeconds(0, 0)).toBe(120)
    expect(nextBackoffSeconds(1, 0)).toBe(300)
    expect(nextBackoffSeconds(2, 0)).toBe(900)
    expect(nextBackoffSeconds(9, 0)).toBe(1800)
    expect(nextBackoffSeconds(0, 47)).toBe(47)
  })

  it('stores cooldown and skips until it expires', async () => {
    const target = credential(1)
    const fetcher = vi.fn(async () => {
      throw new ProviderRequestError('rate_limited', 'upstream rate limited', {
        status: 429,
        retryAfterSeconds: 0,
      })
    })
    const first = await runStandaloneRefresh({
      plans: [{ credential: target, secret: 'sk-secret' }],
      previous: {},
      fetcher,
      nowSeconds: 1_000,
    })
    expect(fetcher).toHaveBeenCalledTimes(1)
    expect(first.snapshots[target.id].cooldownUntil).toBe(1_120)
    expect(first.snapshots[target.id].healthStatus).toBe('stale')
    expect(first.snapshots[target.id].retryCount).toBe(1)

    const second = await runStandaloneRefresh({
      plans: [{ credential: target, secret: 'sk-secret' }],
      previous: first.snapshots,
      fetcher,
      nowSeconds: 1_060,
    })
    expect(fetcher).toHaveBeenCalledTimes(1)
    expect(second.outcomes[0].skipped).toBe('cooldown')

    const third = await runStandaloneRefresh({
      plans: [{ credential: target, secret: 'sk-secret' }],
      previous: first.snapshots,
      fetcher,
      nowSeconds: 1_121,
    })
    expect(fetcher).toHaveBeenCalledTimes(2)
    expect(third.snapshots[target.id].cooldownUntil).toBe(1_121 + 300)
  })
})

describe('401 circuit breaker', () => {
  it('auto-pauses the credential and keeps last metrics', async () => {
    const target = credential(2)
    const previous = {
      [target.id]: {
        ...snapshot(target.id),
        healthStatus: 'normal' as const,
        metrics: [
          {
            id: 'balance',
            label: '余额',
            semantic: 'balance' as const,
            usedPercent: null,
            balanceValue: 12,
            value: null,
            currency: 'CNY',
            resetAt: null,
          },
        ],
      },
    }
    const fetcher = vi.fn(async () => {
      throw new ProviderRequestError('unauthorized', 'upstream rejected the credential', { status: 401 })
    })
    const result = await runStandaloneRefresh({
      plans: [{ credential: target, secret: 'sk-secret' }],
      previous,
      fetcher,
      nowSeconds: 2_000,
    })
    expect(result.snapshots[target.id].autoPaused).toBe(true)
    expect(result.snapshots[target.id].healthStatus).toBe('auth_failed')
    expect(result.snapshots[target.id].metrics[0].balanceValue).toBe(12)

    const again = await runStandaloneRefresh({
      plans: [{ credential: target, secret: 'sk-secret' }],
      previous: result.snapshots,
      fetcher,
      nowSeconds: 2_100,
    })
    expect(fetcher).toHaveBeenCalledTimes(1)
    expect(again.outcomes[0].skipped).toBe('auto_paused')
    expect(shouldSkip(target, result.snapshots[target.id], 2_100)).toBe('auto_paused')
  })
})

describe('concurrency and coalescing', () => {
  it('caps concurrent fetches at four and coalesces duplicate triggers', async () => {
    let inFlight = 0
    let maxInFlight = 0
    const plans = Array.from({ length: 10 }, (_, index) => ({
      credential: credential(index % 9),
      secret: 'sk-secret',
    }))
    const fetcher = vi.fn(async (target: Credential) => {
      inFlight += 1
      maxInFlight = Math.max(maxInFlight, inFlight)
      await new Promise((resolve) => setTimeout(resolve, 5))
      inFlight -= 1
      return snapshot(target.id)
    })
    await runStandaloneRefresh({ plans, previous: {}, fetcher, concurrency: 4 })
    expect(maxInFlight).toBeLessThanOrEqual(4)

    let calls = 0
    const operation = async () => {
      calls += 1
      await new Promise((resolve) => setTimeout(resolve, 10))
      return snapshot('x')
    }
    await Promise.all([coalesce('same', operation), coalesce('same', operation)])
    expect(calls).toBe(1)
  })
})
