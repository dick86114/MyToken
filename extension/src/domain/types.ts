/**
 * Shared domain model. Mirrors the Docker `GET /api/v1/summary` DTO and the
 * shared provider capability matrix so standalone and companion modes render
 * through the same components.
 */

export const PROVIDER_IDS = [
  'routin',
  'deepseek',
  'glm',
  'volcengine',
  'newAPI',
  'commandCode',
  'xiaomi',
  'opencode',
  'stepfun',
  'minimax',
  'opendesign',
  'grsai',
] as const

export type ProviderID = (typeof PROVIDER_IDS)[number]

export type CredentialKind = 'bearerAPIKey' | 'apiKey' | 'accessKeyPair'

export type DataSourceMode = 'unconfigured' | 'standalone' | 'docker'

export type HealthStatus =
  | 'normal'
  | 'warning'
  | 'critical'
  | 'stale'
  | 'auth_failed'
  | 'disabled'

export type MetricSemantic = 'usedQuota' | 'balance' | 'value' | 'status'

export type SnapshotKind = 'periodic' | 'balance' | 'tokenPack' | ''

export type Appearance = 'system' | 'light' | 'dark'

export type MenuBarDisplayStyle = 'ring' | 'number' | 'bar'

/**
 * Chrome exposes no API for the toolbar's actual light/dark background, so the
 * icon palette follows the OS color scheme by default and can be pinned by the
 * user. Mirrors the macOS menu-bar automatic/light/dark choice.
 */
export type IconColorScheme = 'system' | 'light' | 'dark'

export interface NormalizedMetric {
  id: string
  label: string
  semantic: MetricSemantic
  /** Percentage used (0–100), only for usedQuota metrics. */
  usedPercent: number | null
  /** Primary balance value, only for balance metrics. */
  balanceValue: number | null
  /** Numeric value for value/status metrics. */
  value: number | null
  currency: string
  /** Unix seconds. */
  resetAt: number | null
}

export interface AccountSnapshot {
  credentialId: string
  providerId: ProviderID
  kind: SnapshotKind
  planName: string
  statusText: string
  billingMode: string
  subscriptionEndAt: number | null
  healthStatus: HealthStatus
  /** Unix seconds. 0 when there is no successful snapshot. */
  fetchedAt: number
  allowedModels: string[]
  metrics: NormalizedMetric[]
  lastError: string
  autoPaused: boolean
  pauseReason: string
  cooldownUntil: number | null
  /** Local-only 429 backoff ladder step (2m → 5m → 15m → 30m). */
  retryCount?: number
}

/** Local-only credential shape. The secret never lives in this object. */
export interface Credential {
  id: string
  name: string
  providerId: ProviderID
  credentialKind: CredentialKind
  isEnabled: boolean
  sortOrder: number
  metadata: Record<string, string>
  keySuffix: string
}

export interface ExtensionSettings {
  mode: DataSourceMode
  refreshMinutes: number
  appearance: Appearance
  warningThreshold: number
  criticalThreshold: number
  autoSwitchThreshold: number
  menuBarStyle: MenuBarDisplayStyle
  iconColorScheme: IconColorScheme
  pinnedCredentialId: string | null
  hideUnits: boolean
  notificationsEnabled: boolean
  quietHoursEnabled: boolean
  quietStart: string
  quietEnd: string
  dockerBaseUrl: string
  allowInsecureLocalHttp: boolean
}

export const DEFAULT_SETTINGS: ExtensionSettings = {
  mode: 'unconfigured',
  refreshMinutes: 5,
  appearance: 'system',
  warningThreshold: 80,
  criticalThreshold: 95,
  autoSwitchThreshold: 80,
  menuBarStyle: 'ring',
  iconColorScheme: 'system',
  pinnedCredentialId: null,
  hideUnits: false,
  notificationsEnabled: true,
  quietHoursEnabled: true,
  quietStart: '23:00',
  quietEnd: '08:00',
  dockerBaseUrl: '',
  allowInsecureLocalHttp: false,
}

export interface SecretEnvelope {
  v: 1
  algorithm: 'AES-256-GCM'
  iv: string
  ct: string
}

export interface StoredConfig {
  settings: ExtensionSettings
  credentials: Credential[]
  displayOrder: string[]
  /** Encrypted secrets keyed by credential id. */
  secrets: Record<string, SecretEnvelope>
  /** Raw ConfigurationBackupV1 settings preserved for round-trip export. */
  backupSettings: Record<string, unknown>
  updatedAt: number
}

export interface RuntimeState {
  mode: DataSourceMode
  settings: ExtensionSettings
  credentials: Credential[]
  displayOrder: string[]
  snapshots: Record<string, AccountSnapshot>
  docker: {
    configured: boolean
    baseUrl: string
    refreshedAt: number
    cooldownRemainingSeconds: number
    lastError: string
    connected: boolean
  }
  lastRefreshAt: number
  refreshing: boolean
}

export const DEFAULT_RUNTIME_STATE: RuntimeState = {
  mode: 'unconfigured',
  settings: DEFAULT_SETTINGS,
  credentials: [],
  displayOrder: [],
  snapshots: {},
  docker: {
    configured: false,
    baseUrl: '',
    refreshedAt: 0,
    cooldownRemainingSeconds: 0,
    lastError: '',
    connected: false,
  },
  lastRefreshAt: 0,
  refreshing: false,
}

export interface ProviderMetadata {
  accessKeyID?: string
  balanceWarningThreshold?: string
  baseURL?: string
  region?: string
  planType?: string
  usageKind?: string
  userID?: string
  websiteURL?: string
}

export function isProviderID(value: string): value is ProviderID {
  return (PROVIDER_IDS as readonly string[]).includes(value)
}

export function isCredentialKind(value: string): value is CredentialKind {
  return value === 'bearerAPIKey' || value === 'apiKey' || value === 'accessKeyPair'
}
