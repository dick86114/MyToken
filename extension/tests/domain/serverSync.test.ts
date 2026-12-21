import { describe, expect, it } from 'vitest'
import type { ParsedBackupCredential } from '../../src/domain/backup'
import {
  SERVER_SYNC_MESSAGES,
  ServerSyncError,
  lockedServerSyncMessage,
  makeServerSyncPlan,
  materializeServerSyncPlan,
  parseServerSyncAddress,
  serverSyncAccountKey,
  serverSyncApplySummary,
  serverSyncLoginBody,
  serverSyncServerErrorMessage,
  toServerSyncPreviewPlan,
} from '../../src/domain/serverSync'
import type { Credential } from '../../src/domain/types'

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

function serverCredential(
  id: string,
  overrides: Partial<ParsedBackupCredential> = {},
): ParsedBackupCredential {
  return {
    id,
    name: `server-${id.slice(0, 4)}`,
    secret: `secret-${id.slice(0, 4)}`,
    sortOrder: 0,
    isEnabled: true,
    providerId: 'deepseek',
    credentialKind: 'apiKey',
    metadata: {},
    ...overrides,
  }
}

const fixtureLocal = (): Credential[] => [
  localCredential(ID.a, { name: 'Local A', sortOrder: 0 }),
  localCredential(ID.b, { name: 'Local B', providerId: 'glm', sortOrder: 1 }),
  localCredential(ID.c, { name: 'Local C', providerId: 'opencode', sortOrder: 2 }),
  localCredential(ID.conflict, {
    name: 'Local Conflict',
    providerId: 'glm',
    credentialKind: 'apiKey',
    sortOrder: 3,
  }),
  localCredential(ID.d, {
    name: 'DupLocal',
    providerId: 'deepseek',
    sortOrder: 4,
  }),
]
// Local display order: B, A, D, Conflict, C (deliberately different from sortOrder).
const fixtureDisplayOrder = [ID.b, ID.a, ID.d, ID.conflict, ID.c]

describe('server sync address normalization', () => {
  it('accepts http/https, drops trailing slashes, default ports and lowercases host', () => {
    expect(parseServerSyncAddress('  HTTPS://MyToken.Home:443/  ')).toEqual({
      canonicalString: 'https://mytoken.home',
      origin: 'https://mytoken.home',
      isPlainHTTP: false,
    })
    expect(parseServerSyncAddress('http://192.168.1.10:8080///').canonicalString).toBe(
      'http://192.168.1.10:8080',
    )
    expect(parseServerSyncAddress('http://Host:8080/prefix/').canonicalString).toBe(
      'http://host:8080/prefix',
    )
    expect(parseServerSyncAddress('http://localhost:80').isPlainHTTP).toBe(true)
    expect(parseServerSyncAddress('https://[::1]:8443/').canonicalString).toBe('https://[::1]:8443')
  })

  it('rejects credentials, query, fragment, whitespace, bad schemes and bad ports', () => {
    const invalid = [
      '',
      '   ',
      'ftp://mytoken.home',
      'mytoken.home',
      'https://user:pass@mytoken.home',
      'https://@mytoken.home',
      'https://mytoken.home/?x=1',
      'https://mytoken.home/path?x=1',
      'https://mytoken.home/#hash',
      'https://mytoken.home/a b',
      'https://mytoken.home:0',
      'https://mytoken.home:99999',
    ]
    for (const value of invalid) {
      expect(() => parseServerSyncAddress(value), value).toThrowError(ServerSyncError)
      try {
        parseServerSyncAddress(value)
      } catch (error) {
        expect((error as ServerSyncError).code).toBe('invalid_address')
        expect((error as ServerSyncError).message).toBe(SERVER_SYNC_MESSAGES.invalidAddress)
      }
    }
  })

  it('formats locked and server error messages from fixed copy', () => {
    expect(lockedServerSyncMessage(120)).toBe('登录尝试过多，已暂时锁定，请在约 2 分钟后重试')
    expect(lockedServerSyncMessage(45)).toBe('登录尝试过多，已暂时锁定，请在约 45 秒后重试')
    expect(lockedServerSyncMessage(null)).toBe('登录尝试过多，已暂时锁定，请稍后重试')
    expect(serverSyncServerErrorMessage(503)).toBe('服务端返回错误（HTTP 503），请稍后重试')
    expect(
      serverSyncApplySummary({ added: 1, updated: 2, skipped: 3, removed: 4 }),
    ).toBe('服务器同步完成：新增 1，更新 2，跳过 3，删除 4。')
  })

  it('builds backward-compatible login bodies and address + username storage keys', () => {
    expect(serverSyncLoginBody('pw')).toEqual({ password: 'pw' })
    expect(serverSyncLoginBody('pw', '   ')).toEqual({ password: 'pw' })
    expect(serverSyncLoginBody('pw', '  Alice  ')).toEqual({
      username: 'Alice',
      password: 'pw',
    })
    expect('username' in serverSyncLoginBody('pw', '')).toBe(false)

    expect(serverSyncAccountKey('HTTPS://MyToken.Home:443/', 'Alice')).toBe(
      'https://mytoken.home\nalice',
    )
    expect(serverSyncAccountKey('https://mytoken.home', '')).toBe('https://mytoken.home\n')
    expect(serverSyncAccountKey('ftp://mytoken.home', 'alice')).toBeNull()
  })
})

describe('credentials-only server sync planner', () => {
  it('merge updates in place, skips conflicts/duplicates, retains local-only and appends adds in server order', async () => {
    const secrets: Record<string, string> = {
      [ID.d]: 'same-secret',
      [ID.conflict]: 'local-conflict-secret',
      [ID.c]: 'local-c-secret',
    }
    const serverCredentials = [
      // Deliberately unsorted input; planner sorts by sortOrder.
      serverCredential(ID.addB, { name: 'Server Add B', providerId: 'opencode', secret: 'server-b', sortOrder: 4 }),
      serverCredential(ID.conflict, { name: 'Server Conflict', providerId: 'deepseek', secret: 'server-conflict', sortOrder: 3 }),
      serverCredential(ID.a, { name: 'Server A', secret: 'new-a', sortOrder: 2, metadata: { region: 'cn' } }),
      serverCredential(ID.dupSource, { name: 'Server Dup', providerId: 'deepseek', secret: 'same-secret', sortOrder: 1 }),
      serverCredential(ID.addA, { name: 'Server Add A', providerId: 'glm', secret: 'server-a', sortOrder: 0 }),
    ]

    const plan = await makeServerSyncPlan({
      local: fixtureLocal(),
      displayOrder: fixtureDisplayOrder,
      serverCredentials,
      mode: 'merge',
      readLocalSecret: async (id) => secrets[id] ?? null,
    })

    expect(plan.mode).toBe('merge')
    expect(plan.local.map((credential) => credential.id)).toEqual([
      ID.b,
      ID.a,
      ID.d,
      ID.conflict,
      ID.c,
    ])
    expect(plan.items.map((item) => [item.credential.id, item.action.kind])).toEqual([
      [ID.addA, 'add'],
      [ID.dupSource, 'skipDuplicate'],
      [ID.a, 'update'],
      [ID.conflict, 'skipConflict'],
      [ID.addB, 'add'],
    ])
    expect(plan.items[1].action).toEqual({ kind: 'skipDuplicate', existingName: 'DupLocal' })
    expect(plan.items[3].action).toEqual({
      kind: 'skipConflict',
      localName: 'Local Conflict',
      localProviderId: 'glm',
    })
    expect(plan.localOnly.map((credential) => credential.id)).toEqual([
      ID.b,
      ID.d,
      ID.c,
    ])
    // Local relative order is kept, updates stay in place, adds append by server sortOrder.
    expect(plan.finalOrder).toEqual([
      ID.b,
      ID.a,
      ID.d,
      ID.conflict,
      ID.c,
      ID.addA,
      ID.addB,
    ])
    expect(plan.counts).toEqual({
      added: 2,
      updated: 1,
      skippedConflict: 1,
      skippedDuplicate: 1,
      localOnly: 3,
      removed: 0,
      resultingTotal: 7,
    })
  })

  it('merge treats missing, mismatched or undecryptable local secrets as non-duplicates', async () => {
    const local = [localCredential(ID.d, { name: 'DupLocal', providerId: 'deepseek' })]
    const server = [
      serverCredential(ID.addA, { name: 'Server Dup', providerId: 'deepseek', secret: 'same-secret' }),
    ]
    const decryptFail = await makeServerSyncPlan({
      local,
      displayOrder: [ID.d],
      serverCredentials: server,
      mode: 'merge',
      readLocalSecret: () => {
        throw new Error('decrypt failed')
      },
    })
    expect(decryptFail.items[0].action).toEqual({ kind: 'add' })
    expect(decryptFail.counts.added).toBe(1)
    expect(decryptFail.counts.skippedDuplicate).toBe(0)

    const undefinedSecret = await makeServerSyncPlan({
      local,
      displayOrder: [ID.d],
      serverCredentials: server,
      mode: 'merge',
      readLocalSecret: () => undefined,
    })
    expect(undefinedSecret.items[0].action).toEqual({ kind: 'add' })

    const differentSecret = await makeServerSyncPlan({
      local,
      displayOrder: [ID.d],
      serverCredentials: server,
      mode: 'merge',
      readLocalSecret: () => 'other-secret',
    })
    expect(differentSecret.items[0].action).toEqual({ kind: 'add' })

    const emptyServerSecret = await makeServerSyncPlan({
      local,
      displayOrder: [ID.d],
      serverCredentials: [serverCredential(ID.addA, { providerId: 'deepseek', secret: '' })],
      mode: 'merge',
      readLocalSecret: () => '',
    })
    expect(emptyServerSecret.items[0].action).toEqual({ kind: 'add' })
  })

  it('merge keeps a fixed order for server rows sharing sortOrder', async () => {
    const server = [
      serverCredential(ID.addA, { sortOrder: 1 }),
      serverCredential(ID.addB, { sortOrder: 1 }),
      serverCredential(ID.dupSource, { sortOrder: 0 }),
    ]
    const plan = await makeServerSyncPlan({
      local: [],
      serverCredentials: server,
      mode: 'merge',
    })
    expect(plan.items.map((item) => item.credential.id)).toEqual([
      ID.dupSource,
      ID.addA,
      ID.addB,
    ])
    expect(plan.finalOrder).toEqual([ID.dupSource, ID.addA, ID.addB])
  })

  it('overwrite replaces the credential set in server order and lists local-only removals', async () => {
    const serverCredentials = [
      serverCredential(ID.conflict, {
        name: 'Server Conflict',
        providerId: 'deepseek',
        secret: 'overwrite-conflict',
        sortOrder: 2,
      }),
      serverCredential(ID.a, { name: 'Server A', secret: 'overwrite-a', sortOrder: 1 }),
      serverCredential(ID.addA, { name: 'Server Add A', providerId: 'glm', secret: 'overwrite-add', sortOrder: 0 }),
    ]
    const plan = await makeServerSyncPlan({
      local: fixtureLocal(),
      displayOrder: fixtureDisplayOrder,
      serverCredentials,
      mode: 'overwrite',
      readLocalSecret: () => {
        throw new Error('overwrite must not compare secrets')
      },
    })
    expect(plan.items.map((item) => [item.credential.id, item.action.kind])).toEqual([
      [ID.addA, 'add'],
      [ID.a, 'update'],
      [ID.conflict, 'update'],
    ])
    expect(plan.finalOrder).toEqual([ID.addA, ID.a, ID.conflict])
    expect(plan.localOnly.map((credential) => credential.id)).toEqual([
      ID.b,
      ID.d,
      ID.c,
    ])
    expect(plan.counts).toEqual({
      added: 1,
      updated: 2,
      skippedConflict: 0,
      skippedDuplicate: 0,
      localOnly: 3,
      removed: 3,
      resultingTotal: 3,
    })
  })

  it('overwrite with an empty server export removes every local credential', async () => {
    const plan = await makeServerSyncPlan({
      local: fixtureLocal(),
      displayOrder: fixtureDisplayOrder,
      serverCredentials: [],
      mode: 'overwrite',
    })
    expect(plan.items).toEqual([])
    expect(plan.finalOrder).toEqual([])
    expect(plan.localOnly).toHaveLength(5)
    expect(plan.counts).toEqual({
      added: 0,
      updated: 0,
      skippedConflict: 0,
      skippedDuplicate: 0,
      localOnly: 5,
      removed: 5,
      resultingTotal: 0,
    })
  })

  it('strips secrets from the preview summary', async () => {
    const marker = 'sk-server-preview-secret-marker'
    const serverCredentials = [
      serverCredential(ID.a, { secret: marker, name: 'Server A' }),
      serverCredential(ID.addA, { secret: `${marker}-2`, name: 'Server Add' }),
    ]
    const plan = await makeServerSyncPlan({
      local: fixtureLocal(),
      displayOrder: fixtureDisplayOrder,
      serverCredentials,
      mode: 'merge',
      readLocalSecret: () => null,
    })
    const preview = toServerSyncPreviewPlan(plan)
    const serialized = JSON.stringify(preview)
    expect(serialized).not.toContain(marker)
    expect(serialized).not.toContain('secret')
    expect(preview.items).toHaveLength(2)
    expect(preview.items[0]).toMatchObject({
      id: ID.a,
      name: 'Server A',
      providerId: 'deepseek',
      action: 'update',
    })
    expect(preview.localOnly.length).toBe(4)
    expect(preview.counts).toEqual(plan.counts)
  })

  it('materializes merge credentials, order and secrets to encrypt', async () => {
    const serverCredentials = [
      serverCredential(ID.a, {
        name: 'Server A',
        secret: 'new-a-secret',
        sortOrder: 0,
        isEnabled: false,
        credentialKind: 'bearerAPIKey',
        metadata: { baseURL: 'https://example.com' },
      }),
      serverCredential(ID.addA, {
        name: 'Server Add A',
        providerId: 'glm',
        secret: 'new-add-secret',
        sortOrder: 1,
      }),
    ]
    const plan = await makeServerSyncPlan({
      local: fixtureLocal(),
      displayOrder: fixtureDisplayOrder,
      serverCredentials,
      mode: 'merge',
      readLocalSecret: () => 'unrelated',
    })
    const materialized = materializeServerSyncPlan(plan)
    expect(materialized.displayOrder).toEqual(plan.finalOrder)
    expect(materialized.removedCredentialIds).toEqual([])
    expect(materialized.credentials.map((credential) => credential.id)).toEqual(plan.finalOrder)
    expect(materialized.credentials.map((credential) => credential.sortOrder)).toEqual(
      plan.finalOrder.map((_, index) => index),
    )
    const updatedA = materialized.credentials.find((credential) => credential.id === ID.a)
    expect(updatedA).toMatchObject({
      name: 'Server A',
      providerId: 'deepseek',
      credentialKind: 'bearerAPIKey',
      isEnabled: false,
      metadata: { baseURL: 'https://example.com' },
      keySuffix: 'cret',
    })
    const keptB = materialized.credentials.find((credential) => credential.id === ID.b)
    expect(keptB).toMatchObject({ name: 'Local B', providerId: 'glm', keySuffix: '0000' })
    expect(materialized.secretsToEncrypt).toEqual({
      [ID.a]: 'new-a-secret',
      [ID.addA]: 'new-add-secret',
    })
  })

  it('materializes overwrite credentials from the server and marks removed local ids', async () => {
    const serverCredentials = [
      serverCredential(ID.addA, {
        name: 'Server Add A',
        providerId: 'glm',
        secret: 'overwrite-add',
        sortOrder: 0,
      }),
      serverCredential(ID.conflict, {
        name: 'Server Conflict',
        providerId: 'deepseek',
        secret: 'overwrite-conflict',
        sortOrder: 1,
      }),
    ]
    const plan = await makeServerSyncPlan({
      local: fixtureLocal(),
      displayOrder: fixtureDisplayOrder,
      serverCredentials,
      mode: 'overwrite',
    })
    const materialized = materializeServerSyncPlan(plan)
    expect(materialized.credentials).toEqual([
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
        id: ID.conflict,
        name: 'Server Conflict',
        providerId: 'deepseek',
        credentialKind: 'apiKey',
        isEnabled: true,
        sortOrder: 1,
        metadata: {},
        keySuffix: 'overwrite-conflict'.slice(-4),
      },
    ])
    expect(materialized.displayOrder).toEqual([ID.addA, ID.conflict])
    expect(materialized.removedCredentialIds).toEqual([ID.b, ID.a, ID.d, ID.c])
    expect(materialized.secretsToEncrypt).toEqual({
      [ID.addA]: 'overwrite-add',
      [ID.conflict]: 'overwrite-conflict',
    })
  })
})
