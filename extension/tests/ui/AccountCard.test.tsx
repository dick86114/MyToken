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

describe('extension OpenDesign AccountCard labels', () => {
  it('shows the OpenDesign provider label and Control Key subtitle in both modes', () => {
    const dockerHtml = renderToStaticMarkup(
      <AccountCard
        credential={credential}
        snapshot={snapshot([balanceMetric], { planName: '' })}
        thresholds={thresholds}
        mode="docker"
        now={now}
      />,
    )
    // Docker falls back to providerLabel instead of showing the raw providerId.
    expect(dockerHtml).toContain('OpenDesign')
    expect(dockerHtml).not.toContain('>opendesign<')

    const standaloneHtml = renderToStaticMarkup(
      <AccountCard
        credential={credential}
        snapshot={snapshot([balanceMetric])}
        thresholds={thresholds}
        mode="standalone"
        now={now}
      />,
    )
    expect(standaloneHtml).toContain('Control Key')

    const workspaceHtml = renderToStaticMarkup(
      <AccountCard
        credential={{ ...credential, metadata: { workspaceId: 'ws-123' } }}
        snapshot={snapshot([balanceMetric])}
        thresholds={thresholds}
        mode="standalone"
        now={now}
      />,
    )
    expect(workspaceHtml).toContain('Control Key · ws-123')
  })

  it('shows the remaining 429 cooldown while reminding that manual refresh is available', () => {
    const cooldownHtml = renderToStaticMarkup(
      <AccountCard
        credential={credential}
        snapshot={snapshot([balanceMetric], {
          healthStatus: 'stale',
          cooldownUntil: Math.floor(now / 1000) + 120,
          lastError: 'upstream rate limited',
        })}
        thresholds={thresholds}
        mode="standalone"
        now={now}
      />,
    )
    expect(cooldownHtml).toContain('429 冷却中')
    expect(cooldownHtml).toContain('2 分钟后自动重试')
    expect(cooldownHtml).toContain('可手动刷新')

    const expiredHtml = renderToStaticMarkup(
      <AccountCard
        credential={credential}
        snapshot={snapshot([balanceMetric], { cooldownUntil: Math.floor(now / 1000) - 5 })}
        thresholds={thresholds}
        mode="standalone"
        now={now}
      />,
    )
    expect(expiredHtml).not.toContain('429 冷却中')
  })
})

describe('extension Grsai balance AccountCard', () => {
  it('renders the raw credit balance strip without inventing a focus ring', () => {
    const grsaiCredential: Credential = {
      id: 'cred-grsai',
      name: 'Grsai 主力',
      providerId: 'grsai',
      credentialKind: 'apiKey',
      isEnabled: true,
      sortOrder: 0,
      metadata: {},
      keySuffix: 'test',
    }
    const html = renderToStaticMarkup(
      <AccountCard
        credential={grsaiCredential}
        snapshot={snapshot(
          [
            {
              id: 'balance',
              label: '剩余积分',
              semantic: 'balance',
              usedPercent: null,
              balanceValue: 3800,
              value: null,
              currency: '积分',
              resetAt: null,
            },
            {
              id: 'key-remaining',
              label: '本 Key 剩余积分',
              semantic: 'value',
              usedPercent: null,
              balanceValue: null,
              value: 1200,
              currency: '积分',
              resetAt: null,
            },
          ],
          {
            credentialId: grsaiCredential.id,
            providerId: 'grsai',
            planName: 'Grsai',
            kind: 'balance',
          },
        )}
        thresholds={thresholds}
        mode="docker"
        now={now}
      />,
    )
    expect(html).toContain('mt-balance-amount')
    expect(html).toContain('>3.8k<')
    expect(html).toContain('title="3,800 积分"')
    expect(html).toContain('aria-label="剩余积分 3,800 积分"')
    expect(html).toContain('Grsai · 积分')
    expect(html).not.toContain('积分 3800')
    expect(html).not.toContain('mt-ring-pair')

    const standaloneHtml = renderToStaticMarkup(
      <AccountCard
        credential={grsaiCredential}
        snapshot={snapshot(
          [
            {
              id: 'balance',
              label: '剩余积分',
              semantic: 'balance',
              usedPercent: null,
              balanceValue: 30301762,
              value: null,
              currency: '积分',
              resetAt: null,
            },
          ],
          {
            credentialId: grsaiCredential.id,
            providerId: 'grsai',
            planName: '',
            kind: 'balance',
          },
        )}
        thresholds={thresholds}
        mode="standalone"
        now={now}
      />,
    )
    expect(standaloneHtml).toContain('>30.3M<')
    expect(standaloneHtml).toContain('title="30,301,762 积分"')
    expect(standaloneHtml).toContain('aria-label="剩余积分 30,301,762 积分"')
    expect(standaloneHtml).toContain('Grsai · 积分')
    expect(standaloneHtml).not.toContain('积分 30301762')
  })
})

describe('extension MiniMax / StepFun dual-mode AccountCard', () => {
  function dualCredential(providerId: string, usageKind?: string): Credential {
    return {
      id: `cred-${providerId}-${usageKind ?? 'default'}`,
      name: providerId === 'minimax' ? 'MiniMax' : '阶跃星辰',
      providerId: providerId as Credential['providerId'],
      credentialKind: 'apiKey',
      isEnabled: true,
      sortOrder: 0,
      metadata: usageKind === undefined ? {} : { usageKind },
      keySuffix: 'test',
    }
  }

  const quota = (id: string, label: string, usedPercent: number, resetAt = 1_797_397_200): NormalizedMetric => ({
    id,
    label,
    semantic: 'usedQuota',
    usedPercent,
    balanceValue: null,
    value: null,
    currency: '',
    resetAt,
  })

  const money = (id: string, label: string, value: number, currency = 'CNY'): NormalizedMetric => ({
    id,
    label,
    semantic: id === 'balance' ? 'balance' : 'value',
    usedPercent: null,
    balanceValue: id === 'balance' ? value : null,
    value: id === 'balance' ? null : value,
    currency,
    resetAt: null,
  })

  const availability: NormalizedMetric = {
    id: 'availability',
    label: '账户状态',
    semantic: 'status',
    usedPercent: null,
    balanceValue: null,
    value: 1,
    currency: '',
    resetAt: null,
  }

  const renderCard = (
    credential: Credential,
    metrics: NormalizedMetric[],
    options: { mode?: 'standalone' | 'docker'; planName?: string } = {},
  ) =>
    renderToStaticMarkup(
      <AccountCard
        credential={credential}
        snapshot={snapshot(metrics, {
          credentialId: credential.id,
          providerId: credential.providerId,
          planName: options.planName ?? credential.name,
        })}
        thresholds={thresholds}
        mode={options.mode ?? 'docker'}
        now={now}
      />,
    )

  it('renders MiniMax plan as focus ring plus weekly bar', () => {
    const credential = dualCredential('minimax', 'plan')
    const html = renderCard(credential, [
      quota('five-hour', '5 小时用量', 8),
      quota('weekly', '每周用量', 42, 1_797_897_600),
    ])
    expect(html).toContain('mt-ring-pair')
    expect(html).toContain('5 小时用量')
    expect(html).toContain('mt-tick-col')
    expect(html).toContain('每周用量')
    expect(html).toContain('42%')
    expect(html).not.toContain('mt-balance-amount')
    // 缺省 usageKind 按 MiniMax 默认套餐处理。
    expect(renderCard(dualCredential('minimax'), [quota('five-hour', '5 小时用量', 8)], { mode: 'standalone' })).toContain('M Plan 套餐')
  })

  it('renders MiniMax api as a balance strip with cash and voucher composition', () => {
    const credential = dualCredential('minimax', 'api')
    const html = renderCard(credential, [
      money('balance', '可用余额', 128.4),
      money('cashBalance', '现金余额', 100),
      money('voucherBalance', '代金券', 28.4),
      availability,
    ])
    expect(html).toContain('mt-balance-amount')
    expect(html).toContain('¥128.40')
    expect(html).toContain('现金 ¥100.00')
    expect(html).toContain('代金券 ¥28.40')
    expect(html).not.toContain('mt-ring-pair')
    expect(renderCard(credential, [money('balance', '可用余额', 128.4)], { mode: 'standalone' })).toContain('按量余额')
  })

  it('renders StepFun plan with the main quota as focus ring and bonus as bar', () => {
    const credential = dualCredential('stepfun', 'plan')
    const html = renderCard(credential, [
      // Go 按到期时间排序，加油包先到期时排在 plan-total 前面。
      quota('bonus-bonus', '加油包额度', 43.75),
      quota('plan-total', '本月额度', 63),
      { id: 'plan-status', label: '订阅状态', semantic: 'status', usedPercent: null, balanceValue: null, value: 1, currency: '', resetAt: null },
    ])
    expect(html).toContain('mt-ring-pair')
    expect(html).toContain('本月额度')
    expect(html).toContain('mt-tick-col')
    expect(html).toContain('加油包额度')
    expect(html).toContain('63%')
    expect(html).toContain('44%')
    expect(html).not.toContain('mt-balance-amount')
    expect(renderCard(credential, [quota('plan-total', '本月额度', 63)], { mode: 'standalone' })).toContain('Step Plan')
  })

  it('renders StepFun api as a balance strip with topped-up and granted composition', () => {
    const credential = dualCredential('stepfun', 'api')
    const html = renderCard(credential, [
      money('balance', '余额', 128.4),
      money('toppedUpBalance', '充值余额', 100),
      money('grantedBalance', '赠金余额', 28.4),
      availability,
    ])
    expect(html).toContain('mt-balance-amount')
    expect(html).toContain('¥128.40')
    expect(html).toContain('充值 ¥100.00')
    expect(html).toContain('赠金 ¥28.40')
    expect(html).not.toContain('mt-ring-pair')
    // 缺省 usageKind 按 StepFun 默认 API 按量处理。
    expect(renderCard(dualCredential('stepfun'), [money('balance', '余额', 128.4)], { mode: 'standalone' })).toContain('API 按量')
  })
})
