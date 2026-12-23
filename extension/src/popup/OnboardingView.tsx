import { useRef, useState } from 'react'
import { BrandLogo } from '../ui/assets/BrandLogo'
import { PlainHttpWarning } from '../ui/components/PlainHttpWarning'
import { sendBackgroundMessage } from '../domain/messages'
import type { ConnectDockerResult, ImportBackupResult } from '../domain/messages'
import {
  confirmedInsecureHttp,
  isInsecureHttpUrl,
  type TestConnectionResult,
} from '../docker/client'
import { originPatternFor } from '../domain/metadata'
import { openOptions } from './openOptions'

type Feedback = { tone: 'ok' | 'error' | 'idle'; text: string }

function canonicalDockerUrl(raw: string): string {
  return raw.trim().replace(/\/+$/, '')
}

const PLAIN_HTTP_CONFIRM_REQUIRED =
  '明文 HTTP 连接需要显式确认：请勾选「我已了解风险，允许使用明文 HTTP 连接」，或改用 https:// 地址'

export function OnboardingView({ onDone }: { onDone: () => void }) {
  const [baseUrl, setBaseUrl] = useState('')
  const [token, setToken] = useState('')
  const [testing, setTesting] = useState(false)
  const [connecting, setConnecting] = useState(false)
  const [dockerFeedback, setDockerFeedback] = useState<Feedback>({ tone: 'idle', text: '' })
  const [backupFeedback, setBackupFeedback] = useState<Feedback>({ tone: 'idle', text: '' })
  const [confirmedUrl, setConfirmedUrl] = useState('')
  const fileInput = useRef<HTMLInputElement>(null)

  const canonicalBaseUrl = canonicalDockerUrl(baseUrl)
  const usesPlainHTTP = isInsecureHttpUrl(canonicalBaseUrl)
  const insecureConfirmed = usesPlainHTTP && confirmedUrl === canonicalBaseUrl

  async function testConnection(): Promise<TestConnectionResult | null> {
    if (!baseUrl.trim() || !token.trim()) {
      setDockerFeedback({ tone: 'error', text: '请填写服务器地址与只读 API Token' })
      return null
    }
    if (usesPlainHTTP && !insecureConfirmed) {
      setDockerFeedback({ tone: 'error', text: PLAIN_HTTP_CONFIRM_REQUIRED })
      return null
    }
    setTesting(true)
    const pattern = originPatternFor(baseUrl)
    if (pattern && typeof chrome !== 'undefined' && chrome.permissions) {
      await chrome.permissions.request({ origins: [pattern] }).catch(() => false)
    }
    const response = await sendBackgroundMessage<TestConnectionResult>({
      type: 'testDocker',
      baseUrl: baseUrl.trim(),
      token: token.trim(),
      allowInsecureLocalHttp: confirmedInsecureHttp(baseUrl, insecureConfirmed),
    })
    setTesting(false)
    if (!response.ok) {
      setDockerFeedback({ tone: 'error', text: response.error })
      return null
    }
    if (response.data.ok) {
      setDockerFeedback({
        tone: 'ok',
        text: `已连通 · ${response.data.enabledCount} 凭证`,
      })
    } else {
      setDockerFeedback({ tone: 'error', text: response.data.error })
    }
    return response.data
  }

  async function connect(): Promise<void> {
    if (usesPlainHTTP && !insecureConfirmed) {
      setDockerFeedback({ tone: 'error', text: PLAIN_HTTP_CONFIRM_REQUIRED })
      return
    }
    setConnecting(true)
    const pattern = originPatternFor(baseUrl)
    if (pattern && typeof chrome !== 'undefined' && chrome.permissions) {
      const granted = await chrome.permissions.request({ origins: [pattern] }).catch(() => false)
      if (!granted) {
        setConnecting(false)
        setDockerFeedback({ tone: 'error', text: '未授予该服务地址的访问权限' })
        return
      }
    }
    const response = await sendBackgroundMessage<ConnectDockerResult>({
      type: 'connectDocker',
      baseUrl: baseUrl.trim(),
      token: token.trim(),
      allowInsecureLocalHttp: confirmedInsecureHttp(baseUrl, insecureConfirmed),
    })
    setConnecting(false)
    if (!response.ok) {
      setDockerFeedback({ tone: 'error', text: response.error })
      return
    }
    if (!response.data.test.ok) {
      setDockerFeedback({ tone: 'error', text: response.data.test.error })
      return
    }
    onDone()
  }

  async function importBackup(file: File): Promise<void> {
    setBackupFeedback({ tone: 'idle', text: '正在解析备份…' })
    const text = await file.text()
    const response = await sendBackgroundMessage<ImportBackupResult>({
      type: 'importBackup',
      json: text,
      mode: 'merge',
      dryRun: false,
    })
    if (!response.ok) {
      setBackupFeedback({ tone: 'error', text: response.error })
      return
    }
    const added = response.data.preview.added.length + response.data.preview.updated.length
    const skipped = response.data.preview.skipped.length
    setBackupFeedback({
      tone: 'ok',
      text: `已导入 ${added} 个凭证${skipped ? `（跳过 ${skipped} 个密钥为空的凭证）` : ''}`,
    })
    onDone()
  }

  return (
    <div
      className="mt-onboard-popup"
      style={{ width: 400, height: 560, overflowY: 'auto' }}
    >
      <div className="mt-onboard-header">
        <BrandLogo size={32} />
        <div>
          <h1 className="mt-onboard-title">欢迎使用 MyToken</h1>
          <p className="mt-onboard-desc">选择数据源开始监控用量，随时可在设置中切换</p>
        </div>
      </div>

      <div className="mt-onboard-cards">
        <section className="mt-mode-choice" data-selected="true">
          <div className="mt-mode-choice-head">
            <span className="mt-mode-choice-title">模式 A · 单机直连模式</span>
          </div>
          <p className="mt-mode-choice-copy">凭证本地加密存储，直接请求各供应商用量接口。</p>
          <div className="mt-btn-row">
            <button type="button" className="mt-btn mt-btn-primary" onClick={() => openOptions('credentials')}>
              直接新增凭证
            </button>
            <button type="button" className="mt-btn" onClick={() => fileInput.current?.click()}>
              一键导入 Mac / Docker 备份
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
          {backupFeedback.text && (
            <p className={backupFeedback.tone === 'ok' ? 'mt-test-ok' : backupFeedback.tone === 'error' ? 'mt-test-error' : 'mt-field-hint'}>
              {backupFeedback.text}
            </p>
          )}
        </section>

        <section className="mt-mode-choice">
          <div className="mt-mode-choice-head">
            <span className="mt-mode-choice-title">模式 B · 连接 Docker 模式</span>
          </div>
          <p className="mt-mode-choice-copy">只读拉取服务端缓存快照，不在插件保存供应商原密钥。</p>
          <label className="mt-field-group">
            <span className="mt-field-label">服务器地址</span>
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
            />
          </label>
          <label className="mt-field-group">
            <span className="mt-field-label">只读 API Token</span>
            <input
              className="mt-input"
              type="password"
              placeholder="mt_..."
              value={token}
              onChange={(event) => setToken(event.target.value)}
            />
          </label>
          {usesPlainHTTP && (
            <PlainHttpWarning
              confirmed={insecureConfirmed}
              onConfirmedChange={(confirmed) =>
                setConfirmedUrl(confirmed ? canonicalBaseUrl : '')
              }
              warnBeforeConnect
            />
          )}
          <div className="mt-btn-row" style={{ justifyContent: 'space-between' }}>
            <div className="mt-inline">
              <button type="button" className="mt-btn mt-btn-sm" onClick={() => void testConnection()} disabled={testing}>
                {testing ? '测试中…' : '测试连接'}
              </button>
              {dockerFeedback.text && (
                <span className={dockerFeedback.tone === 'ok' ? 'mt-test-ok' : 'mt-test-error'}>
                  {dockerFeedback.tone === 'ok' && <span className="mt-dot" style={{ display: 'inline-block', marginRight: 5 }} />}
                  {dockerFeedback.text}
                </span>
              )}
            </div>
            <button
              type="button"
              className="mt-btn"
              onClick={() => void connect()}
              disabled={connecting || !baseUrl.trim() || !token.trim()}
            >
              {connecting ? '连接中…' : '连接并进入'}
            </button>
          </div>
        </section>
      </div>

      <div className="mt-onboard-foot">仅连接配置的用量接口 · 不注入任何网页内容脚本</div>
    </div>
  )
}
