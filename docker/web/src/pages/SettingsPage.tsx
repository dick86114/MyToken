import { useEffect, useState, type ReactNode } from 'react'
import { api } from '../api/client'
import { ApiError } from '../api/errors'
import type { EmbedPolicy } from '../api/types'
import { Icon } from '../components/Icons'
import { Segmented } from '../components/Segmented'
import { navigateTo } from '../hooks/useHashRoute'
import { THEMES, THEME_IDS } from '../theme/palettes'
import { useTheme } from '../theme/ThemeProvider'
import { describeApiError } from '../utils/errors'
import { PasswordSection } from './settings/PasswordSection'

type SaveState = 'idle' | 'saving' | 'saved' | 'local' | 'error'

function Section({
  title,
  subtitle,
  children,
}: {
  title: string
  subtitle?: string
  children: ReactNode
}) {
  const { palette } = useTheme()
  return (
    <section
      className="surface-card space-y-3 rounded-2xl border border-line p-4"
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

export function SettingsPage() {
  const { palette, mode, themeId, setThemeId, appearance, setAppearance, density, setDensity } =
    useTheme()
  const [saveState, setSaveState] = useState<SaveState>('idle')
  const [error, setError] = useState<string | null>(null)
  const [policy, setPolicy] = useState<EmbedPolicy | null>(null)
  const [diagBusy, setDiagBusy] = useState(false)
  const [diagStatus, setDiagStatus] = useState<{ ok: boolean; text: string } | null>(null)

  useEffect(() => {
    setSaveState((current) => (current === 'saving' ? current : 'idle'))
    setError(null)
  }, [themeId, appearance, density])

  useEffect(() => {
    let cancelled = false
    api
      .getEmbedPolicy()
      .then((next) => {
        if (!cancelled) setPolicy(next)
      })
      .catch(() => {
        // Optional overview read.
      })
    return () => {
      cancelled = true
    }
  }, [])

  async function save() {
    setSaveState('saving')
    setError(null)
    try {
      await api.saveSettings({ theme: themeId, appearance, density })
      setSaveState('saved')
    } catch (cause) {
      if (cause instanceof ApiError && [404, 405, 501].includes(cause.status)) {
        setSaveState('local')
        return
      }
      setError(describeApiError(cause))
      setSaveState('error')
    }
  }

  async function exportDiagnostics() {
    setDiagBusy(true)
    setDiagStatus(null)
    try {
      const { blob, filename } = await api.exportDiagnostics()
      triggerDownload(blob, filename)
      setDiagStatus({ ok: true, text: `已导出 ${filename}` })
    } catch (cause) {
      setDiagStatus({ ok: false, text: describeApiError(cause) })
    } finally {
      setDiagBusy(false)
    }
  }

  const statusText =
    saveState === 'saving'
      ? '保存中'
      : saveState === 'saved'
        ? '已保存'
        : saveState === 'local'
          ? '已保存到本地'
          : saveState === 'error'
            ? (error ?? '保存失败')
            : null

  return (
    <div className="h-full overflow-y-auto">
      <div className="center-inner space-y-4 px-5 py-5">
        <div>
          <h2 className="type-title" style={{ color: palette.ink }}>
            系统设置
          </h2>
          <p className="mt-0.5 text-xs" style={{ color: palette.sub }}>
            外观与主题、管理员账号安全策略及脱敏运行诊断导出
          </p>
        </div>

        {/* 1. 外观与主题 */}
        <Section
          title="外观与主题"
          subtitle="中性 Soft White / Carbon Gray 画布，7 套克制强调色与卡片信息密度"
        >
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-xs font-medium" style={{ color: palette.sub }}>
                外观模式
              </span>
              <Segmented
                ariaLabel="外观模式"
                value={appearance}
                onChange={setAppearance}
                options={[
                  { value: 'system', label: '跟随系统' },
                  { value: 'light', label: '浅色' },
                  { value: 'dark', label: '深色' },
                ]}
              />
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <span className="text-xs font-medium" style={{ color: palette.sub }}>
                卡片密度
              </span>
              <Segmented
                ariaLabel="卡片密度"
                value={density}
                onChange={setDensity}
                options={[
                  { value: 'full', label: '完整' },
                  { value: 'compact', label: '简洁' },
                ]}
              />
            </div>
          </div>

          <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-2 lg:grid-cols-4">
            {THEME_IDS.map((id) => {
              const theme = THEMES[id]
              const swatch = theme[mode]
              const active = id === themeId
              return (
                <button
                  key={id}
                  type="button"
                  aria-pressed={active}
                  onClick={() => setThemeId(id)}
                  className="flex items-center justify-between gap-3 rounded-xl border px-3 py-2.5 text-left transition-colors"
                  style={{
                    background: active ? swatch.accentSoft : swatch.tile,
                    borderColor: active ? swatch.accent : swatch.border,
                    boxShadow: active ? `0 0 0 1px ${swatch.accent}` : 'none',
                  }}
                >
                  <span className="min-w-0">
                    <span
                      className="block truncate text-xs font-semibold"
                      style={{ color: swatch.ink }}
                    >
                      {theme.name}
                    </span>
                    <span className="mt-1.5 flex items-center gap-1.5">
                      {[swatch.bg, swatch.card, swatch.accent].map((color, index) => (
                        <span
                          key={index}
                          className="h-3 w-3 rounded-full border border-black/15"
                          style={{ background: color }}
                        />
                      ))}
                    </span>
                  </span>
                  {active ? (
                    <span className="shrink-0" style={{ color: swatch.accent }}>
                      <Icon name="check" size={14} />
                    </span>
                  ) : null}
                </button>
              )
            })}
          </div>

          <div className="flex flex-wrap items-center justify-end gap-2 pt-1">
            {statusText ? (
              <span
                className="text-xs font-medium"
                style={{ color: saveState === 'error' ? 'var(--mt-crit)' : 'var(--mt-ok)' }}
                role="status"
              >
                {statusText}
              </span>
            ) : null}
            <button
              type="button"
              onClick={() => void save()}
              disabled={saveState === 'saving'}
              className="rounded-xl px-4 py-2 text-xs font-semibold disabled:opacity-50"
              style={{ background: palette.accent, color: palette.accentFg }}
            >
              {saveState === 'saving' ? '保存中' : '保存外观设置'}
            </button>
          </div>
        </Section>

        {/* 2. 账号与安全 */}
        <Section
          title="账号与安全"
          subtitle="在线轮换管理员密码（自动吊销其余会话并保留当前登录态）"
        >
          <div className="grid grid-cols-1 gap-4 lg:grid-cols-12">
            <div className="min-w-0 lg:col-span-7">
              <PasswordSection />
            </div>
            <div
              className="min-w-0 space-y-2 rounded-xl border border-line p-3.5 text-xs lg:col-span-5"
              style={{ background: palette.tile, color: palette.sub }}
            >
              <div className="flex items-center gap-1.5 font-semibold" style={{ color: palette.ink }}>
                <Icon name="shield" size={15} active />
                <span>环境变量与 Cookie 安全说明</span>
              </div>
              <p className="leading-relaxed">
                容器重启默认保留修改后的密码；仅当同时设置{' '}
                <code className="font-mono text-ink">MYTOKEN_FORCE_RESET_PASSWORD=true</code>{' '}
                时才由环境变量 <code className="font-mono text-ink">MYTOKEN_ADMIN_PASSWORD</code> 覆盖。
              </p>
              <p className="leading-relaxed">
                Session Cookie 的 <code className="font-mono text-ink">MYTOKEN_COOKIE_SECURE</code>{' '}
                默认为 <code className="font-mono text-ink">auto</code>，自动识别直连 TLS 与反代{' '}
                <code className="font-mono text-ink">X-Forwarded-Proto: https</code>。
              </p>
            </div>
          </div>
        </Section>

        {/* 3. 全局策略与诊断 */}
        <Section
          title="全局策略与诊断"
          subtitle="系统隐私边界总览与一键导出全量脱敏诊断报告"
        >
          <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
            <div
              className="space-y-2 rounded-xl border border-line p-3.5 text-xs"
              style={{ background: palette.tile }}
            >
              <div className="flex items-center justify-between gap-2">
                <span className="font-semibold" style={{ color: palette.ink }}>
                  公开嵌入隐私边界
                </span>
                <button
                  type="button"
                  onClick={() => navigateTo('embed')}
                  className="font-semibold hover:underline"
                  style={{ color: palette.accent }}
                >
                  管理策略 →
                </button>
              </div>
              <div className="space-y-1" style={{ color: palette.sub }}>
                <div>
                  公开端点状态：
                  <span className="font-semibold" style={{ color: policy?.enabled ? 'var(--mt-warn)' : 'var(--mt-ok)' }}>
                    {policy ? (policy.enabled ? '已启用' : '默认关闭（404 保护）') : '默认关闭'}
                  </span>
                </div>
                <div>
                  强制隐藏余额：
                  <span className="font-mono" style={{ color: palette.ink }}>
                    {policy ? (policy.forceHideBalance ? '开启' : '关闭') : '开启'}
                  </span>
                </div>
                <div>
                  CSP frame-ancestors：
                  <span className="font-mono" style={{ color: palette.ink }}>
                    {policy?.frameAncestors ?? "'self'"}
                  </span>
                </div>
              </div>
            </div>

            <div
              className="flex flex-col justify-between gap-3 rounded-xl border border-line p-3.5 text-xs"
              style={{ background: palette.tile }}
            >
              <div className="space-y-1">
                <div className="font-semibold" style={{ color: palette.ink }}>
                  脱敏诊断日志导出
                </div>
                <p style={{ color: palette.sub }}>
                  导出运行配置、SQLite 状态、今日缓存命中率、凭证健康与最近 50 条同步/告警审计（自动脱敏所有密钥与 Bearer Token）。
                </p>
              </div>
              <div className="flex flex-wrap items-center justify-between gap-2">
                {diagStatus ? (
                  <span
                    className="truncate font-mono text-xs"
                    style={{ color: diagStatus.ok ? 'var(--mt-ok)' : 'var(--mt-crit)' }}
                  >
                    {diagStatus.text}
                  </span>
                ) : (
                  <span style={{ color: palette.muted }}>GET /api/v1/diagnostics/export</span>
                )}
                <button
                  type="button"
                  onClick={() => void exportDiagnostics()}
                  disabled={diagBusy}
                  className="inline-flex shrink-0 items-center gap-1.5 rounded-xl border border-line px-3.5 py-2 text-xs font-semibold disabled:opacity-50"
                  style={{ background: palette.card, color: palette.ink }}
                >
                  <Icon name="download" size={14} />
                  <span>{diagBusy ? '导出中…' : '导出脱敏诊断日志'}</span>
                </button>
              </div>
            </div>
          </div>
        </Section>
      </div>
    </div>
  )
}
