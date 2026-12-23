import { useState } from 'react'
import type { AccountSnapshot, Credential } from '../../domain/types'
import {
  alertForSnapshot,
  alertText,
  balanceMetric,
  formatClock,
  formatCurrency,
  formatCurrencyExact,
  formatResetRelative,
  gaugeMetric,
  secondaryQuotaMetrics,
} from '../../domain/health'
import { FocusRingGauge, type GaugeTone } from './FocusRingGauge'
import { ProviderBadge } from './ProviderBadge'
import { TickProgressBar } from './TickProgressBar'

export interface AccountCardProps {
  credential: Credential
  snapshot: AccountSnapshot | undefined
  thresholds: { warning: number; critical: number }
  mode: 'standalone' | 'docker'
  activeTabMatch?: boolean
  now?: number
}

function credentialSubtitle(credential: Credential, snapshot: AccountSnapshot | undefined, mode: 'standalone' | 'docker'): string {
  if (credential.providerId === 'grsai') return 'Grsai · 积分'
  if (mode === 'docker') {
    return snapshot?.planName || providerLabel(credential.providerId)
  }
  switch (credential.providerId) {
    case 'routin':
      return credential.metadata.usageKind === 'tokenPack' ? 'Token 包' : 'Plan Key'
    case 'deepseek':
      return 'API · CNY'
    case 'glm':
      return 'Coding Plan'
    case 'volcengine':
      return credential.metadata.region || 'cn-beijing'
    case 'newAPI':
      return hostnameOf(credential.metadata.baseURL) || 'New API'
    case 'commandCode':
      return '周期 + 余额'
    case 'xiaomi':
      return credential.metadata.usageKind === 'plan' ? 'Token Plan' : 'API 按量'
    case 'opencode':
      return snapshot?.planName || 'OpenCode Go'
    case 'stepfun':
      return credential.metadata.usageKind === 'plan' ? 'Step Plan' : 'API 按量'
    case 'minimax':
      return credential.metadata.usageKind === 'api' ? '按量余额' : 'M Plan 套餐'
    case 'opendesign':
      return credential.metadata.workspaceId?.trim()
        ? `Control Key · ${credential.metadata.workspaceId.trim()}`
        : 'Control Key'
    default:
      return ''
  }
}

function providerLabel(providerId: string): string {
  const labels: Record<string, string> = {
    routin: 'Routin',
    deepseek: 'DeepSeek',
    glm: '智谱 GLM',
    volcengine: '火山方舟',
    newAPI: 'New API',
    commandCode: 'Command Code',
    xiaomi: '小米 MiMo',
    opencode: 'OpenCode',
    stepfun: '阶跃星辰',
    minimax: 'MiniMax',
    opendesign: 'OpenDesign',
    grsai: 'Grsai',
  }
  return labels[providerId] ?? providerId
}

function hostnameOf(url: string | undefined): string {
  if (!url) return ''
  try {
    return new URL(url).host
  } catch {
    return url
  }
}

export function AccountCard({
  credential,
  snapshot,
  thresholds,
  mode,
  activeTabMatch = false,
  now = Date.now(),
}: AccountCardProps) {
  const [alertOpen, setAlertOpen] = useState(false)
  const alert = snapshot ? alertForSnapshot(snapshot, credential, thresholds) : null
  const gauge = snapshot ? gaugeMetric(snapshot.metrics) : null
  const cycleBars = snapshot ? secondaryQuotaMetrics(snapshot.metrics) : []
  const balance = snapshot ? balanceMetric(snapshot.metrics) : null
  const hasData = Boolean(snapshot && snapshot.metrics.length > 0)

  const tone = gauge ? toneForMetric(gauge.usedPercent ?? 0, thresholds) : 'normal'
  const balanceValue = balance?.balanceValue ?? 0
  const balanceText = balance ? formatCurrency(balanceValue, balance.currency) : ''
  const balanceExact = balance ? formatCurrencyExact(balanceValue, balance.currency) : ''
  const balanceDetailText = balance ? balanceDetail(snapshot, now) : ''
  const balanceDetailExact = balance ? balanceDetail(snapshot, now, formatCurrencyExact) : ''
  const gaugeDetailText = gauge && !gauge.resetAt ? gaugeDetail(snapshot) : ''
  const gaugeDetailExact = gauge && !gauge.resetAt ? gaugeDetail(snapshot, formatCurrencyExact) : ''
  const cooldown = snapshot ? cooldownRemaining(snapshot, now) : 0

  return (
    <div className="mt-cred-card" data-active-tab={activeTabMatch ? 'true' : 'false'}>
      <div className="mt-cred-head">
        <div className="mt-cred-id">
          <ProviderBadge providerId={credential.providerId} size={26} />
          <div className="mt-cred-titles">
            <span className="mt-cred-name">{credential.name}</span>
            <span className="mt-cred-sub">{credentialSubtitle(credential, snapshot, mode)}</span>
          </div>
        </div>
        {activeTabMatch && <span className="mt-current-tab">当前标签页</span>}
        {mode === 'docker' && snapshot && (
          <span className="mt-sqlite-badge">
            SQLite · {formatClock(snapshot.fetchedAt)}
          </span>
        )}
      </div>

      {!hasData && (
        <div className="mt-balance-strip">
          <span className="mt-cred-sub">暂无快照数据</span>
          <span className="mt-cred-right-stat">{snapshot?.lastError ? '刷新失败' : '等待首次刷新'}</span>
        </div>
      )}

      {balance && !gauge && (
        <div className="mt-balance-strip">
          <span
            className="mt-balance-amount mt-mono"
            title={balanceExact}
            aria-label={`${balance.label} ${balanceExact}`}
          >
            {balanceText}
          </span>
          <span
            className="mt-balance-detail"
            title={balanceDetailExact !== balanceDetailText ? balanceDetailExact : undefined}
          >
            {balanceDetailText}
          </span>
        </div>
      )}

      {gauge && (
        <div className="mt-metrics-strip">
          <div className="mt-ring-pair">
            <FocusRingGauge percent={gauge.usedPercent} tone={tone} size={36} />
            <div className="mt-ring-meta">
              <span className="mt-metric-label">{gauge.label}</span>
              <span
                className="mt-metric-reset mt-tnum"
                title={gaugeDetailExact !== gaugeDetailText ? gaugeDetailExact : undefined}
              >
                {gauge.resetAt ? formatResetRelative(gauge.resetAt, now) : gaugeDetailText}
              </span>
            </div>
          </div>
          {cycleBars.length > 0 && (
            <div className="mt-tick-col">
              {cycleBars.map((metric) => (
                <div key={metric.id} className="mt-tick-item">
                  <div className="mt-tick-head">
                    <span className="mt-tick-label">{metric.label}</span>
                    <span className="mt-tick-val">
                      {Math.round(metric.usedPercent ?? 0)}%
                    </span>
                  </div>
                  <TickProgressBar
                    percent={metric.usedPercent}
                    tone={toneForMetric(metric.usedPercent ?? 0, thresholds)}
                  />
                </div>
              ))}
            </div>
          )}
        </div>
      )}

      {snapshot?.healthStatus === 'stale' && snapshot.lastError && (
        <div className="mt-balance-strip">
          <span className="mt-cred-sub">最近一次刷新失败</span>
          <span className="mt-cred-right-stat">保留上次数据</span>
        </div>
      )}

      {cooldown > 0 && (
        <div className="mt-balance-strip">
          <span className="mt-cred-sub">429 冷却中</span>
          <span className="mt-cred-right-stat">
            {formatCooldown(cooldown)}后自动重试 · 可手动刷新
          </span>
        </div>
      )}

      {alert && (
        <div className="mt-alert-collapse-row">
          <button
            type="button"
            className="mt-alert-collapse-btn"
            onClick={() => setAlertOpen((open) => !open)}
            aria-expanded={alertOpen}
          >
            <span className="mt-alert-collapse-left">
              <span style={{ color: alert.level === 'critical' ? 'var(--mt-crit)' : 'var(--mt-warn)', flexShrink: 0 }}>
                <WarningIcon />
              </span>
              <span
                className="mt-alert-collapse-text"
                style={{ color: alert.level === 'critical' ? 'var(--mt-crit)' : 'var(--mt-warn)' }}
              >
                {alertText(alert)}
              </span>
            </span>
            <Chevron open={alertOpen} />
          </button>
          {alertOpen && (
            <div className="mt-alert-collapse-detail">
              告警阈值：警告 {thresholds.warning}% · 临界 {thresholds.critical}%
            </div>
          )}
        </div>
      )}
    </div>
  )
}

function gaugeDetail(
  snapshot: AccountSnapshot | undefined,
  format: (value: number, currency: string) => string = formatCurrency,
): string {
  if (!snapshot) return ''
  const value = snapshot.metrics.find(
    (metric) => metric.semantic === 'value' && metric.value !== null && metric.currency,
  )
  if (value) return `${value.label} ${format(value.value ?? 0, value.currency)}`
  return snapshot.billingMode || snapshot.statusText || ''
}

function balanceDetail(
  snapshot: AccountSnapshot | undefined,
  now: number,
  format: (value: number, currency: string) => string = formatCurrency,
): string {
  if (!snapshot) return ''
  const parts: string[] = []
  const valued = snapshot.metrics.filter((metric) => metric.semantic === 'value' && metric.value !== null)
  const find = (ids: string[], fallback: RegExp) =>
    valued.find((metric) => ids.some((id) => metric.id === id || metric.id.startsWith(`${id}-`))) ??
    valued.find((metric) => fallback.test(metric.label))
  // 与 macOS / Android 同一套构成口径：StepFun 充值 / 赠金、MiniMax 现金 / 代金券。
  const topped = find(['toppedUpBalance', 'cashBalance', 'cash-balance'], /topped|cash|充值|现金/i)
  const granted = find(
    ['grantedBalance', 'voucherBalance', 'gift-balance'],
    /granted|gift|赠送|赠金|代金券|voucher/i,
  )
  if (topped?.value != null) {
    parts.push(`${compositionLabel(topped.id, 'topped')} ${format(topped.value, topped.currency)}`)
  }
  if (granted?.value != null) {
    parts.push(`${compositionLabel(granted.id, 'granted')} ${format(granted.value, granted.currency)}`)
  }
  if (snapshot.subscriptionEndAt) parts.push(formatApproxEnd(snapshot.subscriptionEndAt, now))
  return parts.join(' · ')
}

function compositionLabel(metricId: string, kind: 'topped' | 'granted'): string {
  if (metricId === 'cashBalance' || metricId.startsWith('cash-balance')) return '现金'
  if (metricId === 'voucherBalance') return '代金券'
  if (metricId.startsWith('gift-balance')) return '赠送'
  return kind === 'topped' ? '充值' : '赠金'
}

function formatApproxEnd(unixSeconds: number, now: number): string {
  const remaining = unixSeconds - Math.floor(now / 1000)
  if (remaining <= 0) return '即将到期'
  const days = Math.ceil(remaining / 86400)
  return `约 ${days} 天`
}

function cooldownRemaining(snapshot: AccountSnapshot, now: number): number {
  if (snapshot.autoPaused || !snapshot.cooldownUntil) return 0
  const remaining = Math.ceil(snapshot.cooldownUntil - now / 1000)
  return remaining > 0 ? remaining : 0
}

function formatCooldown(seconds: number): string {
  if (seconds >= 120) {
    const minutes = Math.floor(seconds / 60)
    const remainder = seconds % 60
    return remainder > 0 ? `${minutes} 分 ${remainder} 秒` : `${minutes} 分钟`
  }
  return `${seconds} 秒`
}

function WarningIcon() {
  return (
    <svg width="11" height="11" viewBox="0 0 12 12" fill="none" aria-hidden="true">
      <path d="M6 1.6 10.6 10H1.4L6 1.6Z" stroke="currentColor" strokeWidth="1.2" strokeLinejoin="round" />
      <path d="M6 4.7v2.1M6 8.4v.1" stroke="currentColor" strokeWidth="1.2" strokeLinecap="round" />
    </svg>
  )
}

function Chevron({ open }: { open: boolean }) {
  return (
    <svg
      width="11"
      height="11"
      viewBox="0 0 12 12"
      fill="none"
      aria-hidden="true"
      style={{ transform: open ? 'rotate(180deg)' : 'none', color: 'var(--mt-muted)', flexShrink: 0 }}
    >
      <path d="M3 4.5 6 7.5 9 4.5" stroke="currentColor" strokeWidth="1.4" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  )
}

function toneForMetric(
  percent: number,
  thresholds: { warning: number; critical: number },
): GaugeTone {
  if (percent >= thresholds.critical) return 'critical'
  if (percent >= thresholds.warning) return 'warning'
  return 'normal'
}
