import type {
  AccountBalance,
  AccountDetail,
  AccountEvent,
  AccountKind,
  AccountSummary,
  AdminUser,
  AppSettings,
  BackupImportResult,
  BackupMode,
  BackupPreview,
  BackupPreviewEntry,
  Credential,
  CredentialTestResult,
  EmbedPolicy,
  HealthStatus,
  InsightDataWindow,
  InsightHighlight,
  InsightPriority,
  InsightStats,
  InsightSuggestion,
  InsightsResponse,
  InsightTone,
  LLMSettings,
  LLMModelsResult,
  LLMTestResult,
  MetricTone,
  RefreshResponse,
  SelectionAdviceResponse,
  SessionInfo,
  SessionUser,
  SummaryBalance,
  SummaryKpis,
  SummaryResponse,
  WorkspaceMember,
  WorkspaceRole,
  WorkspaceSummary,
  TrendAccount,
  TrendAccountSeries,
  TrendAnomaly,
  TrendCompareRow,
  TrendDailyBurn,
  TrendEta,
  TrendMetric,
  TrendPoint,
  TrendRange,
  TrendReferenceLine,
  TrendsResponse,
  TrendUptime,
  TransferImportAction,
  TransferPullCredential,
  TransferPullPreview,
  TransferPullResult,
  UsageMetric,
  VersionInfo,
} from './types'
import { toneForPercent } from '../components/FocusRingGauge'
import { normalizeBackgroundMaterial } from '../theme/materials'
import { isAppearance, isDensity, isThemeId } from '../theme/palettes'

type RecordLike = Record<string, unknown>

export function isRecord(value: unknown): value is RecordLike {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function pick(source: RecordLike, keys: string[]): unknown {
  for (const key of keys) {
    const value = source[key]
    if (value !== undefined && value !== null) return value
  }
  return undefined
}

function pickString(source: RecordLike, keys: string[]): string | null {
  const value = pick(source, keys)
  if (typeof value === 'string' && value.trim() !== '') return value
  if (typeof value === 'number' && Number.isFinite(value)) return String(value)
  return null
}

function pickNumber(source: RecordLike, keys: string[]): number | null {
  const value = pick(source, keys)
  if (typeof value === 'number' && Number.isFinite(value)) return value
  if (typeof value === 'string' && value.trim() !== '') {
    const parsed = Number(value)
    return Number.isFinite(parsed) ? parsed : null
  }
  return null
}

function pickBoolean(source: RecordLike, keys: string[]): boolean | null {
  const value = pick(source, keys)
  if (typeof value === 'boolean') return value
  if (value === 1 || value === '1' || value === 'true') return true
  if (value === 0 || value === '0' || value === 'false') return false
  return null
}

function pickTimestamp(source: RecordLike, keys: string[]): string | number | null {
  const value = pick(source, keys)
  if (typeof value === 'string' || typeof value === 'number') return value
  return null
}

function parseMaybeJson(value: unknown): unknown {
  if (typeof value !== 'string') return value
  const trimmed = value.trim()
  if (!trimmed.startsWith('{') && !trimmed.startsWith('[')) return value
  try {
    return JSON.parse(trimmed) as unknown
  } catch {
    return value
  }
}

function unwrapData(raw: unknown): RecordLike {
  const root = isRecord(raw) ? raw : {}
  const data = parseMaybeJson(root.data)
  if (isRecord(data)) return data
  const result = parseMaybeJson(root.result)
  if (isRecord(result)) return result
  return root
}

function normalizeHealth(value: string | null): HealthStatus {
  if (!value) return 'normal'
  const normalized = value.toLowerCase().replaceAll('-', '_')
  if (normalized === 'ok' || normalized === 'healthy' || normalized === 'normal') return 'normal'
  if (normalized === 'warning' || normalized === 'warn') return 'warning'
  if (normalized === 'critical' || normalized === 'error' || normalized === 'failed') return 'critical'
  if (normalized === 'stale' || normalized === 'cached') return 'stale'
  if (normalized === 'disabled' || normalized === 'paused') return 'disabled'
  if (normalized === 'auth_failed' || normalized === 'authfailed' || normalized === 'unauthorized') {
    return 'auth_failed'
  }
  if (normalized === 'unavailable' || normalized === 'offline') return 'unavailable'
  return normalized
}

function normalizeTone(value: string | null, percent: number | null): MetricTone {
  if (value === 'warning' || value === 'critical' || value === 'normal') return value
  if (percent === null) return 'normal'
  return toneForPercent(percent)
}

export function normalizeMetric(raw: unknown, index: number): UsageMetric {
  const source = isRecord(raw) ? raw : {}
  const id = pickString(source, ['id', 'metricId', 'metric_id']) ?? `metric-${index}`
  const label = pickString(source, ['label', 'name', 'title']) ?? pickString(source, ['metricId', 'metric_id']) ?? `指标 ${index + 1}`
  const percent = pickNumber(source, [
    'percent',
    'usedPercent',
    'used_percent',
    'progress',
    'usedPercentage',
  ])
  const balanceValue = pick(source, ['balance', 'balanceValue', 'balance_value'])
  const balance = typeof balanceValue === 'number' ? balanceValue : pickNumber(source, ['balance', 'balanceValue', 'balance_value'])
  const numericValue = pick(source, ['value', 'rawValue', 'raw_value', 'count'])
  const value =
    typeof numericValue === 'string' || typeof numericValue === 'number' ? numericValue : null
  const explicitSemantic = pickString(source, ['semantic', 'metricType', 'metric_type'])
  const semantic =
    explicitSemantic ??
    (percent !== null ? 'usedQuota' : balance !== null ? 'balance' : value !== null ? 'value' : 'status')

  return {
    id,
    label,
    semantic,
    percent,
    balance,
    value,
    currency: pickString(source, ['currency', 'unit']),
    resetAt: pickTimestamp(source, ['resetAt', 'reset_at', 'resetsAt', 'resets_at']),
    resetInSeconds: pickNumber(source, ['resetInSeconds', 'reset_in_seconds', 'resetIn']),
    detail: pickString(source, ['detail', 'statusText', 'status_text', 'subtitle']),
    tone: normalizeTone(pickString(source, ['tone', 'level']), percent),
  }
}

function normalizeMetrics(source: RecordLike): UsageMetric[] {
  const raw = parseMaybeJson(pick(source, ['metrics', 'metricsJson', 'metrics_json']))
  if (!Array.isArray(raw)) return []
  return raw.map((entry, index) => normalizeMetric(entry, index))
}

function normalizeMetadata(source: RecordLike): Record<string, unknown> {
  const raw = parseMaybeJson(pick(source, ['metadata', 'metadataJson', 'metadata_json']))
  return isRecord(raw) ? raw : {}
}

export function inferKind(source: RecordLike, metrics: UsageMetric[]): AccountKind {
  const explicit = pickString(source, ['kind', 'accountKind', 'account_kind'])
  if (explicit === 'balance' || explicit === 'valueGrid') return explicit
  if (explicit === 'progress') return 'progress'

  const percentCount = metrics.filter(
    (metric) => metric.percent !== null && metric.percent !== undefined,
  ).length
  const valueCount = metrics.filter((metric) => metric.semantic === 'value').length

  // 有百分比窗口时优先按窗口卡归类：OpenDesign 等「窗口 + 余额同卡」的 periodic 凭证
  // 若落入 balance 分支，AccountCard 会跳过全部 percent 窗口只显示余额。
  // 纯余额账户（DeepSeek / MiniMax 按量 / 小米与阶跃 API）由显式 kind=balance 命中，
  // 无显式 kind 时仅在没有任何 percent 指标时才走 balance 兜底。
  if (percentCount > 0) {
    return valueCount > 0 && percentCount <= 1 ? 'valueGrid' : 'progress'
  }
  if (metrics.some((metric) => metric.semantic === 'balance') || pick(source, ['balance'])) {
    return 'balance'
  }
  if (valueCount > 0) return 'valueGrid'
  return 'progress'
}

function normalizeBalance(source: RecordLike): AccountBalance | null {
  const raw = pick(source, ['balance', 'balanceInfo', 'balance_info'])
  let amount: number | null = null
  let currency: string | null = null
  let composition: string | null = null
  let estimatedRemainingDays: number | null = null

  if (isRecord(raw)) {
    amount = pickNumber(raw, ['amount', 'value', 'total'])
    currency = pickString(raw, ['currency', 'unit'])
    composition = pickString(raw, ['composition', 'breakdown', 'detail'])
    estimatedRemainingDays = pickNumber(raw, [
      'estimatedRemainingDays',
      'etaDays',
      'estimated_remaining_days',
    ])
  } else if (typeof raw === 'number') {
    amount = raw
  } else if (typeof raw === 'string' && raw.trim() !== '' && Number.isFinite(Number(raw))) {
    amount = Number(raw)
  }

  if (amount === null) {
    const balanceMetric = normalizeMetrics(source).find(
      (metric) => metric.semantic === 'balance' && metric.balance !== null && metric.balance !== undefined,
    )
    if (balanceMetric) {
      amount = balanceMetric.balance ?? null
      currency = balanceMetric.currency ?? null
      composition = balanceMetric.detail ?? null
    }
  }

  if (amount === null) return null
  return {
    amount,
    currency: currency ?? pickString(source, ['balanceCurrency', 'balance_currency', 'currency']) ?? 'CNY',
    composition:
      composition ?? pickString(source, ['balanceComposition', 'balance_composition', 'composition']),
    estimatedRemainingDays:
      estimatedRemainingDays ??
      pickNumber(source, ['estimatedRemainingDays', 'etaDays', 'estimated_remaining_days']),
  }
}

function normalizeAccount(raw: unknown): AccountSummary | null {
  if (!isRecord(raw)) return null
  const snapshotRaw = parseMaybeJson(pick(raw, ['snapshot', 'latestSnapshot', 'latest_snapshot']))
  const source: RecordLike = isRecord(snapshotRaw) ? { ...snapshotRaw, ...raw } : raw
  const id = pickString(source, ['id', 'credentialId', 'credential_id'])
  if (!id) return null

  const metrics = normalizeMetrics(source)
  const enabled = pickBoolean(source, ['enabled', 'isEnabled', 'is_enabled']) ?? true
  const rawHealthStatus = normalizeHealth(
    pickString(source, ['healthStatus', 'health_status', 'status', 'health']),
  )
  const healthStatus = !enabled && rawHealthStatus === 'stale' ? 'disabled' : rawHealthStatus
  const allowedModelsRaw = parseMaybeJson(
    pick(source, ['allowedModels', 'allowed_models', 'allowedModelsJson', 'allowed_models_json']),
  )
  const allowedModels = Array.isArray(allowedModelsRaw)
    ? allowedModelsRaw.filter((model): model is string => typeof model === 'string')
    : []

  const refreshIntervalSecDirect = pickNumber(source, ['refreshIntervalSec', 'refresh_interval_sec'])
  const refreshIntervalMinutes = pickNumber(source, [
    'refreshIntervalMinutes',
    'refresh_interval_minutes',
    'refreshMinutes',
    'refresh_minutes',
  ])
  const refreshIntervalSec =
    refreshIntervalSecDirect ?? (refreshIntervalMinutes !== null ? refreshIntervalMinutes * 60 : null)

  const keySuffix = pickString(source, ['keySuffix', 'key_suffix'])
  const keyMasked =
    pickString(source, ['keyMasked', 'key_masked', 'secretMasked', 'secret_masked', 'maskedKey', 'masked_key']) ??
    (keySuffix ? `****${keySuffix.replace(/^\*+/, '')}` : null)

  return {
    id,
    name: pickString(source, ['name', 'displayName', 'display_name']) ?? id.slice(0, 8),
    providerId:
      pickString(source, ['providerId', 'provider_id', 'provider']) ?? 'unknown',
    providerName: pickString(source, ['providerName', 'provider_name']),
    credentialKind: pickString(source, ['credentialKind', 'credential_kind']),
    kind: inferKind(source, metrics),
    healthStatus,
    subtitle: pickString(source, ['subtitle']),
    planName: pickString(source, ['planName', 'plan_name']),
    statusText: pickString(source, ['statusText', 'status_text']),
    keyMasked,
    metadata: normalizeMetadata(source),
    metrics,
    balance: normalizeBalance(source),
    fetchedAt: pickTimestamp(source, ['fetchedAt', 'fetched_at', 'lastSuccessAt', 'last_success_at']),
    refreshIntervalSec,
    cooldownUntil: pickTimestamp(source, ['cooldownUntil', 'cooldown_until', 'backoffUntil', 'backoff_until']),
    autoPaused: pickBoolean(source, ['autoPaused', 'auto_paused']) ?? false,
    pauseReason: pickString(source, ['pauseReason', 'pause_reason']),
    lastError: pickString(source, ['lastError', 'last_error', 'errorMessage', 'error_message']),
    uptime24h: pickNumber(source, ['uptime24h', 'uptime_24h', 'availability24h']),
    allowedModels,
    subscriptionEndAt: pickTimestamp(source, [
      'subscriptionEndAt',
      'subscription_end_at',
      'expiresAt',
      'expires_at',
    ]),
    enabled,
    sortOrder: pickNumber(source, ['sortOrder', 'sort_order']),
    stale: healthStatus === 'disabled' ? false : (pickBoolean(source, ['stale']) ?? healthStatus === 'stale'),
  }
}

export function normalizeSummary(raw: unknown): SummaryResponse {
  const root = isRecord(raw) ? raw : {}
  let payload = unwrapData(root)
  if (payload === root) {
    const summary = parseMaybeJson(root.summary)
    if (isRecord(summary) && (Array.isArray(summary.accounts) || Array.isArray(summary.items))) {
      payload = summary
    }
  }

  const accountsRaw = parseMaybeJson(
    pick(payload, ['accounts', 'items', 'credentials']) ?? pick(root, ['accounts', 'items']),
  )
  const accounts = Array.isArray(accountsRaw)
    ? accountsRaw
        .map(normalizeAccount)
        .filter((account): account is AccountSummary => account !== null)
    : []

  accounts.sort((a, b) => {
    const orderA = a.sortOrder ?? Number.MAX_SAFE_INTEGER
    const orderB = b.sortOrder ?? Number.MAX_SAFE_INTEGER
    return orderA - orderB
  })

  const kpiSource = isRecord(payload.kpis)
    ? payload.kpis
    : isRecord(payload.stats)
      ? payload.stats
      : isRecord(root.kpis)
        ? root.kpis
        : payload

  const balancesRaw = parseMaybeJson(pick(kpiSource, ['balances', 'balanceTotals', 'balance_totals']))
  const balances: SummaryBalance[] = Array.isArray(balancesRaw)
    ? balancesRaw
        .map((entry) => {
          if (!isRecord(entry)) return null
          const amount = pickNumber(entry, ['amount', 'value', 'total'])
          const currency = pickString(entry, ['currency', 'unit'])
          if (amount === null || !currency) return null
          return { amount, currency }
        })
        .filter((entry): entry is SummaryBalance => entry !== null)
    : []

  const warning = pickNumber(kpiSource, ['warning'])
  const critical = pickNumber(kpiSource, ['critical'])
  const stale = pickNumber(kpiSource, ['stale'])
  const healthAlertTotal =
    warning !== null || critical !== null || stale !== null
      ? (warning ?? 0) + (critical ?? 0) + (stale ?? 0)
      : null

  const kpis: SummaryKpis = {
    totalAccounts:
      pickNumber(kpiSource, ['totalAccounts', 'total_accounts', 'total']) ?? accounts.length,
    enabledAccounts:
      pickNumber(kpiSource, ['enabledAccounts', 'enabled_accounts', 'enabled']) ??
      accounts.filter((account) => account.enabled !== false).length,
    alertCount:
      pickNumber(kpiSource, ['alertCount', 'alert_count', 'alerts']) ?? healthAlertTotal,
    activeAlerts:
      pickNumber(kpiSource, ['activeAlerts', 'active_alerts', 'unreadAlerts', 'unread_alerts']) ?? 0,
    alertHistoryCount: pickNumber(kpiSource, ['alertHistoryCount', 'alert_history_count']) ?? 0,
    latestAlertId: pickNumber(kpiSource, ['latestAlertId', 'latest_alert_id']) ?? 0,
    balances,
    cacheHitRate: pickNumber(kpiSource, ['cacheHitRate', 'cache_hit_rate', 'cacheHitRatio']),
    syncSuccessRate24h: pickNumber(kpiSource, ['syncSuccessRate24h', 'sync_success_rate_24h']),
    syncTotal24h: pickNumber(kpiSource, ['syncTotal24h', 'sync_total_24h']) ?? 0,
    syncFailed24h: pickNumber(kpiSource, ['syncFailed24h', 'sync_failed_24h']) ?? 0,
    lastSyncAt:
      pickTimestamp(kpiSource, [
        'lastSyncAt',
        'last_sync_at',
        'lastRefreshAt',
        'last_refresh_at',
      ]) ??
      pickTimestamp(payload, ['refreshedAt', 'refreshed_at', 'cachedAt', 'cached_at']),
    nextRefreshAt: pickTimestamp(kpiSource, [
      'nextRefreshAt',
      'next_refresh_at',
      'nextSyncAt',
      'next_sync_at',
    ]),
    upstreamCallsSavedToday: pickNumber(kpiSource, [
      'upstreamCallsSavedToday',
      'upstream_calls_saved_today',
    ]),
  }

  const settingsRaw = parseMaybeJson(pick(payload, ['settings', 'appSettings', 'app_settings']))
  const settings = isRecord(settingsRaw) ? normalizeSettings(settingsRaw) : undefined

  return {
    version: pickString(payload, ['version', 'appVersion', 'app_version']) ?? pickString(root, ['version']) ?? undefined,
    cachedAt: pickTimestamp(payload, ['cachedAt', 'cached_at', 'generatedAt', 'generated_at']),
    generatedAt: pickTimestamp(payload, ['generatedAt', 'generated_at']),
    settings: settings && Object.keys(settings).length > 0 ? settings : undefined,
    kpis,
    accounts,
  }
}

/** Accepts the summary settings block and the future standalone settings shape. */
export function normalizeSettings(raw: unknown): Partial<AppSettings> {
  const root = isRecord(raw) ? raw : {}
  const payload = isRecord(root.settings) ? root.settings : root
  const themeCandidate = payload.theme ?? payload.themeId ?? payload.appTheme ?? payload.app_theme
  const appearanceCandidate =
    payload.appearance ?? payload.mode ?? payload.colorMode ?? payload.color_mode
  const densityCandidate = payload.density ?? payload.usageCardDensity ?? payload.usage_card_density
  const materialCandidate =
    payload.backgroundMaterial ??
    payload.background_material ??
    payload.headerDecoration ??
    payload.header_decoration
  const settings: Partial<AppSettings> = {}
  if (isThemeId(themeCandidate)) settings.theme = themeCandidate
  const normalizedAppearance = appearanceCandidate === 'auto' ? 'system' : appearanceCandidate
  if (isAppearance(normalizedAppearance)) settings.appearance = normalizedAppearance
  if (isDensity(densityCandidate)) settings.density = densityCandidate
  const normalizedMaterial = normalizeBackgroundMaterial(materialCandidate)
  if (normalizedMaterial) settings.backgroundMaterial = normalizedMaterial
  return settings
}

function normalizeCredentialMetadata(raw: unknown): Record<string, string> {
  const value = parseMaybeJson(raw)
  if (!isRecord(value)) return {}
  const metadata: Record<string, string> = {}
  for (const [key, entry] of Object.entries(value)) {
    if (typeof entry === 'string') metadata[key] = entry
    else if (typeof entry === 'number' && Number.isFinite(entry)) metadata[key] = String(entry)
    else if (typeof entry === 'boolean') metadata[key] = String(entry)
  }
  return metadata
}

/** One admin credential DTO; null when the payload has no usable id. */
export function normalizeCredential(raw: unknown): Credential | null {
  if (!isRecord(raw)) return null
  const id = pickString(raw, ['id', 'credentialId', 'credential_id'])
  if (!id) return null
  return {
    id,
    name: pickString(raw, ['name']) ?? id,
    providerId: pickString(raw, ['providerId', 'provider_id', 'providerID']) ?? '',
    credentialKind: pickString(raw, ['credentialKind', 'credential_kind']) ?? '',
    keySuffix: pickString(raw, ['keySuffix', 'key_suffix']) ?? '',
    maskedSecret: pickString(raw, [
      'maskedSecret',
      'masked_secret',
      'secretMasked',
      'secret_masked',
    ]) ?? '',
    metadata: normalizeCredentialMetadata(raw.metadata),
    sortOrder: pickNumber(raw, ['sortOrder', 'sort_order']) ?? 0,
    enabled: pickBoolean(raw, ['enabled', 'isEnabled', 'is_enabled']) ?? true,
    autoPaused: pickBoolean(raw, ['autoPaused', 'auto_paused']) ?? false,
    pauseReason: pickString(raw, ['pauseReason', 'pause_reason']) ?? '',
    refreshIntervalSec: pickNumber(raw, ['refreshIntervalSec', 'refresh_interval_sec']) ?? 300,
    createdAt: pickNumber(raw, ['createdAt', 'created_at']) ?? 0,
    updatedAt: pickNumber(raw, ['updatedAt', 'updated_at']) ?? 0,
  }
}

/** GET /api/v1/credentials response, ordered like the backend list. */
export function normalizeCredentials(raw: unknown): Credential[] {
  const root = isRecord(raw) ? raw : {}
  const payload = unwrapData(root)
  const listRaw =
    parseMaybeJson(pick(payload, ['credentials', 'items']) ?? pick(root, ['credentials', 'items'])) ??
    (Array.isArray(raw) ? raw : undefined)
  if (!Array.isArray(listRaw)) return []
  return listRaw
    .map(normalizeCredential)
    .filter((credential): credential is Credential => credential !== null)
    .sort(
      (a, b) =>
        a.sortOrder - b.sortOrder ||
        a.createdAt - b.createdAt ||
        a.id.localeCompare(b.id),
    )
}

/** POST /api/v1/credentials/{id}/test outcome. */
export function normalizeCredentialTestResult(raw: unknown): CredentialTestResult {
  const source = isRecord(raw) ? raw : {}
  return {
    status: pickString(source, ['status']) ?? 'error',
    message: pickString(source, ['message']),
    providerId: pickString(source, ['providerId', 'provider_id']) ?? undefined,
    retryAfterSeconds: pickNumber(source, ['retryAfterSeconds', 'retry_after_seconds']),
  }
}

function normalizeAccountEvents(raw: unknown): AccountEvent[] {
  const parsed = parseMaybeJson(raw)
  if (!Array.isArray(parsed)) return []
  return parsed
    .flatMap((entry, index): AccountEvent[] => {
      if (!isRecord(entry)) return []
      const timestamp = pickNumber(entry, ['timestamp', 'createdAt', 'created_at', 'at']) ?? 0
      return [
        {
          id: pickString(entry, ['id']) ?? `event-${index}`,
          kind: pickString(entry, ['kind', 'type']) ?? 'error',
          severity: pickString(entry, ['severity', 'level']) ?? 'info',
          status: pickString(entry, ['status']) ?? '',
          title: pickString(entry, ['title', 'name']) ?? '状态事件',
          detail: pickString(entry, ['detail', 'message']) ?? '',
          timestamp,
        },
      ]
    })
    .sort((a, b) => b.timestamp - a.timestamp)
}

export function normalizeAccountDetail(raw: unknown): AccountDetail | null {
  const root = isRecord(raw) ? raw : {}
  const payload = unwrapData(root)
  const accountRaw =
    parseMaybeJson(pick(payload, ['account'])) ??
    parseMaybeJson(pick(root, ['account'])) ??
    payload
  const account = normalizeAccount(accountRaw)
  if (!account) return null
  const rawRecord = isRecord(accountRaw) ? accountRaw : payload
  const eventsRaw =
    pick(rawRecord, ['recentEvents', 'recent_events']) ??
    pick(payload, ['recentEvents', 'recent_events'])
  return {
    ...account,
    recentEvents: normalizeAccountEvents(eventsRaw),
  }
}

export function normalizeEmbedPolicy(raw: unknown): EmbedPolicy {
  const root = isRecord(raw) ? raw : {}
  const payload = unwrapData(root)
  return {
    enabled: pickBoolean(payload, ['enabled']) ?? false,
    requireToken: pickBoolean(payload, ['requireToken', 'require_token']) ?? false,
    forceHideBalance: pickBoolean(payload, ['forceHideBalance', 'force_hide_balance']) ?? true,
    frameAncestors: pickString(payload, ['frameAncestors', 'frame_ancestors']) ?? "'self'",
  }
}

function normalizePreviewEntry(raw: unknown, index: number): BackupPreviewEntry {
  if (typeof raw === 'string') {
    return { id: raw, name: raw, providerId: null, credentialKind: null, reason: null }
  }
  const source = isRecord(raw) ? raw : {}
  return {
    id: pickString(source, ['id', 'credentialId', 'credential_id']) ?? `entry-${index}`,
    name: pickString(source, ['name', 'displayName', 'display_name']),
    providerId: pickString(source, ['providerId', 'provider_id', 'providerID']),
    credentialKind: pickString(source, ['credentialKind', 'credential_kind']),
    reason: pickString(source, ['reason', 'message', 'error', 'conflictReason', 'conflict_reason']),
  }
}

function previewEntries(value: unknown): BackupPreviewEntry[] {
  const parsed = parseMaybeJson(value)
  if (!Array.isArray(parsed)) return []
  return parsed.map(normalizePreviewEntry)
}

function countOf(raw: unknown, entries: BackupPreviewEntry[]): number {
  if (typeof raw === 'number' && Number.isFinite(raw)) return raw
  if (isRecord(raw)) {
    const nested = pickNumber(raw, ['count', 'total'])
    if (nested !== null) return nested
  }
  return entries.length
}

export function normalizeBackupPreview(raw: unknown): BackupPreview {
  const root = isRecord(raw) ? raw : {}
  const payload = unwrapData(root)
  const addedRaw = pick(payload, ['added', 'addedCredentials', 'added_credentials', 'new'])
  const updatedRaw = pick(payload, ['updated', 'updatedCredentials', 'updated_credentials'])
  const conflictsRaw = pick(payload, ['conflicts', 'conflict', 'errors'])
  const added = previewEntries(addedRaw)
  const updated = previewEntries(updatedRaw)
  const conflicts = previewEntries(conflictsRaw)
  const addedCount = countOf(addedRaw, added)
  const updatedCount = countOf(updatedRaw, updated)
  const conflictCount = countOf(conflictsRaw, conflicts)
  const settings = parseMaybeJson(pick(payload, ['settings']))

  return {
    schemaVersion: pickNumber(payload, ['schemaVersion', 'schema_version']),
    exportedAt: pickString(payload, ['exportedAt', 'exported_at']),
    added,
    updated,
    conflicts,
    counts: {
      added: addedCount,
      updated: updatedCount,
      conflicts: conflictCount,
      total:
        pickNumber(payload, ['total', 'totalCount', 'total_count']) ??
        addedCount + updatedCount + conflictCount,
    },
    settings: isRecord(settings) ? settings : null,
  }
}

export function normalizeBackupImportResult(raw: unknown): BackupImportResult {
  const root = isRecord(raw) ? raw : {}
  const payload = unwrapData(root)
  const addedRaw = pick(payload, ['added'])
  const updatedRaw = pick(payload, ['updated'])
  const conflictsRaw = pick(payload, ['conflicts'])
  const added = countOf(addedRaw, previewEntries(addedRaw))
  const updated = countOf(updatedRaw, previewEntries(updatedRaw))
  const conflicts = countOf(conflictsRaw, previewEntries(conflictsRaw))
  const settingsRaw = parseMaybeJson(pick(payload, ['settings']))
  const settings = isRecord(settingsRaw) ? normalizeSettings(settingsRaw) : undefined
  return {
    imported: pickNumber(payload, ['imported', 'importedCount', 'imported_count']) ?? added + updated,
    added,
    updated,
    conflicts,
    settings: settings && Object.keys(settings).length > 0 ? settings : undefined,
  }
}

function normalizeTransferAction(value: unknown): TransferImportAction {
  return value === 'add' || value === 'update' || value === 'conflict' || value === 'skip'
    ? value
    : 'skip'
}

function normalizeTransferCredential(value: unknown): TransferPullCredential {
  const record = isRecord(value) ? value : {}
  return {
    credentialId: pickString(record, ['credentialId', 'credential_id', 'id']) ?? '',
    name: pickString(record, ['name']) ?? '',
    providerId: pickString(record, ['providerId', 'provider_id']) ?? '',
    credentialKind: pickString(record, ['credentialKind', 'credential_kind']) ?? '',
    action: normalizeTransferAction(pick(record, ['action'])),
    reason: pickString(record, ['reason']),
  }
}

export function normalizeTransferPullPreview(raw: unknown): TransferPullPreview {
  const root = isRecord(raw) ? raw : {}
  const payload = unwrapData(root)
  const summarySource = pick(payload, ['summary'])
  const summary = isRecord(summarySource) ? summarySource : {}
  const credentialsRaw = pick(summary, ['credentials'])
  const credentials = Array.isArray(credentialsRaw)
    ? credentialsRaw.map(normalizeTransferCredential)
    : []
  return {
    sessionId: pickString(payload, ['sessionId', 'session_id', 'sessionID']) ?? '',
    confirmCode: pickString(payload, ['confirmCode', 'confirm_code']) ?? '',
    expiresAt: pickString(payload, ['expiresAt', 'expires_at']) ?? '',
    summary: {
      total: pickNumber(summary, ['total']) ?? credentials.length,
      importable: pickNumber(summary, ['importable']) ?? credentials.length,
      added: pickNumber(summary, ['added']) ?? 0,
      updated: pickNumber(summary, ['updated']) ?? 0,
      conflicts: pickNumber(summary, ['conflicts']) ?? 0,
      skipped: pickNumber(summary, ['skipped']) ?? 0,
      skippedWithoutSecret: pickNumber(summary, ['skippedWithoutSecret', 'skipped_without_secret']) ?? 0,
      credentials,
    },
  }
}

export function normalizeTransferPullResult(raw: unknown): TransferPullResult {
  const root = isRecord(raw) ? raw : {}
  const payload = unwrapData(root)
  const added = pickNumber(payload, ['added']) ?? 0
  const updated = pickNumber(payload, ['updated']) ?? 0
  return {
    imported: pickNumber(payload, ['imported']) ?? added + updated,
    added,
    updated,
    conflicts: pickNumber(payload, ['conflicts']) ?? 0,
    skipped: pickNumber(payload, ['skipped']) ?? 0,
    skippedWithoutSecret:
      pickNumber(payload, ['skippedWithoutSecret', 'skipped_without_secret']) ?? 0,
  }
}

export function normalizeRefresh(raw: unknown): RefreshResponse {
  const root = isRecord(raw) ? raw : {}
  const payload = unwrapData(root)
  return {
    accepted: pickBoolean(payload, ['accepted', 'ok', 'success']) ?? false,
    reason: pickString(payload, ['reason']),
    cooldownRemainingSeconds:
      pickNumber(payload, [
        'cooldownRemainingSeconds',
        'cooldown_remaining_seconds',
        'retryAfterSeconds',
        'retry_after_seconds',
      ]) ?? null,
  }
}

export function normalizeRole(value: unknown): WorkspaceRole {
  const normalized = typeof value === 'string' ? value.trim().toLowerCase() : ''
  if (normalized === 'owner' || normalized === 'admin' || normalized === 'member') {
    return normalized
  }
  return 'viewer'
}

export function normalizeSessionUser(raw: unknown): SessionUser | null {
  if (!isRecord(raw)) return null
  const username = pickString(raw, ['username', 'userName'])
  const id = pickString(raw, ['id', 'userId', 'user_id']) ?? username
  if (!id || !username) return null
  return {
    id,
    username,
    displayName: pickString(raw, ['displayName', 'display_name', 'displayname']) ?? '',
    isInstanceAdmin:
      pickBoolean(raw, ['isInstanceAdmin', 'is_instance_admin', 'instanceAdmin', 'admin']) ?? false,
  }
}

export function normalizeWorkspaceSummary(raw: unknown): WorkspaceSummary | null {
  if (!isRecord(raw)) return null
  const id = pickString(raw, ['id', 'workspaceId', 'workspace_id'])
  if (!id) return null
  return {
    id,
    name: pickString(raw, ['name', 'workspaceName', 'workspace_name']) ?? id,
    role: normalizeRole(pick(raw, ['role', 'workspaceRole', 'workspace_role'])),
  }
}

export function normalizeSession(raw: unknown): SessionInfo {
  const root = isRecord(raw) ? raw : {}
  const payload = unwrapData(root)
  const explicit = pickBoolean(payload, ['authenticated', 'loggedIn', 'logged_in'])
  const ok = pickBoolean(payload, ['ok', 'success'])
  const initialized =
    pickBoolean(payload, ['initialized', 'passwordInitialized', 'password_initialized']) ?? undefined
  const setupRequired =
    pickBoolean(payload, ['setupRequired', 'setup_required', 'needsSetup', 'needs_setup']) ?? undefined
  const authenticated = explicit ?? (ok === true && setupRequired !== true)
  const user = normalizeSessionUser(pick(payload, ['user', 'currentUser', 'current_user']))
  const workspace = normalizeWorkspaceSummary(
    pick(payload, ['workspace', 'currentWorkspace', 'current_workspace']),
  )
  const rawWorkspaces = pick(payload, ['workspaces', 'workspaceList', 'workspace_list'])
  let workspaces: WorkspaceSummary[] | undefined
  if (Array.isArray(rawWorkspaces)) {
    workspaces = rawWorkspaces
      .map((entry) => normalizeWorkspaceSummary(entry))
      .filter((entry): entry is WorkspaceSummary => entry !== null)
  }
  if ((!workspaces || workspaces.length === 0) && workspace) workspaces = [workspace]
  return {
    authenticated,
    initialized,
    setupRequired,
    mock: pickBoolean(payload, ['mock', 'demo']) ?? undefined,
    version: pickString(payload, ['version', 'appVersion', 'app_version']) ?? pickString(root, ['version']) ?? undefined,
    user: authenticated ? user : null,
    workspace: authenticated ? workspace : null,
    workspaces: authenticated ? (workspaces ?? []) : [],
  }
}

export function normalizeAdminUser(raw: unknown): AdminUser | null {
  if (!isRecord(raw)) return null
  const envelope = unwrapData(raw)
  const inner = isRecord(envelope.user) ? envelope.user : envelope
  const username = pickString(inner, ['username', 'userName'])
  const id = pickString(inner, ['id', 'userId', 'user_id']) ?? username
  if (!id || !username) return null
  return {
    id,
    username,
    displayName: pickString(inner, ['displayName', 'display_name', 'displayname']) ?? '',
    isInstanceAdmin:
      pickBoolean(inner, ['isInstanceAdmin', 'is_instance_admin', 'instanceAdmin']) ?? false,
    isDisabled: pickBoolean(inner, ['isDisabled', 'is_disabled', 'disabled']) ?? false,
    createdAt: pickNumber(inner, ['createdAt', 'created_at']) ?? 0,
    lastLoginAt: pickNumber(inner, ['lastLoginAt', 'last_login_at']) ?? null,
  }
}

export function normalizeAdminUsers(raw: unknown): AdminUser[] {
  const payload = unwrapData(raw)
  const list = Array.isArray(payload.users)
    ? payload.users
    : Array.isArray(raw)
      ? raw
      : []
  return list
    .map((entry) => normalizeAdminUser(entry))
    .filter((entry): entry is AdminUser => entry !== null)
}

export function normalizeWorkspaceMember(raw: unknown): WorkspaceMember | null {
  if (!isRecord(raw)) return null
  const envelope = unwrapData(raw)
  const inner = isRecord(envelope.member) ? envelope.member : envelope
  const username = pickString(inner, ['username', 'userName'])
  const userId = pickString(inner, ['userId', 'user_id', 'id']) ?? username
  if (!userId || !username) return null
  return {
    userId,
    username,
    displayName: pickString(inner, ['displayName', 'display_name', 'displayname']) ?? '',
    role: normalizeRole(pick(inner, ['role'])),
  }
}

export function normalizeWorkspaceMembers(raw: unknown): WorkspaceMember[] {
  const payload = unwrapData(raw)
  const list = Array.isArray(payload.members)
    ? payload.members
    : Array.isArray(raw)
      ? raw
      : []
  return list
    .map((entry) => normalizeWorkspaceMember(entry))
    .filter((entry): entry is WorkspaceMember => entry !== null)
}

export function normalizeVersionInfo(raw: unknown): VersionInfo {
  const root = isRecord(raw) ? raw : {}
  const payload = unwrapData(root)
  const current = pickString(payload, ['current', 'version', 'appVersion', 'app_version']) ?? ''
  const latest = pickString(payload, ['latest', 'latestVersion', 'latest_version'])
  return {
    current,
    latest,
    updateAvailable: pickBoolean(payload, ['updateAvailable', 'update_available']) ?? false,
    image: pickString(payload, ['image', 'repository']) ?? undefined,
  }
}

export function normalizeBackupMode(value: unknown): BackupMode {
  return value === 'overwrite' ? 'overwrite' : 'merge'
}

export function normalizeTrendRange(value: unknown): TrendRange {
  return value === '7d' || value === '30d' || value === '90d' ? value : '24h'
}

function normalizeTrendAccount(raw: unknown): TrendAccount | null {
  if (!isRecord(raw)) return null
  const id = pickString(raw, ['id', 'credentialId', 'credential_id'])
  if (!id) return null
  return {
    id,
    name: pickString(raw, ['name', 'displayName', 'display_name']) ?? id.slice(0, 8),
    providerId: pickString(raw, ['providerId', 'provider_id', 'provider']) ?? 'unknown',
    healthStatus: normalizeHealth(pickString(raw, ['healthStatus', 'health_status', 'status'])),
    kind: pickString(raw, ['kind']) ?? '',
  }
}

function normalizeTrendMetric(raw: unknown): TrendMetric | null {
  if (!isRecord(raw)) return null
  const id = pickString(raw, ['id', 'metricId', 'metric_id'])
  if (!id) return null
  return {
    id,
    label: pickString(raw, ['label', 'name']) ?? id,
    semantic: pickString(raw, ['semantic', 'metricType', 'metric_type']) ?? 'usedQuota',
    usedPercent: pickNumber(raw, ['usedPercent', 'used_percent', 'percent']),
    balanceValue: pickNumber(raw, ['balanceValue', 'balance_value', 'balance']),
    value: pickNumber(raw, ['value', 'rawValue', 'raw_value']),
    currency: pickString(raw, ['currency', 'unit']) ?? '',
    resetAt: pickNumber(raw, ['resetAt', 'reset_at', 'resetsAt', 'resets_at']),
  }
}

function normalizeTrendPoints(raw: unknown): TrendPoint[] {
  const parsed = parseMaybeJson(raw)
  if (!Array.isArray(parsed)) return []
  const points: TrendPoint[] = []
  for (const entry of parsed) {
    if (!isRecord(entry)) continue
    const t = pickNumber(entry, ['t', 'timestamp', 'sampledAt', 'sampled_at', 'time'])
    if (t === null) continue
    points.push({
      t,
      percent: pickNumber(entry, ['percent', 'usedPercent', 'used_percent']),
      minPercent: pickNumber(entry, ['minPercent', 'min_percent']),
      maxPercent: pickNumber(entry, ['maxPercent', 'max_percent']),
      balance: pickNumber(entry, ['balance', 'balanceValue', 'balance_value', 'closeBalance', 'close_balance']),
      minBalance: pickNumber(entry, ['minBalance', 'min_balance']),
      maxBalance: pickNumber(entry, ['maxBalance', 'max_balance']),
      count: pickNumber(entry, ['count', 'samples', 'sampleCount', 'sample_count']) ?? 0,
    })
  }
  return points.sort((a, b) => a.t - b.t)
}

function normalizeReferenceLines(raw: unknown): TrendReferenceLine[] {
  const parsed = parseMaybeJson(raw)
  if (!Array.isArray(parsed)) return []
  return parsed.flatMap((entry) => {
    if (!isRecord(entry)) return []
    const value = pickNumber(entry, ['value', 'threshold', 'percent'])
    if (value === null) return []
    return [{ value, label: pickString(entry, ['label', 'name']) ?? `${value}%` }]
  })
}

function normalizeTrendEta(raw: unknown): TrendEta | null {
  if (!isRecord(raw)) return null
  return {
    dailyBurn: pickNumber(raw, ['dailyBurn', 'daily_burn']) ?? 0,
    estimatedRemainingDays: pickNumber(raw, [
      'estimatedRemainingDays',
      'estimated_remaining_days',
      'etaDays',
    ]),
    currentBalance: pickNumber(raw, ['currentBalance', 'current_balance', 'balance']),
    currency: pickString(raw, ['currency', 'unit']) ?? '',
    rechargeDelta7d: pickNumber(raw, ['rechargeDelta7d', 'recharge_delta_7d']) ?? 0,
    consumed7d: pickNumber(raw, ['consumed7d', 'consumed_7d']) ?? 0,
  }
}

function normalizeDailyBurn(raw: unknown): TrendDailyBurn[] {
  const parsed = parseMaybeJson(raw)
  if (!Array.isArray(parsed)) return []
  return parsed.flatMap((entry) => {
    if (!isRecord(entry)) return []
    const dayStart = pickNumber(entry, ['dayStart', 'day_start', 't'])
    if (dayStart === null) return []
    return [{
      dayStart,
      consumed: pickNumber(entry, ['consumed', 'consumedAmount', 'consumed_amount']) ?? 0,
      recharge: pickNumber(entry, ['recharge', 'rechargeDelta', 'recharge_delta']) ?? 0,
    }]
  })
}

function normalizeTrendUptime(raw: unknown): TrendUptime {
  const source = isRecord(raw) ? raw : {}
  const rawRatio = pickNumber(source, ['ratio', 'uptime', 'uptime24h'])
  return {
    ratio: rawRatio === null ? null : rawRatio > 1 ? rawRatio / 100 : rawRatio,
    successes: pickNumber(source, ['successes', 'success']) ?? 0,
    attempts: pickNumber(source, ['attempts', 'total']) ?? 0,
    windowHours: pickNumber(source, ['windowHours', 'window_hours']) ?? 24,
  }
}

function normalizeTrendAnomalies(raw: unknown): TrendAnomaly[] {
  const parsed = parseMaybeJson(raw)
  if (!Array.isArray(parsed)) return []
  return parsed.flatMap((entry) => {
    if (!isRecord(entry)) return []
    const at = pickNumber(entry, ['at', 'createdAt', 'created_at'])
    if (at === null) return []
    return [{
      at,
      status: pickString(entry, ['status', 'reason']) ?? 'error',
      httpStatus: pickNumber(entry, ['httpStatus', 'http_status']),
    }]
  })
}

function normalizeCompareRows(raw: unknown): TrendCompareRow[] {
  const parsed = parseMaybeJson(raw)
  if (!Array.isArray(parsed)) return []
  return parsed.flatMap((entry) => {
    if (!isRecord(entry)) return []
    const accountId = pickString(entry, ['accountId', 'account_id', 'id'])
    if (!accountId) return []
    return [{
      accountId,
      name: pickString(entry, ['name', 'displayName', 'display_name']) ?? accountId.slice(0, 8),
      providerId: pickString(entry, ['providerId', 'provider_id', 'provider']) ?? 'unknown',
      healthStatus: normalizeHealth(pickString(entry, ['healthStatus', 'health_status', 'status'])),
      metricId: pickString(entry, ['metricId', 'metric_id']) ?? '',
      metricLabel: pickString(entry, ['metricLabel', 'metric_label', 'label']) ?? '',
      semantic: pickString(entry, ['semantic', 'metricType']) ?? 'usedQuota',
      percent: pickNumber(entry, ['percent', 'usedPercent', 'used_percent']),
      balance: pickNumber(entry, ['balance', 'balanceValue', 'balance_value']),
      currency: pickString(entry, ['currency', 'unit']) ?? '',
      uptime24h: pickNumber(entry, ['uptime24h', 'uptime_24h', 'ratio']),
    }]
  })
}

function normalizeAccountSeriesList(raw: unknown): TrendAccountSeries[] {
  const parsed = parseMaybeJson(raw)
  if (!Array.isArray(parsed)) return []
  const items: TrendAccountSeries[] = []
  for (const entry of parsed) {
    if (!isRecord(entry)) continue
    const account = normalizeTrendAccount(pick(entry, ['account']))
    if (!account) continue
    const metric = normalizeTrendMetric(pick(entry, ['metric']))
    const points = normalizeTrendPoints(pick(entry, ['points', 'series']))
    const rawUptime = pickNumber(entry, ['uptime24h', 'uptime_24h', 'ratio'])
    const uptime24h = rawUptime === null ? null : rawUptime > 1 ? rawUptime / 100 : rawUptime
    items.push({
      account,
      metric,
      points,
      dataSource: pickString(entry, ['dataSource', 'data_source']) ?? 'raw',
      uptime24h,
      latestPercent: pickNumber(entry, ['latestPercent', 'latest_percent']),
      peakPercent: pickNumber(entry, ['peakPercent', 'peak_percent']),
      latestBalance: pickNumber(entry, ['latestBalance', 'latest_balance']),
      currency: pickString(entry, ['currency']) ?? metric?.currency ?? '',
    })
  }
  return items
}

/** Accepts the GET /api/v1/trends contract (camel or snake case fields). */
export function normalizeTrends(raw: unknown): TrendsResponse {
  const root = isRecord(raw) ? raw : {}
  const payload = unwrapData(root)
  const points = normalizeTrendPoints(pick(payload, ['points', 'series']))
  const accounts = normalizeAccountSeriesList(pick(payload, ['accounts']))
  const compareRows = normalizeCompareRows(pick(payload, ['compareRows', 'compare_rows']))
  const emptyValue = pickBoolean(payload, ['empty'])
  const range = normalizeTrendRange(pick(payload, ['range']))
  const defaultWindow =
    range === '7d' ? 10080 : range === '30d' ? 43200 : range === '90d' ? 129600 : 1440
  return {
    account: normalizeTrendAccount(pick(payload, ['account'])),
    metric: normalizeTrendMetric(pick(payload, ['metric'])),
    range,
    windowMinutes: pickNumber(payload, ['windowMinutes', 'window_minutes']) ?? defaultWindow,
    from: pickNumber(payload, ['from', 'fromAt', 'from_at']) ?? 0,
    to: pickNumber(payload, ['to', 'toAt', 'to_at']) ?? 0,
    bucketSec: pickNumber(payload, ['bucketSec', 'bucket_sec']) ?? 0,
    points,
    accounts,
    dataSource: pickString(payload, ['dataSource', 'data_source']) ?? '',
    referenceLines: normalizeReferenceLines(pick(payload, ['referenceLines', 'reference_lines'])),
    hitCount: pickNumber(payload, ['hitCount', 'hit_count']) ?? 0,
    hitWindowDays: pickNumber(payload, ['hitWindowDays', 'hit_window_days']) ?? 7,
    eta: normalizeTrendEta(pick(payload, ['eta'])),
    dailyBurn: normalizeDailyBurn(pick(payload, ['dailyBurn', 'daily_burn'])),
    uptime: normalizeTrendUptime(pick(payload, ['uptime'])),
    anomalies: normalizeTrendAnomalies(pick(payload, ['anomalies'])),
    compareRows,
    empty:
      emptyValue ??
      (points.length === 0 && accounts.length === 0 && compareRows.length === 0),
  }
}

const INSIGHT_TONES: InsightTone[] = ['good', 'info', 'warning', 'critical']
const INSIGHT_PRIORITIES: InsightPriority[] = ['high', 'medium', 'low']

function insightText(value: unknown, maxLength: number): string {
  if (typeof value !== 'string') return ''
  return value.trim().slice(0, maxLength)
}

function normalizeInsightTone(value: unknown): InsightTone {
  if (typeof value === 'string') {
    const lowered = value.trim().toLowerCase() as InsightTone
    if (INSIGHT_TONES.includes(lowered)) return lowered
  }
  return 'info'
}

function normalizeInsightPriority(value: unknown): InsightPriority {
  if (typeof value === 'string') {
    const lowered = value.trim().toLowerCase() as InsightPriority
    if (INSIGHT_PRIORITIES.includes(lowered)) return lowered
  }
  return 'medium'
}

function normalizeInsightHighlights(raw: unknown): InsightHighlight[] {
  if (!Array.isArray(raw)) return []
  const highlights: InsightHighlight[] = []
  for (const item of raw) {
    if (!isRecord(item)) continue
    const title = insightText(item.title, 120)
    if (!title) continue
    const account = insightText(item.account, 120)
    highlights.push({
      tone: normalizeInsightTone(item.tone),
      title,
      detail: insightText(item.detail, 500),
      account: account || null,
    })
    if (highlights.length === 5) break
  }
  return highlights
}

function normalizeInsightSuggestions(raw: unknown): InsightSuggestion[] {
  if (!Array.isArray(raw)) return []
  const suggestions: InsightSuggestion[] = []
  for (const item of raw) {
    if (!isRecord(item)) continue
    const text = insightText(item.text, 500)
    if (!text) continue
    suggestions.push({
      priority: normalizeInsightPriority(item.priority),
      text,
      reason: insightText(item.reason, 400),
    })
    if (suggestions.length === 5) break
  }
  return suggestions
}

function normalizeInsightCaveats(raw: unknown): string[] {
  if (!Array.isArray(raw)) return []
  const caveats: string[] = []
  for (const item of raw) {
    const text = insightText(item, 300)
    if (!text) continue
    caveats.push(text)
    if (caveats.length === 5) break
  }
  return caveats
}

function normalizeInsightDataWindow(raw: unknown): InsightDataWindow | null {
  if (!isRecord(raw)) return null
  return {
    range: pickString(raw, ['range']) ?? '',
    windowMinutes: pickNumber(raw, ['windowMinutes', 'window_minutes']) ?? 0,
    from: pickNumber(raw, ['from']) ?? 0,
    to: pickNumber(raw, ['to']) ?? 0,
    bucketSec: pickNumber(raw, ['bucketSec', 'bucket_sec']) ?? 0,
    historyDays: pickNumber(raw, ['historyDays', 'history_days']) ?? 0,
  }
}

function normalizeInsightStats(raw: unknown): InsightStats | null {
  if (!isRecord(raw)) return null
  return {
    durationMs: pickNumber(raw, ['durationMs', 'duration_ms']) ?? 0,
    inputTokens: pickNumber(raw, ['inputTokens', 'input_tokens']) ?? 0,
    outputTokens: pickNumber(raw, ['outputTokens', 'output_tokens']) ?? 0,
    totalTokens: pickNumber(raw, ['totalTokens', 'total_tokens']) ?? 0,
    provider: pickString(raw, ['provider']) ?? '',
    model: pickString(raw, ['model']) ?? '',
    cached: pickBoolean(raw, ['cached']) ?? false,
    generatedAt: pickNumber(raw, ['generatedAt', 'generated_at']),
  }
}

/** Defensively normalizes GET /api/v1/insights, clamping every model string. */
export function normalizeInsights(raw: unknown): InsightsResponse {
  const root = isRecord(raw) ? raw : {}
  const payload = unwrapData(root)
  const summary = insightText(payload.summary, 1000)
  const enabledValue = pickBoolean(payload, ['enabled'])
  return {
    enabled: enabledValue ?? summary !== '',
    reason: pickString(payload, ['reason']),
    provider: pickString(payload, ['provider']) ?? '',
    model: pickString(payload, ['model']) ?? '',
    generatedAt: pickNumber(payload, ['generatedAt', 'generated_at']),
    dataWindow: normalizeInsightDataWindow(pick(payload, ['dataWindow', 'data_window'])),
    summary,
    highlights: normalizeInsightHighlights(pick(payload, ['highlights'])),
    suggestions: normalizeInsightSuggestions(pick(payload, ['suggestions'])),
    caveats: normalizeInsightCaveats(pick(payload, ['caveats'])),
    cached: pickBoolean(payload, ['cached']) ?? false,
    cacheTtlMinutes: pickNumber(payload, ['cacheTtlMinutes', 'cache_ttl_minutes']) ?? 10,
    stats: normalizeInsightStats(pick(payload, ['stats'])),
  }
}

/** Defensively normalizes GET/PUT /api/v1/settings/llm. */
export function normalizeLLMSettings(raw: unknown): LLMSettings {
  const root = isRecord(raw) ? raw : {}
  const payload = unwrapData(root)
  const source = pickString(payload, ['source'])
  return {
    enabled: pickBoolean(payload, ['enabled']) ?? false,
    provider: pickString(payload, ['provider']) ?? '',
    baseUrl: pickString(payload, ['baseUrl', 'base_url']) ?? '',
    model: pickString(payload, ['model']) ?? '',
    apiKeyMasked: pickString(payload, ['apiKeyMasked', 'api_key_masked']) ?? '',
    cacheTtlMinutes: pickNumber(payload, ['cacheTtlMinutes', 'cache_ttl_minutes']) ?? 10,
    source: source === 'db' || source === 'env' ? source : 'none',
  }
}

/** Normalizes POST /api/v1/settings/llm/test. Unknown shapes mean failure. */
export function normalizeLLMTestResult(raw: unknown): LLMTestResult {
  const root = isRecord(raw) ? raw : {}
  const payload = unwrapData(root)
  return {
    ok: pickBoolean(payload, ['ok']) ?? false,
    code: pickString(payload, ['code']) ?? undefined,
    message: pickString(payload, ['message']) ?? '',
  }
}

/** Normalizes POST /api/v1/settings/llm/models. Unknown shapes mean failure. */
export function normalizeLLMModelsResult(raw: unknown): LLMModelsResult {
  const root = isRecord(raw) ? raw : {}
  const payload = unwrapData(root)
  const rawModels = payload.models
  const models = Array.isArray(rawModels)
    ? rawModels.filter((item): item is string => typeof item === 'string' && item.trim() !== '')
    : []
  return {
    ok: pickBoolean(payload, ['ok']) ?? false,
    models,
    code: pickString(payload, ['code']) ?? undefined,
    message: pickString(payload, ['message']) ?? '',
  }
}

function normalizeSelectionAdviceList(raw: unknown, maxLength: number): string[] {
  if (!Array.isArray(raw)) return []
  const list: string[] = []
  for (const item of raw) {
    const text = insightText(item, maxLength)
    if (!text) continue
    list.push(text)
    if (list.length === 5) break
  }
  return list
}

/** Defensively normalizes POST /api/v1/selection/advice, clamping model text. */
export function normalizeSelectionAdvice(raw: unknown): SelectionAdviceResponse {
  const root = isRecord(raw) ? raw : {}
  const payload = unwrapData(root)
  const sections = isRecord(payload.sections) ? payload.sections : {}
  const summary = insightText(sections.summary, 1000)
  const reasons = normalizeSelectionAdviceList(sections.reasons, 500)
  const caveats = normalizeSelectionAdviceList(sections.caveats, 300)
  const enabledValue = pickBoolean(payload, ['enabled'])
  return {
    enabled: enabledValue ?? summary !== '',
    reason: pickString(payload, ['reason']),
    provider: pickString(payload, ['provider']) ?? '',
    model: pickString(payload, ['model']) ?? '',
    generatedAt: pickNumber(payload, ['generatedAt', 'generated_at']),
    cached: pickBoolean(payload, ['cached']) ?? false,
    sections: { summary, reasons, caveats },
  }
}
