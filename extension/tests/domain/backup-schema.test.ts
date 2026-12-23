import { execFileSync } from 'node:child_process'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'
import {
  applyImport,
  buildBackup,
  parseBackup,
  previewImport,
} from '../../src/domain/backup'
import { DEFAULT_SETTINGS } from '../../src/domain/types'

const schemaPath = resolve(process.cwd(), '../shared/backup-schema/configuration-backup-v1.json')
const validatorPath = resolve(process.cwd(), '../shared/backup-schema/validate.mjs')
const fixturesDir = resolve(process.cwd(), '../shared/fixtures/backup')

function loadFixture(name: string): string {
  return readFileSync(resolve(fixturesDir, name), 'utf8')
}

describe('shared ConfigurationBackupV1 schema', () => {
  it('passes the zero-dependency schema and sample validator', () => {
    const output = execFileSync(process.execPath, [validatorPath], { encoding: 'utf8' })
    expect(output).toContain('configuration-backup ok')
  })

  it('accepts the full and metadata samples and skips masked secrets', () => {
    const full = parseBackup(loadFixture('full.json'))
    expect(full.credentials.length).toBeGreaterThanOrEqual(2)
    expect(full.credentials.every((credential) => credential.secret.length > 0)).toBe(true)
    expect(full.warnings).toEqual([])

    const metadata = parseBackup(loadFixture('metadata.json'))
    expect(metadata.credentials).toHaveLength(9)
    const metadataKeys = new Set(metadata.credentials.flatMap((credential) => Object.keys(credential.metadata)))
    expect([...metadataKeys].sort()).toEqual([
      'accessKeyID',
      'balanceWarningThreshold',
      'baseURL',
      'planType',
      'region',
      'usageKind',
      'userID',
      'websiteURL',
      'workspaceId',
    ])

    const masked = parseBackup(loadFixture('masked.json'))
    expect(masked.credentials.every((credential) => credential.secret === '')).toBe(true)
    const preview = previewImport(masked, [], 'merge', true)
    expect(preview.added).toHaveLength(0)
    expect(preview.skipped).toHaveLength(2)
    const applied = applyImport(masked, [], 'merge')
    expect(applied.credentials).toHaveLength(0)
  })

  it('emits documents that cover the schema required fields and enums', () => {
    const schema = JSON.parse(readFileSync(schemaPath, 'utf8')) as {
      required: string[]
      $defs: {
        settings: { required: string[] }
        credential: {
          required: string[]
          properties: {
            providerID: { enum: string[] }
            credentialKind: { enum: string[] }
            metadata: { properties: Record<string, unknown> }
          }
        }
      }
    }
    const document = buildBackup(
      {
        settings: {
          ...DEFAULT_SETTINGS,
          refreshMinutes: 15,
          appearance: 'dark',
          warningThreshold: 75,
          criticalThreshold: 90,
        },
        credentials: [
          {
            id: '11111111-1111-4111-8111-111111111111',
            name: 'GLM',
            providerId: 'glm',
            credentialKind: 'apiKey',
            isEnabled: true,
            sortOrder: 0,
            metadata: { baseURL: 'https://glm.example.com' },
            keySuffix: '9f2a',
          },
        ],
        displayOrder: ['11111111-1111-4111-8111-111111111111'],
        secrets: { '11111111-1111-4111-8111-111111111111': 'sk-secret-9f2a' },
        backupSettings: { credentialUsagePreferences: {} },
        now: new Date('2026-12-10T09:30:00Z'),
      },
      'full',
    )
    for (const key of schema.required) {
      expect(Object.keys(document), `top-level ${key}`).toContain(key)
    }
    for (const key of schema.$defs.settings.required) {
      expect(Object.keys(document.settings), `settings ${key}`).toContain(key)
    }
    for (const credential of document.credentials) {
      for (const key of schema.$defs.credential.required) {
        expect(Object.keys(credential), `credential ${key}`).toContain(key)
      }
      expect(schema.$defs.credential.properties.providerID.enum).toContain(credential.providerID)
      expect(schema.$defs.credential.properties.credentialKind.enum).toContain(credential.credentialKind)
      for (const metadataKey of Object.keys(credential.metadata)) {
        expect(
          Object.keys(schema.$defs.credential.properties.metadata.properties),
          `metadata ${metadataKey}`,
        ).toContain(metadataKey)
      }
    }
  })
})
