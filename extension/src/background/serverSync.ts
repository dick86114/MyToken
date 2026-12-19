import { BackupError, parseBackup, type ParsedBackup } from '../domain/backup'
import { originPatternFor } from '../domain/metadata'
import {
  SERVER_SYNC_MESSAGES,
  ServerSyncError,
  lockedServerSyncMessage,
  makeServerSyncPlan,
  materializeServerSyncPlan,
  parseServerSyncAddress,
  serverSyncApplySummary,
  serverSyncServerErrorMessage,
  toServerSyncPreviewPlan,
  type ServerSyncAddress,
  type ServerSyncApplyResult,
  type ServerSyncMode,
  type ServerSyncPreviewResult,
} from '../domain/serverSync'
import type {
  AccountSnapshot,
  ExtensionSettings,
  SecretEnvelope,
  StoredConfig,
} from '../domain/types'
import {
  DOCKER_SECRET_ID,
  loadConfig,
  loadSnapshots,
  mutateConfig,
  saveSnapshots,
} from '../storage/localStore'
import { secretVault } from '../storage/secretVault'

// ---------------------------------------------------------------------------
// HTTP client: healthz → login → export → logout, all inside the service worker
// ---------------------------------------------------------------------------

export interface ServerSyncVault {
  encrypt(plaintext: string): Promise<SecretEnvelope>
  decrypt(envelope: SecretEnvelope): Promise<string>
}

export interface ServerSyncTimeouts {
  healthMs: number
  loginMs: number
  exportMs: number
  logoutMs: number
}

export const DEFAULT_EXPORT_MAX_BYTES = 10 * 1024 * 1024
const HEALTH_MAX_BYTES = 64 * 1024
const LOGIN_MAX_BYTES = 128 * 1024
const LOGOUT_MAX_BYTES = 64 * 1024
const DEFAULT_TIMEOUTS: ServerSyncTimeouts = {
  healthMs: 10_000,
  loginMs: 15_000,
  exportMs: 30_000,
  logoutMs: 5_000,
}

export interface FetchServerSyncBackupOptions {
  baseUrl: string
  password: string
  /** Injected for tests; defaults to global fetch. */
  fetchImpl?: typeof fetch
  /** Injected for tests; defaults to chrome.permissions.contains. */
  hasHostPermission?: (originPattern: string) => Promise<boolean>
  exportMaxBytes?: number
  timeouts?: Partial<ServerSyncTimeouts>
}

export interface ServerSyncFetchResult {
  parsed: ParsedBackup
  address: ServerSyncAddress
}

async function chromeHasHostPermission(pattern: string): Promise<boolean> {
  if (typeof chrome === 'undefined' || !chrome.permissions?.contains) return true
  try {
    return await chrome.permissions.contains({ origins: [pattern] })
  } catch {
    return false
  }
}

function isAbortError(error: unknown): boolean {
  return (
    typeof error === 'object' &&
    error !== null &&
    (error as { name?: unknown }).name === 'AbortError'
  )
}

interface RawHttpResponse {
  status: number
  headers: Headers
  body: string
}

interface RequestConfig {
  fetchImpl: typeof fetch
  timeoutMs: number
  maxBytes: number
}

async function readBodyWithLimit(response: Response, maxBytes: number): Promise<string> {
  const body = response.body
  if (body && typeof body.getReader === 'function') {
    const reader = body.getReader()
    const chunks: Uint8Array[] = []
    let total = 0
    let exceeded = false
    try {
      for (;;) {
        const { done, value } = await reader.read()
        if (done) break
        if (!value) continue
        total += value.byteLength
        if (total > maxBytes) {
          exceeded = true
          break
        }
        chunks.push(value)
      }
    } finally {
      if (exceeded) await reader.cancel().catch(() => undefined)
    }
    if (exceeded) {
      throw new ServerSyncError('response_too_large', SERVER_SYNC_MESSAGES.responseTooLarge)
    }
    const combined = new Uint8Array(total)
    let offset = 0
    for (const chunk of chunks) {
      combined.set(chunk, offset)
      offset += chunk.byteLength
    }
    return new TextDecoder().decode(combined)
  }
  const text = await response.text()
  if (new TextEncoder().encode(text).byteLength > maxBytes) {
    throw new ServerSyncError('response_too_large', SERVER_SYNC_MESSAGES.responseTooLarge)
  }
  return text
}

async function performRequest(
  url: string,
  init: RequestInit,
  config: RequestConfig,
): Promise<RawHttpResponse> {
  const controller = new AbortController()
  let timedOut = false
  let timer: ReturnType<typeof setTimeout> | undefined
  const timeoutFailure = new Promise<never>((_, reject) => {
    timer = setTimeout(() => {
      timedOut = true
      controller.abort()
      reject(new ServerSyncError('timeout', SERVER_SYNC_MESSAGES.timeout))
    }, config.timeoutMs)
  })
  try {
    let response: Response
    try {
      response = await Promise.race([
        config.fetchImpl(url, { ...init, signal: controller.signal }),
        timeoutFailure,
      ])
    } catch (error) {
      if (error instanceof ServerSyncError) throw error
      if (timedOut || isAbortError(error)) {
        throw new ServerSyncError('timeout', SERVER_SYNC_MESSAGES.timeout)
      }
      throw new ServerSyncError('unreachable', SERVER_SYNC_MESSAGES.unreachable)
    }
    let body: string
    try {
      body = await Promise.race([
        readBodyWithLimit(response, config.maxBytes),
        timeoutFailure,
      ])
    } catch (error) {
      if (error instanceof ServerSyncError) throw error
      if (timedOut || isAbortError(error)) {
        throw new ServerSyncError('timeout', SERVER_SYNC_MESSAGES.timeout)
      }
      throw new ServerSyncError('unreachable', SERVER_SYNC_MESSAGES.unreachable)
    }
    return { status: response.status, headers: response.headers ?? new Headers(), body }
  } finally {
    if (timer !== undefined) clearTimeout(timer)
  }
}

function errorCodeFromBody(body: string): string | null {
  try {
    const parsed = JSON.parse(body) as { error?: { code?: unknown } }
    return typeof parsed?.error?.code === 'string' ? parsed.error.code : null
  } catch {
    return null
  }
}

function retryAfterFromHeader(value: string | null): number | null {
  if (!value) return null
  const trimmed = value.trim()
  if (!/^\d+$/.test(trimmed)) return null
  const seconds = Number(trimmed)
  return Number.isFinite(seconds) && seconds > 0 ? seconds : null
}

function jsonHeaders(extra: Record<string, string> = {}): Record<string, string> {
  return { Accept: 'application/json', ...extra }
}

async function checkHealth(
  address: ServerSyncAddress,
  fetchImpl: typeof fetch,
  timeouts: ServerSyncTimeouts,
): Promise<void> {
  let response: RawHttpResponse
  try {
    response = await performRequest(
      `${address.canonicalString}/healthz`,
      {
        method: 'GET',
        headers: jsonHeaders(),
        cache: 'no-store',
        redirect: 'error',
      },
      { fetchImpl, timeoutMs: timeouts.healthMs, maxBytes: HEALTH_MAX_BYTES },
    )
  } catch (error) {
    if (error instanceof ServerSyncError && error.code === 'response_too_large') {
      throw new ServerSyncError('unreachable', SERVER_SYNC_MESSAGES.unreachable)
    }
    throw error
  }
  if (response.status < 200 || response.status >= 300) {
    throw new ServerSyncError('unreachable', SERVER_SYNC_MESSAGES.unreachable)
  }
}

async function signIn(
  address: ServerSyncAddress,
  password: string,
  fetchImpl: typeof fetch,
  timeouts: ServerSyncTimeouts,
): Promise<void> {
  let response: RawHttpResponse
  try {
    response = await performRequest(
      `${address.canonicalString}/api/auth/login`,
      {
        method: 'POST',
        headers: jsonHeaders({ 'Content-Type': 'application/json' }),
        body: JSON.stringify({ password }),
        credentials: 'include',
        cache: 'no-store',
        redirect: 'error',
      },
      { fetchImpl, timeoutMs: timeouts.loginMs, maxBytes: LOGIN_MAX_BYTES },
    )
  } catch (error) {
    if (error instanceof ServerSyncError && error.code === 'response_too_large') {
      throw new ServerSyncError('invalid_response', SERVER_SYNC_MESSAGES.invalidResponse)
    }
    throw error
  }

  if (response.status >= 200 && response.status < 300) return
  if (response.status === 401) {
    throw new ServerSyncError('invalid_password', SERVER_SYNC_MESSAGES.invalidPassword)
  }
  if (response.status === 409) {
    if (errorCodeFromBody(response.body) === 'setup_required') {
      throw new ServerSyncError('setup_required', SERVER_SYNC_MESSAGES.setupRequired)
    }
    throw new ServerSyncError('server_error', serverSyncServerErrorMessage(409))
  }
  if (response.status === 429) {
    const retryAfterSeconds = retryAfterFromHeader(response.headers.get('retry-after'))
    throw new ServerSyncError(
      'locked',
      lockedServerSyncMessage(retryAfterSeconds),
      retryAfterSeconds,
    )
  }
  if (response.status === 404) {
    throw new ServerSyncError('unsupported_server', SERVER_SYNC_MESSAGES.unsupportedServer)
  }
  throw new ServerSyncError('server_error', serverSyncServerErrorMessage(response.status))
}

async function downloadBackup(
  address: ServerSyncAddress,
  fetchImpl: typeof fetch,
  timeouts: ServerSyncTimeouts,
  exportMaxBytes: number,
): Promise<ParsedBackup> {
  const response = await performRequest(
    `${address.canonicalString}/api/v1/backup/export?mode=full`,
    {
      method: 'GET',
      headers: jsonHeaders(),
      credentials: 'include',
      cache: 'no-store',
      redirect: 'error',
    },
    { fetchImpl, timeoutMs: timeouts.exportMs, maxBytes: exportMaxBytes },
  )

  if (response.status === 401 || response.status === 403) {
    throw new ServerSyncError('session_expired', SERVER_SYNC_MESSAGES.sessionExpired)
  }
  if (response.status === 404) {
    throw new ServerSyncError('unsupported_server', SERVER_SYNC_MESSAGES.unsupportedServer)
  }
  if (response.status < 200 || response.status >= 300) {
    throw new ServerSyncError('server_error', serverSyncServerErrorMessage(response.status))
  }

  try {
    return parseBackup(response.body)
  } catch (error) {
    if (error instanceof BackupError && error.code === 'unsupported_schema') {
      throw new ServerSyncError('unsupported_server', SERVER_SYNC_MESSAGES.unsupportedServer)
    }
    throw new ServerSyncError('invalid_response', SERVER_SYNC_MESSAGES.invalidResponse)
  }
}

async function signOut(
  address: ServerSyncAddress,
  fetchImpl: typeof fetch,
  timeouts: ServerSyncTimeouts,
): Promise<void> {
  try {
    await performRequest(
      `${address.canonicalString}/api/auth/logout`,
      {
        method: 'POST',
        headers: jsonHeaders(),
        credentials: 'include',
        cache: 'no-store',
        redirect: 'error',
      },
      { fetchImpl, timeoutMs: timeouts.logoutMs, maxBytes: LOGOUT_MAX_BYTES },
    )
  } catch {
    // Logout is best-effort cleanup; failures never affect the sync result.
  }
}

/**
 * Runs the full server-sync network flow: parse address → verify host
 * permission → healthz → login → export → logout (always after a successful
 * login). The browser cookie jar carries `mytoken_session` via
 * `credentials: 'include'`; no cookie, password or export body is persisted
 * or logged here.
 */
export async function fetchServerSyncBackup(
  options: FetchServerSyncBackupOptions,
): Promise<ServerSyncFetchResult> {
  const address = parseServerSyncAddress(options.baseUrl)
  const pattern = originPatternFor(address.canonicalString)
  if (!pattern) {
    throw new ServerSyncError('invalid_address', SERVER_SYNC_MESSAGES.invalidAddress)
  }
  const checkPermission = options.hasHostPermission ?? chromeHasHostPermission
  if (!(await checkPermission(pattern))) {
    throw new ServerSyncError('host_permission', SERVER_SYNC_MESSAGES.hostPermission)
  }

  const fetchImpl: typeof fetch =
    options.fetchImpl ?? ((input, init) => globalThis.fetch(input, init))
  const timeouts: ServerSyncTimeouts = { ...DEFAULT_TIMEOUTS, ...(options.timeouts ?? {}) }
  const exportMaxBytes = options.exportMaxBytes ?? DEFAULT_EXPORT_MAX_BYTES

  await checkHealth(address, fetchImpl, timeouts)
  await signIn(address, options.password, fetchImpl, timeouts)
  try {
    const parsed = await downloadBackup(address, fetchImpl, timeouts, exportMaxBytes)
    return { parsed, address }
  } finally {
    await signOut(address, fetchImpl, timeouts)
  }
}

// ---------------------------------------------------------------------------
// Background service: preview & apply against the local config store
// ---------------------------------------------------------------------------

export interface ServerSyncServiceDeps {
  fetchBackup?: (options: FetchServerSyncBackupOptions) => Promise<ServerSyncFetchResult>
  loadConfig?: () => Promise<StoredConfig>
  mutateConfig?: (
    mutator: (config: StoredConfig) => StoredConfig | Promise<StoredConfig>,
  ) => Promise<StoredConfig>
  vault?: ServerSyncVault
  loadSnapshots?: () => Promise<Record<string, AccountSnapshot>>
  saveSnapshots?: (snapshots: Record<string, AccountSnapshot>) => Promise<void>
  afterApply?: (config: StoredConfig) => Promise<void> | void
}

export interface ServerSyncService {
  preview(input: { baseUrl: string; password: string }): Promise<ServerSyncPreviewResult>
  apply(input: {
    baseUrl: string
    password: string
    mode: ServerSyncMode
  }): Promise<ServerSyncApplyResult>
}

function localSecretReaderFor(config: StoredConfig, vault: ServerSyncVault) {
  return async (credentialId: string): Promise<string | null> => {
    const envelope = config.secrets[credentialId]
    if (!envelope) return null
    try {
      const value = await vault.decrypt(envelope)
      return typeof value === 'string' ? value : null
    } catch {
      return null
    }
  }
}

export function createServerSyncService(deps: ServerSyncServiceDeps = {}): ServerSyncService {
  const fetchBackup = deps.fetchBackup ?? fetchServerSyncBackup
  const readConfig = deps.loadConfig ?? loadConfig
  const mutate = deps.mutateConfig ?? mutateConfig
  const vault = deps.vault ?? secretVault
  const readSnapshots = deps.loadSnapshots ?? loadSnapshots
  const writeSnapshots = deps.saveSnapshots ?? saveSnapshots

  return {
    async preview({ baseUrl, password }) {
      const { parsed, address } = await fetchBackup({ baseUrl, password })
      const config = await readConfig()
      const readLocalSecret = localSecretReaderFor(config, vault)
      const mergePlan = await makeServerSyncPlan({
        local: config.credentials,
        displayOrder: config.displayOrder,
        serverCredentials: parsed.credentials,
        mode: 'merge',
        readLocalSecret,
      })
      const overwritePlan = await makeServerSyncPlan({
        local: config.credentials,
        displayOrder: config.displayOrder,
        serverCredentials: parsed.credentials,
        mode: 'overwrite',
        readLocalSecret,
      })
      return {
        address: address.canonicalString,
        defaultMode: 'merge',
        merge: toServerSyncPreviewPlan(mergePlan),
        overwrite: toServerSyncPreviewPlan(overwritePlan),
        warnings: [...parsed.warnings],
      }
    },

    async apply({ baseUrl, password, mode }) {
      if (mode !== 'merge' && mode !== 'overwrite') {
        throw new ServerSyncError('invalid_mode', SERVER_SYNC_MESSAGES.invalidMode)
      }
      const { parsed, address } = await fetchBackup({ baseUrl, password })
      const holder: { result?: ServerSyncApplyResult; removedIds: string[] } = {
        removedIds: [],
      }

      const nextConfig = await mutate(async (current) => {
        const readLocalSecret = localSecretReaderFor(current, vault)
        const plan = await makeServerSyncPlan({
          local: current.credentials,
          displayOrder: current.displayOrder,
          serverCredentials: parsed.credentials,
          mode,
          readLocalSecret,
        })
        const materialized = materializeServerSyncPlan(plan)

        let secrets: Record<string, SecretEnvelope>
        if (mode === 'overwrite') {
          // Credential secrets are rebuilt from the server; the Docker companion
          // token is not a credential and must survive an overwrite.
          secrets = {}
          const dockerToken = current.secrets[DOCKER_SECRET_ID]
          if (dockerToken) secrets[DOCKER_SECRET_ID] = dockerToken
        } else {
          secrets = { ...current.secrets }
        }
        for (const [id, plaintext] of Object.entries(materialized.secretsToEncrypt)) {
          secrets[id] = await vault.encrypt(plaintext)
        }
        for (const id of materialized.removedCredentialIds) {
          delete secrets[id]
        }

        const settings: ExtensionSettings =
          current.settings.mode === 'unconfigured'
            ? { ...current.settings, mode: 'standalone' }
            : current.settings
        const counts = plan.counts
        const resultBase = {
          mode,
          added: counts.added,
          updated: counts.updated,
          skipped: counts.skippedConflict + counts.skippedDuplicate,
          skippedConflict: counts.skippedConflict,
          skippedDuplicate: counts.skippedDuplicate,
          removed: counts.removed,
          resultingTotal: counts.resultingTotal,
          dockerMode: settings.mode === 'docker',
          address: address.canonicalString,
        }
        holder.result = {
          ...resultBase,
          summary: serverSyncApplySummary(resultBase),
        }
        holder.removedIds = materialized.removedCredentialIds

        return {
          ...current,
          credentials: materialized.credentials,
          displayOrder: materialized.displayOrder,
          secrets,
          settings,
        }
      })

      if (holder.removedIds.length > 0) {
        try {
          const snapshots = await readSnapshots()
          let changed = false
          for (const id of holder.removedIds) {
            if (Object.prototype.hasOwnProperty.call(snapshots, id)) {
              delete snapshots[id]
              changed = true
            }
          }
          if (changed) await writeSnapshots(snapshots)
        } catch {
          // Snapshot cleanup is best-effort and must not fail an applied sync.
        }
      }
      try {
        await deps.afterApply?.(nextConfig)
      } catch {
        // Post-apply icon/alarm refresh is best-effort; the config is already saved.
      }
      if (!holder.result) throw new Error('服务器同步结果缺失')
      return holder.result
    },
  }
}

export function serverSyncErrorResponse(error: ServerSyncError): {
  ok: false
  error: string
  code: ServerSyncError['code']
  retryAfterSeconds?: number
} {
  const response: {
    ok: false
    error: string
    code: ServerSyncError['code']
    retryAfterSeconds?: number
  } = { ok: false, error: error.message, code: error.code }
  if (error.code === 'locked' && error.retryAfterSeconds && error.retryAfterSeconds > 0) {
    response.retryAfterSeconds = error.retryAfterSeconds
  }
  return response
}
