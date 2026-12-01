import { useEffect, useReducer, useRef, useState, type DragEvent, type ReactNode } from 'react'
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
import { ProviderBadge } from '../components/ProviderBadge'
import { StatusDot } from '../components/StatusDot'
import { useSummary } from '../data/SummaryProvider'
import { useTheme } from '../theme/ThemeProvider'
import { describeApiError } from '../utils/errors'
import { healthColor } from '../utils/health'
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
      <div className="absolute inset-0 bg-black/40" onClick={busy ? undefined : onCancel} aria-hidden="true" />
      <div
        role="dialog"
        aria-modal="true"
        aria-label={title}
        className="relative w-full max-w-sm rounded-2xl border border-line p-4 shadow-2xl"
        style={{ background: palette.card, color: palette.ink }}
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
            style={{ color: palette.ink }}
          >
            取消
          </button>
          <button
            type="button"
            onClick={onConfirm}
            disabled={busy}
            className="rounded-xl px-3 py-1.5 text-xs font-semibold text-white disabled:opacity-50"
            style={{ background: palette.accent }}
          >
            {busy ? '处理中' : confirmLabel}
          </button>
        </div>
      </div>
    </div>
  )
}

function Card({ title, children }: { title: string; children: ReactNode }) {
  const { palette } = useTheme()
  return (
    <section
      className="min-w-0 space-y-3 rounded-2xl border border-line p-4"
      style={{ background: palette.card }}
    >
      <h3 className="text-sm font-semibold" style={{ color: palette.ink }}>
        {title}
      </h3>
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
      return '#2F9E78'
    case 'update':
      return accent
    case 'conflict':
      return '#E15B5B'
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
          className="font-mono text-2xl font-semibold tabular-nums"
          style={{ color: palette.ink, letterSpacing: '0.3em' }}
        >
          {preview.confirmCode}
        </span>
      </div>

      <div className="space-y-1">
        <div className="text-xs font-semibold" style={{ color: palette.ink }}>
          {summary.total} 个凭证 · 新增 {summary.added} · 更新 {summary.updated} · 冲突{' '}
          {summary.conflicts} · 跳过 {summary.skipped}
        </div>
        <div className="max-h-48 space-y-1 overflow-y-auto pr-1">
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
          className="rounded-xl px-3 py-1.5 text-xs font-semibold text-white disabled:opacity-50"
          style={{ background: palette.accent }}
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
    <Card title="从 Mac 局域网拉取">
      {state.phase === 'confirm' && state.preview ? (
        <PullPreview
          preview={state.preview}
          busy={busy}
          onConfirm={() => void confirm()}
          onCancel={() => dispatch({ type: 'reset' })}
        />
      ) : (
        <div className="space-y-2">
          <textarea
            aria-label="Mac 迁移链接"
            value={state.uri}
            rows={2}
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
            <div className="text-xs" style={{ color: '#E15B5B' }} role="alert">
              {hint}
            </div>
          ) : null}
          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              onClick={() => void connect()}
              disabled={!parsed.ok || busy}
              className="rounded-xl px-3 py-1.5 text-xs font-semibold text-white disabled:opacity-50"
              style={{ background: palette.accent }}
            >
              {state.phase === 'connecting' ? '连接中' : '连接'}
            </button>
            {state.phase === 'done' && state.result ? (
              <span className="text-xs" style={{ color: palette.sub }}>
                导入完成
              </span>
            ) : null}
          </div>
          {state.result ? <PullResult result={state.result} /> : null}
          {state.error ? (
            <div className="break-words text-xs" style={{ color: '#E15B5B' }} role="alert">
              {state.error}
            </div>
          ) : null}
        </div>
      )}
    </Card>
  )
}

export function MigrationPage() {
  const { palette, mode, applyRemoteSettings } = useTheme()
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
      <div className="mx-auto max-w-5xl space-y-4 p-4">
        <h2 className="text-base font-bold tracking-tight" style={{ color: palette.ink }}>
          迁移与备份
        </h2>

        {error ? (
          <div
            className="break-words rounded-xl border border-line px-3 py-2 text-xs"
            style={{ color: '#E15B5B', background: palette.card }}
            role="alert"
          >
            {error}
          </div>
        ) : null}

        <div className="grid grid-cols-1 items-start gap-4 lg:grid-cols-12">
          <div className="space-y-4 lg:col-span-5">
            <LanPullCard onImported={() => void reload()} />

            <Card title="导入">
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
                  className="flex cursor-pointer flex-col items-center gap-2 rounded-xl border-2 border-dashed p-4 text-center transition-colors"
                  style={{
                    borderColor: dragActive ? palette.accent : `${palette.accent}66`,
                    background: palette.tile,
                  }}
                >
                  <Icon name="upload" size={18} className="opacity-70" />
                  <span className="text-xs font-semibold" style={{ color: palette.ink }}>
                    {busy ? '预检中' : '选择 ConfigurationBackupV1 文件'}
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
                      <div className="text-xs font-semibold" style={{ color: palette.ink }}>
                        {counts.total} 个凭证 · {counts.added} 新增 · {counts.updated} 更新 ·{' '}
                        {counts.conflicts} 冲突
                      </div>
                      <div className="max-h-56 space-y-2 overflow-y-auto pr-1">
                        <PreviewGroup label="新增" color="#2F9E78" entries={preview.added} count={counts.added} />
                        <PreviewGroup label="更新" color={palette.accent} entries={preview.updated} count={counts.updated} />
                        <PreviewGroup label="冲突" color="#E15B5B" entries={preview.conflicts} count={counts.conflicts} />
                      </div>
                      <div className="flex flex-wrap gap-2 pt-1">
                        <button
                          type="button"
                          onClick={() => void importBackup('merge')}
                          disabled={phase === 'importing'}
                          title="按 ID 更新已有凭证，保留 Docker 独有凭证"
                          className="rounded-xl px-3 py-1.5 text-xs font-semibold text-white disabled:opacity-50"
                          style={{ background: palette.accent }}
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

            <Card title="导出">
              <div className="grid grid-cols-2 gap-2">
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

          <div className="lg:col-span-7">
            <Card title="已托管凭证">
              {accounts.length === 0 ? (
                <div className="text-xs" style={{ color: palette.sub }}>
                  —
                </div>
              ) : (
                <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
                  {accounts.map((account) => (
                    <div
                      key={account.id}
                      className="flex min-w-0 items-center gap-2 rounded-xl border border-line p-2.5"
                      style={{ background: palette.tile }}
                    >
                      <ProviderBadge providerId={account.providerId} size={28} />
                      <div className="min-w-0 flex-1">
                        <div className="flex items-center gap-1.5">
                          <span className="min-w-0 truncate text-xs font-semibold" style={{ color: palette.ink }}>
                            {account.name}
                          </span>
                          <StatusDot color={healthColor(account.healthStatus, mode)} />
                        </div>
                        <div className="truncate font-mono text-xs" style={{ color: palette.sub }}>
                          {account.keyMasked ?? '—'}
                          {account.refreshIntervalSec
                            ? ` · ${Math.round(account.refreshIntervalSec / 60)}m`
                            : ''}
                        </div>
                      </div>
                    </div>
                  ))}
                </div>
              )}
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
