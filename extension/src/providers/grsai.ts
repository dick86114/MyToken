import type { AccountSnapshot, Credential, NormalizedMetric } from '../domain/types'
import { providerMetadata } from '../domain/metadata'
import { healthForBalance, worseHealth } from '../domain/health'
import { ProviderRequestError, joinURL, requestJson, withQuery } from './http'
import {
  type AdapterOptions,
  balanceMetric,
  finalizeSnapshot,
  firstNonEmpty,
  flexibleNumber,
  numberField,
  objectField,
  requireKind,
  snapshotWith,
  valueMetric,
} from './shared'

const GRSAI_DEFAULT_BASE_URL = 'https://api.grsai.com'
const GRSAI_CREDITS_PATH = '/client/common/getCredits'
const GRSAI_KEY_CREDITS_PATH = '/client/openapi/getAPIKeyCredits'
const GRSAI_UNAUTHORIZED_MESSAGE = 'Grsai：API Key 无效或已失效'
const GRSAI_INVALID_RESPONSE = 'grsai: invalid response'
const GRSAI_MAX_MESSAGE_LENGTH = 200

function invalidResponse(): ProviderRequestError {
  return new ProviderRequestError('invalid', GRSAI_INVALID_RESPONSE)
}

function sanitizeMessage(raw: unknown, secret: string): string {
  let text = typeof raw === 'string' ? raw.trim() : ''
  if (secret) text = text.split(secret).join('***')
  const characters = Array.from(text)
  if (characters.length > GRSAI_MAX_MESSAGE_LENGTH) {
    text = `${characters.slice(0, GRSAI_MAX_MESSAGE_LENGTH).join('')}…`
  }
  return text || '请求失败'
}

function parseEnvelope(response: unknown, secret: string): Record<string, unknown> {
  if (!response || typeof response !== 'object' || Array.isArray(response)) {
    throw invalidResponse()
  }
  const root = response as Record<string, unknown>
  const code = flexibleNumber(root.code)
  if (code === null || !Number.isInteger(code)) throw invalidResponse()
  if (code !== 0) {
    const message = typeof root.msg === 'string' ? root.msg : ''
    if (code === -1 && message.toLowerCase().includes('apikey')) {
      throw new ProviderRequestError('unauthorized', GRSAI_UNAUTHORIZED_MESSAGE, { status: 200 })
    }
    throw new Error(`Grsai：${sanitizeMessage(message, secret)}`)
  }
  const data = objectField(root, 'data')
  if (!data) throw invalidResponse()
  return data
}

async function requestGrsai(
  url: string,
  options: { method?: string; headers: Record<string, string>; body?: string },
): Promise<unknown> {
  try {
    return await requestJson<unknown>(url, options)
  } catch (error) {
    if (error instanceof ProviderRequestError && error.kind === 'unauthorized') {
      throw new ProviderRequestError('unauthorized', GRSAI_UNAUTHORIZED_MESSAGE, {
        status: error.status,
      })
    }
    throw error
  }
}

async function fetchAccountCredits(baseURL: string, secret: string): Promise<number> {
  const response = await requestGrsai(
    withQuery(joinURL(baseURL, GRSAI_CREDITS_PATH), { apikey: secret }),
    { headers: { Accept: 'application/json' } },
  )
  const data = parseEnvelope(response, secret)
  const credits = numberField(data, 'credits')
  if (credits === null) throw invalidResponse()
  return credits
}

async function fetchKeyRemainingCredits(
  baseURL: string,
  secret: string,
): Promise<number | null> {
  const response = await requestGrsai(joinURL(baseURL, GRSAI_KEY_CREDITS_PATH), {
    method: 'POST',
    headers: { Accept: 'application/json', 'Content-Type': 'application/json' },
    body: JSON.stringify({ apiKey: secret }),
  })
  const data = parseEnvelope(response, secret)
  const keyType = numberField(data, 'type') ?? 0
  if (keyType !== 1) return null
  const credits = numberField(data, 'credits')
  if (credits === null) throw invalidResponse()
  return credits
}

export async function fetchGrsai(
  credential: Credential,
  secret: string,
  options: AdapterOptions = {},
): Promise<AccountSnapshot> {
  requireKind(credential, 'grsai', 'apiKey')
  const metadata = providerMetadata('grsai', credential.metadata, options.allowPrivate ?? true)
  const now = options.now ?? new Date()
  const baseURL = firstNonEmpty(options.baseURL, GRSAI_DEFAULT_BASE_URL)
  const key = secret.trim()
  if (!key) throw new Error('grsai: API Key is required')

  const credits = await fetchAccountCredits(baseURL, key)
  const balanceHealth = healthForBalance(credits, metadata.balanceWarningThreshold, true)
  const metrics: NormalizedMetric[] = [balanceMetric('balance', '剩余积分', credits, '积分')]
  let health: AccountSnapshot['healthStatus'] = balanceHealth

  let keyCredits: number | null = null
  try {
    keyCredits = await fetchKeyRemainingCredits(baseURL, key)
  } catch (error) {
    if (error instanceof ProviderRequestError && error.kind === 'unauthorized') throw error
    // The auxiliary endpoint is optional: any non-auth failure degrades to the
    // account balance alone instead of hiding the primary reading.
    keyCredits = null
  }
  if (keyCredits !== null) {
    const keyHealth = healthForBalance(keyCredits, metadata.balanceWarningThreshold, true)
    health = worseHealth(health, keyHealth)
    metrics.push(valueMetric('key-remaining', '本 Key 剩余积分', keyCredits, '积分'))
  }

  return finalizeSnapshot(
    snapshotWith(
      credential,
      {
        kind: 'balance',
        planName: 'Grsai',
        statusText: '',
        allowedModels: [],
        metrics,
      },
      now,
      health,
    ),
    now,
  )
}
