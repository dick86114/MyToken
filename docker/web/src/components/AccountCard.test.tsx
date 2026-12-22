import type { ReactElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { normalizeSummary } from '../api/normalize'
import type { AccountSummary } from '../api/types'
import { THEMES } from '../theme/palettes'
import { ThemeProvider } from '../theme/ThemeProvider'
import { formatDurationMs, formatMoney, formatMetricValue } from '../utils/format'
import { isAlerting } from '../utils/health'
import { COMPACT_VERTICAL_RING_SIZE, AccountCard, accountSubtitle } from './AccountCard'

const palette = THEMES.default.light

function renderWithTheme(node: ReactElement): string {
  return renderToStaticMarkup(<ThemeProvider>{node}</ThemeProvider>)
}

function makeGlmAccount(): AccountSummary {
  return {
    id: 'cred-glm',
    name: 'GLM Coding 主号',
    providerId: 'glm',
    kind: 'progress',
    healthStatus: 'normal',
    planName: 'Max',
    enabled: true,
    refreshIntervalSec: 300,
    metrics: [
      { id: 'fiveHour', label: '5 小时配额', semantic: 'usedQuota', percent: 42 },
      { id: 'weekly', label: '周配额', semantic: 'usedQuota', percent: 18 },
      { id: 'activity-usage-duration', label: '累计使用时长', semantic: 'other', value: 964_653_858 },
      { id: 'activity-calls', label: '总调用次数', semantic: 'other', value: 1234 },
    ],
  }
}

describe('AccountCard density, semantic formatters and disabled isolation', () => {
  it('hides secondary activity stats in compact density and shows formatted duration in full density', () => {
    expect(formatDurationMs(964_653_858)).toBe('11天 3小时')

    const account = makeGlmAccount()
    const fullMarkup = renderWithTheme(
      <AccountCard
        account={account}
        palette={palette}
        mode="light"
        density="full"
        onSelect={vi.fn()}
      />,
    )
    expect(fullMarkup).toContain('11天 3小时')
    expect(fullMarkup).not.toContain('964,653,858')
    expect(fullMarkup).toContain('总调用次数')
    expect(fullMarkup).toContain('box-shadow:none')
    expect(fullMarkup).not.toMatch(/text-\[(?:9|10|11)px\]/)

    const compactMarkup = renderWithTheme(
      <AccountCard
        account={account}
        palette={palette}
        mode="light"
        density="compact"
        onSelect={vi.fn()}
      />,
    )
    expect(compactMarkup).toContain('5 小时配额')
    expect(compactMarkup).not.toContain('累计使用时长')
    expect(compactMarkup).not.toContain('总调用次数')
  })

  it('formats Xiaomi plan-status enum as 中文状态 and prepends CommandCode $ currency', () => {
    const xiaomiAndCmd: AccountSummary[] = [
      {
        id: 'cred-xiaomi',
        name: '小米 Token Plan',
        providerId: 'xiaomi',
        kind: 'progress',
        healthStatus: 'normal',
        enabled: true,
        metrics: [
          { id: 'monthly', label: '月配额', semantic: 'usedQuota', percent: 25 },
          { id: 'plan-status', label: '订阅状态', semantic: 'status', value: 1 },
        ],
      },
      {
        id: 'cred-cmd',
        name: 'CommandCode Pro',
        providerId: 'commandCode',
        kind: 'progress',
        healthStatus: 'critical',
        enabled: true,
        metrics: [
          { id: 'quota', label: '月度限额', semantic: 'usedQuota', percent: 98 },
          { id: 'remaining', label: '剩余额度', semantic: 'other', value: 4.5, currency: '$' },
        ],
      },
    ]

    const xiaomiMarkup = renderWithTheme(
      <AccountCard
        account={xiaomiAndCmd[0]}
        palette={palette}
        mode="light"
        density="full"
        onSelect={vi.fn()}
      />,
    )
    expect(xiaomiMarkup).toContain('有效')

    const cmdMarkup = renderWithTheme(
      <AccountCard
        account={xiaomiAndCmd[1]}
        palette={palette}
        mode="light"
        density="full"
        onSelect={vi.fn()}
      />,
    )
    expect(cmdMarkup).toContain('$4.50')
  })

  it('labels StepFun billing modes in the account subtitle', () => {
    const base: AccountSummary = {
      id: 'cred-stepfun',
      name: '阶跃星辰主号',
      providerId: 'stepfun',
      kind: 'balance',
      healthStatus: 'normal',
      enabled: true,
      metrics: [],
    }
    expect(accountSubtitle({ ...base, metadata: { usageKind: 'plan' } })).toBe('Step Plan')
    expect(accountSubtitle({ ...base, metadata: { usageKind: 'api' } })).toBe('API 按量')
  })

  it('labels MiniMax billing modes and renders dual windows or balance accordingly', () => {
    const plan: AccountSummary = {
      id: 'cred-mm-plan',
      name: 'MiniMax M Plan',
      providerId: 'minimax',
      credentialKind: 'apiKey',
      kind: 'progress',
      healthStatus: 'normal',
      enabled: true,
      planName: 'M Plan',
      metadata: { usageKind: 'plan' },
      metrics: [
        { id: 'five-hour', label: '5 小时用量', semantic: 'usedQuota', percent: 8 },
        { id: 'weekly', label: '每周用量', semantic: 'usedQuota', percent: 23 },
      ],
    }
    const balance: AccountSummary = {
      id: 'cred-mm-api',
      name: 'MiniMax Admin',
      providerId: 'minimax',
      credentialKind: 'apiKey',
      kind: 'balance',
      healthStatus: 'normal',
      enabled: true,
      metadata: { usageKind: 'api' },
      metrics: [],
      balance: {
        amount: 86.5,
        currency: 'CNY',
        composition: '现金 ¥70.00 · 代金券 ¥16.50',
      },
    }

    expect(accountSubtitle(plan)).toBe('M Plan 套餐')
    expect(accountSubtitle(balance)).toBe('按量余额')
    // Missing usageKind defaults to M Plan, matching macOS.
    expect(
      accountSubtitle({ ...plan, subtitle: undefined, planName: undefined, metadata: {} }),
    ).toBe('M Plan 套餐')

    const planMarkup = renderWithTheme(
      <AccountCard account={plan} palette={palette} mode="light" density="full" onSelect={vi.fn()} />,
    )
    expect(planMarkup).toContain('5 小时用量')
    expect(planMarkup).toContain('每周用量')
    expect(planMarkup).toContain('M Plan 套餐')
    expect(planMarkup).not.toMatch(/token/i)

    const balanceMarkup = renderWithTheme(
      <AccountCard
        account={balance}
        palette={palette}
        mode="light"
        density="full"
        onSelect={vi.fn()}
      />,
    )
    expect(balanceMarkup).toContain('¥86.50')
    expect(balanceMarkup).toContain('现金 ¥70.00 · 代金券 ¥16.50')
    expect(balanceMarkup).toContain('按量余额')
  })

  it('renders disabled accounts cleanly without triggering alert counting', () => {
    expect(isAlerting('disabled')).toBe(false)
    const disabledMarkup = renderWithTheme(
      <AccountCard
        account={{
          id: 'cred-dis',
          name: '已停用测试',
          providerId: 'deepseek',
          kind: 'balance',
          healthStatus: 'disabled',
          enabled: false,
          metrics: [],
        }}
        palette={palette}
        mode="light"
        density="full"
        onSelect={vi.fn()}
      />,
    )
    expect(disabledMarkup).toContain('已停用')
    expect(disabledMarkup).toContain('暂停同步且不计入告警')
  })
})

describe('AccountCard compact GLM MCP exclusion and full progress bars (#165)', () => {
  const count = (markup: string, needle: string) => markup.split(needle).length - 1

  function glmWithMcp(): AccountSummary {
    return {
      id: 'cred-glm-mcp',
      name: 'GLM Coding 主号',
      providerId: 'glm',
      kind: 'progress',
      healthStatus: 'normal',
      enabled: true,
      metrics: [
        { id: 'five-hour', label: '5 小时用量', semantic: 'usedQuota', percent: 42, resetInSeconds: 3600 },
        { id: 'weekly', label: '每周用量', semantic: 'usedQuota', percent: 18, resetInSeconds: 86400 },
        { id: 'zcode-mcp', label: 'MCP 调用量', semantic: 'usedQuota', percent: 24, resetInSeconds: 86400 },
        { id: 'model-calls', label: '模型调用量', semantic: 'value', value: 1234 },
      ],
    }
  }

  it('hides GLM MCP usage in compact density and keeps it in full density', () => {
    const account = glmWithMcp()
    const compact = renderWithTheme(
      <AccountCard account={account} palette={palette} mode="light" density="compact" onSelect={vi.fn()} />,
    )
    expect(compact).not.toContain('MCP 调用量')
    expect(compact).not.toContain('zcode-mcp')
    expect(compact).toContain('5 小时用量')
    expect(compact).toContain('每周用量')
    expect(count(compact, 'data-focus-ring')).toBe(2)
    expect(compact).toContain('metric-grid metric-2')

    const full = renderWithTheme(
      <AccountCard account={account} palette={palette} mode="light" density="full" onSelect={vi.fn()} />,
    )
    expect(full).toContain('MCP 调用量')
    expect(full).toContain('模型调用量')
    expect(count(full, 'data-metric-progress-bar')).toBe(3)
    expect(full).not.toContain('data-focus-ring')
  })

  it('renders full-density percent metrics as progress bars with aria values and tone colours', () => {
    const account: AccountSummary = {
      id: 'cred-full-progress',
      name: '火山方舟',
      providerId: 'volcengine',
      kind: 'progress',
      healthStatus: 'warning',
      enabled: true,
      metrics: [
        { id: 'fiveHour', label: '5 小时', semantic: 'usedQuota', percent: 86, resetInSeconds: 3600, tone: 'warning' },
        { id: 'weekly', label: '周额度', semantic: 'usedQuota', percent: 96, resetInSeconds: 86400, tone: 'critical' },
      ],
    }
    const full = renderWithTheme(
      <AccountCard account={account} palette={palette} mode="light" density="full" onSelect={vi.fn()} />,
    )
    expect(full).not.toContain('data-focus-ring')
    expect(count(full, 'data-metric-progress-bar')).toBe(2)
    expect(count(full, 'role="progressbar"')).toBe(2)
    expect(full).toContain('aria-valuenow="86"')
    expect(full).toContain('aria-valuenow="96"')
    expect(full).toContain('aria-label="5 小时 86%"')
    expect(full).toContain('aria-label="周额度 96%"')
    expect(full).toContain('#D9932E')
    expect(full).toContain('#E15B5B')
    expect(full).toContain('metric-grid metric-2')
    expect(full).toContain('重置 ')
    expect(full).toContain('1h')
    expect(full).not.toMatch(/text-\[(?:9|10|11)px\]/)

    const compact = renderWithTheme(
      <AccountCard account={account} palette={palette} mode="light" density="compact" onSelect={vi.fn()} />,
    )
    expect(compact).toContain('data-focus-ring')
    expect(compact).not.toContain('data-metric-progress-bar')
  })

  it('stacks CommandCode compact rings above their labels in one three-column row', () => {
    const account: AccountSummary = {
      id: 'cred-cc',
      name: 'CommandCode Pro',
      providerId: 'commandCode',
      kind: 'progress',
      healthStatus: 'normal',
      enabled: true,
      metrics: [
        { id: 'credit-progress', label: '月', semantic: 'usedQuota', percent: 64, resetInSeconds: 86400 },
        { id: 'five-hour', label: '5 小时', semantic: 'usedQuota', percent: 38, resetInSeconds: 3600 },
        { id: 'weekly', label: '周', semantic: 'usedQuota', percent: 86, resetInSeconds: 7200 },
        { id: 'request-count', label: '累计请求', semantic: 'value', value: 12840 },
      ],
    }
    const compact = renderWithTheme(
      <AccountCard account={account} palette={palette} mode="light" density="compact" onSelect={vi.fn()} />,
    )
    expect(compact).toContain('metric-grid metric-3 metric-vertical')
    expect(count(compact, 'data-focus-ring')).toBe(3)
    expect(count(compact, 'metric-cell-vertical')).toBe(3)
    expect(count(compact, 'metric-cell-horizontal')).toBe(0)
    expect(count(compact, 'flex-col')).toBeGreaterThanOrEqual(3)
    expect(compact).toContain(`width:${COMPACT_VERTICAL_RING_SIZE}px`)
    expect(compact).toContain(`height:${COMPACT_VERTICAL_RING_SIZE}px`)
    expect(COMPACT_VERTICAL_RING_SIZE).toBeGreaterThanOrEqual(36)
    expect(COMPACT_VERTICAL_RING_SIZE).toBeLessThanOrEqual(40)
    expect(compact).toContain('5 小时')
    // Ring precedes the label text inside each vertical cell.
    const firstCell = compact.indexOf('metric-cell-vertical')
    const firstRing = compact.indexOf('data-focus-ring', firstCell)
    const firstLabel = compact.indexOf('月', firstRing)
    expect(firstCell).toBeGreaterThan(-1)
    expect(firstRing).toBeGreaterThan(firstCell)
    expect(firstLabel).toBeGreaterThan(firstRing)
    // Compact keeps secondary values hidden.
    expect(compact).not.toContain('累计请求')

    const full = renderWithTheme(
      <AccountCard account={account} palette={palette} mode="light" density="full" onSelect={vi.fn()} />,
    )
    expect(full).not.toContain('metric-cell-vertical')
    expect(full).not.toContain('metric-vertical')
    expect(count(full, 'data-metric-progress-bar')).toBe(3)
    expect(full).not.toContain('data-focus-ring')
    expect(full).toContain('累计请求')
  })
})

describe('AccountCard refresh timestamp and interval suppression', () => {
  afterEach(() => {
    vi.useRealTimers()
  })

  it('renders same-day HH:mm, cross-day MM/DD HH:mm, and 未同步 at bottom-right without bare Xm intervals', () => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date(2026, 11, 2, 10, 30, 0))

    const sameDayTs = new Date(2026, 11, 2, 10, 12, 45).toISOString()
    const crossDayTs = new Date(2026, 11, 1, 23, 40, 5).toISOString()

    const sameDayFull = renderWithTheme(
      <AccountCard
        account={{
          ...makeGlmAccount(),
          fetchedAt: sameDayTs,
          refreshIntervalSec: 86400,
          statusText: '调用 1,248',
        }}
        palette={palette}
        mode="light"
        density="full"
        onSelect={vi.fn()}
      />,
    )
    expect(sameDayFull).toContain('data-testid="account-sync-time"')
    expect(sameDayFull).toContain('10:12')
    expect(sameDayFull).toContain('title="2026-12-02 10:12:45"')
    expect(sameDayFull).toContain('tabular-nums')
    expect(sameDayFull).not.toContain('1440m')

    const sameDayCompact = renderWithTheme(
      <AccountCard
        account={{
          ...makeGlmAccount(),
          fetchedAt: sameDayTs,
          refreshIntervalSec: 900,
        }}
        palette={palette}
        mode="light"
        density="compact"
        onSelect={vi.fn()}
      />,
    )
    expect(sameDayCompact).toContain('data-testid="account-sync-time"')
    expect(sameDayCompact).toContain('10:12')
    expect(sameDayCompact).not.toContain('15m')

    const crossDayMarkup = renderWithTheme(
      <AccountCard
        account={{
          id: 'cred-ds',
          name: 'DeepSeek 主号',
          providerId: 'deepseek',
          kind: 'balance',
          healthStatus: 'normal',
          enabled: true,
          fetchedAt: crossDayTs,
          refreshIntervalSec: 86400,
          balance: { amount: 36.8, currency: 'CNY' },
          metrics: [],
        }}
        palette={palette}
        mode="light"
        density="full"
        onSelect={vi.fn()}
      />,
    )
    expect(crossDayMarkup).toContain('12/01 23:40')
    expect(crossDayMarkup).toContain('title="2026-12-01 23:40:05"')
    expect(crossDayMarkup).not.toContain('1440m')

    const unsyncedMarkup = renderWithTheme(
      <AccountCard
        account={{
          id: 'cred-unsynced',
          name: '未同步账号',
          providerId: 'openrouter',
          kind: 'progress',
          healthStatus: 'normal',
          enabled: true,
          fetchedAt: 0,
          refreshIntervalSec: 900,
          metrics: [],
        }}
        palette={palette}
        mode="light"
        density="full"
        onSelect={vi.fn()}
      />,
    )
    expect(unsyncedMarkup).toContain('未同步')
    expect(unsyncedMarkup).not.toContain('15m')
  })
})

describe('OpenDesign Coding Plan card', () => {
  it('renders dual USD windows and wallet balance with an OpenDesign Go subtitle', () => {
    const account: AccountSummary = {
      id: 'cred-od',
      name: 'OpenDesign 主力',
      providerId: 'opendesign',
      credentialKind: 'apiKey',
      kind: 'progress',
      healthStatus: 'normal',
      enabled: true,
      planName: 'OpenDesign Go',
      metadata: { workspaceId: 'ws-demo' },
      refreshIntervalSec: 300,
      metrics: [
        { id: 'five-hour', label: '5 小时用量', semantic: 'usedQuota', percent: 10 },
        { id: 'weekly', label: '每周用量', semantic: 'usedQuota', percent: 5.5 },
        { id: 'balance', label: '可用余额', semantic: 'balance', balance: 0.64, currency: 'USD' },
      ],
    }
    expect(accountSubtitle(account)).toBe('OpenDesign Go')

    const markup = renderWithTheme(
      <AccountCard account={account} palette={palette} mode="light" density="full" onSelect={vi.fn()} />,
    )
    expect(markup).toContain('5 小时用量')
    expect(markup).toContain('每周用量')
    expect(markup).toContain('可用余额')
    expect(markup).toContain('$0.64')
    expect(markup).toContain('OpenDesign Go')
  })

  it('renders a normalized periodic snapshot as dual windows with the balance as a secondary tile', () => {
    // 走真实 normalizeSummary 路径（Go 快照原始形态：kind=periodic + usedPercent 窗口 + balanceValue）。
    const summary = normalizeSummary({
      accounts: [
        {
          credential_id: 'cred-od-go',
          name: 'OpenDesign 主力',
          provider_id: 'opendesign',
          credential_kind: 'apiKey',
          kind: 'periodic',
          health_status: 'normal',
          plan_name: 'OpenDesign Go',
          metrics: [
            { id: 'five-hour', label: '5 小时用量', semantic: 'usedQuota', usedPercent: 10, currency: 'USD', resetAt: 1797397200 },
            { id: 'weekly', label: '每周用量', semantic: 'usedQuota', usedPercent: 5.45, currency: 'USD', resetAt: 1797897600 },
            { id: 'balance', label: '可用余额', semantic: 'balance', balanceValue: 0.64, currency: 'USD' },
          ],
        },
      ],
    })
    const account = summary.accounts[0]
    expect(account.kind).toBe('progress')

    const full = renderWithTheme(
      <AccountCard account={account} palette={palette} mode="light" density="full" onSelect={vi.fn()} />,
    )
    expect(full).toContain('5 小时用量')
    expect(full).toContain('每周用量')
    expect(full).toContain('可用余额')
    expect(full).toContain('$0.64')
    // 余额为次级瓦片，而非整卡余额主视觉
    expect(full).not.toContain('balance-block')

    const compact = renderWithTheme(
      <AccountCard account={account} palette={palette} mode="light" density="compact" onSelect={vi.fn()} />,
    )
    expect(compact).toContain('5 小时用量')
    expect(compact).toContain('每周用量')
    expect(compact).not.toContain('balance-block')
    // 简洁模式只保留窗口，次级余额瓦片隐藏
    expect(compact).not.toContain('可用余额')
  })

  it('shows the Coding Plan unavailable status without fabricating progress', () => {
    const account: AccountSummary = {
      id: 'cred-od-off',
      name: 'OpenDesign 未开通',
      providerId: 'opendesign',
      credentialKind: 'apiKey',
      kind: 'progress',
      healthStatus: 'normal',
      enabled: true,
      planName: 'OpenDesign Go',
      statusText: 'Coding Plan 未开通或不可用',
      metrics: [{ id: 'balance', label: '可用余额', semantic: 'balance', balance: 3.25, currency: 'USD' }],
    }
    const markup = renderWithTheme(
      <AccountCard account={account} palette={palette} mode="light" density="full" onSelect={vi.fn()} />,
    )
    expect(markup).toContain('Coding Plan 未开通或不可用')
    expect(markup).toContain('$3.25')
  })
})

describe('MiniMax / StepFun dual-mode cards (normalized Go snapshot shape)', () => {
  const accounts = normalizeSummary({
    accounts: [
      {
        credential_id: 'cred-mm-plan',
        name: 'MiniMax M Plan',
        provider_id: 'minimax',
        credential_kind: 'apiKey',
        kind: 'periodic',
        health_status: 'normal',
        plan_name: 'M Plan',
        metadata_json: '{"usageKind":"plan"}',
        metrics_json: JSON.stringify([
          { id: 'five-hour', label: '5 小时用量', semantic: 'usedQuota', usedPercent: 8, resetAt: 1797397200 },
          { id: 'weekly', label: '每周用量', semantic: 'usedQuota', usedPercent: 42.5, resetAt: 1797897600 },
        ]),
      },
      {
        credential_id: 'cred-mm-api',
        name: 'MiniMax 按量',
        provider_id: 'minimax',
        credential_kind: 'apiKey',
        kind: 'balance',
        health_status: 'normal',
        plan_name: '按量余额',
        metadata_json: '{"usageKind":"api"}',
        metrics_json: JSON.stringify([
          { id: 'balance', label: '可用余额', semantic: 'balance', balanceValue: 128.4, currency: 'CNY' },
          { id: 'cashBalance', label: '现金余额', semantic: 'value', value: 100, currency: 'CNY' },
          { id: 'voucherBalance', label: '代金券', semantic: 'value', value: 28.4, currency: 'CNY' },
          { id: 'availability', label: '账户状态', semantic: 'status', value: 1 },
        ]),
      },
      {
        credential_id: 'cred-sf-plan',
        name: '阶跃星辰 Step Plan',
        provider_id: 'stepfun',
        credential_kind: 'apiKey',
        kind: 'periodic',
        health_status: 'normal',
        plan_name: 'Token-Plus-月付',
        metadata_json: '{"usageKind":"plan"}',
        metrics_json: JSON.stringify([
          { id: 'bonus-bonus', label: '加油包额度', semantic: 'usedQuota', usedPercent: 43.75 },
          { id: 'plan-total', label: '本月额度', semantic: 'usedQuota', usedPercent: 63 },
          { id: 'plan-status', label: '订阅状态', semantic: 'status', value: 1 },
        ]),
      },
      {
        credential_id: 'cred-sf-api',
        name: '阶跃星辰 API',
        provider_id: 'stepfun',
        credential_kind: 'apiKey',
        kind: 'balance',
        health_status: 'normal',
        plan_name: 'API 余额',
        metadata_json: '{"usageKind":"api"}',
        metrics_json: JSON.stringify([
          { id: 'balance', label: '余额', semantic: 'balance', balanceValue: 128.4, currency: 'CNY' },
          { id: 'toppedUpBalance', label: '充值余额', semantic: 'value', value: 100, currency: 'CNY' },
          { id: 'grantedBalance', label: '赠金余额', semantic: 'value', value: 28.4, currency: 'CNY' },
          { id: 'availability', label: '账户状态', semantic: 'status', value: 1 },
        ]),
      },
    ],
  }).accounts

  const render = (account: AccountSummary, density: 'full' | 'compact') =>
    renderWithTheme(
      <AccountCard
        account={account}
        palette={palette}
        mode="light"
        density={density}
        onSelect={vi.fn()}
      />,
    )

  it('renders MiniMax plan as dual percent windows in both densities without a balance block', () => {
    const account = accounts[0]
    expect(account.kind).toBe('progress')
    for (const density of ['full', 'compact'] as const) {
      const markup = render(account, density)
      expect(markup).toContain('5 小时用量')
      expect(markup).toContain('每周用量')
      expect(markup).not.toContain('balance-block')
    }
  })

  it('renders MiniMax api as a balance card in both densities', () => {
    const account = accounts[1]
    expect(account.kind).toBe('balance')
    for (const density of ['full', 'compact'] as const) {
      const markup = render(account, density)
      expect(markup).toContain('balance-block')
      expect(markup).toContain('¥128.40')
      expect(markup).not.toContain('5 小时用量')
      expect(markup).not.toContain('现金余额')
    }
  })

  it('renders StepFun plan as percent windows including the bonus bucket in both densities', () => {
    const account = accounts[2]
    expect(account.kind).toBe('progress')
    for (const density of ['full', 'compact'] as const) {
      const markup = render(account, density)
      expect(markup).toContain('本月额度')
      expect(markup).toContain('加油包额度')
      expect(markup).not.toContain('balance-block')
    }
  })

  it('renders StepFun api as a balance card in both densities', () => {
    const account = accounts[3]
    expect(account.kind).toBe('balance')
    for (const density of ['full', 'compact'] as const) {
      const markup = render(account, density)
      expect(markup).toContain('balance-block')
      expect(markup).toContain('¥128.40')
      expect(markup).not.toContain('本月额度')
      expect(markup).not.toContain('充值余额')
    }
  })
})


describe('GRSai pure balance card (normalized Go snapshot shape)', () => {
  const summary = normalizeSummary({
    accounts: [
      {
        credential_id: 'cred-grsai',
        name: 'Grsai 主力',
        provider_id: 'grsai',
        credential_kind: 'apiKey',
        kind: 'balance',
        health_status: 'normal',
        plan_name: '',
        status_text: '',
        allowed_models_json: '[]',
        metadata_json: '{"balanceWarningThreshold":"500"}',
        metrics_json: JSON.stringify([
          { id: 'balance', label: '剩余积分', semantic: 'balance', balanceValue: 3800, currency: '积分' },
          { id: 'key-remaining', label: '本 Key 剩余积分', semantic: 'value', value: 1200 },
        ]),
      },
    ],
  })
  const account = summary.accounts[0]
  const render = (density: 'full' | 'compact') =>
    renderWithTheme(
      <AccountCard
        account={account}
        palette={palette}
        mode="light"
        density={density}
        onSelect={vi.fn()}
      />,
    )

  it('formats 积分 compactly without FX conversion while keeping CNY/USD intact', () => {
    expect(formatMoney(3800, '积分')).toBe('3.8k')
    expect(formatMoney(3800, '积分', { trimZero: true })).toBe('3.8k')
    expect(formatMoney(3800.5, '积分')).toBe('3.8k')
    expect(formatMoney(30301762, '积分')).toBe('30.3M')
    expect(formatMoney(36.8, 'CNY')).toBe('¥36.80')
    expect(formatMoney(0.64, 'USD')).toBe('$0.64')
    expect(
      formatMetricValue({ id: 'key-remaining', label: '本 Key 剩余积分', semantic: 'value', value: 1200 }),
    ).toBe('1,200')
  })

  it('renders the account credits as the balance hero in both densities', () => {
    expect(account.kind).toBe('balance')
    expect(account.balance).toMatchObject({ amount: 3800, currency: '积分' })
    expect(account.metrics.map((metric) => metric.id)).toEqual(['balance', 'key-remaining'])
    expect(accountSubtitle(account)).toBe('Grsai · 积分')

    for (const density of ['full', 'compact'] as const) {
      const markup = render(density)
      expect(markup).toContain('balance-block')
      expect(markup).toContain('3.8k')
      expect(markup).toContain('Grsai · 积分')
      expect(markup).toContain('3,800 积分')
      expect(markup).not.toContain('积分 3,800')
      expect(markup).not.toContain('3,800.00')
      expect(markup).not.toContain('¥')
      expect(markup).not.toContain('$')
      expect(markup).not.toContain('剩余积分')
      expect(markup).not.toContain('本 Key 剩余积分')
      expect(markup).not.toContain('预计可用')
    }
  })
})
