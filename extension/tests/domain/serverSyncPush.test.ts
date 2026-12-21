import { describe, expect, it } from 'vitest'
import type { ParsedBackupCredential } from '../../src/domain/backup'
import {
  buildServerSyncPushDocument,
  buildServerSyncPushPreviewResult,
  makeServerSyncPushPlan,
  serverSyncPushApplySummary,
  type ServerImportPreviewResponse,
} from '../../src/domain/serverSync'
import type { Credential } from '../../src/domain/types'

const ID = {
  volc: '11111111-1111-4111-8111-111111111111',
  glm: '22222222-2222-4222-8222-222222222222',
  deepseek: '33333333-3333-4333-8333-333333333333',
  dupLocal: '44444444-4444-4444-8444-444444444444',
  sameId: '55555555-5555-4555-8555-555555555555',
  otherProvider: '66666666-6666-4666-8666-666666666666',
  otherSecret: '77777777-7777-4777-8777-777777777777',
  serverOnly: '88888888-8888-4888-8888-888888888888',
  dupSource: '99999999-9999-4999-8999-999999999999',
  addLocal: 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa',
  conflictLocal: 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb',
  unavailableLocal: 'cccccccc-cccc-4ccc-8ccc-cccccccccccc',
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
    secret: `server-secret-${id.slice(0, 4)}`,
    sortOrder: 0,
    isEnabled: true,
    providerId: 'deepseek',
    credentialKind: 'apiKey',
    metadata: {},
    ...overrides,
  }
}

function emptyServerPreview(
  warnings: string[] = [],
): ServerImportPreviewResponse {
  return { dryRun: true, mode: 'merge', added: [], updated: [], conflicts: [], warnings }
}

describe('server push document builder', () => {
  it('embeds the server settings verbatim and builds ordered credentials-only rows', async () => {
    const serverSettings: Record<string, unknown> = {
      appearance: 'dark',
      refreshMinutes: 17,
      thresholds: { low: 75, high: 90 },
      futureServerFlag: 'keep-me',
      nestedUnknown: { flag: true, values: [1, 2], empty: null },
      displayOrder: { popoverCredentialIDs: ['00000000-0000-4000-8000-000000000001'] },
      credentialUsagePreferences: { existing: { notificationsEnabled: true } },
    }
    const local = [
      localCredential(ID.volc, {
        name: 'Volc AccessKeyPair',
        providerId: 'volcengine',
        credentialKind: 'accessKeyPair',
        sortOrder: 0,
        metadata: {
          accessKeyID: 'AKLT123',
          region: 'cn-beijing',
          planType: 'coding',
          unknownUnsafe: 'drop-me',
        },
        keySuffix: 'cdef',
      }),
      localCredential(ID.glm, {
        name: 'GLM',
        providerId: 'glm',
        sortOrder: 1,
        metadata: { baseURL: 'https://glm.example.com', bogus: 'x' },
      }),
      localCredential(ID.deepseek, {
        name: 'DeepSeek',
        providerId: 'deepseek',
        credentialKind: 'bearerAPIKey',
        isEnabled: false,
        sortOrder: 2,
      }),
    ]
    const secrets: Record<string, string> = {
      [ID.volc]: 'local-volc-secret',
      [ID.glm]: 'local-glm-secret',
      [ID.deepseek]: 'local-deepseek-secret',
    }
    const serverCredentials = [
      serverCredential(ID.serverOnly, {
        name: 'Server Only',
        providerId: 'opencode',
        secret: 'server-only-secret',
        sortOrder: 0,
      }),
      serverCredential(ID.volc, {
        name: 'Old Volc',
        providerId: 'volcengine',
        credentialKind: 'accessKeyPair',
        secret: 'old-volc-secret',
        sortOrder: 1,
      }),
    ]

    const result = await buildServerSyncPushDocument({
      local,
      displayOrder: [ID.deepseek, ID.volc],
      serverSettings,
      serverCredentials,
      readLocalSecret: async (id) => secrets[id] ?? null,
      now: new Date('2026-12-21T08:09:10.123Z'),
    })

    expect(result.document.schemaVersion).toBe(1)
    expect(result.document.exportedAt).toBe('2026-12-21T08:09:10Z')
    // Verbatim server settings object, including nested unknown fields.
    expect(result.document.settings).toBe(serverSettings)
    expect(JSON.parse(JSON.stringify(result.document.settings))).toEqual(serverSettings)
    expect(result.document.settings.futureServerFlag).toBe('keep-me')
    expect(result.document.settings.nestedUnknown).toEqual({
      flag: true,
      values: [1, 2],
      empty: null,
    })
    // Local extension preferences are never embedded into the upload document.
    expect(result.document.settings.autoSwitchThreshold).toBeUndefined()
    expect(result.document.settings.hideUnits).toBeUndefined()
    expect(result.document.settings.mode).toBeUndefined()

    // Order = orderedCredentials(local, displayOrder), then remaining by sortOrder.
    expect(result.uploadCredentialIds).toEqual([ID.deepseek, ID.volc, ID.glm])
    expect(result.document.credentials).toEqual([
      {
        id: ID.deepseek.toUpperCase(),
        name: 'DeepSeek',
        secret: 'local-deepseek-secret',
        sortOrder: 0,
        isEnabled: false,
        providerID: 'deepseek',
        credentialKind: 'bearerAPIKey',
        metadata: {},
      },
      {
        id: ID.volc.toUpperCase(),
        name: 'Volc AccessKeyPair',
        secret: 'local-volc-secret',
        sortOrder: 1,
        isEnabled: true,
        providerID: 'volcengine',
        credentialKind: 'accessKeyPair',
        metadata: {
          accessKeyID: 'AKLT123',
          region: 'cn-beijing',
          planType: 'coding',
        },
      },
      {
        id: ID.glm.toUpperCase(),
        name: 'GLM',
        secret: 'local-glm-secret',
        sortOrder: 2,
        isEnabled: true,
        providerID: 'glm',
        credentialKind: 'apiKey',
        metadata: { baseURL: 'https://glm.example.com' },
      },
    ])
    expect(result.duplicates).toEqual([])
    expect(result.unavailable).toEqual([])
    expect(result.serverCredentials).toEqual([
      {
        id: ID.serverOnly,
        name: 'Server Only',
        providerId: 'opencode',
        keySuffix: 'cret',
      },
      {
        id: ID.volc,
        name: 'Old Volc',
        providerId: 'volcengine',
        keySuffix: 'cret',
      },
    ])
    expect(result.serverOnly.map((entry) => entry.id)).toEqual([ID.serverOnly])
  })

  it('skips local credentials whose provider and plaintext secret already exist under another UUID', async () => {
    const local = [
      localCredential(ID.dupLocal, {
        name: 'DupLocal',
        providerId: 'glm',
        sortOrder: 0,
        keySuffix: 'rker',
      }),
      localCredential(ID.sameId, {
        name: 'Same Id Update',
        providerId: 'opencode',
        credentialKind: 'bearerAPIKey',
        sortOrder: 1,
      }),
      localCredential(ID.otherProvider, {
        name: 'Same Secret Other Provider',
        providerId: 'deepseek',
        sortOrder: 2,
      }),
      localCredential(ID.otherSecret, {
        name: 'Other Secret Same Provider',
        providerId: 'glm',
        sortOrder: 3,
      }),
    ]
    const secrets: Record<string, string> = {
      [ID.dupLocal]: 'shared-secret-marker',
      [ID.sameId]: 'same-id-secret',
      [ID.otherProvider]: 'shared-secret-marker',
      [ID.otherSecret]: 'different-secret',
    }
    const serverCredentials = [
      serverCredential(ID.dupSource, {
        name: '服务端已有',
        providerId: 'glm',
        secret: 'shared-secret-marker',
        sortOrder: 0,
      }),
      // Same UUID + same provider + same secret is an update, not a duplicate.
      serverCredential(ID.sameId, {
        name: 'Server Same',
        providerId: 'opencode',
        credentialKind: 'bearerAPIKey',
        secret: 'same-id-secret',
        sortOrder: 1,
      }),
    ]

    const result = await buildServerSyncPushDocument({
      local,
      displayOrder: [ID.dupLocal, ID.sameId, ID.otherProvider, ID.otherSecret],
      serverSettings: { appearance: 'system' },
      serverCredentials,
      readLocalSecret: async (id) => secrets[id] ?? null,
    })

    expect(result.duplicates).toEqual([
      {
        localId: ID.dupLocal,
        name: 'DupLocal',
        providerId: 'glm',
        keySuffix: 'rker',
        existingServerId: ID.dupSource,
        existingServerName: '服务端已有',
      },
    ])
    expect(result.uploadCredentialIds).toEqual([
      ID.sameId,
      ID.otherProvider,
      ID.otherSecret,
    ])
    expect(result.document.credentials.map((entry) => entry.id)).toEqual([
      ID.sameId.toUpperCase(),
      ID.otherProvider.toUpperCase(),
      ID.otherSecret.toUpperCase(),
    ])
    expect(result.document.credentials.map((entry) => entry.secret)).toEqual([
      'same-id-secret',
      'shared-secret-marker',
      'different-secret',
    ])
    // The duplicate source stays server-only because the duplicate local row was excluded.
    expect(result.serverOnly.map((entry) => entry.id)).toEqual([ID.dupSource])
    expect(result.unavailable).toEqual([])
  })

  it('skips credentials whose local secret is missing or fails to decrypt', async () => {
    const local = [
      localCredential(ID.unavailableLocal, {
        name: 'Missing Secret',
        providerId: 'glm',
        sortOrder: 0,
        keySuffix: 'miss',
      }),
      localCredential(ID.otherSecret, {
        name: 'Broken Secret',
        providerId: 'glm',
        sortOrder: 1,
        keySuffix: 'brok',
      }),
      localCredential(ID.deepseek, {
        name: 'Readable Secret',
        providerId: 'deepseek',
        sortOrder: 2,
      }),
    ]
    const result = await buildServerSyncPushDocument({
      local,
      displayOrder: [ID.unavailableLocal, ID.otherSecret, ID.deepseek],
      serverSettings: {},
      serverCredentials: [],
      readLocalSecret: (id) => {
        if (id === ID.otherSecret) throw new Error('decrypt failed')
        if (id === ID.deepseek) return 'readable-secret'
        return null
      },
    })

    expect(result.uploadCredentialIds).toEqual([ID.deepseek])
    expect(result.document.credentials).toHaveLength(1)
    expect(result.document.credentials[0]).toMatchObject({
      id: ID.deepseek.toUpperCase(),
      secret: 'readable-secret',
      sortOrder: 0,
    })
    expect(result.unavailable).toEqual([
      {
        localId: ID.unavailableLocal,
        name: 'Missing Secret',
        providerId: 'glm',
        keySuffix: 'miss',
      },
      {
        localId: ID.otherSecret,
        name: 'Broken Secret',
        providerId: 'glm',
        keySuffix: 'brok',
      },
    ])
  })
})

describe('server push plan and preview', () => {
  const serverPreview: ServerImportPreviewResponse = {
    dryRun: true,
    mode: 'merge',
    added: [
      {
        id: ID.addLocal,
        name: 'Local Add',
        providerId: 'opencode',
        credentialKind: 'bearerAPIKey',
        keySuffix: 'cret',
        sortOrder: 0,
        enabled: true,
      },
    ],
    updated: [
      {
        id: ID.sameId,
        name: 'Local Update',
        providerId: 'deepseek',
        credentialKind: 'apiKey',
        keySuffix: 'ting',
        sortOrder: 1,
        enabled: true,
      },
    ],
    conflicts: [
      {
        id: ID.conflictLocal,
        name: 'Local Conflict',
        providerId: 'deepseek',
        credentialKind: 'apiKey',
        keySuffix: 'lict',
        sortOrder: 2,
        enabled: true,
        reason: 'existing credential uses provider glm',
      },
    ],
    warnings: ['credential ignored metadata keys: unsafeKey'],
  }
  const serverCredentials = [
    { id: ID.sameId, name: 'Server Same', providerId: 'deepseek' as const, keySuffix: 'ting' },
    { id: ID.serverOnly, name: 'Server Only', providerId: 'glm' as const, keySuffix: 'only' },
  ]
  const duplicates = [
    {
      localId: ID.dupLocal,
      name: 'Local Dup',
      providerId: 'glm' as const,
      keySuffix: 'rker',
      existingServerId: ID.dupSource,
      existingServerName: '服务端已有',
    },
  ]
  const unavailable = [
    {
      localId: ID.unavailableLocal,
      name: 'Local Broken',
      providerId: 'glm' as const,
      keySuffix: 'brok',
    },
  ]
  const uploadCredentialIds = [ID.sameId, ID.addLocal, ID.conflictLocal]

  it('builds rows and counts for merge and overwrite modes', () => {
    const input = {
      serverCredentials,
      uploadCredentialIds,
      serverPreview,
      duplicates,
      unavailable,
    }
    const merge = makeServerSyncPushPlan({ ...input, mode: 'merge' })
    expect(merge.mode).toBe('merge')
    expect(merge.items.map((item) => [item.action, item.name])).toEqual([
      ['add', 'Local Add'],
      ['update', 'Local Update'],
      ['skipConflict', 'Local Conflict'],
      ['skipDuplicate', 'Local Dup'],
      ['skipUnavailable', 'Local Broken'],
    ])
    expect(merge.items[0]).toEqual({
      id: ID.addLocal,
      name: 'Local Add',
      providerId: 'opencode',
      keySuffix: 'cret',
      action: 'add',
      reason: '',
    })
    expect(merge.items[2].reason).toBe(
      '服务端已有同 ID 但供应商不同的凭证（existing credential uses provider glm），增量合并时跳过',
    )
    expect(merge.items[3].reason).toBe('服务端已有同密钥凭证「服务端已有」')
    expect(merge.items[4].reason).toBe('无法读取本机凭证密钥，已跳过')
    expect(merge.serverOnly.map((entry) => entry.id)).toEqual([ID.serverOnly])
    expect(merge.counts).toEqual({
      added: 1,
      updated: 1,
      skippedConflict: 1,
      skippedDuplicate: 1,
      skippedUnavailable: 1,
      serverOnly: 1,
      removed: 0,
      uploadTotal: 3,
      resultingServerTotal: 3,
    })
    expect(merge.canApply).toBe(true)

    const overwrite = makeServerSyncPushPlan({ ...input, mode: 'overwrite' })
    expect(overwrite.mode).toBe('overwrite')
    expect(overwrite.items.map((item) => item.action)).toEqual(merge.items.map((item) => item.action))
    expect(overwrite.serverOnly.map((entry) => entry.id)).toEqual([ID.serverOnly])
    expect(overwrite.counts).toEqual({
      added: 1,
      updated: 1,
      skippedConflict: 1,
      skippedDuplicate: 1,
      skippedUnavailable: 1,
      serverOnly: 1,
      removed: 1,
      uploadTotal: 3,
      resultingServerTotal: 3,
    })
    expect(overwrite.canApply).toBe(true)
  })

  it('uses an empty conflict reason fallback and ranks conflict counts per server response', () => {
    const plan = makeServerSyncPushPlan({
      mode: 'merge',
      serverCredentials: [],
      uploadCredentialIds: [ID.conflictLocal],
      serverPreview: {
        ...emptyServerPreview(),
        conflicts: [{ ...serverPreview.conflicts[0], reason: '' }],
      },
      duplicates: [],
      unavailable: [],
    })
    expect(plan.items[0].reason).toBe('服务端已有同 ID 但供应商不同的凭证，增量合并时跳过')
    expect(plan.counts.skippedConflict).toBe(1)
    expect(plan.counts.resultingServerTotal).toBe(0)
  })

  it('marks all-duplicate or unreadable pushes as not applicable without calling apply', () => {
    const plan = makeServerSyncPushPlan({
      mode: 'overwrite',
      serverCredentials,
      uploadCredentialIds: [],
      serverPreview: emptyServerPreview(),
      duplicates,
      unavailable,
    })
    expect(plan.canApply).toBe(false)
    expect(plan.items.map((item) => item.action)).toEqual(['skipDuplicate', 'skipUnavailable'])
    expect(plan.counts).toEqual({
      added: 0,
      updated: 0,
      skippedConflict: 0,
      skippedDuplicate: 1,
      skippedUnavailable: 1,
      serverOnly: 2,
      removed: 2,
      uploadTotal: 0,
      resultingServerTotal: 0,
    })
  })

  it('builds a secret-free preview result with both modes and warnings', () => {
    const preview = buildServerSyncPushPreviewResult({
      address: 'https://mytoken.home',
      serverCredentials,
      uploadCredentialIds,
      serverPreview,
      duplicates,
      unavailable,
    })
    expect(preview.address).toBe('https://mytoken.home')
    expect(preview.defaultMode).toBe('merge')
    expect(preview.warnings).toEqual(['credential ignored metadata keys: unsafeKey'])
    expect(preview.merge.items).toHaveLength(5)
    expect(preview.overwrite.counts.removed).toBe(1)
    expect(preview.overwrite.counts.resultingServerTotal).toBe(3)

    const serialized = JSON.stringify(preview)
    expect(serialized).not.toContain('secret')
    for (const item of [...preview.merge.items, ...preview.overwrite.items]) {
      expect(Object.keys(item).sort()).toEqual(
        ['action', 'id', 'keySuffix', 'name', 'providerId', 'reason'].sort(),
      )
    }
    for (const entry of preview.merge.serverOnly) {
      expect(Object.keys(entry).sort()).toEqual(['id', 'keySuffix', 'name', 'providerId'].sort())
    }
  })
})

describe('server push apply summary', () => {
  it('formats merge, overwrite and unreadable-skip summaries', () => {
    expect(
      serverSyncPushApplySummary({
        mode: 'merge',
        added: 2,
        updated: 1,
        skippedConflict: 1,
        skippedDuplicate: 1,
        skippedUnavailable: 0,
        removed: 0,
      }),
    ).toBe('推送到服务器完成：新增 2，更新 1，冲突跳过 1，重复跳过 1。')
    expect(
      serverSyncPushApplySummary({
        mode: 'overwrite',
        added: 2,
        updated: 1,
        skippedConflict: 1,
        skippedDuplicate: 1,
        skippedUnavailable: 0,
        removed: 4,
      }),
    ).toBe('推送到服务器完成：新增 2，更新 1，冲突跳过 1，重复跳过 1，删除服务端独有 4 条。')
    expect(
      serverSyncPushApplySummary({
        mode: 'merge',
        added: 1,
        updated: 0,
        skippedConflict: 0,
        skippedDuplicate: 0,
        skippedUnavailable: 2,
        removed: 0,
      }),
    ).toBe('推送到服务器完成：新增 1，更新 0，冲突跳过 0，重复跳过 0，无法读取跳过 2。')
  })
})
