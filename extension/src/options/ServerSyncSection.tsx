import { useEffect, useRef, useState, type CSSProperties } from 'react'
import type { RuntimeStateHook } from '../ui/hooks/useRuntimeState'
import { Segmented } from '../ui/components/Segmented'
import { ToggleSwitch } from '../ui/components/ToggleSwitch'
import { sendBackgroundMessage } from '../domain/messages'
import { originPatternFor } from '../domain/metadata'
import {
  SERVER_SYNC_MESSAGES,
  parseServerSyncAddress,
  serverSyncProviderDisplayName,
  type ServerSyncApplyResult,
  type ServerSyncMode,
  type ServerSyncPreviewAction,
  type ServerSyncPreviewPlan,
  type ServerSyncPreviewResult,
} from '../domain/serverSync'
import {
  clearServerSyncConnection,
  loadLastServerSyncAddress,
  loadRememberedServerSyncPassword,
  removeRememberedServerSyncPassword,
  saveLastServerSyncAddress,
  saveRememberedServerSyncPassword,
} from '../storage/serverSyncStore'
import { secretVault } from '../storage/secretVault'

type Phase = 'form' | 'connecting' | 'preview' | 'completed'

const MODE_TITLES: Record<ServerSyncMode, string> = {
  merge: '增量合并',
  overwrite: '覆盖本地',
}

const MODE_SUBTITLES: Record<ServerSyncMode, string> = {
  merge: '按凭证 ID 更新或新增，保留本地独有凭证',
  overwrite: '以服务端凭证集合整体替换本地，删除本地独有凭证',
}

const ACTION_TITLES: Record<ServerSyncPreviewAction, string> = {
  add: '新增',
  update: '更新',
  skipConflict: '冲突跳过',
  skipDuplicate: '重复跳过',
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

function actionTone(action: ServerSyncPreviewAction): Tone {
  if (action === 'add') return 'ok'
  if (action === 'update') return 'info'
  return 'warn'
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

export function ServerSyncSection({
  hook,
  onClose,
}: {
  hook: RuntimeStateHook
  onClose: () => void
}) {
  const { reload } = hook
  const [address, setAddress] = useState('')
  const [password, setPassword] = useState('')
  const [rememberPassword, setRememberPassword] = useState(false)
  const [associatedAddress, setAssociatedAddress] = useState<string | null>(null)
  const [phase, setPhase] = useState<Phase>('form')
  const [mode, setMode] = useState<ServerSyncMode>('merge')
  const [preview, setPreview] = useState<ServerSyncPreviewResult | null>(null)
  const [error, setError] = useState('')
  const [applying, setApplying] = useState(false)
  const [confirmOverwrite, setConfirmOverwrite] = useState(false)
  const [result, setResult] = useState<ServerSyncApplyResult | null>(null)

  const mountedRef = useRef(true)
  const requestSeq = useRef(0)
  const passwordLookupSeq = useRef(0)
  const autoConnectStarted = useRef(false)

  async function startConnect(
    canonicalAddress: string,
    secret: string,
    options: { automatic: boolean; remember: boolean },
  ): Promise<void> {
    const seq = requestSeq.current + 1
    requestSeq.current = seq
    setPhase('connecting')
    setError('')
    setPreview(null)
    setResult(null)
    setConfirmOverwrite(false)

    const response = await sendBackgroundMessage<ServerSyncPreviewResult>({
      type: 'serverSyncPreview',
      baseUrl: canonicalAddress,
      password: secret,
    })
    if (!mountedRef.current || seq !== requestSeq.current) return

    if (!response.ok) {
      if (options.automatic && response.code === 'invalid_password') {
        await removeRememberedServerSyncPassword(canonicalAddress)
        if (!mountedRef.current || seq !== requestSeq.current) return
        setPassword('')
        setRememberPassword(false)
      }
      setError(response.error || '连接服务端失败，请稍后重试')
      setPhase('form')
      return
    }

    const data = response.data
    const canonical = data.address || canonicalAddress
    try {
      await saveLastServerSyncAddress(canonical)
      if (options.remember) {
        await saveRememberedServerSyncPassword(canonical, secret, secretVault)
      } else {
        await removeRememberedServerSyncPassword(canonical)
      }
    } catch {
      // Remembering the connection is best-effort and never fails the preview.
    }
    if (!mountedRef.current || seq !== requestSeq.current) return
    setAssociatedAddress(canonical)
    setMode('merge')
    setPreview(data)
    setError('')
    setPhase('preview')
  }

  useEffect(() => {
    mountedRef.current = true
    let cancelled = false
    const restore = async () => {
      const last = await loadLastServerSyncAddress()
      if (cancelled || !mountedRef.current || !last) return
      setAddress(last)
      setAssociatedAddress(last)
      if (autoConnectStarted.current) return
      autoConnectStarted.current = true
      const saved = await loadRememberedServerSyncPassword(last, secretVault)
      if (cancelled || !mountedRef.current || !saved) return
      setPassword(saved)
      setRememberPassword(true)
      await startConnect(last, saved, { automatic: true, remember: true })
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
      setError('请输入管理员密码')
      return
    }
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
    await startConnect(canonical, secret, { automatic: false, remember: rememberPassword })
  }

  function handleAddressInput(next: string): void {
    setAddress(next)
    setError('')
    const trimmed = next.trim()
    if (!trimmed) {
      passwordLookupSeq.current += 1
      const previous = associatedAddress
      setAssociatedAddress(null)
      setPassword('')
      setRememberPassword(false)
      void clearServerSyncConnection(previous)
      return
    }
    let canonical: string
    try {
      canonical = parseServerSyncAddress(next).canonicalString
    } catch {
      // Incomplete/invalid input: keep what the user typed and stored records.
      return
    }
    if (canonical === associatedAddress) return
    setAssociatedAddress(canonical)
    const seq = passwordLookupSeq.current + 1
    passwordLookupSeq.current = seq
    void loadRememberedServerSyncPassword(canonical, secretVault).then((saved) => {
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
    if (target) void removeRememberedServerSyncPassword(target)
  }

  function handleReturnToForm(): void {
    requestSeq.current += 1
    setPhase('form')
    setError('')
    setPreview(null)
    setResult(null)
    setConfirmOverwrite(false)
    setApplying(false)
  }

  async function handleApply(): Promise<void> {
    if (!preview || applying) return
    setConfirmOverwrite(false)
    setApplying(true)
    setError('')
    const activePreview = preview
    const response = await sendBackgroundMessage<ServerSyncApplyResult>({
      type: 'serverSyncApply',
      baseUrl: activePreview.address,
      password,
      mode,
    })
    if (!mountedRef.current) return
    setApplying(false)
    if (!response.ok) {
      if (response.code === 'invalid_password') {
        await removeRememberedServerSyncPassword(activePreview.address)
        if (!mountedRef.current) return
        setRememberPassword(false)
        setPassword('')
        setPreview(null)
        setPhase('form')
      }
      setError(response.error || '应用同步失败，请稍后重试')
      return
    }
    const applied = response.data
    setResult(applied)
    setPreview(null)
    setConfirmOverwrite(false)
    setPassword('')
    setPhase('completed')
    try {
      await saveLastServerSyncAddress(applied.address || activePreview.address)
    } catch {
      // Address memory is best-effort; the sync already applied.
    }
    await reload()
  }

  function handleApplyClick(): void {
    if (!preview || applying) return
    if (mode === 'overwrite') {
      setConfirmOverwrite(true)
      return
    }
    void handleApply()
  }

  const plan: ServerSyncPreviewPlan | null = preview ? preview[mode] : null
  const usesPlainHTTP = (() => {
    const trimmed = address.trim()
    if (!trimmed) return false
    try {
      return parseServerSyncAddress(trimmed).isPlainHTTP
    } catch {
      return trimmed.toLowerCase().startsWith('http://')
    }
  })()

  if (phase === 'connecting') {
    return (
      <div style={{ marginTop: 14, display: 'flex', flexDirection: 'column', gap: 10 }}>
        <span className="mt-field-hint" role="status">
          正在连接服务端并拉取凭证…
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
    return (
      <div style={{ marginTop: 14, display: 'flex', flexDirection: 'column', gap: 10 }}>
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

  if (phase === 'preview' && preview && plan) {
    return (
      <div style={{ marginTop: 14, display: 'flex', flexDirection: 'column', gap: 12 }}>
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
      <div className="mt-form-2col">
        <label className="mt-field-group">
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
          <span className="mt-field-label">管理员密码</span>
          <input
            className="mt-input"
            type="password"
            placeholder="输入服务端管理员密码"
            value={password}
            onChange={(event) => {
              setPassword(event.target.value)
              if (event.target.value) setError('')
            }}
          />
        </label>
      </div>
      <span className="mt-field-hint">
        填写 MyToken Docker 服务端的访问地址，仅支持 http:// 或 https://；上次使用的地址会自动记住。
      </span>

      {usesPlainHTTP && (
        <div style={WARNING_BOX} role="note">
          <strong style={{ color: 'var(--mt-warn)' }}>连接未加密</strong>
          <span>
            http:// 会以明文传输管理员密码和凭证密钥。建议改用 HTTPS，或仅在可信局域网中使用。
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
            默认关闭。勾选后密码加密保存在本机扩展存储中（按服务端地址区分）；取消勾选或清空地址会删除记录。
          </span>
        </div>
        <ToggleSwitch
          checked={rememberPassword}
          onChange={handleRememberToggle}
          label="记住密码"
        />
      </div>

      <span className="mt-field-hint">
        使用服务端网页端的管理员密码登录；密码不会写入日志。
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
