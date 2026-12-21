// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../../api/client'
import { ApiError } from '../../api/errors'
import type { WorkspaceMember, WorkspaceRole } from '../../api/types'
import { ThemeProvider } from '../../theme/ThemeProvider'
import { MembersSection } from './MembersSection'

let container: HTMLDivElement
let root: Root

const MEMBERS: WorkspaceMember[] = [
  { userId: 'u-admin', username: 'admin', displayName: '管理员', role: 'owner' },
  { userId: 'u-bob', username: 'bob', displayName: 'Bob', role: 'member' },
]

function setInput(input: HTMLInputElement, value: string) {
  const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value')?.set
  act(() => {
    setter?.call(input, value)
    input.dispatchEvent(new Event('input', { bubbles: true }))
  })
}

function setSelect(select: HTMLSelectElement, value: string) {
  const setter = Object.getOwnPropertyDescriptor(window.HTMLSelectElement.prototype, 'value')?.set
  act(() => {
    setter?.call(select, value)
    select.dispatchEvent(new Event('change', { bubbles: true }))
  })
}

async function settle() {
  await act(async () => {
    await Promise.resolve()
    await Promise.resolve()
    await Promise.resolve()
  })
}

async function renderSection(role: WorkspaceRole, currentUserId = 'u-admin') {
  await act(async () => {
    root.render(
      <ThemeProvider>
        <MembersSection role={role} currentUserId={currentUserId} />
      </ThemeProvider>,
    )
  })
  await settle()
}

async function submitAdd() {
  const form = container.querySelector('#member-add-username')?.closest('form') as HTMLFormElement
  await act(async () => {
    form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))
  })
  await settle()
}

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  container = document.createElement('div')
  document.body.appendChild(container)
  root = createRoot(container)
})

afterEach(() => {
  act(() => root.unmount())
  container.remove()
  vi.restoreAllMocks()
})

describe('MembersSection', () => {
  it('lists members and adds an existing account by username with role', async () => {
    const listSpy = vi.spyOn(api, 'listWorkspaceMembers').mockResolvedValue(MEMBERS)
    const addSpy = vi
      .spyOn(api, 'addWorkspaceMember')
      .mockResolvedValueOnce({
        userId: 'u-carol',
        username: 'carol',
        displayName: 'Carol',
        role: 'admin',
      })
      .mockRejectedValueOnce(new ApiError(404, 'user not found', { code: 'user_not_found' }))
      .mockRejectedValueOnce(new ApiError(409, 'already member', { code: 'already_member' }))
    await renderSection('owner')

    expect(container.textContent).toContain('管理员')
    expect(container.textContent).toContain('@admin')
    expect(container.textContent).toContain('Bob')
    expect(container.textContent).toContain('当前登录')
    expect(container.querySelector('select[aria-label="修改 bob 的角色"]')).not.toBeNull()
    expect(container.querySelector('button[aria-label="移除 bob"]')).not.toBeNull()
    expect(listSpy).toHaveBeenCalledTimes(1)

    setInput(container.querySelector('#member-add-username') as HTMLInputElement, 'carol')
    setSelect(container.querySelector('#member-add-role') as HTMLSelectElement, 'admin')
    await submitAdd()
    expect(addSpy).toHaveBeenCalledWith('carol', 'admin')
    expect(container.textContent).toContain('已添加成员 carol')
    expect((container.querySelector('#member-add-username') as HTMLInputElement).value).toBe('')
    expect((container.querySelector('#member-add-role') as HTMLSelectElement).value).toBe('member')
    expect(listSpy).toHaveBeenCalledTimes(2)

    setInput(container.querySelector('#member-add-username') as HTMLInputElement, 'nobody')
    await submitAdd()
    expect(container.querySelector('[role="alert"]')?.textContent).toBe(
      '未找到该用户名对应的账号',
    )

    setInput(container.querySelector('#member-add-username') as HTMLInputElement, 'bob')
    await submitAdd()
    expect(container.querySelector('[role="alert"]')?.textContent).toBe('该用户已是当前空间成员')
  })

  it('changes member roles and maps last_owner', async () => {
    vi.spyOn(api, 'listWorkspaceMembers').mockResolvedValue(MEMBERS)
    const updateSpy = vi
      .spyOn(api, 'updateWorkspaceMemberRole')
      .mockResolvedValueOnce({
        userId: 'u-bob',
        username: 'bob',
        displayName: 'Bob',
        role: 'viewer',
      })
      .mockRejectedValueOnce(
        new ApiError(400, 'cannot demote the last owner', { code: 'last_owner' }),
      )
    await renderSection('admin')

    const bobSelect = container.querySelector(
      'select[aria-label="修改 bob 的角色"]',
    ) as HTMLSelectElement
    setSelect(bobSelect, 'viewer')
    await settle()
    expect(updateSpy).toHaveBeenCalledWith('u-bob', 'viewer')
    expect(container.textContent).toContain('已将 bob 的角色改为只读')

    const adminSelect = container.querySelector(
      'select[aria-label="修改 admin 的角色"]',
    ) as HTMLSelectElement
    setSelect(adminSelect, 'member')
    await settle()
    expect(updateSpy).toHaveBeenLastCalledWith('u-admin', 'member')
    expect(container.querySelector('[role="alert"]')?.textContent).toBe(
      '不能移除或降级最后一个空间所有者',
    )
  })

  it('removes members and maps last_owner', async () => {
    vi.spyOn(api, 'listWorkspaceMembers').mockResolvedValue(MEMBERS)
    const removeSpy = vi
      .spyOn(api, 'removeWorkspaceMember')
      .mockResolvedValueOnce()
      .mockRejectedValueOnce(
        new ApiError(400, 'cannot remove the last owner', { code: 'last_owner' }),
      )
    await renderSection('owner')

    const removeBob = container.querySelector('button[aria-label="移除 bob"]') as HTMLButtonElement
    await act(async () => {
      removeBob.click()
    })
    await settle()
    expect(removeSpy).toHaveBeenCalledWith('u-bob')
    expect(container.textContent).toContain('已移除成员 bob')

    const removeAdmin = container.querySelector(
      'button[aria-label="移除 admin"]',
    ) as HTMLButtonElement
    await act(async () => {
      removeAdmin.click()
    })
    await settle()
    expect(removeSpy).toHaveBeenLastCalledWith('u-admin')
    expect(container.querySelector('[role="alert"]')?.textContent).toBe(
      '不能移除或降级最后一个空间所有者',
    )
  })

  it('shows a read-only list for member and viewer roles', async () => {
    vi.spyOn(api, 'listWorkspaceMembers').mockResolvedValue(MEMBERS)

    for (const role of ['member', 'viewer'] as const) {
      await renderSection(role)
      expect(container.textContent).toContain('管理员')
      expect(container.textContent).toContain('Bob')
      expect(container.querySelector('#member-add-username')).toBeNull()
      expect(container.querySelector('select[aria-label^="修改"]')).toBeNull()
      expect(container.querySelector('button[aria-label^="移除"]')).toBeNull()
      expect(container.textContent).toContain('仅可查看成员列表')
      expect(container.textContent).toContain(role === 'member' ? '成员' : '只读')
    }
  })

  it('lets admins manage members too', async () => {
    vi.spyOn(api, 'listWorkspaceMembers').mockResolvedValue(MEMBERS)
    await renderSection('admin')
    expect(container.querySelector('#member-add-username')).not.toBeNull()
    expect(container.querySelector('button[aria-label="移除 bob"]')).not.toBeNull()
  })
})
