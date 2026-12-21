import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  applyServerSyncPush,
  createServerSyncService,
  previewServerSyncPush,
  serverSyncErrorResponse,
  type ServerSyncVault,
} from '../../src/background/serverSync'
import { SERVER_SYNC_MESSAGES, ServerSyncError, type ServerSyncMode } from '../../src/domain/serverSync'
import {
  DEFAULT_SETTINGS,
  type AccountSnapshot,
  type Credential,
  type ExtensionSettings,
  type SecretEnvelope,
  type StoredConfig,
} from '../../src/domain/types'
import {
  STORAGE_KEYS,
  clearMemoryStorage,
  getValue,
  loadConfig,
  loadSnapshots,
  saveConfig,
  saveSnapshots,
} from '../../src/storage/localStore'

const ID = {
  a: '11111111-1111-4111-8111-111111111111',
  b: '22222222-2222-4222-8222-222222222222',
  dup: '33333333-3333-4333-8333-333333333333',
  broken: '44444444-4444-4444-8444-444444444444',
  serverOnly: '55555555-5555-4555-8555-555555555555',
  serverDup: '66666666-6666-4666-8666-666666666666',
}

const DOCKER_SECRET_ID = 'docker-token'
const PASSWORD_MARKER = 'admin-password-marker'

function seal(plaintext: string): SecretEnvelope {
  return {
    v: 1,
    algorithm: 'AES-256-GCM',
    iv: 'iv',
    ct: Buffer.from(plaintext, 'utf8').toString('base64'),
  }
}

interface FakeVault extends ServerSyncVault {
  encryptCalls: string[]
  decryptCalls: string[]
}

function fakeVault(): FakeVault {
  const vault: FakeVault = {
    encryptCalls: [],
    decryptCalls: [],
    async encrypt(plaintext: string) {
      vault.encryptCalls.push(plaintext)
      return seal(plaintext)
    },
    async decrypt(envelope: SecretEnvelope) {
      const plaintext = Buffer.from(envelope.ct, 'base64').toString('utf8')
      vault.decryptCalls.push(plaintext)
      if (plaintext.startsWith('broken:')) throw new Error('decrypt failed')
      return plaintext
    },
  }
  return vault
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

const RICH_SETTINGS: ExtensionSettings = {
  ...DEFAULT_SETTINGS,
  mode: 'standalone',
  refreshMinutes: 15,
  appearance: 'dark',
  warningThreshold: 73,
  criticalThreshold: 91,
  autoSwitchThreshold: 55,
  menuBarStyle: 'bar',
  iconColorScheme: 'dark',
  pinnedCredentialId: null,
  hideUnits: true,
  notificationsEnabled: false,
  quietHoursEnabled: false,
  quietStart: '22:30',
  quietEnd: '07:15',
  dockerBaseUrl: 'https://docker.local',
  allowInsecureLocalHttp: true,
}

function defaultCredentials(): Credential[] {
  return [
    localCredential(ID.a, {
      name: 'Local A',
      providerId: 'deepseek',
      credentialKind: 'apiKey',
      sortOrder: 0,
      metadata: { region: 'cn' },
      keySuffix: 'cret',
    }),
    localCredential(ID.b, {
      name: 'Local B',
      providerId: 'glm',
      credentialKind: 'apiKey',
      sortOrder: 1,
      metadata: { baseURL: 'https://glm.example.com', bogus: 'drop-me' },
      keySuffix: 'cret',
    }),
    localCredential(ID.dup, {
      name: 'DupLocal',
      providerId: 'glm',
      credentialKind: 'apiKey',
      sortOrder: 2,
      metadata: {},
      keySuffix: 'rker',
    }),
  ]
}

const DEFAULT_DISPLAY_ORDER = [ID.b, ID.a, ID.dup]

function defaultSecrets(): Record<string, SecretEnvelope> {
  return {
    [ID.a]: seal('local-a-secret'),
    [ID.b]: seal('local-b-secret'),
    [ID.dup]: seal('shared-secret'),
    [DOCKER_SECRET_ID]: seal('mt_docker_token'),
  }
}

interface ServerCredentialInput {
  id: string
  name: string
  secret: string
  providerId?: Credential['providerId']
  sortOrder?: number
  isEnabled?: boolean
  credentialKind?: Credential['credentialKind']
  metadata?: Record<string, string>
}

function backupDocument(credentials: ServerCredentialInput[]) {
  return {
    schemaVersion: 1,
    exportedAt: '2026-12-21T00:00:00Z',
    settings: {
      appearance: 'light',
      refreshMinutes: 30,
      thresholds: { low: 50, high: 99 },
      notificationsEnabled: false,
      futureServerFlag: 'keep-server',
      nestedUnknown: { flag: true, values: [1, 2] },
      serverSettingMarker: 'server-setting-marker',
    },
    credentials: credentials.map((credential, index) => ({
      id: credential.id.toUpperCase(),
      name: credential.name,
      secret: credential.secret,
      sortOrder: credential.sortOrder ?? index,
      isEnabled: credential.isEnabled ?? true,
      providerID: credential.providerId ?? 'deepseek',
      credentialKind: credential.credentialKind ?? 'apiKey',
      metadata: credential.metadata ?? {},
    })),
  }
}

function defaultBackup() {
  return backupDocument([
    {
      id: ID.a,
      name: 'Server A',
      providerId: 'deepseek',
      secret: 'server-a-secret',
      sortOrder: 0,
    },
    {
      id: ID.serverOnly,
      name: 'Server Only',
      providerId: 'opencode',
      secret: 'server-only-secret',
      sortOrder: 1,
    },
    {
      id: ID.serverDup,
      name: 'Server Dup',
      providerId: 'glm',
      secret: 'shared-secret',
      sortOrder: 2,
    },
  ])
}

function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'content-type': 'application/json' },
  })
}

interface UploadFile {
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

interface Harness {
  service: ReturnType<typeof createServerSyncService>
  vault: FakeVault
  afterApply: ReturnType<typeof vi.fn>
  fetchCalls: Array<{ url: string; init: RequestInit }>
}

function createHarness(
  backup: ReturnType<typeof backupDocument>,
  options: { vault?: FakeVault; loginStatus?: number; loginBody?: unknown } = {},
): Harness {
  const fetchCalls: Array<{ url: string; init: RequestInit }> = []
  const fetchImpl = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url =
      typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url
    fetchCalls.push({ url, init: init ?? {} })
    if (url.endsWith('/healthz')) return jsonResponse(200, { status: 'ok' })
    if (url.endsWith('/api/auth/login')) {
      if (options.loginStatus) {
        return jsonResponse(
          options.loginStatus,
          options.loginBody ?? { error: { code: 'invalid_credentials' } },
        )
      }
      return jsonResponse(200, { authenticated: true })
    }
    if (url.includes('/api/v1/backup/export?mode=full')) return jsonResponse(200, backup)
    if (url.includes('/api/v1/backup/import?')) {
      const parsedUrl = new URL(url)
      const dryRun = parsedUrl.searchParams.get('dryRun') === 'true'
      const mode = parsedUrl.searchParams.get('mode') ?? 'merge'
      const upload = JSON.parse(String(init?.body ?? '{}')) as UploadFile
      const serverIds = new Set(
        backup.credentials.map((credential) => credential.id.toLowerCase()),
      )
      const added: Array<Record<string, unknown>> = []
      const updated: Array<Record<string, unknown>> = []
      for (const credential of upload.credentials) {
        const id = credential.id.toLowerCase()
        const row = {
          id,
          name: credential.name,
          providerId: credential.providerID,
          credentialKind: credential.credentialKind,
          keySuffix: credential.secret.slice(-4),
          sortOrder: credential.sortOrder,
          enabled: credential.isEnabled,
        }
        if (serverIds.has(id)) updated.push(row)
        else added.push(row)
      }
      return jsonResponse(200, {
        dryRun,
        mode,
        added,
        updated,
        conflicts: [],
        warnings: dryRun ? [] : ['server warning'],
      })
    }
    if (url.endsWith('/api/auth/logout')) return jsonResponse(200, { ok: true })
    throw new Error(`unexpected url ${url}`)
  }) as unknown as typeof fetch

  const vault = options.vault ?? fakeVault()
  const afterApply = vi.fn()
  const service = createServerSyncService({
    pushPreview: (request) =>
      previewServerSyncPush({
        ...request,
        fetchImpl,
        hasHostPermission: async () => true,
        now: new Date('2026-12-21T12:00:00.123Z'),
      }),
    pushApply: (request) =>
      applyServerSyncPush({
        ...request,
        fetchImpl,
        hasHostPermission: async () => true,
        now: new Date('2026-12-21T12:00:00.123Z'),
      }),
    vault,
    afterApply,
  })
  return { service, vault, afterApply, fetchCalls }
}

async function seedConfig(options: {
  settings?: Partial<ExtensionSettings>
  credentials?: Credential[]
  displayOrder?: string[]
  secrets?: Record<string, SecretEnvelope>
  backupSettings?: Record<string, unknown>
} = {}): Promise<StoredConfig> {
  const credentials = options.credentials ?? defaultCredentials()
  const secrets = options.secrets ?? defaultSecrets()
  await saveConfig({
    settings: { ...RICH_SETTINGS, ...(options.settings ?? {}) },
    credentials,
    displayOrder: options.displayOrder ?? DEFAULT_DISPLAY_ORDER,
    secrets,
    backupSettings: options.backupSettings ?? {
      appearance: 'light',
      customFlag: true,
      thresholds: { low: 10, high: 20 },
    },
    updatedAt: 123,
  })
  return loadConfig()
}

function snapshotFor(credentialId: string): AccountSnapshot {
  return {
    credentialId,
    providerId: 'deepseek',
    kind: 'balance',
    planName: 'plan',
    statusText: '',
    billingMode: '',
    subscriptionEndAt: null,
    healthStatus: 'normal',
    fetchedAt: 100,
    allowedModels: [],
    metrics: [],
    lastError: '',
    autoPaused: false,
    pauseReason: '',
    cooldownUntil: null,
  }
}

function parseUpload(call: { init: RequestInit }): UploadFile {
  return JSON.parse(String(call.init.body)) as UploadFile
}

beforeEach(() => {
  clearMemoryStorage()
  vi.restoreAllMocks()
})

describe('server push background service', () => {
  it('pushPreview reads local config, builds preview plans and never writes local state or leaks secrets', async () => {
    const before = await seedConfig()
    const beforeSnapshots = { [ID.a]: snapshotFor(ID.a) }
    await saveSnapshots(beforeSnapshots)
    const backup = defaultBackup()
    const { service, vault, afterApply, fetchCalls } = createHarness(backup)

    const preview = await service.pushPreview({
      baseUrl: 'HTTPS://MyToken.Home:443/',
      password: PASSWORD_MARKER,
    })

    expect(preview.address).toBe('https://mytoken.home')
    expect(preview.defaultMode).toBe('merge')
    expect(preview.merge.items.map((item) => [item.action, item.name])).toEqual([
      ['add', 'Local B'],
      ['update', 'Local A'],
      ['skipDuplicate', 'DupLocal'],
    ])
    expect(preview.merge.items[2]).toMatchObject({
      id: ID.dup,
      providerId: 'glm',
      keySuffix: 'rker',
      reason: '服务端已有同密钥凭证「Server Dup」',
    })
    expect(preview.merge.serverOnly.map((entry) => entry.name)).toEqual([
      'Server Only',
      'Server Dup',
    ])
    expect(preview.merge.counts).toEqual({
      added: 1,
      updated: 1,
      skippedConflict: 0,
      skippedDuplicate: 1,
      skippedUnavailable: 0,
      serverOnly: 2,
      removed: 0,
      uploadTotal: 2,
      resultingServerTotal: 4,
    })
    expect(preview.overwrite.counts).toEqual({
      added: 1,
      updated: 1,
      skippedConflict: 0,
      skippedDuplicate: 1,
      skippedUnavailable: 0,
      serverOnly: 2,
      removed: 2,
      uploadTotal: 2,
      resultingServerTotal: 2,
    })
    expect(preview.merge.canApply).toBe(true)
    expect(preview.overwrite.canApply).toBe(true)
    expect(preview.warnings).toEqual([])

    const serialized = JSON.stringify(preview)
    for (const marker of [
      PASSWORD_MARKER,
      'local-a-secret',
      'local-b-secret',
      'server-a-secret',
      'server-only-secret',
      'shared-secret',
      'mt_docker_token',
      'server-setting-marker',
      'serverSettingMarker',
      'keep-server',
      'secret',
    ]) {
      expect(serialized).not.toContain(marker)
    }
    for (const item of [...preview.merge.items, ...preview.overwrite.items]) {
      expect('secret' in item).toBe(false)
    }

    // Preview never writes config, snapshots, connection stores or encrypts anything.
    expect(await loadConfig()).toEqual(before)
    expect(await getValue<StoredConfig | null>(STORAGE_KEYS.config, null)).toEqual(before)
    expect(await loadSnapshots()).toEqual(beforeSnapshots)
    expect(await getValue(STORAGE_KEYS.serverSyncAddress, undefined)).toBeUndefined()
    expect(await getValue(STORAGE_KEYS.serverSyncPasswords, undefined)).toBeUndefined()
    expect(vault.encryptCalls).toEqual([])
    expect(vault.decryptCalls).toEqual(
      expect.arrayContaining(['local-a-secret', 'local-b-secret', 'shared-secret']),
    )
    expect(vault.decryptCalls).not.toContain('mt_docker_token')
    expect(afterApply).not.toHaveBeenCalled()

    expect(fetchCalls.map((call) => call.url)).toEqual([
      'https://mytoken.home/healthz',
      'https://mytoken.home/api/auth/login',
      'https://mytoken.home/api/v1/backup/export?mode=full',
      'https://mytoken.home/api/v1/backup/import?dryRun=true&mode=merge',
      'https://mytoken.home/api/auth/logout',
    ])
    expect(fetchCalls.map((call) => call.init.method)).toEqual([
      'GET',
      'POST',
      'GET',
      'POST',
      'POST',
    ])
    for (const index of [1, 2, 3, 4]) {
      expect(fetchCalls[index].init.credentials).toBe('include')
    }

    const upload = parseUpload(fetchCalls[3])
    expect(upload.schemaVersion).toBe(1)
    expect(upload.exportedAt).toBe('2026-12-21T12:00:00Z')
    expect(upload.settings).toEqual(backup.settings)
    expect(JSON.stringify(upload.settings)).toBe(JSON.stringify(backup.settings))
    expect(upload.settings.futureServerFlag).toBe('keep-server')
    expect(upload.settings.nestedUnknown).toEqual({ flag: true, values: [1, 2] })
    expect(upload.settings.autoSwitchThreshold).toBeUndefined()
    expect(upload.settings.mode).toBeUndefined()
    expect(upload.credentials).toEqual([
      {
        id: ID.b.toUpperCase(),
        name: 'Local B',
        secret: 'local-b-secret',
        sortOrder: 0,
        isEnabled: true,
        providerID: 'glm',
        credentialKind: 'apiKey',
        metadata: { baseURL: 'https://glm.example.com' },
      },
      {
        id: ID.a.toUpperCase(),
        name: 'Local A',
        secret: 'local-a-secret',
        sortOrder: 1,
        isEnabled: true,
        providerID: 'deepseek',
        credentialKind: 'apiKey',
        metadata: { region: 'cn' },
      },
    ])
  })

  it('pushPreview skips undecryptable local secrets and marks them as skipped rows', async () => {
    const before = await seedConfig({
      credentials: [
        localCredential(ID.broken, {
          name: 'Broken Local',
          providerId: 'glm',
          sortOrder: 0,
          keySuffix: 'oken',
        }),
        localCredential(ID.a, {
          name: 'Local A',
          providerId: 'deepseek',
          sortOrder: 1,
          metadata: { region: 'cn' },
          keySuffix: 'cret',
        }),
      ],
      displayOrder: [ID.broken, ID.a],
      secrets: {
        [ID.broken]: seal('broken:envelope'),
        [ID.a]: seal('local-a-secret'),
      },
    })
    const { service, vault, fetchCalls } = createHarness(defaultBackup())

    const preview = await service.pushPreview({
      baseUrl: 'https://mytoken.home',
      password: PASSWORD_MARKER,
    })

    expect(preview.merge.items.map((item) => [item.action, item.name])).toEqual([
      ['update', 'Local A'],
      ['skipUnavailable', 'Broken Local'],
    ])
    expect(preview.merge.items[1]).toEqual({
      id: ID.broken,
      name: 'Broken Local',
      providerId: 'glm',
      keySuffix: 'oken',
      action: 'skipUnavailable',
      reason: '无法读取本机凭证密钥，已跳过',
    })
    expect(preview.merge.counts).toMatchObject({
      added: 0,
      updated: 1,
      skippedUnavailable: 1,
      uploadTotal: 1,
      serverOnly: 2,
      resultingServerTotal: 3,
    })
    expect(fetchCalls.map((call) => call.url)).toEqual([
      'https://mytoken.home/healthz',
      'https://mytoken.home/api/auth/login',
      'https://mytoken.home/api/v1/backup/export?mode=full',
      'https://mytoken.home/api/v1/backup/import?dryRun=true&mode=merge',
      'https://mytoken.home/api/auth/logout',
    ])
    const upload = parseUpload(fetchCalls[3])
    expect(upload.credentials.map((entry) => entry.id)).toEqual([ID.a.toUpperCase()])
    expect(vault.encryptCalls).toEqual([])
    expect(await loadConfig()).toEqual(before)
    expect(JSON.stringify(preview)).not.toContain('broken:envelope')
    expect(JSON.stringify(preview)).not.toContain('local-a-secret')
  })

  it('pushApply merge sends the upload and returns a summary without touching local config', async () => {
    const before = await seedConfig()
    const beforeSnapshots = { [ID.a]: snapshotFor(ID.a), [ID.b]: snapshotFor(ID.b) }
    await saveSnapshots(beforeSnapshots)
    const backup = defaultBackup()
    const { service, vault, afterApply, fetchCalls } = createHarness(backup)

    const result = await service.pushApply({
      baseUrl: 'https://mytoken.home/',
      password: PASSWORD_MARKER,
      mode: 'merge',
    })

    expect(result).toEqual({
      mode: 'merge',
      added: 1,
      updated: 1,
      skipped: 1,
      skippedConflict: 0,
      skippedDuplicate: 1,
      skippedUnavailable: 0,
      removed: 0,
      resultingServerTotal: 4,
      warnings: ['server warning'],
      address: 'https://mytoken.home',
      summary: '推送到服务器完成：新增 1，更新 1，冲突跳过 0，重复跳过 1。',
    })
    expect(JSON.stringify(result)).not.toContain(PASSWORD_MARKER)
    expect(JSON.stringify(result)).not.toContain('local-a-secret')
    expect(JSON.stringify(result)).not.toContain('local-b-secret')
    expect(JSON.stringify(result)).not.toContain('shared-secret')
    expect(JSON.stringify(result)).not.toContain('server-setting-marker')
    expect(JSON.stringify(result)).not.toContain('secret')

    expect(fetchCalls.map((call) => call.url)).toEqual([
      'https://mytoken.home/healthz',
      'https://mytoken.home/api/auth/login',
      'https://mytoken.home/api/v1/backup/export?mode=full',
      'https://mytoken.home/api/v1/backup/import?dryRun=false&mode=merge',
      'https://mytoken.home/api/auth/logout',
    ])
    for (const index of [1, 2, 3, 4]) {
      expect(fetchCalls[index].init.credentials).toBe('include')
    }
    const upload = parseUpload(fetchCalls[3])
    expect(upload.settings).toEqual(backup.settings)
    expect(upload.credentials.map((entry) => entry.id)).toEqual([
      ID.b.toUpperCase(),
      ID.a.toUpperCase(),
    ])
    expect(upload.credentials.map((entry) => entry.secret)).toEqual([
      'local-b-secret',
      'local-a-secret',
    ])

    // Pushing never mutates local settings, credentials, secrets, snapshots or icon state.
    expect(await loadConfig()).toEqual(before)
    expect(await getValue<StoredConfig | null>(STORAGE_KEYS.config, null)).toEqual(before)
    expect(await loadSnapshots()).toEqual(beforeSnapshots)
    expect(vault.encryptCalls).toEqual([])
    expect(afterApply).not.toHaveBeenCalled()
  })

  it('pushApply overwrite reports server-only deletions and leaves local state untouched', async () => {
    const before = await seedConfig()
    const backup = defaultBackup()
    const { service, vault, afterApply, fetchCalls } = createHarness(backup)

    const result = await service.pushApply({
      baseUrl: 'https://mytoken.home',
      password: PASSWORD_MARKER,
      mode: 'overwrite',
    })

    expect(result).toEqual({
      mode: 'overwrite',
      added: 1,
      updated: 1,
      skipped: 1,
      skippedConflict: 0,
      skippedDuplicate: 1,
      skippedUnavailable: 0,
      removed: 2,
      resultingServerTotal: 2,
      warnings: ['server warning'],
      address: 'https://mytoken.home',
      summary:
        '推送到服务器完成：新增 1，更新 1，冲突跳过 0，重复跳过 1，删除服务端独有 2 条。',
    })
    expect(fetchCalls.map((call) => call.url)).toEqual([
      'https://mytoken.home/healthz',
      'https://mytoken.home/api/auth/login',
      'https://mytoken.home/api/v1/backup/export?mode=full',
      'https://mytoken.home/api/v1/backup/import?dryRun=false&mode=overwrite',
      'https://mytoken.home/api/auth/logout',
    ])
    const upload = parseUpload(fetchCalls[3])
    expect(upload.settings).toEqual(backup.settings)
    expect(upload.credentials.map((entry) => entry.id)).toEqual([
      ID.b.toUpperCase(),
      ID.a.toUpperCase(),
    ])
    expect(await loadConfig()).toEqual(before)
    expect(vault.encryptCalls).toEqual([])
    expect(afterApply).not.toHaveBeenCalled()
  })

  it('pushApply rejects when every local credential is a duplicate without calling import', async () => {
    const before = await seedConfig({
      credentials: [
        localCredential(ID.dup, {
          name: 'DupLocal',
          providerId: 'glm',
          keySuffix: 'rker',
        }),
      ],
      displayOrder: [ID.dup],
      secrets: { [ID.dup]: seal('shared-secret') },
    })
    const { service, vault, fetchCalls } = createHarness(defaultBackup())

    let thrown: unknown
    try {
      await service.pushApply({
        baseUrl: 'https://mytoken.home',
        password: PASSWORD_MARKER,
        mode: 'merge',
      })
    } catch (error) {
      thrown = error
    }
    expect(thrown).toBeInstanceOf(ServerSyncError)
    const error = thrown as ServerSyncError
    expect(error.code).toBe('push_rejected')
    expect(error.message).toBe('本机没有可推送的凭证，请先添加凭证后再试')
    expect(error.message).not.toContain(PASSWORD_MARKER)
    expect(fetchCalls.map((call) => call.url)).toEqual([
      'https://mytoken.home/healthz',
      'https://mytoken.home/api/auth/login',
      'https://mytoken.home/api/v1/backup/export?mode=full',
      'https://mytoken.home/api/auth/logout',
    ])
    expect(fetchCalls[3].init.credentials).toBe('include')
    expect(await loadConfig()).toEqual(before)
    expect(vault.encryptCalls).toEqual([])
  })

  it('propagates login errors with actionable codes and never writes config', async () => {
    const before = await seedConfig()
    const { service, fetchCalls } = createHarness(defaultBackup(), {
      loginStatus: 401,
      loginBody: { error: { code: 'invalid_credentials', message: 'invalid password' } },
    })

    let thrown: unknown
    try {
      await service.pushPreview({
        baseUrl: 'https://mytoken.home',
        password: 'wrong-password',
      })
    } catch (error) {
      thrown = error
    }
    expect(thrown).toBeInstanceOf(ServerSyncError)
    const serverError = thrown as ServerSyncError
    expect(serverError.code).toBe('invalid_password')
    expect(serverError.message).not.toContain('wrong-password')
    expect(serverSyncErrorResponse(serverError)).toEqual({
      ok: false,
      error: SERVER_SYNC_MESSAGES.invalidPassword,
      code: 'invalid_password',
    })
    expect(fetchCalls.map((call) => call.url)).toEqual([
      'https://mytoken.home/healthz',
      'https://mytoken.home/api/auth/login',
    ])
    expect(await loadConfig()).toEqual(before)
  })

  it('forwards the optional username to pushPreview and pushApply login requests', async () => {
    await seedConfig()
    const { service, fetchCalls } = createHarness(defaultBackup())

    await service.pushPreview({
      baseUrl: 'https://mytoken.home',
      password: PASSWORD_MARKER,
      username: '  Alice  ',
    })
    expect(JSON.parse(String(fetchCalls[1].init.body))).toEqual({
      username: 'Alice',
      password: PASSWORD_MARKER,
    })

    fetchCalls.length = 0
    await service.pushApply({
      baseUrl: 'https://mytoken.home',
      password: PASSWORD_MARKER,
      username: 'alice',
      mode: 'merge',
    })
    expect(JSON.parse(String(fetchCalls[1].init.body))).toEqual({
      username: 'alice',
      password: PASSWORD_MARKER,
    })
  })

  it('maps username_required and account_disabled push login failures', async () => {
    await seedConfig()
    const cases = [
      {
        status: 400,
        body: { error: { code: 'username_required' } },
        code: 'username_required',
        message: SERVER_SYNC_MESSAGES.usernameRequired,
      },
      {
        status: 403,
        body: { error: { code: 'account_disabled' } },
        code: 'account_disabled',
        message: SERVER_SYNC_MESSAGES.accountDisabled,
      },
    ] as const

    for (const testCase of cases) {
      const { service, fetchCalls } = createHarness(defaultBackup(), {
        loginStatus: testCase.status,
        loginBody: testCase.body,
      })
      let thrown: unknown
      try {
        await service.pushPreview({ baseUrl: 'https://mytoken.home', password: 'pw' })
      } catch (error) {
        thrown = error
      }
      expect(thrown).toBeInstanceOf(ServerSyncError)
      const error = thrown as ServerSyncError
      expect(error.code).toBe(testCase.code)
      expect(error.message).toBe(testCase.message)
      expect(fetchCalls.map((call) => call.url)).toEqual([
        'https://mytoken.home/healthz',
        'https://mytoken.home/api/auth/login',
      ])
    }
  })

  it('rejects an invalid push mode before fetching', async () => {
    await seedConfig()
    const { service, fetchCalls } = createHarness(defaultBackup())

    let thrown: unknown
    try {
      await service.pushApply({
        baseUrl: 'https://mytoken.home',
        password: PASSWORD_MARKER,
        mode: 'sideways' as ServerSyncMode,
      })
    } catch (error) {
      thrown = error
    }
    expect(thrown).toBeInstanceOf(ServerSyncError)
    expect((thrown as ServerSyncError).code).toBe('invalid_mode')
    expect(fetchCalls).toHaveLength(0)
  })
})
