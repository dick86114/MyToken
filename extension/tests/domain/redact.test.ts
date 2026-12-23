import { describe, expect, it } from 'vitest'
import {
  MAX_UPSTREAM_MESSAGE_LENGTH,
  maskKnownSecret,
  redactError,
  redactObject,
  redactSecret,
  sanitizeMessage,
} from '../../src/domain/redact'

const SECRET = 'sk-live-abcdef1234567890'

describe('redaction', () => {
  it('removes known secrets literally', () => {
    const text = `failed with Authorization: Bearer ${SECRET} at upstream`
    const output = redactSecret(text, [SECRET])
    expect(output).not.toContain(SECRET)
    expect(output).toContain('••••7890')
  })

  it('masks vendor-shaped tokens even when not registered', () => {
    for (const token of [
      'sk-unknown-verysecret',
      'plan-verysecret1234',
      'tp-verysecret1234',
      'mt_abcdefghijklmnop',
    ]) {
      const output = redactSecret(`token=${token}`)
      expect(output).not.toContain(token)
    }
  })

  it('redacts bearer headers and json fields', () => {
    const output = redactSecret('Authorization: Bearer abcdefghijklmnop and {"secret":"hunter2"}')
    expect(output).not.toContain('abcdefghijklmnop')
    expect(output).not.toContain('hunter2')
  })

  it('masks suffixes the same way the UI does', () => {
    expect(maskKnownSecret('sk-abcdef')).toBe('••••cdef')
    expect(maskKnownSecret('abc')).toBe('••••')
  })

  it('redacts errors and nested objects', () => {
    const message = redactError(new Error(`boom ${SECRET}`), [SECRET])
    expect(message).not.toContain(SECRET)
    const object = redactObject({ credentialId: 'x', secret: SECRET, nested: { token: 'zzz' } }, [SECRET])
    expect(JSON.stringify(object)).not.toContain(SECRET)
  })

  it('sanitizes upstream messages with the exact secret, length cap and fallback', () => {
    const secret = 'custom-admin-key-123'
    const output = sanitizeMessage(`upstream rejected ${secret} for ${secret}`, secret)
    expect(output).toBe('upstream rejected *** for ***')
    expect(output).not.toContain(secret)
    expect(sanitizeMessage('   ', secret)).toBe('请求失败')
    expect(sanitizeMessage(undefined, secret)).toBe('请求失败')
    const long = sanitizeMessage('长'.repeat(MAX_UPSTREAM_MESSAGE_LENGTH + 20), secret)
    expect(Array.from(long).length).toBe(MAX_UPSTREAM_MESSAGE_LENGTH + 1)
    expect(long.endsWith('…')).toBe(true)
  })
})
