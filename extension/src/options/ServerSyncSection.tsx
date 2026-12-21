import { useEffect, useRef, useState, type CSSProperties } from 'react'
import type { RuntimeStateHook } from '../ui/hooks/useRuntimeState'
import { Segmented } from '../ui/components/Segmented'
import { ToggleSwitch } from '../ui/components/ToggleSwitch'
import { sendBackgroundMessage } from '../domain/messages'
import { originPatternFor } from '../domain/metadata'
import {
  SERVER_SYNC_MESSAGES,
  normalizeServerSyncUsername,
  parseServerSyncAddress,
  serverSyncProviderDisplayName,
  type ServerSyncApplyResult,
  type ServerSyncMode,
  type ServerSyncPreviewAction,
  type ServerSyncPreviewPlan,
  type ServerSyncPreviewResult,
  type ServerSyncPushAction,
  type ServerSyncPushApplyResult,
  type ServerSyncPushPlan,
  type ServerSyncPushPreviewResult,
} from '../domain/serverSync'
import type { ProviderID } from '../domain/types'
import {
  clearServerSyncConnection,
  loadLastServerSyncConnection,
  loadRememberedServerSyncPassword,
  removeRememberedServerSyncPassword,
  saveLastServerSyncConnection,
  saveRememberedServerSyncPassword,
} from '../storage/serverSyncStore'
import { secretVault } from '../storage/secretVault'

type Phase = 'form' | 'connecting' | 'preview' | 'completed'

export type ServerSyncDirection = 'pull' | 'push'

const DIRECTION_OPTIONS: Array<{ value: ServerSyncDirection; label: string }> = [
  { value: 'pull', label: '从服务器拉取' },
  { value: 'push', label: '推送到服务器' },
]

const MODE_TITLES: Record<ServerSyncMode, string> = {
  merge: '增量合并',
  overwrite: '覆盖本地',
}

const MODE_SUBTITLES: Record<ServerSyncMode, string> = {
  merge: '按凭证 ID 更新或新增，保留本地独有凭证',
  overwrite: '以服务端凭证集合整体替换本地，删除本地独有凭证',
}

const PUSH_MODE_TITLES: Record<ServerSyncMode, string> = {
  merge: '增量合并',
  overwrite: '覆盖服务端',
}

const PUSH_MODE_SUBTITLES: Record<ServerSyncMode, string> = {
  merge: '按凭证 ID 新增或更新服务端凭证，保留服务端独有凭证',
  overwrite: '以本机凭证集合整体替换服务端，删除服务端独有凭证',
}

const ACTION_TITLES: Record<ServerSyncPreviewAction, string> = {
  add: '新增',
  update: '更新',
  skipConflict: '冲突跳过',
  skipDuplicate: '重复跳过',
}

const PUSH_ACTION_TITLES: Record<ServerSyncPushAction, string> = {
  add: '新增',
  update: '更新',
  skipConflict: '冲突跳过',
  skipDuplicate: '重复跳过',
  skipUnavailable: '无法读取跳过',
}

type Tone = 'ok' | 'info' | 'warn' | 'neutral' | 'crit'

const TONE_STYLES: Record<Tone, CSSProperties> = {
  ok: { background: 'var(--mt-ok-soft)', color: 'var(--mt-ok)' },
  info: { background: 'var(--mt-accent-soft)', color: 'var(--mt-accent)' },
  warn: { background: 'var(--mt-warn-soft)', color: 'var(--mt-warn)' },
  crit: { background: 'var(--mt-crit-soft)', color: 'var(--mt-crit)' },
  neutral: { background: 'var(--mt-tile)', color: 'var(--mt-sub)' },
}

const WARNING_BOX: CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 3,
  border: '1px solid var(--mt-warn)',
  background: 'var(--mt-warn-soft)',
  color: 'var(--mt-ink)',
  borderRadius: 8,
  padding: '8px 10px',
  fontSize: 12,
  lineHeight: 1.45,
}

const INFO_BOX: CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
  gap: 3,
  border: '1px solid var(--mt-accent)',
  background: 'var(--mt-accent-soft)',
  color: 'var(--mt-ink)',
  borderRadius: 8,
  padding: '8px 10px',
  fontSize: 12,
  lineHeight: 1.45,
}

const OVERLAY_STYLE: CSSProperties = {
  position: 'fixed',
  inset: 0,
  background: 'rgba(17, 19, 24, 0.38)',
  display: 'flex',
  alignItems: 'center',
  justifyContent: 'center',
  zIndex: 1000,
  padding: 20,
}

const DIALOG_STYLE: CSSProperties = {
  width: 420,
  maxWidth: '100%',
  background: 'var(--mt-card)',
  color: 'var(--mt-ink)',
  border: '1px solid var(--mt-border-strong)',
  borderRadius: 12,
  boxShadow: 'var(--mt-float-shadow)',
  padding: 18,
  display: 'flex',
  flexDirection: 'column',
  gap: 12,
}

export function overwriteWarningMessage(plan: ServerSyncPreviewPlan): string {
  const items = plan.items.length
  const localOnly = plan.localOnly.length
  if (items === 0) {
    if (localOnly === 0) {
      return '服务端没有凭证，本地也没有凭证，覆盖后本地凭证列表保持为空。'
    }
    return `服务端没有凭证，覆盖后将删除本地全部 ${localOnly} 条凭证，本地凭证列表会变为空。此操作无法撤销。`
  }
  if (localOnly === 0) {
    return `将以服务端的 ${items} 条凭证整体替换本地凭证，本地没有独有的凭证会被删除。此操作无法撤销。`
  }
  return `将删除本机独有的 ${localOnly} 条凭证，并以服务端的 ${items} 条凭证整体替换本地。此操作无法撤销。`
}

export function overwriteConfirmationMessage(plan: ServerSyncPreviewPlan): string {
  const items = plan.items.length
  const localOnly = plan.localOnly.length
  if (items === 0) {
    if (localOnly === 0) return '服务端没有凭证，本地凭证列表将保持为空。'
    return `服务端没有凭证，将删除本地全部 ${localOnly} 条凭证。此操作无法撤销。`
  }
  return `将删除本地独有的 ${localOnly} 条凭证，并导入服务端 ${items} 条凭证。此操作无法撤销。`
}

export function pushOverwriteWarningMessage(plan: ServerSyncPushPlan): string {
  const uploadTotal = plan.counts.uploadTotal
  if (uploadTotal === 0) {
    return '本机没有可推送的凭证，无法覆盖服务端。'
  }
  if (plan.serverOnly.length === 0) {
    return `将用本机的 ${uploadTotal} 条凭证整体替换服务端凭证，服务端没有独有的凭证会被删除。此操作无法撤销。`
  }
  return `将删除服务端独有的 ${plan.serverOnly.length} 条凭证，并以本机的 ${uploadTotal} 条凭证整体替换服务端。此操作无法撤销。`
}

export function pushOverwriteConfirmationMessage(plan: ServerSyncPushPlan): string {
  const uploadTotal = plan.counts.uploadTotal
  if (plan.serverOnly.length === 0) {
    return `将用本机的 ${uploadTotal} 条凭证整体替换服务端凭证。此操作无法撤销。`
  }
  return `将删除服务端独有的 ${plan.serverOnly.length} 条凭证，并推送本机 ${uploadTotal} 条凭证。此操作无法撤销。`
}

function actionTone(action: ServerSyncPreviewAction): Tone {
  if (action === 'add') return 'ok'
  if (action === 'update') return 'info'
  return 'warn'
}

function pushActionTone(action: ServerSyncPushAction): Tone {
  if (action === 'add') return 'ok'
  if (action === 'update') return 'info'
  return 'warn'
}

function pushCredentialSubtitle(providerId: ProviderID, suffix: string): string {
  const provider = serverSyncProviderDisplayName(providerId)
  return suffix ? `${provider} · 尾号 ${suffix}` : provider
}

function StatPill({ label, tone }: { label: string; tone: Tone }) {
  return (
    <span
      style={{
        display: 'inline-flex',
        alignItems: 'center',
        padding: '2px 8px',
        borderRadius: 999,
        fontSize: 11.5,
        fontWeight: 500,
        whiteSpace: 'nowrap',
        ...TONE_STYLES[tone],
      }}
    >
      {label}
    </span>
  )
}

function ErrorBox({ message }: { message: string }) {
  return (
    <div
      role="alert"
      style={{
        border: '1px solid var(--mt-crit)',
        background: 'var(--mt-crit-soft)',
        color: 'var(--mt-crit)',
        borderRadius: 8,
        padding: '8px 10px',
        fontSize: 12,
        lineHeight: 1.45,
      }}
    >
      {message}
    </div>
  )
}

function pushNoPushableMessage(plan: ServerSyncPushPlan): string {
  const counts = plan.counts
  if (counts.skippedUnavailable > 0) {
    return counts.skippedDuplicate > 0
      ? '本机凭证均已在服务端存在同密钥凭证或无法读取密钥，没有需要推送的凭证。'
      : '本机凭证密钥无法读取，没有需要推送的凭证，请重新保存凭证后再试。'
  }
  if (counts.skippedDuplicate > 0) {
    return '本机凭证均已在服务端存在同密钥凭证，没有需要推送的凭证。'
  }
  return '本机没有可推送的凭证，请先添加凭证后再试。'
}

function serverSyncResponseMessage(
  response: { error?: string; code?: string },
  fallback: string,
): string {
  if (response.error) return response.error
  switch (response.code) {
    case 'invalid_password':
      return SERVER_SYNC_MESSAGES.invalidPassword
    case 'username_required':
      return SERVER_SYNC_MESSAGES.usernameRequired
    case 'account_disabled':
      return SERVER_SYNC_MESSAGES.accountDisabled
    default:
      return fallback
  }
}

export function ServerPushPreviewPanel({
  preview,
  plan,
  mode,
  error,
  applying,
  confirmOverwrite,
  onModeChange,
  onReturnToForm,
  onApplyClick,
  onApply,
  onCancelConfirm,
}: {
  preview: ServerSyncPushPreviewResult
  plan: ServerSyncPushPlan
  mode: ServerSyncMode
  error: string
  applying: boolean
  confirmOverwrite: boolean
  onModeChange: (mode: ServerSyncMode) => void
  onReturnToForm: () => void
  onApplyClick: () => void
  onApply: () => void
  onCancelConfirm: () => void
}) {
  const counts = plan.counts
  return (
    <>
      <div style={INFO_BOX} role="note">
        <strong style={{ color: 'var(--mt-accent)' }}>仅推送凭证</strong>
        <span>推送只写服务端凭证，不改服务端偏好设置；上传文档的偏好设置会原样使用服务端当前值。</span>
      </div>

      <div
        className="mt-inline"
        style={{ justifyContent: 'space-between', alignItems: 'flex-start', gap: 12, width: '100%' }}
      >
        <div>
          <div style={{ fontSize: 12.5, fontWeight: 600, color: 'var(--mt-ink)' }}>推送方式</div>
          <span className="mt-field-hint">增量合并只新增或更新服务端凭证，覆盖服务端会删除服务端独有凭证。</span>
        </div>
        <Segmented
          ariaLabel="推送模式"
          value={mode}
          options={[
            { value: 'merge', label: PUSH_MODE_TITLES.merge },
            { value: 'overwrite', label: PUSH_MODE_TITLES.overwrite },
          ]}
          onChange={onModeChange}
        />
      </div>

      <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 6 }}>
        <span className="mt-field-hint" style={{ marginRight: 4 }}>
          服务端：{preview.address}，将上传 {counts.uploadTotal} 条凭证，推送后服务端共{' '}
          {counts.resultingServerTotal} 条
        </span>
        <StatPill label={`新增 ${counts.added}`} tone="ok" />
        <StatPill label={`更新 ${counts.updated}`} tone="info" />
        <StatPill label={`冲突跳过 ${counts.skippedConflict}`} tone="warn" />
        <StatPill label={`重复跳过 ${counts.skippedDuplicate}`} tone="warn" />
        {counts.skippedUnavailable > 0 && (
          <StatPill label={`无法读取跳过 ${counts.skippedUnavailable}`} tone="warn" />
        )}
        {plan.mode === 'overwrite' ? (
          <StatPill label={`服务端将删除 ${counts.removed}`} tone="crit" />
        ) : (
          <StatPill label={`服务端独有保留 ${counts.serverOnly}`} tone="neutral" />
        )}
      </div>

      <div>
        <div style={{ fontSize: 12.5, fontWeight: 600, color: 'var(--mt-ink)' }}>推送明细</div>
        <span className="mt-field-hint">按服务端预览列出；跳过项不会写入服务端。</span>
        {plan.items.length === 0 ? (
          <div className="mt-field-hint" style={{ marginTop: 6 }}>
            没有可推送的凭证。
          </div>
        ) : (
          <div
            style={{
              marginTop: 6,
              border: '1px solid var(--mt-border)',
              borderRadius: 10,
              padding: '2px 10px',
              display: 'flex',
              flexDirection: 'column',
            }}
          >
            {plan.items.map((item, index) => (
              <div
                key={`${item.id}-${item.action}`}
                style={{
                  display: 'flex',
                  justifyContent: 'space-between',
                  alignItems: 'flex-start',
                  gap: 10,
                  padding: '7px 0',
                  borderTop: index > 0 ? '1px solid var(--mt-border)' : undefined,
                }}
              >
                <div style={{ display: 'flex', flexDirection: 'column', gap: 2, minWidth: 0 }}>
                  <span style={{ fontSize: 12, fontWeight: 500, color: 'var(--mt-ink)' }}>
                    {item.name}
                  </span>
                  <span className="mt-field-hint">
                    {pushCredentialSubtitle(item.providerId, item.keySuffix)}
                  </span>
                </div>
                <div
                  style={{
                    display: 'flex',
                    flexDirection: 'column',
                    alignItems: 'flex-end',
                    gap: 2,
                    maxWidth: 300,
                    textAlign: 'right',
                  }}
                >
                  <StatPill label={PUSH_ACTION_TITLES[item.action]} tone={pushActionTone(item.action)} />
                  {item.reason && <span className="mt-field-hint">{item.reason}</span>}
                </div>
              </div>
            ))}
          </div>
        )}
      </div>

      {!plan.canApply && (
        <div style={INFO_BOX} role="note">
          <strong style={{ color: 'var(--mt-accent)' }}>无需推送</strong>
          <span>{pushNoPushableMessage(plan)}</span>
        </div>
      )}

      {plan.mode === 'overwrite' && (
        <div style={WARNING_BOX} role="note">
          <strong style={{ color: 'var(--mt-warn)' }}>覆盖服务端为破坏性操作</strong>
          <span>{pushOverwriteWarningMessage(plan)}</span>
        </div>
      )}

      {(plan.mode === 'overwrite' || plan.serverOnly.length > 0) && (
        <div>
          <div style={{ fontSize: 12.5, fontWeight: 600, color: 'var(--mt-ink)', marginBottom: 4 }}>
            {plan.mode === 'overwrite'
              ? `服务端将删除的凭证（${plan.serverOnly.length}）`
              : `服务端独有保留的凭证（${plan.serverOnly.length}）`}
          </div>
          {plan.serverOnly.length === 0 ? (
            <span className="mt-field-hint">服务端没有独有凭证。</span>
          ) : (
            <div
              style={{
                border: '1px solid var(--mt-border)',
                borderRadius: 10,
                padding: '2px 10px',
                display: 'flex',
                flexDirection: 'column',
              }}
            >
              {plan.serverOnly.map((item, index) => (
                <div
                  key={item.id}
                  style={{
                    display: 'flex',
                    justifyContent: 'space-between',
                    alignItems: 'center',
                    gap: 10,
                    padding: '7px 0',
                    borderTop: index > 0 ? '1px solid var(--mt-border)' : undefined,
                  }}
                >
                  <span style={{ fontSize: 12, fontWeight: 500, color: 'var(--mt-ink)' }}>
                    {item.name}
                  </span>
                  <span className="mt-field-hint">
                    {pushCredentialSubtitle(item.providerId, item.keySuffix)}
                  </span>
                </div>
              ))}
            </div>
          )}
        </div>
      )}

      {preview.warnings.length > 0 && (
        <span className="mt-field-hint">{preview.warnings.join('；')}</span>
      )}

      {error && <ErrorBox message={error} />}

      <div
        className="mt-drawer-actions"
        style={{ justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap' }}
      >
        <span className="mt-field-hint">{PUSH_MODE_SUBTITLES[mode]}</span>
        <div className="mt-inline">
          <button
            type="button"
            className="mt-btn mt-btn-sm"
            onClick={onReturnToForm}
            disabled={applying}
          >
            更换服务器
          </button>
          <button
            type="button"
            className="mt-btn mt-btn-primary mt-btn-sm"
            aria-label="应用服务器推送"
            onClick={onApplyClick}
            disabled={applying || !plan.canApply}
          >
            {applying ? '正在推送到服务端…' : '应用'}
          </button>
        </div>
      </div>

      {confirmOverwrite && plan.mode === 'overwrite' && (
        <div role="alertdialog" aria-modal="true" aria-label="确定覆盖服务端凭证？" style={OVERLAY_STYLE}>
          <div style={DIALOG_STYLE}>
            <div style={{ fontSize: 14, fontWeight: 600, color: 'var(--mt-ink)' }}>
              确定覆盖服务端凭证？
            </div>
            <p style={{ margin: 0, fontSize: 12, lineHeight: 1.5, color: 'var(--mt-sub)' }}>
              {pushOverwriteConfirmationMessage(plan)}
            </p>
            <div className="mt-drawer-actions">
              <button
                type="button"
                className="mt-btn mt-btn-sm"
                onClick={onCancelConfirm}
                disabled={applying}
              >
                取消
              </button>
              <button
                type="button"
                className="mt-btn mt-btn-sm"
                style={{
                  background: 'var(--mt-crit)',
                  borderColor: 'var(--mt-crit)',
                  color: '#fff',
                }}
                onClick={onApply}
                disabled={applying || !plan.canApply}
              >
                覆盖服务端并推送 {counts.uploadTotal} 条
              </button>
            </div>
          </div>
        </div>
      )}
    </>
  )
}

export function ServerPushCompletedPanel({
  result,
  onClose,
}: {
  result: ServerSyncPushApplyResult | null
  onClose: () => void
}) {
  return (
    <>
      <div className="mt-test-ok" role="status">
        {result?.summary || '推送到服务器完成。'}
      </div>
      {result && (
        <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 6 }}>
          <StatPill label={`新增 ${result.added}`} tone="ok" />
          <StatPill label={`更新 ${result.updated}`} tone="info" />
          <StatPill label={`冲突跳过 ${result.skippedConflict}`} tone="warn" />
          <StatPill label={`重复跳过 ${result.skippedDuplicate}`} tone="warn" />
          {result.skippedUnavailable > 0 && (
            <StatPill label={`无法读取跳过 ${result.skippedUnavailable}`} tone="warn" />
          )}
          {result.mode === 'overwrite' && (
            <StatPill label={`服务端删除 ${result.removed}`} tone="crit" />
          )}
        </div>
      )}
      {result && result.warnings.length > 0 && (
        <span className="mt-field-hint">{result.warnings.join('；')}</span>
      )}
      <span className="mt-field-hint">推送只写服务端凭证，未改动服务端偏好设置。</span>
      <div className="mt-drawer-actions">
        <button type="button" className="mt-btn mt-btn-primary mt-btn-sm" onClick={onClose}>
          完成
        </button>
      </div>
    </>
  )
}

export function ServerSyncSection({
  hook,
  onClose,
  initialDirection = 'pull',
}: {
  hook: RuntimeStateHook
  onClose: () => void
  /** Test/static-render hook; production always opens on pull. */
  initialDirection?: ServerSyncDirection
}) {
  const { reload } = hook
  const [direction, setDirection] = useState<ServerSyncDirection>(initialDirection)
  const [address, setAddress] = useState('')
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [rememberPassword, setRememberPassword] = useState(false)
  const [associatedAddress, setAssociatedAddress] = useState<string | null>(null)
  const [associatedUsername, setAssociatedUsername] = useState<string | null>(null)
  const [phase, setPhase] = useState<Phase>('form')
  const [mode, setMode] = useState<ServerSyncMode>('merge')
  const [preview, setPreview] = useState<ServerSyncPreviewResult | null>(null)
  const [pushPreview, setPushPreview] = useState<ServerSyncPushPreviewResult | null>(null)
  const [error, setError] = useState('')
  const [applying, setApplying] = useState(false)
  const [confirmOverwrite, setConfirmOverwrite] = useState(false)
  const [result, setResult] = useState<ServerSyncApplyResult | null>(null)
  const [pushResult, setPushResult] = useState<ServerSyncPushApplyResult | null>(null)

  const mountedRef = useRef(true)
  const requestSeq = useRef(0)
  const passwordLookupSeq = useRef(0)
  const autoConnectStarted = useRef(false)
  const usernameInputRef = useRef<HTMLInputElement>(null)

  function focusUsernameInput(): void {
    if (typeof setTimeout === 'function') {
      setTimeout(() => usernameInputRef.current?.focus(), 0)
    }
  }

  async function startConnect(
    nextDirection: ServerSyncDirection,
    canonicalAddress: string,
    accountInput: string,
    secret: string,
    options: { automatic: boolean; remember: boolean },
  ): Promise<void> {
    const seq = requestSeq.current + 1
    requestSeq.current = seq
    const account = normalizeServerSyncUsername(accountInput)
    const usernameField = account ? { username: account } : {}
    setPhase('connecting')
    setError('')
    setPreview(null)
    setResult(null)
    setPushPreview(null)
    setPushResult(null)
    setConfirmOverwrite(false)

    const response =
      nextDirection === 'pull'
        ? await sendBackgroundMessage<ServerSyncPreviewResult>({
            type: 'serverSyncPreview',
            baseUrl: canonicalAddress,
            password: secret,
            ...usernameField,
          })
        : await sendBackgroundMessage<ServerSyncPushPreviewResult>({
            type: 'serverSyncPushPreview',
            baseUrl: canonicalAddress,
            password: secret,
            ...usernameField,
          })
    if (!mountedRef.current || seq !== requestSeq.current) return

    if (!response.ok) {
      const code = response.code
      if (options.automatic && code === 'invalid_password') {
        await removeRememberedServerSyncPassword(canonicalAddress, account)
        if (!mountedRef.current || seq !== requestSeq.current) return
        setPassword('')
        setRememberPassword(false)
      }
      if (code === 'username_required') focusUsernameInput()
      setError(serverSyncResponseMessage(response, '连接服务端失败，请稍后重试'))
      setPhase('form')
      return
    }

    const data = response.data
    const canonical = data.address || canonicalAddress
    try {
      await saveLastServerSyncConnection(canonical, account)
      if (options.remember) {
        await saveRememberedServerSyncPassword(canonical, secret, secretVault, account)
      } else {
        await removeRememberedServerSyncPassword(canonical, account)
      }
    } catch {
      // Remembering the connection is best-effort and never fails the preview.
    }
    if (!mountedRef.current || seq !== requestSeq.current) return
    setAssociatedAddress(canonical)
    setAssociatedUsername(account.toLowerCase())
    setMode('merge')
    if (nextDirection === 'pull') {
      setPreview(data as ServerSyncPreviewResult)
      setPushPreview(null)
    } else {
      setPushPreview(data as ServerSyncPushPreviewResult)
      setPreview(null)
    }
    setError('')
    setPhase('preview')
  }

  useEffect(() => {
    mountedRef.current = true
    let cancelled = false
    const restore = async () => {
      const last = await loadLastServerSyncConnection()
      if (cancelled || !mountedRef.current) return
      if (autoConnectStarted.current) return
      autoConnectStarted.current = true
      if (!last) return
      setAddress(last.address)
      setUsername(last.username)
      setAssociatedAddress(last.address)
      setAssociatedUsername(normalizeServerSyncUsername(last.username).toLowerCase())
      const saved = await loadRememberedServerSyncPassword(last.address, secretVault, last.username)
      if (cancelled || !mountedRef.current || !saved) return
      setPassword(saved)
      setRememberPassword(true)
      await startConnect('pull', last.address, last.username, saved, {
        automatic: true,
        remember: true,
      })
    }
    void restore()
    return () => {
      cancelled = true
      mountedRef.current = false
      requestSeq.current += 1
      passwordLookupSeq.current += 1
    }
    // Restore once when the panel opens; startConnect only touches refs/setters.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  async function handleManualConnect(): Promise<void> {
    let canonical: string
    try {
      canonical = parseServerSyncAddress(address).canonicalString
    } catch {
      setError(SERVER_SYNC_MESSAGES.invalidAddress)
      return
    }
    const secret = password
    if (!secret) {
      setError('请输入密码')
      return
    }
    const account = normalizeServerSyncUsername(username)
    const pattern = originPatternFor(canonical)
    if (pattern && typeof chrome !== 'undefined' && chrome.permissions?.request) {
      let granted = false
      try {
        granted = await chrome.permissions.request({ origins: [pattern] })
      } catch {
        granted = false
      }
      if (!granted) {
        setError(SERVER_SYNC_MESSAGES.hostPermission)
        return
      }
    }
    if (!mountedRef.current) return
    setAssociatedAddress(canonical)
    setAssociatedUsername(account.toLowerCase())
    await startConnect(direction, canonical, account, secret, {
      automatic: false,
      remember: rememberPassword,
    })
  }

  function lookupPasswordFor(canonical: string, accountInput: string): void {
    const account = normalizeServerSyncUsername(accountInput)
    setAssociatedAddress(canonical)
    setAssociatedUsername(account.toLowerCase())
    const seq = passwordLookupSeq.current + 1
    passwordLookupSeq.current = seq
    void loadRememberedServerSyncPassword(canonical, secretVault, account).then((saved) => {
      if (!mountedRef.current || seq !== passwordLookupSeq.current) return
      if (saved) {
        setPassword(saved)
        setRememberPassword(true)
      } else {
        setPassword('')
        setRememberPassword(false)
      }
    })
  }

  function handleAddressInput(next: string): void {
    setAddress(next)
    setError('')
    const trimmed = next.trim()
    if (!trimmed) {
      passwordLookupSeq.current += 1
      const previous = associatedAddress
      const previousUsername = associatedUsername ?? ''
      setAssociatedAddress(null)
      setAssociatedUsername(null)
      setPassword('')
      setRememberPassword(false)
      void clearServerSyncConnection(previous, previousUsername)
      return
    }
    let canonical: string
    try {
      canonical = parseServerSyncAddress(next).canonicalString
    } catch {
      // Incomplete/invalid input: keep what the user typed and stored records.
      return
    }
    const account = normalizeServerSyncUsername(username).toLowerCase()
    if (canonical === associatedAddress && account === (associatedUsername ?? '')) return
    lookupPasswordFor(canonical, username)
  }

  function handleUsernameInput(next: string): void {
    setUsername(next)
    setError('')
    const account = normalizeServerSyncUsername(next).toLowerCase()
    if (!associatedAddress) return
    if (account === (associatedUsername ?? '')) return
    lookupPasswordFor(associatedAddress, next)
  }

  function handleRememberToggle(enabled: boolean): void {
    setRememberPassword(enabled)
    if (enabled) return
    let target = associatedAddress
    if (!target) {
      try {
        target = parseServerSyncAddress(address).canonicalString
      } catch {
        target = null
      }
    }
    if (target) {
      const account = associatedAddress ? (associatedUsername ?? '') : username
      void removeRememberedServerSyncPassword(target, account)
    }
  }

  function handleDirectionChange(nextDirection: ServerSyncDirection): void {
    if (nextDirection === direction) return
    requestSeq.current += 1
    setDirection(nextDirection)
    setPhase('form')
    setError('')
    setPreview(null)
    setResult(null)
    setPushPreview(null)
    setPushResult(null)
    setConfirmOverwrite(false)
    setApplying(false)
    if (autoConnectStarted.current && rememberPassword && password && associatedAddress) {
      void startConnect(nextDirection, associatedAddress, username, password, {
        automatic: true,
        remember: true,
      })
    }
  }

  function handleReturnToForm(): void {
    requestSeq.current += 1
    setPhase('form')
    setError('')
    setPreview(null)
    setResult(null)
    setPushPreview(null)
    setPushResult(null)
    setConfirmOverwrite(false)
    setApplying(false)
  }

  async function handlePushApply(): Promise<void> {
    if (!pushPreview || applying) return
    const seq = requestSeq.current
    const account = normalizeServerSyncUsername(username)
    const usernameField = account ? { username: account } : {}
    setConfirmOverwrite(false)
    setApplying(true)
    setError('')
    const activePreview = pushPreview
    const response = await sendBackgroundMessage<ServerSyncPushApplyResult>({
      type: 'serverSyncPushApply',
      baseUrl: activePreview.address,
      password,
      ...usernameField,
      mode,
    })
    if (!mountedRef.current || seq !== requestSeq.current) return
    setApplying(false)
    if (!response.ok) {
      if (response.code === 'invalid_password') {
        await removeRememberedServerSyncPassword(activePreview.address, account)
        if (!mountedRef.current || seq !== requestSeq.current) return
        setRememberPassword(false)
        setPassword('')
      }
      if (
        response.code === 'invalid_password' ||
        response.code === 'username_required' ||
        response.code === 'account_disabled'
      ) {
        setPushPreview(null)
        setConfirmOverwrite(false)
        setPhase('form')
        if (response.code === 'username_required') focusUsernameInput()
      }
      setError(serverSyncResponseMessage(response, '推送到服务器失败，请稍后重试'))
      return
    }
    const applied = response.data
    setPushResult(applied)
    setPushPreview(null)
    setConfirmOverwrite(false)
    setPassword('')
    setPhase('completed')
    try {
      await saveLastServerSyncConnection(applied.address || activePreview.address, account)
    } catch {
      // Address memory is best-effort; the push already applied.
    }
    await reload()
  }

  async function handleApply(): Promise<void> {
    if (direction === 'push') {
      await handlePushApply()
      return
    }
    if (!preview || applying) return
    const account = normalizeServerSyncUsername(username)
    const usernameField = account ? { username: account } : {}
    setConfirmOverwrite(false)
    setApplying(true)
    setError('')
    const activePreview = preview
    const response = await sendBackgroundMessage<ServerSyncApplyResult>({
      type: 'serverSyncApply',
      baseUrl: activePreview.address,
      password,
      ...usernameField,
      mode,
    })
    if (!mountedRef.current) return
    setApplying(false)
    if (!response.ok) {
      if (response.code === 'invalid_password') {
        await removeRememberedServerSyncPassword(activePreview.address, account)
        if (!mountedRef.current) return
        setRememberPassword(false)
        setPassword('')
      }
      if (
        response.code === 'invalid_password' ||
        response.code === 'username_required' ||
        response.code === 'account_disabled'
      ) {
        setPreview(null)
        setConfirmOverwrite(false)
        setPhase('form')
        if (response.code === 'username_required') focusUsernameInput()
      }
      setError(serverSyncResponseMessage(response, '应用同步失败，请稍后重试'))
      return
    }
    const applied = response.data
    setResult(applied)
    setPreview(null)
    setConfirmOverwrite(false)
    setPassword('')
    setPhase('completed')
    try {
      await saveLastServerSyncConnection(applied.address || activePreview.address, account)
    } catch {
      // Address memory is best-effort; the sync already applied.
    }
    await reload()
  }

  function handleApplyClick(): void {
    if (applying) return
    if (direction === 'push') {
      if (!pushPreview) return
      if (mode === 'overwrite') {
        setConfirmOverwrite(true)
        return
      }
      void handleApply()
      return
    }
    if (!preview) return
    if (mode === 'overwrite') {
      setConfirmOverwrite(true)
      return
    }
    void handleApply()
  }

  const plan: ServerSyncPreviewPlan | null = preview ? preview[mode] : null
  const pushPlan: ServerSyncPushPlan | null = pushPreview ? pushPreview[mode] : null
  const usesPlainHTTP = (() => {
    const trimmed = address.trim()
    if (!trimmed) return false
    try {
      return parseServerSyncAddress(trimmed).isPlainHTTP
    } catch {
      return trimmed.toLowerCase().startsWith('http://')
    }
  })()

  const directionControl = (
    <div
      className="mt-inline"
      style={{ justifyContent: 'space-between', alignItems: 'center', gap: 12, width: '100%' }}
    >
      <div style={{ minWidth: 0 }}>
        <div style={{ fontSize: 12.5, fontWeight: 600, color: 'var(--mt-ink)' }}>同步方向</div>
        <span className="mt-field-hint">
          {direction === 'push'
            ? '将本机凭证推送到 MyToken Docker 服务端；只写服务端凭证，不改服务端偏好设置'
            : '从 MyToken Docker 服务端拉取已配置凭证；只同步凭证，不套用服务端偏好设置'}
        </span>
      </div>
      <Segmented
        ariaLabel="同步方向"
        value={direction}
        options={DIRECTION_OPTIONS}
        onChange={handleDirectionChange}
      />
    </div>
  )

  if (phase === 'connecting') {
    return (
      <div style={{ marginTop: 14, display: 'flex', flexDirection: 'column', gap: 10 }}>
        {directionControl}
        <span className="mt-field-hint" role="status">
          {direction === 'push' ? '正在连接服务端并准备推送…' : '正在连接服务端并拉取凭证…'}
        </span>
        <div className="mt-drawer-actions">
          <button type="button" className="mt-btn mt-btn-sm" onClick={handleReturnToForm}>
            重新填写
          </button>
        </div>
      </div>
    )
  }

  if (phase === 'completed') {
    if (direction === 'push') {
      return (
        <div style={{ marginTop: 14, display: 'flex', flexDirection: 'column', gap: 10 }}>
          {directionControl}
          <ServerPushCompletedPanel result={pushResult} onClose={onClose} />
        </div>
      )
    }
    return (
      <div style={{ marginTop: 14, display: 'flex', flexDirection: 'column', gap: 10 }}>
        {directionControl}
        <div className="mt-test-ok" role="status">
          {result?.summary || '服务器同步完成。'}
        </div>
        {(result?.dockerMode || hook.state.mode === 'docker') && (
          <div style={WARNING_BOX}>已同步到本地，切换到单机直连即可使用</div>
        )}
        <div className="mt-drawer-actions">
          <button type="button" className="mt-btn mt-btn-primary mt-btn-sm" onClick={onClose}>
            完成
          </button>
        </div>
      </div>
    )
  }

  if (phase === 'preview' && direction === 'push' && pushPreview && pushPlan) {
    return (
      <div style={{ marginTop: 14, display: 'flex', flexDirection: 'column', gap: 12 }}>
        {directionControl}
        <ServerPushPreviewPanel
          preview={pushPreview}
          plan={pushPlan}
          mode={mode}
          error={error}
          applying={applying}
          confirmOverwrite={confirmOverwrite}
          onModeChange={(value) => {
            setMode(value)
            setConfirmOverwrite(false)
            setError('')
          }}
          onReturnToForm={handleReturnToForm}
          onApplyClick={handleApplyClick}
          onApply={() => void handleApply()}
          onCancelConfirm={() => setConfirmOverwrite(false)}
        />
      </div>
    )
  }

  if (phase === 'preview' && direction === 'pull' && preview && plan) {
    return (
      <div style={{ marginTop: 14, display: 'flex', flexDirection: 'column', gap: 12 }}>
        {directionControl}
        <div
          className="mt-inline"
          style={{ justifyContent: 'space-between', alignItems: 'flex-start', gap: 12, width: '100%' }}
        >
          <div>
            <div style={{ fontSize: 12.5, fontWeight: 600, color: 'var(--mt-ink)' }}>同步方式</div>
            <span className="mt-field-hint">增量合并只新增或更新，覆盖本地会删除本地独有凭证。</span>
          </div>
          <Segmented
            ariaLabel="同步模式"
            value={mode}
            options={[
              { value: 'merge', label: MODE_TITLES.merge },
              { value: 'overwrite', label: MODE_TITLES.overwrite },
            ]}
            onChange={(value) => {
              setMode(value)
              setConfirmOverwrite(false)
              setError('')
            }}
          />
        </div>

        <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 6 }}>
          <span className="mt-field-hint" style={{ marginRight: 4 }}>
            服务端：{preview.address}，共 {plan.items.length} 条凭证
          </span>
          <StatPill label={`新增 ${plan.counts.added}`} tone="ok" />
          <StatPill label={`更新 ${plan.counts.updated}`} tone="info" />
          <StatPill label={`冲突跳过 ${plan.counts.skippedConflict}`} tone="warn" />
          <StatPill label={`重复跳过 ${plan.counts.skippedDuplicate}`} tone="warn" />
          {plan.mode === 'overwrite' ? (
            <StatPill label={`将删除 ${plan.counts.removed}`} tone="crit" />
          ) : (
            <StatPill label={`仅本地保留 ${plan.counts.localOnly}`} tone="neutral" />
          )}
        </div>

        <div>
          <div style={{ fontSize: 12.5, fontWeight: 600, color: 'var(--mt-ink)' }}>凭证明细</div>
          <span className="mt-field-hint">按服务端顺序列出；跳过项不会改动本地。</span>
          {plan.items.length === 0 ? (
            <div className="mt-field-hint" style={{ marginTop: 6 }}>
              服务端没有可同步的凭证。
            </div>
          ) : (
            <div
              style={{
                marginTop: 6,
                border: '1px solid var(--mt-border)',
                borderRadius: 10,
                padding: '2px 10px',
                display: 'flex',
                flexDirection: 'column',
              }}
            >
              {plan.items.map((item, index) => (
                <div
                  key={item.id}
                  style={{
                    display: 'flex',
                    justifyContent: 'space-between',
                    alignItems: 'flex-start',
                    gap: 10,
                    padding: '7px 0',
                    borderTop: index > 0 ? '1px solid var(--mt-border)' : undefined,
                  }}
                >
                  <div style={{ display: 'flex', flexDirection: 'column', gap: 2, minWidth: 0 }}>
                    <span style={{ fontSize: 12, fontWeight: 500, color: 'var(--mt-ink)' }}>
                      {item.name}
                    </span>
                    <span className="mt-field-hint">
                      {serverSyncProviderDisplayName(item.providerId)}
                    </span>
                  </div>
                  <div
                    style={{
                      display: 'flex',
                      flexDirection: 'column',
                      alignItems: 'flex-end',
                      gap: 2,
                      maxWidth: 300,
                      textAlign: 'right',
                    }}
                  >
                    <StatPill label={ACTION_TITLES[item.action]} tone={actionTone(item.action)} />
                    {item.reason && <span className="mt-field-hint">{item.reason}</span>}
                  </div>
                </div>
              ))}
            </div>
          )}
        </div>

        {plan.mode === 'overwrite' && (
          <div style={WARNING_BOX} role="note">
            <strong style={{ color: 'var(--mt-warn)' }}>覆盖本地为破坏性操作</strong>
            <span>{overwriteWarningMessage(plan)}</span>
          </div>
        )}

        {(plan.mode === 'overwrite' || plan.localOnly.length > 0) && (
          <div>
            <div style={{ fontSize: 12.5, fontWeight: 600, color: 'var(--mt-ink)', marginBottom: 4 }}>
              {plan.mode === 'overwrite'
                ? `将删除的本地凭证（${plan.localOnly.length}）`
                : `仅本地保留的凭证（${plan.localOnly.length}）`}
            </div>
            {plan.localOnly.length === 0 ? (
              <span className="mt-field-hint">没有本地独有凭证。</span>
            ) : (
              <div
                style={{
                  border: '1px solid var(--mt-border)',
                  borderRadius: 10,
                  padding: '2px 10px',
                  display: 'flex',
                  flexDirection: 'column',
                }}
              >
                {plan.localOnly.map((item, index) => (
                  <div
                    key={item.id}
                    style={{
                      display: 'flex',
                      justifyContent: 'space-between',
                      alignItems: 'center',
                      gap: 10,
                      padding: '7px 0',
                      borderTop: index > 0 ? '1px solid var(--mt-border)' : undefined,
                    }}
                  >
                    <span style={{ fontSize: 12, fontWeight: 500, color: 'var(--mt-ink)' }}>
                      {item.name}
                    </span>
                    <span className="mt-field-hint">
                      {serverSyncProviderDisplayName(item.providerId)}
                    </span>
                  </div>
                ))}
              </div>
            )}
          </div>
        )}

        {preview.warnings.length > 0 && (
          <span className="mt-field-hint">{preview.warnings.join('；')}</span>
        )}

        {error && <ErrorBox message={error} />}

        <div
          className="mt-drawer-actions"
          style={{ justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap' }}
        >
          <span className="mt-field-hint">{MODE_SUBTITLES[mode]}</span>
          <div className="mt-inline">
            <button
              type="button"
              className="mt-btn mt-btn-sm"
              onClick={handleReturnToForm}
              disabled={applying}
            >
              更换服务器
            </button>
            <button
              type="button"
              className="mt-btn mt-btn-primary mt-btn-sm"
              onClick={handleApplyClick}
              disabled={applying || !plan}
            >
              {applying ? '正在应用…' : '应用'}
            </button>
          </div>
        </div>

        {confirmOverwrite && plan && (
          <div
            role="alertdialog"
            aria-modal="true"
            aria-label="确定覆盖本地凭证？"
            style={OVERLAY_STYLE}
          >
            <div style={DIALOG_STYLE}>
              <div style={{ fontSize: 14, fontWeight: 600, color: 'var(--mt-ink)' }}>
                确定覆盖本地凭证？
              </div>
              <p style={{ margin: 0, fontSize: 12, lineHeight: 1.5, color: 'var(--mt-sub)' }}>
                {overwriteConfirmationMessage(plan)}
              </p>
              <div className="mt-drawer-actions">
                <button
                  type="button"
                  className="mt-btn mt-btn-sm"
                  onClick={() => setConfirmOverwrite(false)}
                  disabled={applying}
                >
                  取消
                </button>
                <button
                  type="button"
                  className="mt-btn mt-btn-sm"
                  style={{
                    background: 'var(--mt-crit)',
                    borderColor: 'var(--mt-crit)',
                    color: '#fff',
                  }}
                  onClick={() => void handleApply()}
                  disabled={applying}
                >
                  覆盖本地并导入 {plan.items.length} 条
                </button>
              </div>
            </div>
          </div>
        )}
      </div>
    )
  }

  return (
    <form
      style={{ marginTop: 14, display: 'flex', flexDirection: 'column', gap: 10 }}
      onSubmit={(event) => {
        event.preventDefault()
        void handleManualConnect()
      }}
    >
      {directionControl}
      <div className="mt-form-2col">
        <label className="mt-field-group" style={{ gridColumn: '1 / -1' }}>
          <span className="mt-field-label">服务端地址</span>
          <input
            className="mt-input"
            type="url"
            placeholder="http://192.168.1.10:8080"
            value={address}
            onChange={(event) => handleAddressInput(event.target.value)}
          />
        </label>
        <label className="mt-field-group">
          <span className="mt-field-label">账号（用户名）</span>
          <input
            ref={usernameInputRef}
            className="mt-input"
            type="text"
            autoComplete="username"
            placeholder="可留空，留空兼容单管理员实例"
            value={username}
            onChange={(event) => handleUsernameInput(event.target.value)}
          />
        </label>
        <label className="mt-field-group">
          <span className="mt-field-label">密码</span>
          <input
            className="mt-input"
            type="password"
            autoComplete="current-password"
            placeholder="输入服务端账号密码"
            value={password}
            onChange={(event) => {
              setPassword(event.target.value)
              if (event.target.value) setError('')
            }}
          />
        </label>
      </div>
      <span className="mt-field-hint">
        填写 MyToken Docker 服务端的访问地址，仅支持 http:// 或 https://；上次使用的地址和账号会自动记住。账号可留空，留空兼容单管理员实例。
      </span>

      {direction === 'push' && (
        <div style={INFO_BOX} role="note">
          <strong style={{ color: 'var(--mt-accent)' }}>仅推送凭证</strong>
          <span>推送只写服务端凭证，不改服务端偏好设置；服务端现有偏好会原样保留。</span>
        </div>
      )}

      {usesPlainHTTP && (
        <div style={WARNING_BOX} role="note">
          <strong style={{ color: 'var(--mt-warn)' }}>连接未加密</strong>
          <span>
            http:// 会以明文传输账号密码和凭证密钥。建议改用 HTTPS，或仅在可信局域网中使用。
          </span>
        </div>
      )}

      <div
        className="mt-inline"
        style={{ justifyContent: 'space-between', alignItems: 'center', gap: 12, width: '100%' }}
      >
        <div style={{ minWidth: 0 }}>
          <div style={{ fontSize: 12, fontWeight: 500, color: 'var(--mt-ink)' }}>记住密码</div>
          <span className="mt-field-hint">
            默认关闭。勾选后密码加密保存在本机扩展存储中（按服务端地址和账号区分）；取消勾选或清空地址会删除记录。
          </span>
        </div>
        <ToggleSwitch
          checked={rememberPassword}
          onChange={handleRememberToggle}
          label="记住密码"
        />
      </div>

      <span className="mt-field-hint">
        使用服务端网页端的账号或管理员密码登录；单管理员实例账号留空即可。密码不会写入日志。
      </span>

      {error && <ErrorBox message={error} />}

      <div className="mt-drawer-actions">
        <button type="button" className="mt-btn mt-btn-sm" onClick={onClose}>
          取消
        </button>
        <button
          type="submit"
          className="mt-btn mt-btn-primary mt-btn-sm"
          disabled={!address.trim() || !password}
        >
          连接并预览
        </button>
      </div>
    </form>
  )
}
