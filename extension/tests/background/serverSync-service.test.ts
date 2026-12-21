import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  createServerSyncService,
  fetchServerSyncBackup,
  serverSyncErrorResponse,
  type ServerSyncVault,
} from '../../src/background/serverSync'
import { SERVER_SYNC_MESSAGES, ServerSyncError } from '../../src/domain/serverSync'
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
  c: '33333333-3333-4333-8333-333333333333',
  d: '44444444-4444-4444-8444-444444444444',
  conflict: '55555555-5555-4555-8555-555555555555',
  dupSource: '66666666-6666-4666-8666-666666666666',
  addA: '77777777-7777-4777-8777-777777777777',
  addB: '88888888-8888-4888-8888-888888888888',
}

const DOCKER_SECRET_ID = 'docker-token'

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

function fakeVault(options: { failEncrypt?: boolean | (() => boolean) } = {}): FakeVault {
  const vault: FakeVault = {
    encryptCalls: [],
    decryptCalls: [],
    async encrypt(plaintext: string) {
      vault.encryptCalls.push(plaintext)
      const shouldFail = typeof options.failEncrypt === 'function' ? options.failEncrypt() : options.failEncrypt
      if (shouldFail) throw new Error('encrypt failed')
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
    exportedAt: '2026-12-19T00:00:00Z',
    settings: {
      appearance: 'light',
      refreshMinutes: 30,
      thresholds: { low: 50, high: 99 },
      notificationsEnabled: false,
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

function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'content-type': 'application/json' },
  })
}

interface Harness {
  service: ReturnType<typeof createServerSyncService>
  vault: FakeVault
  afterApply: ReturnType<typeof vi.fn>
  fetchCalls: Array<{ url: string; init: RequestInit }>
  serverFailLogin?: number
}

function createHarness(
  backup: ReturnType<typeof backupDocument>,
  options: { vault?: FakeVault; loginStatus?: number; loginBody?: unknown } = {},
): Harness {
  const fetchCalls: Array<{ url: string; init: RequestInit }> = []
  const fetchImpl = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url
    fetchCalls.push({ url, init: init ?? {} })
    if (url.endsWith('/healthz')) return jsonResponse(200, { status: 'ok' })
    if (url.endsWith('/api/auth/login')) {
      if (options.loginStatus) {
        return jsonResponse(options.loginStatus, options.loginBody ?? { error: { code: 'x' } })
      }
      return jsonResponse(200, { authenticated: true })
    }
    if (url.includes('/api/v1/backup/export?mode=full')) return jsonResponse(200, backup)
    if (url.endsWith('/api/auth/logout')) return jsonResponse(200, { ok: true })
    throw new Error(`unexpected url ${url}`)
  }) as unknown as typeof fetch

  const vault = options.vault ?? fakeVault()
  const afterApply = vi.fn()
  const service = createServerSyncService({
    fetchBackup: (request) =>
      fetchServerSyncBackup({
        ...request,
        fetchImpl,
        hasHostPermission: async () => true,
      }),
    vault,
    afterApply,
  })
  return { service, vault, afterApply, fetchCalls }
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

function fixtureCredentials(): Credential[] {
  return [
    localCredential(ID.a, { name: 'Local A', sortOrder: 0 }),
    localCredential(ID.b, { name: 'Local B', providerId: 'glm', sortOrder: 1 }),
    localCredential(ID.c, { name: 'Local C', providerId: 'opencode', sortOrder: 2 }),
    localCredential(ID.conflict, { name: 'Local Conflict', providerId: 'glm', sortOrder: 3 }),
    localCredential(ID.d, { name: 'DupLocal', providerId: 'deepseek', sortOrder: 4 }),
  ]
}

const FIXTURE_DISPLAY_ORDER = [ID.b, ID.a, ID.d, ID.conflict, ID.c]

const FIXTURE_SECRETS: Record<string, string> = {
  [ID.a]: 'local-a-secret',
  [ID.b]: 'local-b-secret',
  [ID.c]: 'local-c-secret',
  [ID.conflict]: 'local-conflict-secret',
  [ID.d]: 'shared-secret',
  [DOCKER_SECRET_ID]: 'mt_docker_token',
}

async function seedConfig(options: {
  settings?: Partial<ExtensionSettings>
  credentials?: Credential[]
  displayOrder?: string[]
  secrets?: Record<string, SecretEnvelope>
  backupSettings?: Record<string, unknown>
} = {}): Promise<StoredConfig> {
  const credentials = options.credentials ?? fixtureCredentials()
  const secrets =
    options.secrets ??
    Object.fromEntries(
      Object.entries(FIXTURE_SECRETS).map(([id, plaintext]) => [id, seal(plaintext)]),
    )
  await saveConfig({
    settings: { ...RICH_SETTINGS, ...(options.settings ?? {}) },
    credentials,
    displayOrder: options.displayOrder ?? FIXTURE_DISPLAY_ORDER,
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

beforeEach(() => {
  clearMemoryStorage()
  vi.restoreAllMocks()
})

describe('server sync background service', () => {
  it('preview computes merge/overwrite summaries without writing storage or leaking secrets', async () => {
    const before = await seedConfig()
    const beforeSnapshots = { [ID.a]: snapshotFor(ID.a) }
    await saveSnapshots(beforeSnapshots)

    const backup = backupDocument([
      { id: ID.addA, name: 'Server Add A', providerId: 'glm', secret: 'server-add-a', sortOrder: 0 },
      { id: ID.dupSource, name: 'Server Dup', providerId: 'deepseek', secret: 'shared-secret', sortOrder: 1 },
      { id: ID.a, name: 'Server A', providerId: 'deepseek', secret: 'server-a-secret', sortOrder: 2 },
      { id: ID.conflict, name: 'Server Conflict', providerId: 'deepseek', secret: 'server-conflict', sortOrder: 3 },
      { id: ID.addB, name: 'Server Add B', providerId: 'opencode', secret: 'server-add-b', sortOrder: 4 },
    ])
    const { service, vault, fetchCalls } = createHarness(backup)

    const preview = await service.preview({
      baseUrl: 'HTTPS://MyToken.Home:443/',
      password: 'admin-password-marker',
    })

    expect(preview.address).toBe('https://mytoken.home')
    expect(preview.defaultMode).toBe('merge')
    expect(preview.merge.counts).toEqual({
      added: 2,
      updated: 1,
      skippedConflict: 1,
      skippedDuplicate: 1,
      localOnly: 3,
      removed: 0,
      resultingTotal: 7,
    })
    expect(preview.overwrite.counts).toEqual({
      added: 3,
      updated: 2,
      skippedConflict: 0,
      skippedDuplicate: 0,
      localOnly: 3,
      removed: 3,
      resultingTotal: 5,
    })
    expect(preview.merge.items.find((item) => item.id === ID.dupSource)).toMatchObject({
      action: 'skipDuplicate',
      reason: '本地已有同供应商同密钥的「DupLocal」',
    })
    expect(preview.merge.items.find((item) => item.id === ID.conflict)).toMatchObject({
      action: 'skipConflict',
      reason: '本地同 ID 凭证属于智谱 GLM「Local Conflict」，不会覆盖',
    })
    expect(preview.merge.localOnly.map((item) => item.id)).toEqual([ID.b, ID.d, ID.c])

    const serialized = JSON.stringify(preview)
    for (const secret of [
      'admin-password-marker',
      'server-add-a',
      'server-a-secret',
      'server-conflict',
      'server-add-b',
      'local-a-secret',
      'shared-secret',
    ]) {
      expect(serialized).not.toContain(secret)
    }
    for (const item of [...preview.merge.items, ...preview.overwrite.items]) {
      expect('secret' in item).toBe(false)
    }

    // Preview never writes config, snapshots or sync connection stores.
    expect(await loadConfig()).toEqual(before)
    expect(await getValue<StoredConfig | null>(STORAGE_KEYS.config, null)).toEqual(before)
    expect(await loadSnapshots()).toEqual(beforeSnapshots)
    expect(await getValue(STORAGE_KEYS.serverSyncAddress, undefined)).toBeUndefined()
    expect(await getValue(STORAGE_KEYS.serverSyncPasswords, undefined)).toBeUndefined()
    expect(vault.encryptCalls).toEqual([])
    expect(fetchCalls).toHaveLength(4)
  })

  it('preview treats undecryptable local secrets as non-duplicates', async () => {
    await seedConfig({
      credentials: [localCredential(ID.d, { name: 'Broken', providerId: 'deepseek', sortOrder: 0 })],
      displayOrder: [ID.d],
      secrets: { [ID.d]: seal('broken:envelope') },
    })
    const backup = backupDocument([
      { id: ID.addA, name: 'Server Dup', providerId: 'deepseek', secret: 'shared-secret', sortOrder: 0 },
    ])
    const { service } = createHarness(backup)
    const preview = await service.preview({ baseUrl: 'https://mytoken.home', password: 'pw' })
    expect(preview.merge.items[0].action).toBe('add')
    expect(preview.merge.counts.skippedDuplicate).toBe(0)
    expect(preview.merge.counts.added).toBe(1)
  })

  it('apply merge updates credentials/displayOrder/secrets and leaves every other setting untouched', async () => {
    const before = await seedConfig()
    const beforeSnapshots = { [ID.a]: snapshotFor(ID.a), [ID.b]: snapshotFor(ID.b) }
    await saveSnapshots(beforeSnapshots)

    const backup = backupDocument([
      { id: ID.addA, name: 'Server Add A', providerId: 'glm', secret: 'server-add-a', sortOrder: 0 },
      { id: ID.dupSource, name: 'Server Dup', providerId: 'deepseek', secret: 'shared-secret', sortOrder: 1 },
      {
        id: ID.a,
        name: 'Server A',
        providerId: 'deepseek',
        secret: 'server-a-secret',
        sortOrder: 2,
        isEnabled: false,
        credentialKind: 'bearerAPIKey',
        metadata: { region: 'cn' },
      },
      { id: ID.conflict, name: 'Server Conflict', providerId: 'deepseek', secret: 'server-conflict', sortOrder: 3 },
      { id: ID.addB, name: 'Server Add B', providerId: 'opencode', secret: 'server-add-b', sortOrder: 4 },
    ])
    const { service, vault, afterApply, fetchCalls } = createHarness(backup)

    const result = await service.apply({
      baseUrl: 'https://mytoken.home/',
      password: 'admin-password',
      mode: 'merge',
    })

    expect(result).toMatchObject({
      mode: 'merge',
      added: 2,
      updated: 1,
      skipped: 2,
      skippedConflict: 1,
      skippedDuplicate: 1,
      removed: 0,
      resultingTotal: 7,
      dockerMode: false,
      address: 'https://mytoken.home',
      summary: '服务器同步完成：新增 2，更新 1，跳过 2，删除 0。',
    })

    const after = await loadConfig()
    expect(after.settings).toEqual(before.settings)
    expect(after.backupSettings).toEqual(before.backupSettings)
    expect(after.displayOrder).toEqual([
      ID.b,
      ID.a,
      ID.d,
      ID.conflict,
      ID.c,
      ID.addA,
      ID.addB,
    ])
    expect(after.credentials.map((credential) => credential.id)).toEqual(after.displayOrder)
    expect(after.credentials.map((credential) => credential.sortOrder)).toEqual(
      after.displayOrder.map((_, index) => index),
    )
    expect(after.credentials.find((credential) => credential.id === ID.a)).toEqual({
      id: ID.a,
      name: 'Server A',
      providerId: 'deepseek',
      credentialKind: 'bearerAPIKey',
      isEnabled: false,
      sortOrder: 1,
      metadata: { region: 'cn' },
      keySuffix: 'cret',
    })
    expect(after.credentials.find((credential) => credential.id === ID.conflict)).toMatchObject({
      name: 'Local Conflict',
      providerId: 'glm',
    })
    expect(after.credentials.find((credential) => credential.id === ID.addA)).toMatchObject({
      name: 'Server Add A',
      providerId: 'glm',
      keySuffix: 'dd-a',
    })
    expect(after.credentials.find((credential) => credential.id === ID.addB)).toMatchObject({
      name: 'Server Add B',
      providerId: 'opencode',
    })

    const decrypted = Object.fromEntries(
      await Promise.all(
        Object.entries(after.secrets).map(async ([id, envelope]) => [id, await vault.decrypt(envelope)]),
      ),
    )
    expect(decrypted).toEqual({
      [ID.a]: 'server-a-secret',
      [ID.b]: 'local-b-secret',
      [ID.c]: 'local-c-secret',
      [ID.conflict]: 'local-conflict-secret',
      [ID.d]: 'shared-secret',
      [ID.addA]: 'server-add-a',
      [ID.addB]: 'server-add-b',
      [DOCKER_SECRET_ID]: 'mt_docker_token',
    })
    expect(Object.keys(after.secrets).sort()).toEqual(
      [ID.a, ID.b, ID.c, ID.conflict, ID.d, ID.addA, ID.addB, DOCKER_SECRET_ID].sort(),
    )
    expect(vault.encryptCalls).toEqual(['server-a-secret', 'server-add-a', 'server-add-b'])
    expect(await loadSnapshots()).toEqual(beforeSnapshots)
    expect(afterApply).toHaveBeenCalledTimes(1)
    expect(afterApply.mock.calls[0][0].settings).toEqual(before.settings)
    expect(fetchCalls.map((call) => call.url)).toEqual([
      'https://mytoken.home/healthz',
      'https://mytoken.home/api/auth/login',
      'https://mytoken.home/api/v1/backup/export?mode=full',
      'https://mytoken.home/api/auth/logout',
    ])
  })

  it('apply merge turns unconfigured mode into standalone and preserves all other settings', async () => {
    const before = await seedConfig({ settings: { mode: 'unconfigured' } })
    const backup = backupDocument([
      { id: ID.addA, name: 'Server Add A', providerId: 'glm', secret: 'server-add-a', sortOrder: 0 },
    ])
    const { service, afterApply } = createHarness(backup)

    const result = await service.apply({
      baseUrl: 'https://mytoken.home',
      password: 'pw',
      mode: 'merge',
    })

    expect(result.dockerMode).toBe(false)
    const after = await loadConfig()
    expect(after.settings).toEqual({ ...before.settings, mode: 'standalone' })
    expect(after.backupSettings).toEqual(before.backupSettings)
    expect(afterApply).toHaveBeenCalledTimes(1)
    expect(afterApply.mock.calls[0][0].settings.mode).toBe('standalone')
  })

  it('apply merge keeps docker mode and reports the docker notice flag', async () => {
    const before = await seedConfig({ settings: { mode: 'docker' } })
    const backup = backupDocument([
      { id: ID.addA, name: 'Server Add A', providerId: 'glm', secret: 'server-add-a', sortOrder: 0 },
    ])
    const { service, afterApply } = createHarness(backup)

    const result = await service.apply({
      baseUrl: 'https://mytoken.home',
      password: 'pw',
      mode: 'merge',
    })

    expect(result.dockerMode).toBe(true)
    const after = await loadConfig()
    expect(after.settings).toEqual(before.settings)
    expect(after.settings.mode).toBe('docker')
    expect(after.backupSettings).toEqual(before.backupSettings)
    expect(afterApply).toHaveBeenCalledTimes(1)
    expect(afterApply.mock.calls[0][0].settings.mode).toBe('docker')
  })

  it('apply overwrite replaces credentials in server order, clears old secrets and prunes removed snapshots', async () => {
    const before = await seedConfig()
    const snapshots: Record<string, AccountSnapshot> = {
      [ID.a]: snapshotFor(ID.a),
      [ID.b]: snapshotFor(ID.b),
      [ID.c]: snapshotFor(ID.c),
      [ID.conflict]: snapshotFor(ID.conflict),
      [ID.d]: snapshotFor(ID.d),
      unknown: snapshotFor('unknown'),
    }
    await saveSnapshots(snapshots)

    const backup = backupDocument([
      { id: ID.addA, name: 'Server Add A', providerId: 'glm', secret: 'overwrite-add', sortOrder: 0 },
      { id: ID.a, name: 'Server A', providerId: 'deepseek', secret: 'overwrite-a', sortOrder: 1 },
      {
        id: ID.conflict,
        name: 'Server Conflict',
        providerId: 'deepseek',
        secret: 'overwrite-conflict',
        sortOrder: 2,
        metadata: { region: 'us' },
      },
    ])
    const { service, vault, afterApply } = createHarness(backup)

    const result = await service.apply({
      baseUrl: 'https://mytoken.home',
      password: 'pw',
      mode: 'overwrite',
    })

    expect(result).toMatchObject({
      mode: 'overwrite',
      added: 1,
      updated: 2,
      skipped: 0,
      skippedConflict: 0,
      skippedDuplicate: 0,
      removed: 3,
      resultingTotal: 3,
      dockerMode: false,
      summary: '服务器同步完成：新增 1，更新 2，跳过 0，删除 3。',
    })

    const after = await loadConfig()
    expect(after.settings).toEqual(before.settings)
    expect(after.backupSettings).toEqual(before.backupSettings)
    expect(after.displayOrder).toEqual([ID.addA, ID.a, ID.conflict])
    expect(after.credentials).toEqual([
      {
        id: ID.addA,
        name: 'Server Add A',
        providerId: 'glm',
        credentialKind: 'apiKey',
        isEnabled: true,
        sortOrder: 0,
        metadata: {},
        keySuffix: 'overwrite-add'.slice(-4),
      },
      {
        id: ID.a,
        name: 'Server A',
        providerId: 'deepseek',
        credentialKind: 'apiKey',
        isEnabled: true,
        sortOrder: 1,
        metadata: {},
        keySuffix: 'overwrite-a'.slice(-4),
      },
      {
        id: ID.conflict,
        name: 'Server Conflict',
        providerId: 'deepseek',
        credentialKind: 'apiKey',
        isEnabled: true,
        sortOrder: 2,
        metadata: { region: 'us' },
        keySuffix: 'overwrite-conflict'.slice(-4),
      },
    ])
    const decrypted = Object.fromEntries(
      await Promise.all(
        Object.entries(after.secrets).map(async ([id, envelope]) => [id, await vault.decrypt(envelope)]),
      ),
    )
    expect(decrypted).toEqual({
      [ID.addA]: 'overwrite-add',
      [ID.a]: 'overwrite-a',
      [ID.conflict]: 'overwrite-conflict',
      [DOCKER_SECRET_ID]: 'mt_docker_token',
    })
    expect(vault.encryptCalls).toEqual(['overwrite-add', 'overwrite-a', 'overwrite-conflict'])
    expect(Object.keys(after.secrets).sort()).toEqual(
      [ID.addA, ID.a, ID.conflict, DOCKER_SECRET_ID].sort(),
    )
    expect(await loadSnapshots()).toEqual({
      [ID.a]: snapshots[ID.a],
      [ID.conflict]: snapshots[ID.conflict],
      unknown: snapshots.unknown,
    })
    expect(afterApply).toHaveBeenCalledTimes(1)
  })

  it('apply overwrite with an empty server export clears all local credentials and secrets', async () => {
    const before = await seedConfig()
    await saveSnapshots({
      [ID.a]: snapshotFor(ID.a),
      [ID.b]: snapshotFor(ID.b),
    })
    const { service } = createHarness(backupDocument([]))

    const result = await service.apply({
      baseUrl: 'https://mytoken.home',
      password: 'pw',
      mode: 'overwrite',
    })

    expect(result).toMatchObject({
      mode: 'overwrite',
      added: 0,
      updated: 0,
      skipped: 0,
      removed: 5,
      resultingTotal: 0,
    })
    const after = await loadConfig()
    expect(after.credentials).toEqual([])
    expect(after.displayOrder).toEqual([])
    // Old credential secrets are cleared; only the Docker companion token survives.
    expect(Object.keys(after.secrets)).toEqual([DOCKER_SECRET_ID])
    expect(after.settings).toEqual(before.settings)
    expect(after.backupSettings).toEqual(before.backupSettings)
    expect(await loadSnapshots()).toEqual({})
  })

  it('leaves config untouched when encryption fails during apply', async () => {
    const before = await seedConfig()
    const vault = fakeVault({ failEncrypt: () => true })
    const backup = backupDocument([
      { id: ID.addA, name: 'Server Add A', providerId: 'glm', secret: 'server-add-a', sortOrder: 0 },
    ])
    const { service, afterApply } = createHarness(backup, { vault })

    await expect(
      service.apply({ baseUrl: 'https://mytoken.home', password: 'pw', mode: 'merge' }),
    ).rejects.toThrow('encrypt failed')
    expect(await loadConfig()).toEqual(before)
    expect(await getValue<StoredConfig | null>(STORAGE_KEYS.config, null)).toEqual(before)
    expect(afterApply).not.toHaveBeenCalled()
  })

  it('propagates login errors with actionable codes and does not write config', async () => {
    const before = await seedConfig()
    const backup = backupDocument([
      { id: ID.addA, name: 'Server Add A', providerId: 'glm', secret: 'server-add-a', sortOrder: 0 },
    ])
    const { service, fetchCalls } = createHarness(backup, {
      loginStatus: 401,
      loginBody: { error: { code: 'invalid_credentials', message: 'invalid password' } },
    })

    let thrown: unknown
    try {
      await service.preview({ baseUrl: 'https://mytoken.home', password: 'wrong-password' })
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
    expect(fetchCalls).toHaveLength(2)
    expect(await loadConfig()).toEqual(before)
  })

  it('forwards the optional username to preview and apply login requests', async () => {
    const backup = backupDocument([
      { id: ID.addA, name: 'Server Add A', providerId: 'glm', secret: 'server-add-a', sortOrder: 0 },
    ])
    const { service, fetchCalls } = createHarness(backup)

    await service.preview({
      baseUrl: 'https://mytoken.home',
      password: 'admin-password',
      username: '  Alice  ',
    })
    expect(JSON.parse(String(fetchCalls[1].init.body))).toEqual({
      username: 'Alice',
      password: 'admin-password',
    })

    fetchCalls.length = 0
    await service.apply({
      baseUrl: 'https://mytoken.home',
      password: 'admin-password',
      username: 'alice',
      mode: 'merge',
    })
    expect(JSON.parse(String(fetchCalls[1].init.body))).toEqual({
      username: 'alice',
      password: 'admin-password',
    })
  })

  it('maps username_required and account_disabled login failures', async () => {
    const backup = backupDocument([
      { id: ID.addA, name: 'Server Add A', providerId: 'glm', secret: 'server-add-a', sortOrder: 0 },
    ])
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
      const { service, fetchCalls } = createHarness(backup, {
        loginStatus: testCase.status,
        loginBody: testCase.body,
      })
      let thrown: unknown
      try {
        await service.preview({ baseUrl: 'https://mytoken.home', password: 'pw' })
      } catch (error) {
        thrown = error
      }
      expect(thrown).toBeInstanceOf(ServerSyncError)
      const error = thrown as ServerSyncError
      expect(error.code).toBe(testCase.code)
      expect(error.message).toBe(testCase.message)
      expect(serverSyncErrorResponse(error)).toEqual({
        ok: false,
        error: testCase.message,
        code: testCase.code,
      })
      expect(fetchCalls).toHaveLength(2)
    }
  })
})
