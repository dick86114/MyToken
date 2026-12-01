import { useEffect, useMemo, useState } from 'react'
import { api } from '../../api/client'
import {
  DEFAULT_EMBED_OPTIONS,
  buildBadgeUrl,
  buildEmbedUrl,
  buildIframeCode,
} from '../../api/embed'
import type {
  AccountSummary,
  CreateShareInput,
  CreateShareResult,
  EmbedOptions,
  ShareLink,
} from '../../api/types'
import { Segmented } from '../../components/Segmented'
import { useSummary } from '../../data/SummaryProvider'
import { THEMES, THEME_IDS, type ThemeId } from '../../theme/palettes'
import { useTheme } from '../../theme/ThemeProvider'
import { copyText } from '../../utils/clipboard'
import { describeApiError } from '../../utils/errors'
import { SectionCard } from '../mcp/Card'

interface AccountOption {
  id: string
  name: string
  providerId: string
}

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

const SHARE_EXPIRY_OPTIONS = [
  { value: 7, label: '7 天' },
  { value: 30, label: '30 天' },
  { value: 90, label: '90 天' },
  { value: 0, label: '永久' },
] as const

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
  }))
}

export interface EmbedConfigCardProps {
  options: EmbedOptions
  accounts: AccountOption[]
  iframeCode: string
  copied: string | null
  onChange: (patch: Partial<EmbedOptions>) => void
  onToggleAccount: (id: string) => void
  onCopy: (field: string, text: string) => void
}

export function EmbedConfigCard({
  options,
  accounts,
  iframeCode,
  copied,
  onChange,
  onToggleAccount,
  onCopy,
}: EmbedConfigCardProps) {
  const { palette } = useTheme()
  const inputStyle = { background: palette.tile, color: palette.ink }
  const labelClass = 'text-xs font-medium'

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
                  <span className="truncate">{account.name}</span>
                  <span className="font-mono" style={{ color: palette.sub }}>
                    {account.providerId}
                  </span>
                </label>
              ))
            )}
          </div>
        </fieldset>

        <pre
          className="overflow-x-auto whitespace-pre-wrap break-all rounded-lg border border-line p-2.5 font-mono text-xs"
          style={{ background: palette.tile, color: palette.ink }}
        >
          {iframeCode}
        </pre>
        <button
          type="button"
          onClick={() => onCopy('iframe', iframeCode)}
          className="w-full rounded-xl py-1.5 text-xs font-semibold text-white"
          style={{ background: palette.accent }}
        >
          {copied === 'iframe' ? '已复制' : '复制 iframe'}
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
          className="ml-auto rounded-lg px-3 py-1.5 text-xs font-semibold text-white disabled:opacity-50"
          style={{ background: palette.accent }}
        >
          {busy ? '创建中' : '创建链接'}
        </button>
      </div>

      {error ? (
        <p className="text-xs" role="alert" style={{ color: '#E15B5B' }}>
          {error}
        </p>
      ) : null}

      {created ? (
        <div
          className="space-y-2 rounded-xl border p-3"
          style={{ borderColor: palette.accent, background: `${palette.accent}0F` }}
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
                <div className="truncate font-mono" style={{ color: palette.sub }}>
                  有效期至 {formatShareExpiry(share.expiresAt)}
                </div>
              </div>
              <button
                type="button"
                onClick={() => onRevoke(share.id)}
                className="shrink-0 rounded-lg border border-line px-2 py-1 text-xs font-semibold"
                style={{ color: '#E15B5B', background: palette.card }}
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
            className="max-w-[60%] rounded-lg border border-line px-2 py-1 text-xs"
            style={{ background: palette.tile, color: palette.ink }}
          >
            <option value="summary">汇总</option>
            {accounts.map((account) => (
              <option key={account.id} value={account.id}>
                {account.name}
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
          <img src={badgeUrl} alt="徽章预览" className="h-5" />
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

  const [options, setOptions] = useState<EmbedOptions>(() => ({
    ...DEFAULT_EMBED_OPTIONS,
    theme: themeId,
    mode: appearance === 'system' ? 'auto' : appearance,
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
    return () => {
      cancelled = true
    }
  }, [])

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
      <div className="mx-auto max-w-6xl space-y-4 p-4">
        <h2 className="text-base font-bold tracking-tight" style={{ color: palette.ink }}>
          嵌入分享
        </h2>

        <div className="grid grid-cols-1 items-start gap-4 lg:grid-cols-12">
          <div className="min-w-0 lg:col-span-5">
            <EmbedConfigCard
              options={options}
              accounts={accounts}
              iframeCode={iframeCode}
              copied={copied}
              onChange={updateOptions}
              onToggleAccount={toggleAccount}
              onCopy={(field, text) => void copy(field, text)}
            />
          </div>
          <div className="min-w-0 lg:col-span-7">
            <SectionCard title="实时预览">
              <div
                className="rounded-2xl p-3"
                style={{
                  background:
                    options.mode === 'dark'
                      ? 'linear-gradient(135deg, #0f172a, #1e1b4b, #0f293a)'
                      : 'linear-gradient(135deg, #dbeafe, #ede9fe, #fce7f3)',
                }}
              >
                <iframe
                  title="嵌入预览"
                  src={embedUrl}
                  className="h-[320px] w-full rounded-xl"
                  style={{ border: 0 }}
                />
              </div>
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
