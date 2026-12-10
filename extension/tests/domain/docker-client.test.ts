import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  DockerClientError,
  fetchDockerSummary,
  normalizeDockerSummary,
  testDockerConnection,
  triggerDockerRefresh,
} from '../../src/docker/client'

const summary = {
  accounts: [
    {
      id: 'a1b2c3d4-1111-4000-8000-000000000001',
      name: 'GLM Coding',
      providerId: 'glm',
      credentialKind: 'apiKey',
      enabled: true,
      autoPaused: false,
      pauseReason: '',
      cooldownUntil: null,
      keySuffix: '9f2a',
      healthStatus: 'warning',
      kind: 'periodic',
      planName: 'Coding Plan',
      statusText: 'active',
      billingMode: 'subscription',
      subscriptionEndAt: 1800000000,
      fetchedAt: 1796090000,
      lastError: 'Authorization: Bearer sk-leaked-token',
      metadata: { baseURL: 'https://glm.example.com' },
      refreshIntervalSec: 300,
      metrics: [
        {
          id: 'fiveHour',
          label: '5 小时',
          semantic: 'usedQuota',
          usedPercent: 86,
          balanceValue: null,
          value: null,
          currency: '',
          resetAt: 1796100000,
        },
      ],
    },
  ],
  refreshedAt: 1796090000,
}

function mockFetch(status: number, body: unknown): void {
  globalThis.fetch = vi.fn(async () =>
    new Response(JSON.stringify(body), {
      status,
      headers: { 'content-type': 'application/json' },
    }),
  ) as typeof fetch
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('Docker companion client', () => {
  it('normalizes the locked summary DTO and redacts lastError', async () => {
    mockFetch(200, summary)
    const dto = await fetchDockerSummary({ baseUrl: 'https://mytoken.home', token: 'mt_token' })
    const normalized = normalizeDockerSummary(dto)
    expect(normalized.credentials[0]).toMatchObject({ providerId: 'glm', isEnabled: true })
    expect(normalized.snapshots[summary.accounts[0].id].healthStatus).toBe('warning')
    expect(normalized.snapshots[summary.accounts[0].id].lastError).not.toContain('sk-leaked-token')
    expect(normalized.refreshedAt).toBe(1796090000)
  })

  it('maps 401 and 403 scopes to actionable errors', async () => {
    mockFetch(401, { error: 'unauthorized' })
    await expect(
      fetchDockerSummary({ baseUrl: 'https://mytoken.home', token: 'bad' }),
    ).rejects.toMatchObject({ code: 'unauthorized' })

    mockFetch(403, { error: 'insufficient_scope' })
    await expect(
      fetchDockerSummary({ baseUrl: 'https://mytoken.home', token: 'readless' }),
    ).rejects.toMatchObject({ code: 'insufficient_scope' })

    mockFetch(403, { error: 'account_forbidden' })
    await expect(
      triggerDockerRefresh({ baseUrl: 'https://mytoken.home', token: 'scoped' }),
    ).rejects.toMatchObject({ code: 'account_forbidden' })
  })

  it('parses cooldown refresh responses', async () => {
    mockFetch(200, { accepted: false, reason: 'cooldown_active', cooldownRemainingSeconds: 27 })
    const result = await triggerDockerRefresh({ baseUrl: 'https://mytoken.home', token: 'mt_x' })
    expect(result).toEqual({ accepted: false, reason: 'cooldown_active', cooldownRemainingSeconds: 27 })
  })

  it('reports connection failures without throwing through the test helper', async () => {
    globalThis.fetch = vi.fn(async () => {
      throw new TypeError('fetch failed')
    }) as typeof fetch
    const result = await testDockerConnection({ baseUrl: 'https://mytoken.home', token: 'mt_x' })
    expect(result.ok).toBe(false)
    expect(result.code).toBe('network')
    expect(result.error).toContain('无法连接')
  })

  it('rejects non-http base URLs', async () => {
    await expect(
      fetchDockerSummary({ baseUrl: 'ftp://mytoken.home', token: 'mt_x' }),
    ).rejects.toBeInstanceOf(DockerClientError)
  })
})
