import { useEffect, useMemo, useReducer, useRef, useState, type DragEvent, type ReactNode } from 'react'
import { api } from '../api/client'
import { isRecord } from '../api/normalize'
import { providerLabel } from '../api/providers'
import type {
  BackupExportMode,
  BackupImportResult,
  BackupMode,
  BackupPreview,
  BackupPreviewEntry,
  TransferImportAction,
  TransferPullPreview,
  TransferPullResult,
} from '../api/types'
import { Icon } from '../components/Icons'
import { useSummary } from '../data/SummaryProvider'
import { navigateTo } from '../hooks/useHashRoute'
import { useTheme } from '../theme/ThemeProvider'
import { describeApiError } from '../utils/errors'
import {
  describeTransferPullError,
  initialTransferPullState,
  parseTransferUriInput,
  transferActionLabel,
  transferPullReducer,
  transferSkipReasonLabel,
} from '../utils/transferPull'

type Phase = 'idle' | 'previewing' | 'importing' | 'done'

interface SelectedBackup {
  raw: unknown
  fileName: string
  credentialCount: number
}

function validateBackup(raw: unknown): { ok: true; credentialCount: number } | { ok: false; message: string } {
  if (!isRecord(raw)) return { ok: false, message: '文件不是有效的 JSON 对象' }
  if (raw.schemaVersion !== 1) return { ok: false, message: '仅支持 ConfigurationBackupV1' }
  if (!Array.isArray(raw.credentials)) return { ok: false, message: '缺少 credentials 数组' }
  return { ok: true, credentialCount: raw.credentials.length }
}

function triggerDownload(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = filename
  document.body.appendChild(anchor)
  anchor.click()
  anchor.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}

function ConfirmDialog({
  open,
  title,
  message,
  confirmLabel,
  busy,
  onCancel,
  onConfirm,
}: {
  open: boolean
  title: string
  message: string
  confirmLabel: string
  busy: boolean
  onCancel: () => void
  onConfirm: () => void
}) {
  const { palette } = useTheme()

  useEffect(() => {
    if (!open) return
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && !busy) onCancel()
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [open, busy, onCancel])

  if (!open) return null

  return (
    <div className="fixed inset-0 z-[60] flex items-center justify-center p-4">
      <div
        className="absolute inset-0 bg-[var(--mt-scrim)]"
        onClick={busy ? undefined : onCancel}
        aria-hidden="true"
      />
      <div
        role="dialog"
        aria-modal="true"
        aria-label={title}
        className="surface-card relative w-full max-w-sm rounded-2xl border border-line p-5"
        style={{ background: palette.popover, color: palette.ink, boxShadow: 'var(--mt-overlay-shadow)' }}
      >
        <div className="text-sm font-bold">{title}</div>
        <p className="mt-2 text-xs leading-relaxed" style={{ color: palette.sub }}>
          {message}
        </p>
        <div className="mt-4 flex justify-end gap-2">
          <button
            type="button"
            onClick={onCancel}
            disabled={busy}
            className="rounded-xl border border-line px-3 py-1.5 text-xs font-medium disabled:opacity-50"
            style={{ background: palette.card, color: palette.ink }}
          >
            取消
          </button>
          <button
            type="button"
            onClick={onConfirm}
            disabled={busy}
            className="rounded-xl px-3 py-1.5 text-xs font-semibold disabled:opacity-50"
            style={{ background: palette.accent, color: palette.accentFg }}
          >
            {busy ? '处理中' : confirmLabel}
          </button>
        </div>
      </div>
    </div>
  )
}

function Card({ title, subtitle, children }: { title: string; subtitle?: string; children: ReactNode }) {
  const { palette } = useTheme()
  return (
    <section
      className="surface-card min-w-0 space-y-3 rounded-2xl border border-line p-4"
      style={{ background: palette.card }}
    >
      <div>
        <h3 className="type-h3" style={{ color: palette.ink }}>
          {title}
        </h3>
        {subtitle ? (
          <p className="mt-0.5 text-xs" style={{ color: palette.sub }}>
            {subtitle}
          </p>
        ) : null}
      </div>
      {children}
    </section>
  )
}

function PreviewGroup({
  label,
  color,
  entries,
  count,
}: {
  label: string
  color: string
  entries: BackupPreviewEntry[]
  count: number
}) {
  const { palette } = useTheme()
  if (count === 0) return null
  return (
    <div className="space-y-1">
      <div className="text-xs font-semibold" style={{ color }}>
        {label} {count}
      </div>
      {entries.slice(0, 8).map((entry, index) => (
        <div
          key={`${entry.id}-${index}`}
          className="flex min-w-0 items-center justify-between gap-2 rounded-lg border border-line px-2 py-1 text-xs"
          style={{ background: palette.tile }}
        >
          <span className="min-w-0 truncate" style={{ color: palette.ink }}>
            {entry.name ?? entry.id}
          </span>
          <span
            className="min-w-0 max-w-[55%] truncate text-right font-mono"
            style={{ color: palette.sub }}
            title={entry.reason ?? undefined}
          >
            {entry.providerId ? providerLabel(entry.providerId) : ''}
            {entry.reason ? ` · ${entry.reason}` : ''}
          </span>
        </div>
      ))}
    </div>
  )
}

function actionColor(action: TransferImportAction, accent: string, sub: string): string {
  switch (action) {
    case 'add':
      return 'var(--mt-ok)'
    case 'update':
      return accent
    case 'conflict':
      return 'var(--mt-crit)'
    case 'skip':
      return sub
  }
}

function PullResult({ result }: { result: TransferPullResult }) {
  const { palette } = useTheme()
  return (
    <div
      className="rounded-xl border border-line p-3 text-xs"
      style={{ borderColor: palette.accent, background: palette.tile }}
    >
      <div className="font-semibold" style={{ color: palette.ink }}>
        已导入 {result.imported} 个凭证
      </div>
      <div className="mt-0.5 font-mono tabular-nums" style={{ color: palette.sub }}>
        新增 {result.added} · 更新 {result.updated} · 冲突 {result.conflicts} · 跳过{' '}
        {result.skipped}
      </div>
    </div>
  )
}

function PullPreview({
  preview,
  busy,
  onConfirm,
  onCancel,
}: {
  preview: TransferPullPreview
  busy: boolean
  onConfirm: () => void
  onCancel: () => void
}) {
  const { palette } = useTheme()
  const summary = preview.summary
  return (
    <div className="space-y-3">
      <div
        className="flex items-center justify-between gap-3 rounded-xl border border-line px-3 py-2"
        style={{ background: palette.tile }}
      >
        <span className="text-xs" style={{ color: palette.sub }}>
          确认码
        </span>
        <span
          aria-label="确认码"
          className="type-display font-mono tabular-nums"
          style={{ color: palette.ink, letterSpacing: '0.28em' }}
        >
          {preview.confirmCode}
        </span>
      </div>

      <div className="space-y-1">
        <div className="text-xs font-semibold tabular-nums" style={{ color: palette.ink }}>
          {summary.total} 个凭证 · 新增 {summary.added} · 更新 {summary.updated} · 冲突{' '}
          {summary.conflicts} · 跳过 {summary.skipped}
        </div>
        <div className="max-h-56 space-y-1 overflow-y-auto pr-1">
          {summary.credentials.map((credential) => {
            const reason = transferSkipReasonLabel(credential.reason)
            return (
              <div
                key={credential.credentialId}
                className="flex min-w-0 items-center justify-between gap-2 rounded-lg border border-line px-2 py-1 text-xs"
                style={{ background: palette.tile }}
              >
                <span className="min-w-0 truncate" style={{ color: palette.ink }}>
                  {credential.name || credential.credentialId}
                </span>
                <span
                  className="shrink-0 font-mono"
                  style={{ color: actionColor(credential.action, palette.accent, palette.sub) }}
                >
                  {providerLabel(credential.providerId)} · {transferActionLabel(credential.action)}
                  {reason ? ` ${reason}` : ''}
                </span>
              </div>
            )
          })}
        </div>
      </div>

      <div className="flex flex-wrap gap-2">
        <button
          type="button"
          onClick={onConfirm}
          disabled={busy}
          className="rounded-xl px-3 py-1.5 text-xs font-semibold disabled:opacity-50"
          style={{ background: palette.accent, color: palette.accentFg }}
        >
          {busy ? '导入中' : '确认导入'}
        </button>
        <button
          type="button"
          onClick={onCancel}
          disabled={busy}
          className="rounded-xl px-2 py-1.5 text-xs font-medium disabled:opacity-50"
          style={{ color: palette.sub }}
        >
          取消
        </button>
      </div>
    </div>
  )
}

function LanPullCard({ onImported }: { onImported: () => void }) {
  const { palette } = useTheme()
  const [state, dispatch] = useReducer(transferPullReducer, initialTransferPullState)
  const parsed = parseTransferUriInput(state.uri)
  const busy = state.phase === 'connecting' || state.phase === 'importing'
  const hint = state.uri.trim() !== '' && !parsed.ok ? parsed.message : ''

  async function connect() {
    if (!parsed.ok || busy) return
    dispatch({ type: 'connect' })
    try {
      const preview = await api.transferPullPreview(parsed.uri)
      dispatch({ type: 'preview', preview })
    } catch (cause) {
      dispatch({ type: 'fail', message: describeTransferPullError(cause) })
    }
  }

  async function confirm() {
    if (!parsed.ok || !state.preview || busy) return
    dispatch({ type: 'confirm' })
    try {
      const result = await api.transferPullConfirm(parsed.uri, state.preview.confirmCode)
      dispatch({ type: 'imported', result })
      onImported()
    } catch (cause) {
      dispatch({ type: 'fail', message: describeTransferPullError(cause) })
    }
  }

  return (
    <Card
      title="从 Mac 局域网加密拉取"
      subtitle="使用 X25519 密钥协商与 6 位确认码校验，导入后将立即异步同步启用凭证。"
    >
      {state.phase === 'confirm' && state.preview ? (
        <PullPreview
          preview={state.preview}
          busy={busy}
          onConfirm={() => void confirm()}
          onCancel={() => dispatch({ type: 'reset' })}
        />
      ) : (
        <div className="space-y-2.5">
          <textarea
            aria-label="Mac 迁移链接"
            value={state.uri}
            rows={3}
            spellCheck={false}
            onChange={(event) => dispatch({ type: 'edit', uri: event.target.value })}
            onKeyDown={(event) => {
              if (event.key === 'Enter' && !event.shiftKey) {
                event.preventDefault()
                void connect()
              }
            }}
            placeholder="mytoken-transfer://v1?..."
            className="w-full resize-none rounded-xl border border-line px-3 py-2 font-mono text-xs outline-none disabled:opacity-50"
            style={{ color: palette.ink, background: palette.tile }}
            disabled={busy}
          />
          {hint ? (
            <div className="text-xs" style={{ color: 'var(--mt-crit)' }} role="alert">
              {hint}
            </div>
          ) : null}
          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              onClick={() => void connect()}
              disabled={!parsed.ok || busy}
              className="rounded-xl px-3.5 py-1.5 text-xs font-semibold disabled:opacity-50"
              style={{ background: palette.accent, color: palette.accentFg }}
            >
              {state.phase === 'connecting' ? '连接中' : '连接并核对确认码'}
            </button>
            {state.phase === 'done' && state.result ? (
              <span className="text-xs font-medium" style={{ color: 'var(--mt-ok)' }}>
                导入完成
              </span>
            ) : null}
          </div>
          {state.result ? <PullResult result={state.result} /> : null}
          {state.error ? (
            <div className="break-words text-xs" style={{ color: 'var(--mt-crit)' }} role="alert">
              {state.error}
            </div>
          ) : null}
        </div>
      )}
    </Card>
  )
}

export function MigrationPage() {
  const { palette, applyRemoteSettings } = useTheme()
  const { summary, reload } = useSummary()
  const accounts = summary?.accounts ?? []
  const fileInputRef = useRef<HTMLInputElement>(null)
  const [dragActive, setDragActive] = useState(false)
  const [selected, setSelected] = useState<SelectedBackup | null>(null)
  const [preview, setPreview] = useState<BackupPreview | null>(null)
  const [phase, setPhase] = useState<Phase>('idle')
  const [error, setError] = useState<string | null>(null)
  const [result, setResult] = useState<BackupImportResult | null>(null)
  const [overwriteConfirm, setOverwriteConfirm] = useState(false)
  const [exportConfirm, setExportConfirm] = useState(false)
  const [exporting, setExporting] = useState<BackupExportMode | null>(null)

  const busy = phase === 'previewing' || phase === 'importing'

  const summaryStats = useMemo(() => {
    const enabledCount = accounts.filter(
      (account) => account.enabled !== false && account.healthStatus !== 'disabled',
    ).length
    const providerCount = new Set(accounts.map((account) => account.providerId)).size
    return {
      total: accounts.length,
      enabled: enabledCount,
      providers: providerCount,
    }
  }, [accounts])

  async function handleFile(file: File) {
    setError(null)
    setResult(null)
    setPreview(null)
    setSelected(null)
    try {
      const text = await file.text()
      const raw = JSON.parse(text) as unknown
      const validation = validateBackup(raw)
      if (!validation.ok) {
        setError(validation.message)
        setPhase('idle')
        return
      }
      setSelected({ raw, fileName: file.name, credentialCount: validation.credentialCount })
      setPhase('previewing')
      const nextPreview = await api.backupDryRun(raw)
      setPreview(nextPreview)
      setPhase('idle')
    } catch (cause) {
      if (cause instanceof SyntaxError) {
        setError('文件不是有效的 JSON')
      } else {
        setError(describeApiError(cause))
      }
      setPhase('idle')
    }
  }

  function onDrop(event: DragEvent<HTMLDivElement>) {
    event.preventDefault()
    setDragActive(false)
    const file = event.dataTransfer.files[0]
    if (file) void handleFile(file)
  }

  async function importBackup(modeToUse: BackupMode) {
    if (!selected) return
    setPhase('importing')
    setError(null)
    setOverwriteConfirm(false)
    try {
      const importResult = await api.backupImport(selected.raw, modeToUse)
      setResult(importResult)
      if (importResult.settings) applyRemoteSettings(importResult.settings, { force: true })
      setSelected(null)
      setPreview(null)
      setPhase('done')
      void reload()
    } catch (cause) {
      setError(describeApiError(cause))
      setPhase('idle')
    }
  }

  async function exportBackup(modeToUse: BackupExportMode) {
    setExporting(modeToUse)
    setError(null)
    setExportConfirm(false)
    try {
      const { blob, filename } = await api.backupExport(modeToUse)
      triggerDownload(blob, filename)
    } catch (cause) {
      setError(describeApiError(cause))
    } finally {
      setExporting(null)
    }
  }

  const counts = preview?.counts ?? null

  return (
    <div className="h-full overflow-y-auto">
      <div className="center-inner space-y-4 px-5 py-5">
        <div>
          <h2 className="type-title" style={{ color: palette.ink }}>
            备份与迁移
          </h2>
          <p className="mt-0.5 text-xs" style={{ color: palette.sub }}>
            从 macOS 局域网端对端加密拉取凭证，或导入导出跨平台 ConfigurationBackupV1
          </p>
        </div>

        <section
          className="surface-card flex flex-col justify-between gap-3 rounded-2xl border border-line px-4 py-3.5 sm:flex-row sm:items-center"
          style={{ background: palette.card }}
        >
          <div className="min-w-0">
            <div className="text-sm font-semibold tabular-nums" style={{ color: palette.ink }}>
              当前已托管 {summaryStats.total} 个凭证（启用 {summaryStats.enabled} 个 · 覆盖{' '}
              {summaryStats.providers} 家供应商）
            </div>
            <div className="mt-0.5 text-xs" style={{ color: palette.sub }}>
              凭证增删、排序、停用与连接探测统一在「凭证管理」页面进行。
            </div>
          </div>
          <button
            type="button"
            onClick={() => navigateTo('credentials')}
            className="shrink-0 rounded-xl px-3.5 py-2 text-xs font-semibold"
            style={{ background: palette.accent, color: palette.accentFg }}
          >
            前往凭证管理 →
          </button>
        </section>

        {error ? (
          <div
            className="break-words rounded-xl border border-line px-3 py-2 text-xs"
            style={{ color: 'var(--mt-crit)', background: palette.card }}
            role="alert"
          >
            {error}
          </div>
        ) : null}

        <div className="grid grid-cols-1 items-start gap-4 lg:grid-cols-2">
          <LanPullCard onImported={() => void reload()} />

          <div className="space-y-4">
            <Card
              title="ConfigurationBackupV1 导入"
              subtitle="支持合并或覆盖导入 macOS 端导出文件，自动保留大写 UUID 映射与外观偏好。"
            >
              <input
                ref={fileInputRef}
                type="file"
                accept="application/json,.json"
                className="hidden"
                onChange={(event) => {
                  const file = event.target.files?.[0]
                  if (file) void handleFile(file)
                  event.target.value = ''
                }}
              />

              {!selected ? (
                <div
                  role="button"
                  tabIndex={0}
                  onClick={() => fileInputRef.current?.click()}
                  onKeyDown={(event) => {
                    if (event.key === 'Enter' || event.key === ' ') {
                      event.preventDefault()
                      fileInputRef.current?.click()
                    }
                  }}
                  onDragOver={(event) => {
                    event.preventDefault()
                    setDragActive(true)
                  }}
                  onDragLeave={() => setDragActive(false)}
                  onDrop={onDrop}
                  className="flex cursor-pointer flex-col items-center gap-2 rounded-xl border-2 border-dashed p-5 text-center transition-colors"
                  style={{
                    borderColor: dragActive ? palette.accent : palette.borderStrong,
                    background: palette.tile,
                  }}
                >
                  <Icon name="upload" size={20} />
                  <span className="text-xs font-semibold" style={{ color: palette.ink }}>
                    {busy ? '预检中' : '点击或拖拽 ConfigurationBackupV1 JSON 文件'}
                  </span>
                </div>
              ) : (
                <div
                  className="space-y-2 rounded-xl border border-line p-3"
                  style={{ background: palette.tile }}
                >
                  <div className="flex items-center justify-between gap-2 text-xs">
                    <span className="min-w-0 truncate font-mono" style={{ color: palette.ink }}>
                      {selected.fileName}
                    </span>
                    <span className="shrink-0 font-mono tabular-nums" style={{ color: palette.sub }}>
                      {selected.credentialCount}
                    </span>
                  </div>

                  {phase === 'previewing' ? (
                    <div className="text-xs" style={{ color: palette.sub }}>
                      预检中
                    </div>
                  ) : null}

                  {preview && counts ? (
                    <div className="space-y-2">
                      <div className="text-xs font-semibold tabular-nums" style={{ color: palette.ink }}>
                        {counts.total} 个凭证 · {counts.added} 新增 · {counts.updated} 更新 ·{' '}
                        {counts.conflicts} 冲突
                      </div>
                      <div className="max-h-56 space-y-2 overflow-y-auto pr-1">
                        <PreviewGroup label="新增" color="var(--mt-ok)" entries={preview.added} count={counts.added} />
                        <PreviewGroup label="更新" color={palette.accent} entries={preview.updated} count={counts.updated} />
                        <PreviewGroup label="冲突" color="var(--mt-crit)" entries={preview.conflicts} count={counts.conflicts} />
                      </div>
                      <div className="flex flex-wrap gap-2 pt-1">
                        <button
                          type="button"
                          onClick={() => void importBackup('merge')}
                          disabled={phase === 'importing'}
                          title="按 ID 更新已有凭证，保留 Docker 独有凭证"
                          className="rounded-xl px-3 py-1.5 text-xs font-semibold disabled:opacity-50"
                          style={{ background: palette.accent, color: palette.accentFg }}
                        >
                          {phase === 'importing' ? '导入中' : '合并导入'}
                        </button>
                        <button
                          type="button"
                          onClick={() => setOverwriteConfirm(true)}
                          disabled={phase === 'importing'}
                          title="以备份内容替换现有凭证"
                          className="rounded-xl border border-line px-3 py-1.5 text-xs font-medium disabled:opacity-50"
                          style={{ color: palette.ink, background: palette.card }}
                        >
                          覆盖导入
                        </button>
                        <button
                          type="button"
                          onClick={() => {
                            setSelected(null)
                            setPreview(null)
                            setPhase('idle')
                          }}
                          disabled={phase === 'importing'}
                          className="rounded-xl px-2 py-1.5 text-xs font-medium disabled:opacity-50"
                          style={{ color: palette.sub }}
                        >
                          取消
                        </button>
                      </div>
                    </div>
                  ) : null}
                </div>
              )}

              {result ? (
                <div
                  className="rounded-xl border border-line p-3 text-xs"
                  style={{ borderColor: palette.accent, background: palette.tile }}
                >
                  <div className="font-semibold" style={{ color: palette.ink }}>
                    已导入 {result.imported} 个凭证
                  </div>
                  <div className="mt-0.5 font-mono tabular-nums" style={{ color: palette.sub }}>
                    新增 {result.added} · 更新 {result.updated} · 冲突 {result.conflicts}
                  </div>
                </div>
              ) : null}
            </Card>

            <Card
              title="ConfigurationBackupV1 导出"
              subtitle="导出兼容 macOS 客户端的大写 UUID 与偏好映射备份包。"
            >
              <div className="grid grid-cols-2 gap-2.5">
                <button
                  type="button"
                  onClick={() => setExportConfirm(true)}
                  disabled={exporting !== null}
                  title="包含密钥，可导回 macOS"
                  className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-line px-3 py-2 text-xs font-medium disabled:opacity-50"
                  style={{ color: palette.ink, background: palette.tile }}
                >
                  <Icon name="download" size={14} />
                  {exporting === 'full' ? '导出中' : '完整备份'}
                </button>
                <button
                  type="button"
                  onClick={() => void exportBackup('masked')}
                  disabled={exporting !== null}
                  title="密钥脱敏，可安全分享"
                  className="inline-flex items-center justify-center gap-1.5 rounded-xl border border-line px-3 py-2 text-xs font-medium disabled:opacity-50"
                  style={{ color: palette.ink, background: palette.tile }}
                >
                  <Icon name="download" size={14} />
                  {exporting === 'masked' ? '导出中' : '脱敏备份'}
                </button>
              </div>
            </Card>
          </div>
        </div>
      </div>

      <ConfirmDialog
        open={overwriteConfirm}
        title="覆盖导入"
        message="以备份内容替换 Docker 端现有凭证。"
        confirmLabel="确认覆盖"
        busy={phase === 'importing'}
        onCancel={() => setOverwriteConfirm(false)}
        onConfirm={() => void importBackup('overwrite')}
      />
      <ConfirmDialog
        open={exportConfirm}
        title="完整备份"
        message="备份包含密钥明文，请妥善保管。"
        confirmLabel="下载"
        busy={exporting === 'full'}
        onCancel={() => setExportConfirm(false)}
        onConfirm={() => void exportBackup('full')}
      />
    </div>
  )
}
