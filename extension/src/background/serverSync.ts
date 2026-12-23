import {
  BackupError,
  internalUUID,
  isUUID,
  parseBackup,
  type ParsedBackup,
} from '../domain/backup'
import { originPatternFor } from '../domain/metadata'
import {
  SERVER_SYNC_MESSAGES,
  ServerSyncError,
  buildServerSyncPushDocument,
  buildServerSyncPushPreviewResult,
  lockedServerSyncMessage,
  makeServerSyncPlan,
  makeServerSyncPushPlan,
  materializeServerSyncPlan,
  parseServerSyncAddress,
  serverSyncApplySummary,
  serverSyncLoginBody,
  serverSyncPushApplySummary,
  serverSyncServerErrorMessage,
  toServerSyncPreviewPlan,
  type LocalSecretReader,
  type ServerImportConflictPreview,
  type ServerImportCredentialPreview,
  type ServerImportPreviewResponse,
  type ServerSyncAddress,
  type ServerSyncApplyResult,
  type ServerSyncMode,
  type ServerSyncPreviewResult,
  type ServerSyncPushApplyResult,
  type ServerSyncPushDocumentResult,
  type ServerSyncPushPreviewResult,
} from '../domain/serverSync'
import {
  isCredentialKind,
  isProviderID,
  type AccountSnapshot,
  type Credential,
  type ExtensionSettings,
  type SecretEnvelope,
  type StoredConfig,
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
  importMs: number
  logoutMs: number
}

export const DEFAULT_EXPORT_MAX_BYTES = 10 * 1024 * 1024
export const DEFAULT_IMPORT_MAX_BYTES = 10 * 1024 * 1024
const HEALTH_MAX_BYTES = 64 * 1024
const LOGIN_MAX_BYTES = 128 * 1024
const LOGOUT_MAX_BYTES = 64 * 1024
const DEFAULT_TIMEOUTS: ServerSyncTimeouts = {
  healthMs: 10_000,
  loginMs: 15_000,
  exportMs: 30_000,
  importMs: 60_000,
  logoutMs: 5_000,
}

export interface FetchServerSyncBackupOptions {
  baseUrl: string
  password: string
  /** Account name; omitted/blank preserves legacy single-admin login. */
  username?: string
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
  username: string | undefined,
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
        body: JSON.stringify(serverSyncLoginBody(password, username)),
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
  const errorCode = errorCodeFromBody(response.body)
  if (response.status === 400 && errorCode === 'username_required') {
    throw new ServerSyncError('username_required', SERVER_SYNC_MESSAGES.usernameRequired)
  }
  if (response.status === 401) {
    throw new ServerSyncError('invalid_password', SERVER_SYNC_MESSAGES.invalidPassword)
  }
  if (response.status === 403 && errorCode === 'account_disabled') {
    throw new ServerSyncError('account_disabled', SERVER_SYNC_MESSAGES.accountDisabled)
  }
  if (response.status === 409) {
    if (errorCode === 'setup_required') {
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
    const parsed = parseBackup(response.body)
    // The server export is always a full backup; an empty secret means the
    // server payload is malformed rather than a masked backup to skip.
    if (parsed.credentials.some((credential) => !credential.secret.trim())) {
      throw new BackupError('invalid_credential', '服务器导出包含空密钥')
    }
    return parsed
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
  await signIn(address, options.password, options.username, fetchImpl, timeouts)
  try {
    const parsed = await downloadBackup(address, fetchImpl, timeouts, exportMaxBytes)
    return { parsed, address }
  } finally {
    await signOut(address, fetchImpl, timeouts)
  }
}

// ---------------------------------------------------------------------------
// Push client: healthz → login → export → import(dryRun/apply) → logout
// ---------------------------------------------------------------------------

export interface ServerSyncPushOptions {
  baseUrl: string
  password: string
  /** Account name; omitted/blank preserves legacy single-admin login. */
  username?: string
  /** Local credentials snapshot; secrets are read through readLocalSecret. */
  local: Credential[]
  displayOrder?: string[]
  readLocalSecret: LocalSecretReader
  /** Injected for tests; defaults to global fetch. */
  fetchImpl?: typeof fetch
  /** Injected for tests; defaults to chrome.permissions.contains. */
  hasHostPermission?: (originPattern: string) => Promise<boolean>
  exportMaxBytes?: number
  importMaxBytes?: number
  timeouts?: Partial<ServerSyncTimeouts>
  now?: Date
}

export interface ServerSyncPushApplyOptions extends ServerSyncPushOptions {
  mode: ServerSyncMode
}

interface ServerSyncPushContext {
  address: ServerSyncAddress
  fetchImpl: typeof fetch
  timeouts: ServerSyncTimeouts
  importMaxBytes: number
  responseMaxBytes: number
  prepared: ServerSyncPushDocumentResult
}

function invalidSyncResponse(): never {
  throw new ServerSyncError('invalid_response', SERVER_SYNC_MESSAGES.invalidResponse)
}

function isPlainRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function rawSettingsFromExport(parsed: ParsedBackup): Record<string, unknown> {
  const raw = (parsed.backup as { settings?: unknown } | undefined)?.settings
  if (!isPlainRecord(raw)) invalidSyncResponse()
  return raw
}

function errorPayloadFromBody(body: string): { code: string | null; message: string | null } {
  try {
    const parsed = JSON.parse(body) as {
      error?: { code?: unknown; message?: unknown }
    }
    return {
      code: typeof parsed?.error?.code === 'string' ? parsed.error.code : null,
      message: typeof parsed?.error?.message === 'string' ? parsed.error.message : null,
    }
  } catch {
    return { code: null, message: null }
  }
}

function mapImportBadRequest(body: string): ServerSyncError {
  const { code, message } = errorPayloadFromBody(body)
  const lowered = (message ?? '').toLowerCase()
  if (code === 'unsupported_schema' || code === 'invalid_settings') {
    return new ServerSyncError('unsupported_server', SERVER_SYNC_MESSAGES.unsupportedServer)
  }
  if (code === 'backup_too_large') {
    return new ServerSyncError('backup_too_large', SERVER_SYNC_MESSAGES.backupTooLarge)
  }
  if (
    code === 'invalid_credential' &&
    (lowered.includes('unsupported providerid') ||
      lowered.includes('unsupported credentialkind'))
  ) {
    return new ServerSyncError('unsupported_server', SERVER_SYNC_MESSAGES.unsupportedServer)
  }
  return new ServerSyncError('push_rejected', SERVER_SYNC_MESSAGES.pushRejected)
}

function parseImportPreviewRow(raw: unknown): ServerImportCredentialPreview {
  if (!isPlainRecord(raw)) return invalidSyncResponse()
  const rawId = typeof raw.id === 'string' ? raw.id.trim() : ''
  if (!isUUID(rawId)) return invalidSyncResponse()
  if (typeof raw.name !== 'string') return invalidSyncResponse()
  const providerId = typeof raw.providerId === 'string' ? raw.providerId : ''
  if (!isProviderID(providerId)) return invalidSyncResponse()
  const credentialKind = typeof raw.credentialKind === 'string' ? raw.credentialKind : ''
  if (!isCredentialKind(credentialKind)) return invalidSyncResponse()
  if (typeof raw.keySuffix !== 'string') return invalidSyncResponse()
  const sortOrder =
    typeof raw.sortOrder === 'number' && Number.isFinite(raw.sortOrder) ? raw.sortOrder : 0
  return {
    id: internalUUID(rawId),
    name: raw.name,
    providerId,
    credentialKind,
    keySuffix: raw.keySuffix,
    sortOrder,
    enabled: Boolean(raw.enabled),
  }
}

function parseImportConflictRow(raw: unknown): ServerImportConflictPreview {
  const row = parseImportPreviewRow(raw)
  const record = raw as Record<string, unknown>
  if (typeof record.reason !== 'string') return invalidSyncResponse()
  return { ...row, reason: record.reason }
}

function parseImportRows<T>(raw: unknown, parse: (entry: unknown) => T): T[] {
  if (raw === undefined) return []
  if (!Array.isArray(raw)) return invalidSyncResponse()
  return raw.map(parse)
}

function parseImportWarnings(raw: unknown): string[] {
  if (raw === undefined) return []
  if (!Array.isArray(raw) || raw.some((entry) => typeof entry !== 'string')) {
    return invalidSyncResponse()
  }
  return raw as string[]
}

function parseImportPreviewResponse(body: string): ServerImportPreviewResponse {
  let parsed: unknown
  try {
    parsed = JSON.parse(body)
  } catch {
    return invalidSyncResponse()
  }
  if (!isPlainRecord(parsed)) return invalidSyncResponse()
  if (typeof parsed.dryRun !== 'boolean') return invalidSyncResponse()
  if (typeof parsed.mode !== 'string') return invalidSyncResponse()
  return {
    dryRun: parsed.dryRun,
    mode: parsed.mode,
    added: parseImportRows(parsed.added, parseImportPreviewRow),
    updated: parseImportRows(parsed.updated, parseImportPreviewRow),
    conflicts: parseImportRows(parsed.conflicts, parseImportConflictRow),
    warnings: parseImportWarnings(parsed.warnings),
  }
}

function emptyImportPreviewResponse(mode: ServerSyncMode): ServerImportPreviewResponse {
  return { dryRun: true, mode, added: [], updated: [], conflicts: [], warnings: [] }
}

function stringifyPushDocument(
  document: ServerSyncPushDocumentResult['document'],
  maxBytes: number,
): string {
  const body = JSON.stringify(document)
  if (new TextEncoder().encode(body).byteLength > maxBytes) {
    throw new ServerSyncError('backup_too_large', SERVER_SYNC_MESSAGES.backupTooLarge)
  }
  return body
}

async function postImport(
  address: ServerSyncAddress,
  body: string,
  dryRun: boolean,
  mode: ServerSyncMode,
  fetchImpl: typeof fetch,
  timeouts: ServerSyncTimeouts,
  maxResponseBytes: number,
): Promise<ServerImportPreviewResponse> {
  const response = await performRequest(
    `${address.canonicalString}/api/v1/backup/import?dryRun=${dryRun ? 'true' : 'false'}&mode=${mode}`,
    {
      method: 'POST',
      headers: jsonHeaders({ 'Content-Type': 'application/json' }),
      body,
      credentials: 'include',
      cache: 'no-store',
      redirect: 'error',
    },
    { fetchImpl, timeoutMs: timeouts.importMs, maxBytes: maxResponseBytes },
  )

  if (response.status === 401 || response.status === 403) {
    throw new ServerSyncError('session_expired', SERVER_SYNC_MESSAGES.sessionExpired)
  }
  if (response.status === 404) {
    throw new ServerSyncError('unsupported_server', SERVER_SYNC_MESSAGES.unsupportedServer)
  }
  if (response.status === 413) {
    throw new ServerSyncError('backup_too_large', SERVER_SYNC_MESSAGES.backupTooLarge)
  }
  if (response.status === 400) {
    throw mapImportBadRequest(response.body)
  }
  if (response.status < 200 || response.status >= 300) {
    throw new ServerSyncError('server_error', serverSyncServerErrorMessage(response.status))
  }

  const preview = parseImportPreviewResponse(response.body)
  if (preview.dryRun !== dryRun || preview.mode !== mode) invalidSyncResponse()
  return preview
}

async function withServerSyncPushSession<T>(
  options: ServerSyncPushOptions,
  run: (context: ServerSyncPushContext) => Promise<T>,
): Promise<T> {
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
  const importMaxBytes = options.importMaxBytes ?? DEFAULT_IMPORT_MAX_BYTES

  await checkHealth(address, fetchImpl, timeouts)
  await signIn(address, options.password, options.username, fetchImpl, timeouts)
  try {
    const exported = await downloadBackup(address, fetchImpl, timeouts, exportMaxBytes)
    const prepared = await buildServerSyncPushDocument({
      local: options.local,
      displayOrder: options.displayOrder,
      serverSettings: rawSettingsFromExport(exported),
      serverCredentials: exported.credentials,
      readLocalSecret: options.readLocalSecret,
      now: options.now,
    })
    return await run({
      address,
      fetchImpl,
      timeouts,
      importMaxBytes,
      responseMaxBytes: exportMaxBytes,
      prepared,
    })
  } finally {
    await signOut(address, fetchImpl, timeouts)
  }
}

/**
 * Pushes local credentials to the server: login → export (raw settings +
 * duplicate precheck) → dryRun import → preview → logout. When every local
 * credential is skipped (duplicate or unreadable), the import endpoint is not
 * called because the server rejects empty credential documents.
 */
export async function previewServerSyncPush(
  options: ServerSyncPushOptions,
): Promise<ServerSyncPushPreviewResult> {
  return withServerSyncPushSession(options, async (context) => {
    const { address, prepared } = context
    let serverPreview: ServerImportPreviewResponse
    if (prepared.uploadCredentialIds.length > 0) {
      const body = stringifyPushDocument(prepared.document, context.importMaxBytes)
      serverPreview = await postImport(
        address,
        body,
        true,
        'merge',
        context.fetchImpl,
        context.timeouts,
        context.responseMaxBytes,
      )
    } else {
      serverPreview = emptyImportPreviewResponse('merge')
    }
    return buildServerSyncPushPreviewResult({
      address: address.canonicalString,
      serverCredentials: prepared.serverCredentials,
      uploadCredentialIds: prepared.uploadCredentialIds,
      serverPreview,
      duplicates: prepared.duplicates,
      unavailable: prepared.unavailable,
      warnings: serverPreview.warnings,
    })
  })
}

/**
 * Applies a push with the same document rebuilt against a fresh export:
 * login → export → import(dryRun=false, mode) → result → logout.
 */
export async function applyServerSyncPush(
  options: ServerSyncPushApplyOptions,
): Promise<ServerSyncPushApplyResult> {
  const { mode } = options
  if (mode !== 'merge' && mode !== 'overwrite') {
    throw new ServerSyncError('invalid_mode', SERVER_SYNC_MESSAGES.invalidMode)
  }
  return withServerSyncPushSession(options, async (context) => {
    const { address, prepared } = context
    if (prepared.uploadCredentialIds.length === 0) {
      throw new ServerSyncError('push_rejected', SERVER_SYNC_MESSAGES.noPushableCredentials)
    }
    const body = stringifyPushDocument(prepared.document, context.importMaxBytes)
    const applied = await postImport(
      address,
      body,
      false,
      mode,
      context.fetchImpl,
      context.timeouts,
      context.responseMaxBytes,
    )
    const plan = makeServerSyncPushPlan({
      mode,
      serverCredentials: prepared.serverCredentials,
      uploadCredentialIds: prepared.uploadCredentialIds,
      serverPreview: applied,
      duplicates: prepared.duplicates,
      unavailable: prepared.unavailable,
    })
    const counts = plan.counts
    const resultBase = {
      mode,
      added: counts.added,
      updated: counts.updated,
      skipped: counts.skippedConflict + counts.skippedDuplicate + counts.skippedUnavailable,
      skippedConflict: counts.skippedConflict,
      skippedDuplicate: counts.skippedDuplicate,
      skippedUnavailable: counts.skippedUnavailable,
      removed: counts.removed,
      resultingServerTotal: counts.resultingServerTotal,
      warnings: applied.warnings,
      address: address.canonicalString,
    }
    return { ...resultBase, summary: serverSyncPushApplySummary(resultBase) }
  })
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
  pushPreview?: (options: ServerSyncPushOptions) => Promise<ServerSyncPushPreviewResult>
  pushApply?: (options: ServerSyncPushApplyOptions) => Promise<ServerSyncPushApplyResult>
}

export interface ServerSyncService {
  preview(input: {
    baseUrl: string
    password: string
    username?: string
  }): Promise<ServerSyncPreviewResult>
  apply(input: {
    baseUrl: string
    password: string
    username?: string
    mode: ServerSyncMode
  }): Promise<ServerSyncApplyResult>
  pushPreview(input: {
    baseUrl: string
    password: string
    username?: string
  }): Promise<ServerSyncPushPreviewResult>
  pushApply(input: {
    baseUrl: string
    password: string
    username?: string
    mode: ServerSyncMode
  }): Promise<ServerSyncPushApplyResult>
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
  const pushPreviewTransport = deps.pushPreview ?? previewServerSyncPush
  const pushApplyTransport = deps.pushApply ?? applyServerSyncPush

  return {
    async preview({ baseUrl, username, password }) {
      const { parsed, address } = await fetchBackup({ baseUrl, username, password })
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

    async apply({ baseUrl, username, password, mode }) {
      if (mode !== 'merge' && mode !== 'overwrite') {
        throw new ServerSyncError('invalid_mode', SERVER_SYNC_MESSAGES.invalidMode)
      }
      const { parsed, address } = await fetchBackup({ baseUrl, username, password })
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

    async pushPreview({ baseUrl, username, password }) {
      const config = await readConfig()
      return pushPreviewTransport({
        baseUrl,
        username,
        password,
        local: config.credentials,
        displayOrder: config.displayOrder,
        readLocalSecret: localSecretReaderFor(config, vault),
      })
    },

    async pushApply({ baseUrl, username, password, mode }) {
      if (mode !== 'merge' && mode !== 'overwrite') {
        throw new ServerSyncError('invalid_mode', SERVER_SYNC_MESSAGES.invalidMode)
      }
      const config = await readConfig()
      return pushApplyTransport({
        baseUrl,
        username,
        password,
        mode,
        local: config.credentials,
        displayOrder: config.displayOrder,
        readLocalSecret: localSecretReaderFor(config, vault),
      })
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
