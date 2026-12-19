import {
  DEFAULT_SETTINGS,
  type AccountSnapshot,
  type Credential,
  type ExtensionSettings,
  type RuntimeState,
  type SecretEnvelope,
  type StoredConfig,
} from '../domain/types'
import { keySuffix } from '../domain/metadata'
import type { SecretVault } from './secretVault'

/**
 * All extension state lives in `chrome.storage.local`; `chrome.storage.sync`
 * is deliberately never touched so secrets cannot travel through a Google
 * account. The in-memory fallback keeps pure tests free of browser globals.
 */

export const STORAGE_KEYS = {
  config: 'mytoken.config',
  snapshots: 'mytoken.snapshots',
  docker: 'mytoken.docker',
  icon: 'mytoken.icon',
  alerts: 'mytoken.alerts',
  refresh: 'mytoken.refresh',
  dockerCache: 'mytoken.dockerCache',
  systemTheme: 'mytoken.systemTheme',
  serverSyncAddress: 'mytoken.serverSync.address',
  serverSyncPasswords: 'mytoken.serverSync.passwords',
} as const

/** Reserved key in `config.secrets` for the Docker companion API token. */
export const DOCKER_SECRET_ID = 'docker-token'

/** Cached OS color scheme written by the offscreen observer. */
export interface SystemThemeState {
  dark: boolean
  updatedAt: number
}

export async function loadSystemTheme(): Promise<SystemThemeState | null> {
  return getValue<SystemThemeState | null>(STORAGE_KEYS.systemTheme, null)
}

export async function saveSystemTheme(state: SystemThemeState): Promise<void> {
  await writeRaw(STORAGE_KEYS.systemTheme, state)
}

export interface DockerCache {
  credentials: Credential[]
  displayOrder: string[]
  snapshots: Record<string, AccountSnapshot>
  refreshedAt: number
}

export const EMPTY_DOCKER_CACHE: DockerCache = {
  credentials: [],
  displayOrder: [],
  snapshots: {},
  refreshedAt: 0,
}

export async function loadDockerCache(): Promise<DockerCache> {
  return getValue<DockerCache>(STORAGE_KEYS.dockerCache, { ...EMPTY_DOCKER_CACHE })
}

export async function saveDockerCache(cache: DockerCache): Promise<void> {
  await writeRaw(STORAGE_KEYS.dockerCache, cache)
}

export interface DockerState {
  refreshedAt: number
  cooldownRemainingSeconds: number
  lastError: string
  connected: boolean
}

export interface IconHysteresisState {
  switched: boolean
  lastPercent: number | null
  lastMetricId: string | null
  threshold: number
}

export const DEFAULT_DOCKER_STATE: DockerState = {
  refreshedAt: 0,
  cooldownRemainingSeconds: 0,
  lastError: '',
  connected: false,
}

export const DEFAULT_ICON_STATE: IconHysteresisState = {
  switched: false,
  lastPercent: null,
  lastMetricId: null,
  threshold: 80,
}

export function defaultConfig(): StoredConfig {
  return {
    settings: { ...DEFAULT_SETTINGS },
    credentials: [],
    displayOrder: [],
    secrets: {},
    backupSettings: {},
    updatedAt: Date.now(),
  }
}

const memory = new Map<string, unknown>()

function hasChromeStorage(): boolean {
  return (
    typeof chrome !== 'undefined' &&
    typeof chrome.storage !== 'undefined' &&
    Boolean(chrome.storage.local)
  )
}

async function readRaw<T>(key: string): Promise<T | undefined> {
  if (hasChromeStorage()) {
    const result = await chrome.storage.local.get(key)
    return result[key] as T | undefined
  }
  return memory.get(key) as T | undefined
}

async function writeRaw(key: string, value: unknown): Promise<void> {
  if (hasChromeStorage()) {
    await chrome.storage.local.set({ [key]: value })
    return
  }
  memory.set(key, value)
}

export async function getValue<T>(key: string, fallback: T): Promise<T> {
  const value = await readRaw<T>(key)
  return value === undefined || value === null ? fallback : value
}

export async function setValue(key: string, value: unknown): Promise<void> {
  await writeRaw(key, value)
}

export async function removeValue(key: string): Promise<void> {
  if (hasChromeStorage()) {
    await chrome.storage.local.remove(key)
    return
  }
  memory.delete(key)
}

/** Test hook. */
export function clearMemoryStorage(): void {
  memory.clear()
}

function normalizeConfig(raw: Partial<StoredConfig> | undefined): StoredConfig {
  const base = defaultConfig()
  if (!raw) return base
  return {
    settings: { ...base.settings, ...(raw.settings ?? {}) },
    credentials: Array.isArray(raw.credentials) ? raw.credentials : [],
    displayOrder: Array.isArray(raw.displayOrder) ? raw.displayOrder : [],
    secrets: raw.secrets ?? {},
    backupSettings: raw.backupSettings ?? {},
    updatedAt: raw.updatedAt ?? Date.now(),
  }
}

export async function loadConfig(): Promise<StoredConfig> {
  const raw = await readRaw<Partial<StoredConfig>>(STORAGE_KEYS.config)
  return normalizeConfig(raw)
}

export async function saveConfig(config: StoredConfig): Promise<void> {
  await writeRaw(STORAGE_KEYS.config, { ...config, updatedAt: Date.now() })
}

let configLock: Promise<unknown> = Promise.resolve()

/** Serialized read-modify-write so concurrent popup/alarm edits cannot clobber. */
export function mutateConfig(
  mutator: (config: StoredConfig) => StoredConfig | Promise<StoredConfig>,
): Promise<StoredConfig> {
  const run = async () => {
    const config = await loadConfig()
    const next = await mutator(config)
    await saveConfig(next)
    return next
  }
  const result = configLock.then(run, run)
  configLock = result.catch(() => undefined)
  return result
}

export async function updateSettings(
  patch: Partial<ExtensionSettings>,
): Promise<StoredConfig> {
  return mutateConfig((config) => ({
    ...config,
    settings: { ...config.settings, ...patch },
  }))
}

export interface CredentialInput {
  credential: Omit<Credential, 'keySuffix'>
  secret?: string
}

export async function saveCredential(
  input: CredentialInput,
  vault: SecretVault,
): Promise<StoredConfig> {
  const envelope = input.secret ? await vault.encrypt(input.secret) : null
  return mutateConfig((config) => {
    const existingIndex = config.credentials.findIndex(
      (credential) => credential.id === input.credential.id,
    )
    const nextCredential: Credential = {
      ...input.credential,
      keySuffix:
        input.secret !== undefined
          ? keySuffix(input.secret)
          : (config.credentials[existingIndex]?.keySuffix ?? ''),
    }
    const credentials = [...config.credentials]
    if (existingIndex >= 0) credentials[existingIndex] = nextCredential
    else credentials.push(nextCredential)
    const displayOrder = config.displayOrder.includes(nextCredential.id)
      ? config.displayOrder
      : [...config.displayOrder, nextCredential.id]
    return {
      ...config,
      credentials,
      displayOrder,
      secrets: envelope
        ? { ...config.secrets, [nextCredential.id]: envelope }
        : config.secrets,
    }
  })
}

export async function deleteCredential(id: string): Promise<StoredConfig> {
  return mutateConfig((config) => {
    const secrets = { ...config.secrets }
    delete secrets[id]
    return {
      ...config,
      credentials: config.credentials.filter((credential) => credential.id !== id),
      displayOrder: config.displayOrder.filter((credentialId) => credentialId !== id),
      secrets,
    }
  })
}

export async function setCredentialEnabled(id: string, enabled: boolean): Promise<StoredConfig> {
  return mutateConfig((config) => ({
    ...config,
    credentials: config.credentials.map((credential) =>
      credential.id === id ? { ...credential, isEnabled: enabled } : credential,
    ),
  }))
}

/** Reordering is explicit user intent; health changes never call this. */
export async function setDisplayOrder(displayOrder: string[]): Promise<StoredConfig> {
  return mutateConfig((config) => {
    const unique: string[] = []
    for (const id of displayOrder) if (!unique.includes(id)) unique.push(id)
    for (const credential of config.credentials) {
      if (!unique.includes(credential.id)) unique.push(credential.id)
    }
    return { ...config, displayOrder: unique }
  })
}

export async function loadSnapshots(): Promise<Record<string, AccountSnapshot>> {
  return getValue<Record<string, AccountSnapshot>>(STORAGE_KEYS.snapshots, {})
}

export async function saveSnapshot(snapshot: AccountSnapshot): Promise<void> {
  const snapshots = await loadSnapshots()
  snapshots[snapshot.credentialId] = snapshot
  await writeRaw(STORAGE_KEYS.snapshots, snapshots)
}

export async function saveSnapshots(
  next: Record<string, AccountSnapshot>,
): Promise<void> {
  await writeRaw(STORAGE_KEYS.snapshots, next)
}

export async function loadDockerState(): Promise<DockerState> {
  return getValue<DockerState>(STORAGE_KEYS.docker, { ...DEFAULT_DOCKER_STATE })
}

export async function saveDockerState(state: DockerState): Promise<void> {
  await writeRaw(STORAGE_KEYS.docker, state)
}

export async function loadIconState(): Promise<IconHysteresisState> {
  return getValue<IconHysteresisState>(STORAGE_KEYS.icon, { ...DEFAULT_ICON_STATE })
}

export async function saveIconState(state: IconHysteresisState): Promise<void> {
  await writeRaw(STORAGE_KEYS.icon, state)
}

export async function loadAlertState(): Promise<Record<string, number>> {
  return getValue<Record<string, number>>(STORAGE_KEYS.alerts, {})
}

export async function saveAlertState(state: Record<string, number>): Promise<void> {
  await writeRaw(STORAGE_KEYS.alerts, state)
}

export async function loadLastRefreshAt(): Promise<number> {
  return getValue<number>(STORAGE_KEYS.refresh, 0)
}

export async function saveLastRefreshAt(value: number): Promise<void> {
  await writeRaw(STORAGE_KEYS.refresh, value)
}

export async function readSecret(
  credentialId: string,
  vault: SecretVault,
): Promise<string | null> {
  const config = await loadConfig()
  const envelope: SecretEnvelope | undefined = config.secrets[credentialId]
  if (!envelope) return null
  return vault.decrypt(envelope)
}

/** Assembles the read-only state pushed to popup/options. */
export async function loadRuntimeState(): Promise<RuntimeState> {
  const [config, standaloneSnapshots, docker, lastRefreshAt, dockerCache] = await Promise.all([
    loadConfig(),
    loadSnapshots(),
    loadDockerState(),
    loadLastRefreshAt(),
    loadDockerCache(),
  ])
  const useDocker = config.settings.mode === 'docker'
  const snapshots = useDocker ? dockerCache.snapshots : standaloneSnapshots
  return {
    mode: config.settings.mode,
    settings: config.settings,
    credentials: useDocker ? dockerCache.credentials : config.credentials,
    displayOrder: useDocker ? dockerCache.displayOrder : config.displayOrder,
    snapshots,
    docker: {
      configured: Boolean(config.settings.dockerBaseUrl),
      baseUrl: config.settings.dockerBaseUrl,
      refreshedAt: docker.refreshedAt,
      cooldownRemainingSeconds: docker.cooldownRemainingSeconds,
      lastError: docker.lastError,
      connected: docker.connected,
    },
    lastRefreshAt,
    refreshing: false,
  }
}

export function storageAreaName(): 'local' {
  return 'local'
}
