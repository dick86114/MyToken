import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Credential } from '../../src/domain/types'
import { fetchCredentialSnapshot } from '../../src/providers/registry'

const NOW = new Date('2026-12-16T08:09:10Z')

const credential: Credential = {
  id: '66666666-6666-4666-8666-666666666666',
  name: 'Command Code',
  providerId: 'commandCode',
  credentialKind: 'bearerAPIKey',
  isEnabled: true,
  sortOrder: 0,
  metadata: {},
  keySuffix: 'test',
}

interface MockResponse {
  status: number
  body: unknown
}

function mockCommandCode(creditsBody: unknown): void {
  const responses: Record<string, MockResponse> = {
    '/alpha/whoami': {
      status: 200,
      body: { success: true, user: { id: 'user_1', userName: 'tester' }, org: { id: 'org_1', login: 'acme' } },
    },
    '/alpha/billing/credits': { status: 200, body: creditsBody },
    '/alpha/billing/subscriptions': {
      status: 200,
      body: {
        data: {
          planId: 'individual-go',
          status: 'active',
          currentPeriodStart: '2026-11-01T00:00:00Z',
          currentPeriodEnd: '2026-12-01T00:00:00Z',
        },
      },
    },
    '/alpha/usage/summary': { status: 200, body: { totalCost: 4.5, totalCount: 42 } },
    '/provider/v1/models': { status: 200, body: { data: [] } },
  }
  globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
    const url = new URL(typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url)
    const match = responses[url.pathname]
    if (!match) return new Response(JSON.stringify({ error: 'not found' }), { status: 404 })
    return new Response(JSON.stringify(match.body), {
      status: match.status,
      headers: { 'content-type': 'application/json' },
    })
  }) as typeof fetch
}

const baseCredits = {
  planId: 'individual-go',
  monthlyCredits: '3.5',
  purchasedCredits: '2',
  freeCredits: '1',
}

beforeEach(() => {
  vi.restoreAllMocks()
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe('CommandCode adapter window metrics', () => {
  it('emits five-hour and weekly windows when limited is false and caps are positive', async () => {
    mockCommandCode({
      credits: baseCredits,
      windowLimits: {
        limited: false,
        fiveHour: { used: '1.25', cap: '5', resetAt: 1796101200000 },
        weekly: { used: '4', cap: '10', resetAt: 1796342400000 },
      },
    })

    const snapshot = await fetchCredentialSnapshot(credential, 'sk-test-commandcode-0001', { now: NOW })

    expect(snapshot.metrics.map((metric) => metric.id)).toEqual([
      'credit-progress',
      'credit-balance',
      'monthly-remaining',
      'purchased-remaining',
      'free-remaining',
      'period-spent',
      'request-count',
      'five-hour',
      'weekly',
    ])

    const fiveHour = snapshot.metrics.find((metric) => metric.id === 'five-hour')
    expect(fiveHour).toMatchObject({
      label: '5 小时',
      semantic: 'usedQuota',
      usedPercent: 25,
      balanceValue: null,
      value: null,
      currency: '$',
      resetAt: 1796101200,
    })
    const weekly = snapshot.metrics.find((metric) => metric.id === 'weekly')
    expect(weekly).toMatchObject({
      label: '周',
      semantic: 'usedQuota',
      usedPercent: 40,
      balanceValue: null,
      value: null,
      currency: '$',
      resetAt: 1796342400,
    })
  })

  it('skips windows with non-positive or missing caps', async () => {
    mockCommandCode({
      credits: baseCredits,
      windowLimits: {
        limited: false,
        fiveHour: { used: 0, cap: 0, resetAt: 0 },
        weekly: { used: 1 },
      },
    })

    const snapshot = await fetchCredentialSnapshot(credential, 'sk-test-commandcode-0001', { now: NOW })

    const ids = snapshot.metrics.map((metric) => metric.id)
    expect(ids).not.toContain('five-hour')
    expect(ids).not.toContain('weekly')
    expect(ids).toContain('credit-progress')
  })

  it('keeps positive windows and skips zero-cap windows when limited is true', async () => {
    mockCommandCode({
      credits: baseCredits,
      windowLimits: {
        limited: true,
        fiveHour: { used: 0, cap: 0, resetAt: 0 },
        weekly: { used: 1, cap: 16, resetAt: 1796342400000 },
      },
    })

    const snapshot = await fetchCredentialSnapshot(credential, 'sk-test-commandcode-0001', { now: NOW })

    expect(snapshot.metrics.map((metric) => metric.id)).not.toContain('five-hour')
    const weekly = snapshot.metrics.find((metric) => metric.id === 'weekly')
    expect(weekly).toBeDefined()
    expect(weekly?.usedPercent).toBeCloseTo(6.25, 9)
    expect(weekly?.label).toBe('周')
    expect(weekly?.resetAt).toBe(1796342400)
  })
})
