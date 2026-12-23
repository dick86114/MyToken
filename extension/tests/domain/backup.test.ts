import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'
import {
  applyImport,
  buildBackup,
  parseBackup,
  previewImport,
  type ConfigurationBackupV1,
} from '../../src/domain/backup'
import { DEFAULT_SETTINGS, type Credential } from '../../src/domain/types'

const backupDir = resolve(process.cwd(), '../docker/backend/testdata/backup')

function load(name: string): string {
  return readFileSync(resolve(backupDir, name), 'utf8')
}

describe('ConfigurationBackupV1', () => {
  it('parses the Docker phase1 merge fixture', () => {
    const parsed = parseBackup(load('phase1-fjord-merge.json'))
    expect(parsed.credentials).toHaveLength(4)
    expect(parsed.credentials[0]).toMatchObject({
      id: '11111111-1111-4111-8111-111111111111',
      providerId: 'glm',
      isEnabled: true,
    })
    expect(parsed.settings.appearance).toBe('dark')
    expect(parsed.settings.thresholds).toEqual({ low: 75, high: 90 })
  })

  it('previews and applies merge without touching providers from other backups', () => {
    const parsed = parseBackup(load('phase1-fjord-merge.json'))
    const existing: Credential[] = [
      {
        id: '99999999-9999-4999-8999-999999999999',
        name: 'keep me',
        providerId: 'opencode',
        credentialKind: 'bearerAPIKey',
        isEnabled: true,
        sortOrder: 0,
        metadata: {},
        keySuffix: 'zzzz',
      },
    ]
    const preview = previewImport(parsed, existing, 'merge', true)
    expect(preview.added).toHaveLength(4)
    expect(preview.updated).toHaveLength(0)
    expect(preview.settings.displayOrder[0]).toBe('11111111-1111-4111-8111-111111111111')
    expect(preview.settings.warning).toBe(75)
    expect(preview.settings.critical).toBe(90)

    const applied = applyImport(parsed, existing, 'merge')
    expect(applied.credentials).toHaveLength(5)
    expect(applied.credentials.some((credential) => credential.id === existing[0].id)).toBe(true)
    expect(applied.secretsToEncrypt['11111111-1111-4111-8111-111111111111']).toBe(
      'sk-fake-glm-integration-9f2a',
    )
  })

  it('overwrites every credential and reports provider conflicts in merge previews', () => {
    const parsed = parseBackup(load('phase1-sand-overwrite.json'))
    const conflicting: Credential = {
      id: '55555555-5555-4555-8555-555555555555',
      name: 'conflict',
      providerId: 'deepseek',
      credentialKind: 'apiKey',
      isEnabled: true,
      sortOrder: 0,
      metadata: {},
      keySuffix: '0000',
    }
    const preview = previewImport(parsed, [conflicting], 'merge', true)
    expect(preview.conflicts).toHaveLength(1)
    expect(preview.skipped).toHaveLength(0)
    const applied = applyImport(parsed, [conflicting], 'merge')
    // Conflicting provider rows are skipped, so the existing row survives.
    expect(applied.credentials.find((credential) => credential.id === conflicting.id)?.providerId).toBe(
      'deepseek',
    )
    expect(applied.credentials).toHaveLength(3)
    const overwritePreview = previewImport(parsed, [conflicting], 'overwrite', true)
    expect(overwritePreview.mode).toBe('overwrite')
    expect(overwritePreview.conflicts).toHaveLength(0)
    expect(overwritePreview.updated.some((row) => row.id === conflicting.id)).toBe(true)
    expect(overwritePreview.updated.find((row) => row.id === conflicting.id)?.providerId).toBe('glm')
    const overwritten = applyImport(parsed, [conflicting], 'overwrite')
    expect(overwritten.credentials).toHaveLength(3)
    expect(overwritten.credentials.find((credential) => credential.id === conflicting.id)?.providerId).toBe(
      'glm',
    )
  })

  it('round-trips an exported document with canonical UUIDs and metadata', () => {
    const credentials: Credential[] = [
      {
        id: '11111111-1111-4111-8111-111111111111',
        name: 'GLM',
        providerId: 'glm',
        credentialKind: 'apiKey',
        isEnabled: true,
        sortOrder: 0,
        metadata: { baseURL: 'https://glm.example.com', unknown: 'drop me' },
        keySuffix: '9f2a',
      },
    ]
    const document = buildBackup(
      {
        settings: { ...DEFAULT_SETTINGS, refreshMinutes: 15, appearance: 'dark', warningThreshold: 75, criticalThreshold: 90 },
        credentials,
        displayOrder: ['11111111-1111-4111-8111-111111111111'],
        secrets: { '11111111-1111-4111-8111-111111111111': 'sk-secret-9f2a' },
        backupSettings: { credentialUsagePreferences: {} },
        now: new Date('2026-12-10T09:30:00Z'),
      },
      'full',
    )
    expect(document.schemaVersion).toBe(1)
    expect(document.exportedAt).toBe('2026-12-10T09:30:00Z')
    expect(document.credentials[0].id).toBe('11111111-1111-4111-8111-111111111111')
    expect(document.credentials[0].metadata).toEqual({ baseURL: 'https://glm.example.com' })
    expect(document.settings.thresholds).toEqual({ low: 75, high: 90 })
    expect(document.settings.displayOrder?.popoverCredentialIDs).toEqual([
      '11111111-1111-4111-8111-111111111111',
    ])

    const parsed = parseBackup(document as ConfigurationBackupV1)
    expect(parsed.credentials[0].secret).toBe('sk-secret-9f2a')

    const masked = buildBackup(
      {
        settings: DEFAULT_SETTINGS,
        credentials,
        displayOrder: [],
        secrets: { '11111111-1111-4111-8111-111111111111': 'sk-secret-9f2a' },
      },
      'masked',
    )
    expect(masked.credentials[0].secret).toBe('')
    const parsedMasked = parseBackup(masked)
    expect(parsedMasked.credentials).toHaveLength(1)
    expect(parsedMasked.credentials[0].secret).toBe('')
    expect(parsedMasked.warnings.some((warning) => warning.includes('密钥为空'))).toBe(true)
  })

  it('tolerates empty or missing secrets, skips those rows and preserves local credentials', () => {
    const validId = '11111111-1111-4111-8111-111111111111'
    const emptyId = '22222222-2222-4222-8222-222222222222'
    const parsed = parseBackup({
      schemaVersion: 1,
      exportedAt: '2026-12-01T00:00:00Z',
      settings: {},
      credentials: [
        {
          id: validId,
          name: 'Valid',
          secret: 'sk-valid-secret',
          sortOrder: 0,
          isEnabled: true,
          providerID: 'deepseek',
          credentialKind: 'apiKey',
          metadata: {},
        },
        {
          id: emptyId,
          name: 'Empty',
          sortOrder: 1,
          isEnabled: true,
          providerID: 'deepseek',
          credentialKind: 'apiKey',
          metadata: {},
        },
      ],
    } as ConfigurationBackupV1)
    expect(parsed.credentials).toHaveLength(2)
    expect(parsed.credentials[1].secret).toBe('')
    expect(parsed.warnings.some((warning) => warning.includes(emptyId))).toBe(true)

    const existing: Credential[] = [
      {
        id: emptyId,
        name: 'Local Empty',
        providerId: 'deepseek',
        credentialKind: 'apiKey',
        isEnabled: true,
        sortOrder: 0,
        metadata: {},
        keySuffix: 'keep',
      },
    ]
    const preview = previewImport(parsed, existing, 'merge', true)
    expect(preview.added.map((row) => row.id)).toEqual([validId])
    expect(preview.updated).toHaveLength(0)
    expect(preview.skipped).toHaveLength(1)
    expect(preview.skipped[0].id).toBe(emptyId)

    const applied = applyImport(parsed, existing, 'merge')
    expect(applied.credentials.find((credential) => credential.id === validId)).toBeDefined()
    expect(applied.credentials.find((credential) => credential.id === emptyId)?.keySuffix).toBe('keep')
    expect(applied.secretsToEncrypt).toEqual({ [validId]: 'sk-valid-secret' })

    // An overwrite backup with an empty secret must not delete the local row.
    const overwritten = applyImport(parsed, existing, 'overwrite')
    expect(overwritten.credentials.find((credential) => credential.id === emptyId)?.keySuffix).toBe(
      'keep',
    )
    expect(overwritten.secretsToEncrypt[emptyId]).toBeUndefined()
  })

  it('omits credentials without a secret from full exports instead of writing an empty secret', () => {
    const keptId = '11111111-1111-4111-8111-111111111111'
    const droppedId = '22222222-2222-4222-8222-222222222222'
    const credentials: Credential[] = [
      {
        id: keptId,
        name: 'Kept',
        providerId: 'deepseek',
        credentialKind: 'apiKey',
        isEnabled: true,
        sortOrder: 0,
        metadata: {},
        keySuffix: 'aaaa',
      },
      {
        id: droppedId,
        name: 'Missing',
        providerId: 'deepseek',
        credentialKind: 'apiKey',
        isEnabled: true,
        sortOrder: 1,
        metadata: {},
        keySuffix: 'bbbb',
      },
    ]
    const document = buildBackup(
      {
        settings: DEFAULT_SETTINGS,
        credentials,
        displayOrder: [keptId, droppedId],
        secrets: { [keptId]: 'sk-kept-secret' },
        now: new Date('2026-12-10T09:30:00Z'),
      },
      'full',
    )
    expect(document.credentials.map((credential) => credential.id)).toEqual([keptId])
    expect(document.credentials[0].secret).toBe('sk-kept-secret')
    expect(document.settings.displayOrder?.popoverCredentialIDs).toEqual([keptId])
  })

  it('keeps two MiniMax credentials distinguishable by usageKind across export and import', () => {
    const planId = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa'
    const apiId = 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb'
    const credentials: Credential[] = [
      {
        id: planId,
        name: 'MiniMax M Plan',
        providerId: 'minimax',
        credentialKind: 'apiKey',
        isEnabled: true,
        sortOrder: 0,
        metadata: { usageKind: 'plan' },
        keySuffix: 'plan',
      },
      {
        id: apiId,
        name: 'MiniMax 按量',
        providerId: 'minimax',
        credentialKind: 'apiKey',
        isEnabled: true,
        sortOrder: 1,
        metadata: { usageKind: 'api', balanceWarningThreshold: '10' },
        keySuffix: 'api',
      },
    ]

    const document = buildBackup(
      {
        settings: DEFAULT_SETTINGS,
        credentials,
        displayOrder: [planId, apiId],
        secrets: { [planId]: 'mm-plan-secret', [apiId]: 'mm-admin-secret' },
        now: new Date('2026-12-15T09:30:00Z'),
      },
      'full',
    )

    expect(document.credentials.map((entry) => entry.providerID)).toEqual(['minimax', 'minimax'])
    expect(document.credentials.map((entry) => entry.metadata.usageKind)).toEqual(['plan', 'api'])

    const parsed = parseBackup(document as ConfigurationBackupV1)
    expect(parsed.credentials.map((entry) => entry.providerId)).toEqual(['minimax', 'minimax'])
    expect(parsed.credentials.map((entry) => entry.metadata.usageKind)).toEqual(['plan', 'api'])
    expect(parsed.credentials[1].metadata.balanceWarningThreshold).toBe('10')

    // Both rows survive a merge import as independent credentials.
    const applied = applyImport(parsed, [], 'merge')
    expect(applied.credentials.map((entry) => entry.metadata.usageKind)).toEqual(['plan', 'api'])
  })

  it('keeps OpenDesign workspaceId metadata across export and import', () => {
    const id = 'cccccccc-cccc-4ccc-8ccc-cccccccccccc'
    const credentials: Credential[] = [
      {
        id,
        name: 'OpenDesign 主力',
        providerId: 'opendesign',
        credentialKind: 'apiKey',
        isEnabled: true,
        sortOrder: 0,
        metadata: { workspaceId: 'ws-123', balanceWarningThreshold: '1' },
        keySuffix: '7c1d',
      },
    ]
    const document = buildBackup(
      {
        settings: DEFAULT_SETTINGS,
        credentials,
        displayOrder: [id],
        secrets: { [id]: 'vela_ctrl_demo' },
        now: new Date('2026-12-16T09:30:00Z'),
      },
      'full',
    )
    expect(document.credentials[0].providerID).toBe('opendesign')
    expect(document.credentials[0].metadata.workspaceId).toBe('ws-123')

    const parsed = parseBackup(document as ConfigurationBackupV1)
    expect(parsed.credentials[0].providerId).toBe('opendesign')
    expect(parsed.credentials[0].metadata.workspaceId).toBe('ws-123')
    expect(parsed.credentials[0].metadata.balanceWarningThreshold).toBe('1')

    const applied = applyImport(parsed, [], 'merge')
    expect(applied.credentials[0].metadata.workspaceId).toBe('ws-123')
  })

  it('rejects bad schemas, duplicate ids and invalid metadata', () => {
    expect(() => parseBackup({ schemaVersion: 2 } as unknown as ConfigurationBackupV1)).toThrow(
      /schemaVersion/,
    )
    const base = {
      schemaVersion: 1,
      exportedAt: '2026-12-01T00:00:00Z',
      settings: {},
      credentials: [
        {
          id: '11111111-1111-4111-8111-111111111111',
          name: 'a',
          secret: 'sk-aaaa',
          sortOrder: 0,
          isEnabled: true,
          providerID: 'deepseek',
          credentialKind: 'apiKey',
          metadata: {},
        },
      ],
    }
    expect(() =>
      parseBackup({
        ...base,
        credentials: [base.credentials[0], base.credentials[0]],
      } as ConfigurationBackupV1),
    ).toThrow(/重复/)
    expect(() =>
      parseBackup({
        ...base,
        credentials: [{ ...base.credentials[0], metadata: { evil: '1' } }],
      } as ConfigurationBackupV1),
    ).not.toThrow() // unknown keys are dropped with a warning, matching Docker
  })
})
