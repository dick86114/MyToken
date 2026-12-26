import type { AccountSummary } from '../api/types'
import { providerLabel } from '../api/providers'

function metadataString(account: AccountSummary, key: string): string | null {
  const value = account.metadata?.[key]
  return typeof value === 'string' && value.trim() !== '' ? value : null
}

function baseUrlLabel(value: string): string {
  try {
    const url = new URL(value)
    return url.host || value
  } catch {
    return value
  }
}

function usageKindLabel(providerId: string, usageKind: string): string {
  if (usageKind === 'plan') {
    if (providerId === 'minimax') return 'M Plan 套餐'
    return providerId === 'stepfun' ? 'Step Plan' : 'Token Plan'
  }
  if (usageKind === 'tokenPack') return 'Token Pack'
  if (usageKind === 'api') {
    if (providerId === 'minimax') return '按量余额'
    return providerId === 'stepfun' ? 'API 按量' : 'API'
  }
  return usageKind
}

/**
 * Subtitles carry only incremental information. Provider names and plan names
 * already present in the account title are suppressed.
 */
export function accountSubtitle(account: AccountSummary): string | null {
  if (account.providerId === 'grsai') {
    return `${providerLabel(account.providerId)} · 积分`
  }
  const name = account.name.toLowerCase()
  const region = metadataString(account, 'region')
  const baseURL = metadataString(account, 'baseURL')
  const usageKind = metadataString(account, 'usageKind')
  const planType = metadataString(account, 'planType')
  // MiniMax credentials without an explicit usageKind default to M Plan.
  const usageLabel = usageKind
    ? usageKindLabel(account.providerId, usageKind)
    : account.providerId === 'minimax'
      ? 'M Plan 套餐'
      : null
  const planTypeLabel =
    planType === 'coding' ? 'Coding Plan' : planType === 'agent' ? 'Agent Plan' : planType

  const candidates = [
    account.subtitle,
    account.planName,
    region,
    baseURL ? baseUrlLabel(baseURL) : null,
    usageLabel,
    planTypeLabel,
  ]

  for (const candidate of candidates) {
    const trimmed = candidate?.trim()
    if (trimmed && !name.includes(trimmed.toLowerCase())) return trimmed
  }
  return null
}
