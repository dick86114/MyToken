import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { SecretEnvelope } from '../../src/domain/types'
import {
  STORAGE_KEYS,
  clearMemoryStorage,
  getValue,
  loadConfig,
  setValue,
} from '../../src/storage/localStore'
import {
  clearServerSyncConnection,
  loadLastServerSyncAddress,
  loadLastServerSyncConnection,
  loadLastServerSyncUsername,
  loadRememberedServerSyncPassword,
  removeLastServerSyncAddress,
  removeRememberedServerSyncPassword,
  saveLastServerSyncAddress,
  saveLastServerSyncConnection,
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
    expect(await loadLastServerSyncConnection()).toBeNull()
    expect(await loadLastServerSyncAddress()).toBeNull()
    expect(await loadLastServerSyncUsername()).toBeNull()
    expect(await loadRememberedServerSyncPassword('https://mytoken.home', vault)).toBeNull()
    expect(await getValue(STORAGE_KEYS.serverSyncAddress, undefined)).toBeUndefined()
    expect(await getValue(STORAGE_KEYS.serverSyncPasswords, undefined)).toBeUndefined()
    expect(vault.encrypt).not.toHaveBeenCalled()
    expect(vault.decrypt).not.toHaveBeenCalled()
  })

  it('saves the normalized last connection with its username and removes it on clear', async () => {
    await saveLastServerSyncAddress('HTTPS://MyToken.Home:443/')
    expect(await getValue(STORAGE_KEYS.serverSyncAddress, null)).toEqual({
      address: 'https://mytoken.home',
      username: '',
    })
    expect(await loadLastServerSyncConnection()).toEqual({
      address: 'https://mytoken.home',
      username: '',
    })
    expect(await loadLastServerSyncAddress()).toBe('https://mytoken.home')
    expect(await loadLastServerSyncUsername()).toBe('')

    await saveLastServerSyncConnection('HTTPS://MyToken.Home:443/', '  Alice  ')
    expect(await loadLastServerSyncConnection()).toEqual({
      address: 'https://mytoken.home',
      username: 'Alice',
    })
    expect(await loadLastServerSyncAddress()).toBe('https://mytoken.home')
    expect(await loadLastServerSyncUsername()).toBe('Alice')

    await removeLastServerSyncAddress()
    expect(await loadLastServerSyncConnection()).toBeNull()
    expect(await getValue(STORAGE_KEYS.serverSyncAddress, undefined)).toBeUndefined()
  })

  it('reads legacy plain-string last addresses as an empty username', async () => {
    await setValue(STORAGE_KEYS.serverSyncAddress, 'HTTPS://MyToken.Home:443/')
    expect(await loadLastServerSyncConnection()).toEqual({
      address: 'https://mytoken.home',
      username: '',
    })
    expect(await loadLastServerSyncAddress()).toBe('https://mytoken.home')
    expect(await loadLastServerSyncUsername()).toBe('')
  })

  it('encrypts remembered passwords under address + username, never config.secrets', async () => {
    const vault = stubVault()
    await saveRememberedServerSyncPassword('https://mytoken.home/', 'admin-password', vault)
    expect(vault.encrypt).toHaveBeenCalledWith('admin-password')

    const stored = await getValue<Record<string, SecretEnvelope>>(
      STORAGE_KEYS.serverSyncPasswords,
      {},
    )
    expect(Object.keys(stored)).toEqual(['https://mytoken.home\n'])
    expect(stored['https://mytoken.home\n']).toEqual({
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
      await loadRememberedServerSyncPassword('https://mytoken.home', vault, 'alice'),
    ).toBeNull()
    expect(
      await loadRememberedServerSyncPassword('https://other.home', vault),
    ).toBeNull()
  })

  it('keeps passwords isolated per address + username without overwriting sibling accounts', async () => {
    const vault = stubVault()
    await saveRememberedServerSyncPassword('https://mytoken.home', 'alice-password', vault, 'Alice')
    await saveRememberedServerSyncPassword('https://mytoken.home', 'bob-password', vault, 'bob')
    await saveRememberedServerSyncPassword('https://mytoken.home', 'blank-password', vault)
    await saveRememberedServerSyncPassword('https://other.home', 'other-password', vault, 'alice')

    expect(
      await loadRememberedServerSyncPassword('HTTPS://MyToken.Home:443/', vault, 'alice'),
    ).toBe('alice-password')
    expect(
      await loadRememberedServerSyncPassword('https://mytoken.home', vault, 'ALICE'),
    ).toBe('alice-password')
    expect(
      await loadRememberedServerSyncPassword('https://mytoken.home', vault, 'bob'),
    ).toBe('bob-password')
    expect(
      await loadRememberedServerSyncPassword('https://mytoken.home', vault),
    ).toBe('blank-password')
    expect(
      await loadRememberedServerSyncPassword('https://other.home', vault, 'alice'),
    ).toBe('other-password')

    await removeRememberedServerSyncPassword('https://mytoken.home/', 'ALICE')
    expect(
      await loadRememberedServerSyncPassword('https://mytoken.home', vault, 'alice'),
    ).toBeNull()
    expect(
      await loadRememberedServerSyncPassword('https://mytoken.home', vault, 'bob'),
    ).toBe('bob-password')
    expect(
      await loadRememberedServerSyncPassword('https://mytoken.home', vault),
    ).toBe('blank-password')
    expect(
      await loadRememberedServerSyncPassword('https://other.home', vault, 'alice'),
    ).toBe('other-password')
  })

  it('keeps the legacy address-only envelope readable for the blank account and migrates on save', async () => {
    const vault = stubVault()
    const legacyEnvelope = await vault.encrypt('legacy-password')
    await setValue(STORAGE_KEYS.serverSyncPasswords, {
      'https://mytoken.home': legacyEnvelope,
    })

    expect(
      await loadRememberedServerSyncPassword('https://mytoken.home', vault),
    ).toBe('legacy-password')
    expect(
      await loadRememberedServerSyncPassword('https://mytoken.home', vault, 'alice'),
    ).toBeNull()

    await saveRememberedServerSyncPassword('https://mytoken.home', 'new-password', vault)
    const migrated = await getValue<Record<string, SecretEnvelope>>(
      STORAGE_KEYS.serverSyncPasswords,
      {},
    )
    expect(Object.keys(migrated)).toEqual(['https://mytoken.home\n'])
    expect(
      await loadRememberedServerSyncPassword('https://mytoken.home', vault),
    ).toBe('new-password')

    await removeRememberedServerSyncPassword('https://mytoken.home')
    expect(await getValue(STORAGE_KEYS.serverSyncPasswords, undefined)).toBeUndefined()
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

  it('clears only the bound account when clearing a connection', async () => {
    const vault = stubVault()
    await saveLastServerSyncConnection('https://mytoken.home', 'bob')
    await saveRememberedServerSyncPassword('https://mytoken.home', 'alice-password', vault, 'alice')
    await saveRememberedServerSyncPassword('https://mytoken.home', 'bob-password', vault, 'bob')

    await clearServerSyncConnection('https://mytoken.home/', 'bob')
    expect(await loadLastServerSyncConnection()).toBeNull()
    expect(
      await loadRememberedServerSyncPassword('https://mytoken.home', vault, 'bob'),
    ).toBeNull()
    expect(
      await loadRememberedServerSyncPassword('https://mytoken.home', vault, 'alice'),
    ).toBe('alice-password')
  })

  it('clears a legacy address-only password when clearing the blank connection', async () => {
    const vault = stubVault()
    const legacyEnvelope = await vault.encrypt('legacy-password')
    await setValue(STORAGE_KEYS.serverSyncAddress, 'https://mytoken.home')
    await setValue(STORAGE_KEYS.serverSyncPasswords, {
      'https://mytoken.home': legacyEnvelope,
    })

    await clearServerSyncConnection('https://mytoken.home/')
    expect(await loadLastServerSyncConnection()).toBeNull()
    expect(await getValue(STORAGE_KEYS.serverSyncPasswords, undefined)).toBeUndefined()
  })

  it('returns null when a saved envelope cannot be decrypted', async () => {
    const vault = stubVault({ failDecrypt: true })
    await saveRememberedServerSyncPassword('https://mytoken.home', 'admin-password', vault, 'alice')
    expect(
      await loadRememberedServerSyncPassword('https://mytoken.home', vault, 'alice'),
    ).toBeNull()
  })

  it('rejects invalid addresses on save', async () => {
    const vault = stubVault()
    await expect(saveLastServerSyncConnection('ftp://mytoken.home', 'alice')).rejects.toThrow()
    await expect(saveLastServerSyncAddress('ftp://mytoken.home')).rejects.toThrow()
    await expect(
      saveRememberedServerSyncPassword('not a url', 'password', vault, 'alice'),
    ).rejects.toThrow()
  })

  it('round-trips through the real SecretVault without persisting plaintext', async () => {
    const vault = new SecretVault()
    const address = 'https://mytoken.home'
    await saveLastServerSyncConnection(address, 'alice')
    await saveRememberedServerSyncPassword(address, 'real-vault-password', vault, 'alice')

    const stored = await getValue<Record<string, SecretEnvelope>>(
      STORAGE_KEYS.serverSyncPasswords,
      {},
    )
    const envelope = stored[`${address}\nalice`]
    expect(envelope.algorithm).toBe('AES-256-GCM')
    expect(envelope.ct).not.toContain('real-vault-password')
    expect(JSON.stringify(stored)).not.toContain('real-vault-password')
    expect(
      await loadRememberedServerSyncPassword(address, vault, 'alice'),
    ).toBe('real-vault-password')

    await clearServerSyncConnection(address, 'alice')
    expect(
      await loadRememberedServerSyncPassword(address, vault, 'alice'),
    ).toBeNull()
  })
})
