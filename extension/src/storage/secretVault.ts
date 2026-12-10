import type { SecretEnvelope } from '../domain/types'

/**
 * AES-256-GCM vault with a non-extractable key held in IndexedDB.
 *
 * There is deliberately no master password: the key is generated on first use
 * with `extractable: false`, so JavaScript can never read the raw bytes. Only
 * ciphertext envelopes ever reach `chrome.storage.local`.
 */

const DB_NAME = 'mytoken-keystore'
const STORE_NAME = 'keys'
const MASTER_KEY_ID = 'vault-master-v1'
const KEY_ALGORITHM: AesKeyGenParams = { name: 'AES-GCM', length: 256 }

export function toBase64(bytes: ArrayBuffer | Uint8Array): string {
  const view = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes)
  let binary = ''
  for (let index = 0; index < view.length; index += 1) {
    binary += String.fromCharCode(view[index])
  }
  return btoa(binary)
}

export function fromBase64(value: string): Uint8Array {
  const binary = atob(value)
  const bytes = new Uint8Array(binary.length)
  for (let index = 0; index < binary.length; index += 1) {
    bytes[index] = binary.charCodeAt(index)
  }
  return bytes
}

function subtle(): SubtleCrypto {
  const cryptoImpl = globalThis.crypto
  if (!cryptoImpl?.subtle) throw new Error('Web Crypto is unavailable')
  return cryptoImpl.subtle
}

function openDatabase(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const request = indexedDB.open(DB_NAME, 1)
    request.onupgradeneeded = () => {
      const database = request.result
      if (!database.objectStoreNames.contains(STORE_NAME)) {
        database.createObjectStore(STORE_NAME)
      }
    }
    request.onsuccess = () => resolve(request.result)
    request.onerror = () => reject(request.error ?? new Error('IndexedDB unavailable'))
  })
}

function readKey(): Promise<CryptoKey | undefined> {
  return new Promise((resolve, reject) => {
    openDatabase().then((database) => {
      const transaction = database.transaction(STORE_NAME, 'readonly')
      const request = transaction.objectStore(STORE_NAME).get(MASTER_KEY_ID)
      request.onsuccess = () => resolve(request.result as CryptoKey | undefined)
      request.onerror = () => reject(request.error ?? new Error('could not read vault key'))
      transaction.oncomplete = () => database.close()
    }, reject)
  })
}

function writeKey(key: CryptoKey): Promise<void> {
  return new Promise((resolve, reject) => {
    openDatabase().then((database) => {
      const transaction = database.transaction(STORE_NAME, 'readwrite')
      transaction.objectStore(STORE_NAME).put(key, MASTER_KEY_ID)
      transaction.oncomplete = () => {
        database.close()
        resolve()
      }
      transaction.onerror = () => reject(transaction.error ?? new Error('could not write vault key'))
    }, reject)
  })
}

export class SecretVault {
  private keyPromise: Promise<CryptoKey> | null = null

  private async masterKey(): Promise<CryptoKey> {
    if (!this.keyPromise) {
      this.keyPromise = (async () => {
        const existing = await readKey()
        if (existing) return existing
        const generated = (await subtle().generateKey(KEY_ALGORITHM, false, [
          'encrypt',
          'decrypt',
        ])) as CryptoKey
        await writeKey(generated)
        return generated
      })()
    }
    return this.keyPromise
  }

  async encrypt(plaintext: string): Promise<SecretEnvelope> {
    const key = await this.masterKey()
    const iv = globalThis.crypto.getRandomValues(new Uint8Array(12))
    const ciphertext = await subtle().encrypt(
      { name: 'AES-GCM', iv },
      key,
      new TextEncoder().encode(plaintext),
    )
    return {
      v: 1,
      algorithm: 'AES-256-GCM',
      iv: toBase64(iv),
      ct: toBase64(ciphertext),
    }
  }

  async decrypt(envelope: SecretEnvelope): Promise<string> {
    if (envelope?.v !== 1 || envelope.algorithm !== 'AES-256-GCM' || !envelope.iv || !envelope.ct) {
      throw new Error('invalid secret envelope')
    }
    const key = await this.masterKey()
    const plaintext = await subtle().decrypt(
      { name: 'AES-GCM', iv: fromBase64(envelope.iv) },
      key,
      fromBase64(envelope.ct),
    )
    return new TextDecoder().decode(plaintext)
  }

  /** Testing hook: forget the cached key promise. */
  reset(): void {
    this.keyPromise = null
  }
}

export const secretVault = new SecretVault()
