import { afterEach, describe, expect, it, vi } from 'vitest'
import { mockSummary } from '../../api/mock'
import type { AccountSummary, UsageMetric } from '../../api/types'
import {
  authFailureReason,
  effectiveHealthStatus,
  filterActiveAccounts,
  filterDisabledAccounts,
  formatMeterPercent,
  isAttentionAccount,
  isDisabledAccount,
  isStaleAccount,
  ledgerBalanceView,
  ledgerCounts,
  ledgerOtherItems,
  ledgerUsage,
  ledgerUsageSummary,
  matchesLedgerSearch,
  maxPercent,
  sortAccounts,
  staleNotice,
} from './ledgerModel'

function account(overrides: Partial<AccountSummary> = {}): AccountSummary {
  return {
    id: 'acc-1',
    name: 'Test Account',
    providerId: 'glm',
    kind: 'progress',
    healthStatus: 'normal',
    metrics: [],
    ...overrides,
  }
}

function metric(overrides: Partial<UsageMetric> = {}): UsageMetric {
  return {
    id: 'm',
    label: '指标',
    semantic: 'value',
    ...overrides,
  }
}

afterEach(() => {
  vi.useRealTimers()
})

describe('ledgerModel status helpers', () => {
  it('treats enabled=false and healthStatus=disabled as disabled and hides stale flags', () => {
    expect(isDisabledAccount(account({ enabled: false }))).toBe(true)
    expect(isDisabledAccount(account({ healthStatus: 'disabled' }))).toBe(true)
    expect(isDisabledAccount(account({ healthStatus: 'normal' }))).toBe(false)

    const staleFlagged = account({ healthStatus: 'normal', stale: true })
    expect(isStaleAccount(staleFlagged)).toBe(true)
    expect(effectiveHealthStatus(staleFlagged)).toBe('stale')
    expect(isAttentionAccount(staleFlagged)).toBe(true)

    const disabledStale = account({ enabled: false, stale: true })
    expect(isStaleAccount(disabledStale)).toBe(false)
    expect(effectiveHealthStatus(disabledStale)).toBe('disabled')
  })

  it('keeps explicit warning/critical/auth_failed states and normalises unknown states', () => {
    expect(effectiveHealthStatus(account({ healthStatus: 'warning' }))).toBe('warning')
    expect(effectiveHealthStatus(account({ healthStatus: 'critical' }))).toBe('critical')
    expect(effectiveHealthStatus(account({ healthStatus: 'auth_failed' }))).toBe(
      'auth_failed',
    )
    expect(isAttentionAccount(account({ healthStatus: 'critical' }))).toBe(true)
    expect(isAttentionAccount(account({ healthStatus: 'normal' }))).toBe(false)
  })

  it('builds inline auth_failed reasons from lastError, pauseReason or fallback copy', () => {
    expect(authFailureReason(account({ healthStatus: 'normal' }))).toBeNull()
    expect(
      authFailureReason(
        account({
          healthStatus: 'auth_failed',
          lastError: '401 认证失败，已自动熔断并暂停采集',
          pauseReason: '401 认证失效',
        }),
      ),
    ).toBe('401 认证失败，已自动熔断并暂停采集')
    expect(
      authFailureReason(
        account({ healthStatus: 'auth_failed', lastError: '  ', pauseReason: '401 认证失效' }),
      ),
    ).toBe('401 认证失效')
    expect(
      authFailureReason(account({ healthStatus: 'auth_failed', autoPaused: true })),
    ).toBe('401 认证失败，已自动熔断并暂停采集')
    expect(authFailureReason(account({ healthStatus: 'auth_failed' }))).toBe(
      '401 认证失败，请重新授权或更新密钥',
    )
  })

  it('builds a stale note with the elapsed sync age', () => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date(2026, 11, 26, 12, 0, 0))
    const stale = account({
      healthStatus: 'stale',
      fetchedAt: new Date(2026, 11, 26, 10, 0, 0).toISOString(),
    })
    expect(staleNotice(stale)).toBe(
      '数据已陈旧：最近 2 小时同步未成功，以下为最后已知值',
    )
    expect(staleNotice(account({ healthStatus: 'normal' }))).toBeNull()
    expect(
      staleNotice(account({ healthStatus: 'stale', fetchedAt: null })),
    ).toBe('数据已陈旧：以下为最后已知值')
  })
})

describe('ledgerModel search, filters and counts', () => {
  const accounts = mockSummary().accounts

  it('searches name, subtitle, provider, provider id and balance currency', () => {
    expect(accounts).toHaveLength(14)
    expect(accounts.filter((a) => matchesLedgerSearch(a, '')).length).toBe(14)
    expect(accounts.filter((a) => matchesLedgerSearch(a, 'deepseek')).map((a) => a.name)).toEqual([
      'DeepSeek 生产号',
    ])
    expect(accounts.filter((a) => matchesLedgerSearch(a, '积分')).map((a) => a.name)).toEqual([
      'Grsai 主力',
    ])
    expect(accounts.filter((a) => matchesLedgerSearch(a, 'newapi')).map((a) => a.name)).toEqual([
      'NAS NewAPI',
    ])
    expect(accounts.filter((a) => matchesLedgerSearch(a, 'CNY')).map((a) => a.name)).toEqual([
      'DeepSeek 生产号',
      '阶跃星辰 API',
      'MiniMax Admin',
    ])
    expect(accounts.filter((a) => matchesLedgerSearch(a, 'USD')).map((a) => a.name)).toEqual([
      'OpenDesign 主力',
    ])
    expect(accounts.filter((a) => matchesLedgerSearch(a, 'mimo')).map((a) => a.name)).toEqual([
      'MiMo Token Plan',
    ])
    expect(accounts.filter((a) => matchesLedgerSearch(a, '不存在')).length).toBe(0)
  })

  it('counts active, attention, auth, stale and disabled accounts, excluding disabled from alerts', () => {
    expect(ledgerCounts(accounts)).toEqual({
      all: 14,
      attention: 2,
      auth_failed: 0,
      stale: 0,
      disabled: 0,
    })

    const mixed = [
      account({ id: 'normal', healthStatus: 'normal' }),
      account({ id: 'warning', healthStatus: 'warning' }),
      account({ id: 'critical', healthStatus: 'critical' }),
      account({ id: 'auth', healthStatus: 'auth_failed' }),
      account({ id: 'stale', healthStatus: 'stale' }),
      account({ id: 'stale-flag', healthStatus: 'normal', stale: true }),
      account({ id: 'disabled', enabled: false, healthStatus: 'disabled' }),
      account({ id: 'disabled-status', healthStatus: 'disabled' }),
    ]
    expect(ledgerCounts(mixed)).toEqual({
      all: 6,
      attention: 5,
      auth_failed: 1,
      stale: 2,
      disabled: 2,
    })
    expect(
      filterActiveAccounts(mixed, {
        query: '',
        statusFilter: 'all',
        providerFilter: 'all',
      }).map((a) => a.id),
    ).toEqual(['normal', 'warning', 'critical', 'auth', 'stale', 'stale-flag'])
    expect(
      filterActiveAccounts(mixed, {
        query: '',
        statusFilter: 'attention',
        providerFilter: 'all',
      }).map((a) => a.id),
    ).toEqual(['warning', 'critical', 'auth', 'stale', 'stale-flag'])
    expect(
      filterActiveAccounts(mixed, {
        query: '',
        statusFilter: 'auth_failed',
        providerFilter: 'all',
      }).map((a) => a.id),
    ).toEqual(['auth'])
    expect(
      filterActiveAccounts(mixed, {
        query: '',
        statusFilter: 'stale',
        providerFilter: 'all',
      }).map((a) => a.id),
    ).toEqual(['stale', 'stale-flag'])
    expect(
      filterActiveAccounts(mixed, {
        query: '',
        statusFilter: 'disabled',
        providerFilter: 'all',
      }),
    ).toEqual([])
    expect(
      filterDisabledAccounts(mixed, { query: '', providerFilter: 'all' }).map((a) => a.id),
    ).toEqual(['disabled', 'disabled-status'])
  })

  it('filters by provider and search together', () => {
    expect(
      filterActiveAccounts(accounts, {
        query: 'MiniMax',
        statusFilter: 'all',
        providerFilter: 'minimax',
      }).map((a) => a.name),
    ).toEqual(['MiniMax M Plan', 'MiniMax Admin'])
    expect(
      filterActiveAccounts(accounts, {
        query: '',
        statusFilter: 'all',
        providerFilter: 'grsai',
      }).map((a) => a.name),
    ).toEqual(['Grsai 主力'])
  })
})

describe('ledgerModel sorting', () => {
  const accounts = mockSummary().accounts

  it('default keeps the input order', () => {
    expect(sortAccounts(accounts, 'default').map((a) => a.id)).toEqual(
      accounts.map((a) => a.id),
    )
  })

  it('usage sorts by the highest percent window, balance-only accounts last', () => {
    const sorted = sortAccounts(accounts, 'usage')
    expect(sorted.slice(0, 3).map((a) => a.name)).toEqual([
      'OpenCode Go Plus',
      '方舟 Coding Plan',
      'CommandCode 备用',
    ])
    expect(sorted[sorted.length - 1].name).toBe('Grsai 主力')
    expect(maxPercent(accounts.find((a) => a.name === 'DeepSeek 生产号')!)).toBe(-1)
    expect(maxPercent(accounts.find((a) => a.name === 'OpenCode Go Plus')!)).toBe(96)
  })

  it('name sorts with zh-Hans-CN localeCompare', () => {
    const custom = [
      account({ id: 'b', name: 'Beta' }),
      account({ id: 'a', name: 'Alpha' }),
      account({ id: 'c', name: 'Gamma' }),
    ]
    expect(sortAccounts(custom, 'name').map((a) => a.name)).toEqual([
      'Alpha',
      'Beta',
      'Gamma',
    ])
  })

  it('sync sorts newest fetchedAt first and pushes missing timestamps last', () => {
    const custom = [
      account({ id: 'old', name: 'Old', fetchedAt: '2026-12-26T08:00:00Z' }),
      account({ id: 'none', name: 'None', fetchedAt: null }),
      account({ id: 'new', name: 'New', fetchedAt: '2026-12-26T10:00:00Z' }),
    ]
    expect(sortAccounts(custom, 'sync').map((a) => a.id)).toEqual(['new', 'old', 'none'])

    const mockSorted = sortAccounts(accounts, 'sync')
    expect(mockSorted[0].name).toBe('Grsai 主力')
    expect(mockSorted[mockSorted.length - 1].name).toBe('MiMo Token Plan')
  })
})

describe('ledgerModel usage & secondary metrics', () => {
  const accounts = mockSummary().accounts
  const byName = (name: string) => {
    const found = accounts.find((entry) => entry.name === name)
    if (!found) throw new Error(`missing mock account ${name}`)
    return found
  }

  it('renders every percent window for GLM (including MCP) and lists statusText as a secondary row', () => {
    const account = byName('GLM Coding 主号')
    const usage = ledgerUsage(account)
    expect(usage.mode).toBe('windows')
    expect(usage.meters.map((m) => m.label)).toEqual(['5 小时', '周额度', 'MCP 调用量'])
    const other = ledgerOtherItems(account, usage)
    expect(other).toEqual([
      {
        id: 'status-text',
        label: '状态说明',
        value: '调用 1,248',
        title: '调用 1,248',
        exactLabel: '调用 1,248',
      },
    ])
  })

  it('caps windows at three meters and moves extra percent metrics into other metrics', () => {
    const account = accountFixture({
      metrics: [10, 20, 30, 40].map((percent, index) =>
        metric({
          id: `w${index}`,
          label: `窗口 ${index + 1}`,
          semantic: 'usedQuota',
          percent,
        }),
      ),
    })
    const usage = ledgerUsage(account)
    expect(usage.meters).toHaveLength(3)
    expect(ledgerOtherItems(account, usage)).toEqual([
      {
        id: 'w3',
        label: '窗口 4',
        value: '40%',
        title: '窗口 4 40%',
      },
    ])
  })

  it('formats balance accounts with composition, remaining days and status text', () => {
    const deepseek = byName('DeepSeek 生产号')
    const usage = ledgerUsage(deepseek)
    expect(usage.mode).toBe('balance')
    expect(usage.balance).toMatchObject({
      amount: '¥36.80',
      composition: '充值 ¥30.00 · 赠金 ¥6.80',
      days: 14,
    })
    expect(usage.balance?.compact).toBeUndefined()
    expect(ledgerOtherItems(deepseek, usage).map((item) => `${item.label}:${item.value}`)).toEqual([
      '状态说明:日均 ¥2.62',
    ])

    const grsai = byName('Grsai 主力')
    const grsaiUsage = ledgerUsage(grsai)
    expect(grsaiUsage.mode).toBe('balance')
    expect(grsaiUsage.balance?.amount).toBe('3,800 积分')
    expect(grsaiUsage.balance?.exact).toBe('3,800 积分')
    expect(grsaiUsage.balance?.compact).toBe('≈ 3.8k')
    expect(grsaiUsage.balance?.composition).toBeNull()
    expect(ledgerOtherItems(grsai, grsaiUsage).map((item) => `${item.label}:${item.value}`)).toEqual([
      '本 Key 剩余积分:1,200',
    ])
  })

  it('formats valueGrid primary meter with detail and secondary values + statusText', () => {
    const newapi = byName('NAS NewAPI')
    const usage = ledgerUsage(newapi)
    expect(usage.mode).toBe('valueGrid')
    expect(usage.meters).toHaveLength(1)
    expect(usage.meters[0].label).toBe('已用')
    expect(usage.meters[0].detail).toBe('$144.2 / $200')
    expect(usage.meters[0].resetAt).toBeUndefined()
    expect(ledgerOtherItems(newapi, usage).map((item) => `${item.label}:${item.value}`)).toEqual([
      '今日 Token:1,842,910',
      'RPM / TPM:18 / 42.5K',
      '状态说明:请求 6,412',
    ])
  })

  it('formats the OpenDesign window+balance mixed card with meters and a mini balance', () => {
    const opendesign = byName('OpenDesign 主力')
    const usage = ledgerUsage(opendesign)
    expect(usage.mode).toBe('mixed')
    expect(usage.meters.map((m) => m.label)).toEqual(['5 小时用量', '每周用量'])
    expect(usage.mixedBalance).toMatchObject({
      label: '可用余额',
      amount: '$0.64',
      exact: '$0.64',
    })
    expect(ledgerOtherItems(opendesign, usage)).toEqual([])
  })

  it('falls back to a primary value block for non-percent kinds', () => {
    const account = accountFixture({
      kind: 'valueGrid',
      metrics: [metric({ id: 'v', label: '累计 Token', semantic: 'value', value: 1234567 })],
    })
    const usage = ledgerUsage(account)
    expect(usage.mode).toBe('value')
    expect(usage.primaryValue).toEqual({
      label: '累计 Token',
      display: '1,234,567',
      exact: '1,234,567',
      detail: null,
    })
    expect(ledgerOtherItems(account, usage)).toEqual([])
  })

  it('adds a compact hint for unknown-currency value/valueGrid primary values', () => {
    const account = accountFixture({
      kind: 'valueGrid',
      metrics: [
        metric({
          id: 'credit',
          label: '剩余积分',
          semantic: 'value',
          value: 3800,
          currency: '积分',
        }),
      ],
    })
    const usage = ledgerUsage(account)
    expect(usage.mode).toBe('value')
    expect(usage.primaryValue).toEqual({
      label: '剩余积分',
      display: '3,800 积分',
      exact: '3,800 积分',
      compact: '≈ 3.8k',
      detail: null,
    })
    expect(ledgerUsageSummary(usage)).toBe('剩余积分 3,800 积分')

    const known = accountFixture({
      kind: 'valueGrid',
      metrics: [
        metric({ id: 'usd', label: '累计消费', semantic: 'value', value: 12, currency: 'USD' }),
      ],
    })
    const knownUsage = ledgerUsage(known)
    expect(knownUsage.primaryValue?.compact).toBeUndefined()
    expect(knownUsage.primaryValue?.display).toBe('$12.00')
  })

  it('summarizes usage cells for screen readers across windows, balance and value rows', () => {
    expect(ledgerUsageSummary(ledgerUsage(byName('GLM Coding 主号')))).toBe(
      '5 小时 32%，周额度 61%，MCP 调用量 24%',
    )
    expect(ledgerUsageSummary(ledgerUsage(byName('DeepSeek 生产号')))).toBe(
      '¥36.80，预计可用 14 天',
    )
    expect(ledgerUsageSummary(ledgerUsage(byName('OpenDesign 主力')))).toBe(
      '5 小时用量 10%，每周用量 5.5%，可用余额 $0.64',
    )
    expect(ledgerUsageSummary(ledgerUsage(byName('NAS NewAPI')))).toBe('已用 28%')
  })

  it('formats unknown-currency secondary metrics with their exact unit visible', () => {
    const account = accountFixture({
      kind: 'balance',
      balance: { amount: 3800, currency: '积分' },
      metrics: [
        metric({
          id: 'key',
          label: '本 Key 剩余积分',
          semantic: 'value',
          value: 3800,
          currency: '积分',
        }),
      ],
    })
    const usage = ledgerUsage(account)
    expect(ledgerOtherItems(account, usage)).toEqual([
      {
        id: 'key',
        label: '本 Key 剩余积分',
        value: '3,800 积分',
        title: '3,800 积分',
        exactLabel: '3,800 积分',
      },
    ])
  })

  it('formats balance views for known and unknown currencies', () => {
    expect(ledgerBalanceView({ amount: 36.8, currency: 'CNY' })).toEqual({
      amount: '¥36.80',
      exact: '¥36.80',
      composition: null,
      days: null,
    })
    expect(ledgerBalanceView({ amount: 3800, currency: '积分' })).toEqual({
      amount: '3,800 积分',
      exact: '3,800 积分',
      compact: '≈ 3.8k',
      composition: null,
      days: null,
    })
    expect(ledgerBalanceView({ amount: 500, currency: '积分' }).compact).toBeUndefined()
    expect(ledgerBalanceView({ amount: 3800, currency: '积分' }).amount).not.toBe('3.8k')
    expect(formatMeterPercent(5.5)).toBe('5.5%')
  })
})

function accountFixture(overrides: Partial<AccountSummary>): AccountSummary {
  return account(overrides)
}
