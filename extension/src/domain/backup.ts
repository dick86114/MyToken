import { PROVIDER_IDS, isCredentialKind, isProviderID } from './types'
import type { Appearance, Credential, ExtensionSettings, ProviderID } from './types'
import { filterMetadata, validateProviderMetadata, parseMetadata, MetadataError } from './metadata'
import { keySuffix } from './metadata'

/**
 * ConfigurationBackupV1 is the shared Mac / Docker / Chrome schema. Credential
 * ids are exported as canonical uppercase UUIDs (Swift `UUID.uuidString`) and
 * stored internally lowercase.
 */

export const BACKUP_SCHEMA_VERSION = 1

export interface BackupCredential {
  id: string
  name: string
  secret: string
  sortOrder: number
  isEnabled: boolean
  providerID: string
  credentialKind: string
  metadata: Record<string, string>
}

export interface BackupDisplayOrder {
  menuBarCredentialIDs: string[]
  popoverCredentialIDs: string[]
}

export interface BackupThresholds {
  low: number
  high: number
}

export interface BackupSettings {
  refreshMinutes?: number
  displayDimension?: string
  usageCardDensity?: string
  appearance?: string
  appTheme?: string
  ringStyle?: string
  headerDecoration?: string
  progressStyle?: string
  menuBarStyle?: string
  notificationsEnabled?: boolean
  thresholds?: BackupThresholds
  menuBarColorRules?: Record<string, unknown>
  launchAtLogin?: boolean
  updateChannel?: string
  updateCDNBase?: string
  displayOrder?: Partial<BackupDisplayOrder>
  credentialUsagePreferences?: Record<string, unknown>
  [key: string]: unknown
}

export interface ConfigurationBackupV1 {
  schemaVersion: 1
  exportedAt: string
  settings: BackupSettings
  credentials: BackupCredential[]
}

export interface ParsedBackupCredential {
  id: string
  name: string
  secret: string
  sortOrder: number
  isEnabled: boolean
  providerId: ProviderID
  credentialKind: Credential['credentialKind']
  metadata: Record<string, string>
}

export interface ParsedBackup {
  backup: ConfigurationBackupV1
  settings: BackupSettings
  credentials: ParsedBackupCredential[]
  warnings: string[]
}

export class BackupError extends Error {
  readonly code: string
  constructor(code: string, message: string) {
    super(message)
    this.name = 'BackupError'
    this.code = code
  }
}

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

export function isUUID(value: string): boolean {
  return UUID_PATTERN.test(value.trim())
}

export function canonicalUUID(value: string): string {
  return value.trim().toUpperCase()
}

export function internalUUID(value: string): string {
  return value.trim().toLowerCase()
}

export function parseBackup(input: string | ConfigurationBackupV1): ParsedBackup {
  let document: ConfigurationBackupV1
  if (typeof input === 'string') {
    try {
      document = JSON.parse(input) as ConfigurationBackupV1
    } catch {
      throw new BackupError('invalid_json', '备份文件不是合法 JSON')
    }
  } else {
    document = input
  }
  if (!document || typeof document !== 'object') {
    throw new BackupError('invalid_json', '备份文件内容为空')
  }
  if (document.schemaVersion !== BACKUP_SCHEMA_VERSION) {
    throw new BackupError('unsupported_schema', '仅支持 schemaVersion = 1 的备份文件')
  }
  if (!Array.isArray(document.credentials)) {
    throw new BackupError('invalid_backup', '备份文件缺少 credentials 数组')
  }

  const warnings: string[] = []
  const seen = new Set<string>()
  const credentials: ParsedBackupCredential[] = []

  document.credentials.forEach((item, index) => {
    if (!item || typeof item !== 'object') {
      throw new BackupError('invalid_credential', `第 ${index + 1} 个凭证格式无效`)
    }
    if (!isUUID(item.id ?? '')) {
      throw new BackupError('invalid_credential', `第 ${index + 1} 个凭证 ID 不是合法 UUID`)
    }
    const id = internalUUID(item.id)
    if (seen.has(id)) {
      throw new BackupError('duplicate_credential_id', `凭证 ID ${id} 重复`)
    }
    seen.add(id)

    const name = String(item.name ?? '').trim()
    if (!name || name.toLowerCase().startsWith('plan-')) {
      throw new BackupError('invalid_credential', `凭证 ${id} 的名称无效`)
    }
    const providerID = String(item.providerID ?? '').trim()
    if (!isProviderID(providerID)) {
      throw new BackupError('invalid_credential', `凭证 ${id} 的供应商不受支持`)
    }
    const credentialKind = String(item.credentialKind ?? '').trim()
    if (!isCredentialKind(credentialKind)) {
      throw new BackupError('invalid_credential', `凭证 ${id} 的凭证类型不受支持`)
    }
    const secret = String(item.secret ?? '').trim()
    const { kept, dropped } = filterMetadata(item.metadata ?? {})
    if (dropped.length > 0) {
      warnings.push(`凭证 ${id}: 已忽略非白名单 metadata 键 ${dropped.join(', ')}`)
    }
    try {
      const parsedMetadata = parseMetadata(kept)
      validateProviderMetadata(providerID, parsedMetadata)
    } catch (error) {
      const message = error instanceof MetadataError ? error.message : 'metadata 无效'
      throw new BackupError('invalid_credential', `凭证 ${id}: ${message}`)
    }
    if (!secret) {
      warnings.push(`凭证 ${id}: 密钥为空，导入时将跳过或保留本地凭证`)
    }

    credentials.push({
      id,
      name,
      secret,
      sortOrder: Number.isFinite(item.sortOrder) ? Number(item.sortOrder) : index,
      isEnabled: Boolean(item.isEnabled),
      providerId: providerID,
      credentialKind,
      metadata: kept,
    })
  })

  if (credentials.length === 0) {
    warnings.push('备份文件中没有凭证')
  }

  return { backup: document, settings: document.settings ?? {}, credentials, warnings }
}

export interface CredentialPreview {
  id: string
  name: string
  providerId: string
  credentialKind: string
  keySuffix: string
  sortOrder: number
  enabled: boolean
}

export interface ImportPreview {
  dryRun: boolean
  mode: 'merge' | 'overwrite'
  added: CredentialPreview[]
  updated: CredentialPreview[]
  conflicts: Array<CredentialPreview & { reason: string }>
  /** Backup rows without a secret: skipped or kept local, never imported. */
  skipped: Array<CredentialPreview & { reason: string }>
  settings: {
    appearance: Appearance
    refreshMinutes: number
    warning: number
    critical: number
    displayOrder: string[]
  }
  warnings: string[]
}

export type ImportMode = 'merge' | 'overwrite'

function previewRow(credential: ParsedBackupCredential): CredentialPreview {
  return {
    id: credential.id,
    name: credential.name,
    providerId: credential.providerId,
    credentialKind: credential.credentialKind,
    keySuffix: keySuffix(credential.secret),
    sortOrder: credential.sortOrder,
    enabled: credential.isEnabled,
  }
}

export function normalizedAppearance(value: unknown): Appearance {
  return value === 'light' || value === 'dark' ? value : 'system'
}

export function normalizedRefreshMinutes(value: unknown): number {
  const allowed = [1, 5, 15, 30, 60]
  const minutes = Number(value)
  if (!Number.isFinite(minutes)) return 5
  if (allowed.includes(minutes)) return minutes
  return minutes >= 1 && minutes <= 1440 ? 5 : 5
}

export function thresholdsFromSettings(settings: BackupSettings): { warning: number; critical: number } {
  const low = Number(settings.thresholds?.low)
  const high = Number(settings.thresholds?.high)
  const warning = Number.isFinite(low) && low >= 0 && low <= 100 ? low : 80
  const criticalCandidate = Number.isFinite(high) && high >= 0 && high <= 100 ? high : 95
  return { warning, critical: Math.max(warning, criticalCandidate) }
}

export function displayOrderFromSettings(
  settings: BackupSettings,
  validIds: Set<string>,
): string[] {
  const ids = settings.displayOrder?.popoverCredentialIDs ?? []
  const result: string[] = []
  for (const raw of ids) {
    if (!isUUID(raw)) continue
    const id = internalUUID(raw)
    if (validIds.has(id) && !result.includes(id)) result.push(id)
  }
  for (const id of validIds) {
    if (!result.includes(id)) result.push(id)
  }
  return result
}

export function previewImport(
  parsed: ParsedBackup,
  existing: Credential[],
  mode: ImportMode = 'merge',
  dryRun = true,
): ImportPreview {
  const existingById = new Map(existing.map((credential) => [credential.id, credential]))
  const added: CredentialPreview[] = []
  const updated: CredentialPreview[] = []
  const conflicts: Array<CredentialPreview & { reason: string }> = []
  const skipped: Array<CredentialPreview & { reason: string }> = []

  for (const credential of parsed.credentials) {
    const row = previewRow(credential)
    const current = existingById.get(credential.id)
    if (!credential.secret.trim()) {
      skipped.push({
        ...row,
        reason: current
          ? '备份中的密钥为空，将保留本地凭证'
          : '备份中的密钥为空，已跳过',
      })
      continue
    }
    if (!current) added.push(row)
    else if (mode === 'merge' && current.providerId !== credential.providerId) {
      conflicts.push({ ...row, reason: `现有凭证使用供应商 ${current.providerId}` })
    } else updated.push(row)
  }

  const ids = new Set(parsed.credentials.map((credential) => credential.id))
  const thresholds = thresholdsFromSettings(parsed.settings)

  return {
    dryRun,
    mode,
    added,
    updated,
    conflicts,
    skipped,
    settings: {
      appearance: normalizedAppearance(parsed.settings.appearance),
      refreshMinutes: normalizedRefreshMinutes(parsed.settings.refreshMinutes),
      warning: thresholds.warning,
      critical: thresholds.critical,
      displayOrder: displayOrderFromSettings(parsed.settings, ids),
    },
    warnings: [...parsed.warnings],
  }
}

export interface ImportResult {
  credentials: Credential[]
  displayOrder: string[]
  settings: Pick<
    ExtensionSettings,
    'appearance' | 'refreshMinutes' | 'warningThreshold' | 'criticalThreshold' | 'notificationsEnabled'
  >
  backupSettings: BackupSettings
  /** Plaintext secrets for newly imported/updated credentials only. */
  secretsToEncrypt: Record<string, string>
  warnings: string[]
}

/**
 * Applies a parsed backup to the local credential list. New secrets are
 * returned in plaintext only inside this short-lived object; the caller
 * encrypts them immediately and never persists this object.
 */
export function applyImport(
  parsed: ParsedBackup,
  existing: Credential[],
  mode: ImportMode = 'merge',
): ImportResult {
  const existingById = new Map(existing.map((credential) => [credential.id, credential]))
  const emptySecretIds = new Set(
    parsed.credentials
      .filter((credential) => !credential.secret.trim())
      .map((credential) => credential.id),
  )
  const chosen = parsed.credentials
    .filter((credential) => credential.secret.trim().length > 0)
    .filter((credential) => {
      const current = existingById.get(credential.id)
      return !(mode === 'merge' && current && current.providerId !== credential.providerId)
    })

  const importedIds = new Set(chosen.map((credential) => credential.id))
  const importedCredentials: Credential[] = chosen.map((credential, index) => ({
    id: credential.id,
    name: credential.name,
    providerId: credential.providerId,
    credentialKind: credential.credentialKind,
    isEnabled: credential.isEnabled,
    sortOrder: index,
    metadata: credential.metadata,
    keySuffix: keySuffix(credential.secret),
  }))
  const secretsToEncrypt: Record<string, string> = {}
  for (const credential of chosen) secretsToEncrypt[credential.id] = credential.secret

  // A backup row without a secret is never imported. In overwrite mode, keep
  // an existing local credential for that ID (and its stored secret) instead of
  // deleting it, so a masked/partly damaged backup cannot wipe working data.
  const keptCredentials: Credential[] =
    mode === 'merge'
      ? existing.filter((credential) => !importedIds.has(credential.id))
      : existing.filter(
          (credential) => !importedIds.has(credential.id) && emptySecretIds.has(credential.id),
        )
  const credentials = [...importedCredentials, ...keptCredentials]

  const allIds = new Set(credentials.map((credential) => credential.id))
  const preferred = displayOrderFromSettings(parsed.settings, allIds)
  const existingOrder = existing.map((credential) => credential.id)
  const displayOrder = [
    ...preferred,
    ...existingOrder.filter((id) => allIds.has(id) && !preferred.includes(id)),
  ]

  const thresholds = thresholdsFromSettings(parsed.settings)
  return {
    credentials,
    displayOrder,
    settings: {
      appearance: normalizedAppearance(parsed.settings.appearance),
      refreshMinutes: normalizedRefreshMinutes(parsed.settings.refreshMinutes),
      warningThreshold: thresholds.warning,
      criticalThreshold: thresholds.critical,
      notificationsEnabled: parsed.settings.notificationsEnabled !== false,
    },
    backupSettings: parsed.settings,
    secretsToEncrypt,
    warnings: [...parsed.warnings],
  }
}

export interface ExportInput {
  settings: ExtensionSettings
  credentials: Credential[]
  displayOrder: string[]
  secrets: Record<string, string>
  backupSettings?: Record<string, unknown>
  now?: Date
}

const MENU_BAR_COLOR_RULES = {
  warningThreshold: 80,
  criticalThreshold: 95,
  normalColor: { red: 0.2, green: 0.78, blue: 0.35, alpha: 1 },
  warningColor: { red: 1, green: 0.62, blue: 0.04, alpha: 1 },
  criticalColor: { red: 1, green: 0.27, blue: 0.23, alpha: 1 },
}

/** Builds a Mac / Docker importable document. Mode `masked` empties secrets. */
export function buildBackup(input: ExportInput, mode: 'full' | 'masked' = 'full'): ConfigurationBackupV1 {
  const order = orderedForExport(input.credentials, input.displayOrder)
  // Full backups must never contain an empty secret: skip credentials whose
  // secret could not be decrypted instead of writing an unusable row.
  const exportOrder =
    mode === 'full'
      ? order.filter((credential) => Boolean((input.secrets[credential.id] ?? '').trim()))
      : order
  const ids = exportOrder.map((credential) => canonicalUUID(credential.id))
  const validIds = new Set(ids)
  const rawPreferences =
    (input.backupSettings?.credentialUsagePreferences as Record<string, unknown> | undefined) ?? {}
  const preferences: Record<string, unknown> = {}
  for (const [id, value] of Object.entries(rawPreferences)) {
    if (!isUUID(id)) continue
    const canonical = canonicalUUID(id)
    if (validIds.has(canonical)) preferences[canonical] = value
  }

  const settings: BackupSettings = {
    ...(input.backupSettings ?? {}),
    refreshMinutes: input.settings.refreshMinutes,
    displayDimension: 'fiveHour',
    usageCardDensity: 'full',
    appearance: input.settings.appearance,
    appTheme: 'default',
    ringStyle: 'focus',
    headerDecoration: 'none',
    progressStyle: 'segment',
    menuBarStyle: 'percent',
    notificationsEnabled: input.settings.notificationsEnabled,
    thresholds: { low: input.settings.warningThreshold, high: input.settings.criticalThreshold },
    menuBarColorRules: MENU_BAR_COLOR_RULES,
    launchAtLogin: false,
    updateChannel: 'direct',
    updateCDNBase: 'https://ghfast.top',
    displayOrder: {
      menuBarCredentialIDs: ids.slice(0, 5),
      popoverCredentialIDs: ids,
    },
    credentialUsagePreferences: preferences,
  }

  const credentials: BackupCredential[] = exportOrder.map((credential, index) => {
    const { kept } = filterMetadata(credential.metadata)
    return {
      id: canonicalUUID(credential.id),
      name: credential.name,
      secret: mode === 'full' ? (input.secrets[credential.id] ?? '') : '',
      sortOrder: index,
      isEnabled: credential.isEnabled,
      providerID: credential.providerId,
      credentialKind: credential.credentialKind,
      metadata: kept,
    }
  })

  return {
    schemaVersion: 1,
    exportedAt: (input.now ?? new Date()).toISOString().replace(/\.\d{3}Z$/, 'Z'),
    settings,
    credentials,
  }
}

function orderedForExport(credentials: Credential[], displayOrder: string[]): Credential[] {
  const byId = new Map(credentials.map((credential) => [credential.id, credential]))
  const ordered: Credential[] = []
  const seen = new Set<string>()
  for (const id of displayOrder) {
    const credential = byId.get(id)
    if (credential && !seen.has(id)) {
      ordered.push(credential)
      seen.add(id)
    }
  }
  for (const credential of [...credentials].sort((a, b) => a.sortOrder - b.sortOrder)) {
    if (!seen.has(credential.id)) ordered.push(credential)
  }
  return ordered
}

export function backupToJSON(document: ConfigurationBackupV1): string {
  return `${JSON.stringify(document, null, 2)}\n`
}

export function isBackupProviderID(value: string): value is ProviderID {
  return (PROVIDER_IDS as readonly string[]).includes(value)
}
