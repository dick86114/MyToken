import { describe, expect, it } from 'vitest'
import { PROVIDERS, defaultFormValues } from '../../src/domain/capabilities'
import {
  METADATA_ALLOWLIST,
  MetadataError,
  filterMetadata,
  normalizeBaseURL,
  originPatternFor,
  parseMetadata,
  providerMetadata,
  validateProviderMetadata,
} from '../../src/domain/metadata'

describe('metadata allowlist', () => {
  it('contains exactly the nine shared keys', () => {
    expect([...METADATA_ALLOWLIST].sort()).toEqual(
      [
        'accessKeyID',
        'balanceWarningThreshold',
        'baseURL',
        'planType',
        'region',
        'usageKind',
        'userID',
        'websiteURL',
        'workspaceId',
      ].sort(),
    )
  })

  it('drops unknown keys with warnings', () => {
    const { kept, dropped } = filterMetadata({ baseURL: 'https://x.example', surprise: '1' })
    expect(kept).toEqual({ baseURL: 'https://x.example' })
    expect(dropped).toEqual(['surprise'])
  })

  it('rejects unknown keys in strict parsing', () => {
    expect(() => parseMetadata({ surprise: '1' })).toThrow(MetadataError)
  })

  it('normalizes base URLs like resolveBaseURL', () => {
    expect(normalizeBaseURL('https://api.example.com/api/')).toBe('https://api.example.com')
    expect(normalizeBaseURL('https://example.com/base/?q=1#x')).toBe('https://example.com/base')
    expect(() => normalizeBaseURL('ftp://example.com')).toThrow(MetadataError)
    expect(() => normalizeBaseURL('https://user:pass@example.com')).toThrow(MetadataError)
  })

  it('produces origin patterns for optional host permissions', () => {
    expect(originPatternFor('https://newapi.home:3000/base')).toBe('https://newapi.home:3000/*')
    expect(originPatternFor('chrome://extensions')).toBeNull()
  })

  it('validates New API, Volcengine, Xiaomi, MiniMax and Routin rules', () => {
    expect(() => providerMetadata('newAPI', { baseURL: 'https://n.example' })).toThrow(
      /userID/,
    )
    expect(() =>
      providerMetadata('newAPI', { baseURL: 'https://n.example', userID: '0' }),
    ).toThrow(MetadataError)
    expect(() =>
      providerMetadata('volcengine', {
        accessKeyID: 'AK',
        region: 'cn-beijing',
        planType: 'coding',
      }),
    ).not.toThrow()
    expect(() =>
      providerMetadata('volcengine', { accessKeyID: 'AK', region: 'cn-beijing', planType: 'x' }),
    ).toThrow(MetadataError)
    expect(() => providerMetadata('xiaomi', { usageKind: 'plan' })).not.toThrow()
    expect(() => providerMetadata('xiaomi', { usageKind: 'other' })).toThrow(MetadataError)
    expect(() => providerMetadata('routin', { usageKind: 'tokenPack' })).not.toThrow()
    expect(() => providerMetadata('routin', { usageKind: 'nope' })).toThrow(MetadataError)
    expect(() => providerMetadata('stepfun', { usageKind: 'plan' })).not.toThrow()
    expect(() => providerMetadata('stepfun', { usageKind: '' })).not.toThrow()
    expect(() => providerMetadata('stepfun', { usageKind: 'weekly' })).toThrow(MetadataError)
    expect(() => providerMetadata('minimax', { usageKind: 'plan' })).not.toThrow()
    expect(() => providerMetadata('minimax', { usageKind: 'api' })).not.toThrow()
    expect(() => providerMetadata('minimax', { usageKind: '' })).not.toThrow()
    expect(() => providerMetadata('minimax', { usageKind: 'periodic' })).toThrow(MetadataError)
    expect(() =>
      providerMetadata('opendesign', { workspaceId: 'ws-123' }),
    ).not.toThrow()
    expect(() => parseMetadata({ workspaceId: 'ws-123' }).workspaceId).toBeTruthy()
    expect(parseMetadata({ workspaceId: '  ws-123  ' }).workspaceId).toBe('ws-123')
    expect(() => providerMetadata('opendesign', { surprise: '1' })).toThrow(MetadataError)
  })

  it('validates thresholds and integers', () => {
    expect(parseMetadata({ balanceWarningThreshold: '10' }).balanceWarningThreshold).toBe(10)
    expect(() => parseMetadata({ balanceWarningThreshold: '-1' })).toThrow(MetadataError)
    expect(parseMetadata({ userID: '42' }).userID).toBe(42)
    expect(() => parseMetadata({ userID: '4.2' })).toThrow(MetadataError)
    expect(() => validateProviderMetadata('glm', parseMetadata({ balanceWarningThreshold: '5' }))).not.toThrow()
  })

  it('defaults volcengine planType to agent across the form and validator', () => {
    expect(defaultFormValues('volcengine').planType).toBe('agent')
    const field = PROVIDERS.volcengine.fields.find((item) => item.key === 'planType')
    expect(field?.defaultValue).toBe('agent')
    expect(field?.options?.map((option) => option.value)).toEqual(['agent', 'coding'])
    expect(
      providerMetadata('volcengine', {
        accessKeyID: 'AK',
        region: 'cn-beijing',
        planType: 'agent',
      }).planType,
    ).toBe('agent')
    expect(() =>
      providerMetadata('volcengine', { accessKeyID: 'AK', region: 'cn-beijing', planType: 'personal' }),
    ).toThrow(MetadataError)
  })
})
