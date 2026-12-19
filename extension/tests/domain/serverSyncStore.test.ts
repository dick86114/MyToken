import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { SecretEnvelope } from '../../src/domain/types'
import {
  STORAGE_KEYS,
  clearMemoryStorage,
  getValue,
  loadConfig,
} from '../../src/storage/localStore'
import {
  clearServerSyncConnection,
  loadLastServerSyncAddress,
  loadRememberedServerSyncPassword,
  removeLastServerSyncAddress,
  removeRememberedServerSyncPassword,
  saveLastServerSyncAddress,
  saveRememberedServerSyncPassword,
  type ServerSyncPasswordVault,
} from '../../src/storage/serverSyncStore'
import { SecretVault } from '../../src/storage/secretVault'

interface StubVault extends ServerSyncPasswordVault {
  encrypt: ReturnType<typeof vi.fn<(plaintext: string) => Promise<SecretEnvelope>>>
  decrypt: ReturnType<typeof vi.fn<(envelope: SecretEnvelope) => Promise<string>>>
}

function stubVault(options: { failDecrypt?: boolean } = {}): StubVault {
  return {
    encrypt: vi.fn(async (plaintext: string): Promise<SecretEnvelope> => ({
      v: 1,
      algorithm: 'AES-256-GCM',
      iv: 'stub-iv',
      ct: `sealed:${Buffer.from(plaintext, 'utf8').toString('base64')}`,
    })),
    decrypt: vi.fn(async (envelope: SecretEnvelope): Promise<string> => {
      if (options.failDecrypt) throw new Error('decrypt failed')
      return Buffer.from(envelope.ct.replace(/^sealed:/, ''), 'base64').toString('utf8')
    }),
  }
}

beforeEach(() => {
  clearMemoryStorage()
  vi.restoreAllMocks()
})

describe('server sync address and remembered password storage', () => {
  it('stores nothing by default and never writes on read', async () => {
    const vault = stubVault()
    expect(await loadLastServerSyncAddress()).toBeNull()
    expect(await loadRememberedServerSyncPassword('https://mytoken.home', vault)).toBeNull()
    expect(await getValue(STORAGE_KEYS.serverSyncAddress, undefined)).toBeUndefined()
    expect(await getValue(STORAGE_KEYS.serverSyncPasswords, undefined)).toBeUndefined()
    expect(vault.encrypt).not.toHaveBeenCalled()
    expect(vault.decrypt).not.toHaveBeenCalled()
  })

  it('saves the normalized address under its own key and removes it on clear', async () => {
    await saveLastServerSyncAddress('HTTPS://MyToken.Home:443/')
    expect(await getValue(STORAGE_KEYS.serverSyncAddress, null)).toBe('https://mytoken.home')
    expect(await loadLastServerSyncAddress()).toBe('https://mytoken.home')

    await removeLastServerSyncAddress()
    expect(await loadLastServerSyncAddress()).toBeNull()
    expect(await getValue(STORAGE_KEYS.serverSyncAddress, undefined)).toBeUndefined()
  })

  it('encrypts remembered passwords into an independent key, never config.secrets', async () => {
    const vault = stubVault()
    await saveRememberedServerSyncPassword('https://mytoken.home/', 'admin-password', vault)
    expect(vault.encrypt).toHaveBeenCalledWith('admin-password')

    const stored = await getValue<Record<string, SecretEnvelope>>(
      STORAGE_KEYS.serverSyncPasswords,
      {},
    )
    expect(Object.keys(stored)).toEqual(['https://mytoken.home'])
    expect(stored['https://mytoken.home']).toEqual({
      v: 1,
      algorithm: 'AES-256-GCM',
      iv: 'stub-iv',
      ct: `sealed:${Buffer.from('admin-password', 'utf8').toString('base64')}`,
    })
    expect(JSON.stringify(stored)).not.toContain('admin-password')
    expect((await loadConfig()).secrets).toEqual({})

    expect(
      await loadRememberedServerSyncPassword('https://mytoken.home', vault),
    ).toBe('admin-password')
    expect(
      await loadRememberedServerSyncPassword('HTTPS://MYTOKEN.HOME:443', vault),
    ).toBe('admin-password')
    expect(
      await loadRememberedServerSyncPassword('https://other.home', vault),
    ).toBeNull()
  })

  it('removes the password when remembering is turned off or cleared', async () => {
    const vault = stubVault()
    await saveRememberedServerSyncPassword('https://mytoken.home', 'admin-password', vault)
    await removeRememberedServerSyncPassword('https://mytoken.home/')
    expect(await loadRememberedServerSyncPassword('https://mytoken.home', vault)).toBeNull()
    expect(await getValue(STORAGE_KEYS.serverSyncPasswords, undefined)).toBeUndefined()

    await saveRememberedServerSyncPassword('https://mytoken.home', 'admin-password', vault)
    await saveRememberedServerSyncPassword('https://mytoken.home', '', vault)
    expect(await loadRememberedServerSyncPassword('https://mytoken.home', vault)).toBeNull()
  })

  it('keeps passwords isolated per canonical address', async () => {
    const vault = stubVault()
    await saveRememberedServerSyncPassword('https://one.home', 'password-one', vault)
    await saveRememberedServerSyncPassword('https://two.home', 'password-two', vault)
    expect(await loadRememberedServerSyncPassword('https://one.home', vault)).toBe('password-one')
    expect(await loadRememberedServerSyncPassword('https://two.home', vault)).toBe('password-two')

    await removeRememberedServerSyncPassword('https://one.home')
    expect(await loadRememberedServerSyncPassword('https://one.home', vault)).toBeNull()
    expect(await loadRememberedServerSyncPassword('https://two.home', vault)).toBe('password-two')
  })

  it('clears both last address and its password when the address is cleared', async () => {
    const vault = stubVault()
    await saveLastServerSyncAddress('https://mytoken.home')
    await saveRememberedServerSyncPassword('https://mytoken.home', 'admin-password', vault)

    await clearServerSyncConnection('https://mytoken.home/')
    expect(await loadLastServerSyncAddress()).toBeNull()
    expect(await loadRememberedServerSyncPassword('https://mytoken.home', vault)).toBeNull()
    expect(await getValue(STORAGE_KEYS.serverSyncAddress, undefined)).toBeUndefined()
    expect(await getValue(STORAGE_KEYS.serverSyncPasswords, undefined)).toBeUndefined()
  })

  it('returns null when a saved envelope cannot be decrypted', async () => {
    const vault = stubVault({ failDecrypt: true })
    await saveRememberedServerSyncPassword('https://mytoken.home', 'admin-password', vault)
    expect(await loadRememberedServerSyncPassword('https://mytoken.home', vault)).toBeNull()
  })

  it('rejects invalid addresses on save', async () => {
    const vault = stubVault()
    await expect(saveLastServerSyncAddress('ftp://mytoken.home')).rejects.toThrow()
    await expect(
      saveRememberedServerSyncPassword('not a url', 'password', vault),
    ).rejects.toThrow()
  })

  it('round-trips through the real SecretVault without persisting plaintext', async () => {
    const vault = new SecretVault()
    const address = 'https://mytoken.home'
    await saveLastServerSyncAddress(address)
    await saveRememberedServerSyncPassword(address, 'real-vault-password', vault)

    const stored = await getValue<Record<string, SecretEnvelope>>(
      STORAGE_KEYS.serverSyncPasswords,
      {},
    )
    const envelope = stored[address]
    expect(envelope.algorithm).toBe('AES-256-GCM')
    expect(envelope.ct).not.toContain('real-vault-password')
    expect(JSON.stringify(stored)).not.toContain('real-vault-password')
    expect(await loadRememberedServerSyncPassword(address, vault)).toBe('real-vault-password')

    await clearServerSyncConnection(address)
    expect(await loadRememberedServerSyncPassword(address, vault)).toBeNull()
  })
})
