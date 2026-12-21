import { useEffect, useState, type ReactNode } from 'react'
import { useOptionalAuth } from '../auth/AuthProvider'
import { api } from '../api/client'
import { ApiError } from '../api/errors'
import type { EmbedPolicy } from '../api/types'
import { Icon } from '../components/Icons'
import { Segmented } from '../components/Segmented'
import { roleLabel } from '../components/SessionMenu'
import { navigateTo } from '../hooks/useHashRoute'
import { MATERIAL_DEFINITIONS, materialThumbnailStyle } from '../theme/materials'
import { THEMES, THEME_IDS } from '../theme/palettes'
import { useTheme } from '../theme/ThemeProvider'
import { describeApiError } from '../utils/errors'
import { formatFrameAncestorsSummary } from '../utils/embedPolicy'
import { AccountSection } from './settings/AccountSection'
import { LLMSection } from './settings/LLMSection'
import { MembersSection } from './settings/MembersSection'
import { PasswordSection } from './settings/PasswordSection'

type SaveState = 'idle' | 'saving' | 'saved' | 'local' | 'error'

function Section({
  id,
  title,
  subtitle,
  children,
}: {
  id?: string
  title: string
  subtitle?: string
  children: ReactNode
}) {
  const { palette } = useTheme()
  return (
    <section
      id={id}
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
  const {
    palette,
    mode,
    themeId,
    setThemeId,
    appearance,
    setAppearance,
    backgroundMaterial,
    setBackgroundMaterial,
  } = useTheme()
  const auth = useOptionalAuth()
  const [saveState, setSaveState] = useState<SaveState>('idle')
  const [error, setError] = useState<string | null>(null)
  const [policy, setPolicy] = useState<EmbedPolicy | null>(null)
  const [diagBusy, setDiagBusy] = useState(false)
  const [diagStatus, setDiagStatus] = useState<{ ok: boolean; text: string } | null>(null)

  useEffect(() => {
    setSaveState((current) => (current === 'saving' ? current : 'idle'))
    setError(null)
  }, [themeId, appearance, backgroundMaterial])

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

  // The AI insights panel links here with ?section=llm; scroll the section into
  // view. LLMSection focuses its master switch once its settings have loaded.
  useEffect(() => {
    if (!window.location.hash.includes('section=llm')) return
    const node = document.getElementById('settings-llm')
    node?.scrollIntoView?.({ behavior: 'smooth', block: 'start' })
  }, [])

  async function save() {
    setSaveState('saving')
    setError(null)
    try {
      await api.saveSettings({ theme: themeId, appearance, backgroundMaterial })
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

  const readOnlyRole = auth?.workspace?.role === 'viewer'
  const statusText =
    saveState === 'saving'
      ? '同步中'
      : saveState === 'saved'
        ? '已同步到服务器'
        : saveState === 'local'
          ? '仅保存在本机'
          : saveState === 'error'
            ? (error ?? '同步失败')
            : null

  return (
    <div className="h-full overflow-y-auto">
      <div className="center-inner space-y-4 px-5 py-5">
        <div>
          <h2 className="type-title" style={{ color: palette.ink }}>
            系统设置
          </h2>
          <p className="mt-0.5 text-xs" style={{ color: palette.sub }}>
            外观与主题、账号安全、实例用户与空间成员管理及脱敏运行诊断导出
          </p>
        </div>

        {/* 1. 外观与主题 */}
        <Section
          title="外观与主题"
          subtitle="中性 Soft White / Carbon Gray 画布、7 套克制强调色与 5 款背景材质"
        >
          <div className="flex flex-wrap items-center justify-between gap-3 pt-0.5">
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

          <div className="space-y-2">
            <div className="text-xs font-medium" style={{ color: palette.sub }}>
              主题配色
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
          </div>

          <div className="space-y-2 border-t border-line pt-3">
            <div className="flex flex-wrap items-baseline justify-between gap-2">
              <span className="text-xs font-medium" style={{ color: palette.sub }}>
                背景材质
              </span>
              <span className="text-xs" style={{ color: palette.muted }}>
                覆盖全局画布；液态玻璃同时为卡片与侧栏叠加轻透磨砂与折光边
              </span>
            </div>
            <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-3 md:grid-cols-5">
              {MATERIAL_DEFINITIONS.map((item) => {
                const active = item.id === backgroundMaterial
                const isLiquidGlass = item.id === 'liquidGlass'
                const dark = mode === 'dark'
                const miniCardFill = isLiquidGlass
                  ? dark
                    ? 'rgba(20, 24, 34, 0.44)'
                    : 'rgba(255, 255, 255, 0.46)'
                  : palette.card
                const miniCardBorder = isLiquidGlass
                  ? dark
                    ? 'rgba(255, 255, 255, 0.34)'
                    : 'rgba(255, 255, 255, 0.85)'
                  : palette.border
                const miniPillFill = isLiquidGlass
                  ? dark
                    ? 'rgba(255, 255, 255, 0.34)'
                    : 'rgba(255, 255, 255, 0.72)'
                  : palette.accentSoft
                return (
                  <button
                    key={item.id}
                    type="button"
                    aria-pressed={active}
                    data-material-option={item.id}
                    title={item.caption}
                    onClick={() => setBackgroundMaterial(item.id)}
                    className="flex flex-col items-center gap-1.5 rounded-xl border p-2 text-center transition-colors"
                    style={{
                      background: active ? palette.accentSoft : palette.tile,
                      borderColor: active ? palette.accent : palette.border,
                      boxShadow: active ? `0 0 0 1px ${palette.accent}` : 'none',
                    }}
                  >
                    <span
                      aria-hidden="true"
                      className="relative flex h-10 w-full flex-col justify-between overflow-hidden rounded-lg p-1.5"
                      style={{
                        ...materialThumbnailStyle(item.id, mode, palette.accent),
                        border: `1px solid ${active ? palette.accent : palette.borderStrong}`,
                      }}
                    >
                      <span className="flex items-center justify-between gap-1">
                        <span className="flex items-center gap-1">
                          <span
                            className="h-1.5 w-1.5 rounded-full"
                            style={{ background: palette.accent }}
                          />
                          <span
                            className="h-[3px] w-6 rounded-full opacity-60"
                            style={{ background: palette.ink }}
                          />
                        </span>
                        <span
                          className="h-1 w-3 rounded-full"
                          style={{ background: miniPillFill }}
                        />
                      </span>
                      <span
                        className="h-3.5 w-full rounded-[4px]"
                        style={{
                          background: miniCardFill,
                          border: `1px solid ${miniCardBorder}`,
                        }}
                      />
                    </span>
                    <span
                      className={`truncate text-xs ${active ? 'font-semibold' : 'font-medium'}`}
                      style={{ color: active ? palette.ink : palette.sub }}
                    >
                      {item.name}
                    </span>
                  </button>
                )
              })}
            </div>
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
              disabled={saveState === 'saving' || readOnlyRole}
              title={
                readOnlyRole
                  ? '只读角色不能修改空间设置'
                  : '外观已在当前浏览器实时生效；同步后，新浏览器会沿用这些设置'
              }
              className="rounded-xl px-4 py-2 text-xs font-semibold disabled:opacity-50"
              style={{ background: palette.accent, color: palette.accentFg }}
            >
              {saveState === 'saving' ? '同步中' : '同步到服务器'}
            </button>
          </div>
        </Section>

        {/* 2. 账号与安全 */}
        <Section
          title="账号与安全"
          subtitle="在线轮换当前登录账号的密码（自动吊销其余会话并保留当前登录态）"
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

        {/* 3. 账号（仅实例管理员） */}
        {auth?.user?.isInstanceAdmin ? (
          <Section
            id="settings-accounts"
            title="账号"
            subtitle="实例管理员管理登录账号：新建用户、禁用/启用与重置密码"
          >
            <AccountSection currentUserId={auth.user.id} />
          </Section>
        ) : null}

        {/* 4. 成员（owner/admin 可管理，其他角色只读） */}
        {auth?.workspace ? (
          <Section
            id="settings-members"
            title="成员"
            subtitle={
              auth.workspace.role === 'owner' || auth.workspace.role === 'admin'
                ? `当前空间「${auth.workspace.name}」：按用户名添加成员、调整角色与移除成员`
                : `当前空间「${auth.workspace.name}」成员列表（当前角色：${roleLabel(
                    auth.workspace.role,
                  )}，只读）`
            }
          >
            <MembersSection
              role={auth.workspace.role}
              currentUserId={auth.user?.id}
            />
          </Section>
        ) : null}

        {/* 5. AI 分析 */}
        <Section
          id="settings-llm"
          title="AI 分析"
          subtitle="配置「趋势统计」页 AI 分析的供应商、模型与 API Key；实例级设置仅实例管理员可修改"
        >
          <LLMSection canEdit={auth ? auth.user?.isInstanceAdmin === true : undefined} />
        </Section>

        {/* 6. 全局策略与诊断 */}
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
                  网页嵌入范围：
                  <span className="font-medium" style={{ color: palette.ink }}>
                    {formatFrameAncestorsSummary(policy?.frameAncestors)}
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
                  导出运行配置、SQLite 状态、24h 同步健康与运行统计、凭证健康与最近 50 条同步/告警审计（自动脱敏所有密钥与 Bearer Token）。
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
