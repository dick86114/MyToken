import type { SecretEnvelope } from '../domain/types'
import { parseServerSyncAddress } from '../domain/serverSync'
import { STORAGE_KEYS, getValue, removeValue, setValue } from './localStore'
import { secretVault } from './secretVault'

/**
 * Server-sync connection memory stored in `chrome.storage.local`:
 * - `mytoken.serverSync.address`: last successfully connected canonical URL (not secret)
 * - `mytoken.serverSync.passwords`: per-address vault-encrypted password envelopes
 *
 * The password lives outside `config.secrets` so credential sync/overwrite
 * logic can never misread it as a credential secret.
 */

export interface ServerSyncPasswordVault {
  encrypt(plaintext: string): Promise<SecretEnvelope>
  decrypt(envelope: SecretEnvelope): Promise<string>
}

type RememberedPasswordMap = Record<string, SecretEnvelope>

function canonicalKey(raw: string): string | null {
  try {
    return parseServerSyncAddress(raw).canonicalString
  } catch {
    return null
  }
}

async function readPasswordMap(): Promise<RememberedPasswordMap> {
  const value = await getValue<RememberedPasswordMap>(STORAGE_KEYS.serverSyncPasswords, {})
  if (!value || typeof value !== 'object' || Array.isArray(value)) return {}
  return value
}

export async function loadLastServerSyncAddress(): Promise<string | null> {
  const raw = await getValue<string | null>(STORAGE_KEYS.serverSyncAddress, null)
  if (typeof raw !== 'string' || !raw.trim()) return null
  return canonicalKey(raw)
}

export async function saveLastServerSyncAddress(address: string): Promise<void> {
  const key = canonicalKey(address)
  if (!key) throw new Error('服务端地址无效')
  await setValue(STORAGE_KEYS.serverSyncAddress, key)
}

export async function removeLastServerSyncAddress(): Promise<void> {
  await removeValue(STORAGE_KEYS.serverSyncAddress)
}

export async function loadRememberedServerSyncPassword(
  address: string,
  vault: ServerSyncPasswordVault = secretVault,
): Promise<string | null> {
  const key = canonicalKey(address)
  if (!key) return null
  const map = await readPasswordMap()
  const envelope = map[key]
  if (!envelope) return null
  try {
    const password = await vault.decrypt(envelope)
    return typeof password === 'string' && password.length > 0 ? password : null
  } catch {
    return null
  }
}

export async function saveRememberedServerSyncPassword(
  address: string,
  password: string,
  vault: ServerSyncPasswordVault = secretVault,
): Promise<void> {
  const key = canonicalKey(address)
  if (!key) throw new Error('服务端地址无效')
  if (!password) {
    await removeRememberedServerSyncPassword(key)
    return
  }
  const envelope = await vault.encrypt(password)
  const map = await readPasswordMap()
  await setValue(STORAGE_KEYS.serverSyncPasswords, { ...map, [key]: envelope })
}

export async function removeRememberedServerSyncPassword(address: string): Promise<void> {
  const key = canonicalKey(address)
  if (!key) return
  const map = await readPasswordMap()
  if (!(key in map)) return
  const next: RememberedPasswordMap = { ...map }
  delete next[key]
  if (Object.keys(next).length === 0) {
    await removeValue(STORAGE_KEYS.serverSyncPasswords)
    return
  }
  await setValue(STORAGE_KEYS.serverSyncPasswords, next)
}

/** Clears the last address and the saved password bound to it. */
export async function clearServerSyncConnection(address: string | null): Promise<void> {
  await removeLastServerSyncAddress()
  if (address) await removeRememberedServerSyncPassword(address)
}
