import { describe, expect, it, vi } from 'vitest'
import {
  DEFAULT_EXPORT_MAX_BYTES,
  fetchServerSyncBackup,
  serverSyncErrorResponse,
  type FetchServerSyncBackupOptions,
} from '../../src/background/serverSync'
import {
  SERVER_SYNC_MESSAGES,
  ServerSyncError,
  type ServerSyncErrorCode,
} from '../../src/domain/serverSync'

const BASE = 'https://mytoken.home'

const EXPORT_BACKUP = {
  schemaVersion: 1,
  exportedAt: '2026-12-19T00:00:00Z',
  settings: {
    appearance: 'dark',
    refreshMinutes: 15,
    thresholds: { low: 70, high: 90 },
  },
  credentials: [
    {
      id: 'AAAAAAAA-AAAA-4AAA-8AAA-AAAAAAAAAAAA',
      name: 'GLM',
      secret: 'sk-secret-marker',
      sortOrder: 0,
      isEnabled: true,
      providerID: 'glm',
      credentialKind: 'apiKey',
      metadata: {},
    },
  ],
}

interface RecordedCall {
  url: string
  init: RequestInit
}

type Handler = (url: string, init: RequestInit) => Response | Promise<Response>

function jsonResponse(
  status: number,
  body: unknown,
  headers: Record<string, string> = {},
): Response {
  const payload = typeof body === 'string' ? body : JSON.stringify(body)
  return new Response(payload, {
    status,
    headers: { 'content-type': 'application/json', ...headers },
  })
}

function mockFetch(handler: Handler): {
  fetchImpl: typeof fetch
  calls: RecordedCall[]
} {
  const calls: RecordedCall[] = []
  const fetchImpl = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url =
      typeof input === 'string'
        ? input
        : input instanceof URL
          ? input.toString()
          : input.url
    const requestInit = init ?? {}
    calls.push({ url, init: requestInit })
    return handler(url, requestInit)
  }) as unknown as typeof fetch
  return { fetchImpl, calls }
}

function happyHandler(
  overrides: Partial<Record<'health' | 'login' | 'export' | 'logout', Handler>> = {},
): Handler {
  return (url, init) => {
    if (url === `${BASE}/healthz`) {
      return overrides.health?.(url, init) ?? jsonResponse(200, { status: 'ok' })
    }
    if (url === `${BASE}/api/auth/login`) {
      return overrides.login?.(url, init) ?? jsonResponse(200, { authenticated: true })
    }
    if (url === `${BASE}/api/v1/backup/export?mode=full`) {
      return overrides.export?.(url, init) ?? jsonResponse(200, EXPORT_BACKUP)
    }
    if (url === `${BASE}/api/auth/logout`) {
      return overrides.logout?.(url, init) ?? jsonResponse(200, { ok: true })
    }
    throw new Error(`unexpected url: ${url}`)
  }
}

function run(
  fetchImpl: typeof fetch,
  patch: Partial<FetchServerSyncBackupOptions> = {},
): ReturnType<typeof fetchServerSyncBackup> {
  return fetchServerSyncBackup({
    baseUrl: `${BASE}/`,
    password: 'admin-password-marker',
    fetchImpl,
    hasHostPermission: async () => true,
    ...patch,
  })
}

async function captureError(promise: Promise<unknown>): Promise<ServerSyncError> {
  try {
    await promise
  } catch (error) {
    expect(error).toBeInstanceOf(ServerSyncError)
    return error as ServerSyncError
  }
  throw new Error('expected promise to reject')
}

function hangUntilAbort(_url: string, init: RequestInit): Promise<Response> {
  return new Promise((_resolve, reject) => {
    const signal = init.signal
    if (!signal) {
      reject(new Error('missing abort signal'))
      return
    }
    signal.addEventListener('abort', () => {
      reject(new DOMException('The operation was aborted.', 'AbortError'))
    })
  })
}

describe('server sync network client', () => {
  it('runs healthz → login → export → logout with credentials include and parses the backup', async () => {
    const { fetchImpl, calls } = mockFetch(happyHandler())
    const result = await run(fetchImpl)

    expect(calls.map((call) => call.url)).toEqual([
      `${BASE}/healthz`,
      `${BASE}/api/auth/login`,
      `${BASE}/api/v1/backup/export?mode=full`,
      `${BASE}/api/auth/logout`,
    ])
    expect(calls.map((call) => call.init.method)).toEqual(['GET', 'POST', 'GET', 'POST'])

    const loginInit = calls[1].init
    expect(loginInit.credentials).toBe('include')
    expect(loginInit.cache).toBe('no-store')
    expect(loginInit.redirect).toBe('error')
    expect(JSON.parse(String(loginInit.body))).toEqual({ password: 'admin-password-marker' })
    expect((loginInit.headers as Record<string, string>)['Content-Type']).toBe('application/json')

    const exportInit = calls[2].init
    expect(exportInit.credentials).toBe('include')
    expect(exportInit.cache).toBe('no-store')
    expect(exportInit.redirect).toBe('error')

    const logoutInit = calls[3].init
    expect(logoutInit.credentials).toBe('include')
    expect(logoutInit.cache).toBe('no-store')
    expect(logoutInit.redirect).toBe('error')

    expect(result.address.canonicalString).toBe(BASE)
    expect(result.parsed.credentials[0]).toMatchObject({
      id: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
      providerId: 'glm',
      secret: 'sk-secret-marker',
    })
    expect(result.parsed.settings.appearance).toBe('dark')
  })

  it('sends username only when provided and trims it in the login body', async () => {
    const { fetchImpl, calls } = mockFetch(happyHandler())
    await run(fetchImpl, { username: '  alice  ' })
    expect(JSON.parse(String(calls[1].init.body))).toEqual({
      username: 'alice',
      password: 'admin-password-marker',
    })

    const blank = mockFetch(happyHandler())
    await run(blank.fetchImpl, { username: '   ' })
    expect(JSON.parse(String(blank.calls[1].init.body))).toEqual({
      password: 'admin-password-marker',
    })
    expect('username' in JSON.parse(String(blank.calls[1].init.body))).toBe(false)
  })

  it('normalizes the base address and checks the host permission pattern first', async () => {
    const patterns: string[] = []
    const prefixBase = 'https://mytoken.home/prefix'
    const { fetchImpl, calls } = mockFetch((url, init) => {
      if (url === `${prefixBase}/healthz`) return jsonResponse(200, { status: 'ok' })
      if (url === `${prefixBase}/api/auth/login`) return jsonResponse(200, { authenticated: true })
      if (url === `${prefixBase}/api/v1/backup/export?mode=full`) {
        return jsonResponse(200, EXPORT_BACKUP)
      }
      if (url === `${prefixBase}/api/auth/logout`) return jsonResponse(200, { ok: true })
      throw new Error(`unexpected url: ${url} (${init.method ?? 'GET'})`)
    })
    await fetchServerSyncBackup({
      baseUrl: 'HTTPS://MyToken.Home:443/prefix///',
      password: 'pw',
      fetchImpl,
      hasHostPermission: async (pattern) => {
        patterns.push(pattern)
        return true
      },
    })
    expect(patterns).toEqual(['https://mytoken.home/*'])
    expect(calls[0].url).toBe('https://mytoken.home/prefix/healthz')
    expect(calls.map((call) => call.url)).toEqual([
      `${prefixBase}/healthz`,
      `${prefixBase}/api/auth/login`,
      `${prefixBase}/api/v1/backup/export?mode=full`,
      `${prefixBase}/api/auth/logout`,
    ])

    const denied = mockFetch(happyHandler())
    const error = await captureError(
      fetchServerSyncBackup({
        baseUrl: BASE,
        password: 'pw',
        fetchImpl: denied.fetchImpl,
        hasHostPermission: async () => false,
      }),
    )
    expect(error.code).toBe('host_permission')
    expect(error.message).toBe(SERVER_SYNC_MESSAGES.hostPermission)
    expect(denied.calls).toHaveLength(0)

    const invalid = mockFetch(happyHandler())
    const invalidError = await captureError(
      fetchServerSyncBackup({
        baseUrl: 'ftp://mytoken.home',
        password: 'pw',
        fetchImpl: invalid.fetchImpl,
        hasHostPermission: async () => true,
      }),
    )
    expect(invalidError.code).toBe('invalid_address')
    expect(invalid.calls).toHaveLength(0)
  })

  it('maps health failures to unreachable without calling login', async () => {
    const failing = mockFetch(happyHandler({ health: () => jsonResponse(503, { error: 'down' }) }))
    const error = await captureError(run(failing.fetchImpl))
    expect(error.code).toBe('unreachable')
    expect(error.message).toBe(SERVER_SYNC_MESSAGES.unreachable)
    expect(failing.calls).toHaveLength(1)

    const network = mockFetch(() => {
      throw new TypeError('fetch failed')
    })
    const networkError = await captureError(run(network.fetchImpl))
    expect(networkError.code).toBe('unreachable')

    const tooLarge = mockFetch(
      happyHandler({
        health: () => new Response('x'.repeat(70 * 1024), { status: 200 }),
      }),
    )
    const tooLargeError = await captureError(run(tooLarge.fetchImpl))
    expect(tooLargeError.code).toBe('unreachable')
  })

  it('maps login failures: 401, username_required, account_disabled, 409 setup, 409 other, 429 lockout, 404 and 5xx', async () => {
    const cases: Array<{
      handler: Handler
      code: ServerSyncErrorCode
      message: string
      retryAfterSeconds?: number
    }> = [
      {
        handler: () => jsonResponse(401, { error: { code: 'invalid_credentials', message: 'marker' } }),
        code: 'invalid_password',
        message: SERVER_SYNC_MESSAGES.invalidPassword,
      },
      {
        handler: () => jsonResponse(400, { error: { code: 'username_required', message: 'marker' } }),
        code: 'username_required',
        message: SERVER_SYNC_MESSAGES.usernameRequired,
      },
      {
        handler: () => jsonResponse(403, { error: { code: 'account_disabled', message: 'marker' } }),
        code: 'account_disabled',
        message: SERVER_SYNC_MESSAGES.accountDisabled,
      },
      {
        handler: () => jsonResponse(403, { error: { code: 'forbidden', message: 'marker' } }),
        code: 'server_error',
        message: '服务端返回错误（HTTP 403），请稍后重试',
      },
      {
        handler: () => jsonResponse(409, { error: { code: 'setup_required', message: 'marker' } }),
        code: 'setup_required',
        message: SERVER_SYNC_MESSAGES.setupRequired,
      },
      {
        handler: () => jsonResponse(409, { error: { code: 'already_initialized', message: 'marker' } }),
        code: 'server_error',
        message: '服务端返回错误（HTTP 409），请稍后重试',
      },
      {
        handler: () => jsonResponse(429, { error: { code: 'locked', message: 'marker' } }, { 'Retry-After': '120' }),
        code: 'locked',
        message: '登录尝试过多，已暂时锁定，请在约 2 分钟后重试',
        retryAfterSeconds: 120,
      },
      {
        handler: () => jsonResponse(429, { error: { code: 'locked' } }, { 'Retry-After': '30' }),
        code: 'locked',
        message: '登录尝试过多，已暂时锁定，请在约 30 秒后重试',
        retryAfterSeconds: 30,
      },
      {
        handler: () => jsonResponse(429, { error: { code: 'locked' } }, { 'Retry-After': 'later' }),
        code: 'locked',
        message: '登录尝试过多，已暂时锁定，请稍后重试',
      },
      {
        handler: () => jsonResponse(404, { error: { code: 'not_found' } }),
        code: 'unsupported_server',
        message: SERVER_SYNC_MESSAGES.unsupportedServer,
      },
      {
        handler: () => jsonResponse(500, { error: { code: 'login_failed', message: 'marker' } }),
        code: 'server_error',
        message: '服务端返回错误（HTTP 500），请稍后重试',
      },
      {
        handler: () => jsonResponse(400, { error: { code: 'invalid_json', message: 'marker' } }),
        code: 'server_error',
        message: '服务端返回错误（HTTP 400），请稍后重试',
      },
    ]

    for (const testCase of cases) {
      const mock = mockFetch(happyHandler({ login: testCase.handler }))
      const error = await captureError(run(mock.fetchImpl))
      expect(error.code).toBe(testCase.code)
      expect(error.message).toBe(testCase.message)
      if (testCase.retryAfterSeconds !== undefined) {
        expect(error.retryAfterSeconds).toBe(testCase.retryAfterSeconds)
      }
      // A failed login never calls export and never calls logout.
      expect(mock.calls.map((call) => call.url)).toEqual([
        `${BASE}/healthz`,
        `${BASE}/api/auth/login`,
      ])
    }
  })

  it('maps export 401/403/404/5xx and always calls logout', async () => {
    const cases: Array<{ status: number; code: ServerSyncErrorCode; message: string }> = [
      { status: 401, code: 'session_expired', message: SERVER_SYNC_MESSAGES.sessionExpired },
      { status: 403, code: 'session_expired', message: SERVER_SYNC_MESSAGES.sessionExpired },
      { status: 404, code: 'unsupported_server', message: SERVER_SYNC_MESSAGES.unsupportedServer },
      { status: 500, code: 'server_error', message: '服务端返回错误（HTTP 500），请稍后重试' },
    ]
    for (const testCase of cases) {
      const mock = mockFetch(
        happyHandler({
          export: () => jsonResponse(testCase.status, { error: { code: 'x', message: 'marker' } }),
        }),
      )
      const error = await captureError(run(mock.fetchImpl))
      expect(error.code).toBe(testCase.code)
      expect(error.message).toBe(testCase.message)
      expect(mock.calls.map((call) => call.url)).toEqual([
        `${BASE}/healthz`,
        `${BASE}/api/auth/login`,
        `${BASE}/api/v1/backup/export?mode=full`,
        `${BASE}/api/auth/logout`,
      ])
    }
  })

  it('maps invalid JSON, schema mismatches and invalid credentials payloads', async () => {
    const invalidBodies: Array<{ body: string | object; code: ServerSyncErrorCode }> = [
      { body: 'not-json sk-secret-marker', code: 'invalid_response' },
      { body: { ...EXPORT_BACKUP, schemaVersion: 2 }, code: 'unsupported_server' },
      {
        body: {
          schemaVersion: 1,
          exportedAt: '2026-12-19T00:00:00Z',
          settings: {},
        },
        code: 'invalid_response',
      },
      {
        body: {
          ...EXPORT_BACKUP,
          credentials: [{ ...EXPORT_BACKUP.credentials[0], providerID: 'unknown' }],
        },
        code: 'invalid_response',
      },
      {
        body: {
          ...EXPORT_BACKUP,
          credentials: [{ ...EXPORT_BACKUP.credentials[0], secret: '' }],
        },
        code: 'invalid_response',
      },
      {
        body: {
          ...EXPORT_BACKUP,
          credentials: [EXPORT_BACKUP.credentials[0], EXPORT_BACKUP.credentials[0]],
        },
        code: 'invalid_response',
      },
      {
        body: {
          ...EXPORT_BACKUP,
          credentials: [{ ...EXPORT_BACKUP.credentials[0], metadata: { baseURL: 'ftp://bad' } }],
        },
        code: 'invalid_response',
      },
    ]
    // Empty credentials is accepted with a warning (overwrite to an empty set is valid).
    const emptyMock = mockFetch(
      happyHandler({
        export: () => jsonResponse(200, { ...EXPORT_BACKUP, credentials: [] }),
      }),
    )
    const emptyResult = await run(emptyMock.fetchImpl)
    expect(emptyResult.parsed.credentials).toEqual([])
    expect(emptyResult.parsed.warnings).toContain('备份文件中没有凭证')
    expect(emptyMock.calls).toHaveLength(4)

    for (const entry of invalidBodies) {
      const mock = mockFetch(
        happyHandler({ export: () => jsonResponse(200, entry.body) }),
      )
      const error = await captureError(run(mock.fetchImpl))
      expect(error.code).toBe(entry.code)
      expect(mock.calls).toHaveLength(4)
    }
  })

  it('aborts responses that exceed the export size limit and still logs out', async () => {
    const largeBackup = {
      ...EXPORT_BACKUP,
      credentials: [
        ...EXPORT_BACKUP.credentials,
        {
          ...EXPORT_BACKUP.credentials[0],
          id: 'BBBBBBBB-BBBB-4BBB-8BBB-BBBBBBBBBBBB',
          secret: 'x'.repeat(4096),
        },
      ],
    }
    const mock = mockFetch(
      happyHandler({ export: () => jsonResponse(200, largeBackup) }),
    )
    const error = await captureError(run(mock.fetchImpl, { exportMaxBytes: 512 }))
    expect(error.code).toBe('response_too_large')
    expect(error.message).toBe(SERVER_SYNC_MESSAGES.responseTooLarge)
    expect(mock.calls).toHaveLength(4)

    expect(DEFAULT_EXPORT_MAX_BYTES).toBe(10 * 1024 * 1024)
  })

  it('maps fetch timeouts and network errors during login/export', async () => {
    const healthTimeout = mockFetch(happyHandler({ health: hangUntilAbort }))
    const healthError = await captureError(
      run(healthTimeout.fetchImpl, { timeouts: { healthMs: 15 } }),
    )
    expect(healthError.code).toBe('timeout')
    expect(healthError.message).toBe(SERVER_SYNC_MESSAGES.timeout)

    const neverResolving = mockFetch(() => new Promise<Response>(() => undefined))
    const hangingError = await captureError(
      run(neverResolving.fetchImpl, { timeouts: { healthMs: 15 } }),
    )
    expect(hangingError.code).toBe('timeout')

    const loginTimeout = mockFetch(happyHandler({ login: hangUntilAbort }))
    const loginError = await captureError(
      run(loginTimeout.fetchImpl, { timeouts: { loginMs: 15 } }),
    )
    expect(loginError.code).toBe('timeout')
    expect(loginTimeout.calls).toHaveLength(2)

    const exportTimeout = mockFetch(happyHandler({ export: hangUntilAbort }))
    const exportError = await captureError(
      run(exportTimeout.fetchImpl, { timeouts: { exportMs: 15 } }),
    )
    expect(exportError.code).toBe('timeout')
    expect(exportTimeout.calls.map((call) => call.url)).toEqual([
      `${BASE}/healthz`,
      `${BASE}/api/auth/login`,
      `${BASE}/api/v1/backup/export?mode=full`,
      `${BASE}/api/auth/logout`,
    ])

    const exportNetwork = mockFetch(
      happyHandler({
        export: () => {
          throw new TypeError('connection reset')
        },
      }),
    )
    const networkError = await captureError(run(exportNetwork.fetchImpl))
    expect(networkError.code).toBe('unreachable')
    expect(exportNetwork.calls).toHaveLength(4)
  })

  it('ignores logout failures and preserves the original export error', async () => {
    const logoutFails = [
      () => jsonResponse(500, { error: 'logout failed' }),
      () => {
        throw new TypeError('logout network error')
      },
      hangUntilAbort,
    ]
    for (const logout of logoutFails) {
      const mock = mockFetch(happyHandler({ logout }))
      const result = await run(mock.fetchImpl, { timeouts: { logoutMs: 15 } })
      expect(result.parsed.credentials).toHaveLength(1)
      expect(mock.calls).toHaveLength(4)
    }

    const exportFails = mockFetch(
      happyHandler({
        export: () => jsonResponse(401, { error: { code: 'unauthorized' } }),
        logout: () => jsonResponse(500, { error: 'logout failed' }),
      }),
    )
    const error = await captureError(run(exportFails.fetchImpl))
    expect(error.code).toBe('session_expired')
    expect(error.message).toBe(SERVER_SYNC_MESSAGES.sessionExpired)
    expect(exportFails.calls).toHaveLength(4)
  })

  it('never includes passwords, usernames, secrets or response bodies in error messages', async () => {
    const secretMarker = 'sk-secret-marker'
    const bodyMarker = 'response-body-marker'
    const passwordMarker = 'admin-password-marker'
    const usernameMarker = 'alice-username-marker'
    const loginHandlers: Handler[] = [
      () => jsonResponse(401, { error: { code: 'invalid_credentials', message: bodyMarker } }),
      () => jsonResponse(400, { error: { code: 'username_required', message: bodyMarker } }),
      () => jsonResponse(403, { error: { code: 'account_disabled', message: bodyMarker } }),
      () => jsonResponse(429, { error: { message: bodyMarker } }, { 'Retry-After': '60' }),
      () => jsonResponse(500, { error: { message: bodyMarker } }),
      () => jsonResponse(409, { error: { code: 'other', message: bodyMarker } }),
      () => new Response(`not json ${bodyMarker} ${secretMarker} ${passwordMarker}`, { status: 500 }),
    ]
    for (const handler of loginHandlers) {
      const mock = mockFetch(happyHandler({ login: handler }))
      const error = await captureError(run(mock.fetchImpl, { username: usernameMarker }))
      expect(JSON.parse(String(mock.calls[1].init.body))).toEqual({
        username: usernameMarker,
        password: passwordMarker,
      })
      expect(error.message).not.toContain(passwordMarker)
      expect(error.message).not.toContain(usernameMarker)
      expect(error.message).not.toContain(secretMarker)
      expect(error.message).not.toContain(bodyMarker)
      expect(error.message).not.toContain('not json')
    }
    const exportHandlers: Handler[] = [
      () => jsonResponse(401, { error: { message: bodyMarker } }),
      () => jsonResponse(500, { error: { message: bodyMarker } }),
      () => new Response(`not json ${bodyMarker} ${secretMarker} ${passwordMarker}`, { status: 200 }),
      () => jsonResponse(200, { ...EXPORT_BACKUP, schemaVersion: 99, marker: bodyMarker }),
      () => jsonResponse(200, {
        ...EXPORT_BACKUP,
        credentials: [{ ...EXPORT_BACKUP.credentials[0], secret: '' }],
      }),
    ]
    for (const handler of exportHandlers) {
      const mock = mockFetch(happyHandler({ export: handler }))
      const error = await captureError(run(mock.fetchImpl))
      expect(error.message).not.toContain(passwordMarker)
      expect(error.message).not.toContain(secretMarker)
      expect(error.message).not.toContain(bodyMarker)
      expect(error.message).not.toContain('not json')
    }
  })

  it('maps ServerSyncError into background response payloads', () => {
    const locked = new ServerSyncError(
      'locked',
      '登录尝试过多，已暂时锁定，请在约 2 分钟后重试',
      120,
    )
    expect(serverSyncErrorResponse(locked)).toEqual({
      ok: false,
      error: '登录尝试过多，已暂时锁定，请在约 2 分钟后重试',
      code: 'locked',
      retryAfterSeconds: 120,
    })
    const invalid = new ServerSyncError('invalid_password', SERVER_SYNC_MESSAGES.invalidPassword)
    const response = serverSyncErrorResponse(invalid)
    expect(response).toEqual({
      ok: false,
      error: SERVER_SYNC_MESSAGES.invalidPassword,
      code: 'invalid_password',
    })
    expect('retryAfterSeconds' in response).toBe(false)
  })
})
