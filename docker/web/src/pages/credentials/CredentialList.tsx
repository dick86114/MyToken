import { useState } from 'react'
import type { Credential } from '../../api/types'
import { ProviderBadge } from '../../components/ProviderBadge'
import { Icon, type IconName } from '../../components/Icons'
import { useTheme } from '../../theme/ThemeProvider'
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
        background: enabled ? palette.accent : 'transparent',
        borderColor: enabled ? palette.accent : palette.border,
      }}
    >
      <span
        aria-hidden="true"
        className="absolute top-0.5 h-3.5 w-3.5 rounded-full transition-transform"
        style={{
          left: 2,
          transform: enabled ? 'translateX(18px)' : 'none',
          background: enabled ? '#FFFFFF' : palette.sub,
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
    <div className="min-w-0 break-words text-xs" style={{ color: ok ? '#2F9E78' : '#E15B5B' }}>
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
  onEdit: () => void
  onDelete: () => void
  onToggle: () => void
  onTest: () => void
  onMove: (direction: MoveDirection) => void
}) {
  const { palette } = useTheme()
  const [confirming, setConfirming] = useState(false)

  return (
    <li className="space-y-1.5 py-3">
      <div className="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between">
        <div className="flex min-w-0 items-center gap-2.5">
          <ProviderBadge providerId={credential.providerId} size={28} />
          <div className="min-w-0">
            <div
              className={`truncate text-xs font-semibold ${credential.enabled ? '' : 'opacity-60'}`}
              style={{ color: palette.ink }}
            >
              {credential.name}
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
                  <span>上次刷新 {formatRelativeTime(fetchedAt)}</span>
                </>
              ) : null}
            </div>
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-1.5 sm:justify-end">
          <EnabledSwitch credential={credential} disabled={busy} onToggle={onToggle} />
          {confirming ? (
            <>
              <span className="text-xs" style={{ color: '#E15B5B' }}>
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
        <div className="break-words text-xs" style={{ color: '#D9932E' }}>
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
      <div className="flex items-center justify-between gap-3 rounded-2xl border border-line p-4">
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
      className="min-w-0 rounded-2xl border border-line px-4"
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
