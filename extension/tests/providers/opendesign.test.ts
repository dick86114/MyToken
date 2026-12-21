import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Credential } from '../../src/domain/types'
import { capabilitiesFor, PROVIDER_ORDER, PROVIDERS } from '../../src/domain/capabilities'
import { fetchCredentialSnapshot } from '../../src/providers/registry'
import { ProviderRequestError } from '../../src/providers/http'

const NOW = new Date('2026-12-16T08:09:10Z')

const EXPECTED_UNAUTHORIZED_MESSAGE =
  'OpenDesign：Control Key 无效或已失效（在 OpenDesign 桌面客户端登出或重新登录会使旧 Key 失效）；请重新登录桌面客户端并从 ~/.amr/config.json 复制新的 vela_ctrl_ 开头 Control Key 更新凭证'

const credential = (metadata: Record<string, string> = {}): Credential => ({
  id: '55555555-5555-4555-8555-555555555555',
  name: 'OpenDesign',
  providerId: 'opendesign',
  credentialKind: 'apiKey',
  isEnabled: true,
  sortOrder: 0,
  metadata,
  keySuffix: 'test',
})

interface MockResponse {
  status: number
  body: unknown
  headers?: Record<string, string>
  raw?: boolean
}

interface RecordedCall {
  path: string
  headers: Headers
}

function mockResponses(responses: Record<string, MockResponse>): RecordedCall[] {
  const calls: RecordedCall[] = []
  globalThis.fetch = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = new URL(typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url)
    calls.push({ path: url.pathname, headers: new Headers(init?.headers as HeadersInit | undefined) })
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

const preflightBoth = {
  schemaVersion: 1,
  workspaceId: 'ws-auto-1',
  workspaceMemberId: 'wm-1',
  balanceUsd: '0.6375',
  funding: 'wallet',
  codingPlan: {
    workspaceId: 'ws-auto-1',
    eligible: true,
    tier: 'go',
    windows: [
      {
        policyId: 'p1',
        durationSeconds: 18000,
        resetMode: 'anchored_recurring',
        usedCredits: '5000',
        limitCredits: '50000',
        remainingCredits: '45000',
        windowStart: '2026-12-16T00:00:00.000Z',
        resetsAt: '2026-12-16T05:00:00.000Z',
      },
      {
        policyId: 'p2',
        durationSeconds: 604800,
        resetMode: 'anchored_recurring',
        usedCredits: '120000',
        limitCredits: '2200000',
        remainingCredits: '2080000',
        windowStart: '2026-12-15T00:00:00.000Z',
        resetsAt: '2026-12-22T00:00:00.000Z',
      },
    ],
  },
}

function defaultRoutes(): Record<string, MockResponse> {
  return {
    '/api/v1/workspaces/current': { status: 200, body: { activeWorkspaceId: 'ws-auto-1' } },
    '/api/v1/workspaces/ws-auto-1/billing/preflight': { status: 200, body: preflightBoth },
    '/api/v1/billing/summary': {
      status: 200,
      body: { creditsPerUsd: 10000, membershipTier: 'go', subscriptionStatus: 'active' },
    },
  }
}

beforeEach(() => {
  vi.restoreAllMocks()
})

afterEach(() => {
  vi.restoreAllMocks()
})

describe('OpenDesign capability definition', () => {
  it('registers opendesign last with a single apiKey credential and no variants', () => {
    expect(PROVIDER_ORDER.indexOf('opendesign')).toBeGreaterThan(
        PROVIDER_ORDER.indexOf('minimax'),
      )
      expect(PROVIDER_ORDER[PROVIDER_ORDER.length - 1]).toBe('grsai')
    const definition = PROVIDERS.opendesign
    expect(definition.credentialKinds).toEqual(['apiKey'])
    expect(definition.defaultBaseURL).toBe('https://amr-api.open-design.ai')
    expect(definition.variants).toBeUndefined()
    expect(definition.siteHosts).toEqual(['open-design.ai'])
    expect(definition.hasBalanceWarning).toBe(true)
    expect(capabilitiesFor('opendesign')).toEqual({
      fiveHour: true,
      weekly: true,
      balance: true,
      remainingQuota: true,
      resetTime: true,
    })
    const secretField = definition.fields.find((field) => field.key === 'secret')
    expect(secretField?.label).toBe('Control Key')
    expect(secretField?.hint).toContain('open-design.ai/cloud/api-keys')
    expect(secretField?.hint).toContain('vela_ctrl_')
    // 联调纠偏：Control Key 来自桌面客户端，网页 api-keys 页发的是查不了用量的 API Key。
    expect(secretField?.hint).toContain('桌面客户端')
    expect(secretField?.hint).toContain('API Key，无法查询用量')
    expect(secretField?.hint).toContain('同一账号')
    // 配置文件路径：主目录 ~/.amr/config.json 与 Windows 路径。
    expect(secretField?.hint).toContain('~/.amr/config.json')
    expect(secretField?.hint).toContain('C:\\Users\\<用户名>\\.amr\\config.json')
    expect(secretField?.hint).toContain('config.json')
    expect(secretField?.hint).toContain('C:\\Users')
    expect(secretField?.hint).toContain('文本编辑器')
    const workspaceField = definition.fields.find((field) => field.key === 'workspaceId')
    expect(workspaceField?.label).toBe('Workspace ID（可选）')
    expect(workspaceField?.placeholder).toBe('留空自动识别')
    expect(workspaceField?.required).toBeFalsy()
    const thresholdField = definition.fields.find((field) => field.key === 'balanceWarningThreshold')
    expect(thresholdField?.label).toContain('USD')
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
    const entry = shared.providers.find((item) => item.providerId === 'opendesign')
    expect(entry).toBeDefined()
    const definition = PROVIDERS.opendesign
    expect(definition.credentialKinds).toEqual(entry?.credentialKinds)
    expect(definition.capabilities).toEqual(entry?.capabilities)
    expect(definition.variants).toBeUndefined()
    expect(entry?.variants).toBeUndefined()
  })
})

describe('OpenDesign adapter', () => {
  it('parses dual windows with USD conversion, balance and browser headers', async () => {
    const calls = mockResponses(defaultRoutes())
    const snapshot = await fetchCredentialSnapshot(credential(), 'vela_ctrl_test-key', { now: NOW })

    expect(snapshot.providerId).toBe('opendesign')
    expect(snapshot.kind).toBe('periodic')
    expect(snapshot.planName).toBe('OpenDesign Go')
    expect(snapshot.statusText).toBe('')
    expect(snapshot.healthStatus).toBe('normal')
    expect(snapshot.metrics.map((metric) => metric.id)).toEqual(['five-hour', 'weekly', 'balance'])

    const fiveHour = snapshot.metrics[0]
    expect(fiveHour.label).toBe('5 小时用量')
    expect(fiveHour.semantic).toBe('usedQuota')
    expect(fiveHour.usedPercent).toBeCloseTo(10, 9)
    expect(fiveHour.currency).toBe('USD')
    expect(fiveHour.resetAt).toBe(1797397200)

    const weekly = snapshot.metrics[1]
    expect(weekly.label).toBe('每周用量')
    expect(weekly.usedPercent).toBeCloseTo((120000 / 2200000) * 100, 9)
    expect(weekly.resetAt).toBe(1797897600)

    const balance = snapshot.metrics[2]
    expect(balance.label).toBe('可用余额')
    expect(balance.semantic).toBe('balance')
    expect(balance.balanceValue).toBeCloseTo(0.6375, 9)
    expect(balance.currency).toBe('USD')

    expect(calls.map((call) => call.path)).toEqual([
      '/api/v1/workspaces/current',
      '/api/v1/workspaces/ws-auto-1/billing/preflight',
      '/api/v1/billing/summary',
    ])
    const headers = calls[0].headers
    expect(headers.get('authorization')).toBe('Bearer vela_ctrl_test-key')
    expect(headers.get('user-agent')).toMatch(/^Mozilla\/5\.0/)
    expect(headers.get('accept')).toContain('application/json')
  })

  it('omits the five-hour window for 7d-only tiers', async () => {
    const routes = defaultRoutes()
    routes['/api/v1/workspaces/ws-auto-1/billing/preflight'] = {
      status: 200,
      body: {
        balanceUsd: '12',
        codingPlan: {
          eligible: true,
          tier: 'plus',
          windows: [
            {
              durationSeconds: 604800,
              usedCredits: '100',
              limitCredits: '2900000',
              remainingCredits: '2899900',
              resetsAt: '2026-12-22T00:00:00Z',
            },
          ],
        },
      },
    }
    routes['/api/v1/billing/summary'] = { status: 200, body: { creditsPerUsd: '10000' } }
    mockResponses(routes)
    const snapshot = await fetchCredentialSnapshot(credential(), 'vela_ctrl_test-key', { now: NOW })
    expect(snapshot.planName).toBe('OpenDesign Go Plus')
    expect(snapshot.metrics.map((metric) => metric.id)).toEqual(['weekly', 'balance'])
    expect(snapshot.metrics[0].usedPercent).toBeCloseTo((100 / 2900000) * 100, 9)
    expect(snapshot.metrics[0].resetAt).toBe(1797897600)
  })

  it('maps non-standard windows to period-* fallback metrics with a manual workspaceId', async () => {
    const calls = mockResponses({
      '/api/v1/workspaces/ws-manual/billing/preflight': {
        status: 200,
        body: {
          balanceUsd: '1.5',
          codingPlan: {
            eligible: true,
            tier: 'max',
            windows: [
              {
                durationSeconds: 2592000,
                usedCredits: '500',
                limitCredits: '1000',
                remainingCredits: '500',
                resetsAt: '2027-01-15T00:00:00.000Z',
              },
            ],
          },
        },
      },
      '/api/v1/billing/summary': { status: 200, body: { creditsPerUsd: 10000 } },
    })
    const snapshot = await fetchCredentialSnapshot(credential({ workspaceId: '  ws-manual  ' }), 'vela_ctrl_test-key', { now: NOW })
    expect(calls.map((call) => call.path)).toEqual([
      '/api/v1/workspaces/ws-manual/billing/preflight',
      '/api/v1/billing/summary',
    ])
    expect(snapshot.planName).toBe('OpenDesign Go Max')
    const period = snapshot.metrics.find((metric) => metric.id === 'period-2592000')
    expect(period?.label).toBe('30 天用量')
    expect(period?.usedPercent).toBeCloseTo(50, 9)
    expect(period?.resetAt).toBe(1799971200)
  })

  it('reports over-quota usage above 100% and critical health', async () => {
    mockResponses({
      '/api/v1/workspaces/current': { status: 200, body: { activeWorkspaceId: 'ws-over' } },
      '/api/v1/workspaces/ws-over/billing/preflight': {
        status: 200,
        body: {
          balanceUsd: '0',
          codingPlan: {
            eligible: true,
            tier: 'go',
            windows: [
              {
                durationSeconds: 18000,
                usedCredits: '60000',
                limitCredits: '50000',
                remainingCredits: '0',
                resetsAt: '2026-12-16T05:00:00.000Z',
              },
            ],
          },
        },
      },
      '/api/v1/billing/summary': { status: 200, body: { creditsPerUsd: 10000 } },
    })
    const snapshot = await fetchCredentialSnapshot(credential(), 'vela_ctrl_test-key', { now: NOW })
    const fiveHour = snapshot.metrics.find((metric) => metric.id === 'five-hour')
    expect(fiveHour?.usedPercent).toBeCloseTo(120, 9)
    expect(snapshot.metrics.map((metric) => metric.id)).toEqual(['five-hour'])
    expect(snapshot.healthStatus).toBe('critical')
  })

  it('keeps zero wallet balance out of metrics and health when Coding Plan windows are active', async () => {
    mockResponses({
      '/api/v1/workspaces/current': { status: 200, body: { activeWorkspaceId: 'ws-zero' } },
      '/api/v1/workspaces/ws-zero/billing/preflight': {
        status: 200,
        body: {
          balanceUsd: '0',
          codingPlan: {
            eligible: true,
            tier: 'go',
            windows: [
              {
                durationSeconds: 18000,
                usedCredits: '25000',
                limitCredits: '50000',
                remainingCredits: '25000',
                resetsAt: '2026-12-16T05:00:00.000Z',
              },
              {
                durationSeconds: 604800,
                usedCredits: '300000',
                limitCredits: '1000000',
                remainingCredits: '700000',
                resetsAt: '2026-12-22T00:00:00.000Z',
              },
            ],
          },
        },
      },
      '/api/v1/billing/summary': { status: 200, body: { creditsPerUsd: 10000 } },
    })
    const snapshot = await fetchCredentialSnapshot(credential({ workspaceId: 'ws-zero' }), 'vela_ctrl_test-key', { now: NOW })
    expect(snapshot.metrics.map((metric) => metric.id)).toEqual(['five-hour', 'weekly'])
    expect(snapshot.metrics[0].usedPercent).toBeCloseTo(50, 9)
    expect(snapshot.metrics[1].usedPercent).toBeCloseTo(30, 9)
    expect(snapshot.statusText).toBe('')
    expect(snapshot.healthStatus).toBe('normal')
  })

  it('keeps critical health for zero wallet balance when no Coding Plan windows are active', async () => {
    mockResponses({
      '/api/v1/workspaces/ws-zero-ineligible/billing/preflight': {
        status: 200,
        body: {
          balanceUsd: '0',
          codingPlan: {
            eligible: false,
            tier: 'go',
            windows: [
              { durationSeconds: 18000, usedCredits: '0', limitCredits: '50000', remainingCredits: '50000' },
            ],
          },
        },
      },
      '/api/v1/billing/summary': { status: 200, body: { creditsPerUsd: 10000 } },
    })
    const snapshot = await fetchCredentialSnapshot(credential({ workspaceId: 'ws-zero-ineligible' }), 'vela_ctrl_test-key', { now: NOW })
    expect(snapshot.statusText).toBe('Coding Plan 未开通或不可用')
    expect(snapshot.metrics.map((metric) => metric.id)).toEqual(['balance'])
    expect(snapshot.metrics[0].balanceValue).toBeCloseTo(0, 9)
    expect(snapshot.healthStatus).toBe('critical')
  })

  it('surfaces ineligible coding plans explicitly instead of zero-child progress', async () => {
    mockResponses({
      '/api/v1/workspaces/ws-false/billing/preflight': {
        status: 200,
        body: {
          balanceUsd: '3.25',
          codingPlan: {
            eligible: false,
            tier: 'go',
            windows: [
              { durationSeconds: 18000, usedCredits: '0', limitCredits: '50000', remainingCredits: '50000' },
            ],
          },
        },
      },
      '/api/v1/billing/summary': { status: 200, body: { creditsPerUsd: 10000 } },
    })
    const snapshot = await fetchCredentialSnapshot(credential({ workspaceId: 'ws-false' }), 'vela_ctrl_test-key', { now: NOW })
    expect(snapshot.statusText).toBe('Coding Plan 未开通或不可用')
    expect(snapshot.planName).toBe('OpenDesign Go')
    expect(snapshot.metrics.map((metric) => metric.id)).toEqual(['balance'])
    expect(snapshot.healthStatus).toBe('normal')
  })

  it('marks low balance as warning with a threshold metadata', async () => {
    mockResponses(defaultRoutes())
    const snapshot = await fetchCredentialSnapshot(
      credential({ balanceWarningThreshold: '5' }),
      'vela_ctrl_test-key',
      { now: NOW },
    )
    expect(snapshot.healthStatus).toBe('warning')
  })

  it('errors when creditsPerUsd is missing or non-positive instead of guessing', async () => {
    for (const body of [{}, { creditsPerUsd: 0 }, { creditsPerUsd: '-5' }]) {
      const routes = defaultRoutes()
      routes['/api/v1/billing/summary'] = { status: 200, body }
      mockResponses(routes)
      const error = await capture(
        fetchCredentialSnapshot(credential(), 'vela_ctrl_test-key', { now: NOW }),
      )
      expect(error).toBeInstanceOf(Error)
      expect((error as Error).message).toMatch(/invalid/)
    }
  })

  it('maps 401/402/404/429/5xx and malformed payloads', async () => {
    const statusCases: Array<{
      status: number
      headers?: Record<string, string>
      raw?: string
      check: (error: unknown) => void
    }> = [
      {
        status: 401,
        check: (error) => {
          expect(error).toBeInstanceOf(ProviderRequestError)
          expect((error as ProviderRequestError).kind).toBe('unauthorized')
          expect((error as Error).message).toBe(EXPECTED_UNAUTHORIZED_MESSAGE)
        },
      },
      {
        status: 403,
        check: (error) => {
          expect(error).toBeInstanceOf(ProviderRequestError)
          expect((error as ProviderRequestError).kind).toBe('unauthorized')
          expect((error as Error).message).toBe(EXPECTED_UNAUTHORIZED_MESSAGE)
        },
      },
      {
        status: 402,
        check: (error) => {
          expect(error).toBeInstanceOf(Error)
          expect(error).not.toBeInstanceOf(ProviderRequestError)
          expect((error as Error).message).toContain('402')
          expect((error as Error).message).toContain('额度')
        },
      },
      {
        status: 404,
        check: (error) => {
          expect(error).toBeInstanceOf(Error)
          expect(error).not.toBeInstanceOf(ProviderRequestError)
          expect((error as Error).message).toContain('Workspace ID')
        },
      },
      {
        status: 429,
        headers: { 'Retry-After': '3' },
        check: (error) => {
          expect(error).toBeInstanceOf(ProviderRequestError)
          expect((error as ProviderRequestError).kind).toBe('rate_limited')
          expect((error as ProviderRequestError).retryAfterSeconds).toBe(3)
        },
      },
      {
        status: 503,
        check: (error) => {
          expect(error).toBeInstanceOf(ProviderRequestError)
          expect((error as ProviderRequestError).kind).toBe('unavailable')
        },
      },
      {
        status: 200,
        raw: 'not-json',
        check: (error) => {
          expect(error).toBeInstanceOf(ProviderRequestError)
          expect((error as ProviderRequestError).kind).toBe('invalid')
        },
      },
    ]
    for (const testCase of statusCases) {
      const routes = defaultRoutes()
      routes['/api/v1/workspaces/ws-auto-1/billing/preflight'] = testCase.raw
        ? { status: testCase.status, body: testCase.raw, raw: true, headers: testCase.headers }
        : { status: testCase.status, body: {}, headers: testCase.headers }
      mockResponses(routes)
      const error = await capture(
        fetchCredentialSnapshot(credential(), 'vela_ctrl_test-key', { now: NOW }),
      )
      testCase.check(error)
    }
  })

  it('rejects invalid credentials and unknown metadata keys', async () => {
    mockResponses({})
    const cases: Array<[Credential, string]> = [
      [credential(), '   '],
      [credential(), 'sk-not-a-control-key'],
      [{ ...credential(), credentialKind: 'bearerAPIKey' }, 'vela_ctrl_test-key'],
      [{ ...credential(), providerId: 'minimax' }, 'vela_ctrl_test-key'],
      [credential({ unknownKey: 'x' }), 'vela_ctrl_test-key'],
    ]
    for (const [cred, secret] of cases) {
      const error = await capture(fetchCredentialSnapshot(cred, secret, { now: NOW }))
      expect(error).toBeInstanceOf(Error)
    }
    const prefixError = await capture(fetchCredentialSnapshot(credential(), 'sk-wrong', { now: NOW }))
    expect((prefixError as Error).message).toContain('vela_ctrl_')
  })

  it('accepts the vela_ctrl_ prefix case-insensitively', async () => {
    mockResponses(defaultRoutes())
    const snapshot = await fetchCredentialSnapshot(credential(), 'VELA_CTRL_upper-key', { now: NOW })
    expect(snapshot.planName).toBe('OpenDesign Go')
  })

  it('guides manual workspace entry when auto resolution fails', async () => {
    mockResponses({ '/api/v1/workspaces/current': { status: 200, body: {} } })
    const hint = await capture(fetchCredentialSnapshot(credential(), 'vela_ctrl_test-key', { now: NOW }))
    expect((hint as Error).message).toContain('Workspace ID')

    mockResponses({ '/api/v1/workspaces/current': { status: 401, body: {} } })
    const unauthorized = await capture(
      fetchCredentialSnapshot(credential(), 'vela_ctrl_test-key', { now: NOW }),
    )
    expect(unauthorized).toBeInstanceOf(ProviderRequestError)
    expect((unauthorized as ProviderRequestError).kind).toBe('unauthorized')
    expect((unauthorized as Error).message).toBe(EXPECTED_UNAUTHORIZED_MESSAGE)

    mockResponses({ '/api/v1/workspaces/current': { status: 403, body: {} } })
    const forbidden = await capture(
      fetchCredentialSnapshot(credential(), 'vela_ctrl_test-key', { now: NOW }),
    )
    expect(forbidden).toBeInstanceOf(ProviderRequestError)
    expect((forbidden as ProviderRequestError).kind).toBe('unauthorized')
    expect((forbidden as Error).message).toBe(EXPECTED_UNAUTHORIZED_MESSAGE)

    mockResponses({ '/api/v1/workspaces/current': { status: 503, body: {} } })
    const unavailable = await capture(
      fetchCredentialSnapshot(credential(), 'vela_ctrl_test-key', { now: NOW }),
    )
    expect(unavailable).toBeInstanceOf(ProviderRequestError)
    expect((unavailable as ProviderRequestError).kind).toBe('unavailable')
  })
})
