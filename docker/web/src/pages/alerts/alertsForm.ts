import type {
  AlertChannel,
  AlertChannelType,
  AlertRule,
  AlertRuleInput,
  AlertRuleType,
} from '../../api/types'

export const CHANNEL_TYPE_LABELS: Record<AlertChannelType, string> = {
  feishu: '飞书',
  wecom: '企业微信',
  dingtalk: '钉钉',
  telegram: 'Telegram',
  bark: 'Bark',
  slack: 'Slack',
  discord: 'Discord',
  webhook: 'Webhook',
  smtp: 'SMTP',
}

export const CHANNEL_TYPES = Object.keys(CHANNEL_TYPE_LABELS) as AlertChannelType[]

export const RULE_TYPE_LABELS: Record<AlertRuleType, string> = {
  quota_percent: '用量阈值',
  balance_below: '余额下限',
  reset_warning: '重置提醒',
  plan_expiry: '套餐到期',
  auth_failed: '认证失效',
  rate_limit_streak: '连续限流',
}

export const RULE_TYPES = Object.keys(RULE_TYPE_LABELS) as AlertRuleType[]

export interface ChannelFieldDef {
  key: string
  label: string
  type: 'text' | 'password' | 'number' | 'select'
  placeholder?: string
  required?: boolean
  options?: Array<{ value: string; label: string }>
}

const WEBHOOK_FIELD: ChannelFieldDef = {
  key: 'webhookUrl',
  label: 'Webhook URL',
  type: 'text',
  required: true,
  placeholder: 'https://…',
}

/** Dynamic channel fields for the create/edit form. */
export function channelFields(type: AlertChannelType): ChannelFieldDef[] {
  switch (type) {
    case 'feishu':
      return [
        { ...WEBHOOK_FIELD, placeholder: 'https://open.feishu.cn/open-apis/bot/v2/hook/…' },
        { key: 'secret', label: '签名密钥', type: 'password', placeholder: '可选' },
      ]
    case 'wecom':
      return [{ ...WEBHOOK_FIELD, placeholder: 'https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=…' }]
    case 'dingtalk':
      return [
        { ...WEBHOOK_FIELD, placeholder: 'https://oapi.dingtalk.com/robot/send?access_token=…' },
        { key: 'secret', label: '加签密钥', type: 'password', placeholder: '可选' },
      ]
    case 'telegram':
      return [
        { key: 'botToken', label: 'Bot Token', type: 'password', required: true },
        { key: 'chatId', label: 'Chat ID', type: 'text', required: true },
      ]
    case 'bark':
      return [
        { key: 'url', label: '设备 URL', type: 'text', required: true, placeholder: 'https://api.day.app/…' },
        {
          key: 'level',
          label: '级别',
          type: 'select',
          options: [
            { value: 'timeSensitive', label: 'timeSensitive' },
            { value: 'active', label: 'active' },
            { value: 'passive', label: 'passive' },
            { value: 'critical', label: 'critical' },
          ],
        },
        { key: 'group', label: '分组', type: 'text', placeholder: '可选' },
      ]
    case 'slack':
      return [{ ...WEBHOOK_FIELD, placeholder: 'https://hooks.slack.com/services/…' }]
    case 'discord':
      return [{ ...WEBHOOK_FIELD, placeholder: 'https://discord.com/api/webhooks/…' }]
    case 'webhook':
      return [
        {
          key: 'url',
          label: 'Webhook URL',
          type: 'text',
          required: true,
          placeholder: 'https://example.com/hooks/mytoken',
        },
        { key: 'secret', label: '签名密钥', type: 'password', placeholder: 'X-MyToken-Signature' },
      ]
    case 'smtp':
      return [
        { key: 'host', label: 'SMTP 主机', type: 'text', required: true, placeholder: 'smtp.example.com' },
        { key: 'port', label: '端口', type: 'number', placeholder: '587' },
        { key: 'username', label: '用户名', type: 'text', placeholder: '可选' },
        { key: 'password', label: '密码', type: 'password', placeholder: '可选' },
        { key: 'from', label: '发件人', type: 'text', required: true, placeholder: 'alerts@example.com' },
        { key: 'to', label: '收件人', type: 'text', required: true, placeholder: 'ops@example.com, oncall@example.com' },
        {
          key: 'tls',
          label: '加密',
          type: 'select',
          options: [
            { value: 'starttls', label: 'STARTTLS' },
            { value: 'tls', label: 'TLS' },
            { value: 'none', label: '不加密' },
          ],
        },
      ]
  }
}

export type ChannelFormValues = Record<string, string>

/** Select defaults shown for a brand-new channel. */
export function emptyChannelValues(type: AlertChannelType): ChannelFormValues {
  if (type === 'bark') return { level: 'timeSensitive' }
  if (type === 'smtp') return { port: '587', tls: 'starttls' }
  return {}
}

/**
 * Prefills the edit form with the non-secret fields the API returns. Masked
 * URLs and tokens stay empty and are kept server-side unless re-entered.
 */
export function channelFormValuesFrom(channel: AlertChannel): ChannelFormValues {
  const values: ChannelFormValues = {}
  for (const field of channelFields(channel.type)) {
    const raw = channel.config[field.key]
    if (typeof raw === 'string') {
      if (!raw.includes('••') && !raw.endsWith('…')) values[field.key] = raw
    } else if (typeof raw === 'number') {
      values[field.key] = String(raw)
    } else if (Array.isArray(raw)) {
      values[field.key] = raw.map((item) => String(item)).join(', ')
    }
  }
  for (const [key, value] of Object.entries(emptyChannelValues(channel.type))) {
    if (!(key in values)) values[key] = value
  }
  return values
}

function isHTTPURL(value: string): boolean {
  try {
    const parsed = new URL(value)
    return parsed.protocol === 'http:' || parsed.protocol === 'https:'
  } catch {
    return false
  }
}

export const CHANNEL_SENSITIVE_KEYS = new Set([
  'secret',
  'botToken',
  'password',
  'url',
  'webhookUrl',
])

export interface ChannelFormErrors {
  name?: string
  [key: string]: string | undefined
}

/**
 * Validates the channel name and each type-specific field.
 * When `isEditing` is true, encrypted sensitive fields (`webhookUrl`/`url`/`botToken`/`secret`/`password`)
 * left blank keep their stored server-side secret and are not flagged as required.
 */
export function validateChannelForm(
  type: AlertChannelType,
  name: string,
  values: ChannelFormValues,
  isEditing = false,
): ChannelFormErrors {
  const errors: ChannelFormErrors = {}
  if (!name.trim()) errors.name = '必填'
  for (const field of channelFields(type)) {
    const value = (values[field.key] ?? '').trim()
    if (field.required && !value) {
      if (isEditing && CHANNEL_SENSITIVE_KEYS.has(field.key)) {
        continue
      }
      errors[field.key] = '必填'
      continue
    }
    if (!value) continue
    if (field.key === 'webhookUrl' || field.key === 'url') {
      if (!isHTTPURL(value)) errors[field.key] = '需要 http(s) URL'
    }
    if (field.key === 'port') {
      const port = Number(value)
      if (!Number.isInteger(port) || port < 1 || port > 65535) errors[field.key] = '1–65535'
    }
    if (field.key === 'to' && !value.split(',').every((item) => item.includes('@'))) {
      errors[field.key] = '包含无效邮箱'
    }
  }
  return errors
}

/** Builds the JSON config the backend encrypts. Empty optional fields are omitted. */
export function buildChannelConfig(
  type: AlertChannelType,
  values: ChannelFormValues,
): Record<string, unknown> {
  const config: Record<string, unknown> = {}
  const set = (key: string, value: string | undefined) => {
    const trimmed = (value ?? '').trim()
    if (trimmed) config[key] = trimmed
  }
  switch (type) {
    case 'feishu':
    case 'dingtalk':
      set('webhookUrl', values.webhookUrl)
      set('secret', values.secret)
      break
    case 'wecom':
    case 'slack':
    case 'discord':
      set('webhookUrl', values.webhookUrl)
      break
    case 'telegram':
      set('botToken', values.botToken)
      set('chatId', values.chatId)
      break
    case 'bark':
      set('url', values.url)
      set('level', values.level || 'timeSensitive')
      set('group', values.group)
      break
    case 'webhook':
      set('url', values.url)
      set('secret', values.secret)
      break
    case 'smtp': {
      set('host', values.host)
      set('username', values.username)
      set('password', values.password)
      set('from', values.from)
      if ((values.to ?? '').trim()) {
        config.to = values.to
          .split(',')
          .map((item) => item.trim())
          .filter(Boolean)
      }
      config.port = values.port.trim() ? Number(values.port) : 587
      config.tls = values.tls || 'starttls'
      break
    }
  }
  return config
}

export interface RuleFormState {
  credentialId: string
  warning: string
  critical: string
  notifyRecovery: boolean
  minBalance: string
  currency: string
  etaDays: string
  minutesBefore: string
  minPercent: string
  warningDays: string
  criticalHours: string
  streak: string
  cooldownSec: string
  quietEnabled: boolean
  quietStart: string
  quietEnd: string
  allowCritical: boolean
  enabled: boolean
}

export function emptyRuleForm(type: AlertRuleType): RuleFormState {
  return {
    credentialId: '',
    warning: type === 'quota_percent' ? '80' : '',
    critical: type === 'quota_percent' ? '95' : '',
    notifyRecovery: false,
    minBalance: type === 'balance_below' ? '10' : '',
    currency: type === 'balance_below' ? 'CNY' : '',
    etaDays: type === 'balance_below' ? '3' : '',
    minutesBefore: type === 'reset_warning' ? '60' : '',
    minPercent: type === 'reset_warning' ? '80' : '',
    warningDays: type === 'plan_expiry' ? '3' : '',
    criticalHours: type === 'plan_expiry' ? '24' : '',
    streak: type === 'rate_limit_streak' ? '3' : '',
    cooldownSec: '3600',
    quietEnabled: true,
    quietStart: '23:00',
    quietEnd: '08:00',
    allowCritical: true,
    enabled: true,
  }
}

export function ruleFormFromRule(rule: AlertRule): RuleFormState {
  const threshold = rule.threshold ?? {}
  return {
    credentialId: rule.credentialId ?? '',
    warning: threshold.warning === undefined ? '' : String(threshold.warning),
    critical: threshold.critical === undefined ? '' : String(threshold.critical),
    notifyRecovery: Boolean(threshold.notifyRecovery),
    minBalance:
      threshold.minBalance === undefined ? (rule.ruleType === 'balance_below' ? '10' : '') : String(threshold.minBalance),
    currency: threshold.currency ?? (rule.ruleType === 'balance_below' ? 'CNY' : ''),
    etaDays:
      threshold.etaDays === undefined ? (rule.ruleType === 'balance_below' ? '3' : '') : String(threshold.etaDays),
    minutesBefore: threshold.minutesBefore === undefined ? '' : String(threshold.minutesBefore),
    minPercent: threshold.minPercent === undefined ? '' : String(threshold.minPercent),
    warningDays: threshold.warningDays === undefined ? '' : String(threshold.warningDays),
    criticalHours: threshold.criticalHours === undefined ? '' : String(threshold.criticalHours),
    streak: threshold.streak === undefined ? '' : String(threshold.streak),
    cooldownSec: String(rule.cooldownSec ?? 3600),
    quietEnabled: rule.quietHours?.enabled ?? true,
    quietStart: rule.quietHours?.start ?? '23:00',
    quietEnd: rule.quietHours?.end ?? '08:00',
    allowCritical: rule.quietHours?.allowCritical ?? true,
    enabled: rule.enabled,
  }
}

function numberField(
  form: RuleFormState,
  key: keyof RuleFormState,
  errors: Record<string, string>,
  label: string,
  minimum: number,
  maximum: number,
  integer = false,
): number | null {
  const raw = String(form[key] ?? '').trim()
  if (!raw) {
    errors[key] = `${label}必填`
    return null
  }
  const value = Number(raw)
  if (!Number.isFinite(value) || value < minimum || value > maximum || (integer && !Number.isInteger(value))) {
    errors[key] = integer ? `${minimum}–${maximum} 整数` : `${minimum}–${maximum}`
    return null
  }
  return value
}

const CLOCK_PATTERN = /^([01]\d|2[0-3]):[0-5]\d$/

/** Validates every field the selected rule type needs. */
export function validateRuleForm(type: AlertRuleType, form: RuleFormState): Record<string, string> {
  const errors: Record<string, string> = {}
  const cooldown = Number(form.cooldownSec)
  if (!Number.isInteger(cooldown) || cooldown < 0 || cooldown > 604800) {
    errors.cooldownSec = '0–604800 秒'
  }
  if (form.quietEnabled) {
    if (!CLOCK_PATTERN.test(form.quietStart)) errors.quietStart = 'HH:MM'
    if (!CLOCK_PATTERN.test(form.quietEnd)) errors.quietEnd = 'HH:MM'
  }
  switch (type) {
    case 'quota_percent': {
      const warning = numberField(form, 'warning', errors, '警告阈值', 0, 100)
      const critical = numberField(form, 'critical', errors, '严重阈值', 0, 100)
      if (warning !== null && critical !== null && warning >= critical) {
        errors.warning = '需低于严重阈值'
      }
      break
    }
    case 'balance_below': {
      const hasBalance = form.minBalance.trim() !== ''
      const hasETA = form.etaDays.trim() !== ''
      if (!hasBalance && !hasETA) {
        errors.minBalance = '余额或 ETA 至少填一项'
      }
      if (hasBalance) numberField(form, 'minBalance', errors, '余额', 0, 1_000_000_000)
      if (hasETA) numberField(form, 'etaDays', errors, 'ETA', 0, 365, true)
      if (form.currency.trim() && !/^[A-Za-z]{3}$/.test(form.currency.trim())) {
        errors.currency = '三位币种'
      }
      break
    }
    case 'reset_warning':
      numberField(form, 'minutesBefore', errors, '提前分钟', 1, 1440, true)
      numberField(form, 'minPercent', errors, '最低用量', 0, 100)
      break
    case 'plan_expiry': {
      const days = numberField(form, 'warningDays', errors, '提前天数', 0, 365, true)
      const hours = numberField(form, 'criticalHours', errors, '严重小时', 0, 8760, true)
      if (days !== null && hours !== null && hours > days * 24) {
        errors.criticalHours = '不超过提前天数'
      }
      break
    }
    case 'auth_failed':
      break
    case 'rate_limit_streak':
      numberField(form, 'streak', errors, '连续次数', 1, 20, true)
      break
  }
  return errors
}

/** Builds the API payload. The backend re-applies its own defaults. */
export function buildRuleInput(type: AlertRuleType, form: RuleFormState): AlertRuleInput {
  const threshold: AlertRuleInput['threshold'] = {}
  const setNumber = (key: keyof RuleFormState, field: string) => {
    const raw = String(form[key] ?? '').trim()
    if (raw !== '') (threshold as Record<string, unknown>)[field] = Number(raw)
  }
  switch (type) {
    case 'quota_percent':
      setNumber('warning', 'warning')
      setNumber('critical', 'critical')
      if (form.notifyRecovery) threshold.notifyRecovery = true
      break
    case 'balance_below':
      setNumber('minBalance', 'minBalance')
      setNumber('etaDays', 'etaDays')
      if (form.currency.trim()) threshold.currency = form.currency.trim().toUpperCase()
      break
    case 'reset_warning':
      setNumber('minutesBefore', 'minutesBefore')
      setNumber('minPercent', 'minPercent')
      break
    case 'plan_expiry':
      setNumber('warningDays', 'warningDays')
      setNumber('criticalHours', 'criticalHours')
      break
    case 'auth_failed':
      break
    case 'rate_limit_streak':
      setNumber('streak', 'streak')
      break
  }
  return {
    credentialId: form.credentialId.trim() ? form.credentialId.trim() : null,
    ruleType: type,
    threshold,
    cooldownSec: Number(form.cooldownSec),
    quietHours: {
      enabled: form.quietEnabled,
      start: form.quietStart,
      end: form.quietEnd,
      allowCritical: form.allowCritical,
    },
    enabled: form.enabled,
  }
}

/** One-line rule description used in the list. */
export function ruleSummary(rule: AlertRule): string {
  const threshold = rule.threshold ?? {}
  switch (rule.ruleType) {
    case 'quota_percent': {
      const base = `${threshold.warning ?? 80}% / ${threshold.critical ?? 95}%`
      return threshold.notifyRecovery ? `${base} · 恢复` : base
    }
    case 'balance_below': {
      const parts: string[] = []
      if (threshold.minBalance !== undefined) {
        parts.push(`${threshold.minBalance} ${threshold.currency ?? ''}`.trim())
      }
      if (threshold.etaDays !== undefined) parts.push(`ETA ${threshold.etaDays}d`)
      return parts.length > 0 ? parts.join(' · ') : 'ETA 3d'
    }
    case 'reset_warning':
      return `${threshold.minutesBefore ?? 60}m 前`
    case 'plan_expiry':
      return `${threshold.warningDays ?? 3}d / ${threshold.criticalHours ?? 24}h`
    case 'auth_failed':
      return '401 / 403'
    case 'rate_limit_streak':
      return `${threshold.streak ?? 3} × 429`
  }
}
