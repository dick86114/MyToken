import type { AccountSnapshot, Credential, NormalizedMetric } from '../domain/types'
import { providerMetadata } from '../domain/metadata'
import { healthForBalance, worseHealth } from '../domain/health'
import { joinURL, requestJson } from './http'
import {
  type AdapterOptions,
  balanceMetric,
  finalizeSnapshot,
  firstNonEmpty,
  flexibleNumber,
  requireKind,
  snapshotWith,
  statusMetric,
  valueMetric,
} from './shared'

const DEEPSEEK_DEFAULT_BASE_URL = 'https://api.deepseek.com'

interface DeepSeekBalanceResponse {
  is_available?: boolean | string
  balance_infos?: Array<{
    currency?: string
    total_balance?: number | string
    granted_balance?: number | string
    topped_up_balance?: number | string
  }>
}

interface DeepSeekModelsResponse {
  data?: Array<{ id?: string }>
}

function asBool(value: boolean | string | undefined): boolean {
  if (typeof value === 'boolean') return value
  if (typeof value === 'string') return value.trim().toLowerCase() === 'true' || value === '1'
  return false
}

export async function fetchDeepSeek(
  credential: Credential,
  secret: string,
  options: AdapterOptions = {},
): Promise<AccountSnapshot> {
  requireKind(credential, 'deepseek', 'apiKey')
  const metadata = providerMetadata('deepseek', credential.metadata, options.allowPrivate ?? true)
  const now = options.now ?? new Date()
  const baseURL = firstNonEmpty(options.baseURL, DEEPSEEK_DEFAULT_BASE_URL)
  const headers = { Authorization: `Bearer ${secret}`, Accept: 'application/json' }

  const response = await requestJson<DeepSeekBalanceResponse>(
    joinURL(baseURL, '/user/balance'),
    { headers },
  )
  const infos = response.balance_infos ?? []
  if (infos.length === 0) throw new Error('deepseek: balance response is empty')

  let allowedModels: string[] = []
  try {
    const models = await requestJson<DeepSeekModelsResponse>(joinURL(baseURL, '/models'), { headers })
    allowedModels = (models.data ?? [])
      .map((model) => (model.id ?? '').trim())
      .filter(Boolean)
  } catch {
    allowedModels = []
  }

  const available = asBool(response.is_available)
  const multipleCurrencies = infos.length > 1
  const metrics: NormalizedMetric[] = []
  let health: AccountSnapshot['healthStatus'] = 'normal'

  infos.forEach((info, index) => {
    const currency = (info.currency ?? '').trim().toUpperCase() || 'CNY'
    const suffix = multipleCurrencies ? `-${currency}` : ''
    const currencyLabel = multipleCurrencies ? `（${currency}）` : ''
    const total = flexibleNumber(info.total_balance) ?? 0
    health = worseHealth(health, healthForBalance(total, metadata.balanceWarningThreshold, available))
    metrics.push(
      balanceMetric(`balance${suffix}`, `余额${currencyLabel}`, total, currency),
      valueMetric(`grantedBalance${suffix}`, `赠金余额${currencyLabel}`, flexibleNumber(info.granted_balance) ?? 0, currency),
      valueMetric(`toppedUpBalance${suffix}`, `充值余额${currencyLabel}`, flexibleNumber(info.topped_up_balance) ?? 0, currency),
    )
    if (index === 0) {
      metrics.push(statusMetric('availability', '账户状态', available ? 1 : 0))
    }
  })

  return finalizeSnapshot(
    snapshotWith(credential, {
      kind: 'balance',
      planName: 'API 余额',
      allowedModels,
      metrics,
    }, now, health),
    now,
  )
}
