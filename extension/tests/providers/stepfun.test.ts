import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Credential } from '../../src/domain/types'
import { fetchCredentialSnapshot } from '../../src/providers/registry'
import { ProviderRequestError } from '../../src/providers/http'

const credential = (usageKind: string): Credential => ({
  id: '33333333-3333-4333-8333-333333333333',
  name: '阶跃星辰',
  providerId: 'stepfun',
  credentialKind: 'apiKey',
  isEnabled: true,
  sortOrder: 0,
  metadata: { usageKind },
  keySuffix: 'test',
})

function mockResponses(responses: Record<string, { status: number; body: unknown }>): string[] {
  const calls: string[] = []
  globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
    const url = new URL(typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url)
    calls.push(url.pathname)
    const match = responses[url.pathname]
    if (!match) return new Response(JSON.stringify({ error: 'not found' }), { status: 404 })
    return new Response(JSON.stringify(match.body), {
      status: match.status,
      headers: { 'content-type': 'application/json' },
    })
  }) as typeof fetch
  return calls
}

beforeEach(() => {
  vi.restoreAllMocks()
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe('StepFun adapter edge cases', () => {
  it('reports an unsubscribed Step Plan key with an actionable message', async () => {
    mockResponses({
      '/step_plan/v1/usage': {
        status: 200,
        body: {
          plan: { state: 'none' },
          quota: { state: 'unknown', allowed: false, reason: 'no_plan', windows: [], credit_buckets: [] },
        },
      },
    })

    await expect(
      fetchCredentialSnapshot(credential('plan'), 'sk-stepfun-test', {
        now: new Date('2026-12-14T08:09:10Z'),
      }),
    ).rejects.toThrow(/未订阅 Step Plan.*按量/)
  })

  it('maps 402 to a readable insufficient-balance message', async () => {
    mockResponses({ '/v1/accounts': { status: 402, body: { error: { message: 'insufficient balance' } } } })

    await expect(
      fetchCredentialSnapshot(credential('api'), 'sk-stepfun-test', {
        now: new Date('2026-12-14T08:09:10Z'),
      }),
    ).rejects.toThrow(/余额不足/)
  })

  it('keeps 401 as an authentication failure', async () => {
    mockResponses({ '/v1/accounts': { status: 401, body: {} } })

    const error = await fetchCredentialSnapshot(credential('api'), 'sk-stepfun-test', {
      now: new Date('2026-12-14T08:09:10Z'),
    }).catch((caught: unknown) => caught)

    expect(error).toBeInstanceOf(ProviderRequestError)
    expect((error as ProviderRequestError).isAuthenticationFailure).toBe(true)
  })

  it('retains the snapshot when quota.allowed is false', async () => {
    mockResponses({
      '/step_plan/v1/usage': {
        status: 200,
        body: {
          plan: {
            state: 'known',
            name: 'Token-Plus-月付',
            subscription: { id: '1', expires_at_ms: 1769875200000 },
          },
          quota: {
            allowed: false,
            reason: 'credit_exhausted',
            windows: [],
            credit_buckets: [
              {
                type: 'subscription',
                total: '1600000000',
                remaining: '0',
                used_percent: 100,
                resets_at_ms: null,
                expires_at_ms: 1769875200000,
              },
            ],
          },
        },
      },
    })

    const snapshot = await fetchCredentialSnapshot(credential('plan'), 'sk-stepfun-test', {
      now: new Date('2026-12-14T08:09:10Z'),
    })

    expect(snapshot.statusText).toBe('credit_exhausted')
    expect(snapshot.metrics.find((metric) => metric.id === 'plan-status')?.value).toBe(0)
    expect(snapshot.healthStatus).toBe('critical')
  })
})
