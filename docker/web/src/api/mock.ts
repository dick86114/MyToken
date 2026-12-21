import type {
  AccountDetail,
  AccountSummary,
  AdminUser,
  ApiToken,
  AppSettings,
  CreateAdminUserInput,
  UpdateAdminUserInput,
  WorkspaceMember,
  WorkspaceRole,
  WorkspaceSummary,
  SessionUser,
  BackupExportMode,
  BackupImportResult,
  BackupMode,
  BackupPreview,
  CreateShareInput,
  CreateShareResult,
  CreateTokenInput,
  CreateTokenResult,
  Credential,
  CredentialInput,
  CredentialTestResult,
  EmbedOptions,
  EmbedPolicy,
  InsightsQuery,
  InsightsResponse,
  LLMSettings,
  LLMModelsInput,
  LLMModelsResult,
  LLMSettingsInput,
  LLMTestResult,
  RefreshResponse,
  SelectionAdviceRequest,
  SelectionAdviceResponse,
  SessionInfo,
  ShareLink,
  SummaryResponse,
  TrendAccountSeries,
  TrendCompareRow,
  TrendDailyBurn,
  TrendEta,
  TrendMetric,
  TrendPoint,
  TrendQuery,
  TrendRange,
  TrendsResponse,
  TransferPullPreview,
  TransferPullResult,
  UsageMetric,
  VersionInfo,
} from './types'
import { ApiError } from './errors'
import { inferKind, normalizeSettings } from './normalize'
import { sanitizeSummaryForHideBalance } from './embed'
import { isDensity, isAppearance, isThemeId } from '../theme/palettes'
import {
  DEFAULT_BACKGROUND_MATERIAL,
  normalizeBackgroundMaterial,
} from '../theme/materials'
import {
  MAX_PASSWORD_BYTES,
  MIN_PASSWORD_CHARS,
  passwordByteLength,
  passwordCharLength,
} from '../utils/password'
import { toMillis } from '../utils/time'
import { USERNAME_PATTERN } from '../utils/username'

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
  // OpenDesign 是「窗口 + 余额同卡」的周期凭证：按 Go 快照的原始形态（kind=periodic +
  // 双 percent 窗口 + balance 指标）构造后交给真实 inferKind 归类，不再手写 kind，
  // 这样分类逻辑若回归（余额优先于 percent）mock 测试会直接失败。
  const openDesignMetrics: UsageMetric[] = [
    metric('five-hour', '5 小时用量', 10, 3 * 3600 + 52 * 60),
    metric('weekly', '每周用量', 5.5, 4 * 86400 + 11 * 3600),
    {
      id: 'balance',
      label: '可用余额',
      semantic: 'balance',
      balance: 0.64,
      currency: 'USD',
      tone: 'normal',
    },
  ]
  // GRSai 纯余额模板：账户剩余积分，限额 Key（type=1）另附本 Key 剩余积分。
  const grsaiMetrics: UsageMetric[] = [
    {
      id: 'balance',
      label: '剩余积分',
      semantic: 'balance',
      balance: 3800,
      currency: '积分',
      tone: 'normal',
    },
    {
      id: 'key-remaining',
      label: '本 Key 剩余积分',
      semantic: 'value',
      value: 1200,
      tone: 'normal',
    },
  ]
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
      metrics: [
        metric('fiveHour', '5 小时', 32, 3 * 3600 + 24 * 60),
        metric('weekly', '周额度', 61, 4 * 86400 + 5 * 3600),
        metric('zcode-mcp', 'MCP 调用量', 24, 4 * 86400 + 5 * 3600),
      ],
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
      kind: 'progress',
      healthStatus: 'normal',
      subtitle: 'Coding Plan',
      planName: 'Coding Plan',
      keyMasked: 'cc-****129e',
      metadata: {},
      metrics: [
        metric('credit-progress', '月', 64, 21 * 86400 + 6 * 3600),
        metric('five-hour', '5 小时', 38, 3 * 3600 + 12 * 60),
        metric('weekly', '周', 86, 4 * 86400 + 12 * 3600, 'warning'),
        { id: 'request-count', label: '累计请求', semantic: 'value', value: 12840 },
        {
          id: 'purchased-remaining',
          label: '购买剩余',
          semantic: 'value',
          value: 6.2,
          currency: '$',
        },
      ],
      fetchedAt: agoIso(60),
      refreshIntervalSec: 900,
      uptime24h: 98.4,
      statusText: '月消耗 64%',
      sortOrder: 8,
    },
    {
      id: 'A1B2C3D4-9999-4000-8000-000000000009',
      name: '阶跃星辰 API',
      providerId: 'stepfun',
      credentialKind: 'apiKey',
      kind: 'balance',
      healthStatus: 'normal',
      subtitle: 'API 按量',
      keyMasked: 'sk-****7c2d',
      metadata: { usageKind: 'api' },
      metrics: [],
      balance: {
        amount: 128.4,
        currency: 'CNY',
        composition: '充值 ¥100.00 · 赠金 ¥28.40',
        estimatedRemainingDays: 21,
      },
      fetchedAt: agoIso(90),
      refreshIntervalSec: 900,
      uptime24h: 99.9,
      statusText: '日均 ¥3.10',
      sortOrder: 9,
    },
    {
      id: 'A1B2C3D4-AAAA-4000-8000-00000000000A',
      name: '阶跃星辰 Step Plan',
      providerId: 'stepfun',
      credentialKind: 'apiKey',
      kind: 'progress',
      healthStatus: 'normal',
      subtitle: 'Step Plan',
      planName: 'Token-Plus-月付',
      keyMasked: 'sk-****4f81',
      metadata: { usageKind: 'plan' },
      metrics: [
        metric('plan-total', '本月额度', 38, 17 * 86400),
        metric('bonus-bonus', '加油包额度', 44, 5 * 86400),
      ],
      fetchedAt: agoIso(90),
      refreshIntervalSec: 900,
      uptime24h: 100,
      statusText: '剩 983,000,000 Credit',
      sortOrder: 10,
    },
    {
      id: 'A1B2C3D4-BBBB-4000-8000-00000000000B',
      name: 'MiniMax M Plan',
      providerId: 'minimax',
      credentialKind: 'apiKey',
      kind: 'progress',
      healthStatus: 'normal',
      subtitle: 'M Plan 套餐',
      planName: 'M Plan',
      keyMasked: 'sk-****3a91',
      metadata: { usageKind: 'plan' },
      metrics: [
        metric('five-hour', '5 小时用量', 8, 3 * 3600 + 52 * 60),
        metric('weekly', '每周用量', 23, 4 * 86400 + 11 * 3600),
      ],
      fetchedAt: agoIso(60),
      refreshIntervalSec: 300,
      uptime24h: 100,
      sortOrder: 11,
    },
    {
      id: 'A1B2C3D4-CCCC-4000-8000-00000000000C',
      name: 'MiniMax Admin',
      providerId: 'minimax',
      credentialKind: 'apiKey',
      kind: 'balance',
      healthStatus: 'normal',
      subtitle: '按量余额',
      keyMasked: 'sk-****5b20',
      metadata: { usageKind: 'api' },
      metrics: [],
      balance: {
        amount: 86.5,
        currency: 'CNY',
        composition: '现金 ¥70.00 · 代金券 ¥16.50',
        estimatedRemainingDays: 12,
      },
      fetchedAt: agoIso(120),
      refreshIntervalSec: 900,
      uptime24h: 99.9,
      statusText: '日均 ¥7.20',
      sortOrder: 12,
    },
    {
      id: 'A1B2C3D4-DDDD-4000-8000-00000000000D',
      name: 'OpenDesign 主力',
      providerId: 'opendesign',
      credentialKind: 'apiKey',
      kind: inferKind({ kind: 'periodic' }, openDesignMetrics),
      healthStatus: 'normal',
      subtitle: 'OpenDesign Go',
      planName: 'OpenDesign Go',
      keyMasked: 'vela_…****7c1d',
      metadata: { workspaceId: 'ws-demo' },
      metrics: openDesignMetrics,
      fetchedAt: agoIso(60),
      refreshIntervalSec: 300,
      uptime24h: 100,
      sortOrder: 13,
    },
    {
      id: 'A1B2C3D4-EEEE-4000-8000-00000000000E',
      name: 'Grsai 主力',
      providerId: 'grsai',
      credentialKind: 'apiKey',
      kind: inferKind({}, grsaiMetrics),
      healthStatus: 'normal',
      keyMasked: 'sk-****8d3e',
      statusText: null,
      allowedModels: [],
      metadata: { balanceWarningThreshold: '500' },
      metrics: grsaiMetrics,
      balance: {
        amount: 3800,
        currency: '积分',
      },
      fetchedAt: agoIso(45),
      refreshIntervalSec: 900,
      uptime24h: 99.9,
      sortOrder: 14,
    },
  ]
}

let cooldownUntil = 0

/**
 * Credential mutations (including reorder) drive the mock summary order so a
 * drag-reorder survives a reload in mock mode just like the real backend.
 */
function orderedMockAccounts(): AccountSummary[] {
  const accounts = buildAccounts()
  const credentials = mockListCredentials()
  const rank = new Map(credentials.map((credential, index) => [credential.id, index]))
  return [...accounts].sort((a, b) => {
    const rankA = rank.get(a.id)
    const rankB = rank.get(b.id)
    if (rankA === undefined && rankB === undefined) return 0
    if (rankA === undefined) return 1
    if (rankB === undefined) return -1
    return rankA - rankB
  })
}

export function mockSummary(): SummaryResponse {
  const accounts = orderedMockAccounts()
  const alertCount = accounts.filter((account) => account.healthStatus !== 'normal').length
  const activeAlerts = mockAlertHistoryState.filter(
    (entry) =>
      (entry.status === 'sent' || entry.status === 'failed') &&
      (entry.severity === 'warning' || entry.severity === 'critical'),
  ).length
  return {
    version: 'dev',
    cachedAt: new Date(now()).toISOString(),
    generatedAt: new Date(now()).toISOString(),
    kpis: {
      totalAccounts: accounts.length,
      enabledAccounts: accounts.length,
      alertCount,
      activeAlerts,
      alertHistoryCount: mockAlertHistoryState.length,
      latestAlertId: mockAlertHistoryState[0]?.id ?? 0,
      balances: [
        { currency: 'CNY', amount: 36.8 },
        { currency: 'USD', amount: 152.65 },
      ],
      cacheHitRate: 0.933,
      syncSuccessRate24h: 0.996,
      syncTotal24h: 248,
      syncFailed24h: 1,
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
  const nowSec = Math.floor(now() / 1000)
  return {
    ...account,
    recentEvents: [
      {
        id: `sync-${id.slice(0, 4)}-1`,
        kind: account.healthStatus === 'stale' ? 'rate_limited' : 'alert',
        severity: account.healthStatus === 'critical' ? 'critical' : 'warning',
        status: account.healthStatus === 'stale' ? 'rate_limited' : 'sent',
        title: account.healthStatus === 'stale' ? '触发限流 (429)' : '用量波动提醒',
        detail:
          account.healthStatus === 'stale'
            ? '上游返回 HTTP 429，已进入退避冷却并保留最近一次有效快照。'
            : `${account.name} 最近同步成功，阈值处于安全监测范围。`,
        timestamp: nowSec - 18 * 60,
      },
      {
        id: `sync-${id.slice(0, 4)}-2`,
        kind: 'alert',
        severity: 'info',
        status: 'sent',
        title: '后台定时同步',
        detail: '调度器按既定采样周期完成配额校验。',
        timestamp: nowSec - 3 * 3600,
      },
    ],
  }
}

const MOCK_DEFAULT_WORKSPACE: WorkspaceSummary = {
  id: '00000000-0000-4000-8000-000000000001',
  name: '默认空间',
  role: 'owner',
}
const MOCK_TEAM_WORKSPACE: WorkspaceSummary = {
  id: '00000000-0000-4000-8000-000000000002',
  name: '团队空间',
  role: 'owner',
}
const MOCK_ADMIN_USER: SessionUser = {
  id: 'mock-user-admin',
  username: 'admin',
  displayName: '管理员',
  isInstanceAdmin: true,
}
let mockActiveWorkspaceId = MOCK_DEFAULT_WORKSPACE.id
let mockUserIdCounter = 1
const mockAdminUserList: AdminUser[] = [
  {
    id: MOCK_ADMIN_USER.id,
    username: MOCK_ADMIN_USER.username,
    displayName: MOCK_ADMIN_USER.displayName,
    isInstanceAdmin: true,
    isDisabled: false,
    createdAt: 1_760_000_000,
    lastLoginAt: 1_760_086_400,
  },
  {
    id: 'mock-user-member',
    username: 'member',
    displayName: '演示成员',
    isInstanceAdmin: false,
    isDisabled: false,
    createdAt: 1_760_010_000,
    lastLoginAt: null,
  },
]
const mockWorkspaceMembersByWorkspace: Record<string, WorkspaceMember[]> = {
  [MOCK_DEFAULT_WORKSPACE.id]: [
    {
      userId: MOCK_ADMIN_USER.id,
      username: MOCK_ADMIN_USER.username,
      displayName: MOCK_ADMIN_USER.displayName,
      role: 'owner',
    },
    {
      userId: 'mock-user-member',
      username: 'member',
      displayName: '演示成员',
      role: 'member',
    },
  ],
  [MOCK_TEAM_WORKSPACE.id]: [
    {
      userId: MOCK_ADMIN_USER.id,
      username: MOCK_ADMIN_USER.username,
      displayName: MOCK_ADMIN_USER.displayName,
      role: 'owner',
    },
  ],
}

function mockWorkspaceById(workspaceId: string): WorkspaceSummary | null {
  if (workspaceId === MOCK_TEAM_WORKSPACE.id) return MOCK_TEAM_WORKSPACE
  if (workspaceId === MOCK_DEFAULT_WORKSPACE.id) return MOCK_DEFAULT_WORKSPACE
  return null
}

function validateMockNewPassword(password: string): void {
  if (passwordCharLength(password) < MIN_PASSWORD_CHARS) {
    throw new ApiError(400, 'password must be at least 8 characters', { code: 'weak_password' })
  }
  if (passwordByteLength(password) > MAX_PASSWORD_BYTES) {
    throw new ApiError(400, 'password must be at most 72 bytes', { code: 'weak_password' })
  }
}

export function mockSession(workspaceId = mockActiveWorkspaceId): SessionInfo {
  const workspace = mockWorkspaceById(workspaceId) ?? MOCK_DEFAULT_WORKSPACE
  mockActiveWorkspaceId = workspace.id
  return {
    authenticated: true,
    initialized: true,
    mock: true,
    version: 'dev',
    user: MOCK_ADMIN_USER,
    workspace: { ...workspace },
    workspaces: [{ ...MOCK_DEFAULT_WORKSPACE }, { ...MOCK_TEAM_WORKSPACE }],
  }
}

/** Mock mode simulates a published patch release so the update hint is visible. */
export function mockVersionCheck(): VersionInfo {
  return {
    current: '0.0.6',
    latest: '0.0.7',
    updateAvailable: true,
    image: 'dick86114/mytoken',
  }
}

export function mockLogin(password: string, _username?: string): SessionInfo {
  if (!password.trim()) throw new ApiError(400, 'empty_password')
  return mockSession()
}

export function mockLogout(): void {
  // Mock sessions live only in memory; nothing to revoke.
}

export function mockSwitchWorkspace(workspaceId: string): SessionInfo {
  const workspace = mockWorkspaceById(workspaceId)
  if (!workspace) throw new ApiError(404, 'not found', { code: 'not_found' })
  return mockSession(workspace.id)
}

export function mockAdminUsers(): AdminUser[] {
  return mockAdminUserList.map((user) => ({ ...user }))
}

export function mockCreateAdminUser(input: CreateAdminUserInput): AdminUser {
  const username = input.username.trim()
  if (!USERNAME_PATTERN.test(username)) {
    throw new ApiError(400, 'invalid username', { code: 'invalid_username' })
  }
  if (mockAdminUserList.some((user) => user.username.toLowerCase() === username.toLowerCase())) {
    throw new ApiError(409, 'username already taken', { code: 'username_taken' })
  }
  validateMockNewPassword(input.password)
  const user: AdminUser = {
    id: `mock-user-${mockUserIdCounter++}`,
    username,
    displayName: input.displayName?.trim() ?? '',
    isInstanceAdmin: Boolean(input.isInstanceAdmin),
    isDisabled: false,
    createdAt: Math.floor(now() / 1000),
    lastLoginAt: null,
  }
  mockAdminUserList.push(user)
  return { ...user }
}

export function mockUpdateAdminUser(id: string, input: UpdateAdminUserInput): AdminUser {
  const user = mockAdminUserList.find((entry) => entry.id === id)
  if (!user) throw new ApiError(404, 'user not found', { code: 'user_not_found' })
  if (input.isDisabled === true && id === MOCK_ADMIN_USER.id) {
    throw new ApiError(400, 'cannot disable yourself', { code: 'invalid_operation' })
  }
  const otherAdmins = mockAdminUserList.filter(
    (entry) =>
      entry.id !== id &&
      entry.isInstanceAdmin &&
      !entry.isDisabled,
  )
  if (input.isInstanceAdmin === false && user.isInstanceAdmin && otherAdmins.length === 0) {
    throw new ApiError(400, 'cannot remove the last instance admin', { code: 'invalid_operation' })
  }
  if (input.displayName !== undefined) user.displayName = input.displayName.trim()
  if (input.isDisabled !== undefined) user.isDisabled = input.isDisabled
  if (input.isInstanceAdmin !== undefined) user.isInstanceAdmin = input.isInstanceAdmin
  return { ...user }
}

export function mockResetAdminUserPassword(id: string, password: string): void {
  const user = mockAdminUserList.find((entry) => entry.id === id)
  if (!user) throw new ApiError(404, 'user not found', { code: 'user_not_found' })
  validateMockNewPassword(password)
}

function currentMockMembers(): WorkspaceMember[] {
  const workspaceId = mockActiveWorkspaceId
  if (!mockWorkspaceMembersByWorkspace[workspaceId]) {
    mockWorkspaceMembersByWorkspace[workspaceId] = []
  }
  return mockWorkspaceMembersByWorkspace[workspaceId]
}

export function mockWorkspaceMembers(): WorkspaceMember[] {
  return currentMockMembers().map((member) => ({ ...member }))
}

export function mockAddWorkspaceMember(
  username: string,
  role: WorkspaceRole,
): WorkspaceMember {
  const trimmed = username.trim()
  const user = mockAdminUserList.find(
    (entry) => entry.username.toLowerCase() === trimmed.toLowerCase(),
  )
  if (!user) throw new ApiError(404, 'user not found', { code: 'user_not_found' })
  const members = currentMockMembers()
  if (members.some((member) => member.userId === user.id)) {
    throw new ApiError(409, 'already a member', { code: 'already_member' })
  }
  const member: WorkspaceMember = {
    userId: user.id,
    username: user.username,
    displayName: user.displayName,
    role,
  }
  members.push(member)
  return { ...member }
}

function ownerCount(members: WorkspaceMember[]): number {
  return members.filter((member) => member.role === 'owner').length
}

export function mockUpdateWorkspaceMemberRole(
  userId: string,
  role: WorkspaceRole,
): WorkspaceMember {
  const members = currentMockMembers()
  const member = members.find((entry) => entry.userId === userId)
  if (!member) throw new ApiError(404, 'member not found', { code: 'member_not_found' })
  if (member.role === 'owner' && role !== 'owner' && ownerCount(members) <= 1) {
    throw new ApiError(400, 'cannot demote the last owner', { code: 'last_owner' })
  }
  member.role = role
  return { ...member }
}

export function mockRemoveWorkspaceMember(userId: string): void {
  const members = currentMockMembers()
  const index = members.findIndex((entry) => entry.userId === userId)
  if (index < 0) throw new ApiError(404, 'member not found', { code: 'member_not_found' })
  const member = members[index]
  if (member.role === 'owner' && ownerCount(members) <= 1) {
    throw new ApiError(400, 'cannot remove the last owner', { code: 'last_owner' })
  }
  members.splice(index, 1)
}

// Demo mode has no fixture admin password, so the first change accepts any
// non-empty current password. The new value is remembered afterwards, which
// makes both success and wrong-current failures demonstrable.
let mockAdminPassword: string | null = null

export function mockChangePassword(currentPassword: string, newPassword: string): SessionInfo {
  if (!currentPassword.trim()) {
    throw new ApiError(401, 'invalid password', { code: 'invalid_credentials' })
  }
  if (mockAdminPassword !== null && currentPassword !== mockAdminPassword) {
    throw new ApiError(401, 'invalid password', { code: 'invalid_credentials' })
  }
  if (passwordCharLength(newPassword) < MIN_PASSWORD_CHARS) {
    throw new ApiError(400, 'password must be at least 8 characters', { code: 'weak_password' })
  }
  if (passwordByteLength(newPassword) > MAX_PASSWORD_BYTES) {
    throw new ApiError(400, 'password must be at most 72 bytes', { code: 'weak_password' })
  }
  if (newPassword === currentPassword) {
    throw new ApiError(400, 'new password must be different from the current password', {
      code: 'weak_password',
    })
  }
  mockAdminPassword = newPassword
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

function mockTransferConfirmCode(uri: string): string {
  try {
    const parsed = new URL(uri)
    const code = parsed.searchParams.get('code')
    if (!code) throw new Error('missing code')
    return code
  } catch {
    throw new ApiError(400, 'invalid_uri')
  }
}

export function mockTransferPullPreview(uri: string): TransferPullPreview {
  const confirmCode = mockTransferConfirmCode(uri)
  return {
    sessionId: '5E7B0A62-9C1F-4E3A-8D2B-1F6C4A9E7D30',
    confirmCode,
    expiresAt: isoIn(300),
    summary: {
      total: 4,
      importable: 3,
      added: 2,
      updated: 1,
      conflicts: 0,
      skipped: 1,
      skippedWithoutSecret: 1,
      credentials: [
        {
          credentialId: 'a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d',
          name: 'DeepSeek 主号',
          providerId: 'deepseek',
          credentialKind: 'bearerAPIKey',
          action: 'add',
        },
        {
          credentialId: 'b1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d',
          name: 'GLM 编码套餐',
          providerId: 'glm',
          credentialKind: 'apiKey',
          action: 'update',
        },
        {
          credentialId: 'c1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d',
          name: '火山方舟',
          providerId: 'volcengine',
          credentialKind: 'accessKeyPair',
          action: 'add',
        },
        {
          credentialId: 'd1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d',
          name: '小米 MiMo',
          providerId: 'xiaomi',
          credentialKind: 'apiKey',
          action: 'skip',
          reason: 'no_secret',
        },
      ],
    },
  }
}

export function mockTransferPullConfirm(uri: string, confirmCode: string): TransferPullResult {
  if (confirmCode !== mockTransferConfirmCode(uri)) {
    throw new ApiError(409, 'code_mismatch')
  }
  return { imported: 3, added: 2, updated: 1, conflicts: 0, skipped: 1, skippedWithoutSecret: 1 }
}

const defaultSettings: AppSettings = {
  theme: 'default',
  appearance: 'system',
  density: 'full',
  backgroundMaterial: DEFAULT_BACKGROUND_MATERIAL,
}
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
    const localMaterial = window.localStorage.getItem('mytoken.backgroundMaterial')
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
      backgroundMaterial:
        normalizeBackgroundMaterial(parsed.backgroundMaterial) ??
        normalizeBackgroundMaterial(localMaterial) ??
        defaultSettings.backgroundMaterial,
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
    backgroundMaterial:
      normalizeBackgroundMaterial(source.backgroundMaterial) ?? current.backgroundMaterial,
  }
  try {
    window.localStorage.setItem(SETTINGS_STORAGE_KEY, JSON.stringify(next))
  } catch {
    // Mock mode still works in-memory when storage is blocked.
  }
  return next
}

const TREND_RANGE_SECONDS: Record<TrendRange, number> = {
  '24h': 24 * 3600,
  '7d': 7 * 24 * 3600,
  '30d': 30 * 24 * 3600,
  '90d': 90 * 24 * 3600,
}

const TREND_BUCKET_SECONDS: Record<TrendRange, number> = {
  '24h': 300,
  '7d': 3600,
  '30d': 6 * 3600,
  '90d': 24 * 3600,
}

function hashString(value: string): number {
  let hash = 2166136261
  for (let index = 0; index < value.length; index += 1) {
    hash ^= value.charCodeAt(index)
    hash = Math.imul(hash, 16777619)
  }
  return hash >>> 0
}

function trendAccount(account: AccountSummary) {
  return {
    id: account.id,
    name: account.name,
    providerId: account.providerId,
    healthStatus: account.healthStatus,
    kind: account.kind,
  }
}

function mockPrimaryTrendMetric(account: AccountSummary): TrendMetric | null {
  const percentMetric = account.metrics.find(
    (metric) => metric.percent !== null && metric.percent !== undefined,
  )
  if (percentMetric) {
    const resetMillis = toMillis(percentMetric.resetAt ?? null)
    return {
      id: percentMetric.id,
      label: percentMetric.label,
      semantic: 'usedQuota',
      usedPercent: percentMetric.percent ?? null,
      balanceValue: null,
      value: null,
      currency: '',
      resetAt: resetMillis === null ? null : Math.floor(resetMillis / 1000),
    }
  }
  if (account.balance) {
    return {
      id: 'balance',
      label: '余额',
      semantic: 'balance',
      usedPercent: null,
      balanceValue: account.balance.amount,
      value: null,
      currency: account.balance.currency,
      resetAt: null,
    }
  }
  const valueMetric = account.metrics.find(
    (metric) => metric.value !== null && metric.value !== undefined,
  )
  if (valueMetric) {
    return {
      id: valueMetric.id,
      label: valueMetric.label,
      semantic: 'value',
      usedPercent: null,
      balanceValue: null,
      value: typeof valueMetric.value === 'number' ? valueMetric.value : null,
      currency: valueMetric.currency ?? '',
      resetAt: null,
    }
  }
  return null
}

function mockCompareRows(): TrendCompareRow[] {
  const rows: TrendCompareRow[] = []
  for (const account of buildAccounts()) {
    const metric = mockPrimaryTrendMetric(account)
    if (!metric || (metric.semantic !== 'usedQuota' && metric.semantic !== 'balance')) continue
    rows.push({
      accountId: account.id,
      name: account.name,
      providerId: account.providerId,
      healthStatus: account.healthStatus,
      metricId: metric.id,
      metricLabel: metric.label,
      semantic: metric.semantic,
      percent: metric.usedPercent,
      balance: metric.balanceValue,
      currency: metric.currency,
      uptime24h: typeof account.uptime24h === 'number' ? account.uptime24h / 100 : null,
    })
  }
  return rows
}

function mockPercentPoints(
  accountId: string,
  metric: TrendMetric,
  from: number,
  to: number,
  bucket: number,
): TrendPoint[] {
  const seed = hashString(accountId + metric.id)
  const cycle = metric.id === 'weekly' ? 7 * 86400 : 5 * 3600
  const count = Math.max(2, Math.min(240, Math.round((to - from) / bucket)))
  const points: TrendPoint[] = []
  for (let index = 0; index < count; index += 1) {
    const t = from + index * bucket
    const phase = ((t + (seed % cycle)) % cycle) / cycle
    const wave = Math.sin((index + (seed % 31)) * 0.55) * 1.9
    const percent = Math.min(99.4, Math.max(1.5, 3 + phase * 94 + wave))
    points.push({
      t,
      percent,
      minPercent: Math.max(0, percent - 2.6),
      maxPercent: Math.min(100, percent + 2.6),
      balance: null,
      minBalance: null,
      maxBalance: null,
      count: metric.id === 'weekly' ? 12 : 4,
    })
  }
  return points
}

interface MockBalanceSeries {
  points: TrendPoint[]
  dailyBurn: TrendDailyBurn[]
  eta: TrendEta
  currentBalance: number
}

function mockBalanceSeries(
  accountId: string,
  currency: string,
  from: number,
  to: number,
  bucket: number,
): MockBalanceSeries {
  const seed = hashString(accountId)
  const count = Math.max(2, Math.min(240, Math.round((to - from) / bucket)))
  const span = Math.max(1, to - from)
  const rechargeAt = from + span * 0.58
  const ratePerDay = 4.2
  const daily = new Map<number, TrendDailyBurn>()
  const firstDay = Math.floor(from / 86400)
  const lastDay = Math.floor(to / 86400)
  for (let day = firstDay; day <= lastDay; day += 1) {
    daily.set(day, { dayStart: day * 86400, consumed: 0, recharge: 0 })
  }

  let balance = 126.5
  let recharged = false
  const points: TrendPoint[] = []
  for (let index = 0; index < count; index += 1) {
    const t = from + index * bucket
    const day = Math.floor(t / 86400)
    const entry = daily.get(day)
    const decline = ratePerDay * (bucket / 86400) * (1 + 0.25 * Math.sin((index + (seed % 13)) * 0.4))
    balance -= decline
    if (entry) entry.consumed += decline
    if (!recharged && t >= rechargeAt) {
      balance += 50
      recharged = true
      if (entry) entry.recharge += 50
    }
    points.push({
      t,
      percent: null,
      minPercent: null,
      maxPercent: null,
      balance,
      minBalance: balance,
      maxBalance: balance,
      count: 1,
    })
  }

  const dailyBurn = Array.from(daily.values()).sort((a, b) => a.dayStart - b.dayStart)
  return {
    points,
    dailyBurn,
    currentBalance: balance,
    eta: {
      dailyBurn: ratePerDay,
      estimatedRemainingDays: Math.max(0, Math.floor(balance / ratePerDay)),
      currentBalance: balance,
      currency,
      rechargeDelta7d: recharged ? 50 : 0,
      consumed7d: ratePerDay * 7,
    },
  }
}

function mockUptime(account: AccountSummary) {
  const ratio =
    typeof account.uptime24h === 'number' ? Math.max(0, Math.min(1, account.uptime24h / 100)) : 0.998
  const attempts = 2500
  return {
    ratio,
    successes: Math.round(attempts * ratio),
    attempts,
    windowHours: 24,
  }
}

function mockBucketForWindow(minutes: number): number {
  if (minutes <= 120) return 60
  if (minutes <= 1440) return 300
  if (minutes <= 4320) return 1800
  if (minutes <= 10080) return 3600
  if (minutes <= 20160) return 7200
  return 21600
}

function mockRangeForWindow(minutes: number): TrendRange {
  if (minutes >= 30 * 1440) return '30d'
  if (minutes >= 7 * 1440) return '7d'
  return '24h'
}

export function mockTrends(query: TrendQuery): TrendsResponse {
  const nowSec = Math.floor(now() / 1000)
  const fallbackRange: TrendRange = query.range ?? '24h'
  const rawMinutes =
    query.windowMinutes !== undefined
      ? Math.max(30, Math.min(43200, Math.round(query.windowMinutes)))
      : fallbackRange === '90d'
        ? 90 * 1440
        : fallbackRange === '30d'
          ? 30 * 1440
          : fallbackRange === '7d'
            ? 7 * 1440
            : 1440
  const span =
    query.windowMinutes !== undefined
      ? rawMinutes * 60
      : TREND_RANGE_SECONDS[fallbackRange]
  const bucket =
    query.windowMinutes !== undefined
      ? mockBucketForWindow(rawMinutes)
      : TREND_BUCKET_SECONDS[fallbackRange]
  const effectiveRange =
    query.windowMinutes !== undefined ? mockRangeForWindow(rawMinutes) : fallbackRange
  const from = nowSec - span
  const to = nowSec
  const compareRows = mockCompareRows()
  const base = {
    range: effectiveRange,
    windowMinutes: rawMinutes,
    from,
    to,
    bucketSec: bucket,
    dataSource: 'raw',
    hitCount: 0,
    hitWindowDays: 7,
    eta: null,
    dailyBurn: [],
    anomalies: [],
    referenceLines: [],
  }

  if (!query.accountId || query.scope === 'all') {
    const activeAccounts = buildAccounts().filter(
      (account) => account.enabled !== false && account.healthStatus !== 'disabled',
    )
    const seriesList: TrendAccountSeries[] = []
    let hasQuota = false
    for (const account of activeAccounts) {
      const metric = mockPrimaryTrendMetric(account)
      if (!metric || (metric.semantic !== 'usedQuota' && metric.semantic !== 'balance')) continue
      if (metric.semantic === 'balance') {
        const bal = mockBalanceSeries(account.id, metric.currency, from, to, bucket)
        seriesList.push({
          account: trendAccount(account),
          metric: { ...metric, balanceValue: bal.currentBalance },
          points: bal.points,
          dataSource: 'raw',
          uptime24h: mockUptime(account).ratio,
          latestPercent: null,
          peakPercent: null,
          latestBalance: bal.currentBalance,
          currency: metric.currency,
        })
      } else {
        hasQuota = true
        const points = mockPercentPoints(account.id, metric, from, to, bucket)
        const latestPercent = points[points.length - 1]?.percent ?? metric.usedPercent
        const peakPercent = points.reduce(
          (max, point) => Math.max(max, point.maxPercent ?? point.percent ?? 0),
          latestPercent ?? 0,
        )
        seriesList.push({
          account: trendAccount(account),
          metric: { ...metric, usedPercent: latestPercent },
          points,
          dataSource: 'raw',
          uptime24h: mockUptime(account).ratio,
          latestPercent,
          peakPercent,
          latestBalance: null,
          currency: '',
        })
      }
    }
    return {
      ...base,
      account: null,
      metric: null,
      points: [],
      accounts: seriesList,
      referenceLines: hasQuota
        ? [
            { value: 80, label: '80%' },
            { value: 95, label: '95%' },
          ]
        : [],
      uptime: { ratio: null, successes: 0, attempts: 0, windowHours: 24 },
      compareRows,
      empty: seriesList.length === 0 && compareRows.length === 0,
    }
  }

  const account = buildAccounts().find((entry) => entry.id === query.accountId)
  if (!account) throw new ApiError(404, 'account_not_found')
  const metric = mockPrimaryTrendMetric(account)
  if (!metric) {
    return {
      ...base,
      account: trendAccount(account),
      metric: null,
      points: [],
      accounts: [],
      uptime: mockUptime(account),
      compareRows: query.compare ? compareRows : [],
      empty: true,
    }
  }

  const anomalies = [
    {
      at: to - 3 * 3600,
      status: account.healthStatus === 'stale' ? 'rate_limited' : 'error',
      httpStatus: account.healthStatus === 'stale' ? 429 : 502,
    },
  ]

  if (metric.semantic === 'balance') {
    const series = mockBalanceSeries(account.id, metric.currency, from, to, bucket)
    const balanceMetric = { ...metric, balanceValue: series.currentBalance }
    return {
      ...base,
      account: trendAccount(account),
      metric: balanceMetric,
      points: series.points,
      accounts: [],
      eta: series.eta,
      dailyBurn: series.dailyBurn,
      uptime: mockUptime(account),
      anomalies,
      compareRows: query.compare ? compareRows : [],
      empty: false,
    }
  }

  const points = mockPercentPoints(account.id, metric, from, to, bucket)
  const latestPercent = points[points.length - 1]?.percent ?? metric.usedPercent
  return {
    ...base,
    account: trendAccount(account),
    metric: { ...metric, usedPercent: latestPercent },
    points,
    accounts: [],
    referenceLines: [
      { value: 80, label: '80%' },
      { value: 95, label: '95%' },
    ],
    hitCount: metric.id === 'weekly' ? 1 : 2,
    uptime: mockUptime(account),
    anomalies,
    compareRows: query.compare ? compareRows : [],
    empty: false,
  }
}

function csvCell(value: string): string {
  if (/^[=+\-@\t\r]/.test(value)) return `'${value}`
  if (/[",\n]/.test(value)) return `"${value.replaceAll('"', '""')}"`
  return value
}

export function mockTrendsCsv(query: TrendQuery): { blob: Blob; filename: string } {
  const response = mockTrends(query)
  const header =
    'time,unix_time,account_id,account_name,provider_id,metric_id,metric_label,semantic,used_percent,min_percent,max_percent,balance,min_balance,max_balance,samples'
  const rows = response.points.map((point) =>
    [
      new Date(point.t * 1000).toISOString(),
      String(point.t),
      response.account?.id ?? '',
      response.account?.name ?? '',
      response.account?.providerId ?? '',
      response.metric?.id ?? '',
      response.metric?.label ?? '',
      response.metric?.semantic ?? '',
      point.percent === null ? '' : String(point.percent),
      point.minPercent === null ? '' : String(point.minPercent),
      point.maxPercent === null ? '' : String(point.maxPercent),
      point.balance === null ? '' : String(point.balance),
      point.minBalance === null ? '' : String(point.minBalance),
      point.maxBalance === null ? '' : String(point.maxBalance),
      String(point.count),
    ]
      .map(csvCell)
      .join(','),
  )
  const date = new Date().toISOString().slice(0, 10).replaceAll('-', '')
  return {
    blob: new Blob([[header, ...rows].join('\n')], { type: 'text/csv;charset=utf-8' }),
    filename: `mytoken-trends-${response.range}-${date}.csv`,
  }
}


const mockTokenState: ApiToken[] = [
  {
    id: 'mock-token-grafana',
    name: 'Grafana',
    prefix: 'mt_9f2a4c81',
    scopes: ['read', 'metrics'],
    allowedCredentialIds: [],
    lastUsedAt: Math.floor(now() / 1000) - 480,
    expiresAt: Math.floor(now() / 1000) + 30 * 86400,
    revoked: false,
    createdAt: Math.floor(now() / 1000) - 5 * 86400,
  },
  {
    id: 'mock-token-claude',
    name: 'Claude Code',
    prefix: 'mt_7b1e0d42',
    scopes: ['read', 'mcp', 'refresh'],
    allowedCredentialIds: [],
    lastUsedAt: Math.floor(now() / 1000) - 60,
    expiresAt: null,
    revoked: false,
    createdAt: Math.floor(now() / 1000) - 2 * 86400,
  },
  {
    id: 'mock-token-legacy',
    name: '旧脚本',
    prefix: 'mt_3c9d8e10',
    scopes: ['read'],
    allowedCredentialIds: [],
    lastUsedAt: Math.floor(now() / 1000) - 12 * 86400,
    expiresAt: Math.floor(now() / 1000) - 86400,
    revoked: true,
    createdAt: Math.floor(now() / 1000) - 40 * 86400,
  },
]

export async function mockTokens(): Promise<ApiToken[]> {
  return mockTokenState.map((token) => ({ ...token, scopes: [...token.scopes] }))
}

export async function mockCreateToken(input: CreateTokenInput): Promise<CreateTokenResult> {
  const plaintext = `mt_mock_${Math.random().toString(36).slice(2)}${Date.now().toString(36)}`
  const createdAt = Math.floor(now() / 1000)
  const token: ApiToken = {
    id: `mock-token-${createdAt}`,
    name: input.name,
    prefix: plaintext.slice(0, 11),
    scopes: [...input.scopes],
    allowedCredentialIds: [...input.allowedCredentialIds],
    lastUsedAt: null,
    expiresAt:
      input.expiresInDays === undefined ? null : createdAt + input.expiresInDays * 86400,
    revoked: false,
    createdAt,
  }
  mockTokenState.unshift(token)
  return { token, plaintext }
}

export async function mockRevokeToken(id: string): Promise<void> {
  const token = mockTokenState.find((candidate) => candidate.id === id)
  if (token) token.revoked = true
}

export async function mockDeleteRevokedToken(id: string): Promise<void> {
  const index = mockTokenState.findIndex((candidate) => candidate.id === id)
  if (index < 0) throw new ApiError(404, 'token not found', { code: 'not_found' })
  if (!mockTokenState[index].revoked) {
    throw new ApiError(409, 'only revoked tokens can be permanently deleted', {
      code: 'token_not_revoked',
    })
  }
  mockTokenState.splice(index, 1)
}

export async function mockClearRevokedTokens(): Promise<{ deleted: number }> {
  let deleted = 0
  for (let index = mockTokenState.length - 1; index >= 0; index -= 1) {
    if (mockTokenState[index].revoked) {
      mockTokenState.splice(index, 1)
      deleted += 1
    }
  }
  return { deleted }
}

interface MockShareRecord {
  token: string
  share: ShareLink
}

const mockShareState: MockShareRecord[] = []

/** Filters the fixture board the same way the public endpoints do. */
function applyPublicConfig(summary: SummaryResponse, ids: string[], hideBalance: boolean): SummaryResponse {
  let result = summary
  if (ids.length > 0) {
    const allowed = new Set(ids)
    const accounts = result.accounts.filter((account) => allowed.has(account.id))
    result = {
      ...result,
      accounts,
      kpis: { ...result.kpis, totalAccounts: accounts.length, enabledAccounts: accounts.length },
    }
  }
  return hideBalance ? sanitizeSummaryForHideBalance(result) : result
}

export function mockEmbedSummary(options: EmbedOptions): SummaryResponse {
  return applyPublicConfig(mockSummary(), options.ids, options.hideBalance)
}

export async function mockShares(): Promise<ShareLink[]> {
  return mockShareState.map((record) => ({
    ...record.share,
    credentialIds: [...record.share.credentialIds],
  }))
}

export async function mockCreateShare(input: CreateShareInput): Promise<CreateShareResult> {
  const createdAt = Math.floor(now() / 1000)
  const token = `ms_mock_${Math.random().toString(36).slice(2)}${Date.now().toString(36)}`
  const share: ShareLink = {
    id: `mock-share-${createdAt}-${mockShareState.length}`,
    theme: input.theme,
    mode: input.mode,
    hideBalance: input.hideBalance,
    credentialIds: [...input.credentialIds],
    expiresAt:
      input.expiresInDays === undefined ? null : createdAt + input.expiresInDays * 86400,
    createdAt,
  }
  mockShareState.unshift({ token, share })
  return { share, token, path: `/share/${token}` }
}

export async function mockRevokeShare(id: string): Promise<void> {
  const index = mockShareState.findIndex((record) => record.share.id === id)
  if (index >= 0) mockShareState.splice(index, 1)
}

export function mockShareSummary(token: string): SummaryResponse {
  const record = mockShareState.find((candidate) => candidate.token === token)
  if (!record) throw new ApiError(404, 'not_found')
  return applyPublicConfig(mockSummary(), record.share.credentialIds, record.share.hideBalance)
}

export function mockMcpToolText(tool: string): string {
  switch (tool) {
    case 'get_provider_capabilities':
      return JSON.stringify({
        schemaVersion: 1,
        healthThresholds: { warningUsedPercent: 80, criticalUsedPercent: 95 },
        providers: [
          { providerId: 'routin', capabilities: { fiveHour: true, weekly: true, balance: false } },
          { providerId: 'deepseek', capabilities: { fiveHour: false, weekly: false, balance: true } },
          { providerId: 'glm', capabilities: { fiveHour: true, weekly: true, balance: false } },
        ],
      })
    case 'list_alerts':
      return JSON.stringify({
        alerts: [
          {
            accountId: 'A1B2C3D4-1111-4000-8000-000000000001',
            name: 'GLM Coding 主号',
            healthStatus: 'warning',
            severity: 'warning',
            message: 'cached health is warning',
            usedPercent: 86,
          },
        ],
        note: '演示数据',
      })
    case 'trigger_refresh':
      return JSON.stringify({
        accountId: '',
        accepted: false,
        reason: 'cooldown_active',
        cooldownRemainingSeconds: 24,
      })
    case 'get_usage_trend':
      return JSON.stringify({
        accountId: 'A1B2C3D4-1111-4000-8000-000000000001',
        range: '24h',
        metricId: 'fiveHour',
        points: [
          { t: Math.floor(now() / 1000) - 3600, percent: 62 },
          { t: Math.floor(now() / 1000), percent: 74 },
        ],
        hitCount: 1,
        empty: false,
      })
    default:
      return JSON.stringify({
        accounts: [
          {
            accountId: 'A1B2C3D4-1111-4000-8000-000000000001',
            name: 'GLM Coding 主号',
            providerId: 'glm',
            healthStatus: 'normal',
            metrics: [{ id: 'fiveHour', usedPercent: 32, remainingPercent: 68 }],
          },
        ],
        recommendedRoutingOrder: [
          { accountId: 'A1B2C3D4-1111-4000-8000-000000000001', remainingPercent: 68 },
        ],
        cachedAt: Math.floor(now() / 1000),
        upstreamCallsSavedToday: 128,
      })
  }
}

// --- Phase 3 alert fixtures -------------------------------------------------

import type {
  AlertChannel,
  AlertChannelInput,
  AlertHistoryEntry,
  AlertRule,
  AlertRuleInput,
} from './types'

let mockAlertChannelState: AlertChannel[] = [
  {
    id: 'mock-channel-feishu',
    type: 'feishu',
    name: '飞书 · 运维群',
    enabled: true,
    target: 'https://open.feishu.cn/…',
    config: { webhookUrl: 'https://open.feishu.cn/…', secret: '••••••' },
    createdAt: Math.floor(now() / 1000) - 86400 * 12,
    updatedAt: Math.floor(now() / 1000) - 3600,
  },
  {
    id: 'mock-channel-bark',
    type: 'bark',
    name: 'Bark · iPhone',
    enabled: true,
    target: 'https://api.day.app/…',
    config: { url: 'https://api.day.app/…', level: 'timeSensitive' },
    createdAt: Math.floor(now() / 1000) - 86400 * 9,
    updatedAt: Math.floor(now() / 1000) - 7200,
  },
  {
    id: 'mock-channel-telegram',
    type: 'telegram',
    name: 'Telegram · 值班',
    enabled: true,
    target: 'chat 88421031',
    config: { botToken: '••••••', chatId: '88421031' },
    createdAt: Math.floor(now() / 1000) - 86400 * 7,
    updatedAt: Math.floor(now() / 1000) - 86400,
  },
  {
    id: 'mock-channel-wecom',
    type: 'wecom',
    name: '企微 · 告警群',
    enabled: false,
    target: 'https://qyapi.weixin.qq.com/…',
    config: { webhookUrl: 'https://qyapi.weixin.qq.com/…' },
    createdAt: Math.floor(now() / 1000) - 86400 * 3,
    updatedAt: Math.floor(now() / 1000) - 86400,
  },
]

let mockAlertRuleState: AlertRule[] = [
  {
    id: 'mock-rule-quota',
    credentialId: null,
    ruleType: 'quota_percent',
    threshold: { warning: 80, critical: 95, notifyRecovery: true },
    cooldownSec: 1800,
    quietHours: { enabled: true, start: '23:00', end: '08:00', allowCritical: true },
    enabled: true,
  },
  {
    id: 'mock-rule-balance',
    credentialId: 'A1B2C3D4-2222-4000-8000-000000000002',
    credentialName: 'DeepSeek 生产号',
    ruleType: 'balance_below',
    threshold: { minBalance: 10, currency: 'CNY', etaDays: 3 },
    cooldownSec: 3600,
    quietHours: { enabled: true, start: '23:00', end: '08:00', allowCritical: true },
    enabled: true,
  },
  {
    id: 'mock-rule-expiry',
    credentialId: 'A1B2C3D4-3333-4000-8000-000000000003',
    credentialName: '方舟 Coding Plan',
    ruleType: 'plan_expiry',
    threshold: { warningDays: 3, criticalHours: 24 },
    cooldownSec: 3600,
    quietHours: { enabled: true, start: '23:00', end: '08:00', allowCritical: true },
    enabled: true,
  },
  {
    id: 'mock-rule-auth',
    credentialId: null,
    ruleType: 'auth_failed',
    threshold: {},
    cooldownSec: 3600,
    quietHours: { enabled: true, start: '23:00', end: '08:00', allowCritical: true },
    enabled: true,
  },
  {
    id: 'mock-rule-streak',
    credentialId: null,
    ruleType: 'rate_limit_streak',
    threshold: { streak: 3 },
    cooldownSec: 3600,
    quietHours: { enabled: true, start: '23:00', end: '08:00', allowCritical: true },
    enabled: false,
  },
]

let mockAlertHistoryState: AlertHistoryEntry[] = [
  {
    id: 4,
    ruleId: 'mock-rule-quota',
    credentialId: 'A1B2C3D4-3333-4000-8000-000000000003',
    credentialName: '方舟 Coding Plan',
    ruleType: 'quota_percent',
    metricId: 'fiveHour',
    cycleKey: '1796100000',
    severity: 'critical',
    message: '5 小时 用量 96%（严重）',
    channels: [
      { id: 'mock-channel-feishu', name: '飞书 · 运维群', type: 'feishu', status: 'sent' },
      { id: 'mock-channel-bark', name: 'Bark · iPhone', type: 'bark', status: 'sent' },
    ],
    status: 'sent',
    firedAt: Math.floor(now() / 1000) - 25 * 60,
  },
  {
    id: 3,
    ruleId: 'mock-rule-quota',
    credentialId: 'A1B2C3D4-3333-4000-8000-000000000003',
    credentialName: '方舟 Coding Plan',
    ruleType: 'quota_percent',
    metricId: 'fiveHour',
    cycleKey: '1796100000',
    severity: 'warning',
    message: '5 小时 用量 86%（警告）',
    channels: [{ id: 'mock-channel-feishu', name: '飞书 · 运维群', type: 'feishu', status: 'sent' }],
    status: 'sent',
    firedAt: Math.floor(now() / 1000) - 70 * 60,
  },
  {
    id: 2,
    ruleId: 'mock-rule-balance',
    credentialId: 'A1B2C3D4-2222-4000-8000-000000000002',
    credentialName: 'DeepSeek 生产号',
    ruleType: 'balance_below',
    metricId: 'balance',
    cycleKey: 'balance:2026-12-01',
    severity: 'warning',
    message: '余额 8.4 CNY 低于 10',
    channels: [
      { id: 'mock-channel-feishu', name: '飞书 · 运维群', type: 'feishu', status: 'sent' },
      { id: 'mock-channel-wecom', name: '企微 · 告警群', type: 'wecom', status: 'failed', error: 'HTTP 502' },
    ],
    status: 'failed',
    firedAt: Math.floor(now() / 1000) - 3 * 3600,
  },
  {
    id: 1,
    ruleId: 'mock-rule-quota',
    credentialId: 'A1B2C3D4-1111-4000-8000-000000000001',
    credentialName: 'GLM Coding 主号',
    ruleType: 'quota_percent',
    metricId: 'weekly',
    cycleKey: '1795800000',
    severity: 'warning',
    message: '周额度 用量 82%（警告）',
    channels: [{ type: 'policy', status: 'suppressed', error: 'quiet_hours' }],
    status: 'suppressed',
    firedAt: Math.floor(now() / 1000) - 5 * 3600,
  },
]

function cloneAlertChannel(channel: AlertChannel): AlertChannel {
  return { ...channel, config: { ...channel.config } }
}

function cloneAlertRule(rule: AlertRule): AlertRule {
  return { ...rule, threshold: { ...rule.threshold }, quietHours: { ...rule.quietHours } }
}

function mockAlertTarget(channelType: string, config: Record<string, unknown>): string {
  if (channelType === 'telegram') return `chat ${String(config.chatId ?? '')}`
  if (channelType === 'smtp') return `${String(config.host ?? '')}:${String(config.port ?? 587)}`
  const raw = String(config.webhookUrl ?? config.url ?? '')
  try {
    const parsed = new URL(raw)
    return `${parsed.protocol}//${parsed.host}/…`
  } catch {
    return raw || '—'
  }
}

export async function mockAlertChannels(): Promise<AlertChannel[]> {
  return mockAlertChannelState.map(cloneAlertChannel)
}

export async function mockCreateAlertChannel(input: AlertChannelInput): Promise<AlertChannel> {
  const createdAt = Math.floor(now() / 1000)
  const channel: AlertChannel = {
    id: `mock-channel-${createdAt}-${Math.random().toString(36).slice(2, 6)}`,
    type: input.type,
    name: input.name,
    enabled: input.enabled,
    target: mockAlertTarget(input.type, input.config),
    config: { ...input.config },
    createdAt,
    updatedAt: createdAt,
  }
  mockAlertChannelState = [channel, ...mockAlertChannelState]
  return cloneAlertChannel(channel)
}

export async function mockUpdateAlertChannel(
  id: string,
  input: Partial<AlertChannelInput>,
): Promise<AlertChannel> {
  const index = mockAlertChannelState.findIndex((channel) => channel.id === id)
  if (index < 0) throw new ApiError(404, 'alert channel not found')
  const current = mockAlertChannelState[index]
  const updated: AlertChannel = {
    ...current,
    name: input.name ?? current.name,
    enabled: input.enabled ?? current.enabled,
    config: { ...current.config, ...(input.config ?? {}) },
    updatedAt: Math.floor(now() / 1000),
  }
  updated.target = mockAlertTarget(updated.type, updated.config)
  mockAlertChannelState[index] = updated
  return cloneAlertChannel(updated)
}

export async function mockDeleteAlertChannel(id: string): Promise<void> {
  mockAlertChannelState = mockAlertChannelState.filter((channel) => channel.id !== id)
}

export async function mockTestAlertChannel(id: string): Promise<{ sent: boolean }> {
  if (!mockAlertChannelState.some((channel) => channel.id === id)) {
    throw new ApiError(404, 'alert channel not found')
  }
  return { sent: true }
}

export async function mockAlertRules(): Promise<AlertRule[]> {
  return mockAlertRuleState.map(cloneAlertRule)
}

export async function mockCreateAlertRule(input: AlertRuleInput): Promise<AlertRule> {
  const rule: AlertRule = {
    id: `mock-rule-${Math.floor(now() / 1000)}-${Math.random().toString(36).slice(2, 6)}`,
    credentialId: input.credentialId,
    credentialName: input.credentialId ? `账户 ${input.credentialId.slice(-4)}` : undefined,
    ruleType: input.ruleType,
    threshold: { ...input.threshold },
    cooldownSec: input.cooldownSec,
    quietHours: { ...input.quietHours },
    enabled: input.enabled,
  }
  mockAlertRuleState = [rule, ...mockAlertRuleState]
  return cloneAlertRule(rule)
}

export async function mockUpdateAlertRule(id: string, input: AlertRuleInput): Promise<AlertRule> {
  const index = mockAlertRuleState.findIndex((rule) => rule.id === id)
  if (index < 0) throw new ApiError(404, 'alert rule not found')
  const current = mockAlertRuleState[index]
  const updated: AlertRule = {
    ...current,
    credentialId: input.credentialId,
    credentialName: input.credentialId ? current.credentialName : undefined,
    ruleType: input.ruleType,
    threshold: { ...input.threshold },
    cooldownSec: input.cooldownSec,
    quietHours: { ...input.quietHours },
    enabled: input.enabled,
  }
  mockAlertRuleState[index] = updated
  return cloneAlertRule(updated)
}

export async function mockDeleteAlertRule(id: string): Promise<void> {
  mockAlertRuleState = mockAlertRuleState.filter((rule) => rule.id !== id)
}

export async function mockAlertHistory(): Promise<AlertHistoryEntry[]> {
  return mockAlertHistoryState.map((entry) => ({
    ...entry,
    channels: entry.channels.map((channel) => ({ ...channel })),
  }))
}

const MOCK_SECRET_PREFIXES = ['sk-', 'tp-', 'rt-', 'oc-', 'mt_', 'plan-']

/** Mirrors internal/crypto.MaskSecret so mock mode never shows a full key. */
function maskSecret(secret: string): string {
  const trimmed = secret.trim()
  if (!trimmed) return ''
  if (trimmed.length <= 8) return '****'
  const prefix = MOCK_SECRET_PREFIXES.find((candidate) => trimmed.startsWith(candidate)) ?? ''
  const payload = trimmed.slice(prefix.length)
  if (payload.length <= 4) return `${prefix}****`
  return `${prefix}****${payload.slice(-4)}`
}

function keySuffix(secret: string): string {
  const trimmed = secret.trim()
  return trimmed.length < 4 ? '' : trimmed.slice(-4)
}

let mockCredentialState: Credential[] | null = null
let mockCredentialCounter = 0

const MOCK_CREDENTIAL_ORDER_KEY = 'mytoken.mock.credentialOrder'

function readMockCredentialOrder(): string[] | null {
  if (typeof window === 'undefined') return null
  try {
    const raw = window.sessionStorage.getItem(MOCK_CREDENTIAL_ORDER_KEY)
    if (!raw) return null
    const parsed = JSON.parse(raw) as unknown
    return Array.isArray(parsed) && parsed.every((id) => typeof id === 'string')
      ? (parsed as string[])
      : null
  } catch {
    return null
  }
}

function rememberMockCredentialOrder(ids: string[]): void {
  if (typeof window === 'undefined') return
  try {
    window.sessionStorage.setItem(MOCK_CREDENTIAL_ORDER_KEY, JSON.stringify(ids))
  } catch {
    // Storage may be unavailable; the in-memory mock order still works.
  }
}

function applyStoredMockCredentialOrder(seed: Credential[]): Credential[] {
  const stored = readMockCredentialOrder()
  if (!stored || stored.length !== seed.length) return seed
  const byId = new Map(seed.map((credential) => [credential.id, credential]))
  if (!stored.every((id) => byId.has(id))) return seed
  return stored.map((id, index) => ({ ...byId.get(id)!, sortOrder: index }))
}

function seedMockCredentials(): Credential[] {
  const stamp = Math.floor(now() / 1000)
  return applyStoredMockCredentialOrder([
    {
      id: 'A1B2C3D4-1111-4000-8000-000000000001',
      name: 'GLM Coding 主号',
      providerId: 'glm',
      credentialKind: 'apiKey',
      keySuffix: '9f2a',
      maskedSecret: 'sk-****9f2a',
      metadata: {},
      sortOrder: 0,
      enabled: true,
      autoPaused: false,
      pauseReason: '',
      refreshIntervalSec: 300,
      createdAt: stamp - 86400,
      updatedAt: stamp - 3600,
    },
    {
      id: 'A1B2C3D4-2222-4000-8000-000000000002',
      name: 'DeepSeek 生产号',
      providerId: 'deepseek',
      credentialKind: 'apiKey',
      keySuffix: '4c81',
      maskedSecret: 'sk-****4c81',
      metadata: {},
      sortOrder: 1,
      enabled: false,
      autoPaused: false,
      pauseReason: '',
      refreshIntervalSec: 900,
      createdAt: stamp - 86400,
      updatedAt: stamp - 7200,
    },
    {
      id: 'A1B2C3D4-3333-4000-8000-000000000003',
      name: '方舟 Coding Plan',
      providerId: 'volcengine',
      credentialKind: 'accessKeyPair',
      keySuffix: 'X9Q2',
      maskedSecret: 'AK****X9Q2',
      metadata: { accessKeyID: 'AKLTdemo0000000000', region: 'cn-beijing', planType: 'coding' },
      sortOrder: 2,
      enabled: true,
      autoPaused: false,
      pauseReason: '',
      refreshIntervalSec: 300,
      createdAt: stamp - 86400,
      updatedAt: stamp - 3600,
    },
    {
      id: 'A1B2C3D4-4444-4000-8000-000000000004',
      name: 'NAS NewAPI',
      providerId: 'newAPI',
      credentialKind: 'bearerAPIKey',
      keySuffix: '881d',
      maskedSecret: 'tk-****881d',
      metadata: { baseURL: 'http://newapi:3000', userID: '1' },
      sortOrder: 3,
      enabled: true,
      autoPaused: false,
      pauseReason: '',
      refreshIntervalSec: 300,
      createdAt: stamp - 86400,
      updatedAt: stamp - 3600,
    },
    {
      id: 'A1B2C3D4-5555-4000-8000-000000000005',
      name: 'Routin Pro 主号',
      providerId: 'routin',
      credentialKind: 'bearerAPIKey',
      keySuffix: 'e10b',
      maskedSecret: 'rt-****e10b',
      metadata: { usageKind: 'tokenPack' },
      sortOrder: 4,
      enabled: true,
      autoPaused: false,
      pauseReason: '',
      refreshIntervalSec: 300,
      createdAt: stamp - 86400,
      updatedAt: stamp - 3600,
    },
    {
      id: 'A1B2C3D4-6666-4000-8000-000000000006',
      name: 'MiMo Token Plan',
      providerId: 'xiaomi',
      credentialKind: 'bearerAPIKey',
      keySuffix: '6a3f',
      maskedSecret: 'tp-****6a3f',
      metadata: { usageKind: 'plan' },
      sortOrder: 5,
      enabled: true,
      autoPaused: false,
      pauseReason: '',
      refreshIntervalSec: 900,
      createdAt: stamp - 86400,
      updatedAt: stamp - 7200,
    },
    {
      id: 'A1B2C3D4-7777-4000-8000-000000000007',
      name: 'OpenCode Go Plus',
      providerId: 'opencode',
      credentialKind: 'bearerAPIKey',
      keySuffix: '772c',
      maskedSecret: 'oc-****772c',
      metadata: {},
      sortOrder: 6,
      enabled: true,
      autoPaused: true,
      pauseReason: 'credential test returned unauthorized',
      refreshIntervalSec: 300,
      createdAt: stamp - 86400,
      updatedAt: stamp - 1800,
    },
    {
      id: 'A1B2C3D4-8888-4000-8000-000000000008',
      name: 'CommandCode 备用',
      providerId: 'commandCode',
      credentialKind: 'bearerAPIKey',
      keySuffix: '129e',
      maskedSecret: 'cc-****129e',
      metadata: {},
      sortOrder: 7,
      enabled: true,
      autoPaused: false,
      pauseReason: '',
      refreshIntervalSec: 900,
      createdAt: stamp - 86400,
      updatedAt: stamp - 7200,
    },
    {
      id: 'A1B2C3D4-9999-4000-8000-000000000009',
      name: '阶跃星辰 API',
      providerId: 'stepfun',
      credentialKind: 'apiKey',
      keySuffix: '7c2d',
      maskedSecret: 'sk-****7c2d',
      metadata: { usageKind: 'api' },
      sortOrder: 8,
      enabled: true,
      autoPaused: false,
      pauseReason: '',
      refreshIntervalSec: 900,
      createdAt: stamp - 86400,
      updatedAt: stamp - 3600,
    },
    {
      id: 'A1B2C3D4-AAAA-4000-8000-00000000000A',
      name: '阶跃星辰 Step Plan',
      providerId: 'stepfun',
      credentialKind: 'apiKey',
      keySuffix: '4f81',
      maskedSecret: 'sk-****4f81',
      metadata: { usageKind: 'plan' },
      sortOrder: 9,
      enabled: true,
      autoPaused: false,
      pauseReason: '',
      refreshIntervalSec: 900,
      createdAt: stamp - 86400,
      updatedAt: stamp - 3600,
    },
    {
      id: 'A1B2C3D4-BBBB-4000-8000-00000000000B',
      name: 'MiniMax M Plan',
      providerId: 'minimax',
      credentialKind: 'apiKey',
      keySuffix: '3a91',
      maskedSecret: 'sk-****3a91',
      metadata: { usageKind: 'plan' },
      sortOrder: 10,
      enabled: true,
      autoPaused: false,
      pauseReason: '',
      refreshIntervalSec: 300,
      createdAt: stamp - 86400,
      updatedAt: stamp - 3600,
    },
    {
      id: 'A1B2C3D4-CCCC-4000-8000-00000000000C',
      name: 'MiniMax Admin',
      providerId: 'minimax',
      credentialKind: 'apiKey',
      keySuffix: '5b20',
      maskedSecret: 'sk-****5b20',
      metadata: { usageKind: 'api' },
      sortOrder: 11,
      enabled: true,
      autoPaused: false,
      pauseReason: '',
      refreshIntervalSec: 900,
      createdAt: stamp - 86400,
      updatedAt: stamp - 3600,
    },
    {
      id: 'A1B2C3D4-DDDD-4000-8000-00000000000D',
      name: 'OpenDesign 主力',
      providerId: 'opendesign',
      credentialKind: 'apiKey',
      keySuffix: '7c1d',
      maskedSecret: 'vela_…****7c1d',
      metadata: { workspaceId: 'ws-demo', balanceWarningThreshold: '1' },
      sortOrder: 12,
      enabled: true,
      autoPaused: false,
      pauseReason: '',
      refreshIntervalSec: 300,
      createdAt: stamp - 86400,
      updatedAt: stamp - 3600,
    },
    {
      id: 'A1B2C3D4-EEEE-4000-8000-00000000000E',
      name: 'Grsai 主力',
      providerId: 'grsai',
      credentialKind: 'apiKey',
      keySuffix: '8d3e',
      maskedSecret: 'sk-****8d3e',
      metadata: { balanceWarningThreshold: '500' },
      sortOrder: 13,
      enabled: true,
      autoPaused: false,
      pauseReason: '',
      refreshIntervalSec: 900,
      createdAt: stamp - 86400,
      updatedAt: stamp - 3600,
    },
  ])
}

function credentialStore(): Credential[] {
  if (mockCredentialState === null) mockCredentialState = seedMockCredentials()
  return mockCredentialState
}

function cloneCredential(credential: Credential): Credential {
  return { ...credential, metadata: { ...credential.metadata } }
}

function nextMockCredentialId(): string {
  mockCredentialCounter += 1
  return `mock-credential-${String(mockCredentialCounter).padStart(4, '0')}`
}

export function mockListCredentials(): Credential[] {
  return [...credentialStore()]
    .sort((a, b) => a.sortOrder - b.sortOrder || a.createdAt - b.createdAt || a.id.localeCompare(b.id))
    .map(cloneCredential)
}

export function mockCreateCredential(input: CredentialInput): Credential {
  const name = input.name.trim()
  if (!name) throw new ApiError(400, 'name must not be empty')
  if (name.toLowerCase().startsWith('plan-')) throw new ApiError(400, 'name must not start with plan-')
  const secret = (input.secret ?? '').trim()
  if (!secret) throw new ApiError(400, 'secret is required')
  if (input.providerId === 'routin' && (!secret.startsWith('plan-') || secret.length < 9)) {
    throw new ApiError(400, 'routin secret must start with plan- and contain at least 4 more characters')
  }
  const store = credentialStore()
  const stamp = Math.floor(now() / 1000)
  const credential: Credential = {
    id: nextMockCredentialId(),
    name,
    providerId: input.providerId,
    credentialKind: input.credentialKind,
    keySuffix: keySuffix(secret),
    maskedSecret: maskSecret(secret),
    metadata: { ...input.metadata },
    sortOrder: input.sortOrder ?? store.length,
    enabled: input.enabled ?? true,
    autoPaused: false,
    pauseReason: '',
    refreshIntervalSec: input.refreshIntervalSec,
    createdAt: stamp,
    updatedAt: stamp,
  }
  store.push(credential)
  return cloneCredential(credential)
}

export function mockUpdateCredential(
  id: string,
  input: Partial<CredentialInput>,
): Credential {
  const store = credentialStore()
  const index = store.findIndex((credential) => credential.id === id)
  if (index < 0) throw new ApiError(404, 'credential not found')
  const current = store[index]
  const next: Credential = { ...current, metadata: { ...current.metadata } }
  if (input.name !== undefined) next.name = input.name.trim()
  if (input.providerId !== undefined) next.providerId = input.providerId
  if (input.credentialKind !== undefined) next.credentialKind = input.credentialKind
  if (input.metadata !== undefined) next.metadata = { ...input.metadata }
  if (input.sortOrder !== undefined) next.sortOrder = input.sortOrder
  if (input.enabled !== undefined) next.enabled = input.enabled
  if (input.refreshIntervalSec !== undefined) next.refreshIntervalSec = input.refreshIntervalSec
  const secret = (input.secret ?? '').trim()
  if (secret) {
    next.maskedSecret = maskSecret(secret)
    next.keySuffix = keySuffix(secret)
    next.autoPaused = false
    next.pauseReason = ''
  }
  next.updatedAt = Math.floor(now() / 1000)
  store[index] = next
  return cloneCredential(next)
}

export function mockDeleteCredential(id: string): void {
  const store = credentialStore()
  const index = store.findIndex((credential) => credential.id === id)
  if (index < 0) throw new ApiError(404, 'credential not found')
  store.splice(index, 1)
}

export async function mockTestCredential(id: string): Promise<CredentialTestResult> {
  const credential = credentialStore().find((entry) => entry.id === id)
  if (!credential) throw new ApiError(404, 'credential not found')
  await new Promise((resolve) => setTimeout(resolve, 240))
  if (credential.autoPaused) {
    return { status: 'unauthorized', message: 'credential test returned unauthorized' }
  }
  return { status: 'ok' }
}

export function mockReorderCredentials(ids: string[]): Credential[] {
  const store = credentialStore()
  const byId = new Map(store.map((item) => [item.id, item]))
  if (ids.length !== store.length || new Set(ids).size !== store.length) {
    throw new ApiError(400, 'invalid_reorder', { code: 'invalid_reorder' })
  }
  const reordered = ids.map((id, index) => {
    const found = byId.get(id)
    if (!found) throw new ApiError(400, 'invalid_reorder', { code: 'invalid_reorder' })
    return { ...found, sortOrder: index, updatedAt: Math.floor(now() / 1000) }
  })
  mockCredentialState = reordered
  rememberMockCredentialOrder(ids)
  return mockListCredentials()
}

let mockEmbedPolicyState: EmbedPolicy = {
  enabled: false,
  requireToken: false,
  forceHideBalance: true,
  frameAncestors: "'self'",
}

export async function mockGetEmbedPolicy(): Promise<EmbedPolicy> {
  return { ...mockEmbedPolicyState }
}

export async function mockUpdateEmbedPolicy(patch: Partial<EmbedPolicy>): Promise<EmbedPolicy> {
  mockEmbedPolicyState = {
    enabled: patch.enabled ?? mockEmbedPolicyState.enabled,
    requireToken: patch.requireToken ?? mockEmbedPolicyState.requireToken,
    forceHideBalance: patch.forceHideBalance ?? mockEmbedPolicyState.forceHideBalance,
    frameAncestors:
      patch.frameAncestors !== undefined
        ? patch.frameAncestors.trim() || "'self'"
        : mockEmbedPolicyState.frameAncestors,
  }
  return { ...mockEmbedPolicyState }
}

export function mockExportDiagnostics(): { blob: Blob; filename: string } {
  const payload = {
    generatedAt: Math.floor(now() / 1000),
    version: '0.0.2-mock',
    uptimeSeconds: 3600,
    config: {
      metricsEnabled: false,
      metricsPublic: false,
      allowPrivateUpstream: false,
      cookieSecure: 'auto',
      embedPolicy: mockEmbedPolicyState,
    },
    database: { schemaVersion: 3, journalMode: 'wal' },
    accounts: credentialStore().map((item) => ({
      id: item.id,
      name: item.name,
      providerId: item.providerId,
      secretMasked: item.maskedSecret,
      enabled: item.enabled,
    })),
  }
  const date = new Date().toISOString().slice(0, 10).replaceAll('-', '')
  return {
    blob: new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' }),
    filename: `mytoken-diagnostics-${date}.json`,
  }
}

let mockLLMSettingsState: LLMSettings = {
  enabled: true,
  provider: 'deepseek',
  baseUrl: 'https://api.deepseek.com/v1',
  model: 'deepseek-chat',
  apiKeyMasked: 'sk-****demo',
  cacheTtlMinutes: 10,
  source: 'db',
}

function mockMaskSecret(secret: string): string {
  const trimmed = secret.trim()
  if (!trimmed) return ''
  if (trimmed.length <= 8) return '****'
  const prefix =
    ['sk-', 'tp-', 'rt-', 'oc-', 'mt_', 'plan-'].find((item) => trimmed.startsWith(item)) ?? ''
  const payload = trimmed.slice(prefix.length)
  if (payload.length <= 4) return `${prefix}****`
  return `${prefix}****${payload.slice(-4)}`
}

/**
 * Demo-mode model validation. Only DeepSeek has a fixed, well-known model list,
 * so a name like "deepseek-flash" reproduces the production invalid-model error
 * for the settings test and the insights panel.
 */
function mockModelError(
  provider: string,
  model: string,
): { code: string; message: string } | null {
  const trimmed = model.trim()
  if (
    provider === 'deepseek' &&
    trimmed &&
    trimmed !== 'deepseek-chat' &&
    trimmed !== 'deepseek-reasoner'
  ) {
    return {
      code: 'llm_invalid_model',
      message: `模型不存在或不可用：${trimmed}；请在「系统设置 → AI 分析」中获取可用模型`,
    }
  }
  return null
}

export function mockGetLLMSettings(): LLMSettings {
  return { ...mockLLMSettingsState }
}

export function mockSaveLLMSettings(input: LLMSettingsInput): LLMSettings {
  mockLLMSettingsState = {
    enabled: input.enabled,
    provider: input.provider,
    baseUrl: input.baseUrl,
    model: input.model,
    apiKeyMasked: input.apiKey?.trim()
      ? mockMaskSecret(input.apiKey)
      : mockLLMSettingsState.apiKeyMasked,
    cacheTtlMinutes: input.cacheTtlMinutes ?? mockLLMSettingsState.cacheTtlMinutes,
    source: 'db',
  }
  return { ...mockLLMSettingsState }
}

export function mockTestLLMSettings(input: LLMSettingsInput): LLMTestResult {
  if (!input.provider.trim()) {
    return { ok: false, message: '请选择供应商' }
  }
  if ((input.provider === 'custom' || input.provider === 'newapi') && !input.baseUrl.trim()) {
    return { ok: false, message: '该供应商必须填写 Base URL' }
  }
  if (input.provider !== 'ollama' && !input.apiKey?.trim() && !mockLLMSettingsState.apiKeyMasked) {
    return { ok: false, message: '请填写 API Key' }
  }
  const modelProblem = mockModelError(input.provider, input.model)
  if (modelProblem) {
    return { ok: false, ...modelProblem }
  }
  return { ok: true, message: '连接成功，模型已响应' }
}

/**
 * Demo-mode model lists. These mirror what a provider's /models endpoint would
 * return; the settings page itself never hard-codes a model recommendation.
 */
const MOCK_MODEL_LISTS: Record<string, string[]> = {
  openai: ['gpt-4o', 'gpt-4o-mini'],
  deepseek: ['deepseek-chat', 'deepseek-reasoner'],
  glm: ['glm-4.5', 'glm-4.6', 'glm-5.3'],
  xiaomi: ['mimo-v2.5', 'mimo-v2.5-pro'],
  volcengine: ['ep-20260101-demo'],
  newapi: ['gpt-4o-mini', 'deepseek-chat'],
  moonshot: ['moonshot-v1-8k', 'moonshot-v1-32k'],
  qwen: ['qwen-plus', 'qwen-turbo'],
  anthropic: ['claude-haiku-5-5', 'claude-sonnet-5-5'],
  gemini: ['gemini-2.0-flash', 'gemini-2.5-pro'],
  ollama: ['llama3.1', 'qwen2.5'],
  custom: ['gpt-4o-mini', 'my-model'],
}

export function mockListLLMModels(input: LLMModelsInput): LLMModelsResult {
  if (!input.provider.trim()) {
    return { ok: false, models: [], message: '请选择供应商' }
  }
  if ((input.provider === 'custom' || input.provider === 'newapi') && !input.baseUrl.trim()) {
    return { ok: false, models: [], message: '该供应商必须填写 Base URL' }
  }
  if (input.provider !== 'ollama' && !input.apiKey?.trim() && !mockLLMSettingsState.apiKeyMasked) {
    return { ok: false, models: [], message: '请填写 API Key' }
  }
  const models = [...(MOCK_MODEL_LISTS[input.provider] ?? [])].sort()
  if (models.length === 0) {
    return { ok: true, models: [], message: '该 Key/套餐没有返回可用模型' }
  }
  return { ok: true, models }
}

/** Demo-mode AI analysis. Every account name and number is fabricated. */
export function mockInsights(query: InsightsQuery): InsightsResponse {
  if (!mockLLMSettingsState.enabled) {
    return {
      enabled: false,
      reason: 'not_configured',
      provider: '',
      model: '',
      generatedAt: null,
      dataWindow: null,
      summary: '',
      highlights: [],
      suggestions: [],
      caveats: [],
      cached: false,
      cacheTtlMinutes: mockLLMSettingsState.cacheTtlMinutes,
      stats: null,
    }
  }
  const modelProblem = mockModelError(
    mockLLMSettingsState.provider,
    mockLLMSettingsState.model,
  )
  if (modelProblem) {
    throw new ApiError(502, modelProblem.message, { code: modelProblem.code })
  }
  const minutes = query.windowMinutes ?? (query.range === '7d' ? 10080 : 1440)
  const to = Math.floor(now() / 1000)
  const from = to - minutes * 60
  const range = query.range ?? (minutes === 10080 ? '7d' : '24h')
  return {
    enabled: true,
    reason: null,
    provider: 'deepseek',
    model: 'deepseek-chat',
    generatedAt: to,
    dataWindow: {
      range,
      windowMinutes: minutes,
      from,
      to,
      bucketSec: minutes <= 1440 ? 300 : 3600,
      historyDays: 12.4,
    },
    summary:
      '近 24 小时整体平稳；GLM 主号 5 小时配额已用 88%，按当前速度约 3 小时后触顶，是当前最需要关注的账户。',
    highlights: [
      {
        tone: 'warning',
        title: 'GLM 主号接近配额上限',
        detail: '当前 88%，窗口峰值 92%，过去 2 小时上升 24 个百分点。',
        account: 'GLM 主号',
      },
      {
        tone: 'good',
        title: 'DeepSeek 余额消耗放缓',
        detail: '日均消耗 ¥6.4，较前一日下降 18%，预计仍可用 12 天。',
        account: 'DeepSeek 主号',
      },
      {
        tone: 'info',
        title: '同步可用率稳定',
        detail: '近 24 小时 42 次同步中 41 次成功，可用率 97.6%。',
        account: null,
      },
    ],
    suggestions: [
      {
        priority: 'high',
        text: '在下一个 5 小时窗口前暂停非必要的批量任务，或临时切换到备用凭证。',
        reason: '按当前消耗速度，配额将在约 3 小时后触顶。',
      },
      {
        priority: 'medium',
        text: '为 GLM 主号补充一条 80% 告警规则，并确认通知渠道可达。',
        reason: '窗口峰值已达 92%，现有告警未覆盖该账户。',
      },
      {
        priority: 'low',
        text: '检查 Kimi 账户近 6 小时无新增采样的问题。',
        reason: '该账户最近一次成功同步已超过 6 小时。',
      },
    ],
    caveats: [
      '日均消耗由当前窗口线性折算，窗口越短波动越大。',
      '分析仅基于本地已同步的聚合数据，不包含供应商侧的实际账单。',
    ],
    cached: false,
    cacheTtlMinutes: mockLLMSettingsState.cacheTtlMinutes,
    stats: {
      durationMs: 1840,
      inputTokens: 1280,
      outputTokens: 420,
      totalTokens: 1700,
      provider: 'deepseek',
      model: 'deepseek-chat',
      cached: false,
      generatedAt: to,
    },
  }
}

/** Demo-mode AI selection advice. Derived only from the submitted facts. */
export function mockSelectionAdvice(request: SelectionAdviceRequest): SelectionAdviceResponse {
  if (!mockLLMSettingsState.enabled) {
    return {
      enabled: false,
      reason: 'not_configured',
      provider: '',
      model: '',
      generatedAt: null,
      cached: false,
      sections: { summary: '', reasons: [], caveats: [] },
    }
  }
  const modelProblem = mockModelError(mockLLMSettingsState.provider, mockLLMSettingsState.model)
  if (modelProblem) {
    throw new ApiError(502, modelProblem.message, { code: modelProblem.code })
  }
  const tierLabels: Record<SelectionAdviceRequest['tier'], string> = {
    economy: '经济',
    balanced: '均衡',
    quality: '效果',
  }
  const tierText = tierLabels[request.tier] ?? request.tier
  const taskLabel = request.task
  const modelNames = request.modelFacts.map((item) => item.name).filter(Boolean)
  const platformNames = request.platformFacts.map((item) => item.name).filter(Boolean)
  const generatedAt = Math.floor(now() / 1000)
  return {
    enabled: true,
    reason: null,
    provider: mockLLMSettingsState.provider,
    model: mockLLMSettingsState.model,
    generatedAt,
    cached: false,
    sections: {
      summary: `按「${taskLabel}」任务与「${tierText}」预算档，演示建议优先试用 ${
        modelNames.slice(0, 2).join('、') || '当前推荐候选'
      }；已对接平台：${platformNames.slice(0, 3).join('、') || '暂无'}。（演示数据）`,
      reasons: request.modelFacts.slice(0, 3).map((item, index) => {
        return `${index + 1}. ${item.name}（${item.vendor}）：${item.priceText}；${item.speedText}；${item.qualityText}（${item.sourceText}）。`
      }),
      caveats: [
        '演示模式生成的示例解读，不代表真实模型评测结果。',
        '价格与基准为公开数据快照，请以平台实际账单与模型列表为准。',
      ],
    },
  }
}
