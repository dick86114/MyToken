import type { AccountSnapshot, Credential, ExtensionSettings, NormalizedMetric } from '../../src/domain/types'

/** Deterministic demo state used for 2x visual acceptance screenshots. */

export const IDS = {
  routin: '11111111-1111-4111-8111-111111111111',
  deepseek: '22222222-2222-4222-8222-222222222222',
  glm: '33333333-3333-4333-8333-333333333333',
  volcengine: '44444444-4444-4444-8444-444444444444',
  xiaomi: '55555555-5555-4555-8555-555555555555',
  newapi: '66666666-6666-4666-8666-666666666666',
  opencode: '77777777-7777-4777-8777-777777777777',
  commandcode: '88888888-8888-4888-8888-888888888888',
} as const

export function todayAt(hour: number, minute: number): number {
  const date = new Date()
  date.setHours(hour, minute, 0, 0)
  return Math.floor(date.getTime() / 1000)
}

function metric(overrides: Partial<NormalizedMetric> & Pick<NormalizedMetric, 'id' | 'label' | 'semantic'>): NormalizedMetric {
  return {
    usedPercent: null,
    balanceValue: null,
    value: null,
    currency: '',
    resetAt: null,
    ...overrides,
  }
}

function snapshot(
  credentialId: string,
  providerId: Credential['providerId'],
  fields: Partial<AccountSnapshot>,
): AccountSnapshot {
  return {
    credentialId,
    providerId,
    kind: 'periodic',
    planName: '',
    statusText: '',
    billingMode: '',
    subscriptionEndAt: null,
    healthStatus: 'normal',
    fetchedAt: todayAt(17, 42),
    allowedModels: [],
    metrics: [],
    lastError: '',
    autoPaused: false,
    pauseReason: '',
    cooldownUntil: null,
    ...fields,
  }
}

function credential(
  id: string,
  name: string,
  providerId: Credential['providerId'],
  credentialKind: Credential['credentialKind'],
  metadata: Record<string, string>,
  index: number,
  isEnabled = true,
): Credential {
  return { id, name, providerId, credentialKind, isEnabled, sortOrder: index, metadata, keySuffix: '9f2a' }
}

export const SETTINGS: ExtensionSettings = {
  mode: 'standalone',
  refreshMinutes: 5,
  appearance: 'light',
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

export function standaloneSeed(appearance: 'light' | 'dark' = 'light') {
  const now = todayAt(17, 42)
  const credentials: Credential[] = [
    credential(IDS.routin, 'Routin Pro 主号', 'routin', 'bearerAPIKey', { usageKind: 'periodic' }, 0),
    credential(IDS.deepseek, 'DeepSeek 生产号', 'deepseek', 'apiKey', { balanceWarningThreshold: '10' }, 1),
    credential(IDS.glm, '智谱 GLM Coding', 'glm', 'apiKey', {}, 2),
    credential(IDS.volcengine, '火山方舟 Coding Plan', 'volcengine', 'accessKeyPair', { region: 'cn-beijing', planType: 'coding' }, 3),
    credential(IDS.xiaomi, '小米 MiMo Token Plan', 'xiaomi', 'bearerAPIKey', { usageKind: 'plan' }, 4),
  ]
  const snapshots: Record<string, AccountSnapshot> = {
    [IDS.routin]: snapshot(IDS.routin, 'routin', {
      planName: 'Routin Pro',
      kind: 'periodic',
      subscriptionEndAt: now + 5 * 86400,
      metrics: [
        metric({ id: 'fiveHour', label: '5 小时', semantic: 'usedQuota', usedPercent: 18, currency: 'USD', resetAt: now + 4 * 3600 + 6 * 60 }),
        metric({ id: 'weekly', label: '周', semantic: 'usedQuota', usedPercent: 41, currency: 'USD', resetAt: now + 5 * 86400 }),
      ],
    }),
    [IDS.deepseek]: snapshot(IDS.deepseek, 'deepseek', {
      kind: 'balance',
      planName: 'API 余额',
      subscriptionEndAt: now + 14 * 86400,
      metrics: [
        metric({ id: 'balance', label: '余额', semantic: 'balance', balanceValue: 36.8, currency: 'CNY' }),
        metric({ id: 'grantedBalance', label: '赠金余额', semantic: 'value', value: 6.8, currency: 'CNY' }),
        metric({ id: 'toppedUpBalance', label: '充值余额', semantic: 'value', value: 30, currency: 'CNY' }),
        metric({ id: 'availability', label: '账户状态', semantic: 'status', value: 1 }),
      ],
    }),
    [IDS.glm]: snapshot(IDS.glm, 'glm', {
      planName: 'Coding Plan',
      metrics: [
        metric({ id: 'five-hour', label: '5 小时用量', semantic: 'usedQuota', usedPercent: 32, resetAt: now + 3 * 3600 + 24 * 60 }),
        metric({ id: 'weekly', label: '每周用量', semantic: 'usedQuota', usedPercent: 61, resetAt: now + 4 * 86400 + 5 * 3600 }),
      ],
    }),
    [IDS.volcengine]: snapshot(IDS.volcengine, 'volcengine', {
      planName: 'Coding Plan',
      healthStatus: 'warning',
      metrics: [
        metric({ id: 'fiveHour', label: '5 小时', semantic: 'usedQuota', usedPercent: 86, resetAt: now + 52 * 60 }),
        metric({ id: 'weekly', label: '周', semantic: 'usedQuota', usedPercent: 74, resetAt: now + 2 * 86400 + 11 * 3600 }),
      ],
    }),
    [IDS.xiaomi]: snapshot(IDS.xiaomi, 'xiaomi', {
      planName: 'Token Plan',
      metrics: [
        metric({ id: 'plan-total', label: '套餐周期', semantic: 'usedQuota', usedPercent: 54, resetAt: now + 20 * 86400 }),
        metric({ id: 'plan-status', label: '订阅状态', semantic: 'status', value: 1 }),
      ],
    }),
  }

  return {
    'mytoken.config': {
      settings: { ...SETTINGS, appearance },
      credentials,
      displayOrder: credentials.map((item) => item.id),
      secrets: {},
      backupSettings: {},
      updatedAt: Date.now(),
    },
    'mytoken.snapshots': snapshots,
    'mytoken.refresh': now,
    'mytoken.docker': { refreshedAt: 0, cooldownRemainingSeconds: 0, lastError: '', connected: false },
    'mytoken.icon': { switched: false, lastPercent: null, lastMetricId: null, threshold: 80 },
    'mytoken.alerts': {},
  }
}

export function dockerSeed(appearance: 'light' | 'dark' = 'light') {
  const now = todayAt(17, 40)
  const credentials: Credential[] = [
    credential(IDS.glm, 'GLM Coding 主号', 'glm', 'apiKey', {}, 0),
    credential(IDS.deepseek, 'DeepSeek 生产号', 'deepseek', 'apiKey', {}, 1),
    credential(IDS.newapi, 'NAS NewAPI', 'newAPI', 'bearerAPIKey', { baseURL: 'https://newapi.home:3000', userID: '1' }, 2),
    credential(IDS.opencode, 'OpenCode Go Plus', 'opencode', 'bearerAPIKey', {}, 3),
    credential(IDS.commandcode, 'CommandCode 主号', 'commandCode', 'bearerAPIKey', {}, 4),
  ]
  const snapshots: Record<string, AccountSnapshot> = {
    [IDS.glm]: snapshot(IDS.glm, 'glm', {
      planName: 'Coding Plan',
      fetchedAt: now,
      metrics: [
        metric({ id: 'five-hour', label: '5 小时用量', semantic: 'usedQuota', usedPercent: 32, resetAt: now + 3 * 3600 + 24 * 60 }),
        metric({ id: 'weekly', label: '每周用量', semantic: 'usedQuota', usedPercent: 61, resetAt: now + 4 * 86400 + 5 * 3600 }),
      ],
    }),
    [IDS.deepseek]: snapshot(IDS.deepseek, 'deepseek', {
      kind: 'balance',
      planName: 'API · CNY',
      fetchedAt: now,
      subscriptionEndAt: now + 14 * 86400,
      metrics: [
        metric({ id: 'balance', label: '余额', semantic: 'balance', balanceValue: 36.8, currency: 'CNY' }),
        metric({ id: 'grantedBalance', label: '赠金余额', semantic: 'value', value: 6.8, currency: 'CNY' }),
        metric({ id: 'toppedUpBalance', label: '充值余额', semantic: 'value', value: 30, currency: 'CNY' }),
      ],
    }),
    [IDS.newapi]: snapshot(IDS.newapi, 'newAPI', {
      planName: 'newapi.home:3000',
      fetchedAt: now,
      metrics: [
        metric({ id: 'quota-progress', label: '总额度已用', semantic: 'usedQuota', usedPercent: 28, currency: '$' }),
        metric({ id: 'today-token', label: '今日 Token', semantic: 'value', value: 1_840_000 }),
        metric({ id: 'rpm', label: 'RPM', semantic: 'value', value: 18 }),
      ],
    }),
    [IDS.opencode]: snapshot(IDS.opencode, 'opencode', {
      planName: 'Go Plus',
      healthStatus: 'critical',
      fetchedAt: now,
      metrics: [
        metric({ id: 'fiveHour', label: '5 小时', semantic: 'usedQuota', usedPercent: 96, currency: '$', resetAt: now + 18 * 60 }),
        metric({ id: 'weekly', label: '周', semantic: 'usedQuota', usedPercent: 88, currency: '$', resetAt: now + 86400 + 14 * 3600 }),
        metric({ id: 'monthly', label: '月', semantic: 'usedQuota', usedPercent: 72, currency: '$', resetAt: now + 9 * 86400 }),
      ],
    }),
    [IDS.commandcode]: snapshot(IDS.commandcode, 'commandCode', {
      planName: '周期 + 余额',
      fetchedAt: now,
      // Deliberately matches the adapter: the monthly window is emitted first.
      metrics: [
        metric({ id: 'credit-progress', label: '月', semantic: 'usedQuota', usedPercent: 50, currency: '$', resetAt: now + 9 * 86400 }),
        metric({ id: 'credit-balance', label: '剩余额度', semantic: 'value', value: 24.6, currency: '$' }),
        metric({ id: 'five-hour', label: '5 小时', semantic: 'usedQuota', usedPercent: 42, currency: '$', resetAt: now + 2 * 3600 + 40 * 60 }),
        metric({ id: 'weekly', label: '周', semantic: 'usedQuota', usedPercent: 55, currency: '$', resetAt: now + 3 * 86400 + 9 * 3600 }),
      ],
    }),
  }

  return {
    'mytoken.config': {
      settings: {
        ...SETTINGS,
        mode: 'docker',
        appearance,
        dockerBaseUrl: 'https://mytoken.home',
      },
      credentials: [],
      displayOrder: [],
      secrets: {},
      backupSettings: {},
      updatedAt: Date.now(),
    },
    'mytoken.dockerCache': {
      credentials,
      displayOrder: credentials.map((item) => item.id),
      snapshots,
      refreshedAt: now,
    },
    'mytoken.docker': {
      refreshedAt: now,
      cooldownRemainingSeconds: 18,
      lastError: '',
      connected: true,
    },
    'mytoken.refresh': now,
    'mytoken.alerts': {},
  }
}

export function optionsSeed(appearance: 'light' | 'dark' = 'light') {
  const base = standaloneSeed(appearance)
  const now = todayAt(17, 42)
  const newapi = credential(
    IDS.newapi,
    'NAS NewAPI',
    'newAPI',
    'bearerAPIKey',
    { baseURL: 'https://newapi.home:3000', userID: '1' },
    4,
  )
  const commandcode = credential(IDS.commandcode, 'CommandCode 备用', 'commandCode', 'bearerAPIKey', {}, 5, false)
  const xiaomi = base['mytoken.config'].credentials.find((item) => item.id === IDS.xiaomi)!
  const opencode = credential(IDS.opencode, 'OpenCode 测试环境', 'opencode', 'bearerAPIKey', {}, 7, false)
  const credentials = [
    base['mytoken.config'].credentials[0],
    base['mytoken.config'].credentials[1],
    base['mytoken.config'].credentials[2],
    base['mytoken.config'].credentials[3],
    newapi,
    commandcode,
    { ...xiaomi, sortOrder: 6 },
    opencode,
  ]
  const snapshots = {
    ...base['mytoken.snapshots'],
    [IDS.newapi]: snapshot(IDS.newapi, 'newAPI', {
      planName: 'newapi.home:3000',
      metrics: [
        metric({ id: 'quota-progress', label: '总额度已用', semantic: 'usedQuota', usedPercent: 28, currency: '$' }),
        metric({ id: 'today-token', label: '今日 Token', semantic: 'value', value: 1_840_000 }),
        metric({ id: 'rpm', label: 'RPM', semantic: 'value', value: 18 }),
      ],
    }),
  }
  return {
    ...base,
    'mytoken.config': {
      ...base['mytoken.config'],
      // Keep the icon palette paired with the captured page theme so the
      // toolbar previews are deterministic regardless of the host OS.
      settings: { ...base['mytoken.config'].settings, iconColorScheme: appearance },
      credentials,
      displayOrder: credentials.map((item) => item.id),
    },
    'mytoken.snapshots': snapshots,
    'mytoken.refresh': now,
  }
}

export function onboardingSeed() {
  return {
    'mytoken.config': {
      settings: { ...SETTINGS, mode: 'unconfigured' },
      credentials: [],
      displayOrder: [],
      secrets: {},
      backupSettings: {},
      updatedAt: Date.now(),
    },
    'mytoken.snapshots': {},
    'mytoken.docker': { refreshedAt: 0, cooldownRemainingSeconds: 0, lastError: '', connected: false },
    'mytoken.refresh': 0,
  }
}
