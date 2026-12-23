import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Credential } from '../../src/domain/types'
import { capabilitiesFor, PROVIDER_ORDER, PROVIDERS } from '../../src/domain/capabilities'
import { fetchCredentialSnapshot } from '../../src/providers/registry'
import { ProviderRequestError } from '../../src/providers/http'

const NOW = new Date('2026-12-15T08:09:10Z')

const credential = (usageKind?: string): Credential => ({
  id: '44444444-4444-4444-8444-444444444444',
  name: 'MiniMax',
  providerId: 'minimax',
  credentialKind: 'apiKey',
  isEnabled: true,
  sortOrder: 0,
  metadata: usageKind === undefined ? {} : { usageKind },
  keySuffix: 'test',
})

interface MockResponse {
  status: number
  body: unknown
  headers?: Record<string, string>
  /** Return the body verbatim instead of JSON-encoding it. */
  raw?: boolean
}

function mockResponses(responses: Record<string, MockResponse>): string[] {
  const calls: string[] = []
  globalThis.fetch = vi.fn(async (input: RequestInfo | URL) => {
    const url = new URL(typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url)
    calls.push(url.pathname)
    const match = responses[url.pathname]
    if (!match) return new Response(JSON.stringify({ error: 'not found' }), { status: 404 })
    return new Response(match.raw ? String(match.body) : JSON.stringify(match.body), {
      status: match.status,
      headers: { 'content-type': 'application/json', ...(match.headers ?? {}) },
    })
  }) as typeof fetch
  return calls
}

function capture(promise: Promise<unknown>): Promise<unknown> {
  return promise.catch((error: unknown) => error)
}

beforeEach(() => {
  vi.restoreAllMocks()
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe('MiniMax capability definition', () => {
  it('registers minimax after stepfun with plan/api variants from the shared contract', () => {
    expect(PROVIDER_ORDER.indexOf('minimax')).toBeGreaterThan(
      PROVIDER_ORDER.indexOf('stepfun'),
    )
    expect(PROVIDER_ORDER[PROVIDER_ORDER.length - 2]).toBe('opendesign')
    expect(PROVIDER_ORDER[PROVIDER_ORDER.length - 1]).toBe('grsai')
    const definition = PROVIDERS.minimax
    expect(definition.credentialKinds).toEqual(['apiKey'])
    expect(definition.defaultBaseURL).toBe('https://api.minimax.cn')
    expect(definition.variants?.map((variant) => variant.variantId)).toEqual(['plan', 'api'])
    expect(capabilitiesFor('minimax', 'plan')).toEqual({
      fiveHour: true,
      weekly: true,
      balance: false,
      remainingQuota: true,
      resetTime: true,
    })
    expect(capabilitiesFor('minimax', 'api')).toEqual({
      fiveHour: false,
      weekly: false,
      balance: true,
      remainingQuota: false,
      resetTime: false,
    })
    // The secret label follows the mode, matching the macOS editor copy.
    const secretField = definition.fields.find((field) => field.key === 'secret')
    expect(secretField?.variants?.plan?.label).toBe('订阅 Key')
    expect(secretField?.variants?.api?.label).toBe('Admin Key')
    expect(definition.fields.find((field) => field.key === 'usageKind')?.defaultValue).toBe('plan')
  })

  it('matches the shared capability matrix entry', () => {
    const shared = JSON.parse(
      readFileSync(
        resolve(process.cwd(), '../shared/provider-contracts/provider-capabilities.json'),
        'utf8',
      ),
    ) as {
      providers: Array<{
        providerId: string
        credentialKinds: string[]
        variants?: Array<{
          variantId: string
          displayName: string
          capabilities: Record<string, boolean>
        }>
        capabilities: Record<string, boolean>
      }>
    }
    const entry = shared.providers.find((item) => item.providerId === 'minimax')
    expect(entry).toBeDefined()
    const definition = PROVIDERS.minimax
    expect(definition.credentialKinds).toEqual(entry?.credentialKinds)
    expect(definition.capabilities).toEqual(entry?.capabilities)
    expect(
      definition.variants?.map((variant) => ({
        variantId: variant.variantId,
        displayName: variant.displayName,
        capabilities: variant.capabilities,
      })),
    ).toEqual(entry?.variants)
  })
})

describe('MiniMax plan adapter', () => {
  it('defaults to plan mode and parses percentages with millisecond window ends', async () => {
    const calls = mockResponses({
      '/backend/account/token_plan/remains_percent': {
        status: 200,
        body: {
          base_resp: { status_code: 0, status_msg: 'success' },
          model_remains: [
            {
              model_name: 'general',
              current_interval_used_percent: '8%',
              current_interval_status: 1,
              end_time: 1765796400123,
              current_weekly_used_percent: 42,
              current_weekly_status: 1,
              weekly_end_time: 1766323200999,
            },
          ],
        },
      },
    })

    const snapshot = await fetchCredentialSnapshot(credential(), 'mm-plan-test', { now: NOW })

    expect(calls).toEqual(['/backend/account/token_plan/remains_percent'])
    expect(snapshot.planName).toBe('M Plan')
    expect(snapshot.kind).toBe('periodic')
    expect(snapshot.subscriptionEndAt).toBeNull()
    expect(snapshot.metrics.map((metric) => [metric.id, metric.usedPercent, metric.resetAt])).toEqual([
      ['five-hour', 8, 1765796400],
      ['weekly', 42, 1766323200],
    ])
  })

  it('maps base_resp 1016 to an authentication failure', async () => {
    mockResponses({
      '/backend/account/token_plan/remains_percent': {
        status: 200,
        body: { base_resp: { status_code: 1016, status_msg: 'invalid api key' } },
      },
    })

    const error = await capture(fetchCredentialSnapshot(credential('plan'), 'mm-plan-test', { now: NOW }))

    expect(error).toBeInstanceOf(ProviderRequestError)
    expect((error as ProviderRequestError).isAuthenticationFailure).toBe(true)
  })

  it('explains a 1003 key without M Plan quota without pausing the credential', async () => {
    mockResponses({
      '/backend/account/token_plan/remains_percent': {
        status: 200,
        body: { base_resp: { status_code: 1003, status_msg: 'group id mismatch' } },
      },
    })

    const error = await capture(fetchCredentialSnapshot(credential('plan'), 'mm-plan-test', { now: NOW }))

    expect(error).not.toBeInstanceOf(ProviderRequestError)
    expect((error as Error).message).toMatch(/没有 M Plan 额度权限.*订阅 Key/)
  })

  it('surfaces other base_resp messages and rejects an empty payload', async () => {
    mockResponses({
      '/backend/account/token_plan/remains_percent': {
        status: 200,
        body: { base_resp: { status_code: 2001, status_msg: '额度查询维护中' } },
      },
    })
    await expect(
      fetchCredentialSnapshot(credential('plan'), 'mm-plan-test', { now: NOW }),
    ).rejects.toThrow('MiniMax：额度查询维护中')

    mockResponses({
      '/backend/account/token_plan/remains_percent': { status: 200, body: {} },
    })
    await expect(
      fetchCredentialSnapshot(credential('plan'), 'mm-plan-test', { now: NOW }),
    ).rejects.toThrow(/no model_remains/)
  })

  it('sanitizes a base_resp status_msg that echoes a non-standard credential', async () => {
    const secret = 'custom-minimax-plan-key-123'
    mockResponses({
      '/backend/account/token_plan/remains_percent': {
        status: 200,
        body: { base_resp: { status_code: 2001, status_msg: `bad key ${secret}` } },
      },
    })
    await expect(
      fetchCredentialSnapshot(credential('plan'), secret, { now: NOW }),
    ).rejects.toThrow('MiniMax：bad key ***')
    const error = await capture(fetchCredentialSnapshot(credential('plan'), secret, { now: NOW }))
    const message = (error as Error).message
    expect(message).not.toContain(secret)
  })

  it('never fabricates absolute quota from bare percentages', async () => {
    mockResponses({
      '/backend/account/token_plan/remains_percent': {
        status: 200,
        body: {
          base_resp: { status_code: 0 },
          model_remains: [
            {
              model_name: 'general',
              current_interval_used_percent: '8%',
              current_interval_status: 1,
              end_time: 1765796400000,
              current_weekly_used_percent: '4%',
              weekly_end_time: 1766323200000,
            },
          ],
        },
      },
    })

    const snapshot = await fetchCredentialSnapshot(credential('plan'), 'mm-plan-test', { now: NOW })

    for (const metric of snapshot.metrics) {
      expect(metric.balanceValue).toBeNull()
      expect(metric.value).toBeNull()
      expect(metric.usedPercent).not.toBeNull()
    }
  })

  it('rejects an unknown usageKind before making a request', async () => {
    const calls = mockResponses({})
    await expect(
      fetchCredentialSnapshot(credential('weekly'), 'mm-plan-test', { now: NOW }),
    ).rejects.toThrow(/minimax usageKind must be api\|plan/)
    expect(calls).toEqual([])
  })
})

describe('MiniMax balance adapter', () => {
  it('reads the Admin balance endpoint and drops zero-valued extras', async () => {
    const calls = mockResponses({
      '/v1/admin/balance': {
        status: 200,
        body: {
          available_amount: '12.00',
          cash_balance: '12.00',
          voucher_balance: '0',
          overdraft_limit: '0',
          owed_amount: '0',
          currency: 'cny',
          balance_as_of: 1765796400,
        },
      },
    })

    const snapshot = await fetchCredentialSnapshot(credential('api'), 'mm-admin-test', { now: NOW })

    expect(calls).toEqual(['/v1/admin/balance'])
    expect(snapshot.planName).toBe('按量余额')
    expect(snapshot.kind).toBe('balance')
    expect(snapshot.statusText).toBe('')
    expect(snapshot.metrics.map((metric) => metric.id)).toEqual([
      'balance',
      'cashBalance',
      'availability',
    ])
    expect(snapshot.metrics[0].balanceValue).toBe(12)
    expect(snapshot.metrics[0].currency).toBe('CNY')
    expect(snapshot.healthStatus).toBe('normal')
  })

  it('applies the low-balance warning threshold', async () => {
    mockResponses({
      '/v1/admin/balance': {
        status: 200,
        body: { available_amount: '5', currency: 'CNY' },
      },
    })

    const snapshot = await fetchCredentialSnapshot(
      { ...credential('api'), metadata: { usageKind: 'api', balanceWarningThreshold: '10' } },
      'mm-admin-test',
      { now: NOW },
    )

    expect(snapshot.healthStatus).toBe('warning')
  })

  it('maps 401 to an authentication failure', async () => {
    mockResponses({ '/v1/admin/balance': { status: 401, body: { error: { code: 'invalid_api_key' } } } })

    const error = await capture(fetchCredentialSnapshot(credential('api'), 'mm-admin-test', { now: NOW }))

    expect(error).toBeInstanceOf(ProviderRequestError)
    expect((error as ProviderRequestError).isAuthenticationFailure).toBe(true)
  })

  it('explains token_type_mismatch on 403 without auto-pausing', async () => {
    mockResponses({
      '/v1/admin/balance': {
        status: 403,
        body: {
          error: {
            type: 'invalid_request_error',
            code: 'token_type_mismatch',
            message: 'this endpoint requires an admin key',
          },
        },
      },
    })

    const error = await capture(fetchCredentialSnapshot(credential('api'), 'mm-admin-test', { now: NOW }))

    expect(error).not.toBeInstanceOf(ProviderRequestError)
    expect((error as Error).message).toMatch(/Key 类型不匹配.*Admin Key.*订阅 Key/)
  })

  it('keeps a plain 403 as an authentication failure', async () => {
    mockResponses({
      '/v1/admin/balance': { status: 403, body: { error: { code: 'forbidden' } } },
    })

    const error = await capture(fetchCredentialSnapshot(credential('api'), 'mm-admin-test', { now: NOW }))

    expect(error).toBeInstanceOf(ProviderRequestError)
    expect((error as ProviderRequestError).isAuthenticationFailure).toBe(true)
  })

  it('honors Retry-After on 429', async () => {
    mockResponses({
      '/v1/admin/balance': {
        status: 429,
        body: { error: { code: 'rate_limit_exceeded' } },
        headers: { 'Retry-After': '90' },
      },
    })

    const error = await capture(fetchCredentialSnapshot(credential('api'), 'mm-admin-test', { now: NOW }))

    expect(error).toBeInstanceOf(ProviderRequestError)
    expect((error as ProviderRequestError).isRateLimited).toBe(true)
    expect((error as ProviderRequestError).retryAfterSeconds).toBe(90)
  })

  it('maps 5xx to an unavailable request error', async () => {
    mockResponses({ '/v1/admin/balance': { status: 503, body: { error: 'maintenance' } } })

    const error = await capture(fetchCredentialSnapshot(credential('api'), 'mm-admin-test', { now: NOW }))

    expect(error).toBeInstanceOf(ProviderRequestError)
    expect((error as ProviderRequestError).kind).toBe('unavailable')
  })

  it('rejects malformed success responses and invalid JSON', async () => {
    mockResponses({ '/v1/admin/balance': { status: 200, body: { currency: 'CNY' } } })
    await expect(
      fetchCredentialSnapshot(credential('api'), 'mm-admin-test', { now: NOW }),
    ).rejects.toThrow(/available_amount/)

    mockResponses({ '/v1/admin/balance': { status: 200, body: 'not json', raw: true } })
    await expect(
      fetchCredentialSnapshot(credential('api'), 'mm-admin-test', { now: NOW }),
    ).rejects.toThrow(/invalid JSON/)
  })
})
