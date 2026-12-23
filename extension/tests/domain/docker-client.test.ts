import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  DockerClientError,
  confirmedInsecureHttp,
  dockerConnectionSettings,
  fetchDockerSummary,
  isInsecureHttpUrl,
  normalizeBaseUrl,
  normalizeDockerSummary,
  sanitizeDockerSettingsPatch,
  testDockerConnection,
  triggerDockerRefresh,
} from '../../src/docker/client'
import { clearMemoryStorage, loadConfig, updateSettings } from '../../src/storage/localStore'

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

describe('Docker plain-HTTP confirmation', () => {
  it('normalizes only absolute http(s) URLs without credentials, queries or fragments', () => {
    expect(normalizeBaseUrl('  https://mytoken.home/  ')).toBe('https://mytoken.home')
    expect(normalizeBaseUrl('http://192.168.1.20:8080')).toBe('http://192.168.1.20:8080')
    expect(normalizeBaseUrl('https://mytoken.home/api')).toBe('https://mytoken.home/api')
    for (const bad of [
      'ftp://mytoken.home',
      'file:///tmp/x',
      'javascript:alert(1)',
      'not a url',
      'https://user:pass@mytoken.home',
      'https://mytoken.home/?a=1',
      'https://mytoken.home/#x',
    ]) {
      expect(() => normalizeBaseUrl(bad)).toThrow(DockerClientError)
    }
  })

  it('detects plain HTTP URLs', () => {
    expect(isInsecureHttpUrl('http://mytoken.home:8080/')).toBe(true)
    expect(isInsecureHttpUrl('HTTP://MYTOKEN.HOME')).toBe(true)
    expect(isInsecureHttpUrl('https://mytoken.home')).toBe(false)
    expect(isInsecureHttpUrl('')).toBe(false)
    expect(isInsecureHttpUrl('ftp://mytoken.home')).toBe(false)
  })

  it('rejects http:// requests until the user explicitly confirms', async () => {
    const fetchSpy = vi.fn(async () =>
      new Response(JSON.stringify(summary), {
        status: 200,
        headers: { 'content-type': 'application/json' },
      }),
    )
    globalThis.fetch = fetchSpy as unknown as typeof fetch

    await expect(
      fetchDockerSummary({ baseUrl: 'http://mytoken.home:8080', token: 'mt_x' }),
    ).rejects.toMatchObject({ code: 'insecure_http' })
    const result = await testDockerConnection({
      baseUrl: 'http://mytoken.home:8080',
      token: 'mt_x',
    })
    expect(result).toMatchObject({ ok: false, code: 'insecure_http' })
    expect(result.error).toContain('明文 HTTP')
    expect(fetchSpy).not.toHaveBeenCalled()

    // A truthy flag bound to a different URL does not bypass confirmation.
    await expect(
      fetchDockerSummary({
        baseUrl: 'http://other.home:8080',
        token: 'mt_x',
        allowInsecureLocalHttp: false,
      }),
    ).rejects.toMatchObject({ code: 'insecure_http' })
    expect(fetchSpy).not.toHaveBeenCalled()
  })

  it('allows http:// once allowInsecureLocalHttp is true', async () => {
    mockFetch(200, summary)
    const dto = await fetchDockerSummary({
      baseUrl: 'http://mytoken.home:8080/',
      token: 'mt_x',
      allowInsecureLocalHttp: true,
    })
    expect(dto.accounts).toHaveLength(1)
    expect(globalThis.fetch).toHaveBeenCalledWith(
      'http://mytoken.home:8080/api/v1/summary',
      expect.objectContaining({ method: 'GET' }),
    )
  })

  it('keeps https working without confirmation and binds confirmed flags to http URLs', () => {
    expect(confirmedInsecureHttp('http://mytoken.home:8080', true)).toBe(true)
    expect(confirmedInsecureHttp('http://mytoken.home:8080', false)).toBe(false)
    expect(confirmedInsecureHttp('https://mytoken.home', true)).toBe(false)
    expect(dockerConnectionSettings(' http://mytoken.home:8080/ ', true)).toEqual({
      dockerBaseUrl: 'http://mytoken.home:8080',
      allowInsecureLocalHttp: true,
    })
    expect(dockerConnectionSettings('http://mytoken.home:8080', false)).toEqual({
      dockerBaseUrl: 'http://mytoken.home:8080',
      allowInsecureLocalHttp: false,
    })
    expect(dockerConnectionSettings('https://mytoken.home/', true)).toEqual({
      dockerBaseUrl: 'https://mytoken.home',
      allowInsecureLocalHttp: false,
    })
  })

  it('resets plain-HTTP confirmation when settings change the Docker endpoint', () => {
    const current = { dockerBaseUrl: 'http://mytoken.home:8080', allowInsecureLocalHttp: true }
    expect(
      sanitizeDockerSettingsPatch(current, {
        dockerBaseUrl: 'http://other.home:8080',
        allowInsecureLocalHttp: true,
      }),
    ).toEqual({ dockerBaseUrl: 'http://other.home:8080', allowInsecureLocalHttp: false })
    expect(
      sanitizeDockerSettingsPatch(current, { dockerBaseUrl: 'https://mytoken.home' }),
    ).toEqual({ dockerBaseUrl: 'https://mytoken.home', allowInsecureLocalHttp: false })
    // An unchanged endpoint keeps its persisted confirmation.
    expect(sanitizeDockerSettingsPatch(current, { dockerBaseUrl: 'http://mytoken.home:8080/' })).toEqual(
      { dockerBaseUrl: 'http://mytoken.home:8080' },
    )
    expect(
      sanitizeDockerSettingsPatch(current, {
        dockerBaseUrl: 'http://mytoken.home:8080',
        allowInsecureLocalHttp: false,
      }),
    ).toEqual({ dockerBaseUrl: 'http://mytoken.home:8080', allowInsecureLocalHttp: false })
    expect(sanitizeDockerSettingsPatch(current, {})).toEqual({})
  })

  it('persists the confirmed flag in extension settings', async () => {
    clearMemoryStorage()
    await updateSettings(dockerConnectionSettings('http://mytoken.home:8080', true))
    const config = await loadConfig()
    expect(config.settings.dockerBaseUrl).toBe('http://mytoken.home:8080')
    expect(config.settings.allowInsecureLocalHttp).toBe(true)

    await updateSettings({ dockerBaseUrl: 'http://other.home:8080', allowInsecureLocalHttp: false })
    const updated = await loadConfig()
    expect(updated.settings.dockerBaseUrl).toBe('http://other.home:8080')
    expect(updated.settings.allowInsecureLocalHttp).toBe(false)
  })
})
