import type { CredentialKind, ProviderID } from './types'

export interface ProviderCapabilities {
  fiveHour: boolean
  weekly: boolean
  balance: boolean
  remainingQuota: boolean
  resetTime: boolean
}

export interface ProviderVariant {
  variantId: string
  displayName: string
  capabilities: ProviderCapabilities
}

export type ProviderFieldType = 'text' | 'password' | 'number' | 'select'

export interface ProviderField {
  key: string
  label: string
  type: ProviderFieldType
  required?: boolean
  placeholder?: string
  hint?: string
  min?: number
  step?: number
  options?: Array<{ value: string; label: string }>
  defaultValue?: string
  /** Values that trigger a different default base URL (e.g. xiaomi api/plan). */
  connector?: 'url-variant'
  /**
   * Label/help text that changes with the selected `usageKind` (e.g. MiniMax
   * asks for a 订阅 Key in plan mode but an Admin Key in api mode).
   */
  variants?: Record<string, Pick<ProviderField, 'label' | 'hint' | 'placeholder'>>
}

/** Resolves the field copy for the selected variant, falling back to the base. */
export function resolveField(field: ProviderField, usageKind?: string): ProviderField {
  const override = usageKind ? field.variants?.[usageKind] : undefined
  return override ? { ...field, ...override, variants: field.variants } : field
}

export interface ProviderDefinition {
  providerId: ProviderID
  displayName: string
  shortName: string
  credentialKinds: CredentialKind[]
  capabilities: ProviderCapabilities
  variants?: ProviderVariant[]
  defaultBaseURL: string
  /** Hostnames used for the active-tab light highlight. */
  siteHosts: string[]
  /** GLM deliberately has no balance concept. */
  hasBalanceWarning: boolean
  fields: ProviderField[]
}

export const PROVIDER_CAPABILITIES = {
  schemaVersion: 1,
  healthThresholds: { warningUsedPercent: 80, criticalUsedPercent: 95 },
} as const

const BASE_FIELDS: ProviderField[] = [
  { key: 'name', label: '凭证名称', type: 'text', required: true, placeholder: '例如：生产环境主号' },
]

const BALANCE_THRESHOLD_FIELD: ProviderField = {
  key: 'balanceWarningThreshold',
  label: '低余额预警阈值',
  type: 'number',
  min: 0,
  step: 1,
  placeholder: '可选',
}

export const PROVIDERS: Record<ProviderID, ProviderDefinition> = {
  routin: {
    providerId: 'routin',
    displayName: 'Routin',
    shortName: 'Routin',
    credentialKinds: ['bearerAPIKey'],
    capabilities: { fiveHour: true, weekly: true, balance: false, remainingQuota: true, resetTime: true },
    defaultBaseURL: 'https://api.routin.ai',
    siteHosts: ['routin.ai'],
    hasBalanceWarning: false,
    fields: [
      ...BASE_FIELDS,
      {
        key: 'secret',
        label: 'Plan Key',
        type: 'password',
        required: true,
        placeholder: 'plan-...',
        hint: '密钥仅保存在浏览器本地加密存储中。',
      },
      {
        key: 'usageKind',
        label: '套餐类型',
        type: 'select',
        defaultValue: 'periodic',
        options: [
          { value: 'periodic', label: '周期额度（5 小时 + 周）' },
          { value: 'tokenPack', label: 'Token 包' },
        ],
      },
    ],
  },
  deepseek: {
    providerId: 'deepseek',
    displayName: 'DeepSeek',
    shortName: 'DeepSeek',
    credentialKinds: ['apiKey'],
    capabilities: { fiveHour: false, weekly: false, balance: true, remainingQuota: false, resetTime: false },
    defaultBaseURL: 'https://api.deepseek.com',
    siteHosts: ['deepseek.com'],
    hasBalanceWarning: true,
    fields: [
      ...BASE_FIELDS,
      { key: 'secret', label: 'API Key', type: 'password', required: true, placeholder: 'sk-...' },
      { ...BALANCE_THRESHOLD_FIELD, label: '低余额预警阈值（CNY · 可选）' },
    ],
  },
  glm: {
    providerId: 'glm',
    displayName: '智谱 GLM',
    shortName: 'GLM',
    credentialKinds: ['apiKey'],
    capabilities: { fiveHour: true, weekly: true, balance: false, remainingQuota: true, resetTime: true },
    defaultBaseURL: 'https://api.z.ai',
    siteHosts: ['z.ai', 'bigmodel.cn'],
    hasBalanceWarning: false,
    fields: [
      ...BASE_FIELDS,
      { key: 'secret', label: 'API Key', type: 'password', required: true, placeholder: 'sk-...' },
      {
        key: 'baseURL',
        label: 'Base URL（可选）',
        type: 'text',
        placeholder: 'https://api.z.ai',
      },
    ],
  },
  volcengine: {
    providerId: 'volcengine',
    displayName: '火山方舟',
    shortName: '火山方舟',
    credentialKinds: ['accessKeyPair'],
    capabilities: { fiveHour: true, weekly: true, balance: false, remainingQuota: true, resetTime: true },
    variants: [
      {
        variantId: 'agentPlan',
        displayName: 'Personal Agent Plan',
        capabilities: { fiveHour: true, weekly: true, balance: false, remainingQuota: true, resetTime: true },
      },
      {
        variantId: 'codingPlan',
        displayName: 'Coding Plan',
        capabilities: { fiveHour: true, weekly: true, balance: false, remainingQuota: true, resetTime: true },
      },
    ],
    defaultBaseURL: 'https://ark.cn-beijing.volcengineapi.com',
    siteHosts: ['volcengine.com', 'volces.com'],
    hasBalanceWarning: false,
    fields: [
      ...BASE_FIELDS,
      {
        key: 'accessKeyID',
        label: 'Access Key ID',
        type: 'text',
        required: true,
        placeholder: 'AKLT...',
      },
      {
        key: 'secret',
        label: 'Secret Access Key',
        type: 'password',
        required: true,
      },
      {
        key: 'region',
        label: 'Region',
        type: 'select',
        required: true,
        defaultValue: 'cn-beijing',
        options: [
          { value: 'cn-beijing', label: 'cn-beijing' },
          { value: 'cn-shanghai', label: 'cn-shanghai' },
          { value: 'cn-guangzhou', label: 'cn-guangzhou' },
        ],
      },
      {
        key: 'planType',
        label: '套餐类型（PlanType）',
        type: 'select',
        required: true,
        defaultValue: 'coding',
        options: [
          { value: 'coding', label: 'Coding Plan' },
          { value: 'agent', label: 'Personal Agent Plan' },
        ],
      },
    ],
  },
  newAPI: {
    providerId: 'newAPI',
    displayName: 'New API',
    shortName: 'New API',
    credentialKinds: ['bearerAPIKey'],
    capabilities: { fiveHour: false, weekly: false, balance: true, remainingQuota: true, resetTime: false },
    defaultBaseURL: '',
    siteHosts: [],
    hasBalanceWarning: true,
    fields: [
      ...BASE_FIELDS,
      {
        key: 'baseURL',
        label: 'Base URL',
        type: 'text',
        required: true,
        placeholder: 'https://newapi.example.com',
        hint: '填写 New API 站点根地址，不含 /api 路径。',
      },
      {
        key: 'userID',
        label: '数字用户 ID（UserID）',
        type: 'number',
        required: true,
        min: 1,
        step: 1,
        placeholder: '1',
      },
      {
        key: 'secret',
        label: '用户访问令牌',
        type: 'password',
        required: true,
        hint: '在 New API 个人设置 → 访问令牌生成；模型 API Key（sk-）不能用于用量查询。',
      },
      { ...BALANCE_THRESHOLD_FIELD, label: '低余额预警阈值（USD · 可选）' },
    ],
  },
  commandCode: {
    providerId: 'commandCode',
    displayName: 'Command Code',
    shortName: 'CommandCode',
    credentialKinds: ['bearerAPIKey'],
    capabilities: { fiveHour: true, weekly: true, balance: true, remainingQuota: true, resetTime: true },
    defaultBaseURL: 'https://api.commandcode.ai',
    siteHosts: ['commandcode.ai'],
    hasBalanceWarning: true,
    fields: [
      ...BASE_FIELDS,
      { key: 'secret', label: 'Bearer Token', type: 'password', required: true },
      { ...BALANCE_THRESHOLD_FIELD, label: '低余额预警阈值（USD · 可选）' },
    ],
  },
  xiaomi: {
    providerId: 'xiaomi',
    displayName: '小米 MiMo',
    shortName: '小米 MiMo',
    credentialKinds: ['bearerAPIKey'],
    capabilities: { fiveHour: true, weekly: false, balance: true, remainingQuota: true, resetTime: true },
    variants: [
      {
        variantId: 'api',
        displayName: 'API 按量',
        capabilities: { fiveHour: false, weekly: false, balance: true, remainingQuota: true, resetTime: false },
      },
      {
        variantId: 'plan',
        displayName: 'Token Plan',
        capabilities: { fiveHour: true, weekly: false, balance: false, remainingQuota: true, resetTime: true },
      },
    ],
    defaultBaseURL: 'https://api.xiaomimimo.com/v1',
    siteHosts: ['xiaomimimo.com'],
    hasBalanceWarning: true,
    fields: [
      ...BASE_FIELDS,
      {
        key: 'usageKind',
        label: '计费方式',
        type: 'select',
        defaultValue: 'api',
        options: [
          { value: 'api', label: 'API 按量（sk-）' },
          { value: 'plan', label: 'Token Plan（tp-）' },
        ],
      },
      {
        key: 'secret',
        label: 'API Key',
        type: 'password',
        required: true,
        hint: 'API 按量使用 sk- 开头的 Key，Token Plan 使用 tp- 开头的专用 Key。',
      },
      { ...BALANCE_THRESHOLD_FIELD, label: '低余额预警阈值（CNY · 可选）' },
    ],
  },
  opencode: {
    providerId: 'opencode',
    displayName: 'OpenCode',
    shortName: 'OpenCode',
    credentialKinds: ['bearerAPIKey'],
    capabilities: { fiveHour: true, weekly: true, balance: false, remainingQuota: true, resetTime: true },
    defaultBaseURL: 'https://opencode.ai/console',
    siteHosts: ['opencode.ai'],
    hasBalanceWarning: false,
    fields: [
      ...BASE_FIELDS,
      { key: 'secret', label: 'Bearer Token', type: 'password', required: true },
    ],
  },
  stepfun: {
    providerId: 'stepfun',
    displayName: '阶跃星辰',
    shortName: '阶跃星辰',
    credentialKinds: ['apiKey'],
    capabilities: { fiveHour: false, weekly: false, balance: true, remainingQuota: true, resetTime: true },
    variants: [
      {
        variantId: 'api',
        displayName: 'API 按量',
        capabilities: { fiveHour: false, weekly: false, balance: true, remainingQuota: true, resetTime: false },
      },
      {
        variantId: 'plan',
        displayName: 'Step Plan',
        capabilities: { fiveHour: false, weekly: false, balance: false, remainingQuota: true, resetTime: true },
      },
    ],
    defaultBaseURL: 'https://api.stepfun.com',
    siteHosts: ['stepfun.com'],
    hasBalanceWarning: true,
    fields: [
      ...BASE_FIELDS,
      {
        key: 'usageKind',
        label: '计费方式',
        type: 'select',
        defaultValue: 'api',
        options: [
          { value: 'api', label: 'API 按量' },
          { value: 'plan', label: 'Step Plan' },
        ],
      },
      {
        key: 'secret',
        label: 'API Key',
        type: 'password',
        required: true,
        hint: '两种计费方式使用同一个 Step API Key，请按实际订阅选择。',
      },
      { ...BALANCE_THRESHOLD_FIELD, label: '低余额预警阈值（CNY · 可选）' },
    ],
  },
  minimax: {
    providerId: 'minimax',
    displayName: 'MiniMax',
    shortName: 'MiniMax',
    credentialKinds: ['apiKey'],
    capabilities: { fiveHour: true, weekly: true, balance: true, remainingQuota: true, resetTime: true },
    variants: [
      {
        variantId: 'plan',
        displayName: 'M Plan 套餐',
        capabilities: { fiveHour: true, weekly: true, balance: false, remainingQuota: true, resetTime: true },
      },
      {
        variantId: 'api',
        displayName: '按量余额',
        capabilities: { fiveHour: false, weekly: false, balance: true, remainingQuota: false, resetTime: false },
      },
    ],
    defaultBaseURL: 'https://api.minimax.cn',
    siteHosts: ['minimax.cn'],
    hasBalanceWarning: true,
    fields: [
      ...BASE_FIELDS,
      {
        key: 'usageKind',
        label: '计费方式',
        type: 'select',
        defaultValue: 'plan',
        options: [
          { value: 'plan', label: 'M Plan 套餐（订阅 Key）' },
          { value: 'api', label: '按量余额（Admin Key）' },
        ],
        hint: '两种模式使用两把不同的 Key，可分别添加两条凭证。',
      },
      {
        key: 'secret',
        label: '订阅 Key',
        type: 'password',
        required: true,
        hint: 'M Plan / Token Plan 订阅密钥，在 platform.minimax.cn/console/plan 获取。',
        variants: {
          plan: {
            label: '订阅 Key',
            hint: 'M Plan / Token Plan 订阅密钥，在 platform.minimax.cn/console/plan 获取。',
          },
          api: {
            label: 'Admin Key',
            hint: '按量余额需要 Admin Key；Admin API 为 Beta，需联系销售开通；Admin Key 与订阅 / 推理 Key 不通用。',
          },
        },
      },
      { ...BALANCE_THRESHOLD_FIELD, label: '低余额预警阈值（CNY · 可选）' },
    ],
  },
  opendesign: {
    providerId: 'opendesign',
    displayName: 'OpenDesign',
    shortName: 'OpenDesign',
    credentialKinds: ['apiKey'],
    capabilities: { fiveHour: true, weekly: true, balance: true, remainingQuota: true, resetTime: true },
    defaultBaseURL: 'https://amr-api.open-design.ai',
    siteHosts: ['open-design.ai'],
    hasBalanceWarning: true,
    fields: [
      ...BASE_FIELDS,
      {
        key: 'secret',
        label: 'Control Key',
        type: 'password',
        required: true,
        placeholder: 'vela_ctrl_...',
        hint: 'Control Key 在 OpenDesign 桌面客户端登录后生成（vela_ctrl_ 开头），保存在本机用户主目录的 ~/.amr/config.json（Windows 为 C:\\Users\\<用户名>\\.amr\\config.json）；用文本编辑器打开该文件，复制 vela_ctrl_ 开头的值。open-design.ai/cloud/api-keys 页面发的是 API Key，无法查询用量；套餐与 Key 须为同一账号。',
      },
      {
        key: 'workspaceId',
        label: 'Workspace ID（可选）',
        type: 'text',
        placeholder: '留空自动识别',
        hint: '留空时自动解析当前工作区；解析失败时可手动填写。',
      },
      { ...BALANCE_THRESHOLD_FIELD, label: '低余额预警阈值（USD · 可选）' },
    ],
  },
  grsai: {
    providerId: 'grsai',
    displayName: 'Grsai',
    shortName: 'Grsai',
    credentialKinds: ['apiKey'],
    capabilities: { fiveHour: false, weekly: false, balance: true, remainingQuota: false, resetTime: false },
    defaultBaseURL: 'https://api.grsai.com',
    siteHosts: ['grsai.com'],
    hasBalanceWarning: true,
    fields: [
      ...BASE_FIELDS,
      {
        key: 'secret',
        label: 'API Key',
        type: 'password',
        required: true,
        placeholder: 'sk-...',
        hint: '在 Grsai 控制台 API Keys 页面（https://grsai.com/dashboard/api-keys）创建并复制 API Key；账户剩余积分与限额 Key 的本 Key 剩余积分都将显示。密钥仅保存在浏览器本地加密存储中。',
      },
      { ...BALANCE_THRESHOLD_FIELD, label: '低余额预警阈值（积分 · 可选）' },
    ],
  },
}

export const PROVIDER_ORDER: ProviderID[] = [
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
]

export function capabilitiesFor(
  providerId: ProviderID,
  variantId?: string,
): ProviderCapabilities {
  const definition = PROVIDERS[providerId]
  if (variantId && definition.variants) {
    const variant = definition.variants.find((item) => item.variantId === variantId)
    if (variant) return variant.capabilities
  }
  return definition.capabilities
}

/** Numeric form fields, keyed by the metadata key they map to. */
export function defaultFormValues(providerId: ProviderID): Record<string, string> {
  const values: Record<string, string> = {}
  for (const field of PROVIDERS[providerId].fields) {
    if (field.defaultValue !== undefined) values[field.key] = field.defaultValue
  }
  return values
}
