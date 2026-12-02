import type { ReactElement } from 'react'
import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it, vi } from 'vitest'
import type { AlertChannel, AlertHistoryEntry, AlertRule } from '../../api/types'
import { ThemeProvider } from '../../theme/ThemeProvider'
import { ChannelSection } from './ChannelSection'
import { HistorySection } from './HistorySection'
import { RuleSection } from './RuleSection'

function render(node: ReactElement): string {
  return renderToStaticMarkup(<ThemeProvider>{node}</ThemeProvider>)
}

const channels: AlertChannel[] = [
  {
    id: 'channel-1',
    type: 'feishu',
    name: '飞书 · 运维群',
    enabled: true,
    target: 'https://open.feishu.cn/…',
    config: { webhookUrl: 'https://open.feishu.cn/…', secret: '••••••' },
    createdAt: 0,
    updatedAt: 0,
  },
  {
    id: 'channel-2',
    type: 'telegram',
    name: 'Telegram · 值班',
    enabled: false,
    target: 'chat 88421031',
    config: { botToken: '••••••', chatId: '88421031' },
    createdAt: 0,
    updatedAt: 0,
  },
]

const rules: AlertRule[] = [
  {
    id: 'rule-1',
    credentialId: null,
    ruleType: 'quota_percent',
    threshold: { warning: 80, critical: 95, notifyRecovery: true },
    cooldownSec: 1800,
    quietHours: { enabled: true, start: '23:00', end: '08:00', allowCritical: true },
    enabled: true,
  },
  {
    id: 'rule-2',
    credentialId: 'cred-deepseek',
    credentialName: 'DeepSeek 生产号',
    ruleType: 'balance_below',
    threshold: { minBalance: 10, currency: 'CNY', etaDays: 3 },
    cooldownSec: 3600,
    quietHours: { enabled: true, start: '23:00', end: '08:00', allowCritical: true },
    enabled: true,
  },
]

const history: AlertHistoryEntry[] = [
  {
    id: 3,
    ruleId: 'rule-1',
    credentialId: 'cred-volc',
    credentialName: '方舟 Coding Plan',
    ruleType: 'quota_percent',
    metricId: 'fiveHour',
    cycleKey: '1796100000',
    severity: 'critical',
    message: '5 小时 用量 96%（严重）',
    channels: [
      { id: 'channel-1', name: '飞书 · 运维群', type: 'feishu', status: 'sent' },
      { id: 'channel-2', name: 'Telegram · 值班', type: 'telegram', status: 'sent' },
    ],
    status: 'sent',
    firedAt: 1_796_100_000,
  },
  {
    id: 2,
    ruleId: 'rule-2',
    credentialId: 'cred-deepseek',
    credentialName: 'DeepSeek 生产号',
    ruleType: 'balance_below',
    metricId: 'balance',
    cycleKey: 'balance:2026-12-01',
    severity: 'warning',
    message: '余额 8.4 CNY 低于 10',
    channels: [
      { id: 'channel-1', name: '飞书 · 运维群', type: 'feishu', status: 'sent' },
      { id: 'channel-wecom', name: '企微 · 告警群', type: 'wecom', status: 'failed', error: 'HTTP 502' },
    ],
    status: 'failed',
    firedAt: 1_796_090_000,
  },
  {
    id: 1,
    ruleId: 'rule-1',
    credentialId: 'cred-glm',
    credentialName: 'GLM Coding 主号',
    ruleType: 'quota_percent',
    metricId: 'weekly',
    cycleKey: '1795800000',
    severity: 'warning',
    message: '周额度 用量 82%（警告）',
    channels: [{ type: 'policy', status: 'suppressed', error: 'quiet_hours' }],
    status: 'suppressed',
    firedAt: 1_796_000_000,
  },
]

describe('alerts page sections', () => {
  it('lists channels with test, toggle, edit and delete actions without secrets', () => {
    const markup = render(
      <ChannelSection
        channels={channels}
        busy={false}
        error={null}
        testResults={{ 'channel-1': { ok: true, message: '已发送测试通知' } }}
        onCreate={vi.fn(async () => true)}
        onUpdate={vi.fn(async () => true)}
        onDelete={vi.fn()}
        onTest={vi.fn()}
        onToggle={vi.fn()}
      />,
    )
    expect(markup).toContain('通知渠道')
    expect(markup).toContain('飞书 · 运维群')
    expect(markup).toContain('https://open.feishu.cn/…')
    expect(markup).toContain('chat 88421031')
    expect(markup).toContain('测试')
    expect(markup).toContain('停用')
    expect(markup).toContain('启用')
    expect(markup).toContain('编辑')
    expect(markup).toContain('删除')
    expect(markup).toContain('已发送测试通知')
    expect(markup).not.toContain('••••••')
    expect(markup).not.toMatch(/text-\[(?:9|10|11)px\]/)
  })

  it('lists rules with scope, threshold summary and cooldown', () => {
    const markup = render(
      <RuleSection
        rules={rules}
        accounts={[{ id: 'cred-deepseek', name: 'DeepSeek 生产号' }]}
        busy={false}
        error={null}
        onCreate={vi.fn(async () => true)}
        onUpdate={vi.fn(async () => true)}
        onDelete={vi.fn()}
        onToggle={vi.fn()}
      />,
    )
    expect(markup).toContain('触发规则')
    expect(markup).toContain('用量阈值')
    expect(markup).toContain('80% / 95% · 恢复')
    expect(markup).toContain('全局')
    expect(markup).toContain('余额下限')
    expect(markup).toContain('10 CNY · ETA 3d')
    expect(markup).toContain('DeepSeek 生产号')
    expect(markup).toContain('冷却')
    expect(markup).toContain('1800')
    expect(markup).not.toMatch(/text-\[(?:9|10|11)px\]/)
  })

  it('renders delivery status and failure reasons', () => {
    const markup = render(<HistorySection entries={history} loading={false} />)
    expect(markup).toContain('投递记录')
    expect(markup).toContain('方舟 Coding Plan')
    expect(markup).toContain('5 小时 用量 96%（严重）')
    expect(markup).toContain('已送达')
    expect(markup).toContain('失败')
    expect(markup).toContain('企微 · 告警群 HTTP 502')
    expect(markup).toContain('已抑制')
    expect(markup).toContain('安静时段')
    expect(markup).toContain('飞书 · 运维群 · Telegram · 值班')
    expect(markup).not.toMatch(/text-\[(?:9|10|11)px\]/)
  })

  it('shows empty states without explanatory subtitles when no accounts are alerting', () => {
    const markup = render(<HistorySection entries={[]} loading={false} alertingAccountCount={0} />)
    expect(markup).toContain('暂无记录')
    expect(markup).not.toContain('配置通知渠道与触发规则后')
  })

  it('shows restrained guidance when delivery history is empty but accounts are alerting', () => {
    const markup = render(<HistorySection entries={[]} loading={false} alertingAccountCount={2} />)
    expect(markup).toContain('当前有')
    expect(markup).toContain('2')
    expect(markup).toContain('配置通知渠道与触发规则后将在此记录告警与推送历史')
    expect(markup).toContain('暂无记录')
  })
})
