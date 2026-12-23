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

function snapshot(
  credentialId: string,
  fetchedAt = 100,
  providerId: Credential['providerId'] = 'deepseek',
): AccountSnapshot {
  return {
    credentialId,
    providerId,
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

  it('force bypasses 429 cooldown but still honors disabled and auto_paused', async () => {
    const target = credential(1)
    const previous = {
      [target.id]: {
        ...snapshot(target.id),
        healthStatus: 'stale' as const,
        cooldownUntil: 2_000,
        retryCount: 1,
        lastError: 'upstream rate limited',
      },
    }
    expect(shouldSkip(target, previous[target.id], 1_500)).toBe('cooldown')
    expect(shouldSkip(target, previous[target.id], 1_500, true)).toBeNull()

    const fetcher = vi.fn(async (item: Credential) => snapshot(item.id, 300))
    const forced = await runStandaloneRefresh({
      plans: [{ credential: target, secret: 'sk-secret' }],
      previous,
      fetcher,
      nowSeconds: 1_500,
      force: true,
    })
    expect(fetcher).toHaveBeenCalledTimes(1)
    expect(forced.outcomes[0].skipped).toBeUndefined()
    expect(forced.snapshots[target.id].retryCount).toBe(0)
    expect(forced.snapshots[target.id].fetchedAt).toBe(300)

    const paused = {
      ...previous,
      [target.id]: { ...previous[target.id], autoPaused: true, pauseReason: '401' },
    }
    const pausedFetcher = vi.fn(async (item: Credential) => snapshot(item.id, 300))
    const pausedResult = await runStandaloneRefresh({
      plans: [{ credential: target, secret: 'sk-secret' }],
      previous: paused,
      fetcher: pausedFetcher,
      nowSeconds: 1_500,
      force: true,
    })
    expect(pausedFetcher).not.toHaveBeenCalled()
    expect(pausedResult.outcomes[0].skipped).toBe('auto_paused')

    const disabled = { ...target, isEnabled: false }
    const disabledFetcher = vi.fn(async (item: Credential) => snapshot(item.id, 300))
    const disabledResult = await runStandaloneRefresh({
      plans: [{ credential: disabled, secret: 'sk-secret' }],
      previous: {},
      fetcher: disabledFetcher,
      nowSeconds: 1_500,
      force: true,
    })
    expect(disabledFetcher).not.toHaveBeenCalled()
    expect(disabledResult.outcomes[0].skipped).toBe('disabled')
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

describe('MiniMax plan and balance credentials', () => {
  it('refreshes both usageKinds independently and preserves their metadata', async () => {
    const plan: Credential = {
      ...credential(3),
      id: '33333333-3333-4333-8333-333333333333',
      providerId: 'minimax',
      metadata: { usageKind: 'plan' },
    }
    const api: Credential = {
      ...credential(4),
      id: '44444444-4444-4444-8444-444444444444',
      providerId: 'minimax',
      metadata: { usageKind: 'api', balanceWarningThreshold: '10' },
    }
    const seen = new Map<string, Record<string, string>>()
    const fetcher = vi.fn(async (target: Credential) => {
      seen.set(target.id, target.metadata)
      if (target.metadata.usageKind === 'plan') {
        throw new ProviderRequestError('rate_limited', 'upstream rate limited', {
          status: 429,
          retryAfterSeconds: 0,
        })
      }
      return snapshot(target.id, 100, 'minimax')
    })

    const result = await runStandaloneRefresh({
      plans: [
        { credential: plan, secret: 'mm-plan-secret' },
        { credential: api, secret: 'mm-admin-secret' },
      ],
      previous: {},
      fetcher,
      nowSeconds: 5_000,
    })

    expect(fetcher).toHaveBeenCalledTimes(2)
    // The 429 on the plan key must not put the Admin balance key on cooldown.
    expect(result.snapshots[plan.id].cooldownUntil).toBe(5_120)
    expect(result.snapshots[api.id].cooldownUntil).toBeNull()
    expect(result.snapshots[api.id].healthStatus).toBe('normal')
    expect(seen.get(plan.id)?.usageKind).toBe('plan')
    expect(seen.get(api.id)?.usageKind).toBe('api')
    expect(seen.get(api.id)?.balanceWarningThreshold).toBe('10')

    const next = await runStandaloneRefresh({
      plans: [
        { credential: plan, secret: 'mm-plan-secret' },
        { credential: api, secret: 'mm-admin-secret' },
      ],
      previous: result.snapshots,
      fetcher,
      nowSeconds: 5_060,
    })
    expect(next.outcomes.find((outcome) => outcome.credentialId === plan.id)?.skipped).toBe(
      'cooldown',
    )
    expect(next.outcomes.find((outcome) => outcome.credentialId === api.id)?.skipped).toBeUndefined()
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
