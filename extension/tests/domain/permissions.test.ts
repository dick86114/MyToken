import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { describe, expect, it, vi } from 'vitest'
import { PROVIDERS, PROVIDER_ORDER } from '../../src/domain/capabilities'
import {
  missingProviderOriginPermission,
  originPermissionDeniedMessage,
  originPermissionMissingMessage,
  providerOriginPattern,
  requestProviderOriginPermission,
} from '../../src/domain/permissions'

const manifest = JSON.parse(readFileSync(resolve(process.cwd(), 'manifest.json'), 'utf8')) as {
  host_permissions: string[]
  optional_host_permissions: string[]
}
const hostPermissions = manifest.host_permissions
const optionalHostPermissions = manifest.optional_host_permissions

function originPattern(raw: string): string {
  const parsed = new URL(raw)
  return `${parsed.origin}/*`
}

describe('extension manifest host permissions', () => {
  it('keeps StepFun out of install-time host_permissions and lists it as optional', () => {
    expect(hostPermissions).not.toContain('https://api.stepfun.com/*')
    expect(hostPermissions.some((pattern) => pattern.includes('stepfun'))).toBe(false)
    expect(optionalHostPermissions).toContain('https://api.stepfun.com/*')
    expect(hostPermissions.every((pattern) => pattern.startsWith('https://'))).toBe(true)
    expect(optionalHostPermissions).not.toContain('<all_urls>')
    expect(optionalHostPermissions).not.toContain('*://*/*')
  })

  it('covers every provider default origin with host or optional permissions', () => {
    for (const providerId of PROVIDER_ORDER) {
      const defaultBaseURL = PROVIDERS[providerId].defaultBaseURL
      if (!defaultBaseURL) continue
      const pattern = originPattern(defaultBaseURL)
      const wildcard = `${new URL(defaultBaseURL).protocol}//*/*`
      const covered =
        hostPermissions.includes(pattern) ||
        optionalHostPermissions.includes(pattern) ||
        optionalHostPermissions.includes(wildcard)
      expect(covered, `${providerId} default origin ${pattern}`).toBe(true)
    }
    // StepFun has no baseURL form field and relies on the default origin.
    expect(providerOriginPattern('stepfun', {})).toBe('https://api.stepfun.com/*')
  })
})

describe('provider origin resolution', () => {
  it('resolves the StepFun default origin for both billing variants', () => {
    expect(providerOriginPattern('stepfun', {})).toBe('https://api.stepfun.com/*')
    expect(providerOriginPattern('stepfun', { usageKind: 'plan' })).toBe('https://api.stepfun.com/*')
  })

  it('prefers an explicit custom baseURL only for providers with a Base URL field', () => {
    expect(providerOriginPattern('newAPI', { baseURL: 'https://newapi.home:3000/base' })).toBe(
      'https://newapi.home:3000/*',
    )
    expect(providerOriginPattern('glm', { baseURL: 'http://glm.lan' })).toBe('http://glm.lan/*')
    // StepFun always contacts its fixed default endpoint even if stray metadata lingers.
    expect(providerOriginPattern('stepfun', { baseURL: 'https://ignored.example' })).toBe(
      'https://api.stepfun.com/*',
    )
  })

  it('falls back to the provider default and returns null without any endpoint', () => {
    expect(providerOriginPattern('deepseek', {})).toBe('https://api.deepseek.com/*')
    expect(providerOriginPattern('newAPI', {})).toBeNull()
  })
})

describe('runtime origin permission requests', () => {
  it('requests the StepFun origin from the user gesture and succeeds when granted', async () => {
    const request = vi.fn(async () => true)
    const result = await requestProviderOriginPermission('stepfun', {}, { request })
    expect(result).toEqual({ ok: true, pattern: 'https://api.stepfun.com/*', error: '' })
    expect(request).toHaveBeenCalledTimes(1)
    expect(request).toHaveBeenCalledWith('https://api.stepfun.com/*')
  })

  it('returns actionable retry guidance when the user denies the prompt', async () => {
    const request = vi.fn(async () => false)
    const result = await requestProviderOriginPermission('stepfun', {}, { request })
    expect(result.ok).toBe(false)
    expect(result.pattern).toBe('https://api.stepfun.com/*')
    expect(result.error).toBe(originPermissionDeniedMessage('https://api.stepfun.com/*'))
    expect(result.error).toContain('api.stepfun.com')
    expect(result.error).toContain('再次点击「保存」或「测连」')
  })

  it('treats a rejected permission request as denied', async () => {
    const request = vi.fn(async () => {
      throw new Error('permission request requires a user gesture')
    })
    const result = await requestProviderOriginPermission('stepfun', {}, { request })
    expect(result.ok).toBe(false)
    expect(result.error).toContain('授权提示')
  })

  it('skips prompting when the provider has no requestable origin or permissions API', async () => {
    const request = vi.fn(async () => false)
    const noOrigin = await requestProviderOriginPermission('newAPI', {}, { request })
    expect(noOrigin).toEqual({ ok: true, pattern: null, error: '' })
    expect(request).not.toHaveBeenCalled()
    // Node tests have no chrome.permissions API: treat as no-op success.
    expect((await requestProviderOriginPermission('stepfun', {})).ok).toBe(true)
  })

  it('detects missing background permissions without prompting', async () => {
    const contains = vi.fn(async () => false)
    const message = await missingProviderOriginPermission('stepfun', {}, { contains })
    expect(message).toBe(originPermissionMissingMessage('https://api.stepfun.com/*'))
    expect(message).toContain('「凭证管理」')
    expect(contains).toHaveBeenCalledWith('https://api.stepfun.com/*')
  })

  it('accepts already-granted origins and providers without a default endpoint', async () => {
    expect(
      await missingProviderOriginPermission('stepfun', {}, { contains: async () => true }),
    ).toBeNull()
    expect(
      await missingProviderOriginPermission('newAPI', {}, { contains: async () => false }),
    ).toBeNull()
    expect(await missingProviderOriginPermission('stepfun', {})).toBeNull()
  })
})
