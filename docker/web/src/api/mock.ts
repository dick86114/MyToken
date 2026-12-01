import type {
  AccountDetail,
  AccountSummary,
  AppSettings,
  BackupExportMode,
  BackupImportResult,
  BackupMode,
  BackupPreview,
  RefreshResponse,
  SessionInfo,
  SummaryResponse,
  UsageMetric,
} from './types'
import { ApiError } from './errors'
import { normalizeSettings } from './normalize'
import { isDensity, isAppearance, isThemeId } from '../theme/palettes'

/**
 * Development-only fixtures. Every name, key suffix and number below is
 * fabricated. Mock mode is surfaced in the status bar as 「演示数据」 so a
 * visitor is never told a fake SSE stream is a real connection.
 */
export const MOCK_MODE = import.meta.env.VITE_MOCK === '1'

const now = () => Date.now()
const isoIn = (seconds: number) => new Date(now() + seconds * 1000).toISOString()
const agoIso = (seconds: number) => new Date(now() - seconds * 1000).toISOString()

function metric(
  id: string,
  label: string,
  percent: number,
  resetInSeconds: number,
  tone: UsageMetric['tone'] = 'normal',
): UsageMetric {
  return {
    id,
    label,
    semantic: 'usedQuota',
    percent,
    resetAt: isoIn(resetInSeconds),
    tone,
  }
}

function buildAccounts(): AccountSummary[] {
  return [
    {
      id: 'A1B2C3D4-1111-4000-8000-000000000001',
      name: 'GLM Coding 主号',
      providerId: 'glm',
      credentialKind: 'apiKey',
      kind: 'progress',
      healthStatus: 'normal',
      subtitle: 'Coding Plan',
      planName: 'Coding Plan',
      keyMasked: 'sk-****9f2a',
      metadata: { planType: 'coding' },
      metrics: [metric('fiveHour', '5 小时', 32, 3 * 3600 + 24 * 60), metric('weekly', '周额度', 61, 4 * 86400 + 5 * 3600)],
      fetchedAt: agoIso(60),
      refreshIntervalSec: 300,
      uptime24h: 99.9,
      statusText: '调用 1,248',
      sortOrder: 1,
    },
    {
      id: 'A1B2C3D4-2222-4000-8000-000000000002',
      name: 'DeepSeek 生产号',
      providerId: 'deepseek',
      credentialKind: 'apiKey',
      kind: 'balance',
      healthStatus: 'normal',
      subtitle: 'API · CNY',
      keyMasked: 'sk-****4c81',
      metadata: {},
      metrics: [],
      balance: {
        amount: 36.8,
        currency: 'CNY',
        composition: '充值 ¥30.00 · 赠金 ¥6.80',
        estimatedRemainingDays: 14,
      },
      fetchedAt: agoIso(120),
      refreshIntervalSec: 900,
      uptime24h: 100,
      statusText: '日均 ¥2.62',
      sortOrder: 2,
    },
    {
      id: 'A1B2C3D4-3333-4000-8000-000000000003',
      name: '方舟 Coding Plan',
      providerId: 'volcengine',
      credentialKind: 'accessKeyPair',
      kind: 'progress',
      healthStatus: 'warning',
      subtitle: 'cn-beijing',
      planName: 'Coding Plan',
      keyMasked: 'AK****X9Q2',
      metadata: { region: 'cn-beijing', planType: 'coding' },
      metrics: [
        metric('fiveHour', '5 小时', 86, 52 * 60, 'warning'),
        metric('weekly', '周额度', 74, 2 * 86400 + 11 * 3600),
        metric('monthly', '月额度', 48, 18 * 86400),
      ],
      fetchedAt: agoIso(180),
      refreshIntervalSec: 300,
      uptime24h: 99.7,
      statusText: '已触 80%',
      sortOrder: 3,
    },
    {
      id: 'A1B2C3D4-4444-4000-8000-000000000004',
      name: 'NAS NewAPI',
      providerId: 'newAPI',
      credentialKind: 'bearerAPIKey',
      kind: 'valueGrid',
      healthStatus: 'normal',
      subtitle: 'http://newapi:3000',
      keyMasked: 'tk-****881d',
      metadata: { baseURL: 'http://newapi:3000', userID: 1 },
      metrics: [
        {
          id: 'quota-progress',
          label: '已用',
          semantic: 'usedQuota',
          percent: 28,
          detail: '$144.2 / $200',
          tone: 'normal',
        },
        { id: 'today-token', label: '今日 Token', semantic: 'value', value: 1842910 },
        { id: 'rpm-tpm', label: 'RPM / TPM', semantic: 'value', value: '18 / 42.5K' },
      ],
      fetchedAt: agoIso(60),
      refreshIntervalSec: 300,
      uptime24h: 100,
      statusText: '请求 6,412',
      sortOrder: 4,
    },
    {
      id: 'A1B2C3D4-5555-4000-8000-000000000005',
      name: 'Routin Pro 主号',
      providerId: 'routin',
      credentialKind: 'bearerAPIKey',
      kind: 'progress',
      healthStatus: 'normal',
      subtitle: 'Plan Key',
      keyMasked: 'rt-****e10b',
      metadata: { usageKind: 'tokenPack' },
      metrics: [metric('fiveHour', '5 小时', 18, 4 * 3600 + 6 * 60), metric('weekly', '周额度', 41, 5 * 86400)],
      fetchedAt: agoIso(120),
      refreshIntervalSec: 300,
      uptime24h: 100,
      statusText: 'Token Pack 82%',
      sortOrder: 5,
    },
    {
      id: 'A1B2C3D4-6666-4000-8000-000000000006',
      name: 'MiMo Token Plan',
      providerId: 'xiaomi',
      credentialKind: 'bearerAPIKey',
      kind: 'progress',
      healthStatus: 'normal',
      keyMasked: 'tp-****6a3f',
      metadata: { usageKind: 'plan' },
      metrics: [metric('fiveHour', '5 小时', 54, 2 * 3600 + 18 * 60)],
      fetchedAt: agoIso(240),
      refreshIntervalSec: 900,
      uptime24h: 99.8,
      statusText: '11/15 – 12/15 · 剩 14d',
      sortOrder: 6,
    },
    {
      id: 'A1B2C3D4-7777-4000-8000-000000000007',
      name: 'OpenCode Go Plus',
      providerId: 'opencode',
      credentialKind: 'bearerAPIKey',
      kind: 'progress',
      healthStatus: 'critical',
      planName: 'Go Plus',
      keyMasked: 'oc-****772c',
      metadata: {},
      metrics: [
        metric('fiveHour', '5 小时', 96, 18 * 60, 'critical'),
        metric('weekly', '周额度', 88, 86400 + 14 * 3600, 'warning'),
      ],
      fetchedAt: agoIso(60),
      refreshIntervalSec: 300,
      uptime24h: 99.5,
      statusText: '已触 95%',
      sortOrder: 7,
    },
    {
      id: 'A1B2C3D4-8888-4000-8000-000000000008',
      name: 'CommandCode 备用',
      providerId: 'commandCode',
      credentialKind: 'bearerAPIKey',
      kind: 'balance',
      healthStatus: 'stale',
      subtitle: 'API · USD',
      keyMasked: 'cc-****129e',
      metadata: {},
      metrics: [],
      balance: {
        amount: 8.45,
        currency: 'USD',
        composition: '缓存快照 · 10:18',
        estimatedRemainingDays: 9,
      },
      fetchedAt: agoIso(720),
      refreshIntervalSec: 900,
      cooldownUntil: isoIn(8 * 60),
      uptime24h: 98.4,
      statusText: '429 冷却 · 8m',
      stale: true,
      sortOrder: 8,
    },
  ]
}

let cooldownUntil = 0

export function mockSummary(): SummaryResponse {
  const accounts = buildAccounts()
  const alertCount = accounts.filter((account) => account.healthStatus !== 'normal').length
  return {
    cachedAt: new Date(now()).toISOString(),
    generatedAt: new Date(now()).toISOString(),
    kpis: {
      totalAccounts: accounts.length,
      enabledAccounts: accounts.length,
      alertCount,
      balances: [
        { currency: 'CNY', amount: 36.8 },
        { currency: 'USD', amount: 152.65 },
      ],
      cacheHitRate: 0.933,
      lastSyncAt: agoIso(30),
      nextRefreshAt: new Date(now() + 161_000).toISOString(),
      upstreamCallsSavedToday: 1332,
    },
    accounts,
  }
}

export function mockAccountDetail(id: string): AccountDetail {
  const account = buildAccounts().find((entry) => entry.id === id)
  if (!account) throw new ApiError(404, 'account_not_found')
  return account
}

export function mockSession(): SessionInfo {
  return { authenticated: true, initialized: true, mock: true }
}

export function mockLogin(password: string): SessionInfo {
  if (!password.trim()) throw new ApiError(400, 'empty_password')
  return { authenticated: true, initialized: true, mock: true }
}

export function mockRefresh(): RefreshResponse {
  const remaining = Math.round((cooldownUntil - now()) / 1000)
  if (remaining > 0) {
    return { accepted: false, reason: 'cooldown_active', cooldownRemainingSeconds: remaining }
  }
  cooldownUntil = now() + 30_000
  return { accepted: true, cooldownRemainingSeconds: 30 }
}

function entryFromCredential(raw: unknown, index: number) {
  const source = typeof raw === 'object' && raw !== null ? (raw as Record<string, unknown>) : {}
  const id = typeof source.id === 'string' ? source.id : `mock-entry-${index}`
  return {
    id,
    name: typeof source.name === 'string' ? source.name : id,
    providerId:
      typeof source.providerID === 'string'
        ? source.providerID
        : typeof source.providerId === 'string'
          ? source.providerId
          : null,
    credentialKind: typeof source.credentialKind === 'string' ? source.credentialKind : null,
    reason: null,
  }
}

export function mockBackupDryRun(raw: unknown): BackupPreview {
  const source = typeof raw === 'object' && raw !== null ? (raw as Record<string, unknown>) : {}
  if (source.schemaVersion !== 1) {
    throw new ApiError(400, 'unsupported_schema_version')
  }
  const credentials = Array.isArray(source.credentials) ? source.credentials : []
  const existingIds = new Set(buildAccounts().map((account) => account.id))
  const seen = new Set<string>()
  const added: BackupPreview['added'] = []
  const updated: BackupPreview['updated'] = []
  const conflicts: BackupPreview['conflicts'] = []

  credentials.forEach((credential, index) => {
    const entry = entryFromCredential(credential, index)
    if (seen.has(entry.id)) {
      conflicts.push({ ...entry, reason: 'duplicate_id' })
      return
    }
    seen.add(entry.id)
    if (existingIds.has(entry.id)) updated.push(entry)
    else added.push(entry)
  })

  return {
    schemaVersion: 1,
    exportedAt: typeof source.exportedAt === 'string' ? source.exportedAt : null,
    added,
    updated,
    conflicts,
    counts: {
      added: added.length,
      updated: updated.length,
      conflicts: conflicts.length,
      total: credentials.length,
    },
    settings:
      typeof source.settings === 'object' && source.settings !== null
        ? (source.settings as Record<string, unknown>)
        : null,
  }
}

export function mockBackupImport(raw: unknown, _mode: BackupMode): BackupImportResult {
  const preview = mockBackupDryRun(raw)
  const settings = preview.settings ? normalizeSettings(preview.settings) : undefined
  return {
    imported: preview.counts.added + preview.counts.updated,
    added: preview.counts.added,
    updated: preview.counts.updated,
    conflicts: preview.counts.conflicts,
    settings: settings && Object.keys(settings).length > 0 ? settings : undefined,
  }
}

export function mockBackupBlob(mode: BackupExportMode): Blob {
  const accounts = buildAccounts()
  const payload = {
    schemaVersion: 1,
    exportedAt: new Date(now()).toISOString(),
    settings: {
      appTheme: 'default',
      usageCardDensity: 'full',
      thresholds: { warning: 80, critical: 95 },
    },
    credentials: accounts.map((account, index) => ({
      id: account.id,
      name: account.name,
      secret: mode === 'full' ? `sk-demo-${String(index + 1).padStart(4, '0')}` : '',
      sortOrder: index,
      isEnabled: true,
      providerID: account.providerId,
      credentialKind: account.credentialKind ?? 'bearerAPIKey',
      metadata: account.metadata ?? {},
    })),
  }
  return new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' })
}

const defaultSettings: AppSettings = { theme: 'default', appearance: 'system', density: 'full' }
const SETTINGS_STORAGE_KEY = 'mytoken.mockSettings'

function readMockSettings(): AppSettings {
  try {
    const parsed = JSON.parse(window.localStorage.getItem(SETTINGS_STORAGE_KEY) ?? '{}') as Record<
      string,
      unknown
    >
    const localTheme = window.localStorage.getItem('mytoken.theme')
    const localAppearance = window.localStorage.getItem('mytoken.appearance')
    const localDensity = window.localStorage.getItem('mytoken.density')
    return {
      theme: isThemeId(parsed.theme)
        ? parsed.theme
        : isThemeId(localTheme)
          ? localTheme
          : defaultSettings.theme,
      appearance: isAppearance(parsed.appearance)
        ? parsed.appearance
        : isAppearance(localAppearance)
          ? localAppearance
          : defaultSettings.appearance,
      density: isDensity(parsed.density)
        ? parsed.density
        : isDensity(localDensity)
          ? localDensity
          : defaultSettings.density,
    }
  } catch {
    return { ...defaultSettings }
  }
}

export function mockSaveSettings(raw: unknown): AppSettings {
  const current = readMockSettings()
  const source = typeof raw === 'object' && raw !== null ? (raw as Record<string, unknown>) : {}
  const next: AppSettings = {
    theme: isThemeId(source.theme) ? source.theme : current.theme,
    appearance: isAppearance(source.appearance) ? source.appearance : current.appearance,
    density: isDensity(source.density) ? source.density : current.density,
  }
  try {
    window.localStorage.setItem(SETTINGS_STORAGE_KEY, JSON.stringify(next))
  } catch {
    // Mock mode still works in-memory when storage is blocked.
  }
  return next
}
