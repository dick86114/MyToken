import { useState, type ChangeEvent } from 'react'
import { ApiError } from '../api/errors'
import type { SessionUser, WorkspaceRole, WorkspaceSummary } from '../api/types'
import { useTheme } from '../theme/ThemeProvider'
import { describeApiError } from '../utils/errors'
import { Icon } from './Icons'

export const ROLE_LABELS: Record<WorkspaceRole, string> = {
  owner: '所有者',
  admin: '管理员',
  member: '成员',
  viewer: '只读',
}

export function roleLabel(role: WorkspaceRole | null | undefined): string {
  if (!role) return ''
  return ROLE_LABELS[role] ?? role
}

function describeWorkspaceSwitchError(cause: unknown): string {
  if (cause instanceof ApiError) {
    if (
      cause.status === 404 ||
      cause.code === 'not_found' ||
      cause.code === 'workspace_not_found'
    ) {
      return '无法切换到该空间：你不是该空间的成员'
    }
    if (cause.status === 403 || cause.code === 'forbidden') {
      return '当前角色无权访问该空间'
    }
  }
  return describeApiError(cause)
}

export interface SessionMenuProps {
  user?: SessionUser | null
  workspace?: WorkspaceSummary | null
  workspaces?: WorkspaceSummary[]
  onSwitchWorkspace?: (workspaceId: string) => Promise<void>
  onLogout?: () => Promise<void>
  /** Glyph-only layout for collapsed sidebars and top nav bars. */
  compact?: boolean
  /** Stack the compact avatar above the logout button (collapsed sidebar rail). */
  stacked?: boolean
}

export function SessionMenu({
  user,
  workspace,
  workspaces,
  onSwitchWorkspace,
  onLogout,
  compact = false,
  stacked = false,
}: SessionMenuProps) {
  const { palette } = useTheme()
  const [switching, setSwitching] = useState(false)
  const [loggingOut, setLoggingOut] = useState(false)
  const [error, setError] = useState<string | null>(null)

  if (!user) return null

  const displayName = user.displayName || user.username
  const initial = Array.from(displayName.trim() || user.username)[0]?.toUpperCase() ?? '?'
  const workspaceList =
    workspaces && workspaces.length > 0 ? workspaces : workspace ? [workspace] : []
  const canSwitch = Boolean(onSwitchWorkspace) && workspaceList.length > 1 && workspace

  async function handleSwitch(event: ChangeEvent<HTMLSelectElement>) {
    const nextId = event.target.value
    if (!nextId || !onSwitchWorkspace || nextId === workspace?.id) return
    setSwitching(true)
    setError(null)
    try {
      await onSwitchWorkspace(nextId)
    } catch (cause) {
      setError(describeWorkspaceSwitchError(cause))
    } finally {
      setSwitching(false)
    }
  }

  async function handleLogout() {
    if (!onLogout) return
    setLoggingOut(true)
    setError(null)
    try {
      await onLogout()
    } catch (cause) {
      setError(describeApiError(cause))
      setLoggingOut(false)
    }
  }

  if (compact) {
    return (
      <div
        className={
          stacked ? 'flex flex-col items-center gap-1.5' : 'flex items-center gap-1.5'
        }
      >
        <span
          title={`${displayName} (@${user.username})${workspace ? ` · ${workspace.name}` : ''}`}
          className="inline-flex h-7 w-7 items-center justify-center rounded-full border border-line text-xs font-semibold"
          style={{ background: palette.card, color: palette.ink }}
        >
          {initial}
        </span>
        {onLogout ? (
          <button
            type="button"
            onClick={() => void handleLogout()}
            disabled={loggingOut}
            aria-label="退出登录"
            title="退出登录"
            className="inline-flex h-7 w-7 items-center justify-center rounded-lg border border-line disabled:opacity-50"
            style={{ background: palette.card, color: palette.sub }}
          >
            <Icon name="logout" size={14} />
          </button>
        ) : null}
        {error ? (
          <span role="alert" className="sr-only">
            {error}
          </span>
        ) : null}
      </div>
    )
  }

  return (
    <div className="flex min-w-0 flex-wrap items-center gap-1.5 text-xs">
      {canSwitch ? (
        <select
          aria-label="切换空间"
          value={workspace?.id ?? ''}
          onChange={(event) => void handleSwitch(event)}
          disabled={switching}
          title={
            workspace
              ? `当前空间：${workspace.name}（${roleLabel(workspace.role)}）`
              : '切换空间'
          }
          className="h-7 max-w-[170px] truncate rounded-lg border border-line bg-card px-2 text-xs font-medium text-ink disabled:opacity-50"
        >
          {workspaceList.map((entry) => (
            <option key={entry.id} value={entry.id}>
              {entry.name} · {roleLabel(entry.role)}
            </option>
          ))}
        </select>
      ) : workspace ? (
        <span
          title={`当前空间：${workspace.name}（${roleLabel(workspace.role)}）`}
          className="inline-flex h-7 max-w-[170px] items-center gap-1 rounded-lg border border-line px-2 font-medium"
          style={{ background: palette.card, color: palette.sub }}
        >
          <span className="truncate">{workspace.name}</span>
        </span>
      ) : null}

      <span
        title={`当前用户：${displayName} (@${user.username})${
          user.isInstanceAdmin ? ' · 实例管理员' : ''
        }`}
        className="inline-flex h-7 max-w-[200px] items-center gap-1 rounded-lg border border-line px-2 font-medium"
        style={{ background: palette.card, color: palette.ink }}
      >
        <span className="truncate">{displayName}</span>
        {displayName !== user.username ? (
          <span className="truncate" style={{ color: palette.muted }}>
            @{user.username}
          </span>
        ) : null}
      </span>

      {onLogout ? (
        <button
          type="button"
          onClick={() => void handleLogout()}
          disabled={loggingOut}
          aria-label="退出登录"
          className="inline-flex h-7 items-center gap-1 rounded-lg border border-line px-2 font-medium disabled:opacity-50"
          style={{ background: palette.card, color: palette.sub }}
        >
          <Icon name="logout" size={13} />
          <span>{loggingOut ? '退出中' : '退出登录'}</span>
        </button>
      ) : null}

      {error ? (
        <span className="break-words text-xs" style={{ color: 'var(--mt-crit)' }} role="alert">
          {error}
        </span>
      ) : null}
    </div>
  )
}
