import type { BackgroundMaterial } from '../theme/materials'
import type { Appearance, CardDensity, ThemeId } from '../theme/palettes'

export type HealthStatus =
  | 'normal'
  | 'warning'
  | 'critical'
  | 'stale'
  | 'auth_failed'
  | 'unavailable'
  | 'disabled'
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
  pauseReason?: string | null
  lastError?: string | null
  uptime24h?: number | null
  allowedModels?: string[]
  subscriptionEndAt?: string | number | null
  enabled?: boolean
  sortOrder?: number | null
  stale?: boolean
}

export interface AccountEvent {
  id: string
  kind: string
  severity: string
  status: string
  title: string
  detail: string
  timestamp: number
}

export interface AccountDetail extends AccountSummary {
  recentEvents?: AccountEvent[]
}

export interface SummaryBalance {
  currency: string
  amount: number
}

export interface SummaryKpis {
  totalAccounts?: number
  enabledAccounts?: number
  alertCount?: number | null
  activeAlerts?: number
  alertHistoryCount?: number
  latestAlertId?: number
  balances?: SummaryBalance[]
  cacheHitRate?: number | null
  syncSuccessRate24h?: number | null
  syncTotal24h?: number
  syncFailed24h?: number
  lastSyncAt?: string | number | null
  nextRefreshAt?: string | number | null
  upstreamCallsSavedToday?: number | null
}

export interface SummaryResponse {
  version?: string
  cachedAt?: string | number | null
  generatedAt?: string | number | null
  /** Current backend UI settings, applied once on first load. */
  settings?: Partial<AppSettings>
  kpis: SummaryKpis
  accounts: AccountSummary[]
}

export type WorkspaceRole = 'owner' | 'admin' | 'member' | 'viewer'

export interface SessionUser {
  id: string
  username: string
  displayName: string
  isInstanceAdmin: boolean
}

export interface WorkspaceSummary {
  id: string
  name: string
  role: WorkspaceRole
}

export interface SessionInfo {
  authenticated: boolean
  initialized?: boolean
  setupRequired?: boolean
  mock?: boolean
  version?: string
  user?: SessionUser | null
  workspace?: WorkspaceSummary | null
  workspaces?: WorkspaceSummary[]
}

/** Instance-admin account view from /api/v1/admin/users. Never carries a password. */
export interface AdminUser {
  id: string
  username: string
  displayName: string
  isInstanceAdmin: boolean
  isDisabled: boolean
  createdAt: number
  lastLoginAt: number | null
}

export interface CreateAdminUserInput {
  username: string
  password: string
  displayName?: string
  isInstanceAdmin?: boolean
}

export interface UpdateAdminUserInput {
  displayName?: string
  isDisabled?: boolean
  isInstanceAdmin?: boolean
}

/** Workspace membership view from /api/v1/workspace/members. */
export interface WorkspaceMember {
  userId: string
  username: string
  displayName: string
  role: WorkspaceRole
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

export type TransferImportAction = 'add' | 'update' | 'conflict' | 'skip'

export interface TransferPullCredential {
  credentialId: string
  name: string
  providerId: string
  credentialKind: string
  action: TransferImportAction
  reason?: string | null
}

export interface TransferPullSummary {
  total: number
  importable: number
  added: number
  updated: number
  conflicts: number
  skipped: number
  skippedWithoutSecret: number
  credentials: TransferPullCredential[]
}

export interface TransferPullPreview {
  sessionId: string
  confirmCode: string
  expiresAt: string
  summary: TransferPullSummary
}

export interface TransferPullResult {
  imported: number
  added: number
  updated: number
  conflicts: number
  skipped: number
  skippedWithoutSecret: number
}

export type TokenScope = 'read' | 'mcp' | 'embed' | 'metrics' | 'refresh'

export interface ApiToken {
  id: string
  name: string
  prefix: string
  scopes: TokenScope[]
  allowedCredentialIds: string[]
  lastUsedAt: number | null
  expiresAt: number | null
  revoked: boolean
  createdAt: number
}

export interface CreateTokenInput {
  name: string
  scopes: TokenScope[]
  expiresInDays?: number
  allowedCredentialIds: string[]
}

export interface CreateTokenResult {
  token: ApiToken
  plaintext: string
}

export interface AppSettings {
  theme: ThemeId
  appearance: Appearance
  density: CardDensity
  backgroundMaterial?: BackgroundMaterial
}

export type CredentialKind = 'bearerAPIKey' | 'apiKey' | 'accessKeyPair'

/** Admin credential view. The plaintext secret never leaves the backend. */
export interface Credential {
  id: string
  name: string
  providerId: string
  credentialKind: CredentialKind | string
  keySuffix: string
  maskedSecret: string
  metadata: Record<string, string>
  sortOrder: number
  enabled: boolean
  autoPaused: boolean
  pauseReason: string
  refreshIntervalSec: number
  createdAt: number
  updatedAt: number
}

export interface CredentialInput {
  name: string
  providerId: string
  credentialKind: CredentialKind | string
  /** Omitted or empty keeps the stored secret on update. */
  secret?: string
  metadata: Record<string, string>
  sortOrder?: number
  enabled?: boolean
  refreshIntervalSec: number
}

export type CredentialTestStatus =
  | 'ok'
  | 'not_configured'
  | 'unauthorized'
  | 'rate_limited'
  | 'provider_unavailable'
  | 'error'
  | string

export interface CredentialTestResult {
  status: CredentialTestStatus
  message?: string | null
  providerId?: string
  retryAfterSeconds?: number | null
}

export type EmbedMode = 'light' | 'dark' | 'auto'

export interface EmbedPolicy {
  enabled: boolean
  requireToken: boolean
  forceHideBalance: boolean
  frameAncestors: string
}

/** Normalized /embed query, shared by the preview page, the standalone board
 * and the anonymous data request. */
export interface EmbedOptions {
  theme: ThemeId
  mode: EmbedMode
  density: CardDensity
  cols: 1 | 2 | 3
  transparent: boolean
  hideBalance: boolean
  ids: string[]
}

/** A read-only share link. The token ciphertext is only returned at creation. */
export interface ShareLink {
  id: string
  theme: ThemeId
  mode: EmbedMode
  hideBalance: boolean
  credentialIds: string[]
  expiresAt: number | null
  createdAt: number
}

export interface CreateShareInput {
  theme: ThemeId
  mode: EmbedMode
  hideBalance: boolean
  credentialIds: string[]
  expiresInDays?: number
}

export interface CreateShareResult {
  share: ShareLink
  token: string
  path: string
}

/** Newest stable Docker Hub tag compared with the running build. */
export interface VersionInfo {
  current: string
  latest: string | null
  updateAvailable: boolean
  image?: string
}

export type TrendRange = '24h' | '7d' | '30d' | '90d'

export interface TrendPoint {
  t: number
  percent: number | null
  minPercent: number | null
  maxPercent: number | null
  balance: number | null
  minBalance: number | null
  maxBalance: number | null
  count: number
}

export interface TrendReferenceLine {
  value: number
  label: string
}

export interface TrendEta {
  dailyBurn: number
  estimatedRemainingDays: number | null
  currentBalance: number | null
  currency: string
  rechargeDelta7d: number
  consumed7d: number
}

export interface TrendDailyBurn {
  dayStart: number
  consumed: number
  recharge: number
}

export interface TrendUptime {
  ratio: number | null
  successes: number
  attempts: number
  windowHours: number
}

export interface TrendAnomaly {
  at: number
  status: string
  httpStatus: number | null
}

export interface TrendCompareRow {
  accountId: string
  name: string
  providerId: string
  healthStatus: HealthStatus
  metricId: string
  metricLabel: string
  semantic: MetricSemantic
  percent: number | null
  balance: number | null
  currency: string
  uptime24h: number | null
}

export interface TrendAccount {
  id: string
  name: string
  providerId: string
  healthStatus: HealthStatus
  kind: string
}

export interface TrendMetric {
  id: string
  label: string
  semantic: MetricSemantic
  usedPercent: number | null
  balanceValue: number | null
  value: number | null
  currency: string
  resetAt: number | null
}

export interface TrendAccountSeries {
  account: TrendAccount
  metric: TrendMetric | null
  points: TrendPoint[]
  dataSource: string
  uptime24h: number | null
  latestPercent: number | null
  peakPercent: number | null
  latestBalance: number | null
  currency: string
}

export interface TrendsResponse {
  account: TrendAccount | null
  metric: TrendMetric | null
  range: TrendRange
  windowMinutes: number
  from: number
  to: number
  bucketSec: number
  points: TrendPoint[]
  accounts: TrendAccountSeries[]
  dataSource: string
  referenceLines: TrendReferenceLine[]
  hitCount: number
  hitWindowDays: number
  eta: TrendEta | null
  dailyBurn: TrendDailyBurn[]
  uptime: TrendUptime
  anomalies: TrendAnomaly[]
  compareRows: TrendCompareRow[]
  empty: boolean
}

export interface TrendQuery {
  accountId?: string
  range?: TrendRange
  windowMinutes?: number
  scope?: 'all'
  metricId?: string
  compare?: boolean
}

export type InsightTone = 'good' | 'info' | 'warning' | 'critical'
export type InsightPriority = 'high' | 'medium' | 'low'

export interface InsightHighlight {
  tone: InsightTone
  title: string
  detail: string
  account: string | null
}

export interface InsightSuggestion {
  priority: InsightPriority
  text: string
  reason: string
}

export interface InsightDataWindow {
  range: string
  windowMinutes: number
  from: number
  to: number
  bucketSec: number
  historyDays: number
}

/** Generation metrics returned by GET /api/v1/insights. */
export interface InsightStats {
  durationMs: number
  inputTokens: number
  outputTokens: number
  totalTokens: number
  provider: string
  model: string
  cached: boolean
  generatedAt: number | null
}

/** GET /api/v1/insights. `enabled: false` means the feature is not configured. */
export interface InsightsResponse {
  enabled: boolean
  reason: string | null
  provider: string
  model: string
  generatedAt: number | null
  dataWindow: InsightDataWindow | null
  summary: string
  highlights: InsightHighlight[]
  suggestions: InsightSuggestion[]
  caveats: string[]
  cached: boolean
  /** Effective refresh interval in minutes; 0 means manual refresh only. */
  cacheTtlMinutes: number
  stats: InsightStats | null
}

export interface InsightsQuery {
  accountId?: string
  range?: TrendRange
  windowMinutes?: number
  scope?: 'all'
  refresh?: boolean
}

export type LLMProvider =
  | 'deepseek'
  | 'glm'
  | 'xiaomi'
  | 'volcengine'
  | 'newapi'
  | 'openai'
  | 'anthropic'
  | 'gemini'
  | 'moonshot'
  | 'qwen'
  | 'ollama'
  | 'custom'

/**
 * GET/PUT /api/v1/settings/llm. The API key never leaves the backend in
 * plaintext: `apiKeyMasked` is the only key-derived value returned.
 */
export interface LLMSettings {
  enabled: boolean
  provider: LLMProvider | string
  baseUrl: string
  model: string
  apiKeyMasked: string
  /** Analysis refresh interval in minutes; 0 means manual. */
  cacheTtlMinutes: number
  source: 'db' | 'env' | 'none' | string
}

export interface LLMSettingsInput {
  enabled: boolean
  provider: string
  baseUrl: string
  model: string
  /** Omitted or empty keeps the stored key. */
  apiKey?: string
  /** Omitted preserves the stored interval (default 10). */
  cacheTtlMinutes?: number
}

/** POST /api/v1/settings/llm/test. Provider failures are ok=false. */
export interface LLMTestResult {
  ok: boolean
  /** Machine-readable failure class, empty or absent on success. */
  code?: string
  message: string
}

/**
 * POST /api/v1/settings/llm/models. Lists the models visible to a provider key
 * without persisting anything. An unsaved `apiKey` is carried only in this
 * request; when omitted the backend reuses the stored or environment key.
 */
export interface LLMModelsInput {
  provider: string
  baseUrl: string
  apiKey?: string
}

/** Provider failures are ok=false with a readable, scrubbed message. */
export interface LLMModelsResult {
  ok: boolean
  models: string[]
  /** Machine-readable failure class, empty or absent on success. */
  code?: string
  message?: string
}

export type AlertChannelType =
  | 'feishu'
  | 'wecom'
  | 'dingtalk'
  | 'telegram'
  | 'bark'
  | 'slack'
  | 'discord'
  | 'webhook'
  | 'smtp'

export type AlertRuleType =
  | 'quota_percent'
  | 'balance_below'
  | 'reset_warning'
  | 'plan_expiry'
  | 'auth_failed'
  | 'rate_limit_streak'

export type AlertSeverity = 'warning' | 'critical' | 'info' | string
export type AlertDeliveryStatus = 'sent' | 'suppressed' | 'failed' | string

export interface AlertChannel {
  id: string
  type: AlertChannelType
  name: string
  enabled: boolean
  target: string
  config: Record<string, unknown>
  createdAt: number
  updatedAt: number
}

export interface AlertChannelInput {
  type: AlertChannelType
  name: string
  enabled: boolean
  config: Record<string, unknown>
}

export interface AlertThreshold {
  warning?: number
  critical?: number
  metricOverrides?: Record<string, { warning?: number; critical?: number }>
  notifyRecovery?: boolean
  minBalance?: number
  currency?: string
  etaDays?: number
  minutesBefore?: number
  minPercent?: number
  warningDays?: number
  criticalHours?: number
  streak?: number
}

export interface AlertQuietHours {
  enabled: boolean
  start: string
  end: string
  allowCritical?: boolean
}

export interface AlertRule {
  id: string
  credentialId: string | null
  credentialName?: string
  ruleType: AlertRuleType
  threshold: AlertThreshold
  cooldownSec: number
  quietHours: AlertQuietHours
  enabled: boolean
}

export interface AlertRuleInput {
  credentialId: string | null
  ruleType: AlertRuleType
  threshold: AlertThreshold
  cooldownSec: number
  quietHours: AlertQuietHours
  enabled: boolean
}

export interface AlertChannelDelivery {
  id?: string
  name?: string
  type: string
  status: AlertDeliveryStatus
  error?: string
}

export interface AlertHistoryEntry {
  id: number
  ruleId: string
  credentialId: string
  credentialName?: string
  ruleType?: AlertRuleType
  metricId: string
  cycleKey: string
  severity: AlertSeverity
  message: string
  channels: AlertChannelDelivery[]
  status: AlertDeliveryStatus
  firedAt: number
}

export type SelectionAdviceTier = 'economy' | 'balanced' | 'quality'

export interface SelectionAdvicePlatformFact {
  name: string
  pros: string[]
  cons: string[]
  billing: string
}

export interface SelectionAdviceModelFact {
  name: string
  vendor: string
  priceText: string
  speedText: string
  qualityText: string
  sourceText: string
}

/** POST /api/v1/selection/advice request body (bounded to ~32 KB). */
export interface SelectionAdviceRequest {
  task: string
  tier: SelectionAdviceTier
  modelIds: string[]
  platformFacts: SelectionAdvicePlatformFact[]
  modelFacts: SelectionAdviceModelFact[]
}

export interface SelectionAdviceSections {
  summary: string
  reasons: string[]
  caveats: string[]
}

/**
 * POST /api/v1/selection/advice. `enabled: false` means the backend has no
 * usable LLM configuration; 502 errors reuse the insights `llm_*` shape.
 */
export interface SelectionAdviceResponse {
  enabled: boolean
  reason: string | null
  provider: string
  model: string
  generatedAt: number | null
  cached: boolean
  sections: SelectionAdviceSections
}
