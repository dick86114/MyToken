import { afterEach, describe, expect, it, vi } from 'vitest'
import { api } from './client'
import { DEFAULT_EMBED_OPTIONS } from './embed'
import { ApiError } from './errors'

function jsonResponse(body: unknown, status: number, headers: Record<string, string> = {}) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...headers },
  })
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('API error handling', () => {
  it('reads the backend nested error code, message and Retry-After', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        jsonResponse(
          { error: { code: 'locked', message: 'too many attempts' } },
          429,
          { 'Retry-After': '120' },
        ),
      ),
    )
    const error = await api.login('wrong').catch((cause: unknown) => cause)
    expect(error).toBeInstanceOf(ApiError)
    expect(error).toMatchObject({
      status: 429,
      code: 'locked',
      message: 'too many attempts',
      retryAfterSeconds: 120,
    })
  })

  it('treats a 401 session check as signed out', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        jsonResponse({ error: { code: 'unauthorized', message: 'no session' } }, 401),
      ),
    )
    await expect(api.getSession()).resolves.toEqual({ authenticated: false })
  })
})

describe('getEmbedSummary', () => {
  const emptySummary = { generatedAt: 1, hideBalance: true, accounts: [], kpis: {} }

  it('sends the embed token as an Authorization Bearer header, not in the URL', async () => {
    const fetchMock = vi.fn(async () => jsonResponse(emptySummary, 200))
    vi.stubGlobal('fetch', fetchMock)

    await api.getEmbedSummary({ ...DEFAULT_EMBED_OPTIONS, theme: 'fjord' }, undefined, 'mt_embed_token')

    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit]
    expect(url).toContain('/api/v1/embed/summary?')
    expect(url).toContain('theme=fjord')
    expect(url).not.toContain('mt_embed_token')
    expect(url).not.toContain('token=')
    expect((init.headers as Record<string, string>).Authorization).toBe('Bearer mt_embed_token')
    expect((init.headers as Record<string, string>).Accept).toBe('application/json')
  })

  it('omits Authorization when the embed shell has no token', async () => {
    const fetchMock = vi.fn(async () => jsonResponse(emptySummary, 200))
    vi.stubGlobal('fetch', fetchMock)

    await api.getEmbedSummary({ ...DEFAULT_EMBED_OPTIONS }, undefined, '')

    const [, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit]
    expect((init.headers as Record<string, string>).Authorization).toBeUndefined()
  })
})

describe('changePassword', () => {
  it('posts both passwords and returns the fresh session', async () => {
    const fetchMock = vi.fn(async () =>
      jsonResponse({ authenticated: true, needsSetup: false }, 200),
    )
    vi.stubGlobal('fetch', fetchMock)

    await expect(api.changePassword('old-password', 'new-password')).resolves.toMatchObject({
      authenticated: true,
    })

    expect(fetchMock).toHaveBeenCalledTimes(1)
    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit]
    expect(url).toBe('/api/v1/auth/password')
    expect(init.method).toBe('POST')
    expect(init.credentials).toBe('include')
    expect(JSON.parse(String(init.body))).toEqual({
      currentPassword: 'old-password',
      newPassword: 'new-password',
    })
  })

  it('surfaces a wrong current password without signing the user out', async () => {
    const dispatch = vi.fn()
    vi.stubGlobal('window', { dispatchEvent: dispatch })
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        jsonResponse({ error: { code: 'invalid_credentials', message: 'invalid password' } }, 401),
      ),
    )

    await expect(api.changePassword('wrong-password', 'new-password')).rejects.toMatchObject({
      status: 401,
      code: 'invalid_credentials',
    })
    expect(dispatch).not.toHaveBeenCalled()
  })

  it('surfaces a weak new password', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        jsonResponse(
          { error: { code: 'weak_password', message: 'password must be at least 8 characters' } },
          400,
        ),
      ),
    )

    await expect(api.changePassword('old-password', 'short')).rejects.toMatchObject({
      status: 400,
      code: 'weak_password',
    })
  })
})

describe('multi-account auth client', () => {
  const USER = {
    id: 'u-alice',
    username: 'alice',
    displayName: 'Alice',
    isInstanceAdmin: false,
  }
  const WORKSPACE = { id: 'ws-default', name: '默认空间', role: 'owner' }

  it('sends username on login/setup only when non-empty and stores session fields', async () => {
    const fetchMock = vi.fn(async () =>
      jsonResponse(
        {
          authenticated: true,
          needsSetup: false,
          user: USER,
          workspace: WORKSPACE,
          workspaces: [WORKSPACE],
        },
        200,
      ),
    )
    vi.stubGlobal('fetch', fetchMock)

    const session = await api.login('secret', ' alice ')
    expect(session).toMatchObject({
      authenticated: true,
      user: { id: 'u-alice', username: 'alice', displayName: 'Alice', isInstanceAdmin: false },
      workspace: WORKSPACE,
      workspaces: [WORKSPACE],
    })

    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit]
    expect(url).toBe('/api/auth/login')
    expect(init.method).toBe('POST')
    expect(JSON.parse(String(init.body))).toEqual({ username: 'alice', password: 'secret' })

    await api.login('secret', '   ')
    expect(
      JSON.parse(String((fetchMock.mock.calls[1] as unknown as [string, RequestInit])[1].body)),
    ).toEqual({ password: 'secret' })
    await api.login('secret')
    expect(
      JSON.parse(String((fetchMock.mock.calls[2] as unknown as [string, RequestInit])[1].body)),
    ).toEqual({ password: 'secret' })

    await api.setup('secret', 'admin')
    const setupCall = fetchMock.mock.calls[3] as unknown as [string, RequestInit]
    expect(setupCall[0]).toBe('/api/auth/setup')
    expect(JSON.parse(String(setupCall[1].body))).toEqual({ username: 'admin', password: 'secret' })
    await api.setup('secret')
    expect(
      JSON.parse(String((fetchMock.mock.calls[4] as unknown as [string, RequestInit])[1].body)),
    ).toEqual({ password: 'secret' })
  })

  it('logs out and switches workspace through /api/auth/workspace', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse({ ok: true }, 200))
      .mockResolvedValueOnce(
        jsonResponse(
          {
            authenticated: true,
            user: USER,
            workspace: { id: 'ws-team', name: '团队空间', role: 'member' },
            workspaces: [
              { id: 'ws-default', name: '默认空间', role: 'owner' },
              { id: 'ws-team', name: '团队空间', role: 'member' },
            ],
          },
          200,
        ),
      )
    vi.stubGlobal('fetch', fetchMock)

    await api.logout()
    const logoutCall = fetchMock.mock.calls[0] as unknown as [string, RequestInit]
    expect(logoutCall[0]).toBe('/api/auth/logout')
    expect(logoutCall[1].method).toBe('POST')

    const switched = await api.switchWorkspace('ws-team')
    expect(switched.workspace).toEqual({ id: 'ws-team', name: '团队空间', role: 'member' })
    expect(switched.workspaces).toHaveLength(2)
    const switchCall = fetchMock.mock.calls[1] as unknown as [string, RequestInit]
    expect(switchCall[0]).toBe('/api/auth/workspace')
    expect(switchCall[1].method).toBe('POST')
    expect(JSON.parse(String(switchCall[1].body))).toEqual({ workspaceId: 'ws-team' })
  })

  it('surfaces username_required when an old client omits the account name', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        jsonResponse({ error: { code: 'username_required', message: 'username required' } }, 400),
      ),
    )
    await expect(api.login('secret')).rejects.toMatchObject({
      status: 400,
      code: 'username_required',
    })
  })
})

describe('admin users and workspace members client', () => {
  const USER = {
    id: 'u-alice',
    username: 'alice',
    displayName: 'Alice',
    isInstanceAdmin: false,
    isDisabled: false,
    createdAt: 1760000000,
    lastLoginAt: null,
  }
  const MEMBER = { userId: 'u-alice', username: 'alice', displayName: 'Alice', role: 'owner' }

  it('lists, creates, updates and resets instance users', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        jsonResponse(
          {
            users: [
              {
                id: 'u-alice',
                username: 'alice',
                display_name: 'Alice',
                is_instance_admin: false,
                is_disabled: false,
                created_at: 1760000000,
                last_login_at: null,
              },
            ],
          },
          200,
        ),
      )
      .mockResolvedValueOnce(jsonResponse({ user: USER }, 201))
      .mockResolvedValueOnce(jsonResponse({ ...USER, isDisabled: true }, 200))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
    vi.stubGlobal('fetch', fetchMock)

    await expect(api.listAdminUsers()).resolves.toEqual([USER])
    await expect(
      api.createAdminUser({ username: 'alice', password: 'password-1', isInstanceAdmin: false }),
    ).resolves.toEqual(USER)
    await expect(api.updateAdminUser('u-alice', { isDisabled: true })).resolves.toEqual({
      ...USER,
      isDisabled: true,
    })
    await api.resetAdminUserPassword('u-alice', 'new-password-2')

    expect(fetchMock.mock.calls.map((call) => [call[0], call[1]?.method ?? 'GET'])).toEqual([
      ['/api/v1/admin/users', 'GET'],
      ['/api/v1/admin/users', 'POST'],
      ['/api/v1/admin/users/u-alice', 'PATCH'],
      ['/api/v1/admin/users/u-alice/reset-password', 'POST'],
    ])
    expect(JSON.parse(String(fetchMock.mock.calls[1]?.[1]?.body))).toEqual({
      username: 'alice',
      password: 'password-1',
      isInstanceAdmin: false,
    })
    expect(JSON.parse(String(fetchMock.mock.calls[2]?.[1]?.body))).toEqual({ isDisabled: true })
    expect(JSON.parse(String(fetchMock.mock.calls[3]?.[1]?.body))).toEqual({
      password: 'new-password-2',
    })
    expect(fetchMock.mock.calls[0]?.[1]?.credentials).toBe('include')
  })

  it('lists, adds, updates and removes workspace members', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse({ members: [MEMBER] }, 200))
      .mockResolvedValueOnce(
        jsonResponse(
          { member: { userId: 'u-bob', username: 'bob', displayName: 'Bob', role: 'member' } },
          201,
        ),
      )
      .mockResolvedValueOnce(
        jsonResponse(
          { userId: 'u-bob', username: 'bob', displayName: 'Bob', role: 'viewer' },
          200,
        ),
      )
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
    vi.stubGlobal('fetch', fetchMock)

    await expect(api.listWorkspaceMembers()).resolves.toEqual([MEMBER])
    await expect(api.addWorkspaceMember('bob', 'member')).resolves.toEqual({
      userId: 'u-bob',
      username: 'bob',
      displayName: 'Bob',
      role: 'member',
    })
    await expect(api.updateWorkspaceMemberRole('u-bob', 'viewer')).resolves.toEqual({
      userId: 'u-bob',
      username: 'bob',
      displayName: 'Bob',
      role: 'viewer',
    })
    await api.removeWorkspaceMember('u-bob')

    expect(fetchMock.mock.calls.map((call) => [call[0], call[1]?.method ?? 'GET'])).toEqual([
      ['/api/v1/workspace/members', 'GET'],
      ['/api/v1/workspace/members', 'POST'],
      ['/api/v1/workspace/members/u-bob', 'PATCH'],
      ['/api/v1/workspace/members/u-bob', 'DELETE'],
    ])
    expect(JSON.parse(String(fetchMock.mock.calls[1]?.[1]?.body))).toEqual({
      username: 'bob',
      role: 'member',
    })
    expect(JSON.parse(String(fetchMock.mock.calls[2]?.[1]?.body))).toEqual({ role: 'viewer' })
  })

  it('parses username_taken and last_owner API errors', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(
        jsonResponse({ error: { code: 'username_taken', message: 'taken' } }, 409),
      )
      .mockResolvedValueOnce(
        jsonResponse({ error: { code: 'last_owner', message: 'last owner' } }, 400),
      )
    vi.stubGlobal('fetch', fetchMock)

    await expect(
      api.createAdminUser({ username: 'alice', password: 'password-1' }),
    ).rejects.toMatchObject({ status: 409, code: 'username_taken' })
    await expect(api.updateWorkspaceMemberRole('u-owner', 'member')).rejects.toMatchObject({
      status: 400,
      code: 'last_owner',
    })
  })
})

describe('credential API client', () => {
  const DTO = {
    id: 'cred-1',
    name: 'GLM 主号',
    providerId: 'glm',
    credentialKind: 'apiKey',
    keySuffix: '9f2a',
    maskedSecret: 'sk-****9f2a',
    metadata: {},
    sortOrder: 0,
    enabled: true,
    autoPaused: false,
    pauseReason: '',
    refreshIntervalSec: 300,
    createdAt: 1796090000,
    updatedAt: 1796090000,
  }

  it('lists, creates, updates, deletes and tests credentials', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(jsonResponse({ credentials: [DTO] }, 200))
      .mockResolvedValueOnce(jsonResponse(DTO, 201))
      .mockResolvedValueOnce(jsonResponse({ ...DTO, name: 'GLM 改名' }, 200))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(jsonResponse({ status: 'ok' }, 200))
    vi.stubGlobal('fetch', fetchMock)

    await expect(api.listCredentials()).resolves.toMatchObject([
      { id: 'cred-1', maskedSecret: 'sk-****9f2a' },
    ])

    await api.createCredential({
      name: 'GLM 主号',
      providerId: 'glm',
      credentialKind: 'apiKey',
      secret: 'sk-fakefakefakefake9f2a',
      metadata: {},
      refreshIntervalSec: 300,
      enabled: true,
    })

    await api.updateCredential('cred-1', { name: 'GLM 改名' })
    await api.deleteCredential('cred-1')
    await expect(api.testCredential('cred-1')).resolves.toMatchObject({ status: 'ok' })

    expect(fetchMock.mock.calls.map((call) => [call[0], call[1]?.method ?? 'GET'])).toEqual([
      ['/api/v1/credentials', 'GET'],
      ['/api/v1/credentials', 'POST'],
      ['/api/v1/credentials/cred-1', 'PUT'],
      ['/api/v1/credentials/cred-1', 'DELETE'],
      ['/api/v1/credentials/cred-1/test', 'POST'],
    ])
    expect(JSON.parse(fetchMock.mock.calls[1][1].body as string)).toMatchObject({
      name: 'GLM 主号',
      providerId: 'glm',
      secret: 'sk-fakefakefakefake9f2a',
    })
    expect(JSON.parse(fetchMock.mock.calls[2][1].body as string)).toEqual({ name: 'GLM 改名' })
  })

  it('calls reorderCredentials, embed policy and diagnostics export endpoints', async () => {
    const fetchMock = vi.fn(async (url: string, init?: RequestInit) => {
      if (url === '/api/v1/credentials/reorder' && init?.method === 'PUT') {
        return jsonResponse({
          credentials: [
            { id: 'cred-b', name: 'B', provider_id: 'deepseek', sort_order: 0 },
            { id: 'cred-a', name: 'A', provider_id: 'glm', sort_order: 1 },
          ],
        }, 200)
      }
      if (url === '/api/v1/embed/policy' && (!init?.method || init.method === 'GET')) {
        return jsonResponse({
          enabled: false,
          require_token: false,
          force_hide_balance: true,
          frame_ancestors: "'self'",
        }, 200)
      }
      if (url === '/api/v1/embed/policy' && init?.method === 'PUT') {
        return jsonResponse({
          enabled: true,
          requireToken: true,
          forceHideBalance: false,
          frameAncestors: "'self' https://home.example",
        }, 200)
      }
      if (url === '/api/v1/diagnostics/export') {
        return new Response('{"version":"1.0"}', {
          status: 200,
          headers: {
            'Content-Type': 'application/json',
            'Content-Disposition': 'attachment; filename="mytoken-diagnostics-test.json"',
          },
        })
      }
      return jsonResponse({ error: { code: 'not_found' } }, 404)
    })
    vi.stubGlobal('fetch', fetchMock)

    const reordered = await api.reorderCredentials(['cred-b', 'cred-a'])
    expect(reordered.map((item) => item.id)).toEqual(['cred-b', 'cred-a'])
    expect(JSON.parse((fetchMock.mock.calls[0]?.[1]?.body ?? '') as string)).toEqual({
      ids: ['cred-b', 'cred-a'],
    })

    const policy = await api.getEmbedPolicy()
    expect(policy).toEqual({
      enabled: false,
      requireToken: false,
      forceHideBalance: true,
      frameAncestors: "'self'",
    })

    const updated = await api.updateEmbedPolicy({
      enabled: true,
      requireToken: true,
      forceHideBalance: false,
      frameAncestors: "'self' https://home.example",
    })
    expect(updated.enabled).toBe(true)
    expect(updated.requireToken).toBe(true)
    expect(updated.forceHideBalance).toBe(false)
    expect(updated.frameAncestors).toBe("'self' https://home.example")

    const exported = await api.exportDiagnostics()
    expect(exported.filename).toBe('mytoken-diagnostics-test.json')
    expect(await exported.blob.text()).toBe('{"version":"1.0"}')
  })

  it('reads the Docker Hub version check', async () => {
    const fetchMock = vi.fn(async (_url: string) =>
      jsonResponse(
        {
          current: '0.0.6',
          latest: '0.0.7',
          updateAvailable: true,
          image: 'dick86114/mytoken',
        },
        200,
      ),
    )
    vi.stubGlobal('fetch', fetchMock)

    await expect(api.getVersionCheck()).resolves.toEqual({
      current: '0.0.6',
      latest: '0.0.7',
      updateAvailable: true,
      image: 'dick86114/mytoken',
    })
    expect(fetchMock.mock.calls[0]?.[0]).toBe('/api/v1/version')
  })

  it('deletes a revoked token through the plain DELETE endpoint and clears revoked tokens', async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(jsonResponse({ deleted: 2 }, 200))
    vi.stubGlobal('fetch', fetchMock)

    await api.deleteRevokedToken('tok-rev-1')
    const cleared = await api.clearRevokedTokens()
    expect(cleared).toEqual({ deleted: 2 })

    expect(fetchMock.mock.calls.map((call) => [call[0], call[1]?.method ?? 'GET'])).toEqual([
      ['/api/v1/tokens/tok-rev-1', 'DELETE'],
      ['/api/v1/tokens/revoked', 'DELETE'],
    ])
  })
})
