import { existsSync, readdirSync, readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'
import { isCredentialKind, isProviderID } from '../../src/domain/types'
import { filterMetadata } from '../../src/domain/metadata'

const sharedDir = resolve(process.cwd(), '../shared/fixtures')
const canonicalProviderDir = resolve(process.cwd(), '../docker/backend/testdata/provider-responses')
const capabilitiesPath = resolve(process.cwd(), '../shared/provider-contracts/provider-capabilities.json')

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

  it('keeps shared/fixtures/usage as a pointer README to the canonical provider fixtures', () => {
    const usageDir = resolve(sharedDir, 'usage')
    expect(readdirSync(usageDir)).toEqual(['README.md'])
    const readme = readFileSync(resolve(usageDir, 'README.md'), 'utf8')
    expect(readme).toContain('docker/backend/testdata/provider-responses')
  })

  it('canonical provider response fixtures cover all 12 capability providers', () => {
    const capabilities = readJSON<{ providers: Array<{ providerId: string }> }>(capabilitiesPath)
    const providerIDs = capabilities.providers.map((provider) => provider.providerId)
    expect(providerIDs).toHaveLength(12)
    const files = readdirSync(canonicalProviderDir).filter((file) => file.endsWith('.json'))
    const covered = new Set<string>()
    for (const file of files) {
      const fixture = readJSON<{ schemaVersion: number; providerId: string; cases: unknown[] }>(
        resolve(canonicalProviderDir, file),
      )
      expect(fixture.schemaVersion).toBe(1)
      expect(fixture.cases.length).toBeGreaterThan(0)
      expect(isProviderID(fixture.providerId)).toBe(true)
      covered.add(fixture.providerId)
      expect(existsSync(resolve(canonicalProviderDir, file))).toBe(true)
    }
    expect([...covered].sort()).toEqual([...providerIDs].sort())
  })
})
