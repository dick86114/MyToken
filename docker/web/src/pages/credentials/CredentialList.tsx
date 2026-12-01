import { useState } from 'react'
import { providerLabel } from '../../api/providers'
import type { AccountSummary, Credential } from '../../api/types'
import { Icon, type IconName } from '../../components/Icons'
import { ProviderBadge } from '../../components/ProviderBadge'
import { StatusDot } from '../../components/StatusDot'
import { useTheme } from '../../theme/ThemeProvider'
import { healthColor, healthLabel } from '../../utils/health'
import { formatRelativeTime, type Timestamp } from '../../utils/time'
import { ActionButton } from '../alerts/FormBits'
import type { MoveDirection } from './credentialOrder'

export interface CredentialTestView {
  state: 'testing' | 'done'
  status?: string
  message?: string | null
  latencyMs?: number
}

interface Props {
  credentials: Credential[]
  loading: boolean
  busy: boolean
  testResults: Record<string, CredentialTestView>
  fetchedAtById: Record<string, Timestamp>
  accountById?: Record<string, AccountSummary>
  onCreate: () => void
  onEdit: (credential: Credential) => void
  onDelete: (id: string) => void
  onToggle: (credential: Credential) => void
  onTest: (id: string) => void
  onMove: (id: string, direction: MoveDirection) => void
}

function refreshLabel(seconds: number): string {
  return seconds >= 60 ? `${Math.round(seconds / 60)}m` : `${seconds}s`
}

function testStatusLabel(status: string): string {
  switch (status) {
    case 'ok':
      return '连接正常'
    case 'not_configured':
      return '未配置'
    case 'unauthorized':
      return '认证失败'
    case 'rate_limited':
      return '触发限流'
    case 'provider_unavailable':
      return '上游不可用'
    default:
      return '连接失败'
  }
}

function shortMessage(message: string | null | undefined): string | null {
  const trimmed = (message ?? '').trim()
  if (!trimmed) return null
  return trimmed.length > 80 ? `${trimmed.slice(0, 80)}…` : trimmed
}

function EnabledSwitch({
  credential,
  disabled,
  onToggle,
}: {
  credential: Credential
  disabled: boolean
  onToggle: () => void
}) {
  const { palette } = useTheme()
  const enabled = credential.enabled
  return (
    <button
      type="button"
      role="switch"
      aria-checked={enabled}
      aria-label={`${enabled ? '停用' : '启用'} ${credential.name}`}
      disabled={disabled}
      onClick={onToggle}
      className="relative h-5 w-9 shrink-0 rounded-full border transition-colors disabled:opacity-50"
      style={{
        background: enabled ? palette.accent : palette.tile,
        borderColor: enabled ? palette.accent : palette.borderStrong,
      }}
    >
      <span
        aria-hidden="true"
        className="absolute top-0.5 h-3.5 w-3.5 rounded-full transition-transform"
        style={{
          left: 2,
          transform: enabled ? 'translateX(16px)' : 'none',
          background: enabled ? palette.accentFg : palette.sub,
        }}
      />
    </button>
  )
}

function RowIconButton({
  icon,
  label,
  disabled,
  onClick,
}: {
  icon: IconName
  label: string
  disabled: boolean
  onClick: () => void
}) {
  const { palette } = useTheme()
  return (
    <button
      type="button"
      aria-label={label}
      title={label}
      disabled={disabled}
      onClick={onClick}
      className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-lg border border-line disabled:opacity-40"
      style={{ background: palette.card, color: palette.ink }}
    >
      <Icon name={icon} size={14} />
    </button>
  )
}

function TestResultLine({ result }: { result: CredentialTestView }) {
  const { palette } = useTheme()
  if (result.state === 'testing') {
    return (
      <div className="text-xs" style={{ color: palette.sub }}>
        测试中…
      </div>
    )
  }
  const ok = result.status === 'ok'
  const message = shortMessage(result.message)
  const latency = result.latencyMs !== undefined ? `${result.latencyMs}ms` : null
  const detail = ok ? latency : message
  return (
    <div
      className="min-w-0 break-words font-mono text-xs tabular-nums"
      style={{ color: ok ? 'var(--mt-ok)' : 'var(--mt-crit)' }}
    >
      {testStatusLabel(result.status ?? 'error')}
      {detail ? ` · ${detail}` : ''}
    </div>
  )
}

function CredentialRow({
  credential,
  index,
  total,
  busy,
  testResult,
  fetchedAt,
  account,
  onEdit,
  onDelete,
  onToggle,
  onTest,
  onMove,
}: {
  credential: Credential
  index: number
  total: number
  busy: boolean
  testResult?: CredentialTestView
  fetchedAt?: Timestamp
  account?: AccountSummary
  onEdit: () => void
  onDelete: () => void
  onToggle: () => void
  onTest: () => void
  onMove: (direction: MoveDirection) => void
}) {
  const { palette, mode } = useTheme()
  const [confirming, setConfirming] = useState(false)
  const health = account?.healthStatus ?? (credential.enabled ? 'normal' : 'disabled')
  const statusColor = healthColor(health, mode)
  const primaryMetric = account?.metrics.find((metric) => metric.percent !== undefined && metric.percent !== null)

  return (
    <li className="space-y-1.5 py-3">
      <div className="grid grid-cols-1 items-center gap-2.5 md:grid-cols-[minmax(0,1.4fr)_minmax(0,1fr)_auto]">
        <div className="flex min-w-0 items-center gap-2.5">
          <ProviderBadge providerId={credential.providerId} size={32} />
          <div className="min-w-0">
            <div className="flex items-center gap-1.5">
              <span
                className={`truncate text-[13px] font-semibold ${credential.enabled ? '' : 'opacity-65'}`}
                style={{ color: palette.ink }}
              >
                {credential.name}
              </span>
              <span
                className="shrink-0 rounded-md border border-line px-1.5 py-0.5 text-xs font-medium"
                style={{ background: palette.tile, color: palette.sub }}
              >
                {providerLabel(credential.providerId)}
              </span>
            </div>
            <div
              className="mt-0.5 flex min-w-0 flex-wrap items-center gap-x-1.5 gap-y-0.5 text-xs"
              style={{ color: palette.sub }}
            >
              <span className="min-w-0 truncate font-mono tabular-nums">
                {credential.maskedSecret || '—'}
              </span>
              <span aria-hidden="true">·</span>
              <span className="font-mono tabular-nums">
                {refreshLabel(credential.refreshIntervalSec)}
              </span>
              {fetchedAt ? (
                <>
                  <span aria-hidden="true">·</span>
                  <span className="font-mono tabular-nums">上次刷新 {formatRelativeTime(fetchedAt)}</span>
                </>
              ) : null}
            </div>
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-2 md:justify-start">
          <span
            className="inline-flex items-center gap-1.5 rounded-lg border border-line px-2 py-1 text-xs font-medium"
            style={{ background: palette.tile, color: palette.ink }}
          >
            <StatusDot color={statusColor} size={7} />
            <span>{healthLabel(health)}</span>
          </span>
          {account?.planName ? (
            <span
              className="truncate rounded-lg border border-line px-2 py-1 text-xs"
              style={{ background: palette.tile, color: palette.sub }}
            >
              {account.planName}
            </span>
          ) : null}
          {primaryMetric && primaryMetric.percent !== null && primaryMetric.percent !== undefined ? (
            <span
              className="rounded-lg border border-line px-2 py-1 font-mono text-xs tabular-nums"
              style={{ background: palette.tile, color: palette.sub }}
            >
              {primaryMetric.label} {Math.round(primaryMetric.percent)}%
            </span>
          ) : null}
        </div>

        <div className="flex flex-wrap items-center gap-1.5 md:justify-end">
          <EnabledSwitch credential={credential} disabled={busy} onToggle={onToggle} />
          {confirming ? (
            <>
              <span className="text-xs" style={{ color: 'var(--mt-crit)' }}>
                删除？
              </span>
              <ActionButton
                tone="danger"
                disabled={busy}
                onClick={() => {
                  setConfirming(false)
                  onDelete()
                }}
              >
                确认删除
              </ActionButton>
              <ActionButton onClick={() => setConfirming(false)}>取消</ActionButton>
            </>
          ) : (
            <>
              <RowIconButton
                icon="up"
                label={`上移 ${credential.name}`}
                disabled={busy || index === 0}
                onClick={() => onMove('up')}
              />
              <RowIconButton
                icon="down"
                label={`下移 ${credential.name}`}
                disabled={busy || index === total - 1}
                onClick={() => onMove('down')}
              />
              <ActionButton
                onClick={onTest}
                disabled={busy || testResult?.state === 'testing'}
              >
                测连
              </ActionButton>
              <ActionButton onClick={onEdit} disabled={busy}>
                编辑
              </ActionButton>
              <ActionButton tone="danger" onClick={() => setConfirming(true)} disabled={busy}>
                删除
              </ActionButton>
            </>
          )}
        </div>
      </div>

      {credential.autoPaused ? (
        <div className="break-words text-xs" style={{ color: 'var(--mt-warn)' }}>
          已自动暂停
          {credential.pauseReason ? ` · ${credential.pauseReason}` : ''}
        </div>
      ) : null}
      {testResult ? <TestResultLine result={testResult} /> : null}
    </li>
  )
}

export function CredentialList({
  credentials,
  loading,
  busy,
  testResults,
  fetchedAtById,
  accountById = {},
  onCreate,
  onEdit,
  onDelete,
  onToggle,
  onTest,
  onMove,
}: Props) {
  const { palette } = useTheme()

  if (loading) {
    return (
      <p className="text-xs" style={{ color: palette.sub }}>
        读取中
      </p>
    )
  }

  if (credentials.length === 0) {
    return (
      <div className="surface-card flex items-center justify-between gap-3 rounded-2xl border border-line p-4" style={{ background: palette.card }}>
        <span className="text-xs" style={{ color: palette.sub }}>
          暂无凭证
        </span>
        <ActionButton tone="accent" onClick={onCreate}>
          + 新增
        </ActionButton>
      </div>
    )
  }

  return (
    <section
      className="surface-card min-w-0 rounded-2xl border border-line px-4"
      style={{ background: palette.card }}
    >
      <ul className="divide-y divide-line">
        {credentials.map((credential, index) => (
          <CredentialRow
            key={credential.id}
            credential={credential}
            index={index}
            total={credentials.length}
            busy={busy}
            testResult={testResults[credential.id]}
            fetchedAt={fetchedAtById[credential.id]}
            account={accountById[credential.id]}
            onEdit={() => onEdit(credential)}
            onDelete={() => onDelete(credential.id)}
            onToggle={() => onToggle(credential)}
            onTest={() => onTest(credential.id)}
            onMove={(direction) => onMove(credential.id, direction)}
          />
        ))}
      </ul>
    </section>
  )
}
