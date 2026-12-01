import type { CreateTokenInput, TokenScope } from '../../api/types'

export const TOKEN_SCOPES: TokenScope[] = ['read', 'mcp', 'embed', 'metrics', 'refresh']

export const SCOPE_LABELS: Record<TokenScope, string> = {
  read: '读取',
  mcp: 'MCP',
  embed: '嵌入',
  metrics: '指标',
  refresh: '刷新',
}

export const EXPIRY_OPTIONS: { label: string; days: number | null }[] = [
  { label: '7 天', days: 7 },
  { label: '30 天', days: 30 },
  { label: '90 天', days: 90 },
  { label: '永久', days: null },
]

export interface TokenFormState {
  name: string
  scopes: TokenScope[]
  expiryDays: number | null
  restrictAccounts: boolean
  allowedCredentialIds: string[]
}

export function emptyTokenForm(): TokenFormState {
  return {
    name: '',
    scopes: ['read'],
    expiryDays: null,
    restrictAccounts: false,
    allowedCredentialIds: [],
  }
}

export function toggleScope(form: TokenFormState, scope: TokenScope): TokenFormState {
  const active = form.scopes.includes(scope)
  return {
    ...form,
    scopes: active ? form.scopes.filter((item) => item !== scope) : [...form.scopes, scope],
  }
}

export function toggleAccount(form: TokenFormState, credentialId: string): TokenFormState {
  const active = form.allowedCredentialIds.includes(credentialId)
  return {
    ...form,
    allowedCredentialIds: active
      ? form.allowedCredentialIds.filter((item) => item !== credentialId)
      : [...form.allowedCredentialIds, credentialId],
  }
}

export type CreateTokenValidation =
  | { ok: true; input: CreateTokenInput }
  | { ok: false; error: string }

export function buildCreateTokenInput(form: TokenFormState): CreateTokenValidation {
  const name = form.name.trim()
  if (!name) return { ok: false, error: '请输入名称' }
  if (form.scopes.length === 0) return { ok: false, error: '请选择至少一个 scope' }
  if (form.restrictAccounts && form.allowedCredentialIds.length === 0) {
    return { ok: false, error: '请选择至少一个账户' }
  }
  const input: CreateTokenInput = {
    name,
    scopes: [...form.scopes],
    allowedCredentialIds: form.restrictAccounts ? [...form.allowedCredentialIds] : [],
  }
  if (form.expiryDays !== null) input.expiresInDays = form.expiryDays
  return { ok: true, input }
}

/** Formats a Unix-seconds expiry for the token list. */
export function formatTokenExpiry(expiresAt: number | null, nowSeconds: number): string {
  if (expiresAt === null) return '永久'
  if (expiresAt <= nowSeconds) return '已过期'
  return isoDate(expiresAt)
}

/** Formats the last-used timestamp; never-used tokens render 从未. */
export function formatTokenLastUsed(lastUsedAt: number | null, nowSeconds: number): string {
  if (lastUsedAt === null) return '从未'
  void nowSeconds
  const date = new Date(lastUsedAt * 1000)
  const pad = (value: number) => String(value).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(
    date.getHours(),
  )}:${pad(date.getMinutes())}`
}

function isoDate(unixSeconds: number): string {
  const date = new Date(unixSeconds * 1000)
  const pad = (value: number) => String(value).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}
