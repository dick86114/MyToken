import { readdirSync, readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'
import { isCredentialKind, isProviderID } from '../../src/domain/types'
import { filterMetadata } from '../../src/domain/metadata'

const sharedDir = resolve(process.cwd(), '../shared/fixtures')

interface SharedCredential {
  schemaVersion: number
  credentialId: string
  providerId: string
  credentialKind: string
  name: string
  isEnabled: boolean
  sortOrder: number
  metadata: Record<string, string>
}

interface SharedUsage {
  schemaVersion: number
  credentials: SharedCredential[]
  preferences: { refreshIntervalMinutes: number; alertThresholds: number[] }
  secretEnvelope: { algorithm: string; keyAgreement: string; entries: Array<Record<string, string>> }
  exportedAt: string
}

function readJSON<T>(path: string): T {
  return JSON.parse(readFileSync(path, 'utf8')) as T
}

describe('shared/fixtures contracts', () => {
  it.each(readdirSync(resolve(sharedDir, 'credentials')))(
    'credential fixture %s uses supported ids and allowlisted metadata',
    (file) => {
      const fixture = readJSON<SharedCredential>(resolve(sharedDir, 'credentials', file))
      expect(fixture.schemaVersion).toBe(1)
      expect(isProviderID(fixture.providerId)).toBe(true)
      expect(isCredentialKind(fixture.credentialKind)).toBe(true)
      expect(fixture.name.length).toBeGreaterThan(0)
      const { dropped } = filterMetadata(fixture.metadata)
      expect(dropped).toEqual([])
      expect(fixture.credentialId).toMatch(/^[0-9a-f-]{36}$/i)
    },
  )

  it.each(readdirSync(resolve(sharedDir, 'usage')))(
    'usage fixture %s keeps the encrypted envelope shape',
    (file) => {
      const fixture = readJSON<SharedUsage>(resolve(sharedDir, 'usage', file))
      expect(fixture.schemaVersion).toBe(1)
      expect(fixture.secretEnvelope.algorithm).toBe('AES-256-GCM')
      expect(fixture.secretEnvelope.keyAgreement).toBe('X25519-HKDF-SHA256')
      expect(fixture.preferences.refreshIntervalMinutes).toBeGreaterThan(0)
      expect(Array.isArray(fixture.preferences.alertThresholds)).toBe(true)
      for (const credential of fixture.credentials) {
        expect(isProviderID(credential.providerId)).toBe(true)
        expect(filterMetadata(credential.metadata).dropped).toEqual([])
      }
      // The envelope never carries a plaintext secret field at the top level.
      expect('secret' in fixture).toBe(false)
    },
  )
})
