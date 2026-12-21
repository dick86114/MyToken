// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../../api/client'
import { ApiError } from '../../api/errors'
import type { AdminUser } from '../../api/types'
import { ThemeProvider } from '../../theme/ThemeProvider'
import { AccountSection } from './AccountSection'

let container: HTMLDivElement
let root: Root

const USERS: AdminUser[] = [
  {
    id: 'u-admin',
    username: 'admin',
    displayName: '管理员',
    isInstanceAdmin: true,
    isDisabled: false,
    createdAt: 1760000000,
    lastLoginAt: 1760001000,
  },
  {
    id: 'u-bob',
    username: 'bob',
    displayName: '',
    isInstanceAdmin: false,
    isDisabled: true,
    createdAt: 1760002000,
    lastLoginAt: null,
  },
]

function setInput(input: HTMLInputElement, value: string) {
  const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value')?.set
  act(() => {
    setter?.call(input, value)
    input.dispatchEvent(new Event('input', { bubbles: true }))
  })
}

async function settle() {
  await act(async () => {
    await Promise.resolve()
    await Promise.resolve()
    await Promise.resolve()
  })
}

async function renderSection(currentUserId = 'u-admin') {
  await act(async () => {
    root.render(
      <ThemeProvider>
        <AccountSection currentUserId={currentUserId} />
      </ThemeProvider>,
    )
  })
  await settle()
}

function buttonsWithText(text: string): HTMLButtonElement[] {
  return Array.from(container.querySelectorAll('button')).filter((button) =>
    button.textContent?.includes(text),
  ) as HTMLButtonElement[]
}

async function submitCreate() {
  const form = container.querySelector('#admin-new-username')?.closest('form') as HTMLFormElement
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

describe('AccountSection', () => {
  it('lists accounts, highlights the current user and creates a new user', async () => {
    const listSpy = vi.spyOn(api, 'listAdminUsers').mockResolvedValue(USERS)
    const createSpy = vi.spyOn(api, 'createAdminUser').mockResolvedValue({
      id: 'u-carol',
      username: 'carol',
      displayName: 'Carol',
      isInstanceAdmin: true,
      isDisabled: false,
      createdAt: 1760003000,
      lastLoginAt: null,
    })
    await renderSection()

    expect(container.textContent).toContain('管理员')
    expect(container.textContent).toContain('@admin')
    expect(container.textContent).toContain('当前登录')
    expect(container.textContent).toContain('实例管理员')
    expect(container.textContent).toContain('普通用户')
    expect(container.textContent).toContain('已禁用')
    expect(container.textContent).toContain('从未登录')
    expect(listSpy).toHaveBeenCalledTimes(1)

    setInput(container.querySelector('#admin-new-username') as HTMLInputElement, 'carol')
    setInput(container.querySelector('#admin-new-display-name') as HTMLInputElement, 'Carol')
    setInput(container.querySelector('#admin-new-password') as HTMLInputElement, 'password-1')
    const checkbox = container.querySelector('input[type="checkbox"]') as HTMLInputElement
    act(() => checkbox.click())
    await submitCreate()

    expect(createSpy).toHaveBeenCalledWith({
      username: 'carol',
      password: 'password-1',
      displayName: 'Carol',
      isInstanceAdmin: true,
    })
    expect(listSpy).toHaveBeenCalledTimes(2)
    expect(container.textContent).toContain('已创建用户 carol')
    expect((container.querySelector('#admin-new-username') as HTMLInputElement).value).toBe('')
    expect((container.querySelector('#admin-new-password') as HTMLInputElement).value).toBe('')
  })

  it('shows validation and 409 username_taken messages on create', async () => {
    vi.spyOn(api, 'listAdminUsers').mockResolvedValue(USERS)
    const createSpy = vi
      .spyOn(api, 'createAdminUser')
      .mockRejectedValueOnce(new ApiError(409, 'username taken', { code: 'username_taken' }))

    await renderSection()
    setInput(container.querySelector('#admin-new-username') as HTMLInputElement, 'ab')
    setInput(container.querySelector('#admin-new-password') as HTMLInputElement, 'password-1')
    await submitCreate()
    expect(createSpy).not.toHaveBeenCalled()
    expect(container.querySelector('[role="alert"]')?.textContent).toBe(
      '用户名需为 3–32 位字母、数字、点、下划线或连字符',
    )

    setInput(container.querySelector('#admin-new-username') as HTMLInputElement, 'bob')
    await submitCreate()
    expect(createSpy).toHaveBeenCalledWith({
      username: 'bob',
      password: 'password-1',
      displayName: undefined,
      isInstanceAdmin: false,
    })
    expect(container.querySelector('[role="alert"]')?.textContent).toBe('用户名已被占用')
  })

  it('disables/enables users and maps invalid_operation for self-disable and last admin', async () => {
    vi.spyOn(api, 'listAdminUsers')
      .mockResolvedValueOnce(USERS)
      .mockResolvedValue([USERS[0], { ...USERS[1], isDisabled: false }])
    const updateSpy = vi
      .spyOn(api, 'updateAdminUser')
      .mockRejectedValueOnce(
        new ApiError(400, 'cannot disable yourself', { code: 'invalid_operation' }),
      )
      .mockResolvedValueOnce({ ...USERS[1], isDisabled: false })
      .mockRejectedValueOnce(
        new ApiError(400, 'cannot remove the last instance admin', {
          code: 'invalid_operation',
        }),
      )
    await renderSection()

    const selfDisable = buttonsWithText('禁用')[0]
    expect(selfDisable.disabled).toBe(false)
    await act(async () => {
      selfDisable.click()
    })
    await settle()
    expect(updateSpy).toHaveBeenCalledWith('u-admin', { isDisabled: true })
    expect(container.querySelector('[role="alert"]')?.textContent).toBe(
      '不能禁用或降级当前登录的账号',
    )

    const enableButton = buttonsWithText('启用')[0]
    await act(async () => {
      enableButton.click()
    })
    await settle()
    expect(updateSpy).toHaveBeenCalledWith('u-bob', { isDisabled: false })
    expect(container.querySelector('[role="alert"]')).toBeNull()
    expect(container.textContent).toContain('已启用用户 bob')

    const bobDisable = buttonsWithText('禁用')[1]
    expect(bobDisable).toBeDefined()
    await act(async () => {
      bobDisable.click()
    })
    await settle()
    expect(updateSpy).toHaveBeenLastCalledWith('u-bob', { isDisabled: true })
    expect(container.querySelector('[role="alert"]')?.textContent).toBe(
      '至少保留一个实例管理员',
    )
  })

  it('resets a user password with validation and shows success', async () => {
    vi.spyOn(api, 'listAdminUsers').mockResolvedValue(USERS)
    const resetSpy = vi.spyOn(api, 'resetAdminUserPassword').mockResolvedValue()
    await renderSection()

    await act(async () => {
      buttonsWithText('重置密码')[0].click()
    })
    const input = container.querySelector('#reset-password-u-admin') as HTMLInputElement
    expect(input).not.toBeNull()

    setInput(input, 'short')
    const resetForm = input.closest('form') as HTMLFormElement
    await act(async () => {
      resetForm.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))
    })
    expect(resetSpy).not.toHaveBeenCalled()
    expect(container.querySelector('[role="alert"]')?.textContent).toBe('密码至少 8 个字符')

    setInput(input, 'new-password')
    await act(async () => {
      resetForm.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))
    })
    await settle()
    expect(resetSpy).toHaveBeenCalledWith('u-admin', 'new-password')
    expect(container.textContent).toContain('已重置 admin 的密码')
    expect(container.querySelector('#reset-password-u-admin')).toBeNull()
  })

  it('explains when the backend does not implement account management', async () => {
    vi.spyOn(api, 'listAdminUsers').mockRejectedValue(
      new ApiError(404, 'not found', { code: 'not_found' }),
    )
    await renderSection()
    expect(container.querySelector('[role="alert"]')?.textContent).toBe(
      '服务端尚未提供账号管理接口',
    )
  })
})
