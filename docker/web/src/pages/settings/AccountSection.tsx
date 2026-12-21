import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { api } from '../../api/client'
import { ApiError } from '../../api/errors'
import type { AdminUser } from '../../api/types'
import { Icon } from '../../components/Icons'
import { useTheme } from '../../theme/ThemeProvider'
import { describeApiError } from '../../utils/errors'
import {
  MAX_PASSWORD_BYTES,
  MIN_PASSWORD_CHARS,
  passwordByteLength,
  passwordCharLength,
} from '../../utils/password'
import { formatDateTime } from '../../utils/time'
import { validateUsername } from '../../utils/username'

const inputClass =
  'h-9 w-full min-w-0 rounded-xl border border-line bg-tile px-3 text-[13px] text-ink outline-none focus-visible:ring-2 focus-visible:ring-accent'

function accountLoadError(cause: unknown): string {
  if (cause instanceof ApiError && cause.status === 404) return '服务端尚未提供账号管理接口'
  if (cause instanceof ApiError && cause.status === 403) return '当前账号无权管理实例用户'
  return describeApiError(cause)
}

function validateNewPassword(password: string): string | null {
  if (passwordCharLength(password) < MIN_PASSWORD_CHARS) return '密码至少 8 个字符'
  if (passwordByteLength(password) > MAX_PASSWORD_BYTES) return '密码最多 72 字节'
  return null
}

export interface AccountSectionProps {
  currentUserId?: string
}

/** Instance-admin account management: create, disable/enable, reset password. */
export function AccountSection({ currentUserId }: AccountSectionProps) {
  const { palette } = useTheme()
  const [users, setUsers] = useState<AdminUser[]>([])
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState<string | null>(null)

  const [newUsername, setNewUsername] = useState('')
  const [newDisplayName, setNewDisplayName] = useState('')
  const [newPassword, setNewPassword] = useState('')
  const [newIsAdmin, setNewIsAdmin] = useState(false)
  const [creating, setCreating] = useState(false)
  const [createError, setCreateError] = useState<string | null>(null)

  const [busyId, setBusyId] = useState<string | null>(null)
  const [actionError, setActionError] = useState<string | null>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const [resetFor, setResetFor] = useState<string | null>(null)
  const [resetPassword, setResetPassword] = useState('')

  const load = useCallback(async () => {
    setLoading(true)
    setLoadError(null)
    try {
      setUsers(await api.listAdminUsers())
    } catch (cause) {
      setLoadError(accountLoadError(cause))
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    void load()
  }, [load])

  async function onCreate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setCreateError(null)
    setNotice(null)
    const username = newUsername.trim()
    const usernameProblem = validateUsername(username)
    if (usernameProblem) {
      setCreateError(usernameProblem)
      return
    }
    const passwordProblem = validateNewPassword(newPassword)
    if (passwordProblem) {
      setCreateError(passwordProblem)
      return
    }
    setCreating(true)
    try {
      await api.createAdminUser({
        username,
        password: newPassword,
        displayName: newDisplayName.trim() || undefined,
        isInstanceAdmin: newIsAdmin,
      })
      setNewUsername('')
      setNewDisplayName('')
      setNewPassword('')
      setNewIsAdmin(false)
      setNotice(`已创建用户 ${username}`)
      await load()
    } catch (cause) {
      setCreateError(describeApiError(cause))
    } finally {
      setCreating(false)
    }
  }

  async function toggleDisabled(user: AdminUser) {
    setBusyId(user.id)
    setActionError(null)
    setNotice(null)
    try {
      await api.updateAdminUser(user.id, { isDisabled: !user.isDisabled })
      setNotice(user.isDisabled ? `已启用用户 ${user.username}` : `已禁用用户 ${user.username}`)
      await load()
    } catch (cause) {
      setActionError(describeApiError(cause))
    } finally {
      setBusyId(null)
    }
  }

  function beginReset(user: AdminUser) {
    setResetFor(user.id)
    setResetPassword('')
    setActionError(null)
    setNotice(null)
  }

  async function submitReset(event: FormEvent<HTMLFormElement>, user: AdminUser) {
    event.preventDefault()
    setActionError(null)
    const passwordProblem = validateNewPassword(resetPassword)
    if (passwordProblem) {
      setActionError(passwordProblem)
      return
    }
    setBusyId(user.id)
    try {
      await api.resetAdminUserPassword(user.id, resetPassword)
      setResetFor(null)
      setResetPassword('')
      setNotice(`已重置 ${user.username} 的密码，该用户所有会话已失效`)
      await load()
    } catch (cause) {
      setActionError(describeApiError(cause))
    } finally {
      setBusyId(null)
    }
  }

  return (
    <div className="space-y-4">
      <form
        className="space-y-3 rounded-xl border border-line p-3.5"
        style={{ background: palette.tile }}
        onSubmit={(event) => void onCreate(event)}
      >
        <div className="text-xs font-semibold" style={{ color: palette.ink }}>
          新建用户
        </div>
        <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-3">
          <div className="min-w-0 space-y-1">
            <label
              htmlFor="admin-new-username"
              className="text-xs font-medium"
              style={{ color: palette.sub }}
            >
              用户名（账号）
            </label>
            <input
              id="admin-new-username"
              type="text"
              autoComplete="off"
              autoCapitalize="none"
              spellCheck={false}
              value={newUsername}
              onChange={(event) => {
                setNewUsername(event.target.value)
                setCreateError(null)
              }}
              placeholder="3–32 位字母、数字、._-"
              className={inputClass}
            />
          </div>
          <div className="min-w-0 space-y-1">
            <label
              htmlFor="admin-new-display-name"
              className="text-xs font-medium"
              style={{ color: palette.sub }}
            >
              显示名称（可选）
            </label>
            <input
              id="admin-new-display-name"
              type="text"
              autoComplete="off"
              value={newDisplayName}
              onChange={(event) => setNewDisplayName(event.target.value)}
              placeholder="如：张三"
              className={inputClass}
            />
          </div>
          <div className="min-w-0 space-y-1">
            <label
              htmlFor="admin-new-password"
              className="text-xs font-medium"
              style={{ color: palette.sub }}
            >
              初始密码
            </label>
            <input
              id="admin-new-password"
              type="password"
              autoComplete="new-password"
              value={newPassword}
              onChange={(event) => {
                setNewPassword(event.target.value)
                setCreateError(null)
              }}
              placeholder="8–72 字节"
              className={inputClass}
            />
          </div>
        </div>
        <div className="flex flex-wrap items-center justify-between gap-2">
          <label
            className="inline-flex items-center gap-2 text-xs font-medium"
            style={{ color: palette.sub }}
          >
            <input
              type="checkbox"
              checked={newIsAdmin}
              onChange={(event) => setNewIsAdmin(event.target.checked)}
              style={{ accentColor: palette.accent }}
            />
            设为实例管理员
          </label>
          <div className="flex flex-wrap items-center justify-end gap-2">
            {createError ? (
              <span className="break-words text-xs" style={{ color: 'var(--mt-crit)' }} role="alert">
                {createError}
              </span>
            ) : null}
            <button
              type="submit"
              disabled={creating}
              className="inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-xs font-semibold disabled:opacity-50"
              style={{ background: palette.accent, color: palette.accentFg }}
            >
              <Icon name="plus" size={13} />
              <span>{creating ? '创建中…' : '新建用户'}</span>
            </button>
          </div>
        </div>
      </form>

      {actionError ? (
        <div className="break-words text-xs" style={{ color: 'var(--mt-crit)' }} role="alert">
          {actionError}
        </div>
      ) : null}
      {notice ? (
        <div className="text-xs font-medium" style={{ color: 'var(--mt-ok)' }} role="status">
          {notice}
        </div>
      ) : null}

      <div className="space-y-2">
        <div className="flex items-center justify-between gap-2">
          <span className="text-xs font-medium" style={{ color: palette.sub }}>
            {loading ? '加载中…' : `共 ${users.length} 个账号`}
          </span>
          <button
            type="button"
            onClick={() => void load()}
            disabled={loading}
            className="inline-flex h-7 items-center gap-1 rounded-lg border border-line px-2.5 text-xs font-medium disabled:opacity-50"
            style={{ background: palette.card, color: palette.sub }}
          >
            <Icon name="refresh" size={12} className={loading ? 'animate-spin' : undefined} />
            <span>刷新</span>
          </button>
        </div>

        {loadError ? (
          <div className="break-words text-xs" style={{ color: 'var(--mt-crit)' }} role="alert">
            {loadError}
          </div>
        ) : null}

        {users.map((user) => {
          const isSelf = user.id === currentUserId
          const resetting = resetFor === user.id
          return (
            <div
              key={user.id}
              className="space-y-2.5 rounded-xl border border-line p-3"
              style={{ background: palette.tile }}
            >
              <div className="flex flex-wrap items-start justify-between gap-2">
                <div className="min-w-0 space-y-1">
                  <div className="flex flex-wrap items-center gap-1.5 text-xs">
                    <span className="font-semibold" style={{ color: palette.ink }}>
                      {user.displayName || user.username}
                    </span>
                    {user.displayName ? (
                      <span className="font-mono" style={{ color: palette.muted }}>
                        @{user.username}
                      </span>
                    ) : null}
                    {isSelf ? (
                      <span
                        className="rounded-full px-1.5 py-0.5 text-xs font-medium"
                        style={{ background: palette.accentSoft, color: palette.accent }}
                      >
                        当前登录
                      </span>
                    ) : null}
                    <span
                      className="rounded-full border border-line px-1.5 py-0.5 text-xs font-medium"
                      style={{ color: palette.sub }}
                    >
                      {user.isInstanceAdmin ? '实例管理员' : '普通用户'}
                    </span>
                    <span
                      className="rounded-full px-1.5 py-0.5 text-xs font-medium"
                      style={{
                        background: user.isDisabled
                          ? 'var(--mt-crit-soft)'
                          : 'var(--mt-ok-soft)',
                        color: user.isDisabled ? 'var(--mt-crit)' : 'var(--mt-ok)',
                      }}
                    >
                      {user.isDisabled ? '已禁用' : '正常'}
                    </span>
                  </div>
                  <div className="text-xs" style={{ color: palette.muted }}>
                    创建于 {formatDateTime(user.createdAt)} · 最近登录{' '}
                    {user.lastLoginAt ? formatDateTime(user.lastLoginAt) : '从未登录'}
                  </div>
                </div>
                <div className="flex flex-wrap items-center gap-1.5">
                  <button
                    type="button"
                    onClick={() => beginReset(user)}
                    disabled={busyId === user.id}
                    className="inline-flex items-center gap-1 rounded-lg border border-line px-2.5 py-1.5 text-xs font-medium disabled:opacity-50"
                    style={{ background: palette.card, color: palette.ink }}
                  >
                    <Icon name="key" size={12} />
                    <span>重置密码</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => void toggleDisabled(user)}
                    disabled={busyId === user.id}
                    className="inline-flex items-center gap-1 rounded-lg border border-line px-2.5 py-1.5 text-xs font-medium disabled:opacity-50"
                    style={{ background: palette.card, color: palette.ink }}
                  >
                    <span>{busyId === user.id ? '处理中…' : user.isDisabled ? '启用' : '禁用'}</span>
                  </button>
                </div>
              </div>

              {resetting ? (
                <form
                  className="flex flex-wrap items-end gap-2 border-t border-line pt-2.5"
                  onSubmit={(event) => void submitReset(event, user)}
                >
                  <div className="min-w-0 flex-1 space-y-1">
                    <label
                      htmlFor={`reset-password-${user.id}`}
                      className="text-xs font-medium"
                      style={{ color: palette.sub }}
                    >
                      为 {user.username} 设置新密码（8–72 字节）
                    </label>
                    <input
                      id={`reset-password-${user.id}`}
                      type="password"
                      autoComplete="new-password"
                      value={resetPassword}
                      onChange={(event) => setResetPassword(event.target.value)}
                      className={inputClass}
                    />
                  </div>
                  <button
                    type="submit"
                    disabled={busyId === user.id}
                    className="rounded-xl px-3 py-2 text-xs font-semibold disabled:opacity-50"
                    style={{ background: palette.accent, color: palette.accentFg }}
                  >
                    {busyId === user.id ? '重置中…' : '确认重置'}
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      setResetFor(null)
                      setResetPassword('')
                    }}
                    className="rounded-xl border border-line px-3 py-2 text-xs font-semibold"
                    style={{ background: palette.card, color: palette.sub }}
                  >
                    取消
                  </button>
                </form>
              ) : null}
            </div>
          )
        })}
      </div>
    </div>
  )
}
