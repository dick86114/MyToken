import type { ParsedBackupCredential } from './backup'
import { PROVIDERS } from './capabilities'
import { orderedCredentials } from './health'
import { keySuffix } from './metadata'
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
  | 'locked'
  | 'setup_required'
  | 'session_expired'
  | 'unsupported_server'
  | 'invalid_response'
  | 'server_error'
  | 'response_too_large'

export const SERVER_SYNC_MESSAGES = {
  invalidAddress: '服务端地址无效，请输入以 http:// 或 https:// 开头的地址',
  invalidMode: '同步模式无效，请重新选择',
  hostPermission: '未授予访问该服务端的权限，请重新连接并在浏览器提示中允许访问',
  unreachable: '无法连接服务端，请检查地址、端口和网络连接',
  timeout: '连接服务端超时，请检查网络后重试',
  invalidPassword: '管理员密码错误，请重新输入',
  setupRequired: '服务端尚未初始化管理员密码，请先打开服务端网页完成初始化',
  sessionExpired: '登录会话已失效或没有权限，请重新连接',
  unsupportedServer: '服务端版本不支持凭证同步，请先升级 MyToken Docker 服务端',
  invalidResponse: '服务端返回的数据无效，请确认地址指向 MyToken 服务端并已升级到最新版本',
  responseTooLarge: '服务端返回的数据超过大小限制，已中止同步',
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
