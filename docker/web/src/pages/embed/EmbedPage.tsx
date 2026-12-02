import { useEffect, useMemo, useState } from 'react'
import { api } from '../../api/client'
import {
  DEFAULT_EMBED_OPTIONS,
  buildBadgeUrl,
  buildEmbedUrl,
  buildHomepageYaml,
  buildIframeCode,
  buildScriptableJs,
} from '../../api/embed'
import type {
  AccountSummary,
  CreateShareInput,
  CreateShareResult,
  EmbedOptions,
  EmbedPolicy,
  ShareLink,
} from '../../api/types'
import { Icon } from '../../components/Icons'
import { Segmented } from '../../components/Segmented'
import { useSummary } from '../../data/SummaryProvider'
import { THEMES, THEME_IDS, type ThemeId } from '../../theme/palettes'
import { useTheme } from '../../theme/ThemeProvider'
import { copyText } from '../../utils/clipboard'
import { describeApiError } from '../../utils/errors'
import {
  EMBED_FRAME_PRESET_OPTIONS,
  parseFrameAncestorsPolicy,
  serializeFrameAncestorsPolicy,
  type EmbedFramePreset,
} from '../../utils/embedPolicy'
import { formatAccountOptionLabel } from '../../utils/format'
import { SectionCard } from '../mcp/Card'

interface AccountOption {
  id: string
  name: string
  providerId: string
  enabled?: boolean
  healthStatus?: string
}

type SnippetTab = 'iframe' | 'homepage' | 'scriptable'

const MODE_OPTIONS = [
  { value: 'light', label: '浅色' },
  { value: 'dark', label: '深色' },
  { value: 'auto', label: '自动' },
] as const

const DENSITY_OPTIONS = [
  { value: 'full', label: '完整' },
  { value: 'compact', label: '简洁' },
] as const

const COLS_OPTIONS = [
  { value: '1', label: '1' },
  { value: '2', label: '2' },
  { value: '3', label: '3' },
] as const

const SNIPPET_TAB_OPTIONS: ReadonlyArray<{ value: SnippetTab; label: string }> = [
  { value: 'iframe', label: 'iframe' },
  { value: 'homepage', label: 'Homepage YAML' },
  { value: 'scriptable', label: 'Scriptable JS' },
]

const SHARE_EXPIRY_OPTIONS = [
  { value: 7, label: '7 天' },
  { value: 30, label: '30 天' },
  { value: 90, label: '90 天' },
  { value: 0, label: '永久' },
] as const

const DEFAULT_POLICY: EmbedPolicy = {
  enabled: false,
  requireToken: false,
  forceHideBalance: true,
  frameAncestors: "'self'",
}

export function buildCreateShareInput(
  options: EmbedOptions,
  hideBalance: boolean,
  expiryDays: number,
): CreateShareInput {
  return {
    theme: options.theme,
    mode: options.mode,
    hideBalance,
    credentialIds: [...options.ids],
    ...(expiryDays > 0 ? { expiresInDays: expiryDays } : {}),
  }
}

export function formatShareExpiry(expiresAt: number | null): string {
  if (expiresAt === null) return '永久'
  return new Date(expiresAt * 1000).toLocaleString('zh-CN', { hour12: false })
}

function toAccountOptions(accounts: AccountSummary[]): AccountOption[] {
  return accounts.map((account) => ({
    id: account.id,
    name: account.name,
    providerId: account.providerId,
    enabled: account.enabled,
    healthStatus: account.healthStatus,
  }))
}

function PolicySwitch({
  label,
  description,
  checked,
  disabled,
  onToggle,
}: {
  label: string
  description: string
  checked: boolean
  disabled: boolean
  onToggle: () => void
}) {
  const { palette } = useTheme()
  return (
    <div
      className="flex items-center justify-between gap-3 rounded-xl border border-line px-3 py-2.5"
      style={{ background: palette.tile }}
    >
      <div className="min-w-0">
        <div className="text-xs font-semibold" style={{ color: palette.ink }}>
          {label}
        </div>
        <div className="mt-0.5 text-xs" style={{ color: palette.sub }}>
          {description}
        </div>
      </div>
      <button
        type="button"
        role="switch"
        aria-checked={checked}
        aria-label={label}
        disabled={disabled}
        onClick={onToggle}
        className="relative h-5 w-9 shrink-0 rounded-full border transition-colors disabled:opacity-50"
        style={{
          background: checked ? palette.accent : palette.card,
          borderColor: checked ? palette.accent : palette.borderStrong,
        }}
      >
        <span
          aria-hidden="true"
          className="absolute top-0.5 h-3.5 w-3.5 rounded-full transition-transform"
          style={{
            left: 2,
            transform: checked ? 'translateX(16px)' : 'none',
            background: checked ? palette.accentFg : palette.sub,
          }}
        />
      </button>
    </div>
  )
}

export interface EmbedPolicyCardProps {
  policy: EmbedPolicy
  busy: boolean
  error: string | null
  notice: string | null
  onToggleField: (key: 'enabled' | 'forceHideBalance' | 'requireToken') => void
  onSaveFrameAncestors: (frameAncestors: string) => void
}

export function EmbedPolicyCard({
  policy,
  busy,
  error,
  notice,
  onToggleField,
  onSaveFrameAncestors,
}: EmbedPolicyCardProps) {
  const { palette } = useTheme()
  const parsedPolicy = useMemo(
    () => parseFrameAncestorsPolicy(policy.frameAncestors),
    [policy.frameAncestors],
  )
  const [preset, setPreset] = useState<EmbedFramePreset>(parsedPolicy.preset)
  const [customInput, setCustomInput] = useState<string>(() => parsedPolicy.customOrigins.join('\n'))
  const [localError, setLocalError] = useState<string | null>(null)

  useEffect(() => {
    setPreset(parsedPolicy.preset)
    if (parsedPolicy.preset === 'custom') {
      setCustomInput(parsedPolicy.customOrigins.join('\n'))
    }
    setLocalError(null)
  }, [parsedPolicy])

  const selectedOption =
    EMBED_FRAME_PRESET_OPTIONS.find((item) => item.value === preset) ??
    EMBED_FRAME_PRESET_OPTIONS[0]
  const displayError = localError ?? error

  function handleSave() {
    const result = serializeFrameAncestorsPolicy(preset, customInput)
    if (result.error) {
      setLocalError(result.error)
      return
    }
    setLocalError(null)
    onSaveFrameAncestors(result.value)
  }

  return (
    <SectionCard
      title="公开嵌入安全策略"
      action={
        <span
          className="inline-flex items-center gap-1.5 rounded-lg px-2.5 py-1 text-xs font-semibold"
          style={{
            background: policy.enabled ? 'var(--mt-warn-soft)' : 'var(--mt-ok-soft)',
            color: policy.enabled ? 'var(--mt-warn)' : 'var(--mt-ok)',
          }}
        >
          <Icon name="shield" size={14} active={!policy.enabled} />
          <span>{policy.enabled ? '公开嵌入已开启' : '默认安全已收敛'}</span>
        </span>
      }
    >
      <div className="grid grid-cols-1 gap-2.5 md:grid-cols-3">
        <PolicySwitch
          label="开启公开嵌入与状态徽章"
          description="关闭后公开嵌入卡片与徽章链接将拦截访问（返回 404），仅保留私密分享链接。"
          checked={policy.enabled}
          disabled={busy}
          onToggle={() => onToggleField('enabled')}
        />
        <PolicySwitch
          label="强制隐藏账户余额"
          description="由服务端统一屏蔽金额与币种，防止公开嵌入或链接参数泄露余额。"
          checked={policy.forceHideBalance}
          disabled={busy}
          onToggle={() => onToggleField('forceHideBalance')}
        />
        <PolicySwitch
          label="仅限持访问令牌访问"
          description="开启后公开嵌入与徽章必须携带具备「嵌入权限」的 API 令牌，阻止匿名直接访问。"
          checked={policy.requireToken}
          disabled={busy}
          onToggle={() => onToggleField('requireToken')}
        />
      </div>

      <div className="space-y-2 pt-1">
        <div className="flex flex-col gap-2 sm:flex-row sm:items-end">
          <div className="min-w-0 flex-1 space-y-1">
            <label
              htmlFor="embed-frame-preset"
              className="block text-xs font-semibold"
              style={{ color: palette.ink }}
            >
              允许嵌入到其他网页
            </label>
            <p className="text-xs" style={{ color: palette.sub }}>
              控制哪些网站可以通过 iframe 嵌套本服务卡片（无需手写技术语法）。
            </p>
            <select
              id="embed-frame-preset"
              data-testid="embed-frame-preset"
              value={preset}
              disabled={busy}
              onChange={(event) => {
                const next = event.target.value as EmbedFramePreset
                setPreset(next)
                setLocalError(null)
              }}
              className="h-9 w-full rounded-xl border border-line px-3 text-xs font-medium disabled:opacity-50"
              style={{ background: palette.tile, color: palette.ink }}
            >
              {EMBED_FRAME_PRESET_OPTIONS.map((option) => (
                <option key={option.value} value={option.value}>
                  {option.label}
                </option>
              ))}
            </select>
          </div>
          <button
            type="button"
            onClick={handleSave}
            disabled={busy}
            className="h-9 shrink-0 rounded-xl px-4 text-xs font-semibold disabled:opacity-50"
            style={{ background: palette.accent, color: palette.accentFg }}
          >
            {busy ? '保存中' : '保存策略'}
          </button>
        </div>

        <p
          className="text-xs"
          style={{ color: preset === 'all' ? 'var(--mt-warn)' : palette.sub }}
        >
          {selectedOption.description}
        </p>

        {preset === 'custom' ? (
          <div
            className="space-y-1.5 rounded-xl border border-line p-3"
            style={{ background: palette.tile }}
          >
            <label
              htmlFor="embed-custom-origins"
              className="block text-xs font-semibold"
              style={{ color: palette.ink }}
            >
              允许嵌入的网站地址
            </label>
            <textarea
              id="embed-custom-origins"
              data-testid="embed-custom-origins"
              rows={2}
              value={customInput}
              disabled={busy}
              onChange={(event) => {
                setCustomInput(event.target.value)
                if (localError) setLocalError(null)
              }}
              placeholder={'https://home.example.com\nhttp://192.168.31.10:3000'}
              className="w-full rounded-xl border border-line px-3 py-2 font-mono text-xs disabled:opacity-50"
              style={{ background: palette.card, color: palette.ink }}
            />
            <p className="text-xs" style={{ color: palette.sub }}>
              支持空格或换行分隔多个地址，无需手填单引号或技术语法；保存时自动保留本站预览权限。
            </p>
          </div>
        ) : null}
      </div>

      <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
        <span style={{ color: palette.sub }}>
          私密分享链接（/share/:token）独立运行，不受公开嵌入开关限制。
        </span>
        {displayError ? (
          <span role="alert" style={{ color: 'var(--mt-crit)' }}>
            {displayError}
          </span>
        ) : notice ? (
          <span role="status" style={{ color: 'var(--mt-ok)' }}>
            {notice}
          </span>
        ) : null}
      </div>
    </SectionCard>
  )
}

export interface EmbedConfigCardProps {
  options: EmbedOptions
  accounts: AccountOption[]
  iframeCode: string
  copied: string | null
  baseUrl?: string
  requireToken?: boolean
  onChange: (patch: Partial<EmbedOptions>) => void
  onToggleAccount: (id: string) => void
  onCopy: (field: string, text: string) => void
}

export function EmbedConfigCard({
  options,
  accounts,
  iframeCode,
  copied,
  baseUrl = '',
  requireToken = false,
  onChange,
  onToggleAccount,
  onCopy,
}: EmbedConfigCardProps) {
  const { palette } = useTheme()
  const [snippetTab, setSnippetTab] = useState<SnippetTab>('iframe')
  const inputStyle = { background: palette.tile, color: palette.ink }
  const labelClass = 'text-xs font-medium'

  const snippet = useMemo(() => {
    if (snippetTab === 'homepage') return buildHomepageYaml(baseUrl, options, requireToken)
    if (snippetTab === 'scriptable') return buildScriptableJs(baseUrl, options, requireToken)
    return iframeCode
  }, [snippetTab, baseUrl, options, requireToken, iframeCode])

  const copyLabel =
    copied === snippetTab
      ? '已复制'
      : snippetTab === 'iframe'
        ? '复制 iframe'
        : snippetTab === 'homepage'
          ? '复制 YAML'
          : '复制脚本'

  return (
    <SectionCard title="嵌入配置">
      <div className="space-y-2.5">
        <div className="flex items-center justify-between gap-2">
          <label htmlFor="embed-theme" className={labelClass} style={{ color: palette.ink }}>
            主题
          </label>
          <select
            id="embed-theme"
            value={options.theme}
            onChange={(event) => onChange({ theme: event.target.value as ThemeId })}
            className="rounded-lg border border-line px-2 py-1 text-xs"
            style={inputStyle}
          >
            {THEME_IDS.map((id) => (
              <option key={id} value={id}>
                {THEMES[id].name}
              </option>
            ))}
          </select>
        </div>

        <div className="flex items-center justify-between gap-2">
          <span className={labelClass} style={{ color: palette.ink }}>
            模式
          </span>
          <Segmented
            ariaLabel="嵌入模式"
            value={options.mode}
            onChange={(mode) => onChange({ mode })}
            options={MODE_OPTIONS}
          />
        </div>

        <div className="flex items-center justify-between gap-2">
          <span className={labelClass} style={{ color: palette.ink }}>
            密度
          </span>
          <Segmented
            ariaLabel="嵌入密度"
            value={options.density}
            onChange={(density) => onChange({ density })}
            options={DENSITY_OPTIONS}
          />
        </div>

        <div className="flex items-center justify-between gap-2">
          <span className={labelClass} style={{ color: palette.ink }}>
            列数
          </span>
          <Segmented
            ariaLabel="嵌入列数"
            value={String(options.cols)}
            onChange={(cols) => onChange({ cols: Number(cols) as 1 | 2 | 3 })}
            options={COLS_OPTIONS}
          />
        </div>

        <label className="flex items-center gap-2 text-xs" style={{ color: palette.ink }}>
          <input
            type="checkbox"
            checked={options.transparent}
            onChange={(event) => onChange({ transparent: event.target.checked })}
          />
          透明背景
        </label>
        <label className="flex items-center gap-2 text-xs" style={{ color: palette.ink }}>
          <input
            type="checkbox"
            checked={options.hideBalance}
            onChange={(event) => onChange({ hideBalance: event.target.checked })}
          />
          隐藏余额
        </label>

        <fieldset>
          <legend className={labelClass} style={{ color: palette.ink }}>
            凭证
          </legend>
          <div
            className="mt-1 max-h-32 space-y-1 overflow-y-auto rounded-lg border border-line p-2"
            style={{ background: palette.tile }}
          >
            {accounts.length === 0 ? (
              <p className="text-xs" style={{ color: palette.sub }}>
                暂无凭证
              </p>
            ) : (
              accounts.map((account) => (
                <label
                  key={account.id}
                  className="flex items-center gap-2 text-xs"
                  style={{ color: palette.ink }}
                >
                  <input
                    type="checkbox"
                    checked={options.ids.includes(account.id)}
                    onChange={() => onToggleAccount(account.id)}
                  />
                  <span className="truncate">{formatAccountOptionLabel(account)}</span>
                </label>
              ))
            )}
          </div>
        </fieldset>

        <div className="flex items-center justify-between gap-2 pt-1">
          <span className={labelClass} style={{ color: palette.ink }}>
            接入模板
          </span>
          <Segmented
            ariaLabel="接入模板"
            value={snippetTab}
            onChange={setSnippetTab}
            options={SNIPPET_TAB_OPTIONS}
          />
        </div>

        <pre
          className="overflow-x-auto whitespace-pre-wrap break-all rounded-lg border border-line p-2.5 font-mono text-xs"
          style={{ background: palette.tile, color: palette.ink }}
        >
          {snippet}
        </pre>
        <button
          type="button"
          onClick={() => onCopy(snippetTab, snippet)}
          className="w-full rounded-xl py-2 text-xs font-semibold"
          style={{ background: palette.accent, color: palette.accentFg }}
        >
          {copyLabel}
        </button>
      </div>
    </SectionCard>
  )
}

export interface ShareLinksCardProps {
  shares: ShareLink[]
  created: CreateShareResult | null
  busy: boolean
  error: string | null
  expiryDays: number
  hideBalance: boolean
  copied: string | null
  onExpiryDays: (days: number) => void
  onHideBalance: (value: boolean) => void
  onCreate: () => void
  onRevoke: (id: string) => void
  onCopy: (field: string, text: string) => void
}

export function ShareLinksCard({
  shares,
  created,
  busy,
  error,
  expiryDays,
  hideBalance,
  copied,
  onExpiryDays,
  onHideBalance,
  onCreate,
  onRevoke,
  onCopy,
}: ShareLinksCardProps) {
  const { palette } = useTheme()
  const shareUrl = created
    ? `${typeof window === 'undefined' ? '' : window.location.origin}${created.path}`
    : ''

  return (
    <SectionCard title="分享链接">
      <div className="flex flex-wrap items-center gap-3 text-xs">
        <label className="flex items-center gap-2" style={{ color: palette.ink }}>
          有效期
          <select
            value={String(expiryDays)}
            onChange={(event) => onExpiryDays(Number(event.target.value))}
            className="rounded-lg border border-line px-2 py-1 text-xs"
            style={{ background: palette.tile, color: palette.ink }}
          >
            {SHARE_EXPIRY_OPTIONS.map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </select>
        </label>
        <label className="flex items-center gap-2" style={{ color: palette.ink }}>
          <input
            type="checkbox"
            checked={hideBalance}
            onChange={(event) => onHideBalance(event.target.checked)}
          />
          隐藏余额
        </label>
        <button
          type="button"
          onClick={onCreate}
          disabled={busy}
          className="ml-auto rounded-lg px-3 py-1.5 text-xs font-semibold disabled:opacity-50"
          style={{ background: palette.accent, color: palette.accentFg }}
        >
          {busy ? '创建中' : '创建链接'}
        </button>
      </div>

      {error ? (
        <p className="text-xs" role="alert" style={{ color: 'var(--mt-crit)' }}>
          {error}
        </p>
      ) : null}

      {created ? (
        <div
          className="space-y-2 rounded-xl border p-3"
          style={{ borderColor: palette.accent, background: palette.accentSoft }}
        >
          <div className="flex items-center justify-between gap-2 text-xs">
            <span className="font-semibold" style={{ color: palette.ink }}>
              分享链接
            </span>
            <span style={{ color: palette.sub }}>仅显示一次</span>
          </div>
          <div
            className="break-all rounded-lg border border-line px-2.5 py-2 font-mono text-xs"
            style={{ background: palette.tile, color: palette.ink }}
          >
            {shareUrl}
          </div>
          <button
            type="button"
            onClick={() => onCopy('share', shareUrl)}
            className="w-full rounded-lg border border-line px-2.5 py-1.5 text-xs font-semibold"
            style={{ color: palette.ink, background: palette.card }}
          >
            {copied === 'share' ? '已复制' : '复制链接'}
          </button>
        </div>
      ) : null}

      <div className="space-y-1.5">
        {shares.length === 0 ? (
          <p className="text-xs" style={{ color: palette.sub }}>
            暂无分享链接
          </p>
        ) : (
          shares.map((share) => (
            <div
              key={share.id}
              className="flex items-center justify-between gap-2 border-t border-line pt-1.5 text-xs first:border-t-0 first:pt-0"
            >
              <div className="min-w-0">
                <div className="truncate font-mono tabular-nums" style={{ color: palette.ink }}>
                  {share.theme} · {share.mode} · {share.hideBalance ? '隐藏余额' : '显示余额'}
                </div>
                <div className="truncate font-mono tabular-nums" style={{ color: palette.sub }}>
                  有效期至 {formatShareExpiry(share.expiresAt)}
                </div>
              </div>
              <button
                type="button"
                onClick={() => onRevoke(share.id)}
                className="shrink-0 rounded-lg border border-line px-2 py-1 text-xs font-semibold"
                style={{ color: 'var(--mt-crit)', background: palette.card }}
              >
                撤销
              </button>
            </div>
          ))
        )}
      </div>
    </SectionCard>
  )
}

export interface BadgeCardProps {
  accounts: AccountOption[]
  target: string
  hideBalance: boolean
  badgeUrl: string
  copied: string | null
  embedEnabled?: boolean
  onTarget: (target: string) => void
  onHideBalance: (value: boolean) => void
  onCopy: (field: string, text: string) => void
}

export function BadgeCard({
  accounts,
  target,
  hideBalance,
  badgeUrl,
  copied,
  embedEnabled = true,
  onTarget,
  onHideBalance,
  onCopy,
}: BadgeCardProps) {
  const { palette } = useTheme()
  return (
    <SectionCard title="状态徽章">
      <div className="space-y-2.5 text-xs">
        <div className="flex items-center justify-between gap-2">
          <label htmlFor="badge-target" style={{ color: palette.ink }}>
            目标
          </label>
          <select
            id="badge-target"
            value={target}
            onChange={(event) => onTarget(event.target.value)}
            className="max-w-[68%] rounded-lg border border-line px-2 py-1 text-xs"
            style={{ background: palette.tile, color: palette.ink }}
          >
            <option value="summary">汇总</option>
            {accounts.map((account) => (
              <option key={account.id} value={account.id}>
                {formatAccountOptionLabel(account)}
              </option>
            ))}
          </select>
        </div>
        <label className="flex items-center gap-2" style={{ color: palette.ink }}>
          <input
            type="checkbox"
            checked={hideBalance}
            onChange={(event) => onHideBalance(event.target.checked)}
          />
          隐藏余额
        </label>
        <div
          className="flex min-h-10 items-center rounded-lg border border-line px-2.5 py-2"
          style={{ background: palette.tile }}
        >
          {embedEnabled ? (
            <img src={badgeUrl} alt="徽章预览" className="h-5" />
          ) : (
            <span style={{ color: palette.sub }}>公开嵌入已关闭 · 开启上方策略后可预览徽章</span>
          )}
        </div>
        <pre
          className="overflow-x-auto whitespace-pre-wrap break-all rounded-lg border border-line p-2.5 font-mono text-xs"
          style={{ background: palette.tile, color: palette.ink }}
        >
          {badgeUrl}
        </pre>
        <button
          type="button"
          onClick={() => onCopy('badge', badgeUrl)}
          className="w-full rounded-xl border border-line py-1.5 text-xs font-semibold"
          style={{ color: palette.ink, background: palette.card }}
        >
          {copied === 'badge' ? '已复制' : '复制徽章地址'}
        </button>
      </div>
    </SectionCard>
  )
}

export function EmbedPage() {
  const { palette, themeId, appearance } = useTheme()
  const { summary } = useSummary()
  const accounts = useMemo(() => toAccountOptions(summary?.accounts ?? []), [summary])

  const [policy, setPolicy] = useState<EmbedPolicy>(DEFAULT_POLICY)
  const [policyBusy, setPolicyBusy] = useState(false)
  const [policyError, setPolicyError] = useState<string | null>(null)
  const [policyNotice, setPolicyNotice] = useState<string | null>(null)

  const [options, setOptions] = useState<EmbedOptions>(() => ({
    ...DEFAULT_EMBED_OPTIONS,
    theme: themeId,
    mode: appearance === 'system' ? 'auto' : appearance,
    hideBalance: true,
  }))
  const [copied, setCopied] = useState<string | null>(null)
  const [shares, setShares] = useState<ShareLink[]>([])
  const [createdShare, setCreatedShare] = useState<CreateShareResult | null>(null)
  const [shareBusy, setShareBusy] = useState(false)
  const [shareError, setShareError] = useState<string | null>(null)
  const [shareExpiryDays, setShareExpiryDays] = useState(30)
  const [shareHideBalance, setShareHideBalance] = useState(false)
  const [badgeTarget, setBadgeTarget] = useState('summary')
  const [badgeHideBalance, setBadgeHideBalance] = useState(false)

  const baseUrl = typeof window === 'undefined' ? '' : window.location.origin
  const embedUrl = useMemo(() => buildEmbedUrl(baseUrl, options), [baseUrl, options])
  const iframeCode = useMemo(() => buildIframeCode(embedUrl), [embedUrl])
  const badgeUrl = useMemo(
    () => buildBadgeUrl(baseUrl, badgeTarget, badgeHideBalance),
    [baseUrl, badgeTarget, badgeHideBalance],
  )

  useEffect(() => {
    let cancelled = false
    api
      .listShares()
      .then((list) => {
        if (!cancelled) setShares(list)
      })
      .catch((cause: unknown) => {
        if (!cancelled) setShareError(describeApiError(cause))
      })
    api
      .getEmbedPolicy()
      .then((loaded) => {
        if (!cancelled) setPolicy(loaded)
      })
      .catch((cause: unknown) => {
        if (!cancelled) setPolicyError(describeApiError(cause))
      })
    return () => {
      cancelled = true
    }
  }, [])

  async function persistPolicy(patch: Partial<EmbedPolicy>, noticeMessage: string) {
    setPolicyBusy(true)
    setPolicyError(null)
    setPolicyNotice(null)
    try {
      const updated = await api.updateEmbedPolicy(patch)
      setPolicy(updated)
      setPolicyNotice(noticeMessage)
    } catch (cause) {
      setPolicyError(describeApiError(cause))
    } finally {
      setPolicyBusy(false)
    }
  }

  function togglePolicyField(key: 'enabled' | 'forceHideBalance' | 'requireToken') {
    const nextValue = !policy[key]
    void persistPolicy({ [key]: nextValue }, '安全策略已更新')
  }

  function updateOptions(patch: Partial<EmbedOptions>) {
    setOptions((current) => ({ ...current, ...patch }))
  }

  function toggleAccount(id: string) {
    setOptions((current) => ({
      ...current,
      ids: current.ids.includes(id)
        ? current.ids.filter((candidate) => candidate !== id)
        : [...current.ids, id],
    }))
  }

  async function copy(field: string, text: string) {
    const ok = await copyText(text)
    if (!ok) return
    setCopied(field)
    window.setTimeout(() => {
      setCopied((current) => (current === field ? null : current))
    }, 2000)
  }

  async function createShare() {
    setShareBusy(true)
    setShareError(null)
    try {
      const result = await api.createShare(
        buildCreateShareInput(options, shareHideBalance, shareExpiryDays),
      )
      setCreatedShare(result)
      setShares((current) => [result.share, ...current])
    } catch (cause) {
      setShareError(describeApiError(cause))
    } finally {
      setShareBusy(false)
    }
  }

  async function revokeShare(id: string) {
    if (!window.confirm('撤销后该链接立即失效，继续？')) return
    setShareError(null)
    try {
      await api.revokeShare(id)
      setShares((current) => current.filter((share) => share.id !== id))
      setCreatedShare((current) => (current && current.share.id === id ? null : current))
    } catch (cause) {
      setShareError(describeApiError(cause))
    }
  }

  return (
    <div className="h-full min-w-0 overflow-y-auto">
      <div className="center-inner space-y-4 px-5 py-5">
        <div>
          <h2 className="type-title" style={{ color: palette.ink }}>
            嵌入与分享
          </h2>
          <p className="mt-0.5 text-xs" style={{ color: palette.sub }}>
            配置公开嵌入访问安全边界、生成只读私密分享链接与状态徽章
          </p>
        </div>

        <EmbedPolicyCard
          policy={policy}
          busy={policyBusy}
          error={policyError}
          notice={policyNotice}
          onToggleField={togglePolicyField}
          onSaveFrameAncestors={(frameAncestors) =>
            void persistPolicy({ frameAncestors }, '网页嵌入范围已保存')
          }
        />

        <div className="grid grid-cols-1 items-start gap-4 lg:grid-cols-12">
          <div className="min-w-0 lg:col-span-5">
            <EmbedConfigCard
              options={options}
              accounts={accounts}
              iframeCode={iframeCode}
              copied={copied}
              baseUrl={baseUrl}
              requireToken={policy.requireToken}
              onChange={updateOptions}
              onToggleAccount={toggleAccount}
              onCopy={(field, text) => void copy(field, text)}
            />
          </div>
          <div className="min-w-0 lg:col-span-7">
            <SectionCard title="实时预览">
              {!policy.enabled ? (
                <div
                  className="flex h-[320px] flex-col items-center justify-center gap-2 rounded-2xl border border-line p-6 text-center"
                  style={{ background: palette.tile }}
                >
                  <span style={{ color: 'var(--mt-ok)' }}>
                    <Icon name="shield" size={28} active />
                  </span>
                  <div className="text-sm font-semibold" style={{ color: palette.ink }}>
                    公开嵌入处于关闭保护态
                  </div>
                  <p className="max-w-md text-xs leading-relaxed" style={{ color: palette.sub }}>
                    当前公开嵌入卡片与状态徽章均已关闭访问，不会匿名暴露账户配额或余额。如需在主页或看板嵌入，请在上方开启「开启公开嵌入与状态徽章」。
                  </p>
                </div>
              ) : policy.requireToken ? (
                <div
                  className="flex h-[320px] flex-col items-center justify-center gap-2 rounded-2xl border border-line p-6 text-center"
                  style={{ background: palette.tile }}
                >
                  <span style={{ color: palette.accent }}>
                    <Icon name="lock" size={26} active />
                  </span>
                  <div className="text-sm font-semibold" style={{ color: palette.ink }}>
                    已开启访问令牌保护
                  </div>
                  <p className="max-w-md text-xs leading-relaxed" style={{ color: palette.sub }}>
                    匿名预览已暂停；请在嵌入地址或请求头中携带具备「嵌入权限」的 API 令牌访问。
                  </p>
                </div>
              ) : parseFrameAncestorsPolicy(policy.frameAncestors).preset === 'none' ? (
                <div
                  className="flex h-[320px] flex-col items-center justify-center gap-2 rounded-2xl border border-line p-6 text-center"
                  style={{ background: palette.tile }}
                >
                  <span style={{ color: 'var(--mt-warn)' }}>
                    <Icon name="shield" size={26} />
                  </span>
                  <div className="text-sm font-semibold" style={{ color: palette.ink }}>
                    当前已禁止任何网页嵌入
                  </div>
                  <p className="max-w-md text-xs leading-relaxed" style={{ color: palette.sub }}>
                    包含本页实时预览在内的所有 iframe 嵌套均已拦截；将上方「允许嵌入到其他网页」切换为「仅限本站」或「仅允许指定网站」即可恢复预览。
                  </p>
                </div>
              ) : (
                <div
                  className="rounded-2xl border border-line p-3"
                  style={{ background: palette.tile }}
                >
                  <iframe
                    title="嵌入预览"
                    src={embedUrl}
                    className="h-[320px] w-full rounded-xl"
                    style={{ border: 0 }}
                  />
                </div>
              )}
            </SectionCard>
          </div>
        </div>

        <div className="grid grid-cols-1 items-start gap-4 lg:grid-cols-12">
          <div className="min-w-0 lg:col-span-7">
            <ShareLinksCard
              shares={shares}
              created={createdShare}
              busy={shareBusy}
              error={shareError}
              expiryDays={shareExpiryDays}
              hideBalance={shareHideBalance}
              copied={copied}
              onExpiryDays={setShareExpiryDays}
              onHideBalance={setShareHideBalance}
              onCreate={() => void createShare()}
              onRevoke={(id) => void revokeShare(id)}
              onCopy={(field, text) => void copy(field, text)}
            />
          </div>
          <div className="min-w-0 lg:col-span-5">
            <BadgeCard
              accounts={accounts}
              target={badgeTarget}
              hideBalance={badgeHideBalance}
              badgeUrl={badgeUrl}
              copied={copied}
              embedEnabled={policy.enabled && !policy.requireToken}
              onTarget={setBadgeTarget}
              onHideBalance={setBadgeHideBalance}
              onCopy={(field, text) => void copy(field, text)}
            />
          </div>
        </div>
      </div>
    </div>
  )
}
