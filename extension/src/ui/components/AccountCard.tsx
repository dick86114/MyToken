import { useState } from 'react'
import type { AccountSnapshot, Credential } from '../../domain/types'
import {
  alertForSnapshot,
  alertText,
  balanceMetric,
  formatClock,
  formatCurrency,
  formatResetRelative,
  gaugeMetric,
  tickMetric,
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
  const tick = snapshot ? tickMetric(snapshot.metrics) : null
  const balance = snapshot ? balanceMetric(snapshot.metrics) : null
  const hasData = Boolean(snapshot && snapshot.metrics.length > 0)

  const tone = gauge ? toneForMetric(gauge.usedPercent ?? 0, thresholds) : 'normal'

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
          <span className="mt-balance-amount mt-mono">
            {formatCurrency(balance.balanceValue ?? 0, balance.currency)}
          </span>
          <span className="mt-balance-detail">{balanceDetail(snapshot, now)}</span>
        </div>
      )}

      {gauge && (
        <div className="mt-metrics-strip">
          <div className="mt-ring-pair">
            <FocusRingGauge percent={gauge.usedPercent} tone={tone} size={36} />
            <div className="mt-ring-meta">
              <span className="mt-metric-label">{gauge.label}</span>
              <span className="mt-metric-reset mt-tnum">
                {gauge.resetAt ? formatResetRelative(gauge.resetAt, now) : gaugeDetail(snapshot)}
              </span>
            </div>
          </div>
          {(tick || balance) && (
            <div className="mt-tick-col">
              {tick ? (
                <>
                  <div className="mt-tick-head">
                    <span className="mt-tick-label">{tickLabel(tick.label)}</span>
                    <span className="mt-tick-val">{Math.round(tick.usedPercent ?? 0)}%</span>
                  </div>
                  <TickProgressBar
                    percent={tick.usedPercent}
                    tone={toneForMetric(tick.usedPercent ?? 0, thresholds)}
                  />
                </>
              ) : (
                <>
                  <div className="mt-tick-head">
                    <span className="mt-tick-label">{balance?.label ?? '余额'}</span>
                    <span className="mt-tick-val">
                      {formatCurrency(balance?.balanceValue ?? 0, balance?.currency ?? '')}
                    </span>
                  </div>
                  <TickProgressBar percent={gauge.usedPercent} tone={tone} />
                </>
              )}
            </div>
          )}
          {!tick && !balance && (
            <div className="mt-tick-col">
              <div className="mt-tick-head">
                <span className="mt-tick-label">{secondaryLabel(snapshot)}</span>
                <span className="mt-tick-val mt-tnum">{secondaryValue(snapshot)}</span>
              </div>
              <TickProgressBar percent={gauge.usedPercent} tone={tone} />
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
              告警阈值：警告 {thresholds.warning}% · 临界 {thresholds.critical}%。此提示固定显示在卡片底部，
              不会改变凭证顺序。
            </div>
          )}
        </div>
      )}
    </div>
  )
}

function gaugeDetail(snapshot: AccountSnapshot | undefined): string {
  if (!snapshot) return ''
  const value = snapshot.metrics.find(
    (metric) => metric.semantic === 'value' && metric.value !== null && metric.currency,
  )
  if (value) return `${value.label} ${formatCurrency(value.value ?? 0, value.currency)}`
  return snapshot.billingMode || snapshot.statusText || ''
}

function balanceDetail(snapshot: AccountSnapshot | undefined, now: number): string {
  if (!snapshot) return ''
  const parts: string[] = []
  const granted = snapshot.metrics.find((metric) => /granted|gift|赠送|赠金/i.test(metric.label) && metric.semantic === 'value')
  const topped = snapshot.metrics.find((metric) => /topped|cash|充值|现金/i.test(metric.label) && metric.semantic === 'value')
  if (topped?.value != null) parts.push(`充值 ${formatCurrency(topped.value, topped.currency)}`)
  if (granted?.value != null) parts.push(`赠金 ${formatCurrency(granted.value, granted.currency)}`)
  if (snapshot.subscriptionEndAt) parts.push(formatApproxEnd(snapshot.subscriptionEndAt, now))
  return parts.join(' · ')
}

function secondaryLabel(snapshot: AccountSnapshot | undefined): string {
  if (!snapshot) return ''
  const value = snapshot.metrics.find((metric) => metric.semantic === 'value')
  return value?.label ?? '额度已用'
}

function secondaryValue(snapshot: AccountSnapshot | undefined): string {
  if (!snapshot) return ''
  const values = snapshot.metrics.filter((metric) => metric.semantic === 'value')
  return values
    .slice(0, 2)
    .map((metric) => compactNumber(metric.value ?? 0))
    .join(' · ')
}

function formatApproxEnd(unixSeconds: number, now: number): string {
  const remaining = unixSeconds - Math.floor(now / 1000)
  if (remaining <= 0) return '即将到期'
  const days = Math.ceil(remaining / 86400)
  return `约 ${days} 天`
}

function tickLabel(label: string): string {
  return /额度|用量|周期/.test(label) ? label : `${label}额度`
}

function compactNumber(value: number): string {
  if (Math.abs(value) >= 1_000_000) return `${(value / 1_000_000).toFixed(2)}M`
  if (Math.abs(value) >= 1_000) return `${(value / 1_000).toFixed(1)}K`
  return `${value}`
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
