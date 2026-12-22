import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Credential } from '../../src/domain/types'
import { capabilitiesFor, PROVIDER_ORDER, PROVIDERS } from '../../src/domain/capabilities'
import { fetchCredentialSnapshot } from '../../src/providers/registry'
import { ProviderRequestError } from '../../src/providers/http'
import { formatCurrency, formatCurrencyExact } from '../../src/domain/health'

const NOW = new Date('2026-12-21T08:09:10Z')
const UNAUTHORIZED_MESSAGE = 'Grsai：API Key 无效或已失效'

const credential = (metadata: Record<string, string> = {}): Credential => ({
  id: '66666666-6666-4666-8666-666666666666',
  name: 'Grsai',
  providerId: 'grsai',
  credentialKind: 'apiKey',
  isEnabled: true,
  sortOrder: 0,
  metadata,
  keySuffix: 'test',
})

interface MockResponse {
  status: number
  body?: unknown
  raw?: boolean
  headers?: Record<string, string>
}

interface RecordedCall {
  method: string
  path: string
  search: URLSearchParams
  headers: Headers
  body: string
}

function mockRoutes(
  routes: Record<string, MockResponse>,
  calls: RecordedCall[] = [],
): RecordedCall[] {
  globalThis.fetch = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = new URL(typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url)
    const method = (init?.method ?? 'GET').toUpperCase()
    calls.push({
      method,
      path: url.pathname,
      search: url.searchParams,
      headers: new Headers(init?.headers as HeadersInit | undefined),
      body: typeof init?.body === 'string' ? init.body : '',
    })
    const match = routes[url.pathname]
    if (!match) return new Response(JSON.stringify({ error: 'not found' }), { status: 404 })
    const body = match.raw ? String(match.body ?? '') : JSON.stringify(match.body ?? {})
    return new Response(body, {
      status: match.status,
      headers: { 'content-type': 'application/json', ...(match.headers ?? {}) },
    })
  }) as typeof fetch
  return calls
}

function capture(promise: Promise<unknown>): Promise<unknown> {
  return promise.catch((error: unknown) => error)
}

function defaultRoutes(overrides: Partial<Record<string, MockResponse>> = {}): Record<string, MockResponse> {
  return {
    '/client/common/getCredits': {
      status: 200,
      body: { code: 0, data: { credits: 3800 }, msg: 'success' },
    },
    '/client/openapi/getAPIKeyCredits': {
      status: 200,
      body: { code: 0, data: { createTime: 1797860256, credits: 0, expireTime: 0, type: 0 }, msg: 'success' },
    },
    ...overrides,
  }
}

beforeEach(() => {
  vi.restoreAllMocks()
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe('Grsai capability definition', () => {
  it('registers grsai last with a single apiKey credential and credit balance capability', () => {
    expect(PROVIDER_ORDER[PROVIDER_ORDER.length - 1]).toBe('grsai')
    const definition = PROVIDERS.grsai
    expect(definition.credentialKinds).toEqual(['apiKey'])
    expect(definition.defaultBaseURL).toBe('https://api.grsai.com')
    expect(definition.variants).toBeUndefined()
    expect(definition.siteHosts).toEqual(['grsai.com'])
    expect(definition.hasBalanceWarning).toBe(true)
    expect(capabilitiesFor('grsai')).toEqual({
      fiveHour: false,
      weekly: false,
      balance: true,
      remainingQuota: false,
      resetTime: false,
    })
    const secretField = definition.fields.find((field) => field.key === 'secret')
    expect(secretField?.label).toBe('API Key')
    expect(secretField?.hint).toContain('https://grsai.com/dashboard/api-keys')
    expect(secretField?.hint).toContain('API Keys')
    const thresholdField = definition.fields.find((field) => field.key === 'balanceWarningThreshold')
    expect(thresholdField?.label).toContain('积分')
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
        variants?: unknown
        capabilities: Record<string, boolean>
      }>
    }
    const entry = shared.providers.find((item) => item.providerId === 'grsai')
    expect(entry).toBeDefined()
    const definition = PROVIDERS.grsai
    expect(definition.credentialKinds).toEqual(entry?.credentialKinds)
    expect(definition.capabilities).toEqual(entry?.capabilities)
    expect(definition.variants).toBeUndefined()
    expect(entry?.variants).toBeUndefined()
  })
})

describe('Grsai adapter', () => {
  it('reads account credits with query auth and reports only balance for type 0 keys', async () => {
    const calls = mockRoutes(
      defaultRoutes({
        '/client/common/getCredits': {
          status: 200,
          body: { code: '0', data: { credits: '3800' }, msg: 'success' },
        },
        '/client/openapi/getAPIKeyCredits': {
          status: 200,
          body: { code: '0', data: { createTime: '1797860256', credits: '0', expireTime: '0', type: '0' }, msg: 'success' },
        },
      }),
    )
    const secret = 'sk-test+key/with&special=1'
    const snapshot = await fetchCredentialSnapshot(credential(), secret, { now: NOW })

    expect(snapshot.providerId).toBe('grsai')
    expect(snapshot.kind).toBe('balance')
    expect(snapshot.planName).toBe('Grsai')
    expect(snapshot.statusText).toBe('')
    expect(snapshot.allowedModels).toEqual([])
    expect(snapshot.healthStatus).toBe('normal')
    expect(snapshot.metrics.map((metric) => metric.id)).toEqual(['balance'])
    const balance = snapshot.metrics[0]
    expect(balance.label).toBe('剩余积分')
    expect(balance.semantic).toBe('balance')
    expect(balance.balanceValue).toBe(3800)
    expect(balance.usedPercent).toBeNull()
    expect(balance.value).toBeNull()
    expect(balance.currency).toBe('积分')
    expect(balance.resetAt).toBeNull()

    expect(calls[0].method).toBe('GET')
    expect(calls[0].path).toBe('/client/common/getCredits')
    expect(calls[0].search.get('apikey')).toBe(secret)
    expect(calls[0].headers.get('accept')).toBe('application/json')
    expect(calls[1].method).toBe('POST')
    expect(calls[1].path).toBe('/client/openapi/getAPIKeyCredits')
    expect(calls[1].headers.get('accept')).toBe('application/json')
    expect(calls[1].headers.get('content-type')).toBe('application/json')
    expect(JSON.parse(calls[1].body)).toEqual({ apiKey: secret })
  })

  it('adds key-remaining only for type 1 limited keys', async () => {
    mockRoutes(
      defaultRoutes({
        '/client/common/getCredits': {
          status: 200,
          body: { code: 0, data: { credits: 50000 }, msg: 'success' },
        },
        '/client/openapi/getAPIKeyCredits': {
          status: 200,
          body: { code: 0, data: { createTime: 1797860256, credits: 1200, expireTime: 1799999999, type: 1 }, msg: 'success' },
        },
      }),
    )
    const snapshot = await fetchCredentialSnapshot(credential(), 'sk-test', { now: NOW })

    expect(snapshot.healthStatus).toBe('normal')
    expect(snapshot.metrics.map((metric) => metric.id)).toEqual(['balance', 'key-remaining'])
    const keyRemaining = snapshot.metrics[1]
    expect(keyRemaining.label).toBe('本 Key 剩余积分')
    expect(keyRemaining.semantic).toBe('value')
    expect(keyRemaining.value).toBe(1200)
    expect(keyRemaining.balanceValue).toBeNull()
    expect(keyRemaining.usedPercent).toBeNull()
    expect(keyRemaining.currency).toBe('积分')
  })

  it('keeps raw credit values for thresholds while presenting compact credits', async () => {
    mockRoutes(
      defaultRoutes({
        '/client/common/getCredits': {
          status: 200,
          body: { code: 0, data: { credits: 30301762 }, msg: 'success' },
        },
        '/client/openapi/getAPIKeyCredits': {
          status: 200,
          body: { code: 0, data: { type: 1, credits: 1234 }, msg: 'success' },
        },
      }),
    )
    const snapshot = await fetchCredentialSnapshot(
      credential({ balanceWarningThreshold: '30301763' }),
      'sk-test',
      { now: NOW },
    )
    expect(snapshot.healthStatus).toBe('warning')
    const [balance, keyRemaining] = snapshot.metrics
    expect(balance.balanceValue).toBe(30301762)
    expect(formatCurrency(balance.balanceValue ?? 0, balance.currency)).toBe('30.3M')
    expect(formatCurrencyExact(balance.balanceValue ?? 0, balance.currency)).toBe(
      '30,301,762 积分',
    )
    expect(keyRemaining.value).toBe(1234)
    expect(formatCurrency(keyRemaining.value ?? 0, keyRemaining.currency)).toBe('1.2k')
  })

  it('marks zero account credits and exhausted limited keys as critical', async () => {
    mockRoutes(
      defaultRoutes({
        '/client/common/getCredits': { status: 200, body: { code: 0, data: { credits: 0 }, msg: 'success' } },
      }),
    )
    const zeroAccount = await fetchCredentialSnapshot(credential(), 'sk-test', { now: NOW })
    expect(zeroAccount.healthStatus).toBe('critical')
    expect(zeroAccount.metrics[0].balanceValue).toBe(0)

    mockRoutes(
      defaultRoutes({
        '/client/common/getCredits': { status: 200, body: { code: 0, data: { credits: 50000 }, msg: 'success' } },
        '/client/openapi/getAPIKeyCredits': {
          status: 200,
          body: { code: 0, data: { type: 1, credits: 0 }, msg: 'success' },
        },
      }),
    )
    const exhaustedKey = await fetchCredentialSnapshot(credential(), 'sk-test', { now: NOW })
    expect(exhaustedKey.healthStatus).toBe('critical')
    expect(exhaustedKey.metrics[1].value).toBe(0)
  })

  it('warns when account or key credits fall below balanceWarningThreshold', async () => {
    mockRoutes(
      defaultRoutes({
        '/client/common/getCredits': { status: 200, body: { code: 0, data: { credits: 3800 }, msg: 'success' } },
      }),
    )
    const accountWarning = await fetchCredentialSnapshot(
      credential({ balanceWarningThreshold: '5000' }),
      'sk-test',
      { now: NOW },
    )
    expect(accountWarning.healthStatus).toBe('warning')

    mockRoutes(
      defaultRoutes({
        '/client/common/getCredits': { status: 200, body: { code: 0, data: { credits: 6000 }, msg: 'success' } },
        '/client/openapi/getAPIKeyCredits': {
          status: 200,
          body: { code: 0, data: { type: 1, credits: 1200 }, msg: 'success' },
        },
      }),
    )
    const keyWarning = await fetchCredentialSnapshot(
      credential({ balanceWarningThreshold: '5000' }),
      'sk-test',
      { now: NOW },
    )
    expect(keyWarning.healthStatus).toBe('warning')
  })

  it('degrades to the account balance when the auxiliary endpoint fails without auth error', async () => {
    const failures: MockResponse[] = [
      { status: 500, body: {} },
      { status: 200, body: { code: 5001, data: null, msg: 'temporary failure' } },
      { status: 200, raw: true, body: 'not-json' },
      { status: 200, body: { code: 0, data: { type: 1 }, msg: 'success' } },
    ]
    for (const failure of failures) {
      mockRoutes(defaultRoutes({ '/client/openapi/getAPIKeyCredits': failure }))
      const snapshot = await fetchCredentialSnapshot(credential(), 'sk-test', { now: NOW })
      expect(snapshot.metrics.map((metric) => metric.id)).toEqual(['balance'])
      expect(snapshot.healthStatus).toBe('normal')
    }
  })

  it('keeps invalid keys on the auxiliary endpoint unauthorized', async () => {
    mockRoutes(
      defaultRoutes({
        '/client/openapi/getAPIKeyCredits': {
          status: 200,
          body: { code: -1, data: null, msg: 'apikey不存在' },
        },
      }),
    )
    const error = await capture(fetchCredentialSnapshot(credential(), 'sk-test', { now: NOW }))
    expect(error).toBeInstanceOf(ProviderRequestError)
    expect((error as ProviderRequestError).kind).toBe('unauthorized')
    expect((error as Error).message).toBe(UNAUTHORIZED_MESSAGE)
  })

  it('maps invalid key envelopes and HTTP 401/403 to unauthorized without leaking the key', async () => {
    for (const message of ['apikey not found', 'apikey不存在', 'APIKEY NOT FOUND', 'APIKEY 已失效']) {
      mockRoutes(
        defaultRoutes({
          '/client/common/getCredits': {
            status: 200,
            body: { code: -1, data: null, msg: message },
          },
        }),
      )
      const secret = 'sk-very-secret-grsai'
      const error = await capture(fetchCredentialSnapshot(credential(), secret, { now: NOW }))
      expect(error).toBeInstanceOf(ProviderRequestError)
      expect((error as ProviderRequestError).kind).toBe('unauthorized')
      expect((error as Error).message).toBe(UNAUTHORIZED_MESSAGE)
      expect((error as Error).message).not.toContain(secret)
    }

    for (const status of [401, 403]) {
      mockRoutes(defaultRoutes({ '/client/common/getCredits': { status, body: {} } }))
      const error = await capture(fetchCredentialSnapshot(credential(), 'sk-test', { now: NOW }))
      expect(error).toBeInstanceOf(ProviderRequestError)
      expect((error as ProviderRequestError).kind).toBe('unauthorized')
      expect((error as Error).message).toBe(UNAUTHORIZED_MESSAGE)
    }
  })

  it('maps other business errors to a sanitized provider message and truncates long messages', async () => {
    const secret = 'sk-very-secret-grsai'
    mockRoutes(
      defaultRoutes({
        '/client/common/getCredits': {
          status: 200,
          body: { code: 5001, data: null, msg: `quota busy for ${secret}` },
        },
      }),
    )
    const error = await capture(fetchCredentialSnapshot(credential(), secret, { now: NOW }))
    expect(error).toBeInstanceOf(Error)
    expect(error).not.toBeInstanceOf(ProviderRequestError)
    const message = (error as Error).message
    expect(message).toContain('Grsai：')
    expect(message).toContain('quota busy')
    expect(message).toContain('***')
    expect(message).not.toContain(secret)

    const longMessage = '超长错误信息'.repeat(80)
    mockRoutes(
      defaultRoutes({
        '/client/common/getCredits': {
          status: 200,
          body: { code: 5001, data: null, msg: longMessage },
        },
      }),
    )
    const truncated = await capture(fetchCredentialSnapshot(credential(), 'sk-test', { now: NOW }))
    expect((truncated as Error).message.endsWith('…')).toBe(true)
    expect(Array.from((truncated as Error).message).length).toBeLessThanOrEqual(207)
  })

  it('maps malformed payloads and HTTP 429/5xx to typed failures', async () => {
    const invalidBodies: MockResponse[] = [
      { status: 200, raw: true, body: 'not-json' },
      { status: 200, body: 'string' },
      { status: 200, body: { code: 0, data: null, msg: 'success' } },
      { status: 200, body: { code: 0, msg: 'success' } },
      { status: 200, body: { code: 0, data: {}, msg: 'success' } },
      { status: 200, body: { code: 0, data: { credits: 'abc' }, msg: 'success' } },
    ]
    for (const response of invalidBodies) {
      mockRoutes(defaultRoutes({ '/client/common/getCredits': response }))
      const error = await capture(fetchCredentialSnapshot(credential(), 'sk-test', { now: NOW }))
      expect(error).toBeInstanceOf(ProviderRequestError)
      expect((error as ProviderRequestError).kind).toBe('invalid')
    }

    mockRoutes(
      defaultRoutes({
        '/client/common/getCredits': {
          status: 429,
          headers: { 'Retry-After': '7' },
          body: {},
        },
      }),
    )
    const limited = await capture(fetchCredentialSnapshot(credential(), 'sk-test', { now: NOW }))
    expect(limited).toBeInstanceOf(ProviderRequestError)
    expect((limited as ProviderRequestError).kind).toBe('rate_limited')
    expect((limited as ProviderRequestError).retryAfterSeconds).toBe(7)

    mockRoutes(defaultRoutes({ '/client/common/getCredits': { status: 503, body: {} } }))
    const unavailable = await capture(fetchCredentialSnapshot(credential(), 'sk-test', { now: NOW }))
    expect(unavailable).toBeInstanceOf(ProviderRequestError)
    expect((unavailable as ProviderRequestError).kind).toBe('unavailable')
  })

  it('rejects invalid credentials and unknown metadata while accepting non-sk keys', async () => {
    mockRoutes(defaultRoutes())
    const rejected: Array<[Credential, string]> = [
      [credential(), '   '],
      [{ ...credential(), credentialKind: 'bearerAPIKey' }, 'sk-test'],
      [{ ...credential(), providerId: 'deepseek' }, 'sk-test'],
      [credential({ unknownKey: 'x' }), 'sk-test'],
      [credential({ balanceWarningThreshold: '-1' }), 'sk-test'],
    ]
    for (const [cred, secret] of rejected) {
      const error = await capture(fetchCredentialSnapshot(cred, secret, { now: NOW }))
      expect(error).toBeInstanceOf(Error)
    }
    const snapshot = await fetchCredentialSnapshot(credential(), 'plain-grsai-key', { now: NOW })
    expect(snapshot.metrics.map((metric) => metric.id)).toEqual(['balance'])
  })
})
