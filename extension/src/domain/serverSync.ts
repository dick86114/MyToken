import {
  BACKUP_SCHEMA_VERSION,
  canonicalUUID,
  internalUUID,
  type BackupCredential,
  type BackupSettings,
  type ConfigurationBackupV1,
  type ParsedBackupCredential,
} from './backup'
import { PROVIDERS } from './capabilities'
import { orderedCredentials } from './health'
import { filterMetadata, keySuffix } from './metadata'
import type { Credential, ProviderID } from './types'

/**
 * Credential-only server sync (MyToken Docker server → local extension).
 *
 * Everything in this module is pure: it never touches chrome storage, the
 * network or the secret vault. The background service worker pairs it with
 * the network client and encrypts the planned secrets inside `mutateConfig`.
 */

export type ServerSyncErrorCode =
  | 'invalid_address'
  | 'invalid_mode'
  | 'host_permission'
  | 'unreachable'
  | 'timeout'
  | 'invalid_password'
  | 'username_required'
  | 'account_disabled'
  | 'locked'
  | 'setup_required'
  | 'session_expired'
  | 'unsupported_server'
  | 'invalid_response'
  | 'server_error'
  | 'response_too_large'
  | 'backup_too_large'
  | 'push_rejected'

export const SERVER_SYNC_MESSAGES = {
  invalidAddress: '服务端地址无效，请输入以 http:// 或 https:// 开头的地址',
  invalidMode: '同步模式无效，请重新选择',
  hostPermission: '未授予访问该服务端的权限，请重新连接并在浏览器提示中允许访问',
  unreachable: '无法连接服务端，请检查地址、端口和网络连接',
  timeout: '连接服务端超时，请检查网络后重试',
  invalidPassword: '管理员密码错误，请重新输入',
  usernameRequired: '服务端已启用多账号，请填写用户名',
  accountDisabled: '账号已被禁用，请联系实例管理员',
  setupRequired: '服务端尚未初始化管理员密码，请先打开服务端网页完成初始化',
  sessionExpired: '登录会话已失效或没有权限，请重新连接',
  unsupportedServer: '服务端版本不支持凭证同步，请先升级 MyToken Docker 服务端',
  invalidResponse: '服务端返回的数据无效，请确认地址指向 MyToken 服务端并已升级到最新版本',
  responseTooLarge: '服务端返回的数据超过大小限制，已中止同步',
  backupTooLarge: '推送的凭证数据超过服务端 10 MB 大小限制，请减少凭证数量后重试',
  pushRejected:
    '服务端拒绝了推送的凭证数据；若凭证配置有效仍被拒绝，可能是服务端版本不支持该供应商或新字段，请先升级 MyToken Docker 服务端',
  noPushableCredentials: '本机没有可推送的凭证，请先添加凭证后再试',
} as const

export function lockedServerSyncMessage(retryAfterSeconds: number | null): string {
  if (retryAfterSeconds && retryAfterSeconds > 0) {
    const duration =
      retryAfterSeconds >= 60
        ? `约 ${Math.ceil(retryAfterSeconds / 60)} 分钟`
        : `约 ${retryAfterSeconds} 秒`
    return `登录尝试过多，已暂时锁定，请在${duration}后重试`
  }
  return '登录尝试过多，已暂时锁定，请稍后重试'
}

export function serverSyncServerErrorMessage(statusCode: number): string {
  return `服务端返回错误（HTTP ${statusCode}），请稍后重试`
}

/** User-readable sync error; messages never contain password, secrets or response bodies. */
export class ServerSyncError extends Error {
  readonly code: ServerSyncErrorCode
  readonly retryAfterSeconds: number | null

  constructor(
    code: ServerSyncErrorCode,
    message: string,
    retryAfterSeconds: number | null = null,
  ) {
    super(message)
    this.name = 'ServerSyncError'
    this.code = code
    this.retryAfterSeconds = retryAfterSeconds
  }
}

export interface ServerSyncAddress {
  /** Canonical base URL without trailing `/`; scheme/host lowercased, default port dropped. */
  canonicalString: string
  origin: string
  isPlainHTTP: boolean
}

/**
 * Normalizes a user-supplied server address: only http/https, no query,
 * fragment or userinfo, no embedded whitespace, trailing `/` removed.
 */
export function parseServerSyncAddress(raw: string): ServerSyncAddress {
  const trimmed = raw.trim()
  const invalid = (): never => {
    throw new ServerSyncError('invalid_address', SERVER_SYNC_MESSAGES.invalidAddress)
  }
  if (!trimmed || /\s/.test(trimmed)) invalid()
  if (trimmed.includes('?') || trimmed.includes('#')) invalid()
  let parsed: URL
  try {
    parsed = new URL(trimmed)
  } catch {
    return invalid()
  }
  const protocol = parsed.protocol.toLowerCase()
  if (protocol !== 'http:' && protocol !== 'https:') invalid()
  const authorityStart = trimmed.indexOf('://')
  if (authorityStart < 0) invalid()
  const authorityTail = trimmed.slice(authorityStart + 3)
  const slashIndex = authorityTail.indexOf('/')
  const authority = slashIndex < 0 ? authorityTail : authorityTail.slice(0, slashIndex)
  if (!authority || authority.includes('@')) invalid()
  if (parsed.username || parsed.password) invalid()
  if (!parsed.hostname) invalid()
  if (parsed.port && Number(parsed.port) < 1) invalid()
  let path = parsed.pathname
  while (path.endsWith('/')) path = path.slice(0, -1)
  const origin = `${protocol}//${parsed.host}`
  const canonicalString = path ? `${origin}${path}` : origin
  return { canonicalString, origin, isPlainHTTP: protocol === 'http:' }
}

/** Trims a user-entered account name; an empty value preserves legacy single-admin login. */
export function normalizeServerSyncUsername(raw: string | null | undefined): string {
  return typeof raw === 'string' ? raw.trim() : ''
}

/**
 * Builds the `/api/auth/login` payload. The username is omitted when blank so
 * the existing single-user server mapping stays backward compatible.
 */
export function serverSyncLoginBody(
  password: string,
  username?: string,
): { password: string; username?: string } {
  const normalized = normalizeServerSyncUsername(username)
  return normalized ? { username: normalized, password } : { password }
}

/**
 * Storage key binding remembered credentials to canonical address + account.
 * Usernames are matched case-insensitively because the server treats them so.
 * Returns null for an invalid address.
 */
export function serverSyncAccountKey(address: string, username?: string): string | null {
  let canonical: string
  try {
    canonical = parseServerSyncAddress(address).canonicalString
  } catch {
    return null
  }
  const normalized = normalizeServerSyncUsername(username).toLowerCase()
  return `${canonical}\n${normalized}`
}

export type ServerSyncMode = 'merge' | 'overwrite'

export type ServerSyncAction =
  | { kind: 'add' }
  | { kind: 'update' }
  | { kind: 'skipConflict'; localName: string; localProviderId: ProviderID }
  | { kind: 'skipDuplicate'; existingName: string }

export interface ServerSyncPlanItem {
  credential: ParsedBackupCredential
  action: ServerSyncAction
}

export interface ServerSyncCounts {
  added: number
  updated: number
  skippedConflict: number
  skippedDuplicate: number
  localOnly: number
  /** Local-only credentials deleted in overwrite mode; always 0 for merge. */
  removed: number
  resultingTotal: number
}

export interface ServerSyncPlan {
  mode: ServerSyncMode
  /** Local credentials ordered the same way the planner consumed them. */
  local: Credential[]
  items: ServerSyncPlanItem[]
  /** Local credentials whose IDs are absent from the server export, in local order. */
  localOnly: Credential[]
  /** Final display order of credential IDs after applying the plan. */
  finalOrder: string[]
  counts: ServerSyncCounts
}

export type LocalSecretReader = (
  credentialId: string,
) => string | null | undefined | Promise<string | null | undefined>

export interface ServerSyncPlanInput {
  local: Credential[]
  displayOrder?: string[]
  serverCredentials: ParsedBackupCredential[]
  mode: ServerSyncMode
  readLocalSecret?: LocalSecretReader
}

function stableOrderedServer(
  credentials: ParsedBackupCredential[],
): ParsedBackupCredential[] {
  return credentials
    .map((credential, index) => ({ credential, index }))
    .sort((left, right) => {
      if (left.credential.sortOrder !== right.credential.sortOrder) {
        return left.credential.sortOrder - right.credential.sortOrder
      }
      return left.index - right.index
    })
    .map((entry) => entry.credential)
}

function secretsMatch(localSecret: string | null | undefined, serverSecret: string): boolean {
  if (!localSecret || !serverSecret) return false
  return localSecret === serverSecret
}

/**
 * Computes a credential-only sync plan. Local ordering follows
 * `displayOrder` (then sortOrder); server rows follow server sortOrder.
 * Never reads or writes settings.
 */
export async function makeServerSyncPlan(input: ServerSyncPlanInput): Promise<ServerSyncPlan> {
  const local = orderedCredentials(input.local, input.displayOrder ?? [])
  const orderedServer = stableOrderedServer(input.serverCredentials)

  const localById = new Map<string, Credential>()
  for (const credential of local) {
    if (!localById.has(credential.id)) localById.set(credential.id, credential)
  }
  const serverIds = new Set(orderedServer.map((credential) => credential.id))
  const localOnly = local.filter((credential) => !serverIds.has(credential.id))

  if (input.mode === 'overwrite') {
    const items: ServerSyncPlanItem[] = orderedServer.map((credential) => ({
      credential,
      action: localById.has(credential.id) ? { kind: 'update' } : { kind: 'add' },
    }))
    const added = items.filter((item) => item.action.kind === 'add').length
    const updated = items.filter((item) => item.action.kind === 'update').length
    const finalOrder = orderedServer.map((credential) => credential.id)
    return {
      mode: 'overwrite',
      local,
      items,
      localOnly,
      finalOrder,
      counts: {
        added,
        updated,
        skippedConflict: 0,
        skippedDuplicate: 0,
        localOnly: localOnly.length,
        removed: localOnly.length,
        resultingTotal: finalOrder.length,
      },
    }
  }

  const secretCache = new Map<string, string | null>()
  const readSecret = async (credentialId: string): Promise<string | null> => {
    if (secretCache.has(credentialId)) return secretCache.get(credentialId) ?? null
    let value: string | null = null
    if (input.readLocalSecret) {
      try {
        const raw = await input.readLocalSecret(credentialId)
        value = typeof raw === 'string' ? raw : null
      } catch {
        value = null
      }
    }
    secretCache.set(credentialId, value)
    return value
  }

  const items: ServerSyncPlanItem[] = []
  const addedIds: string[] = []
  let added = 0
  let updated = 0
  let skippedConflict = 0
  let skippedDuplicate = 0

  for (const credential of orderedServer) {
    let action: ServerSyncAction
    const existing = localById.get(credential.id)
    if (existing) {
      if (existing.providerId === credential.providerId) {
        action = { kind: 'update' }
        updated += 1
      } else {
        action = {
          kind: 'skipConflict',
          localName: existing.name,
          localProviderId: existing.providerId,
        }
        skippedConflict += 1
      }
    } else {
      let duplicate: Credential | null = null
      for (const candidate of local) {
        if (candidate.id === credential.id) continue
        if (candidate.providerId !== credential.providerId) continue
        const localSecret = await readSecret(candidate.id)
        if (secretsMatch(localSecret, credential.secret)) {
          duplicate = candidate
          break
        }
      }
      if (duplicate) {
        action = { kind: 'skipDuplicate', existingName: duplicate.name }
        skippedDuplicate += 1
      } else {
        action = { kind: 'add' }
        added += 1
        addedIds.push(credential.id)
      }
    }
    items.push({ credential, action })
  }

  const finalOrder = [...local.map((credential) => credential.id), ...addedIds]
  return {
    mode: 'merge',
    local,
    items,
    localOnly,
    finalOrder,
    counts: {
      added,
      updated,
      skippedConflict,
      skippedDuplicate,
      localOnly: localOnly.length,
      removed: 0,
      resultingTotal: finalOrder.length,
    },
  }
}

export type ServerSyncPreviewAction = 'add' | 'update' | 'skipConflict' | 'skipDuplicate'

export interface ServerSyncPreviewItem {
  id: string
  name: string
  providerId: ProviderID
  action: ServerSyncPreviewAction
  /** Empty for add/update; readable skip reason for skipped rows. Never contains secrets. */
  reason: string
  localName?: string
  localProviderId?: ProviderID
  existingName?: string
}

export interface ServerSyncLocalOnlyItem {
  id: string
  name: string
  providerId: ProviderID
}

export interface ServerSyncPreviewPlan {
  mode: ServerSyncMode
  items: ServerSyncPreviewItem[]
  localOnly: ServerSyncLocalOnlyItem[]
  counts: ServerSyncCounts
}

export interface ServerSyncPreviewResult {
  address: string
  defaultMode: 'merge'
  merge: ServerSyncPreviewPlan
  overwrite: ServerSyncPreviewPlan
  warnings: string[]
}

export interface ServerSyncApplyResult {
  mode: ServerSyncMode
  added: number
  updated: number
  skipped: number
  skippedConflict: number
  skippedDuplicate: number
  removed: number
  resultingTotal: number
  dockerMode: boolean
  address: string
  summary: string
}

export function serverSyncProviderDisplayName(providerId: ProviderID): string {
  return PROVIDERS[providerId]?.displayName ?? providerId
}

export function serverSyncSkipReason(action: ServerSyncAction): string {
  switch (action.kind) {
    case 'skipConflict':
      return `本地同 ID 凭证属于${serverSyncProviderDisplayName(action.localProviderId)}「${action.localName}」，不会覆盖`
    case 'skipDuplicate':
      return `本地已有同供应商同密钥的「${action.existingName}」`
    default:
      return ''
  }
}

/** Strips server secrets and internal credentials; safe to send to the options page. */
export function toServerSyncPreviewPlan(plan: ServerSyncPlan): ServerSyncPreviewPlan {
  return {
    mode: plan.mode,
    items: plan.items.map((item) => {
      const base: ServerSyncPreviewItem = {
        id: item.credential.id,
        name: item.credential.name,
        providerId: item.credential.providerId,
        action: item.action.kind,
        reason: serverSyncSkipReason(item.action),
      }
      if (item.action.kind === 'skipConflict') {
        base.localName = item.action.localName
        base.localProviderId = item.action.localProviderId
      } else if (item.action.kind === 'skipDuplicate') {
        base.existingName = item.action.existingName
      }
      return base
    }),
    localOnly: plan.localOnly.map((credential) => ({
      id: credential.id,
      name: credential.name,
      providerId: credential.providerId,
    })),
    counts: { ...plan.counts },
  }
}

function credentialFromServer(
  credential: ParsedBackupCredential,
  sortOrder: number,
): Credential {
  return {
    id: credential.id,
    name: credential.name,
    providerId: credential.providerId,
    credentialKind: credential.credentialKind,
    isEnabled: credential.isEnabled,
    sortOrder,
    metadata: { ...credential.metadata },
    keySuffix: keySuffix(credential.secret),
  }
}

export interface ServerSyncMaterialized {
  credentials: Credential[]
  displayOrder: string[]
  /** Local-only credential IDs deleted by overwrite mode. */
  removedCredentialIds: string[]
  /** Plaintext secrets for added/updated (overwrite: all server) credentials. */
  secretsToEncrypt: Record<string, string>
}

/** Builds the next credential list/order and plaintext secrets for a plan. */
export function materializeServerSyncPlan(plan: ServerSyncPlan): ServerSyncMaterialized {
  if (plan.mode === 'overwrite') {
    const credentials = plan.items.map((item, index) =>
      credentialFromServer(item.credential, index),
    )
    const secretsToEncrypt: Record<string, string> = {}
    for (const item of plan.items) {
      secretsToEncrypt[item.credential.id] = item.credential.secret
    }
    return {
      credentials,
      displayOrder: [...plan.finalOrder],
      removedCredentialIds: plan.localOnly.map((credential) => credential.id),
      secretsToEncrypt,
    }
  }

  const localById = new Map(plan.local.map((credential) => [credential.id, credential]))
  const serverWrites = new Map<string, ParsedBackupCredential>()
  for (const item of plan.items) {
    if (item.action.kind === 'add' || item.action.kind === 'update') {
      serverWrites.set(item.credential.id, item.credential)
    }
  }
  const credentials: Credential[] = []
  const secretsToEncrypt: Record<string, string> = {}
  for (const id of plan.finalOrder) {
    const serverCredential = serverWrites.get(id)
    if (serverCredential) {
      credentials.push(credentialFromServer(serverCredential, credentials.length))
      secretsToEncrypt[id] = serverCredential.secret
      continue
    }
    const localCredential = localById.get(id)
    if (!localCredential) continue
    credentials.push({
      ...localCredential,
      sortOrder: credentials.length,
      metadata: { ...localCredential.metadata },
    })
  }
  return {
    credentials,
    displayOrder: [...plan.finalOrder],
    removedCredentialIds: [],
    secretsToEncrypt,
  }
}

export function serverSyncApplySummary(
  result: Pick<ServerSyncApplyResult, 'added' | 'updated' | 'skipped' | 'removed'>,
): string {
  return `服务器同步完成：新增 ${result.added}，更新 ${result.updated}，跳过 ${result.skipped}，删除 ${result.removed}。`
}

// ---------------------------------------------------------------------------
// Credentials-only server push (local extension → MyToken Docker server)
// ---------------------------------------------------------------------------

export type ServerSyncPushAction =
  | 'add'
  | 'update'
  | 'skipConflict'
  | 'skipDuplicate'
  | 'skipUnavailable'

/** A local credential removed from the upload because the server already has the same secret. */
export interface ServerSyncPushDuplicate {
  localId: string
  name: string
  providerId: ProviderID
  keySuffix: string
  existingServerId: string
  existingServerName: string
}

/** A local credential skipped because its secret could not be decrypted locally. */
export interface ServerSyncPushUnavailable {
  localId: string
  name: string
  providerId: ProviderID
  keySuffix: string
}

/** Non-secret summary of a server credential or a local upload credential. */
export interface ServerSyncPushServerCredential {
  id: string
  name: string
  providerId: ProviderID
  keySuffix: string
}

/** Server `POST /api/v1/backup/import` preview row (never contains the secret). */
export interface ServerImportCredentialPreview {
  id: string
  name: string
  providerId: ProviderID
  credentialKind: string
  keySuffix: string
  sortOrder: number
  enabled: boolean
}

export interface ServerImportConflictPreview extends ServerImportCredentialPreview {
  reason: string
}

/** Parsed server dryRun/apply response, normalized to internal lowercase credential IDs. */
export interface ServerImportPreviewResponse {
  dryRun: boolean
  mode: string
  added: ServerImportCredentialPreview[]
  updated: ServerImportCredentialPreview[]
  conflicts: ServerImportConflictPreview[]
  warnings: string[]
}

export interface ServerSyncPushDocumentInput {
  local: Credential[]
  displayOrder?: string[]
  /** Raw `settings` object from the server export; embedded verbatim. */
  serverSettings: Record<string, unknown>
  serverCredentials: ParsedBackupCredential[]
  readLocalSecret?: LocalSecretReader
  now?: Date
}

export interface ServerSyncPushDocumentResult {
  /** Upload document with plaintext secrets — keep it inside the service worker. */
  document: ConfigurationBackupV1
  /** Local IDs (display order) that were built into the upload document. */
  uploadCredentialIds: string[]
  duplicates: ServerSyncPushDuplicate[]
  unavailable: ServerSyncPushUnavailable[]
  /** Every server credential from the fresh export, in server order. */
  serverCredentials: ServerSyncPushServerCredential[]
  /** Server credentials absent from the upload document, in server order. */
  serverOnly: ServerSyncPushServerCredential[]
}

function formatExportedAt(now?: Date): string {
  return (now ?? new Date()).toISOString().replace(/\.\d{3}Z$/, 'Z')
}

/**
 * Builds the credentials-only push document. Credentials follow local display
 * order, secrets are decrypted through the injected reader (undecryptable
 * entries are skipped and reported), metadata is filtered to the shared
 * whitelist, and `settings` is the server export's raw JSON verbatim.
 */
export async function buildServerSyncPushDocument(
  input: ServerSyncPushDocumentInput,
): Promise<ServerSyncPushDocumentResult> {
  const local = orderedCredentials(input.local, input.displayOrder ?? [])
  const serverOrdered = stableOrderedServer(input.serverCredentials)
  const serverCredentials: ServerSyncPushServerCredential[] = serverOrdered.map((credential) => ({
    id: credential.id,
    name: credential.name,
    providerId: credential.providerId,
    keySuffix: keySuffix(credential.secret),
  }))

  const uploadCredentialIds: string[] = []
  const uploadCredentials: BackupCredential[] = []
  const duplicates: ServerSyncPushDuplicate[] = []
  const unavailable: ServerSyncPushUnavailable[] = []

  for (const credential of local) {
    let secret: string | null = null
    if (input.readLocalSecret) {
      try {
        const value = await input.readLocalSecret(credential.id)
        if (typeof value === 'string' && value.trim()) secret = value
      } catch {
        secret = null
      }
    }
    if (!secret) {
      unavailable.push({
        localId: credential.id,
        name: credential.name,
        providerId: credential.providerId,
        keySuffix: credential.keySuffix,
      })
      continue
    }

    const duplicate = serverOrdered.find(
      (existing) =>
        existing.id !== credential.id &&
        existing.providerId === credential.providerId &&
        existing.secret === secret,
    )
    if (duplicate) {
      duplicates.push({
        localId: credential.id,
        name: credential.name,
        providerId: credential.providerId,
        keySuffix: credential.keySuffix,
        existingServerId: duplicate.id,
        existingServerName: duplicate.name,
      })
      continue
    }

    uploadCredentialIds.push(credential.id)
    uploadCredentials.push({
      id: canonicalUUID(credential.id),
      name: credential.name,
      secret,
      sortOrder: uploadCredentials.length,
      isEnabled: credential.isEnabled,
      providerID: credential.providerId,
      credentialKind: credential.credentialKind,
      metadata: filterMetadata(credential.metadata).kept,
    })
  }

  const uploadSet = new Set(uploadCredentialIds)
  return {
    document: {
      schemaVersion: BACKUP_SCHEMA_VERSION,
      exportedAt: formatExportedAt(input.now),
      settings: input.serverSettings as BackupSettings,
      credentials: uploadCredentials,
    },
    uploadCredentialIds,
    duplicates,
    unavailable,
    serverCredentials,
    serverOnly: serverCredentials.filter((credential) => !uploadSet.has(credential.id)),
  }
}

export interface ServerSyncPushItem {
  id: string
  name: string
  providerId: ProviderID
  keySuffix: string
  action: ServerSyncPushAction
  /** Empty for add/update; readable skip reason otherwise. Never contains secrets. */
  reason: string
}

export interface ServerSyncPushCounts {
  added: number
  updated: number
  skippedConflict: number
  skippedDuplicate: number
  skippedUnavailable: number
  serverOnly: number
  /** Server-only credentials deleted in overwrite mode; always 0 for merge. */
  removed: number
  /** Number of local credentials in the upload document (duplicates/unreadable excluded). */
  uploadTotal: number
  /** Server credential count after applying this mode. */
  resultingServerTotal: number
}

export interface ServerSyncPushPlan {
  mode: ServerSyncMode
  items: ServerSyncPushItem[]
  /** Server-only credentials: retained by merge, deleted by overwrite. */
  serverOnly: ServerSyncPushServerCredential[]
  counts: ServerSyncPushCounts
  canApply: boolean
}

export interface ServerSyncPushPreviewResult {
  address: string
  defaultMode: 'merge'
  merge: ServerSyncPushPlan
  overwrite: ServerSyncPushPlan
  warnings: string[]
}

export interface ServerSyncPushPlanInput {
  mode: ServerSyncMode
  serverCredentials: ServerSyncPushServerCredential[]
  uploadCredentialIds: string[]
  serverPreview: Pick<ServerImportPreviewResponse, 'added' | 'updated' | 'conflicts'>
  duplicates: ServerSyncPushDuplicate[]
  unavailable: ServerSyncPushUnavailable[]
}

function pushConflictReason(reason: string): string {
  const trimmed = reason.trim()
  if (!trimmed) return '服务端已有同 ID 但供应商不同的凭证，增量合并时跳过'
  return `服务端已有同 ID 但供应商不同的凭证（${trimmed}），增量合并时跳过`
}

/** Builds a secret-free push plan for one mode from the server dryRun response. */
export function makeServerSyncPushPlan(input: ServerSyncPushPlanInput): ServerSyncPushPlan {
  const uploadIds = new Set(input.uploadCredentialIds)
  const serverOnly = input.serverCredentials.filter((credential) => !uploadIds.has(credential.id))
  const items: ServerSyncPushItem[] = []

  for (const row of input.serverPreview.added) {
    items.push({
      id: internalUUID(row.id),
      name: row.name,
      providerId: row.providerId,
      keySuffix: row.keySuffix,
      action: 'add',
      reason: '',
    })
  }
  for (const row of input.serverPreview.updated) {
    items.push({
      id: internalUUID(row.id),
      name: row.name,
      providerId: row.providerId,
      keySuffix: row.keySuffix,
      action: 'update',
      reason: '',
    })
  }
  for (const row of input.serverPreview.conflicts) {
    items.push({
      id: internalUUID(row.id),
      name: row.name,
      providerId: row.providerId,
      keySuffix: row.keySuffix,
      action: 'skipConflict',
      reason: pushConflictReason(row.reason),
    })
  }
  for (const duplicate of input.duplicates) {
    items.push({
      id: duplicate.localId,
      name: duplicate.name,
      providerId: duplicate.providerId,
      keySuffix: duplicate.keySuffix,
      action: 'skipDuplicate',
      reason: `服务端已有同密钥凭证「${duplicate.existingServerName}」`,
    })
  }
  for (const entry of input.unavailable) {
    items.push({
      id: entry.localId,
      name: entry.name,
      providerId: entry.providerId,
      keySuffix: entry.keySuffix,
      action: 'skipUnavailable',
      reason: '无法读取本机凭证密钥，已跳过',
    })
  }

  const added = input.serverPreview.added.length
  const updated = input.serverPreview.updated.length
  const skippedConflict = input.serverPreview.conflicts.length
  const skippedDuplicate = input.duplicates.length
  const skippedUnavailable = input.unavailable.length
  const uploadTotal = input.uploadCredentialIds.length
  const removed = input.mode === 'overwrite' ? serverOnly.length : 0
  const resultingServerTotal =
    input.mode === 'merge' ? input.serverCredentials.length + added : uploadTotal

  return {
    mode: input.mode,
    items,
    serverOnly,
    counts: {
      added,
      updated,
      skippedConflict,
      skippedDuplicate,
      skippedUnavailable,
      serverOnly: serverOnly.length,
      removed,
      uploadTotal,
      resultingServerTotal,
    },
    canApply: uploadTotal > 0,
  }
}

export interface ServerSyncPushPreviewInput {
  address: string
  serverCredentials: ServerSyncPushServerCredential[]
  uploadCredentialIds: string[]
  serverPreview: ServerImportPreviewResponse
  duplicates: ServerSyncPushDuplicate[]
  unavailable: ServerSyncPushUnavailable[]
  warnings?: string[]
}

/** Builds the merge/overwrite push preview sent to the options page (no secrets). */
export function buildServerSyncPushPreviewResult(
  input: ServerSyncPushPreviewInput,
): ServerSyncPushPreviewResult {
  const base = {
    serverCredentials: input.serverCredentials,
    uploadCredentialIds: input.uploadCredentialIds,
    serverPreview: input.serverPreview,
    duplicates: input.duplicates,
    unavailable: input.unavailable,
  }
  return {
    address: input.address,
    defaultMode: 'merge',
    merge: makeServerSyncPushPlan({ ...base, mode: 'merge' }),
    overwrite: makeServerSyncPushPlan({ ...base, mode: 'overwrite' }),
    warnings: input.warnings ?? input.serverPreview.warnings ?? [],
  }
}

export interface ServerSyncPushApplyResult {
  mode: ServerSyncMode
  added: number
  updated: number
  skipped: number
  skippedConflict: number
  skippedDuplicate: number
  skippedUnavailable: number
  removed: number
  resultingServerTotal: number
  warnings: string[]
  address: string
  summary: string
}

export function serverSyncPushApplySummary(
  result: Pick<
    ServerSyncPushApplyResult,
    | 'mode'
    | 'added'
    | 'updated'
    | 'skippedConflict'
    | 'skippedDuplicate'
    | 'skippedUnavailable'
    | 'removed'
  >,
): string {
  const unavailablePart =
    result.skippedUnavailable > 0 ? `，无法读取跳过 ${result.skippedUnavailable}` : ''
  if (result.mode === 'overwrite') {
    return `推送到服务器完成：新增 ${result.added}，更新 ${result.updated}，冲突跳过 ${result.skippedConflict}，重复跳过 ${result.skippedDuplicate}${unavailablePart}，删除服务端独有 ${result.removed} 条。`
  }
  return `推送到服务器完成：新增 ${result.added}，更新 ${result.updated}，冲突跳过 ${result.skippedConflict}，重复跳过 ${result.skippedDuplicate}${unavailablePart}。`
}
