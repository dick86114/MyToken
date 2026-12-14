import { PROVIDER_ORDER, providerMeta } from '../../api/providers'
import type { Credential, CredentialInput } from '../../api/types'

/** Provider capabilities lock one credential kind per provider. */
export const CREDENTIAL_KIND_BY_PROVIDER: Record<string, string> = {
  routin: 'bearerAPIKey',
  deepseek: 'apiKey',
  glm: 'apiKey',
  volcengine: 'accessKeyPair',
  newAPI: 'bearerAPIKey',
  commandCode: 'bearerAPIKey',
  xiaomi: 'bearerAPIKey',
  opencode: 'bearerAPIKey',
  stepfun: 'apiKey',
}

export const CREDENTIAL_KIND_LABELS: Record<string, string> = {
  bearerAPIKey: 'Bearer API Key',
  apiKey: 'API Key',
  accessKeyPair: 'Access Key Pair',
}

export function credentialKindForProvider(providerId: string): string {
  return CREDENTIAL_KIND_BY_PROVIDER[providerId] ?? 'bearerAPIKey'
}

export function credentialKindLabel(kind: string): string {
  return CREDENTIAL_KIND_LABELS[kind] ?? kind
}

/**
 * newAPI reads /api/user/self with a user access token + numeric user id.
 * A model API key (sk-) only works on chat endpoints and would 401 here.
 */
export const NEWAPI_ACCESS_TOKEN_HINT =
  '在 New API 个人设置 → 访问令牌 生成；模型 API Key（sk-）不能用于用量查询'

export function secretLabel(providerId: string): string {
  if (providerId === 'newAPI') return '用户访问令牌'
  return providerId === 'volcengine' ? 'Secret Access Key' : 'Secret'
}

export function secretPlaceholder(providerId: string, credential: Credential | null): string {
  if (credential) return `留空保持不变 · ${credential.maskedSecret || '已保存'}`
  if (providerId === 'newAPI') return '粘贴 New API 用户访问令牌'
  if (providerId === 'routin') return 'plan-…'
  if (providerId === 'volcengine') return 'Secret Access Key'
  return 'sk-…'
}

export function secretHint(providerId: string): string | undefined {
  return providerId === 'newAPI' ? NEWAPI_ACCESS_TOKEN_HINT : undefined
}

/** Mirrors transfer.defaultRefreshInterval: 15m for balance plans, 5m otherwise. */
export function defaultRefreshSec(providerId: string): number {
  return providerId === 'deepseek' ||
    providerId === 'xiaomi' ||
    providerId === 'commandCode' ||
    providerId === 'stepfun'
    ? 900
    : 300
}

export const REFRESH_MIN_MINUTES = 1
export const REFRESH_MAX_MINUTES = 1440
export const REFRESH_PRESETS_MINUTES = [1, 5, 15, 30, 60] as const

export interface MetadataFieldDef {
  key: string
  label: string
  type: 'text' | 'number' | 'select'
  required?: boolean
  placeholder?: string
  hint?: string
  options?: Array<{ value: string; label: string }>
}

const USAGE_KIND_PLACEHOLDER = { value: '', label: '未指定' }

/** Provider-only metadata fields, matching transfer.ValidateProviderMetadata. */
export function metadataFieldsFor(providerId: string): MetadataFieldDef[] {
  switch (providerId) {
    case 'routin':
      return [
        {
          key: 'usageKind',
          label: '用量类型',
          type: 'select',
          options: [
            USAGE_KIND_PLACEHOLDER,
            { value: 'periodic', label: '周期额度' },
            { value: 'tokenPack', label: 'Token 包' },
          ],
        },
      ]
    case 'xiaomi':
      return [
        {
          key: 'usageKind',
          label: '用量类型',
          type: 'select',
          options: [
            USAGE_KIND_PLACEHOLDER,
            { value: 'api', label: 'API 按量' },
            { value: 'plan', label: 'Token Plan' },
          ],
        },
      ]
    case 'stepfun':
      return [
        {
          key: 'usageKind',
          label: '用量类型',
          type: 'select',
          options: [
            USAGE_KIND_PLACEHOLDER,
            { value: 'api', label: 'API 按量' },
            { value: 'plan', label: 'Step Plan' },
          ],
        },
      ]
    case 'volcengine':
      return [
        {
          key: 'accessKeyID',
          label: 'Access Key ID',
          type: 'text',
          required: true,
          placeholder: 'AK…',
        },
        { key: 'region', label: 'Region', type: 'text', required: true, placeholder: 'cn-beijing' },
        {
          key: 'planType',
          label: '套餐类型',
          type: 'select',
          required: true,
          options: [
            { value: '', label: '请选择' },
            { value: 'agent', label: 'Personal Agent Plan' },
            { value: 'coding', label: 'Coding Plan' },
          ],
        },
      ]
    case 'newAPI':
      return [
        {
          key: 'baseURL',
          label: 'Base URL',
          type: 'text',
          required: true,
          placeholder: 'https://newapi.example.com',
        },
        {
          key: 'userID',
          label: '数字用户 ID',
          type: 'number',
          required: true,
          placeholder: '1',
          hint: '个人资料页显示的数字 ID',
        },
      ]
    default:
      return []
  }
}

/** Provider-specific keys that must not leak across a provider switch. */
const PROVIDER_METADATA_KEYS = ['accessKeyID', 'region', 'planType', 'usageKind', 'userID']

export function providerOptions(): Array<{ value: string; label: string }> {
  return PROVIDER_ORDER.map((id) => ({ value: id, label: providerMeta(id).name }))
}

export interface CredentialFormState {
  name: string
  providerId: string
  secret: string
  /** Minutes in the input; converted to refreshIntervalSec on submit. */
  refreshMinutes: string
  enabled: boolean
  metadata: Record<string, string>
}

function defaultMetadata(): Record<string, string> {
  return {}
}

export function emptyCredentialForm(providerId: string = PROVIDER_ORDER[0]): CredentialFormState {
  return {
    name: '',
    providerId,
    secret: '',
    refreshMinutes: String(defaultRefreshSec(providerId) / 60),
    enabled: true,
    metadata: defaultMetadata(),
  }
}

/** Prefills the edit form; the secret always starts blank so it is kept. */
export function credentialFormFrom(credential: Credential): CredentialFormState {
  const metadata: Record<string, string> = {}
  for (const field of metadataFieldsFor(credential.providerId)) {
    const value = credential.metadata[field.key]
    if (typeof value === 'string') metadata[field.key] = value
  }
  return {
    name: credential.name,
    providerId: credential.providerId,
    secret: '',
    refreshMinutes: String(Math.round(credential.refreshIntervalSec / 60)),
    enabled: credential.enabled,
    metadata,
  }
}

/** Switching provider resets the kind, metadata and (on create) interval defaults. */
export function changeFormProvider(
  state: CredentialFormState,
  providerId: string,
  mode: 'create' | 'edit',
): CredentialFormState {
  return {
    ...state,
    providerId,
    metadata: defaultMetadata(),
    refreshMinutes:
      mode === 'create' ? String(defaultRefreshSec(providerId) / 60) : state.refreshMinutes,
  }
}

export type CredentialFormErrors = Record<string, string>

function isHTTPURL(value: string): boolean {
  try {
    const parsed = new URL(value)
    return parsed.protocol === 'http:' || parsed.protocol === 'https:'
  } catch {
    return false
  }
}

/** Validates the shared create/edit form against the backend rules. */
export function validateCredentialForm(
  state: CredentialFormState,
  mode: 'create' | 'edit',
): CredentialFormErrors {
  const errors: CredentialFormErrors = {}
  const name = state.name.trim()
  if (!name) errors.name = '必填'
  else if (name.toLowerCase().startsWith('plan-')) errors.name = '不能以 plan- 开头'

  const secret = state.secret.trim()
  if (mode === 'create' && !secret) errors.secret = '必填'
  if (secret && state.providerId === 'routin') {
    if (!secret.startsWith('plan-') || secret.length < 9) {
      errors.secret = '需以 plan- 开头且至少 9 个字符'
    }
  }

  const minutes = Number(state.refreshMinutes)
  if (
    !Number.isInteger(minutes) ||
    minutes < REFRESH_MIN_MINUTES ||
    minutes > REFRESH_MAX_MINUTES
  ) {
    errors.refreshMinutes = '1–1440 分钟'
  }

  for (const field of metadataFieldsFor(state.providerId)) {
    const key = `metadata.${field.key}`
    const value = (state.metadata[field.key] ?? '').trim()
    if (field.required && !value) {
      errors[key] = '必填'
      continue
    }
    if (!value) continue
    if (field.key === 'baseURL' && !isHTTPURL(value)) {
      errors[key] = '需要 http(s) URL'
    }
    if (field.key === 'userID') {
      const userID = Number(value)
      if (!/^\d+$/.test(value) || !Number.isSafeInteger(userID) || userID <= 0) {
        errors[key] = '需为正整数'
      }
    }
    if (field.type === 'select' && field.options?.length) {
      if (!field.options.some((option) => option.value === value)) {
        errors[key] = '无效选项'
      }
    }
  }

  return errors
}

function formMetadata(state: CredentialFormState): Record<string, string> {
  const metadata: Record<string, string> = {}
  for (const field of metadataFieldsFor(state.providerId)) {
    const value = (state.metadata[field.key] ?? '').trim()
    if (value) metadata[field.key] = value
  }
  return metadata
}

export function buildCredentialCreate(state: CredentialFormState): CredentialInput {
  return {
    name: state.name.trim(),
    providerId: state.providerId,
    credentialKind: credentialKindForProvider(state.providerId),
    secret: state.secret.trim(),
    metadata: formMetadata(state),
    enabled: state.enabled,
    refreshIntervalSec: Number(state.refreshMinutes) * 60,
  }
}

/**
 * Partial update payload. An empty secret is omitted so the backend keeps the
 * stored key; unexposed metadata (balanceWarningThreshold, websiteURL) survives.
 */
export function buildCredentialUpdate(
  credential: Credential,
  state: CredentialFormState,
): Partial<CredentialInput> {
  const metadata = { ...credential.metadata }
  if (credential.providerId !== state.providerId) {
    for (const key of PROVIDER_METADATA_KEYS) delete metadata[key]
  }
  for (const field of metadataFieldsFor(state.providerId)) {
    const value = (state.metadata[field.key] ?? '').trim()
    if (value) metadata[field.key] = value
    else delete metadata[field.key]
  }
  const input: Partial<CredentialInput> = {
    name: state.name.trim(),
    providerId: state.providerId,
    credentialKind: credentialKindForProvider(state.providerId),
    metadata,
    enabled: state.enabled,
    refreshIntervalSec: Number(state.refreshMinutes) * 60,
  }
  const secret = state.secret.trim()
  if (secret) input.secret = secret
  return input
}
