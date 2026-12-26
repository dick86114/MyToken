// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { mockSummary } from '../../api/mock'
import type { AccountSummary } from '../../api/types'
import { ThemeProvider } from '../../theme/ThemeProvider'
import {
  AccountLedger,
  LedgerSkeleton,
  type AccountLedgerProps,
} from './AccountLedger'

const PROVIDER_IDS = [
  'glm',
  'deepseek',
  'volcengine',
  'newAPI',
  'routin',
  'xiaomi',
  'opencode',
  'commandCode',
  'stepfun',
  'minimax',
  'opendesign',
  'grsai',
]

const NOW = new Date(2026, 11, 26, 12, 0, 0).getTime()

let container: HTMLDivElement
let root: Root
let baseAccounts: AccountSummary[]

function setInput(input: HTMLInputElement, value: string) {
  const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value')?.set
  setter?.call(input, value)
  input.dispatchEvent(new Event('input', { bubbles: true }))
}

function setSelect(select: HTMLSelectElement, value: string) {
  select.value = value
  select.dispatchEvent(new Event('change', { bubbles: true }))
}

function renderLedger(overrides: Partial<AccountLedgerProps> = {}): AccountLedgerProps {
  const props: AccountLedgerProps = {
    accounts: baseAccounts,
    providerIds: PROVIDER_IDS,
    providerFilter: 'all',
    onProviderFilter: vi.fn(),
    selectedId: null,
    onSelect: vi.fn(),
    ...overrides,
  }
  act(() => {
    root.render(
      <ThemeProvider>
        <AccountLedger {...props} />
      </ThemeProvider>,
    )
  })
  return props
}

function rowElements(kind: 'active' | 'disabled' = 'active'): HTMLElement[] {
  return Array.from(
    container.querySelectorAll<HTMLElement>(`[data-ledger-row="${kind}"]`),
  )
}

function rowFor(name: string, kind: 'active' | 'disabled' = 'active'): HTMLElement {
  const row = rowElements(kind).find(
    (element) => element.querySelector('.ledger-name')?.textContent === name,
  )
  expect(row, `row ${name}`).toBeTruthy()
  return row as HTMLElement
}

function rowMain(row: HTMLElement): HTMLElement {
  const main = row.querySelector<HTMLElement>(':scope > .ledger-row-main')
  expect(main, 'row main body').not.toBeNull()
  return main as HTMLElement
}

function rowsByName(kind: 'active' | 'disabled' = 'active'): string[] {
  return rowElements(kind).map((row) => row.querySelector('.ledger-name')?.textContent ?? '')
}

function statusChip(label: string): HTMLButtonElement {
  const chip = Array.from(
    container.querySelectorAll<HTMLButtonElement>('.ledger-chips-group button'),
  ).find((button) => button.querySelector('span')?.textContent === label)
  expect(chip, `status chip ${label}`).toBeTruthy()
  return chip as HTMLButtonElement
}

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  window.localStorage.clear()
  baseAccounts = mockSummary().accounts
  container = document.createElement('div')
  document.body.appendChild(container)
  root = createRoot(container)
})

afterEach(() => {
  act(() => root.unmount())
  container.remove()
  vi.restoreAllMocks()
})

describe('AccountLedger direction A provider coverage', () => {
  it('renders all 14 accounts from the 12 providers as ledger rows with real logos', () => {
    renderLedger()
    expect(rowElements()).toHaveLength(14)
    const logos = new Set(
      Array.from(container.querySelectorAll('[data-provider-logo]')).map((element) =>
        element.getAttribute('data-provider-logo'),
      ),
    )
    expect(logos.size).toBe(12)
    expect(container.querySelectorAll('.ledger-head').length).toBe(1)
    expect(container.querySelector('.ledger-head')?.textContent).toContain('用量（窗口 / 余额）')
    expect(container.querySelector('.ledger-head')?.textContent).toContain('其他指标')

    const providerChips = container.querySelectorAll('.ledger-provider-row button')
    expect(providerChips).toHaveLength(13)
    expect(providerChips[0].textContent).toBe('全部')
  })

  it('renders percent windows (up to three), valueGrid, balance, mixed and unknown-credit rows', () => {
    renderLedger()

    // GLM: three windows including MCP + statusText as an extra metric.
    const glm = rowFor('GLM Coding 主号')
    expect(glm.querySelectorAll('.usage-meter')).toHaveLength(3)
    expect(glm.textContent).toContain('5 小时')
    expect(glm.textContent).toContain('周额度')
    expect(glm.textContent).toContain('MCP 调用量')
    expect(glm.textContent).toContain('32%')
    expect(glm.textContent).toContain('61%')
    expect(glm.textContent).toContain('调用 1,248')
    expect(glm.querySelector('.status-pill')?.textContent).toBe('正常')

    // DeepSeek: balance with composition and remaining days.
    const deepseek = rowFor('DeepSeek 生产号')
    expect(deepseek.getAttribute('data-usage-kind')).toBe('balance')
    expect(deepseek.textContent).toContain('¥36.80')
    expect(deepseek.textContent).toContain('充值 ¥30.00 · 赠金 ¥6.80')
    expect(deepseek.textContent).toContain('预计可用 14 天')
    expect(deepseek.textContent).toContain('日均 ¥2.62')

    // NewAPI: valueGrid primary meter detail, reset fallback and secondary rows.
    const newapi = rowFor('NAS NewAPI')
    expect(newapi.getAttribute('data-usage-kind')).toBe('valueGrid')
    expect(newapi.querySelectorAll('.usage-meter')).toHaveLength(1)
    expect(newapi.textContent).toContain('已用')
    expect(newapi.textContent).toContain('28%')
    expect(newapi.textContent).toContain('$144.2 / $200')
    expect(newapi.textContent).toContain('无重置周期')
    expect(newapi.textContent).toContain('今日 Token')
    expect(newapi.textContent).toContain('1,842,910')
    expect(newapi.textContent).toContain('RPM / TPM')
    expect(newapi.textContent).toContain('18 / 42.5K')
    expect(newapi.querySelector('.ledger-num-more')?.textContent).toBe('+1 项')

    // Volcengine: warning via percent threshold + pill tone; three windows.
    const volcengine = rowFor('方舟 Coding Plan')
    expect(volcengine.querySelector('.usage-meter[data-tone="warning"]')).not.toBeNull()
    expect(volcengine.textContent).toContain('86%')
    expect(volcengine.querySelector('.status-pill')?.textContent).toBe('预警')
    expect(volcengine.querySelector('.status-pill')?.getAttribute('data-tone')).toBe('warn')
    expect(volcengine.textContent).toContain('已触 80%')

    // OpenCode: critical threshold + pill.
    const opencode = rowFor('OpenCode Go Plus')
    expect(opencode.querySelector('.usage-meter[data-tone="critical"]')).not.toBeNull()
    expect(opencode.querySelector('.usage-meter[data-tone="warning"]')).not.toBeNull()
    expect(opencode.querySelector('.status-pill')?.textContent).toBe('超限')
    expect(opencode.querySelector('.status-pill')?.getAttribute('data-tone')).toBe('crit')

    // CommandCode: three windows + two visible values and a "+1 项" overflow.
    const commandCode = rowFor('CommandCode 备用')
    expect(commandCode.querySelectorAll('.usage-meter')).toHaveLength(3)
    expect(commandCode.textContent).toContain('累计请求')
    expect(commandCode.textContent).toContain('12,840')
    expect(commandCode.textContent).toContain('购买剩余')
    expect(commandCode.textContent).toContain('$6.20')
    expect(commandCode.querySelector('.ledger-num-more')?.textContent).toBe('+1 项')

    // MiniMax plan: usage only, empty secondary column placeholder.
    const minimaxPlan = rowFor('MiniMax M Plan')
    expect(minimaxPlan.querySelectorAll('.usage-meter')).toHaveLength(2)
    expect(minimaxPlan.textContent).toContain('5 小时用量')
    expect(minimaxPlan.textContent).toContain('每周用量')
    expect(minimaxPlan.querySelector('.ledger-mini-dash')?.textContent).toBe('—')

    // Stepfun API: balance with stale/health independent; stepfun logo present.
    const stepfunApi = rowFor('阶跃星辰 API')
    expect(stepfunApi.querySelector('[data-provider-logo="stepfun"]')).not.toBeNull()
    expect(stepfunApi.textContent).toContain('¥128.40')
    expect(stepfunApi.textContent).toContain('预计可用 21 天')

    // Stepfun plan: two plan windows.
    const stepfunPlan = rowFor('阶跃星辰 Step Plan')
    expect(stepfunPlan.querySelectorAll('.usage-meter')).toHaveLength(2)
    expect(stepfunPlan.textContent).toContain('本月额度')
    expect(stepfunPlan.textContent).toContain('加油包额度')
    expect(stepfunPlan.textContent).toContain('剩 983,000,000 Credit')

    // MiniMax Admin: balance row.
    const minimaxAdmin = rowFor('MiniMax Admin')
    expect(minimaxAdmin.textContent).toContain('¥86.50')
    expect(minimaxAdmin.textContent).toContain('现金 ¥70.00 · 代金券 ¥16.50')
    expect(minimaxAdmin.textContent).toContain('预计可用 12 天')

    // OpenDesign: windows + mini balance in one card (mixed).
    const opendesign = rowFor('OpenDesign 主力')
    expect(opendesign.getAttribute('data-usage-kind')).toBe('mixed')
    expect(opendesign.querySelector('.ledger-mixed')).not.toBeNull()
    expect(opendesign.querySelectorAll('.usage-meter')).toHaveLength(2)
    expect(opendesign.textContent).toContain('5 小时用量')
    expect(opendesign.textContent).toContain('每周用量')
    expect(opendesign.textContent).toContain('可用余额')
    expect(opendesign.textContent).toContain('$0.64')

    // Grsai: unknown credit unit shows the exact value + unit and compact hint.
    const grsai = rowFor('Grsai 主力')
    expect(grsai.textContent).toContain('3,800 积分')
    expect(grsai.textContent).toContain('≈ 3.8k')
    expect(grsai.textContent).toContain('本 Key 剩余积分')
    expect(grsai.textContent).toContain('1,200')
    expect(grsai.querySelector('.ledger-bal-amt')?.getAttribute('title')).toBe('3,800 积分')
  })

  it('shows 无重置周期 for a percent metric without reset metadata', () => {
    renderLedger({
      accounts: [
        {
          id: 'no-reset',
          name: '无重置账户',
          providerId: 'routin',
          kind: 'progress',
          healthStatus: 'normal',
          metrics: [
            { id: 'five', label: '5 小时', semantic: 'usedQuota', percent: 18 },
          ],
        },
      ],
    })
    const row = rowFor('无重置账户')
    expect(row.textContent).toContain('无重置周期')
    expect(row.querySelector('.usage-meter')?.getAttribute('data-tone')).toBe('normal')
  })
})

describe('AccountLedger state overrides, status filter and disabled fold', () => {
  function stateAccounts(): AccountSummary[] {
    return baseAccounts.map((account) => {
      if (account.providerId === 'opencode') {
        return {
          ...account,
          healthStatus: 'auth_failed',
          autoPaused: true,
          pauseReason: '401 认证失效',
          lastError: '401 认证失败，已自动熔断并暂停采集',
        }
      }
      if (account.name === '阶跃星辰 API') {
        return {
          ...account,
          healthStatus: 'stale',
          fetchedAt: new Date(NOW - 2 * 3600 * 1000).toISOString(),
        }
      }
      if (account.name === 'MiMo Token Plan') {
        return { ...account, enabled: false, healthStatus: 'disabled' }
      }
      if (account.providerId === 'grsai') {
        return { ...account, enabled: false, healthStatus: 'disabled' }
      }
      return account
    })
  }

  it('shows auth_failed/stale inline reasons and counts disabled separately from alerts', () => {
    renderLedger({ accounts: stateAccounts(), now: NOW })

    const opencode = rowFor('OpenCode Go Plus')
    expect(opencode.querySelector('.status-pill')?.textContent).toBe('认证失效')
    expect(opencode.querySelector('.status-pill')?.getAttribute('data-tone')).toBe('crit')
    expect(opencode.querySelector('.ledger-reason-error')?.textContent).toContain(
      '401 认证失败，已自动熔断并暂停采集',
    )

    const stepfun = rowFor('阶跃星辰 API')
    expect(stepfun.querySelector('.status-pill')?.textContent).toBe('已陈旧')
    expect(stepfun.querySelector('.status-pill')?.getAttribute('data-tone')).toBe('warn')
    expect(stepfun.querySelector('.ledger-reason-warn')?.textContent).toContain(
      '数据已陈旧：最近 2 小时同步未成功，以下为最后已知值',
    )
    const sync = stepfun.querySelector('.ledger-sync')
    expect(sync?.className).toContain('is-stale')
    expect(sync?.textContent).toContain('陈旧')

    expect(statusChip('全部').textContent).toBe('全部12')
    expect(statusChip('需关注').textContent).toBe('需关注3')
    expect(statusChip('认证失效').textContent).toBe('认证失效1')
    expect(statusChip('已陈旧').textContent).toBe('已陈旧1')
    expect(statusChip('已停用').textContent).toBe('已停用2')
    expect(rowElements('active')).toHaveLength(12)
    expect(rowElements('disabled')).toHaveLength(0)
  })

  it('filters active rows by status chip and forces disabled rows open for 已停用', () => {
    renderLedger({ accounts: stateAccounts(), now: NOW })

    act(() => statusChip('认证失效').click())
    expect(rowsByName('active')).toEqual(['OpenCode Go Plus'])
    expect(statusChip('认证失效').getAttribute('aria-pressed')).toBe('true')

    act(() => statusChip('已陈旧').click())
    expect(rowsByName('active')).toEqual(['阶跃星辰 API'])

    act(() => statusChip('需关注').click())
    expect(rowsByName('active').sort()).toEqual(
      ['OpenCode Go Plus', '方舟 Coding Plan', '阶跃星辰 API'].sort(),
    )

    act(() => statusChip('已停用').click())
    expect(rowElements('active')).toHaveLength(0)
    expect(rowsByName('disabled').sort()).toEqual(['Grsai 主力', 'MiMo Token Plan'].sort())
    expect(container.querySelector('.ledger-empty')).toBeNull()

    act(() => statusChip('全部').click())
    expect(rowElements('active')).toHaveLength(12)
  })

  it('collapses the disabled fold again when leaving the 已停用 chip', () => {
    renderLedger({ accounts: stateAccounts(), now: NOW })
    act(() => statusChip('已停用').click())
    expect(rowElements('disabled')).toHaveLength(2)
    expect(
      container.querySelector('.ledger-disabled-head')?.getAttribute('aria-expanded'),
    ).toBe('true')

    act(() => statusChip('全部').click())
    expect(rowElements('disabled')).toHaveLength(0)
    expect(
      container.querySelector('.ledger-disabled-head')?.getAttribute('aria-expanded'),
    ).toBe('false')
  })

  it('uses disabled-specific empty copy when no disabled credentials match', () => {
    renderLedger()
    act(() => statusChip('已停用').click())
    expect(rowElements()).toHaveLength(0)
    const empty = container.querySelector('.ledger-empty')
    expect(empty?.textContent).toContain('当前筛选下暂无已停用凭证')
    expect(empty?.textContent).not.toContain('暂无启用凭证')
  })

  it('folds disabled credentials at the bottom and expands simplified rows without alert participation', () => {
    renderLedger({ accounts: stateAccounts(), now: NOW })

    const head = container.querySelector('.ledger-disabled-head') as HTMLButtonElement | null
    expect(head).not.toBeNull()
    expect(head?.textContent).toContain('已停用凭证（2）')
    expect(head?.getAttribute('aria-expanded')).toBe('false')
    expect(rowElements('disabled')).toHaveLength(0)

    act(() => head?.click())
    expect(head?.getAttribute('aria-expanded')).toBe('true')
    expect(rowElements('disabled')).toHaveLength(2)

    const disabledRow = rowFor('MiMo Token Plan', 'disabled')
    expect(disabledRow.querySelector('.status-pill')?.textContent).toBe('已停用')
    expect(disabledRow.querySelector('.status-pill')?.getAttribute('data-tone')).toBe('grey')
    expect(disabledRow.textContent).toContain('已停用 · 保留配置，不参与采集与告警')
    expect(disabledRow.textContent).not.toContain('54%')
    expect(disabledRow.getAttribute('role')).toBeNull()
    expect(rowMain(disabledRow).getAttribute('aria-label')).toBe('MiMo Token Plan，已停用')
    expect(disabledRow.querySelectorAll('button')).toHaveLength(0)

    const grsaiDisabled = rowFor('Grsai 主力', 'disabled')
    expect(grsaiDisabled.textContent).not.toContain('3,800 积分')

    act(() => head?.click())
    expect(rowElements('disabled')).toHaveLength(0)
  })
})

describe('AccountLedger search, sort, provider filter and empty state', () => {
  it('searches by name, subtitle, provider and currency; clear filters restores the full list', () => {
    const { onProviderFilter } = renderLedger()
    const input = container.querySelector(
      'input[aria-label="搜索凭证"]',
    ) as HTMLInputElement

    act(() => setInput(input, 'deepseek'))
    expect(rowsByName()).toEqual(['DeepSeek 生产号'])

    act(() => setInput(input, '积分'))
    expect(rowsByName()).toEqual(['Grsai 主力'])

    act(() => setInput(input, 'CNY'))
    expect(rowsByName().sort()).toEqual(
      ['DeepSeek 生产号', '阶跃星辰 API', 'MiniMax Admin'].sort(),
    )

    act(() => setInput(input, '不存在的凭证'))
    expect(rowElements()).toHaveLength(0)
    const empty = container.querySelector('.ledger-empty')
    expect(empty?.textContent).toContain('当前筛选下暂无启用凭证')
    const clear = empty?.querySelector('.ledger-clear') as HTMLButtonElement | null
    expect(clear).not.toBeNull()
    act(() => clear?.click())
    expect(rowsByName()).toHaveLength(14)
    expect(input.value).toBe('')
    expect(statusChip('全部').getAttribute('aria-pressed')).toBe('true')
    expect(onProviderFilter).toHaveBeenCalledWith('all')
  })

  it('sorts by usage, name and most recent sync', () => {
    renderLedger()
    const select = container.querySelector('select[aria-label="排序"]') as HTMLSelectElement
    expect(select.value).toBe('default')

    act(() => setSelect(select, 'usage'))
    expect(rowsByName()[0]).toBe('OpenCode Go Plus')
    expect(rowsByName()[1]).toBe('方舟 Coding Plan')
    expect(rowsByName()[2]).toBe('CommandCode 备用')
    expect(rowsByName()[rowsByName().length - 1]).toBe('Grsai 主力')

    act(() => setSelect(select, 'name'))
    const localeSorted = baseAccounts
      .map((account) => account.name)
      .sort((a, b) => a.localeCompare(b, 'zh-Hans-CN'))
    expect(rowsByName()).toEqual(localeSorted)

    act(() => setSelect(select, 'sync'))
    expect(rowsByName()[0]).toBe('Grsai 主力')
    expect(rowsByName()[rowsByName().length - 1]).toBe('MiMo Token Plan')
  })

  it('moves provider chips into the ledger toolbar and applies the provider filter', () => {
    const { onProviderFilter } = renderLedger({ providerFilter: 'minimax' })
    expect(rowsByName()).toEqual(['MiniMax M Plan', 'MiniMax Admin'])
    const minimaxChip = Array.from(
      container.querySelectorAll<HTMLButtonElement>('.ledger-provider-row button'),
    ).find((button) => button.textContent?.trim() === 'MiniMax')
    expect(minimaxChip?.getAttribute('aria-pressed')).toBe('true')
    act(() => minimaxChip?.click())
    expect(onProviderFilter).toHaveBeenCalledWith('minimax')

    const allChip = container.querySelector(
      '.ledger-provider-row button.is-all',
    ) as HTMLButtonElement
    act(() => allChip.click())
    expect(onProviderFilter).toHaveBeenCalledWith('all')
  })

  it('keeps search results and the disabled fold in sync', () => {
    renderLedger({
      accounts: baseAccounts.map((account) =>
        account.name === 'MiMo Token Plan'
          ? { ...account, enabled: false, healthStatus: 'disabled' }
          : account,
      ),
    })
    const input = container.querySelector(
      'input[aria-label="搜索凭证"]',
    ) as HTMLInputElement
    act(() => setInput(input, 'mimo'))
    expect(rowElements('active')).toHaveLength(0)
    expect(container.querySelector('.ledger-empty')?.textContent).toContain(
      '当前筛选下暂无启用凭证',
    )
    const head = container.querySelector('.ledger-disabled-head') as HTMLButtonElement | null
    expect(head?.textContent).toContain('已停用凭证（1）')
    act(() => head?.click())
    expect(rowsByName('disabled')).toEqual(['MiMo Token Plan'])
  })
})

describe('AccountLedger row selection, keyboard and title tooltips', () => {
  it('selects rows by click, Enter and Space and exposes aria-pressed', () => {
    const onSelect = vi.fn()
    renderLedger({ onSelect, selectedId: 'A1B2C3D4-1111-4000-8000-000000000001' })
    const glm = rowFor('GLM Coding 主号')
    const glmBody = rowMain(glm)
    expect(glm.getAttribute('role')).toBeNull()
    expect(glm.hasAttribute('tabindex')).toBe(false)
    expect(glmBody.getAttribute('role')).toBe('button')
    expect(glmBody.getAttribute('tabindex')).toBe('0')
    expect(glmBody.getAttribute('aria-pressed')).toBe('true')
    expect(glm.className).toContain('is-selected')
    const summary = glmBody.getAttribute('aria-label') ?? ''
    expect(summary).toContain('GLM Coding 主号')
    expect(summary).toContain('正常')
    expect(summary).toContain('32%')
    expect(summary).toContain('61%')
    expect(summary).toContain('最近同步')

    const deepseek = rowFor('DeepSeek 生产号')
    const deepseekBody = rowMain(deepseek)
    expect(deepseekBody.getAttribute('aria-pressed')).toBe('false')
    act(() => deepseekBody.click())
    expect(onSelect).toHaveBeenCalledTimes(1)
    expect(onSelect.mock.calls[0][0].id).toBe('A1B2C3D4-2222-4000-8000-000000000002')

    for (const key of ['Enter', ' ']) {
      act(() => {
        deepseekBody.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true }))
      })
    }
    expect(onSelect).toHaveBeenCalledTimes(3)
    expect(onSelect.mock.calls[2][0].name).toBe('DeepSeek 生产号')
  })

  it('supports Alt+ArrowUp/ArrowDown keyboard reorder only while reorder is enabled', () => {
    const onKeyboardReorder = vi.fn()
    renderLedger({
      drag: {
        enabled: true,
        draggedId: null,
        overId: null,
        overPosition: null,
        onDragStart: vi.fn(),
        onDragOver: vi.fn(),
        onDragLeave: vi.fn(),
        onDrop: vi.fn(),
        onDragEnd: vi.fn(),
      },
      onKeyboardReorder,
    })
    const glm = rowFor('GLM Coding 主号')
    const glmBody = rowMain(glm)
    expect(glm.getAttribute('draggable')).toBe('true')
    expect(glmBody.getAttribute('aria-keyshortcuts')).toBe('Alt+ArrowUp Alt+ArrowDown')
    act(() => {
      glmBody.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowUp', altKey: true, bubbles: true }))
    })
    expect(onKeyboardReorder).toHaveBeenCalledWith(
      'A1B2C3D4-1111-4000-8000-000000000001',
      'up',
    )

    const select = container.querySelector('select[aria-label="排序"]') as HTMLSelectElement
    act(() => setSelect(select, 'usage'))
    const firstRow = rowElements()[0]
    expect(firstRow.hasAttribute('draggable')).toBe(false)
    expect(rowMain(firstRow).getAttribute('aria-keyshortcuts')).toBeNull()
    act(() => {
      rowMain(firstRow).dispatchEvent(
        new KeyboardEvent('keydown', { key: 'ArrowDown', altKey: true, bubbles: true }),
      )
    })
    expect(onKeyboardReorder).toHaveBeenCalledTimes(1)
  })

  it('adds title tooltips for names, subtitles, metric labels and values', () => {
    const longName = '一个特别特别长的凭证名称用于验证截断文本的悬浮提示不会丢失'
    const longSubtitle = '一段同样很长的副标题说明用于验证截断后的完整内容仍可查看'
    renderLedger({
      accounts: [
        {
          id: 'long',
          name: longName,
          providerId: 'newAPI',
          kind: 'valueGrid',
          healthStatus: 'normal',
          subtitle: longSubtitle,
          statusText: '这是一个很长的状态说明文本',
          metrics: [
            { id: 'p', label: '主指标', semantic: 'usedQuota', percent: 42 },
            {
              id: 'v1',
              label: '一个很长很长的次要指标标签',
              semantic: 'value',
              value: '一个很长很长的次要指标值',
            },
            { id: 'v2', label: '第二指标', semantic: 'value', value: 12 },
          ],
        },
      ],
    })
    const row = rowFor(longName)
    expect(row.querySelector('.ledger-name')?.getAttribute('title')).toBe(longName)
    expect(row.querySelector('.ledger-sub')?.getAttribute('title')).toBe(longSubtitle)
    const lines = Array.from(row.querySelectorAll('.ledger-num-line'))
    expect(lines[0].querySelector('span')?.getAttribute('title')).toBe(
      '一个很长很长的次要指标标签',
    )
    expect(lines[0].querySelector('b')?.getAttribute('title')).toBe(
      '一个很长很长的次要指标值',
    )
    expect(row.querySelector('.usage-meter-label')?.getAttribute('title')).toBe('主指标')
    expect(row.querySelector('.usage-meter-value')?.getAttribute('title')).toBe('主指标 42%')
  })
})

describe('AccountLedger MVP reorder controls, compact hints and sync metadata', () => {
  const dragConfig = {
    enabled: true,
    draggedId: null,
    overId: null,
    overPosition: null,
    onDragStart: vi.fn(),
    onDragOver: vi.fn(),
    onDragLeave: vi.fn(),
    onDrop: vi.fn(),
    onDragEnd: vi.fn(),
  }

  it('renders visible up/down move buttons with aria-labels, boundary states and click reorder', () => {
    const onKeyboardReorder = vi.fn()
    const onSelect = vi.fn()
    renderLedger({ reorderEnabled: true, onKeyboardReorder, onSelect })
    const rows = rowElements()
    expect(rows.length).toBeGreaterThan(2)

    const firstButtons = Array.from(
      rows[0].querySelectorAll<HTMLButtonElement>('.ledger-move-btn'),
    )
    expect(firstButtons).toHaveLength(2)
    const [firstUp, firstDown] = firstButtons
    expect(firstUp.tagName).toBe('BUTTON')
    expect(firstUp.getAttribute('type')).toBe('button')
    expect(firstUp.tabIndex).toBe(0)
    expect(firstUp.hasAttribute('tabindex')).toBe(false)
    expect(firstUp.getAttribute('aria-label')).toBe('上移 GLM Coding 主号')
    expect(firstUp.getAttribute('aria-disabled')).toBe('true')
    expect(firstUp.disabled).toBe(false)
    expect(firstUp.getAttribute('title')).toBe('已在最前')
    expect(firstDown.getAttribute('aria-disabled')).toBe('false')
    expect(firstDown.getAttribute('aria-label')).toBe('下移 GLM Coding 主号')
    expect(firstDown.getAttribute('title')).toBe('下移 GLM Coding 主号')

    // aria-disabled boundary controls keep focus but guard activation.
    act(() => firstUp.click())
    expect(onKeyboardReorder).not.toHaveBeenCalled()

    act(() => firstDown.click())
    expect(onKeyboardReorder).toHaveBeenCalledWith(
      'A1B2C3D4-1111-4000-8000-000000000001',
      'down',
    )
    expect(onSelect).not.toHaveBeenCalled()

    // Sibling move-button keys must not select the row body.
    act(() => {
      firstDown.dispatchEvent(
        new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }),
      )
    })
    expect(onSelect).not.toHaveBeenCalled()

    const lastRow = rows[rows.length - 1]
    const lastUp = lastRow.querySelector<HTMLButtonElement>('[data-move="up"]')!
    const lastDown = lastRow.querySelector<HTMLButtonElement>('[data-move="down"]')!
    expect(lastDown.getAttribute('aria-disabled')).toBe('true')
    expect(lastDown.disabled).toBe(false)
    expect(lastDown.getAttribute('title')).toBe('已在最后')
    expect(lastUp.getAttribute('aria-disabled')).toBe('false')
    act(() => lastUp.click())
    expect(onKeyboardReorder).toHaveBeenLastCalledWith(
      lastRow.getAttribute('data-account-id'),
      'up',
    )

    const middle = rows[1]
    expect(
      middle.querySelector<HTMLButtonElement>('[data-move="up"]')?.getAttribute('aria-disabled'),
    ).toBe('false')
    expect(
      middle.querySelector<HTMLButtonElement>('[data-move="down"]')?.getAttribute('aria-disabled'),
    ).toBe('false')
  })

  it('keeps reorder buttons available without pointer drag and disables them under filters/sorts', () => {
    const onKeyboardReorder = vi.fn()
    renderLedger({ reorderEnabled: true, onKeyboardReorder })
    const first = rowElements()[0]
    expect(first.hasAttribute('draggable')).toBe(false)
    expect(
      first.querySelector<HTMLButtonElement>('[data-move="down"]')?.getAttribute(
        'aria-disabled',
      ),
    ).toBe('false')
    expect(rowMain(first).getAttribute('aria-keyshortcuts')).toBe(
      'Alt+ArrowUp Alt+ArrowDown',
    )

    const select = container.querySelector('select[aria-label="排序"]') as HTMLSelectElement
    act(() => setSelect(select, 'usage'))
    const sortedFirst = rowElements()[0]
    expect(sortedFirst.hasAttribute('draggable')).toBe(false)
    expect(rowMain(sortedFirst).getAttribute('aria-keyshortcuts')).toBeNull()
    const disabledDown =
      sortedFirst.querySelector<HTMLButtonElement>('[data-move="down"]')!
    expect(disabledDown.getAttribute('aria-disabled')).toBe('true')
    expect(disabledDown.disabled).toBe(false)
    expect(disabledDown.getAttribute('title')).toBe('默认排序且无筛选时可调整顺序')
    expect(disabledDown.getAttribute('aria-label')).toBe(`下移 ${rowsByName()[0]}`)

    act(() => setSelect(select, 'default'))
    expect(
      rowElements()[0]
        .querySelector<HTMLButtonElement>('[data-move="down"]')
        ?.getAttribute('aria-disabled'),
    ).toBe('false')

    act(() => statusChip('需关注').click())
    for (const row of rowElements()) {
      expect(
        row
          .querySelector<HTMLButtonElement>('[data-move="down"]')
          ?.getAttribute('aria-disabled'),
      ).toBe('true')
    }

    act(() => statusChip('全部').click())
    const input = container.querySelector(
      'input[aria-label="搜索凭证"]',
    ) as HTMLInputElement
    act(() => setInput(input, 'glm'))
    expect(rowElements()).toHaveLength(1)
    expect(
      rowElements()[0]
        .querySelector<HTMLButtonElement>('[data-move="up"]')
        ?.getAttribute('aria-disabled'),
    ).toBe('true')
  })

  it('downgrades drag without disabling buttons when drag is not bound', () => {
    const onKeyboardReorder = vi.fn()
    renderLedger({
      reorderEnabled: true,
      drag: { ...dragConfig, enabled: false },
      onKeyboardReorder,
    })
    const row = rowElements()[0]
    expect(row.hasAttribute('draggable')).toBe(false)
    expect(
      row.querySelector<HTMLButtonElement>('[data-move="down"]')?.getAttribute(
        'aria-disabled',
      ),
    ).toBe('false')
    expect(row.className).not.toContain('is-draggable')
  })

  it('renders unknown-currency primary values with exact unit and compact hint', () => {
    renderLedger({
      reorderEnabled: true,
      accounts: [
        {
          id: 'unknown-primary',
          name: '积分主额度',
          providerId: 'grsai',
          kind: 'valueGrid',
          healthStatus: 'normal',
          metrics: [
            {
              id: 'credit',
              label: '剩余积分',
              semantic: 'value',
              value: 3800,
              currency: '积分',
            },
          ],
        },
      ],
    })
    const row = rowFor('积分主额度')
    expect(row.getAttribute('data-usage-kind')).toBe('value')
    expect(row.querySelector('.ledger-bal-amt')?.textContent).toBe('3,800 积分')
    expect(row.querySelector('.ledger-bal-amt')?.getAttribute('title')).toBe(
      '3,800 积分',
    )
    expect(row.querySelector('.ledger-bal-top .ledger-tiny')?.textContent).toBe(
      '≈ 3.8k',
    )
  })

  it('renders cross-day sync timestamps with full date title and aria-label', () => {
    const account: AccountSummary = {
      ...baseAccounts[0],
      id: 'cross-day',
      name: '跨天同步账户',
      fetchedAt: new Date(NOW - 36 * 3600 * 1000).toISOString(),
    }
    renderLedger({ accounts: [account], now: NOW })
    const sync = rowFor('跨天同步账户').querySelector(
      '[data-testid="ledger-sync-time"]',
    )
    expect(sync?.textContent).toBe('12/25 00:00')
    expect(sync?.getAttribute('title')).toBe('2026-12-25 00:00:00 · 1d')
    expect(sync?.getAttribute('aria-label')).toBe('最近同步 2026-12-25 00:00:00')
  })
})

describe('AccountLedger nested interaction and optional reorder availability', () => {
  it('keeps row selection and move controls as non-nested interactive siblings', () => {
    renderLedger({ reorderEnabled: true, onKeyboardReorder: vi.fn() })
    expect(
      container.querySelectorAll(
        '[role="button"] button, button [role="button"], [role="button"] [role="button"], button button',
      ),
    ).toHaveLength(0)

    for (const row of rowElements()) {
      expect(row.getAttribute('role')).toBeNull()
      expect(row.hasAttribute('tabindex')).toBe(false)
      const main = rowMain(row)
      expect(main.getAttribute('role')).toBe('button')
      expect(
        main.querySelectorAll(
          'button, a[href], input, select, textarea, [tabindex]:not([tabindex="-1"])',
        ),
      ).toHaveLength(0)
      const actions = row.querySelector<HTMLElement>(':scope > .ledger-actions')
      expect(actions).not.toBeNull()
      expect(actions?.contains(main)).toBe(false)
      const buttons = Array.from(actions?.querySelectorAll<HTMLButtonElement>('button') ?? [])
      expect(buttons).toHaveLength(2)
      for (const button of buttons) {
        expect(button.tabIndex).toBe(0)
        expect(button.hasAttribute('disabled')).toBe(false)
      }
    }
  })

  it('marks move buttons unavailable when no reorder handler is supplied', () => {
    renderLedger({ reorderEnabled: true })
    const row = rowElements()[0]
    const buttons = Array.from(row.querySelectorAll<HTMLButtonElement>('.ledger-move-btn'))
    expect(buttons).toHaveLength(2)
    for (const button of buttons) {
      expect(button.getAttribute('aria-disabled')).toBe('true')
      expect(button.disabled).toBe(false)
      expect(button.getAttribute('title')).toBe('当前列表未启用顺序调整')
    }
    expect(rowMain(row).getAttribute('aria-keyshortcuts')).toBeNull()
  })

  it('includes failure/stale reason and sync summary in the row aria-label', () => {
    renderLedger({
      accounts: baseAccounts.map((account) =>
        account.providerId === 'opencode'
          ? {
              ...account,
              healthStatus: 'auth_failed',
              autoPaused: true,
              pauseReason: '401 认证失效',
              lastError: '401 认证失败，已自动熔断并暂停采集',
            }
          : account,
      ),
      now: NOW,
    })
    const label = rowMain(rowFor('OpenCode Go Plus')).getAttribute('aria-label') ?? ''
    expect(label).toContain('OpenCode Go Plus')
    expect(label).toContain('认证失效')
    expect(label).toContain('401 认证失败，已自动熔断并暂停采集')
    expect(label).toContain('最近同步')
  })
})

describe('LedgerSkeleton', () => {
  it('renders six pulsing skeleton rows with aria-busy', () => {
    act(() => {
      root.render(<LedgerSkeleton />)
    })
    expect(container.querySelector('.ledger-panel')?.getAttribute('aria-busy')).toBe('true')
    expect(container.querySelectorAll('.ledger-skeleton-row')).toHaveLength(6)
    expect(container.querySelector('.ledger-head')).not.toBeNull()
  })
})
