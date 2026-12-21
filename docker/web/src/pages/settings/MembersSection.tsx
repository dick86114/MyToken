import { useCallback, useEffect, useState, type FormEvent } from 'react'
import { api } from '../../api/client'
import { ApiError } from '../../api/errors'
import type { WorkspaceMember, WorkspaceRole } from '../../api/types'
import { Icon } from '../../components/Icons'
import { ROLE_LABELS, roleLabel } from '../../components/SessionMenu'
import { useTheme } from '../../theme/ThemeProvider'
import { describeApiError } from '../../utils/errors'

const inputClass =
  'h-9 w-full min-w-0 rounded-xl border border-line bg-tile px-3 text-[13px] text-ink outline-none focus-visible:ring-2 focus-visible:ring-accent'

const ROLE_OPTIONS: WorkspaceRole[] = ['owner', 'admin', 'member', 'viewer']

function memberLoadError(cause: unknown): string {
  if (cause instanceof ApiError && cause.status === 404) return '服务端尚未提供成员管理接口'
  if (cause instanceof ApiError && cause.status === 403) return '当前角色无权查看成员列表'
  return describeApiError(cause)
}

export interface MembersSectionProps {
  role: WorkspaceRole
  currentUserId?: string
}

/** Workspace membership management; owner/admin edit, other roles read only. */
export function MembersSection({ role, currentUserId }: MembersSectionProps) {
  const { palette } = useTheme()
  const canManage = role === 'owner' || role === 'admin'

  const [members, setMembers] = useState<WorkspaceMember[]>([])
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState<string | null>(null)

  const [addUsername, setAddUsername] = useState('')
  const [addRole, setAddRole] = useState<WorkspaceRole>('member')
  const [adding, setAdding] = useState(false)
  const [addError, setAddError] = useState<string | null>(null)

  const [busyId, setBusyId] = useState<string | null>(null)
  const [actionError, setActionError] = useState<string | null>(null)
  const [notice, setNotice] = useState<string | null>(null)

  const load = useCallback(async () => {
    setLoading(true)
    setLoadError(null)
    try {
      setMembers(await api.listWorkspaceMembers())
    } catch (cause) {
      setLoadError(memberLoadError(cause))
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    void load()
  }, [load])

  async function onAdd(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!canManage) return
    setAddError(null)
    setNotice(null)
    const username = addUsername.trim()
    if (!username) {
      setAddError('请输入用户名')
      return
    }
    setAdding(true)
    try {
      await api.addWorkspaceMember(username, addRole)
      setAddUsername('')
      setAddRole('member')
      setNotice(`已添加成员 ${username}`)
      await load()
    } catch (cause) {
      setAddError(describeApiError(cause))
    } finally {
      setAdding(false)
    }
  }

  async function changeRole(member: WorkspaceMember, nextRole: WorkspaceRole) {
    if (!canManage || nextRole === member.role) return
    setBusyId(member.userId)
    setActionError(null)
    setNotice(null)
    try {
      await api.updateWorkspaceMemberRole(member.userId, nextRole)
      setNotice(`已将 ${member.username} 的角色改为${roleLabel(nextRole)}`)
      await load()
    } catch (cause) {
      setActionError(describeApiError(cause))
    } finally {
      setBusyId(null)
    }
  }

  async function remove(member: WorkspaceMember) {
    if (!canManage) return
    setBusyId(member.userId)
    setActionError(null)
    setNotice(null)
    try {
      await api.removeWorkspaceMember(member.userId)
      setNotice(`已移除成员 ${member.username}`)
      await load()
    } catch (cause) {
      setActionError(describeApiError(cause))
    } finally {
      setBusyId(null)
    }
  }

  return (
    <div className="space-y-4">
      {canManage ? (
        <form
          className="space-y-2.5 rounded-xl border border-line p-3.5"
          style={{ background: palette.tile }}
          onSubmit={(event) => void onAdd(event)}
        >
          <div className="text-xs font-semibold" style={{ color: palette.ink }}>
            按用户名添加成员
          </div>
          <div className="flex flex-wrap items-end gap-2.5">
            <div className="min-w-0 flex-1 space-y-1">
              <label
                htmlFor="member-add-username"
                className="text-xs font-medium"
                style={{ color: palette.sub }}
              >
                用户名（账号）
              </label>
              <input
                id="member-add-username"
                type="text"
                autoComplete="off"
                autoCapitalize="none"
                spellCheck={false}
                value={addUsername}
                onChange={(event) => {
                  setAddUsername(event.target.value)
                  setAddError(null)
                }}
                placeholder="已有账号的用户名"
                className={inputClass}
              />
            </div>
            <div className="space-y-1">
              <label
                htmlFor="member-add-role"
                className="text-xs font-medium"
                style={{ color: palette.sub }}
              >
                角色
              </label>
              <select
                id="member-add-role"
                value={addRole}
                onChange={(event) => setAddRole(event.target.value as WorkspaceRole)}
                className={inputClass}
              >
                {ROLE_OPTIONS.map((entry) => (
                  <option key={entry} value={entry}>
                    {ROLE_LABELS[entry]}
                  </option>
                ))}
              </select>
            </div>
            <button
              type="submit"
              disabled={adding}
              className="inline-flex h-9 items-center gap-1.5 rounded-xl px-3.5 text-xs font-semibold disabled:opacity-50"
              style={{ background: palette.accent, color: palette.accentFg }}
            >
              <Icon name="plus" size={13} />
              <span>{adding ? '添加中…' : '添加成员'}</span>
            </button>
          </div>
          {addError ? (
            <div className="break-words text-xs" style={{ color: 'var(--mt-crit)' }} role="alert">
              {addError}
            </div>
          ) : null}
        </form>
      ) : (
        <div
          className="rounded-xl border border-line px-3.5 py-2.5 text-xs"
          style={{ background: palette.tile, color: palette.sub }}
        >
          当前角色为「{roleLabel(role)}」，仅可查看成员列表；添加、改角色与移除需要所有者或管理员权限。
        </div>
      )}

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
            {loading ? '加载中…' : `共 ${members.length} 位成员`}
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

        {members.map((member) => {
          const isSelf = member.userId === currentUserId
          const busy = busyId === member.userId
          return (
            <div
              key={member.userId}
              className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-line p-3"
              style={{ background: palette.tile }}
            >
              <div className="min-w-0 space-y-1">
                <div className="flex flex-wrap items-center gap-1.5 text-xs">
                  <span className="font-semibold" style={{ color: palette.ink }}>
                    {member.displayName || member.username}
                  </span>
                  {member.displayName ? (
                    <span className="font-mono" style={{ color: palette.muted }}>
                      @{member.username}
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
                  {!canManage ? (
                    <span
                      className="rounded-full border border-line px-1.5 py-0.5 text-xs font-medium"
                      style={{ color: palette.sub }}
                    >
                      {roleLabel(member.role)}
                    </span>
                  ) : null}
                </div>
              </div>

              {canManage ? (
                <div className="flex flex-wrap items-center gap-1.5">
                  <select
                    aria-label={`修改 ${member.username} 的角色`}
                    value={member.role}
                    disabled={busy}
                    onChange={(event) =>
                      void changeRole(member, event.target.value as WorkspaceRole)
                    }
                    className="h-8 rounded-lg border border-line bg-card px-2 text-xs font-medium text-ink disabled:opacity-50"
                  >
                    {ROLE_OPTIONS.map((entry) => (
                      <option key={entry} value={entry}>
                        {ROLE_LABELS[entry]}
                      </option>
                    ))}
                  </select>
                  <button
                    type="button"
                    onClick={() => void remove(member)}
                    disabled={busy}
                    aria-label={`移除 ${member.username}`}
                    className="inline-flex h-8 items-center gap-1 rounded-lg border border-line px-2.5 text-xs font-medium disabled:opacity-50"
                    style={{ background: palette.card, color: 'var(--mt-crit)' }}
                  >
                    <Icon name="trash" size={12} />
                    <span>{busy ? '处理中…' : '移除'}</span>
                  </button>
                </div>
              ) : null}
            </div>
          )
        })}
      </div>
    </div>
  )
}
