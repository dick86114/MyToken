import type { Appearance, CardDensity, ThemeId } from '../theme/palettes'

export type HealthStatus =
  | 'normal'
  | 'warning'
  | 'critical'
  | 'stale'
  | 'auth_failed'
  | 'unavailable'
  | string

export type AccountKind = 'progress' | 'balance' | 'valueGrid'

export type MetricSemantic = 'usedQuota' | 'balance' | 'value' | 'status' | string

export type MetricTone = 'normal' | 'warning' | 'critical'

export interface UsageMetric {
  id: string
  label: string
  semantic: MetricSemantic
  percent?: number | null
  balance?: number | null
  value?: number | string | null
  currency?: string | null
  resetAt?: string | number | null
  resetInSeconds?: number | null
  detail?: string | null
  tone?: MetricTone
}

export interface AccountBalance {
  amount: number
  currency: string
  composition?: string | null
  estimatedRemainingDays?: number | null
}

export interface AccountSummary {
  id: string
  name: string
  providerId: string
  providerName?: string | null
  credentialKind?: string | null
  kind: AccountKind
  healthStatus: HealthStatus
  subtitle?: string | null
  planName?: string | null
  statusText?: string | null
  keyMasked?: string | null
  metadata?: Record<string, unknown>
  metrics: UsageMetric[]
  balance?: AccountBalance | null
  fetchedAt?: string | number | null
  refreshIntervalSec?: number | null
  cooldownUntil?: string | number | null
  autoPaused?: boolean
  lastError?: string | null
  uptime24h?: number | null
  allowedModels?: string[]
  subscriptionEndAt?: string | number | null
  enabled?: boolean
  sortOrder?: number | null
  stale?: boolean
}

export interface AccountDetail extends AccountSummary {}

export interface SummaryBalance {
  currency: string
  amount: number
}

export interface SummaryKpis {
  totalAccounts?: number
  enabledAccounts?: number
  alertCount?: number | null
  balances?: SummaryBalance[]
  cacheHitRate?: number | null
  lastSyncAt?: string | number | null
  nextRefreshAt?: string | number | null
  upstreamCallsSavedToday?: number | null
}

export interface SummaryResponse {
  cachedAt?: string | number | null
  generatedAt?: string | number | null
  /** Current backend UI settings, applied once on first load. */
  settings?: Partial<AppSettings>
  kpis: SummaryKpis
  accounts: AccountSummary[]
}

export interface SessionInfo {
  authenticated: boolean
  initialized?: boolean
  setupRequired?: boolean
  mock?: boolean
}

export interface RefreshResponse {
  accepted: boolean
  reason?: string | null
  cooldownRemainingSeconds?: number | null
}

export interface BackupPreviewEntry {
  id: string
  name?: string | null
  providerId?: string | null
  credentialKind?: string | null
  reason?: string | null
}

export interface BackupPreview {
  schemaVersion: number | null
  exportedAt?: string | null
  added: BackupPreviewEntry[]
  updated: BackupPreviewEntry[]
  conflicts: BackupPreviewEntry[]
  counts: { added: number; updated: number; conflicts: number; total: number }
  settings?: Record<string, unknown> | null
}

export type BackupMode = 'merge' | 'overwrite'
export type BackupExportMode = 'full' | 'masked'

export interface BackupImportResult {
  imported: number
  added: number
  updated: number
  conflicts: number
  settings?: Partial<AppSettings>
}

export interface AppSettings {
  theme: ThemeId
  appearance: Appearance
  density: CardDensity
}
