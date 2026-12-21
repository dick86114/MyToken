import type { AccountSnapshot, Credential, ProviderID } from '../domain/types'
import type { Adapter, AdapterOptions } from './shared'
import { fetchRoutin } from './routin'
import { fetchDeepSeek } from './deepseek'
import { fetchGLM } from './glm'
import { fetchVolcengine } from './volcengine'
import { fetchNewAPI } from './newapi'
import { fetchCommandCode } from './commandcode'
import { fetchXiaomi } from './xiaomi'
import { fetchOpenCode } from './opencode'
import { fetchStepFun } from './stepfun'
import { fetchMiniMax } from './minimax'
import { fetchOpenDesign } from './opendesign'
import { fetchGrsai } from './grsai'

const ADAPTERS: Record<ProviderID, Adapter['fetch']> = {
  routin: fetchRoutin,
  deepseek: fetchDeepSeek,
  glm: fetchGLM,
  volcengine: fetchVolcengine,
  newAPI: fetchNewAPI,
  commandCode: fetchCommandCode,
  xiaomi: fetchXiaomi,
  opencode: fetchOpenCode,
  stepfun: fetchStepFun,
  minimax: fetchMiniMax,
  opendesign: fetchOpenDesign,
  grsai: fetchGrsai,
}

export function getAdapter(providerId: ProviderID): Adapter['fetch'] {
  const adapter = ADAPTERS[providerId]
  if (!adapter) throw new Error(`unsupported provider: ${providerId}`)
  return adapter
}

export function fetchCredentialSnapshot(
  credential: Credential,
  secret: string,
  options: AdapterOptions = {},
): Promise<AccountSnapshot> {
  return getAdapter(credential.providerId)(credential, secret, options)
}

export const ADAPTER_IDS = Object.keys(ADAPTERS) as ProviderID[]
