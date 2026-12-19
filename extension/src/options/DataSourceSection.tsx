import { useRef, useState } from 'react'
import type { RuntimeStateHook } from '../ui/hooks/useRuntimeState'
import { Segmented } from '../ui/components/Segmented'
import { sendBackgroundMessage } from '../domain/messages'
import type { ConnectDockerResult, ExportBackupResult, ImportBackupResult } from '../domain/messages'
import { originPatternFor } from '../domain/metadata'
import { formatClock } from '../domain/health'
import { ServerSyncSection } from './ServerSyncSection'

export function DataSourceSection({ hook }: { hook: RuntimeStateHook }) {
  const { state, updateSettings, reload } = hook
  const [baseUrl, setBaseUrl] = useState(state.docker.baseUrl || '')
  const [token, setToken] = useState('')
  const [status, setStatus] = useState('')
  const [testing, setTesting] = useState(false)
  const [serverSyncOpen, setServerSyncOpen] = useState(false)
  const fileInput = useRef<HTMLInputElement>(null)

  const connected = state.mode === 'docker' && state.docker.connected
  const accountCount = state.credentials.length

  async function saveBaseUrl(): Promise<void> {
    if (baseUrl.trim() !== state.settings.dockerBaseUrl) {
      await updateSettings({ dockerBaseUrl: baseUrl.trim().replace(/\/+$/, '') })
    }
  }

  async function testAndSave(): Promise<void> {
    if (!baseUrl.trim() || !token.trim()) {
      setStatus('请填写服务地址并输入 Token 后测连')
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
      allowInsecureLocalHttp: baseUrl.trim().startsWith('http://'),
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
    setStatus(
      `已导入 ${response.data.preview.added.length + response.data.preview.updated.length} 个凭证` +
        (response.data.pendingOrigins.length ? `；有 ${response.data.pendingOrigins.length} 个自定义域名待授权` : ''),
    )
    await reload()
  }

  async function exportBackup(): Promise<void> {
    const full = window.confirm(
      '完整备份包含明文密钥，仅应保存在可信位置。\n\n确定：导出完整备份（含密钥）\n取消：导出脱敏备份（密钥为空）',
    )
    const response = await sendBackgroundMessage<ExportBackupResult>({
      type: 'exportBackup',
      masked: !full,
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
    setStatus(`已导出 ${response.data.filename}`)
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
                onChange={(event) => setBaseUrl(event.target.value)}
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
          <div className="mt-field-label">加密备份</div>
          <div className="mt-btn-row">
            <button type="button" className="mt-btn mt-btn-sm" onClick={() => fileInput.current?.click()}>
              一键导入 Mac / Docker 备份
            </button>
            <button type="button" className="mt-btn mt-btn-sm" onClick={() => void exportBackup()}>
              导出加密备份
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
          <span className="mt-field-hint">兼容 Mac 客户端与 Docker 导出包，AES-GCM 加密。</span>
        </div>
      </div>

      <div style={{ borderTop: '1px solid var(--mt-border)', paddingTop: 14 }}>
        <div
          className="mt-inline"
          style={{ justifyContent: 'space-between', alignItems: 'flex-start', gap: 12, width: '100%' }}
        >
          <div>
            <div className="mt-opt-sec-title">从服务器同步凭证</div>
            <div className="mt-field-hint">
              从 MyToken Docker 服务端拉取已配置凭证；只同步凭证，不套用服务端偏好设置。
            </div>
          </div>
          <button
            type="button"
            className="mt-btn mt-btn-sm"
            aria-expanded={serverSyncOpen}
            onClick={() => setServerSyncOpen((open) => !open)}
          >
            {serverSyncOpen ? '收起' : '从服务器同步凭证'}
          </button>
        </div>
        {serverSyncOpen && (
          <ServerSyncSection hook={hook} onClose={() => setServerSyncOpen(false)} />
        )}
      </div>
    </section>
  )
}
