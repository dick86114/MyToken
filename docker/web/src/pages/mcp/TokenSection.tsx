import { useEffect, useMemo, useState, type FormEvent } from 'react'
import type { ApiToken, CreateTokenInput, CreateTokenResult } from '../../api/types'
import { Icon } from '../../components/Icons'
import { useTheme } from '../../theme/ThemeProvider'
import { copyText } from '../../utils/clipboard'
import { formatAccountOptionLabel } from '../../utils/format'
import { SectionCard } from './Card'
import { buildMcpUrlWithToken } from './mcpDebug'
import {
  EXPIRY_OPTIONS,
  SCOPE_LABELS,
  TOKEN_SCOPES,
  buildCreateTokenInput,
  emptyTokenForm,
  formatTokenExpiry,
  formatTokenLastUsed,
  toggleAccount,
  toggleScope,
  type TokenFormState,
} from './tokenForm'

interface AccountOption {
  id: string
  name: string
  providerId: string
  enabled?: boolean
  healthStatus?: string
}

const TOKEN_URL_SECURITY_HINT =
  '安全提示：URL 内含长期凭证，会进入代理/访问日志与浏览器历史；请优先使用仅含 mcp scope 的专用 Token，勿在公开场合分享。需服务端启用 MYTOKEN_MCP_QUERY_TOKEN（默认关闭）。MCP 客户端配置文件与系统剪贴板/Universal Clipboard 可能留存带 Token 的 URL，用完请撤销 Token。'

/** One-time plaintext reveal. The value is never persisted anywhere. */
export function TokenReveal({
  plaintext,
  endpoint,
  onDone,
}: {
  plaintext: string
  endpoint: string
  onDone?: () => void
}) {
  const { palette } = useTheme()
  const [copied, setCopied] = useState(false)
  const [urlCopyState, setUrlCopyState] = useState<'idle' | 'copied' | 'failed'>('idle')
  const canCopyTokenUrl = plaintext.trim().length > 0 && endpoint.trim().length > 0

  async function copy() {
    const ok = await copyText(plaintext)
    setCopied(ok)
  }

  async function copyTokenUrl() {
    const url = buildMcpUrlWithToken(endpoint, plaintext)
    if (!url) {
      setUrlCopyState('failed')
      return
    }
    setUrlCopyState((await copyText(url)) ? 'copied' : 'failed')
  }

  return (
    <div
      className="rounded-xl border p-3"
      style={{ borderColor: palette.accent, background: palette.accentSoft }}
    >
      <div className="flex items-center justify-between gap-2">
        <span className="text-xs font-semibold" style={{ color: palette.ink }}>
          Token
        </span>
        <span className="text-xs" style={{ color: palette.sub }}>
          仅显示一次
        </span>
      </div>
      <div
        className="mt-2 break-all rounded-lg border border-line px-2.5 py-2 font-mono text-xs"
        style={{ background: palette.tile, color: palette.ink }}
      >
        {plaintext}
      </div>
      <div className="mt-2 flex flex-wrap justify-end gap-2">
        <button
          type="button"
          onClick={() => void copy()}
          className="rounded-lg border border-line px-2.5 py-1.5 text-xs font-semibold"
          style={{ color: palette.ink, background: palette.card }}
        >
          {copied ? '已复制' : '复制'}
        </button>
        <button
          type="button"
          onClick={() => void copyTokenUrl()}
          disabled={!canCopyTokenUrl}
          className="rounded-lg border border-line px-2.5 py-1.5 text-xs font-semibold disabled:opacity-45"
          style={{ color: palette.ink, background: palette.card }}
        >
          {urlCopyState === 'copied'
            ? '已复制'
            : urlCopyState === 'failed'
              ? '复制失败'
              : '复制带 Token 的 URL'}
        </button>
        <span role="status" aria-live="polite" className="sr-only">
          {urlCopyState === 'copied' ? '已复制' : urlCopyState === 'failed' ? '复制失败' : ''}
        </span>
        {onDone ? (
          <button
            type="button"
            onClick={onDone}
            className="rounded-lg px-2.5 py-1.5 text-xs font-semibold"
            style={{ background: palette.accent, color: palette.accentFg }}
          >
            完成
          </button>
        ) : null}
      </div>
      <p className="mt-2 break-words text-xs leading-relaxed" style={{ color: palette.sub }}>
        {TOKEN_URL_SECURITY_HINT}
      </p>
    </div>
  )
}

function TokenRow({
  token,
  now,
  deleting,
  onRevoke,
  onDeleteRevoked,
}: {
  token: ApiToken
  now: number
  deleting?: boolean
  onRevoke: (id: string) => void
  onDeleteRevoked?: (id: string) => void
}) {
  const { palette } = useTheme()
  const [confirmDelete, setConfirmDelete] = useState(false)

  useEffect(() => {
    setConfirmDelete(false)
  }, [token.id, token.revoked])

  return (
    <div className="border-t border-line py-3 first:border-t-0 first:pt-0 last:pb-0">
      <div className="flex items-start justify-between gap-2">
        <div className="min-w-0">
          <div className="flex items-center gap-2">
            <span className="truncate text-xs font-semibold" style={{ color: palette.ink }}>
              {token.name}
            </span>
            {token.revoked ? (
              <span className="shrink-0 text-xs" style={{ color: 'var(--mt-crit)' }}>
                已撤销
              </span>
            ) : null}
          </div>
          <div
            className="mt-0.5 break-all font-mono text-xs tabular-nums"
            style={{ color: palette.sub }}
          >
            {token.prefix}…
          </div>
          <div className="mt-1 text-xs" style={{ color: palette.sub }}>
            {token.scopes.map((scope) => SCOPE_LABELS[scope] ?? scope).join(' · ')}
          </div>
          <div
            className="mt-1 flex flex-wrap gap-x-3 font-mono text-xs tabular-nums"
            style={{ color: palette.sub }}
          >
            <span>到期 {formatTokenExpiry(token.expiresAt, now)}</span>
            <span>最近 {formatTokenLastUsed(token.lastUsedAt, now)}</span>
          </div>
        </div>
        {token.revoked ? (
          onDeleteRevoked ? (
            confirmDelete ? (
              <div className="flex shrink-0 items-center gap-1.5">
                <button
                  type="button"
                  disabled={deleting}
                  onClick={() => {
                    setConfirmDelete(false)
                    onDeleteRevoked(token.id)
                  }}
                  className="min-h-8 rounded-lg border px-2.5 py-1 text-xs font-semibold disabled:opacity-50"
                  style={{
                    color: 'var(--mt-crit)',
                    borderColor: 'var(--mt-crit)',
                    background: palette.card,
                  }}
                >
                  {deleting ? '删除中' : '确认删除'}
                </button>
                <button
                  type="button"
                  disabled={deleting}
                  onClick={() => setConfirmDelete(false)}
                  className="min-h-8 rounded-lg border border-line px-2.5 py-1 text-xs font-medium disabled:opacity-50"
                  style={{ color: palette.sub, background: palette.card }}
                >
                  取消
                </button>
              </div>
            ) : (
              <button
                type="button"
                disabled={deleting}
                onClick={() => setConfirmDelete(true)}
                aria-label={`删除已撤销 Token ${token.name}`}
                title="永久删除"
                className="cred-icon-btn cred-icon-btn-danger inline-flex min-h-8 shrink-0 items-center gap-1 rounded-lg border px-2.5 py-1 text-xs font-semibold transition-colors disabled:opacity-45"
              >
                <Icon name="trash" size={14} />
                <span>删除</span>
              </button>
            )
          ) : null
        ) : (
          <button
            type="button"
            onClick={() => onRevoke(token.id)}
            className="shrink-0 rounded-lg border border-line px-2 py-1 text-xs font-semibold"
            style={{ color: 'var(--mt-crit)', background: palette.card }}
          >
            撤销
          </button>
        )}
      </div>
    </div>
  )
}

function CreateTokenForm({
  accounts,
  busy,
  resetKey,
  onCreate,
}: {
  accounts: AccountOption[]
  busy: boolean
  resetKey: number
  onCreate: (input: CreateTokenInput) => Promise<boolean>
}) {
  const { palette } = useTheme()
  const [form, setForm] = useState<TokenFormState>(emptyTokenForm)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    setForm(emptyTokenForm())
    setError(null)
  }, [resetKey])

  async function submit(event: FormEvent) {
    event.preventDefault()
    const validation = buildCreateTokenInput(form)
    if (!validation.ok) {
      setError(validation.error)
      return
    }
    setError(null)
    if (await onCreate(validation.input)) setForm(emptyTokenForm())
  }

  const inputClass = 'mt-1 w-full rounded-lg border border-line px-2.5 py-1.5 text-xs'
  const inputStyle = { background: palette.tile, color: palette.ink }

  return (
    <form onSubmit={(event) => void submit(event)} className="space-y-3">
      <div>
        <label htmlFor="token-name" className="text-xs font-medium" style={{ color: palette.ink }}>
          名称
        </label>
        <input
          id="token-name"
          value={form.name}
          onChange={(event) => setForm({ ...form, name: event.target.value })}
          className={inputClass}
          style={inputStyle}
          autoComplete="off"
        />
      </div>

      <fieldset>
        <legend className="text-xs font-medium" style={{ color: palette.ink }}>
          Scope
        </legend>
        <div className="mt-1 grid grid-cols-2 gap-1.5">
          {TOKEN_SCOPES.map((scope) => (
            <label key={scope} className="flex items-center gap-2 text-xs" style={{ color: palette.ink }}>
              <input
                type="checkbox"
                checked={form.scopes.includes(scope)}
                onChange={() => setForm(toggleScope(form, scope))}
              />
              <span>{SCOPE_LABELS[scope]}</span>
              <span className="font-mono" style={{ color: palette.sub }}>
                {scope}
              </span>
            </label>
          ))}
        </div>
        <p className="mt-1 text-xs" style={{ color: palette.sub }}>
          指标（metrics）与读取/MCP Scope 均受下方「限制账户」白名单隔离生效。
        </p>
      </fieldset>

      <div>
        <label htmlFor="token-expiry" className="text-xs font-medium" style={{ color: palette.ink }}>
          有效期
        </label>
        <select
          id="token-expiry"
          value={form.expiryDays === null ? 'never' : String(form.expiryDays)}
          onChange={(event) =>
            setForm({
              ...form,
              expiryDays: event.target.value === 'never' ? null : Number(event.target.value),
            })
          }
          className={inputClass}
          style={inputStyle}
        >
          {EXPIRY_OPTIONS.map((option) => (
            <option key={option.label} value={option.days === null ? 'never' : String(option.days)}>
              {option.label}
            </option>
          ))}
        </select>
      </div>

      <label className="flex items-center gap-2 text-xs" style={{ color: palette.ink }}>
        <input
          type="checkbox"
          checked={form.restrictAccounts}
          onChange={() => setForm({ ...form, restrictAccounts: !form.restrictAccounts })}
        />
        限制账户
      </label>

      {form.restrictAccounts ? (
        <div
          className="max-h-32 space-y-1 overflow-y-auto rounded-lg border border-line p-2"
          style={{ background: palette.tile }}
        >
          {accounts.length === 0 ? (
            <p className="text-xs" style={{ color: palette.sub }}>
              暂无账户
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
                  checked={form.allowedCredentialIds.includes(account.id)}
                  onChange={() => setForm(toggleAccount(form, account.id))}
                />
                <span className="truncate">{formatAccountOptionLabel(account)}</span>
              </label>
            ))
          )}
        </div>
      ) : null}

      {error ? (
        <p className="text-xs" role="alert" style={{ color: 'var(--mt-crit)' }}>
          {error}
        </p>
      ) : null}

      <button
        type="submit"
        disabled={busy}
        className="w-full rounded-xl px-3 py-2 text-xs font-semibold disabled:opacity-50"
        style={{ background: palette.accent, color: palette.accentFg }}
      >
        {busy ? '创建中' : '创建 Token'}
      </button>
    </form>
  )
}

export function TokenSection({
  tokens,
  accounts,
  created,
  busy,
  deletingTokenId = null,
  clearingRevoked = false,
  error,
  resetKey,
  endpoint,
  onCreate,
  onRevoke,
  onDeleteRevoked,
  onClearRevoked,
  onDismissCreated,
  now,
}: {
  tokens: ApiToken[]
  accounts: AccountOption[]
  created: CreateTokenResult | null
  busy: boolean
  deletingTokenId?: string | null
  clearingRevoked?: boolean
  error: string | null
  resetKey: number
  endpoint: string
  onCreate: (input: CreateTokenInput) => Promise<boolean>
  onRevoke: (id: string) => void
  onDeleteRevoked?: (id: string) => void
  onClearRevoked?: () => void
  onDismissCreated: () => void
  now: number
}) {
  const { palette } = useTheme()
  const [showRevoked, setShowRevoked] = useState(false)
  const [confirmClearRevoked, setConfirmClearRevoked] = useState(false)

  const activeTokens = useMemo(() => tokens.filter((token) => !token.revoked), [tokens])
  const revokedTokens = useMemo(() => tokens.filter((token) => token.revoked), [tokens])

  useEffect(() => {
    if (revokedTokens.length === 0) setConfirmClearRevoked(false)
  }, [revokedTokens.length])

  return (
    <SectionCard title="API Token">
      {created ? (
        <TokenReveal plaintext={created.plaintext} endpoint={endpoint} onDone={onDismissCreated} />
      ) : null}
      {error ? (
        <p className="text-xs" role="alert" style={{ color: 'var(--mt-crit)' }}>
          {error}
        </p>
      ) : null}
      <div className="space-y-2.5">
        {tokens.length === 0 ? (
          <p className="text-xs" style={{ color: palette.sub }}>
            暂无 Token
          </p>
        ) : activeTokens.length === 0 ? (
          <p className="text-xs" style={{ color: palette.sub }}>
            暂无有效 Token
          </p>
        ) : (
          <div>
            {activeTokens.map((token) => (
              <TokenRow key={token.id} token={token} now={now} onRevoke={onRevoke} />
            ))}
          </div>
        )}

        {revokedTokens.length > 0 ? (
          <div className="space-y-2 pt-1">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <button
                type="button"
                aria-expanded={showRevoked}
                onClick={() => {
                  setShowRevoked((value) => !value)
                  setConfirmClearRevoked(false)
                }}
                className="inline-flex items-center gap-1.5 rounded-lg border border-line px-2.5 py-1 text-xs font-medium"
                style={{ background: palette.tile, color: palette.sub }}
              >
                <Icon name={showRevoked ? 'chevronDown' : 'chevronRight'} size={13} />
                <span>已撤销 Token</span>
                <span className="font-mono tabular-nums">({revokedTokens.length})</span>
              </button>
              {showRevoked && onClearRevoked ? (
                confirmClearRevoked ? (
                  <div className="flex items-center gap-1.5">
                    <button
                      type="button"
                      disabled={clearingRevoked}
                      onClick={() => {
                        setConfirmClearRevoked(false)
                        onClearRevoked()
                      }}
                      className="rounded-lg border px-2.5 py-1 text-xs font-semibold disabled:opacity-50"
                      style={{
                        color: 'var(--mt-crit)',
                        borderColor: 'var(--mt-crit)',
                        background: palette.card,
                      }}
                    >
                      {clearingRevoked ? '清空中' : '确认清空'}
                    </button>
                    <button
                      type="button"
                      disabled={clearingRevoked}
                      onClick={() => setConfirmClearRevoked(false)}
                      className="rounded-lg border border-line px-2 py-1 text-xs font-medium disabled:opacity-50"
                      style={{ color: palette.sub, background: palette.card }}
                    >
                      取消
                    </button>
                  </div>
                ) : (
                  <button
                    type="button"
                    disabled={clearingRevoked}
                    onClick={() => setConfirmClearRevoked(true)}
                    className="cred-icon-btn cred-icon-btn-danger inline-flex items-center gap-1 rounded-lg border px-2.5 py-1 text-xs font-medium transition-colors disabled:opacity-45"
                  >
                    <Icon name="trash" size={13} />
                    <span>清空已撤销</span>
                  </button>
                )
              ) : null}
            </div>
            {showRevoked ? (
              <div
                className="rounded-xl border border-line px-3 py-2"
                style={{ background: palette.tile }}
              >
                {revokedTokens.map((token) => (
                  <TokenRow
                    key={token.id}
                    token={token}
                    now={now}
                    deleting={clearingRevoked || deletingTokenId === token.id}
                    onRevoke={onRevoke}
                    onDeleteRevoked={onDeleteRevoked}
                  />
                ))}
              </div>
            ) : null}
          </div>
        ) : null}
      </div>

      <div className="border-t border-line pt-3">
        <CreateTokenForm
          accounts={accounts}
          busy={busy}
          resetKey={resetKey}
          onCreate={onCreate}
        />
      </div>
    </SectionCard>
  )
}
