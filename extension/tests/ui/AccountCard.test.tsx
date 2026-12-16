import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it } from 'vitest'
import type { AccountSnapshot, Credential, NormalizedMetric } from '../../src/domain/types'
import { AccountCard } from '../../src/ui/components/AccountCard'

const credential: Credential = {
  id: 'cred-od',
  name: 'OpenDesign 主力',
  providerId: 'opendesign',
  credentialKind: 'apiKey',
  isEnabled: true,
  sortOrder: 0,
  metadata: {},
  keySuffix: '7c1d',
}

const thresholds = { warning: 80, critical: 95 }
const now = 1_797_000_000_000

function snapshot(metrics: NormalizedMetric[], overrides: Partial<AccountSnapshot> = {}): AccountSnapshot {
  return {
    credentialId: 'cred-od',
    providerId: 'opendesign',
    kind: 'periodic',
    planName: 'OpenDesign Go',
    statusText: '',
    billingMode: '',
    subscriptionEndAt: null,
    healthStatus: 'normal',
    fetchedAt: 1_797_000_000,
    allowedModels: [],
    metrics,
    lastError: '',
    autoPaused: false,
    pauseReason: '',
    cooldownUntil: null,
    ...overrides,
  }
}

const balanceMetric: NormalizedMetric = {
  id: 'balance',
  label: '可用余额',
  semantic: 'balance',
  usedPercent: null,
  balanceValue: 0.64,
  value: null,
  currency: 'USD',
  resetAt: null,
}

describe('extension OpenDesign AccountCard (docker snapshot shape)', () => {
  it('renders the focus ring and weekly bar instead of collapsing into a balance-only card', () => {
    const html = renderToStaticMarkup(
      <AccountCard
        credential={credential}
        snapshot={snapshot([
          {
            id: 'five-hour',
            label: '5 小时用量',
            semantic: 'usedQuota',
            usedPercent: 10,
            balanceValue: null,
            value: null,
            currency: 'USD',
            resetAt: 1_797_397_200,
          },
          {
            id: 'weekly',
            label: '每周用量',
            semantic: 'usedQuota',
            usedPercent: 5.45,
            balanceValue: null,
            value: null,
            currency: 'USD',
            resetAt: 1_797_897_600,
          },
          balanceMetric,
        ])}
        thresholds={thresholds}
        mode="docker"
        now={now}
      />,
    )

    expect(html).toContain('mt-ring-pair')
    expect(html).toContain('5 小时用量')
    expect(html).toContain('mt-tick-col')
    expect(html).toContain('每周用量')
    expect(html).toContain('5%')
    // 有窗口指标时余额不抢主视觉，也不出现纯余额条。
    expect(html).not.toContain('mt-balance-amount')
    expect(html).not.toContain('$0.64')
  })

  it('falls back to the balance strip when the plan is ineligible and metrics hold no window', () => {
    const html = renderToStaticMarkup(
      <AccountCard
        credential={credential}
        snapshot={snapshot([balanceMetric], {
          statusText: 'Coding Plan 未开通或不可用',
        })}
        thresholds={thresholds}
        mode="docker"
        now={now}
      />,
    )

    expect(html).toContain('mt-balance-amount')
    expect(html).toContain('$0.64')
    expect(html).not.toContain('mt-ring-pair')
  })
})
