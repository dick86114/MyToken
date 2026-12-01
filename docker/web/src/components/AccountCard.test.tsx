import type { ReactElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it, vi } from 'vitest'
import type { AccountSummary } from '../api/types'
import { THEMES } from '../theme/palettes'
import { ThemeProvider } from '../theme/ThemeProvider'
import { formatDurationMs } from '../utils/format'
import { isAlerting } from '../utils/health'
import { AccountCard } from './AccountCard'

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
