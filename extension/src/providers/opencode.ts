import type { AccountSnapshot, Credential, NormalizedMetric } from '../domain/types'
import { providerMetadata } from '../domain/metadata'
import { joinURL, requestJson } from './http'
import {
  type AdapterOptions,
  boolField,
  finalizeSnapshot,
  firstNonEmpty,
  flexibleNumber,
  maxFloat,
  parseISOTime,
  percentOf,
  requireKind,
  snapshotWith,
} from './shared'

const OPENCODE_DEFAULT_BASE_URL = 'https://opencode.ai/console'

interface OpenCodeMeter {
  startsAt?: string
  resetsAt?: string
  limitMicroCents?: number | string
  usedMicroCents?: number | string
}

interface OpenCodeStatus {
  product?: string
  renewalProduct?: string
  cancelAtPeriodEnd?: boolean | string
  renewalPending?: boolean | string
  renewalAuthorizationRequired?: boolean | string
  access?: {
    startsAt?: string
    endsAt?: string
    meters?: {
      fiveHour?: OpenCodeMeter
      week?: OpenCodeMeter
      month?: OpenCodeMeter
    }
  }
}

function meterMetric(id: string, label: string, meter: OpenCodeMeter): NormalizedMetric {
  const used = maxFloat(0, (flexibleNumber(meter.usedMicroCents) ?? 0) / 100_000_000)
  const limit = maxFloat(0, (flexibleNumber(meter.limitMicroCents) ?? 0) / 100_000_000)
  return {
    id,
    label,
    semantic: 'usedQuota',
    usedPercent: percentOf(used, limit),
    balanceValue: null,
    value: null,
    currency: '$',
    resetAt: parseISOTime(meter.resetsAt),
  }
}

function statusText(status: OpenCodeStatus): string {
  if (boolField(status, 'renewalPending')) return '续费处理中'
  if (boolField(status, 'renewalAuthorizationRequired')) return '需要重新授权支付'
  if (boolField(status, 'cancelAtPeriodEnd')) return '将在当前周期结束后到期'
  return '正常续费'
}

export async function fetchOpenCode(
  credential: Credential,
  secret: string,
  options: AdapterOptions = {},
): Promise<AccountSnapshot> {
  requireKind(credential, 'opencode', 'bearerAPIKey')
  providerMetadata('opencode', credential.metadata, options.allowPrivate ?? true)
  const now = options.now ?? new Date()
  const baseURL = firstNonEmpty(options.baseURL, OPENCODE_DEFAULT_BASE_URL)
  const status = await requestJson<OpenCodeStatus>(joinURL(baseURL, '/api/go/status'), {
    headers: { Authorization: `Bearer ${secret}`, Accept: 'application/json' },
  })

  const meters = status.access?.meters
  if (
    !meters?.fiveHour ||
    !meters.week ||
    !meters.month ||
    (status.product !== 'go' && status.product !== 'go-plus')
  ) {
    throw new Error('OpenCode: no valid Go subscription')
  }

  const metrics: NormalizedMetric[] = [
    meterMetric('fiveHour', '5 小时', meters.fiveHour),
    meterMetric('weekly', '周', meters.week),
    meterMetric('monthly', '月', meters.month),
  ]
  const planName = status.product === 'go-plus' ? 'OpenCode Go Plus' : 'OpenCode Go'
  const billingMode = boolField(status, 'cancelAtPeriodEnd') ? '取消续订' : '自动续费'

  return finalizeSnapshot(
    snapshotWith(credential, {
      kind: 'periodic',
      planName,
      statusText: statusText(status),
      billingMode,
      allowedModels: [],
      subscriptionEndAt: parseISOTime(status.access?.endsAt),
      metrics,
    }, now),
    now,
  )
}

