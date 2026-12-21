import { describe, expect, it, vi } from 'vitest'
import {
  DEFAULT_IMPORT_MAX_BYTES,
  applyServerSyncPush,
  previewServerSyncPush,
  type ServerSyncPushOptions,
} from '../../src/background/serverSync'
import {
  SERVER_SYNC_MESSAGES,
  ServerSyncError,
  type ServerSyncErrorCode,
  type ServerSyncMode,
  type ServerSyncPushPreviewResult,
} from '../../src/domain/serverSync'
import type { Credential } from '../../src/domain/types'

const BASE = 'https://mytoken.home'
const PASSWORD_MARKER = 'admin-password-marker'
const BODY_MARKER = 'response-body-marker'

const ID = {
  existing: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
  serverOnly: 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb',
  dupSource: 'cccccccc-cccc-4ccc-8ccc-cccccccccccc',
  newLocal: 'dddddddd-dddd-4ddd-8ddd-dddddddddddd',
  dupLocal: 'eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee',
  volcLocal: 'ffffffff-ffff-4fff-8fff-ffffffffffff',
  broken: '12121212-1212-4212-8212-121212121212',
}

const LOCAL_SECRETS: Record<string, string> = {
  [ID.volcLocal]: 'local-volc-secret',
  [ID.newLocal]: 'local-new-secret',
  [ID.existing]: 'local-existing-secret',
  [ID.dupLocal]: 'shared-secret-marker',
}

function localCredential(
  id: string,
  overrides: Partial<Credential> = {},
): Credential {
  return {
    id,
    name: `local-${id.slice(0, 4)}`,
    providerId: 'deepseek',
    credentialKind: 'apiKey',
    isEnabled: true,
    sortOrder: 0,
    metadata: {},
    keySuffix: '0000',
    ...overrides,
  }
}

function localCredentials(): Credential[] {
  return [
    localCredential(ID.volcLocal, {
      name: 'Local Volc',
      providerId: 'volcengine',
      credentialKind: 'accessKeyPair',
      sortOrder: 3,
      metadata: {
        accessKeyID: 'AKLT123',
        region: 'cn-beijing',
        planType: 'coding',
        unsafeKey: 'drop-me',
      },
      keySuffix: 'cdef',
    }),
    localCredential(ID.newLocal, {
      name: 'Local New',
      providerId: 'opencode',
      credentialKind: 'bearerAPIKey',
      sortOrder: 1,
      metadata: { websiteURL: 'https://example.com', unsafeKey: 'drop-me' },
      keySuffix: 'cret',
    }),
    localCredential(ID.existing, {
      name: 'Local Existing',
      providerId: 'deepseek',
      isEnabled: false,
      sortOrder: 0,
      metadata: { region: 'cn' },
      keySuffix: 'ting',
    }),
    localCredential(ID.dupLocal, {
      name: 'Local Dup',
      providerId: 'glm',
      sortOrder: 2,
      keySuffix: 'rker',
    }),
  ]
}

const LOCAL_DISPLAY_ORDER = [ID.volcLocal, ID.newLocal, ID.existing, ID.dupLocal]

const EXPORT_BACKUP = {
  schemaVersion: 1,
  exportedAt: '2026-12-21T00:00:00Z',
  settings: {
    appearance: 'dark',
    refreshMinutes: 17,
    thresholds: { low: 70, high: 90 },
    futureServerFlag: 'keep-me',
    nestedUnknown: { flag: true, values: [1, 2], empty: null },
    settingsMarker: 'settings-marker',
  },
  credentials: [
    {
      id: ID.existing.toUpperCase(),
      name: 'Server Existing',
      secret: 'server-existing-secret',
      sortOrder: 0,
      isEnabled: true,
      providerID: 'deepseek',
      credentialKind: 'apiKey',
      metadata: {},
    },
    {
      id: ID.serverOnly.toUpperCase(),
      name: 'Server Only',
      secret: 'server-only-secret',
      sortOrder: 1,
      isEnabled: true,
      providerID: 'glm',
      credentialKind: 'apiKey',
      metadata: {},
    },
    {
      id: ID.dupSource.toUpperCase(),
      name: 'Server Dup',
      secret: 'shared-secret-marker',
      sortOrder: 2,
      isEnabled: true,
      providerID: 'glm',
      credentialKind: 'apiKey',
      metadata: {},
    },
  ],
}

function row(
  id: string,
  name: string,
  providerId: string,
  credentialKind: string,
  keySuffix: string,
  sortOrder: number,
  reason?: string,
): Record<string, unknown> {
  return {
    id,
    name,
    providerId,
    credentialKind,
    keySuffix,
    sortOrder,
    enabled: true,
    ...(reason !== undefined ? { reason } : {}),
  }
}

const DRY_RUN_PREVIEW = {
  dryRun: true,
  mode: 'merge',
  added: [
    row(ID.volcLocal, 'Local Volc', 'volcengine', 'accessKeyPair', 'cdef', 0),
    row(ID.newLocal, 'Local New', 'opencode', 'bearerAPIKey', 'cret', 1),
  ],
  updated: [row(ID.existing, 'Local Existing', 'deepseek', 'apiKey', 'ting', 2)],
  conflicts: [],
  settings: { theme: 'secret-settings-not-previewed' },
  warnings: ['credential ignored metadata keys: unsafeKey'],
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

function pushHandler(
  overrides: Partial<Record<'health' | 'login' | 'export' | 'import' | 'logout', Handler>> = {},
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
    if (url.startsWith(`${BASE}/api/v1/backup/import?`)) {
      if (overrides.import) return overrides.import(url, init)
      const parsed = new URL(url)
      const dryRun = parsed.searchParams.get('dryRun') === 'true'
      const mode = parsed.searchParams.get('mode') ?? 'merge'
      if (dryRun) return jsonResponse(200, DRY_RUN_PREVIEW)
      return jsonResponse(200, {
        ...DRY_RUN_PREVIEW,
        dryRun: false,
        mode,
        warnings: ['server warning'],
      })
    }
    if (url === `${BASE}/api/auth/logout`) {
      return overrides.logout?.(url, init) ?? jsonResponse(200, { ok: true })
    }
    throw new Error(`unexpected url: ${url}`)
  }
}

function previewOptions(
  fetchImpl: typeof fetch,
  patch: Partial<ServerSyncPushOptions> = {},
): ServerSyncPushOptions {
  return {
    baseUrl: `${BASE}/`,
    password: PASSWORD_MARKER,
    local: localCredentials(),
    displayOrder: LOCAL_DISPLAY_ORDER,
    readLocalSecret: async (id) => LOCAL_SECRETS[id] ?? null,
    fetchImpl,
    hasHostPermission: async () => true,
    now: new Date('2026-12-21T10:11:12.999Z'),
    ...patch,
  }
}

function applyOptions(
  fetchImpl: typeof fetch,
  mode: ServerSyncMode,
  patch: Partial<ServerSyncPushOptions> = {},
) {
  return { ...previewOptions(fetchImpl, patch), mode }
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

interface UploadDocument {
  schemaVersion: number
  exportedAt: string
  settings: Record<string, unknown>
  credentials: Array<{
    id: string
    name: string
    secret: string
    sortOrder: number
    isEnabled: boolean
    providerID: string
    credentialKind: string
    metadata: Record<string, string>
  }>
}

function parseUpload(init: RequestInit): UploadDocument {
  return JSON.parse(String(init.body)) as UploadDocument
}

function expectNoSecretLeak(payload: unknown, extraMarkers: string[] = []): void {
  const serialized = JSON.stringify(payload)
  for (const marker of [
    PASSWORD_MARKER,
    'local-volc-secret',
    'local-new-secret',
    'local-existing-secret',
    'shared-secret-marker',
    'server-existing-secret',
    'server-only-secret',
    'settings-marker',
    'secret',
    ...extraMarkers,
  ]) {
    expect(serialized).not.toContain(marker)
  }
}

describe('server push preview client', () => {
  it('runs healthz → login → export → dryRun import → logout with credentials include and raw server settings', async () => {
    const { fetchImpl, calls } = mockFetch(pushHandler())
    const preview = await previewServerSyncPush(previewOptions(fetchImpl))

    expect(calls.map((call) => call.url)).toEqual([
      `${BASE}/healthz`,
      `${BASE}/api/auth/login`,
      `${BASE}/api/v1/backup/export?mode=full`,
      `${BASE}/api/v1/backup/import?dryRun=true&mode=merge`,
      `${BASE}/api/auth/logout`,
    ])
    expect(calls.map((call) => call.init.method)).toEqual(['GET', 'POST', 'GET', 'POST', 'POST'])

    for (const index of [1, 2, 3, 4]) {
      expect(calls[index].init.credentials).toBe('include')
      expect(calls[index].init.cache).toBe('no-store')
      expect(calls[index].init.redirect).toBe('error')
    }
    expect(JSON.parse(String(calls[1].init.body))).toEqual({ password: PASSWORD_MARKER })
    expect((calls[1].init.headers as Record<string, string>)['Content-Type']).toBe(
      'application/json',
    )
    const importInit = calls[3].init
    expect((importInit.headers as Record<string, string>)['Content-Type']).toBe(
      'application/json',
    )
    expect((importInit.headers as Record<string, string>).Accept).toBe('application/json')

    const upload = parseUpload(importInit)
    expect(upload.schemaVersion).toBe(1)
    expect(upload.exportedAt).toBe('2026-12-21T10:11:12Z')
    // settings is the server export's raw JSON verbatim, including unknown nested fields.
    expect(upload.settings).toEqual(EXPORT_BACKUP.settings)
    expect(JSON.stringify(upload.settings)).toBe(JSON.stringify(EXPORT_BACKUP.settings))
    expect(upload.settings.futureServerFlag).toBe('keep-me')
    expect(upload.settings.nestedUnknown).toEqual({ flag: true, values: [1, 2], empty: null })
    expect(upload.settings.autoSwitchThreshold).toBeUndefined()
    expect(upload.settings.mode).toBeUndefined()

    // Credentials follow local display order; duplicates and unreadable entries are excluded.
    expect(upload.credentials.map((entry) => entry.id)).toEqual([
      ID.volcLocal.toUpperCase(),
      ID.newLocal.toUpperCase(),
      ID.existing.toUpperCase(),
    ])
    expect(upload.credentials.map((entry) => entry.sortOrder)).toEqual([0, 1, 2])
    expect(upload.credentials.map((entry) => entry.secret)).toEqual([
      'local-volc-secret',
      'local-new-secret',
      'local-existing-secret',
    ])
    expect(upload.credentials.map((entry) => entry.providerID)).toEqual([
      'volcengine',
      'opencode',
      'deepseek',
    ])
    expect(upload.credentials.map((entry) => entry.credentialKind)).toEqual([
      'accessKeyPair',
      'bearerAPIKey',
      'apiKey',
    ])
    expect(upload.credentials.map((entry) => entry.isEnabled)).toEqual([true, true, false])
    expect(upload.credentials[0].metadata).toEqual({
      accessKeyID: 'AKLT123',
      region: 'cn-beijing',
      planType: 'coding',
    })
    expect(upload.credentials[1].metadata).toEqual({ websiteURL: 'https://example.com' })
    expect(upload.credentials[2].metadata).toEqual({ region: 'cn' })
    expect(upload.credentials.some((entry) => entry.id === ID.dupLocal.toUpperCase())).toBe(false)

    expect(preview.address).toBe(BASE)
    expect(preview.defaultMode).toBe('merge')
    expect(preview.merge.items.map((item) => [item.action, item.name])).toEqual([
      ['add', 'Local Volc'],
      ['add', 'Local New'],
      ['update', 'Local Existing'],
      ['skipDuplicate', 'Local Dup'],
    ])
    expect(preview.merge.items[0]).toEqual({
      id: ID.volcLocal,
      name: 'Local Volc',
      providerId: 'volcengine',
      keySuffix: 'cdef',
      action: 'add',
      reason: '',
    })
    expect(preview.merge.items[3].reason).toBe('服务端已有同密钥凭证「Server Dup」')
    expect(preview.merge.serverOnly.map((entry) => entry.name)).toEqual(['Server Only', 'Server Dup'])
    expect(preview.merge.serverOnly.map((entry) => entry.id)).toEqual([
      ID.serverOnly,
      ID.dupSource,
    ])
    expect(preview.merge.counts).toEqual({
      added: 2,
      updated: 1,
      skippedConflict: 0,
      skippedDuplicate: 1,
      skippedUnavailable: 0,
      serverOnly: 2,
      removed: 0,
      uploadTotal: 3,
      resultingServerTotal: 5,
    })
    expect(preview.overwrite.counts).toEqual({
      added: 2,
      updated: 1,
      skippedConflict: 0,
      skippedDuplicate: 1,
      skippedUnavailable: 0,
      serverOnly: 2,
      removed: 2,
      uploadTotal: 3,
      resultingServerTotal: 3,
    })
    expect(preview.merge.canApply).toBe(true)
    expect(preview.overwrite.canApply).toBe(true)
    expect(preview.warnings).toEqual(['credential ignored metadata keys: unsafeKey'])

    expectNoSecretLeak(preview)
    const serialized = JSON.stringify(preview)
    expect(serialized).not.toContain('futureServerFlag')
    expect(serialized).not.toContain('settingsMarker')
    for (const item of [...preview.merge.items, ...preview.overwrite.items]) {
      expect('secret' in item).toBe(false)
    }
  })

  it('sends the optional username in push preview and apply login bodies', async () => {
    const { fetchImpl, calls } = mockFetch(pushHandler())
    await previewServerSyncPush(previewOptions(fetchImpl, { username: '  Alice  ' }))
    expect(JSON.parse(String(calls[1].init.body))).toEqual({
      username: 'Alice',
      password: PASSWORD_MARKER,
    })

    const applyMock = mockFetch(pushHandler())
    await applyServerSyncPush(applyOptions(applyMock.fetchImpl, 'merge', { username: 'alice' }))
    expect(JSON.parse(String(applyMock.calls[1].init.body))).toEqual({
      username: 'alice',
      password: PASSWORD_MARKER,
    })

    const blank = mockFetch(pushHandler())
    await previewServerSyncPush(previewOptions(blank.fetchImpl, { username: '   ' }))
    const blankBody = JSON.parse(String(blank.calls[1].init.body))
    expect(blankBody).toEqual({ password: PASSWORD_MARKER })
    expect('username' in blankBody).toBe(false)
  })

  it('skips the import call entirely when every local credential is a duplicate', async () => {
    const { fetchImpl, calls } = mockFetch(pushHandler())
    const preview = await previewServerSyncPush(
      previewOptions(fetchImpl, {
        local: [
          localCredential(ID.dupLocal, {
            name: 'Local Dup',
            providerId: 'glm',
            keySuffix: 'rker',
          }),
        ],
        displayOrder: [ID.dupLocal],
      }),
    )

    expect(calls.map((call) => call.url)).toEqual([
      `${BASE}/healthz`,
      `${BASE}/api/auth/login`,
      `${BASE}/api/v1/backup/export?mode=full`,
      `${BASE}/api/auth/logout`,
    ])
    expect(preview.merge.items).toHaveLength(1)
    expect(preview.merge.items[0]).toMatchObject({
      id: ID.dupLocal,
      name: 'Local Dup',
      providerId: 'glm',
      keySuffix: 'rker',
      action: 'skipDuplicate',
      reason: '服务端已有同密钥凭证「Server Dup」',
    })
    expect(preview.merge.counts).toEqual({
      added: 0,
      updated: 0,
      skippedConflict: 0,
      skippedDuplicate: 1,
      skippedUnavailable: 0,
      serverOnly: 3,
      removed: 0,
      uploadTotal: 0,
      resultingServerTotal: 3,
    })
    expect(preview.overwrite.counts).toMatchObject({
      removed: 3,
      uploadTotal: 0,
      resultingServerTotal: 0,
    })
    expect(preview.merge.canApply).toBe(false)
    expect(preview.overwrite.canApply).toBe(false)
    expectNoSecretLeak(preview)
  })

  it('marks undecryptable local credentials as skipped and omits them from the upload', async () => {
    const { fetchImpl, calls } = mockFetch(
      pushHandler({
        import: (url, init) => {
          expect(url).toBe(`${BASE}/api/v1/backup/import?dryRun=true&mode=merge`)
          const upload = parseUpload(init)
          expect(upload.credentials.map((entry) => entry.id)).toEqual([
            ID.newLocal.toUpperCase(),
          ])
          return jsonResponse(200, {
            dryRun: true,
            mode: 'merge',
            added: [row(ID.newLocal, 'Local New', 'opencode', 'bearerAPIKey', 'cret', 0)],
            updated: [],
            conflicts: [],
            warnings: [],
          })
        },
      }),
    )
    const preview = await previewServerSyncPush(
      previewOptions(fetchImpl, {
        local: [
          localCredential(ID.broken, {
            name: 'Broken Local',
            providerId: 'glm',
            keySuffix: 'brok',
          }),
          localCredential(ID.newLocal, {
            name: 'Local New',
            providerId: 'opencode',
            credentialKind: 'bearerAPIKey',
            keySuffix: 'cret',
          }),
        ],
        displayOrder: [ID.broken, ID.newLocal],
        readLocalSecret: async (id) => {
          if (id === ID.broken) throw new Error('decrypt failed marker')
          return id === ID.newLocal ? 'local-new-secret' : null
        },
      }),
    )

    expect(calls.map((call) => call.url)).toEqual([
      `${BASE}/healthz`,
      `${BASE}/api/auth/login`,
      `${BASE}/api/v1/backup/export?mode=full`,
      `${BASE}/api/v1/backup/import?dryRun=true&mode=merge`,
      `${BASE}/api/auth/logout`,
    ])
    expect(preview.merge.items.map((item) => [item.action, item.name])).toEqual([
      ['add', 'Local New'],
      ['skipUnavailable', 'Broken Local'],
    ])
    expect(preview.merge.items[1]).toEqual({
      id: ID.broken,
      name: 'Broken Local',
      providerId: 'glm',
      keySuffix: 'brok',
      action: 'skipUnavailable',
      reason: '无法读取本机凭证密钥，已跳过',
    })
    expect(preview.merge.counts).toMatchObject({
      added: 1,
      skippedUnavailable: 1,
      uploadTotal: 1,
    })
    expectNoSecretLeak(preview, ['decrypt failed marker'])
  })
})

describe('server push apply client', () => {
  it('runs healthz → login → export → apply import (merge) → logout and returns a secret-free summary', async () => {
    const { fetchImpl, calls } = mockFetch(pushHandler())
    const result = await applyServerSyncPush(applyOptions(fetchImpl, 'merge'))

    expect(calls.map((call) => call.url)).toEqual([
      `${BASE}/healthz`,
      `${BASE}/api/auth/login`,
      `${BASE}/api/v1/backup/export?mode=full`,
      `${BASE}/api/v1/backup/import?dryRun=false&mode=merge`,
      `${BASE}/api/auth/logout`,
    ])
    for (const index of [1, 2, 3, 4]) {
      expect(calls[index].init.credentials).toBe('include')
    }
    const upload = parseUpload(calls[3].init)
    expect(upload.settings).toEqual(EXPORT_BACKUP.settings)
    expect(JSON.stringify(upload.settings)).toBe(JSON.stringify(EXPORT_BACKUP.settings))
    expect(upload.credentials.map((entry) => entry.id)).toEqual([
      ID.volcLocal.toUpperCase(),
      ID.newLocal.toUpperCase(),
      ID.existing.toUpperCase(),
    ])
    expect(upload.credentials.map((entry) => entry.secret)).toEqual([
      'local-volc-secret',
      'local-new-secret',
      'local-existing-secret',
    ])

    expect(result).toEqual({
      mode: 'merge',
      added: 2,
      updated: 1,
      skipped: 1,
      skippedConflict: 0,
      skippedDuplicate: 1,
      skippedUnavailable: 0,
      removed: 0,
      resultingServerTotal: 5,
      warnings: ['server warning'],
      address: BASE,
      summary: '推送到服务器完成：新增 2，更新 1，冲突跳过 0，重复跳过 1。',
    })
    expectNoSecretLeak(result)
  })

  it('applies overwrite with server-only deletions counted and reported', async () => {
    const { fetchImpl, calls } = mockFetch(pushHandler())
    const result = await applyServerSyncPush(applyOptions(fetchImpl, 'overwrite'))

    expect(calls.map((call) => call.url)).toEqual([
      `${BASE}/healthz`,
      `${BASE}/api/auth/login`,
      `${BASE}/api/v1/backup/export?mode=full`,
      `${BASE}/api/v1/backup/import?dryRun=false&mode=overwrite`,
      `${BASE}/api/auth/logout`,
    ])
    expect(calls[3].init.credentials).toBe('include')
    const upload = parseUpload(calls[3].init)
    expect(upload.settings).toEqual(EXPORT_BACKUP.settings)
    expect(upload.credentials).toHaveLength(3)
    expect(result).toEqual({
      mode: 'overwrite',
      added: 2,
      updated: 1,
      skipped: 1,
      skippedConflict: 0,
      skippedDuplicate: 1,
      skippedUnavailable: 0,
      removed: 2,
      resultingServerTotal: 3,
      warnings: ['server warning'],
      address: BASE,
      summary:
        '推送到服务器完成：新增 2，更新 1，冲突跳过 0，重复跳过 1，删除服务端独有 2 条。',
    })
    expectNoSecretLeak(result)
  })

  it('rejects applying when no credential is pushable and skips the import call', async () => {
    const { fetchImpl, calls } = mockFetch(pushHandler())
    const error = await captureError(
      applyServerSyncPush(
        applyOptions(fetchImpl, 'merge', {
          local: [
            localCredential(ID.dupLocal, {
              name: 'Local Dup',
              providerId: 'glm',
              keySuffix: 'rker',
            }),
          ],
          displayOrder: [ID.dupLocal],
        }),
      ),
    )
    expect(error.code).toBe('push_rejected')
    expect(error.message).toBe(SERVER_SYNC_MESSAGES.noPushableCredentials)
    expect(calls.map((call) => call.url)).toEqual([
      `${BASE}/healthz`,
      `${BASE}/api/auth/login`,
      `${BASE}/api/v1/backup/export?mode=full`,
      `${BASE}/api/auth/logout`,
    ])
    expect(error.message).not.toContain(PASSWORD_MARKER)
    expect(error.message).not.toContain('shared-secret-marker')
  })

  it('rejects an invalid mode before touching the network', async () => {
    const { fetchImpl, calls } = mockFetch(pushHandler())
    const error = await captureError(
      applyServerSyncPush(applyOptions(fetchImpl, 'bogus' as ServerSyncMode)),
    )
    expect(error.code).toBe('invalid_mode')
    expect(error.message).toBe(SERVER_SYNC_MESSAGES.invalidMode)
    expect(calls).toHaveLength(0)
  })
})

describe('server push error mapping', () => {
  const singleLocal = [
    localCredential(ID.newLocal, {
      name: 'Local New',
      providerId: 'opencode',
      credentialKind: 'bearerAPIKey',
      keySuffix: 'cret',
    }),
  ]
  const singleOptions = {
    local: singleLocal,
    displayOrder: [ID.newLocal],
    readLocalSecret: async () => 'local-new-secret',
  }

  it('maps import status codes and 400 error codes without leaking payloads', async () => {
    const cases: Array<{
      status: number
      body: unknown
      code: ServerSyncErrorCode
      message: string
    }> = [
      {
        status: 401,
        body: { error: { code: 'unauthorized', message: BODY_MARKER } },
        code: 'session_expired',
        message: SERVER_SYNC_MESSAGES.sessionExpired,
      },
      {
        status: 403,
        body: { error: { code: 'forbidden', message: BODY_MARKER } },
        code: 'session_expired',
        message: SERVER_SYNC_MESSAGES.sessionExpired,
      },
      {
        status: 404,
        body: { error: { code: 'not_found', message: BODY_MARKER } },
        code: 'unsupported_server',
        message: SERVER_SYNC_MESSAGES.unsupportedServer,
      },
      {
        status: 413,
        body: { error: { code: 'backup_too_large', message: BODY_MARKER } },
        code: 'backup_too_large',
        message: SERVER_SYNC_MESSAGES.backupTooLarge,
      },
      {
        status: 400,
        body: { error: { code: 'unsupported_schema', message: BODY_MARKER } },
        code: 'unsupported_server',
        message: SERVER_SYNC_MESSAGES.unsupportedServer,
      },
      {
        status: 400,
        body: { error: { code: 'invalid_settings', message: BODY_MARKER } },
        code: 'unsupported_server',
        message: SERVER_SYNC_MESSAGES.unsupportedServer,
      },
      {
        status: 400,
        body: {
          error: {
            code: 'invalid_credential',
            message: 'credential x has an unsupported providerID: future',
          },
        },
        code: 'unsupported_server',
        message: SERVER_SYNC_MESSAGES.unsupportedServer,
      },
      {
        status: 400,
        body: {
          error: {
            code: 'invalid_credential',
            message: 'credential x has an unsupported credentialKind: future',
          },
        },
        code: 'unsupported_server',
        message: SERVER_SYNC_MESSAGES.unsupportedServer,
      },
      {
        status: 400,
        body: { error: { code: 'backup_too_large', message: BODY_MARKER } },
        code: 'backup_too_large',
        message: SERVER_SYNC_MESSAGES.backupTooLarge,
      },
      {
        status: 400,
        body: { error: { code: 'invalid_credential', message: 'credential x has an empty secret' } },
        code: 'push_rejected',
        message: SERVER_SYNC_MESSAGES.pushRejected,
      },
      {
        status: 400,
        body: { error: { code: 'invalid_json', message: BODY_MARKER } },
        code: 'push_rejected',
        message: SERVER_SYNC_MESSAGES.pushRejected,
      },
      {
        status: 400,
        body: { error: { code: 'duplicate_credential_id', message: BODY_MARKER } },
        code: 'push_rejected',
        message: SERVER_SYNC_MESSAGES.pushRejected,
      },
      {
        status: 429,
        body: { error: { code: 'rate_limited', message: BODY_MARKER } },
        code: 'server_error',
        message: '服务端返回错误（HTTP 429），请稍后重试',
      },
      {
        status: 500,
        body: { error: { code: 'internal_error', message: BODY_MARKER } },
        code: 'server_error',
        message: '服务端返回错误（HTTP 500），请稍后重试',
      },
    ]

    for (const testCase of cases) {
      const { fetchImpl, calls } = mockFetch(
        pushHandler({
          import: () => jsonResponse(testCase.status, testCase.body),
        }),
      )
      const error = await captureError(
        previewServerSyncPush(previewOptions(fetchImpl, singleOptions)),
      )
      expect(error.code, `${testCase.status}`).toBe(testCase.code)
      expect(error.message).toBe(testCase.message)
      expect(error.message).not.toContain(PASSWORD_MARKER)
      expect(error.message).not.toContain('local-new-secret')
      expect(error.message).not.toContain(BODY_MARKER)
      expect(calls.map((call) => call.url)).toEqual([
        `${BASE}/healthz`,
        `${BASE}/api/auth/login`,
        `${BASE}/api/v1/backup/export?mode=full`,
        `${BASE}/api/v1/backup/import?dryRun=true&mode=merge`,
        `${BASE}/api/auth/logout`,
      ])
      expect(calls[4].init.credentials).toBe('include')
    }
  })

  it('maps push login failures (401, username_required, account_disabled, 409 setup, 429 lockout) without calling export or logout', async () => {
    const cases: Array<{
      handler: Handler
      code: ServerSyncErrorCode
      message: string
      retryAfterSeconds?: number
    }> = [
      {
        handler: () => jsonResponse(401, { error: { code: 'invalid_credentials', message: BODY_MARKER } }),
        code: 'invalid_password',
        message: SERVER_SYNC_MESSAGES.invalidPassword,
      },
      {
        handler: () => jsonResponse(400, { error: { code: 'username_required', message: BODY_MARKER } }),
        code: 'username_required',
        message: SERVER_SYNC_MESSAGES.usernameRequired,
      },
      {
        handler: () => jsonResponse(403, { error: { code: 'account_disabled', message: BODY_MARKER } }),
        code: 'account_disabled',
        message: SERVER_SYNC_MESSAGES.accountDisabled,
      },
      {
        handler: () => jsonResponse(403, { error: { code: 'forbidden', message: BODY_MARKER } }),
        code: 'server_error',
        message: '服务端返回错误（HTTP 403），请稍后重试',
      },
      {
        handler: () => jsonResponse(409, { error: { code: 'setup_required', message: BODY_MARKER } }),
        code: 'setup_required',
        message: SERVER_SYNC_MESSAGES.setupRequired,
      },
      {
        handler: () =>
          jsonResponse(429, { error: { code: 'locked', message: BODY_MARKER } }, { 'Retry-After': '120' }),
        code: 'locked',
        message: '登录尝试过多，已暂时锁定，请在约 2 分钟后重试',
        retryAfterSeconds: 120,
      },
      {
        handler: () => jsonResponse(404, { error: { code: 'not_found', message: BODY_MARKER } }),
        code: 'unsupported_server',
        message: SERVER_SYNC_MESSAGES.unsupportedServer,
      },
    ]
    for (const testCase of cases) {
      const { fetchImpl, calls } = mockFetch(pushHandler({ login: testCase.handler }))
      const error = await captureError(
        previewServerSyncPush(previewOptions(fetchImpl, singleOptions)),
      )
      expect(error.code).toBe(testCase.code)
      expect(error.message).toBe(testCase.message)
      if (testCase.retryAfterSeconds !== undefined) {
        expect(error.retryAfterSeconds).toBe(testCase.retryAfterSeconds)
      }
      expect(error.message).not.toContain(PASSWORD_MARKER)
      expect(error.message).not.toContain(BODY_MARKER)
      expect(calls.map((call) => call.url)).toEqual([
        `${BASE}/healthz`,
        `${BASE}/api/auth/login`,
      ])
    }
  })

  it('validates import response shape, dryRun/mode echo and logout after failures', async () => {
    const invalidBodies: unknown[] = [
      'not json marker local-new-secret',
      { dryRun: false, mode: 'merge', added: [], updated: [], conflicts: [], warnings: [] },
      { dryRun: true, mode: 'overwrite', added: [], updated: [], conflicts: [], warnings: [] },
      { dryRun: true, mode: 'merge', added: 'bad' },
      {
        dryRun: true,
        mode: 'merge',
        added: [row(ID.newLocal, 'x', 'unknown', 'apiKey', '', 0)],
      },
      {
        dryRun: true,
        mode: 'merge',
        added: [
          {
            id: ID.newLocal,
            name: 'x',
            providerId: 'opencode',
            credentialKind: 'apiKey',
            keySuffix: '',
            sortOrder: 0,
            enabled: true,
          },
        ],
        conflicts: [{ ...row(ID.newLocal, 'x', 'opencode', 'apiKey', '', 0) }],
      },
      { dryRun: true, mode: 'merge', added: [], warnings: [1] },
      { mode: 'merge', added: [] },
    ]

    for (const body of invalidBodies) {
      const { fetchImpl, calls } = mockFetch(
        pushHandler({ import: () => jsonResponse(200, body) }),
      )
      const error = await captureError(
        previewServerSyncPush(previewOptions(fetchImpl, singleOptions)),
      )
      expect(error.code).toBe('invalid_response')
      expect(error.message).toBe(SERVER_SYNC_MESSAGES.invalidResponse)
      expect(error.message).not.toContain(PASSWORD_MARKER)
      expect(error.message).not.toContain('not json')
      expect(error.message).not.toContain(BODY_MARKER)
      expect(calls).toHaveLength(5)
      expect(calls[4].url).toBe(`${BASE}/api/auth/logout`)
      expect(calls[4].init.credentials).toBe('include')
    }

    const applyMismatch = mockFetch(
      pushHandler({
        import: () =>
          jsonResponse(200, {
            dryRun: true,
            mode: 'merge',
            added: [],
            updated: [],
            conflicts: [],
            warnings: [],
          }),
      }),
    )
    const applyError = await captureError(
      applyServerSyncPush(applyOptions(applyMismatch.fetchImpl, 'merge', singleOptions)),
    )
    expect(applyError.code).toBe('invalid_response')
    expect(applyMismatch.calls).toHaveLength(5)
    expect(applyMismatch.calls[4].url).toBe(`${BASE}/api/auth/logout`)
  })

  it('aborts oversized upload documents locally before calling import and still logs out', async () => {
    const { fetchImpl, calls } = mockFetch(pushHandler())
    const error = await captureError(
      previewServerSyncPush(
        previewOptions(fetchImpl, { ...singleOptions, importMaxBytes: 64 }),
      ),
    )
    expect(error.code).toBe('backup_too_large')
    expect(error.message).toBe(SERVER_SYNC_MESSAGES.backupTooLarge)
    expect(calls.map((call) => call.url)).toEqual([
      `${BASE}/healthz`,
      `${BASE}/api/auth/login`,
      `${BASE}/api/v1/backup/export?mode=full`,
      `${BASE}/api/auth/logout`,
    ])
    expect(DEFAULT_IMPORT_MAX_BYTES).toBe(10 * 1024 * 1024)
  })

  it('maps export failures and malformed export settings, always logging out after login', async () => {
    const exportCases: Array<{
      handler: Handler
      code: ServerSyncErrorCode
      message?: string
    }> = [
      {
        handler: () => jsonResponse(401, { error: { code: 'unauthorized' } }),
        code: 'session_expired',
        message: SERVER_SYNC_MESSAGES.sessionExpired,
      },
      {
        handler: () => jsonResponse(500, { error: { code: 'x', message: BODY_MARKER } }),
        code: 'server_error',
        message: '服务端返回错误（HTTP 500），请稍后重试',
      },
      {
        handler: () => new Response('not json marker', { status: 200 }),
        code: 'invalid_response',
      },
      {
        handler: () =>
          jsonResponse(200, {
            schemaVersion: 1,
            exportedAt: '2026-12-21T00:00:00Z',
            credentials: [],
          }),
        code: 'invalid_response',
      },
      {
        handler: () =>
          jsonResponse(200, {
            schemaVersion: 1,
            exportedAt: '2026-12-21T00:00:00Z',
            settings: ['not', 'an', 'object'],
            credentials: [],
          }),
        code: 'invalid_response',
      },
      {
        handler: () => jsonResponse(200, { ...EXPORT_BACKUP, schemaVersion: 2 }),
        code: 'unsupported_server',
      },
      {
        handler: hangUntilAbort,
        code: 'timeout',
      },
    ]

    for (const testCase of exportCases) {
      const { fetchImpl, calls } = mockFetch(pushHandler({ export: testCase.handler }))
      const patch: Partial<ServerSyncPushOptions> =
        testCase.code === 'timeout' ? { ...singleOptions, timeouts: { exportMs: 15 } } : singleOptions
      const error = await captureError(
        previewServerSyncPush(previewOptions(fetchImpl, patch)),
      )
      expect(error.code).toBe(testCase.code)
      if (testCase.message) expect(error.message).toBe(testCase.message)
      expect(error.message).not.toContain(PASSWORD_MARKER)
      expect(error.message).not.toContain('local-new-secret')
      expect(error.message).not.toContain(BODY_MARKER)
      expect(calls.map((call) => call.url)).toEqual([
        `${BASE}/healthz`,
        `${BASE}/api/auth/login`,
        `${BASE}/api/v1/backup/export?mode=full`,
        `${BASE}/api/auth/logout`,
      ])
    }
  })

  it('maps unreachable health, permission/address guards and ignores logout failures', async () => {
    const healthFail = mockFetch(
      pushHandler({ health: () => jsonResponse(503, { error: 'down' }) }),
    )
    const healthError = await captureError(
      previewServerSyncPush(previewOptions(healthFail.fetchImpl, singleOptions)),
    )
    expect(healthError.code).toBe('unreachable')
    expect(healthError.message).toBe(SERVER_SYNC_MESSAGES.unreachable)
    expect(healthFail.calls).toHaveLength(1)

    const denied = mockFetch(pushHandler())
    const deniedError = await captureError(
      previewServerSyncPush(
        previewOptions(denied.fetchImpl, {
          ...singleOptions,
          hasHostPermission: async () => false,
        }),
      ),
    )
    expect(deniedError.code).toBe('host_permission')
    expect(deniedError.message).toBe(SERVER_SYNC_MESSAGES.hostPermission)
    expect(denied.calls).toHaveLength(0)

    const invalid = mockFetch(pushHandler())
    const invalidError = await captureError(
      previewServerSyncPush(
        previewOptions(invalid.fetchImpl, {
          ...singleOptions,
          baseUrl: 'ftp://mytoken.home',
        }),
      ),
    )
    expect(invalidError.code).toBe('invalid_address')
    expect(invalid.calls).toHaveLength(0)

    const logoutFails = [
      () => jsonResponse(500, { error: 'logout failed' }),
      () => {
        throw new TypeError('logout network error')
      },
      hangUntilAbort,
    ]
    for (const logout of logoutFails) {
      const mock = mockFetch(pushHandler({ logout }))
      const preview: ServerSyncPushPreviewResult = await previewServerSyncPush(
        previewOptions(mock.fetchImpl, { ...singleOptions, timeouts: { logoutMs: 15 } }),
      )
      expect(preview.merge.canApply).toBe(true)
      expect(mock.calls).toHaveLength(5)
      expect(mock.calls[4].url).toBe(`${BASE}/api/auth/logout`)
    }
  })

  it('times out a hanging import request and still logs out', async () => {
    const { fetchImpl, calls } = mockFetch(
      pushHandler({ import: hangUntilAbort }),
    )
    const error = await captureError(
      previewServerSyncPush(
        previewOptions(fetchImpl, { ...singleOptions, timeouts: { importMs: 15 } }),
      ),
    )
    expect(error.code).toBe('timeout')
    expect(error.message).toBe(SERVER_SYNC_MESSAGES.timeout)
    expect(calls).toHaveLength(5)
    expect(calls[4].url).toBe(`${BASE}/api/auth/logout`)
  })
})
