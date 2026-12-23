import { execFileSync } from 'node:child_process'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it } from 'vitest'
import { METADATA_ALLOWLIST, providerMetadata } from '../../src/domain/metadata'
import { PROVIDER_IDS } from '../../src/domain/types'

const schemaPath = resolve(process.cwd(), '../shared/transfer-schema/transfer-schema-v1.json')
const validatorPath = resolve(process.cwd(), '../shared/transfer-schema/validate.mjs')
const schema = JSON.parse(readFileSync(schemaPath, 'utf8'))

describe('shared/transfer-schema contract', () => {
  it('uses the agent|coding planType enum implemented by every client', () => {
    expect(schema.$defs.credential.properties.metadata.properties.planType.enum).toEqual([
      'agent',
      'coding',
    ])
    for (const planType of ['agent', 'coding']) {
      expect(() =>
        providerMetadata('volcengine', {
          accessKeyID: 'AK',
          region: 'cn-beijing',
          planType,
        }),
      ).not.toThrow()
    }
    expect(() =>
      providerMetadata('volcengine', {
        accessKeyID: 'AK',
        region: 'cn-beijing',
        planType: 'personal',
      }),
    ).toThrow(/agent\|coding/)
  })

  it('keeps provider, kind and metadata enums aligned with the extension model', () => {
    const credential = schema.$defs.credential
    expect(credential.properties.providerId.enum).toEqual([...PROVIDER_IDS])
    expect(credential.properties.credentialKind.enum).toEqual([
      'bearerAPIKey',
      'apiKey',
      'accessKeyPair',
    ])
    const schemaMetadataKeys = Object.keys(credential.properties.metadata.properties).sort()
    expect(schemaMetadataKeys).toEqual(
      [...METADATA_ALLOWLIST].filter((key) => key !== 'accessKeyID').sort(),
    )
    expect(credential.properties.metadata.additionalProperties).toBe(false)
  })

  it('passes the shared validator script (schema self-check and shared fixtures)', () => {
    const output = execFileSync(process.execPath, [validatorPath], {
      cwd: process.cwd(),
      encoding: 'utf8',
    })
    expect(output).toContain('transfer-schema ok')
  })
})
