import type { SecretEnvelope } from '../domain/types'
import {
  normalizeServerSyncUsername,
  parseServerSyncAddress,
  serverSyncAccountKey,
} from '../domain/serverSync'
import { STORAGE_KEYS, getValue, removeValue, setValue } from './localStore'
import { secretVault } from './secretVault'

/**
 * Server-sync connection memory stored in `chrome.storage.local`:
 * - `mytoken.serverSync.address`: last successfully connected canonical URL + username (not secret)
 * - `mytoken.serverSync.passwords`: vault-encrypted password envelopes keyed by address + username
 *
 * The password lives outside `config.secrets` so credential sync/overwrite
 * logic can never misread it as a credential secret.
 */

export interface ServerSyncPasswordVault {
  encrypt(plaintext: string): Promise<SecretEnvelope>
  decrypt(envelope: SecretEnvelope): Promise<string>
}

export interface LastServerSyncConnection {
  address: string
  username: string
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

function parseStoredLastConnection(raw: unknown): LastServerSyncConnection | null {
  // Legacy value was a plain canonical URL string from the single-admin era.
  if (typeof raw === 'string') {
    const address = canonicalKey(raw)
    return address ? { address, username: '' } : null
  }
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null
  const record = raw as Record<string, unknown>
  if (typeof record.address !== 'string') return null
  const address = canonicalKey(record.address)
  if (!address) return null
  return {
    address,
    username: normalizeServerSyncUsername(
      typeof record.username === 'string' ? record.username : '',
    ),
  }
}

export async function loadLastServerSyncConnection(): Promise<LastServerSyncConnection | null> {
  const raw = await getValue<unknown>(STORAGE_KEYS.serverSyncAddress, null)
  return parseStoredLastConnection(raw)
}

export async function saveLastServerSyncConnection(
  address: string,
  username = '',
): Promise<void> {
  const key = canonicalKey(address)
  if (!key) throw new Error('服务端地址无效')
  await setValue(STORAGE_KEYS.serverSyncAddress, {
    address: key,
    username: normalizeServerSyncUsername(username),
  } satisfies LastServerSyncConnection)
}

export async function loadLastServerSyncAddress(): Promise<string | null> {
  const connection = await loadLastServerSyncConnection()
  return connection?.address ?? null
}

export async function loadLastServerSyncUsername(): Promise<string | null> {
  const connection = await loadLastServerSyncConnection()
  return connection ? connection.username : null
}

export async function saveLastServerSyncAddress(
  address: string,
  username = '',
): Promise<void> {
  await saveLastServerSyncConnection(address, username)
}

export async function removeLastServerSyncAddress(): Promise<void> {
  await removeValue(STORAGE_KEYS.serverSyncAddress)
}

export async function loadRememberedServerSyncPassword(
  address: string,
  vault: ServerSyncPasswordVault = secretVault,
  username = '',
): Promise<string | null> {
  const canonical = canonicalKey(address)
  const compositeKey = serverSyncAccountKey(address, username)
  if (!canonical || !compositeKey) return null
  const map = await readPasswordMap()
  let envelope = map[compositeKey]
  // Backward compatibility: pre-multi-account memories were keyed by address only.
  if (!envelope && !normalizeServerSyncUsername(username)) {
    envelope = map[canonical]
  }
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
  username = '',
): Promise<void> {
  const compositeKey = serverSyncAccountKey(address, username)
  if (!compositeKey) throw new Error('服务端地址无效')
  if (!password) {
    await removeRememberedServerSyncPassword(address, username)
    return
  }
  const canonical = canonicalKey(address)
  if (!canonical) throw new Error('服务端地址无效')
  const envelope = await vault.encrypt(password)
  const map = await readPasswordMap()
  const next: RememberedPasswordMap = { ...map, [compositeKey]: envelope }
  if (!normalizeServerSyncUsername(username) && canonical in next) {
    delete next[canonical]
  }
  await setValue(STORAGE_KEYS.serverSyncPasswords, next)
}

export async function removeRememberedServerSyncPassword(
  address: string,
  username = '',
): Promise<void> {
  const canonical = canonicalKey(address)
  const compositeKey = serverSyncAccountKey(address, username)
  if (!canonical || !compositeKey) return
  const map = await readPasswordMap()
  const next: RememberedPasswordMap = { ...map }
  let changed = false
  if (compositeKey in next) {
    delete next[compositeKey]
    changed = true
  }
  if (!normalizeServerSyncUsername(username) && canonical in next) {
    delete next[canonical]
    changed = true
  }
  if (!changed) return
  if (Object.keys(next).length === 0) {
    await removeValue(STORAGE_KEYS.serverSyncPasswords)
    return
  }
  await setValue(STORAGE_KEYS.serverSyncPasswords, next)
}

/** Clears the last connection and the saved password bound to its address + account. */
export async function clearServerSyncConnection(
  address: string | null,
  username = '',
): Promise<void> {
  await removeLastServerSyncAddress()
  if (address) await removeRememberedServerSyncPassword(address, username)
}
