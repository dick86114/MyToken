import {
  useEffect,
  useRef,
  useState,
  type PointerEvent as ReactPointerEvent,
} from 'react'
import { providerLabel } from '../../api/providers'
import type { AccountSummary, Credential } from '../../api/types'
import { Icon, type IconName } from '../../components/Icons'
import { ProviderBadge } from '../../components/ProviderBadge'
import { StatusDot } from '../../components/StatusDot'
import { useTheme } from '../../theme/ThemeProvider'
import { healthColor, healthLabel } from '../../utils/health'
import { formatRelativeTime, type Timestamp } from '../../utils/time'
import { ActionButton } from '../alerts/FormBits'
import { moveCredentialToIndex } from './credentialOrder'

const DRAG_THRESHOLD_PX = 6
const ROW_GAP_PX = 10

function rubberband(overshoot: number, dimension = 120, constant = 0.45): number {
  return (overshoot * dimension * constant) / (dimension + constant * Math.abs(overshoot))
}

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
  onReorder: (orderedIds: string[]) => void
}

interface RowSnapshot {
  top: number
  bottom: number
  height: number
  midY: number
}

interface ActiveDragState {
  pointerId: number
  fromIndex: number
  targetIndex: number
  startY: number
  deltaY: number
  rowPitch: number
  snapshots: RowSnapshot[]
  active: boolean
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

function CredentialIconAction({
  icon,
  label,
  action,
  tone = 'neutral',
  active = false,
  spinning = false,
  busy = false,
  disabled,
  onClick,
}: {
  icon: IconName
  label: string
  action: 'test' | 'edit' | 'delete'
  tone?: 'neutral' | 'danger'
  active?: boolean
  spinning?: boolean
  busy?: boolean
  disabled: boolean
  onClick: () => void
}) {
  const { palette } = useTheme()
  const cls =
    tone === 'danger' ? 'cred-icon-btn cred-icon-btn-danger' : 'cred-icon-btn'
  return (
    <button
      type="button"
      aria-label={label}
      title={label}
      data-action={action}
      data-icon={icon}
      aria-busy={busy || undefined}
      disabled={disabled}
      onClick={onClick}
      className={`inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border transition-colors duration-150 disabled:opacity-45 ${
        active ? '' : cls
      }`}
      style={
        active
          ? {
              background: palette.accentSoft,
              borderColor: palette.accent,
              color: palette.accent,
            }
          : undefined
      }
    >
      <Icon name={icon} size={16} className={spinning ? 'animate-spin' : undefined} />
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

function computeTargetIndex(
  snapshots: RowSnapshot[],
  fromIndex: number,
  rawDeltaY: number,
): number {
  const origin = snapshots[fromIndex]
  if (!origin) return fromIndex
  const draggedMidY = origin.midY + rawDeltaY
  let target = fromIndex
  if (rawDeltaY < 0) {
    for (let i = 0; i < fromIndex; i++) {
      if (draggedMidY < snapshots[i].midY) {
        target = i
        break
      }
    }
  } else if (rawDeltaY > 0) {
    for (let i = snapshots.length - 1; i > fromIndex; i--) {
      if (draggedMidY > snapshots[i].midY) {
        target = i
        break
      }
    }
  }
  return target
}

function clampDragOffset(
  snapshots: RowSnapshot[],
  fromIndex: number,
  rawDeltaY: number,
): number {
  const first = snapshots[0]
  const last = snapshots[snapshots.length - 1]
  const origin = snapshots[fromIndex]
  if (!first || !last || !origin) return rawDeltaY
  const minDelta = first.top - origin.top
  const maxDelta = last.bottom - origin.bottom
  if (rawDeltaY < minDelta) {
    return minDelta - rubberband(minDelta - rawDeltaY)
  }
  if (rawDeltaY > maxDelta) {
    return maxDelta + rubberband(rawDeltaY - maxDelta)
  }
  return rawDeltaY
}

function CredentialRow({
  credential,
  index,
  total,
  busy,
  canDrag,
  isDragged,
  dragOffsetY,
  displaceY,
  draggingActive,
  testResult,
  fetchedAt,
  account,
  rowRef,
  onStartDrag,
  onEdit,
  onDelete,
  onToggle,
  onTest,
  onKeyboardMove,
}: {
  credential: Credential
  index: number
  total: number
  busy: boolean
  canDrag: boolean
  isDragged: boolean
  dragOffsetY: number
  displaceY: number
  draggingActive: boolean
  testResult?: CredentialTestView
  fetchedAt?: Timestamp
  account?: AccountSummary
  rowRef: (el: HTMLLIElement | null) => void
  onStartDrag: (event: ReactPointerEvent<HTMLElement>, index: number, fromHandle: boolean) => void
  onEdit: () => void
  onDelete: () => void
  onToggle: () => void
  onTest: () => void
  onKeyboardMove: (targetIndex: number) => void
}) {
  const { palette, mode } = useTheme()
  const [confirming, setConfirming] = useState(false)
  const isTesting = testResult?.state === 'testing'
  const health = account?.healthStatus ?? (credential.enabled ? 'normal' : 'disabled')
  const statusColor = healthColor(health, mode)
  const primaryMetric = account?.metrics.find(
    (metric) => metric.percent !== undefined && metric.percent !== null,
  )

  const transform = isDragged
    ? `translate3d(0, ${dragOffsetY.toFixed(1)}px, 0) scale(1.012)`
    : displaceY !== 0
      ? `translate3d(0, ${displaceY.toFixed(1)}px, 0)`
      : 'translate3d(0, 0, 0)'

  return (
    <li
      ref={rowRef}
      data-credential-id={credential.id}
      data-dragging={isDragged ? 'true' : 'false'}
      onPointerDown={(event) => {
        if (!canDrag || event.pointerType !== 'mouse') return
        const target = event.target as HTMLElement | null
        if (target?.closest('button, a, input, select, textarea, [role="switch"]')) return
        onStartDrag(event, index, false)
      }}
      className={`surface-card space-y-1.5 rounded-2xl border px-3.5 py-3 select-none ${
        isDragged ? 'z-30 relative' : 'relative'
      }`}
      style={{
        background: isDragged ? palette.popover : palette.card,
        borderColor: isDragged ? palette.accent : palette.border,
        boxShadow: isDragged ? `0 0 0 1px ${palette.accent}` : 'none',
        transform,
        transition: isDragged
          ? 'border-color 140ms ease, background 140ms ease'
          : draggingActive
            ? 'transform 240ms var(--mt-spring-ui), border-color 140ms ease'
            : 'border-color 180ms ease, background 180ms ease',
      }}
    >
      <div className="grid grid-cols-1 items-center gap-2.5 md:grid-cols-[minmax(0,1.4fr)_minmax(0,1fr)_auto]">
        <div className="flex min-w-0 items-center gap-2">
          <button
            type="button"
            aria-label={`拖动排序 ${credential.name}`}
            title="按住上下拖动排序（或使用方向键 ↑/↓）"
            disabled={!canDrag}
            onPointerDown={(event) => {
              if (!canDrag) return
              event.stopPropagation()
              onStartDrag(event, index, true)
            }}
            onKeyDown={(event) => {
              if (busy) return
              if (event.key === 'ArrowUp' && index > 0) {
                event.preventDefault()
                onKeyboardMove(index - 1)
              } else if (event.key === 'ArrowDown' && index < total - 1) {
                event.preventDefault()
                onKeyboardMove(index + 1)
              }
            }}
            className="inline-flex h-8 w-6 shrink-0 touch-none cursor-grab items-center justify-center rounded-lg transition-colors hover:bg-tile active:cursor-grabbing disabled:cursor-default disabled:opacity-35"
            style={{ color: isDragged ? palette.accent : palette.muted }}
          >
            <Icon name="grip" size={16} />
          </button>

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

        <div className="flex flex-wrap items-center gap-2 pl-8 md:justify-start md:pl-0">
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

        <div className="flex flex-wrap items-center gap-2 pl-8 md:justify-end md:pl-0">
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
              <CredentialIconAction
                icon={isTesting ? 'loader' : 'link'}
                label="测试连接"
                action="test"
                active={isTesting}
                spinning={isTesting}
                busy={isTesting}
                disabled={busy || isTesting}
                onClick={onTest}
              />
              <CredentialIconAction
                icon="edit"
                label="编辑凭证"
                action="edit"
                disabled={busy}
                onClick={onEdit}
              />
              <CredentialIconAction
                icon="trash"
                label="删除凭证"
                action="delete"
                tone="danger"
                disabled={busy}
                onClick={() => setConfirming(true)}
              />
            </>
          )}
        </div>
      </div>

      {credential.autoPaused ? (
        <div className="break-words pl-8 text-xs" style={{ color: 'var(--mt-warn)' }}>
          已自动暂停
          {credential.pauseReason ? ` · ${credential.pauseReason}` : ''}
        </div>
      ) : null}
      {testResult ? (
        <div className="pl-8">
          <TestResultLine result={testResult} />
        </div>
      ) : null}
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
  onReorder,
}: Props) {
  const { palette } = useTheme()
  const rowRefs = useRef<Array<HTMLLIElement | null>>([])
  const dragRef = useRef<ActiveDragState | null>(null)
  const [dragView, setDragView] = useState<ActiveDragState | null>(null)

  const credentialsRef = useRef(credentials)
  credentialsRef.current = credentials
  const onReorderRef = useRef(onReorder)
  onReorderRef.current = onReorder

  useEffect(() => {
    const handlePointerMove = (event: globalThis.PointerEvent | MouseEvent) => {
      const state = dragRef.current
      if (!state) return
      const pointerId = 'pointerId' in event ? event.pointerId : 1
      if (pointerId !== state.pointerId) return

      const rawDeltaY = event.clientY - state.startY
      if (!state.active && Math.abs(rawDeltaY) < DRAG_THRESHOLD_PX) {
        return
      }
      const nextTarget = computeTargetIndex(state.snapshots, state.fromIndex, rawDeltaY)
      const clampedDelta = clampDragOffset(state.snapshots, state.fromIndex, rawDeltaY)
      const updated: ActiveDragState = {
        ...state,
        active: true,
        deltaY: clampedDelta,
        targetIndex: nextTarget,
      }
      dragRef.current = updated
      setDragView(updated)
    }

    const finishDrag = (event: globalThis.PointerEvent | MouseEvent, cancelled: boolean) => {
      const state = dragRef.current
      if (!state) return
      const pointerId = 'pointerId' in event ? event.pointerId : 1
      if (pointerId !== state.pointerId) return

      dragRef.current = null
      setDragView(null)

      if (cancelled || !state.active || state.targetIndex === state.fromIndex) {
        return
      }
      const current = credentialsRef.current
      const reordered = moveCredentialToIndex(current, state.fromIndex, state.targetIndex)
      if (!reordered) return
      onReorderRef.current(reordered.map((item) => item.id))
    }

    const onMoveEvent = (event: Event) => handlePointerMove(event as globalThis.PointerEvent)
    const onUpEvent = (event: Event) => finishDrag(event as globalThis.PointerEvent, false)
    const onCancelEvent = (event: Event) => finishDrag(event as globalThis.PointerEvent, true)
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && dragRef.current) {
        dragRef.current = null
        setDragView(null)
      }
    }

    window.addEventListener('pointermove', onMoveEvent)
    window.addEventListener('pointerup', onUpEvent)
    window.addEventListener('pointercancel', onCancelEvent)
    window.addEventListener('keydown', onKeyDown)
    return () => {
      window.removeEventListener('pointermove', onMoveEvent)
      window.removeEventListener('pointerup', onUpEvent)
      window.removeEventListener('pointercancel', onCancelEvent)
      window.removeEventListener('keydown', onKeyDown)
    }
  }, [])

  const startDrag = (
    event: ReactPointerEvent<HTMLElement>,
    index: number,
    fromHandle: boolean,
  ) => {
    if (busy || credentials.length < 2) return
    if (event.pointerType === 'mouse' && event.button !== 0) return

    if (fromHandle && event.currentTarget.setPointerCapture) {
      try {
        event.currentTarget.setPointerCapture(event.pointerId)
      } catch {
        // Ignore synthetic events in unit tests.
      }
    }

    const snapshots: RowSnapshot[] = credentials.map((_, idx) => {
      const el = rowRefs.current[idx]
      if (!el) {
        const fallbackTop = idx * 80
        return { top: fallbackTop, bottom: fallbackTop + 70, height: 70, midY: fallbackTop + 35 }
      }
      const rect = el.getBoundingClientRect()
      const height = rect.height > 0 ? rect.height : 70
      const top = rect.top || idx * (height + ROW_GAP_PX)
      return {
        top,
        bottom: top + height,
        height,
        midY: top + height / 2,
      }
    })

    const originHeight = snapshots[index]?.height ?? 70
    const nextPitch =
      snapshots[index + 1] && snapshots[index]
        ? Math.max(originHeight + ROW_GAP_PX, snapshots[index + 1].top - snapshots[index].top)
        : originHeight + ROW_GAP_PX

    const session: ActiveDragState = {
      pointerId: event.pointerId || 1,
      fromIndex: index,
      targetIndex: index,
      startY: event.clientY,
      deltaY: 0,
      rowPitch: nextPitch,
      snapshots,
      active: false,
    }
    dragRef.current = session
  }

  if (loading) {
    return (
      <p className="text-xs" style={{ color: palette.sub }}>
        读取中
      </p>
    )
  }

  if (credentials.length === 0) {
    return (
      <div
        className="surface-card flex items-center justify-between gap-3 rounded-2xl border border-line p-4"
        style={{ background: palette.card }}
      >
        <span className="text-xs" style={{ color: palette.sub }}>
          暂无凭证
        </span>
        <ActionButton tone="accent" onClick={onCreate}>
          + 新增
        </ActionButton>
      </div>
    )
  }

  const canDrag = !busy && credentials.length > 1
  const activeDrag = dragView && dragView.active ? dragView : null

  return (
    <section className="min-w-0">
      <ul className="space-y-2.5" aria-label="凭证列表（支持整卡拖拽排序）">
        {credentials.map((credential, index) => {
          const isDragged = activeDrag?.fromIndex === index
          let displaceY = 0
          if (activeDrag && !isDragged) {
            if (
              activeDrag.fromIndex < activeDrag.targetIndex &&
              index > activeDrag.fromIndex &&
              index <= activeDrag.targetIndex
            ) {
              displaceY = -activeDrag.rowPitch
            } else if (
              activeDrag.fromIndex > activeDrag.targetIndex &&
              index >= activeDrag.targetIndex &&
              index < activeDrag.fromIndex
            ) {
              displaceY = activeDrag.rowPitch
            }
          }

          return (
            <CredentialRow
              key={credential.id}
              credential={credential}
              index={index}
              total={credentials.length}
              busy={busy}
              canDrag={canDrag}
              isDragged={Boolean(isDragged)}
              dragOffsetY={isDragged && activeDrag ? activeDrag.deltaY : 0}
              displaceY={displaceY}
              draggingActive={Boolean(activeDrag)}
              testResult={testResults[credential.id]}
              fetchedAt={fetchedAtById[credential.id]}
              account={accountById[credential.id]}
              rowRef={(el) => {
                rowRefs.current[index] = el
              }}
              onStartDrag={startDrag}
              onEdit={() => onEdit(credential)}
              onDelete={() => onDelete(credential.id)}
              onToggle={() => onToggle(credential)}
              onTest={() => onTest(credential.id)}
              onKeyboardMove={(targetIndex) => {
                const reordered = moveCredentialToIndex(credentials, index, targetIndex)
                if (reordered) onReorder(reordered.map((item) => item.id))
              }}
            />
          )
        })}
      </ul>
    </section>
  )
}
