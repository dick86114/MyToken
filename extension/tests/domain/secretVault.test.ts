import { describe, expect, it } from 'vitest'
import { SecretVault, fromBase64, toBase64 } from '../../src/storage/secretVault'

describe('AES-256-GCM secret vault', () => {
  it('round-trips strings with a non-extractable key', async () => {
    const vault = new SecretVault()
    const envelope = await vault.encrypt('sk-super-secret-value')
    expect(envelope.algorithm).toBe('AES-256-GCM')
    expect(envelope.v).toBe(1)
    expect(envelope.ct).not.toContain('sk-super-secret-value')
    expect(fromBase64(envelope.iv)).toHaveLength(12)
    await expect(vault.decrypt(envelope)).resolves.toBe('sk-super-secret-value')
  })

  it('uses a fresh 12-byte IV per encryption', async () => {
    const vault = new SecretVault()
    const first = await vault.encrypt('same plaintext')
    const second = await vault.encrypt('same plaintext')
    expect(first.iv).not.toBe(second.iv)
    expect(first.ct).not.toBe(second.ct)
    expect(await vault.decrypt(first)).toBe('same plaintext')
    expect(await vault.decrypt(second)).toBe('same plaintext')
  })

  it('rejects malformed envelopes and base64 helpers round-trip', async () => {
    const vault = new SecretVault()
    await expect(vault.decrypt({ v: 1, algorithm: 'AES-256-GCM', iv: '', ct: '' })).rejects.toThrow()
    const bytes = new Uint8Array([0, 1, 2, 253, 254, 255])
    expect(fromBase64(toBase64(bytes))).toEqual(bytes)
  })
})
