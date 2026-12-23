import { useEffect, useRef, useState } from 'react'
import type { RuntimeStateHook } from '../ui/hooks/useRuntimeState'
import { Segmented } from '../ui/components/Segmented'
import { PlainHttpWarning } from '../ui/components/PlainHttpWarning'
import { sendBackgroundMessage } from '../domain/messages'
import type { ConnectDockerResult, ExportBackupResult, ImportBackupResult } from '../domain/messages'
import { originPatternFor } from '../domain/metadata'
import { formatClock } from '../domain/health'
import { confirmedInsecureHttp, isInsecureHttpUrl } from '../docker/client'
import { ServerSyncSection } from './ServerSyncSection'

function canonicalDockerUrl(raw: string): string {
  return raw.trim().replace(/\/+$/, '')
}

export function DataSourceSection({ hook }: { hook: RuntimeStateHook }) {
  const { state, updateSettings, reload } = hook
  const [baseUrl, setBaseUrl] = useState(state.docker.baseUrl || '')
  const [token, setToken] = useState('')
  const [status, setStatus] = useState('')
  const [testing, setTesting] = useState(false)
  const [confirmedUrl, setConfirmedUrl] = useState(() =>
    state.settings.allowInsecureLocalHttp
      ? canonicalDockerUrl(state.settings.dockerBaseUrl)
      : '',
  )
  const [serverSyncOpen, setServerSyncOpen] = useState(false)
  const fileInput = useRef<HTMLInputElement>(null)

  const canonicalBaseUrl = canonicalDockerUrl(baseUrl)
  const usesPlainHTTP = isInsecureHttpUrl(canonicalBaseUrl)
  const insecureConfirmed = usesPlainHTTP && confirmedUrl === canonicalBaseUrl

  useEffect(() => {
    if (state.settings.allowInsecureLocalHttp && state.settings.dockerBaseUrl) {
      setConfirmedUrl(canonicalDockerUrl(state.settings.dockerBaseUrl))
    }
  }, [state.settings.allowInsecureLocalHttp, state.settings.dockerBaseUrl])

  const connected = state.mode === 'docker' && state.docker.connected
  const accountCount = state.credentials.length

  async function saveBaseUrl(): Promise<void> {
    const nextUrl = canonicalDockerUrl(baseUrl)
    if (nextUrl !== canonicalDockerUrl(state.settings.dockerBaseUrl)) {
      // Editing the endpoint requires a fresh explicit plain-HTTP confirmation.
      await updateSettings({
        dockerBaseUrl: nextUrl,
        allowInsecureLocalHttp: false,
      })
    }
  }

  async function testAndSave(): Promise<void> {
    if (!baseUrl.trim() || !token.trim()) {
      setStatus('请填写服务地址并输入 Token 后测连')
      return
    }
    if (usesPlainHTTP && !insecureConfirmed) {
      setStatus(
        '明文 HTTP 连接需要显式确认：请勾选「我已了解风险，允许使用明文 HTTP 连接」，或改用 https:// 地址',
      )
      return
    }
    setTesting(true)
    setStatus('')
    const pattern = originPatternFor(baseUrl)
    if (pattern && typeof chrome !== 'undefined' && chrome.permissions) {
      await chrome.permissions.request({ origins: [pattern] }).catch(() => false)
    }
    const response = await sendBackgroundMessage<ConnectDockerResult>({
      type: 'connectDocker',
      baseUrl: baseUrl.trim(),
      token: token.trim(),
      allowInsecureLocalHttp: confirmedInsecureHttp(baseUrl, insecureConfirmed),
    })
    setTesting(false)
    if (!response.ok) {
      setStatus(response.error)
      return
    }
    if (response.data.test.ok) {
      setStatus('')
      setToken('')
      await reload()
    } else {
      setStatus(response.data.test.error)
    }
  }

  async function importBackup(file: File): Promise<void> {
    const text = await file.text()
    const response = await sendBackgroundMessage<ImportBackupResult>({
      type: 'importBackup',
      json: text,
      mode: 'merge',
      dryRun: false,
    })
    if (!response.ok) {
      setStatus(response.error)
      return
    }
    const skipped = response.data.preview.skipped.length
    setStatus(
      `已导入 ${response.data.preview.added.length + response.data.preview.updated.length} 个凭证` +
        (skipped ? `；跳过 ${skipped} 个密钥为空的凭证` : '') +
        (response.data.pendingOrigins.length ? `；有 ${response.data.pendingOrigins.length} 个站点待授权` : ''),
    )
    await reload()
  }

  async function exportBackup(masked: boolean): Promise<void> {
    if (!masked) {
      const confirmed = window.confirm(
        '完整备份包含明文密钥，仅应保存在可信位置。\n\n确定导出完整备份（含明文密钥）？',
      )
      if (!confirmed) return
    }
    const response = await sendBackgroundMessage<ExportBackupResult>({
      type: 'exportBackup',
      masked,
    })
    if (!response.ok) {
      setStatus(response.error)
      return
    }
    const blob = new Blob([response.data.json], { type: 'application/json' })
    const url = URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = response.data.filename
    anchor.click()
    URL.revokeObjectURL(url)
    const warnings = response.data.warnings.length
      ? `；警告：${response.data.warnings.join('；')}`
      : ''
    setStatus(`已导出 ${response.data.filename}${warnings}`)
  }

  return (
    <section className="mt-opt-section">
      <div className="mt-datasource-grid">
        <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
          <div>
            <div className="mt-field-label" style={{ marginBottom: 6 }}>
              <span>运行模式</span>
            </div>
            <Segmented
              ariaLabel="运行模式"
              value={state.mode === 'docker' ? 'docker' : 'standalone'}
              options={[
                { value: 'standalone', label: '单机直连' },
                { value: 'docker', label: '连接 Docker' },
              ]}
              onChange={(value) => void updateSettings({ mode: value })}
            />
          </div>

          <div className="mt-form-2col">
            <label className="mt-field-group">
              <span className="mt-field-label">Docker 服务地址</span>
              <input
                className="mt-input"
                type="url"
                placeholder="https://mytoken.home"
                value={baseUrl}
                onChange={(event) => {
                  const value = event.target.value
                  setBaseUrl(value)
                  if (canonicalDockerUrl(value) !== confirmedUrl) setConfirmedUrl('')
                }}
                onBlur={() => void saveBaseUrl()}
              />
            </label>
            <label className="mt-field-group">
              <span className="mt-field-label">只读 API Token</span>
              <input
                className="mt-input"
                type="password"
                placeholder="••••••••••••••••"
                value={token}
                onChange={(event) => setToken(event.target.value)}
              />
            </label>
          </div>

          {usesPlainHTTP && (
            <PlainHttpWarning
              confirmed={insecureConfirmed}
              onConfirmedChange={(confirmed) =>
                setConfirmedUrl(confirmed ? canonicalBaseUrl : '')
              }
              warnBeforeConnect
            />
          )}

          <div className="mt-inline" style={{ justifyContent: 'space-between' }}>
            <span className="mt-badge-status">
              <span
                className="mt-dot"
                data-tone={connected ? 'ok' : state.docker.lastError ? 'crit' : 'muted'}
              />
              {connected
                ? `已连通 · 缓存 ${accountCount} 凭证${state.docker.refreshedAt ? ` · ${formatClock(state.docker.refreshedAt)} 更新` : ''}`
                : state.docker.lastError || '未连接 Docker 服务'}
            </span>
            <button type="button" className="mt-btn mt-btn-sm" onClick={() => void testAndSave()} disabled={testing}>
              {testing ? '测试中…' : '测试连接'}
            </button>
          </div>
          {status && <span className="mt-field-hint">{status}</span>}
        </div>

        <div style={{ display: 'flex', flexDirection: 'column', gap: 9 }}>
          <div className="mt-field-label">配置备份</div>
          <div className="mt-btn-row">
            <button type="button" className="mt-btn mt-btn-sm" onClick={() => fileInput.current?.click()}>
              一键导入 Mac / Docker 备份
            </button>
            <button type="button" className="mt-btn mt-btn-sm" onClick={() => void exportBackup(false)}>
              导出完整备份（含明文密钥）
            </button>
            <button type="button" className="mt-btn mt-btn-sm" onClick={() => void exportBackup(true)}>
              导出脱敏备份（不可导入）
            </button>
            <input
              ref={fileInput}
              type="file"
              accept="application/json,.json"
              hidden
              onChange={(event) => {
                const file = event.target.files?.[0]
                if (file) void importBackup(file)
                event.target.value = ''
              }}
            />
          </div>
          <span className="mt-field-hint">
            兼容 Mac 客户端与 Docker 导出包；完整备份为明文 JSON（含密钥），仅应保存在可信位置；脱敏备份不含密钥，仅用于核对、不可导入。
          </span>
        </div>
      </div>

      <div style={{ borderTop: '1px solid var(--mt-border)', paddingTop: 14 }}>
        <div
          className="mt-inline"
          style={{ justifyContent: 'space-between', alignItems: 'flex-start', gap: 12, width: '100%' }}
        >
          <div>
            <div className="mt-opt-sec-title">同步服务器凭证</div>
            <div className="mt-field-hint">
              与 MyToken Docker 服务端双向同步凭证；只同步凭证，不套用服务端偏好设置。
            </div>
          </div>
          <button
            type="button"
            className="mt-btn mt-btn-sm"
            aria-expanded={serverSyncOpen}
            onClick={() => setServerSyncOpen((open) => !open)}
          >
            {serverSyncOpen ? '收起' : '同步服务器凭证'}
          </button>
        </div>
        {serverSyncOpen && (
          <ServerSyncSection hook={hook} onClose={() => setServerSyncOpen(false)} />
        )}
      </div>
    </section>
  )
}
