// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../api/client'
import { ApiError } from '../api/errors'
import type { SessionInfo } from '../api/types'
import { AuthProvider } from '../auth/AuthProvider'
import { LAST_USERNAME_KEY } from '../auth/lastUsername'
import { ThemeProvider } from '../theme/ThemeProvider'
import { LoginPage } from './LoginPage'

let container: HTMLDivElement
let root: Root

const SESSION: SessionInfo = {
  authenticated: true,
  user: { id: 'u-alice', username: 'alice', displayName: 'Alice', isInstanceAdmin: false },
  workspace: { id: 'ws-1', name: '默认空间', role: 'owner' },
  workspaces: [{ id: 'ws-1', name: '默认空间', role: 'owner' }],
}

function setInput(input: HTMLInputElement, value: string) {
  const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value')?.set
  act(() => {
    setter?.call(input, value)
    input.dispatchEvent(new Event('input', { bubbles: true }))
  })
}

async function renderPage() {
  await act(async () => {
    root.render(
      <ThemeProvider>
        <AuthProvider>
          <LoginPage />
        </AuthProvider>
      </ThemeProvider>,
    )
  })
  await act(async () => {
    await Promise.resolve()
    await Promise.resolve()
  })
}

async function submitForm() {
  const form = container.querySelector('form') as HTMLFormElement
  await act(async () => {
    form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))
    await Promise.resolve()
    await Promise.resolve()
  })
}

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  window.localStorage.clear()
  container = document.createElement('div')
  document.body.appendChild(container)
  root = createRoot(container)
})

afterEach(() => {
  act(() => root.unmount())
  container.remove()
  window.localStorage.clear()
  vi.restoreAllMocks()
})

describe('LoginPage multi-account fields', () => {
  it('prefills the last remembered username and sends username with the password', async () => {
    vi.spyOn(api, 'getSession').mockResolvedValue({ authenticated: false })
    const loginSpy = vi.spyOn(api, 'login').mockResolvedValue(SESSION)
    window.localStorage.setItem(LAST_USERNAME_KEY, 'alice')
    await renderPage()

    const username = container.querySelector('#username') as HTMLInputElement
    expect(username).not.toBeNull()
    expect(container.textContent).toContain('用户名（账号）')
    expect(username.value).toBe('alice')

    const password = container.querySelector('#password') as HTMLInputElement
    setInput(password, 'secret')
    await submitForm()
    expect(loginSpy).toHaveBeenCalledWith('secret', 'alice')
  })

  it('allows an empty username for single-admin instances', async () => {
    vi.spyOn(api, 'getSession').mockResolvedValue({ authenticated: false })
    const loginSpy = vi.spyOn(api, 'login').mockResolvedValue({
      ...SESSION,
      user: { id: 'u-admin', username: 'admin', displayName: '', isInstanceAdmin: true },
    })
    await renderPage()

    const username = container.querySelector('#username') as HTMLInputElement
    expect(username.value).toBe('')
    const password = container.querySelector('#password') as HTMLInputElement
    setInput(password, 'secret')
    await submitForm()
    expect(loginSpy).toHaveBeenCalledWith('secret', undefined)
  })

  it('shows the multi-account hint when the server replies username_required', async () => {
    vi.spyOn(api, 'getSession').mockResolvedValue({ authenticated: false })
    vi.spyOn(api, 'login').mockRejectedValue(
      new ApiError(400, 'username required', { code: 'username_required' }),
    )
    await renderPage()

    const password = container.querySelector('#password') as HTMLInputElement
    setInput(password, 'secret')
    await submitForm()
    expect(container.querySelector('[role="alert"]')?.textContent).toBe(
      '服务端已启用多账号，请填写用户名',
    )
  })

  it('defaults the setup username to admin and sends it on setup', async () => {
    vi.spyOn(api, 'getSession').mockResolvedValue({
      authenticated: false,
      setupRequired: true,
    })
    const setupSpy = vi.spyOn(api, 'setup').mockResolvedValue(SESSION)
    await renderPage()

    const username = container.querySelector('#username') as HTMLInputElement
    expect(username.value).toBe('admin')
    expect(container.textContent).toContain('设置管理员密码')
    setInput(container.querySelector('#password') as HTMLInputElement, 'secret12')
    setInput(container.querySelector('#password-confirmation') as HTMLInputElement, 'secret12')
    await submitForm()
    expect(setupSpy).toHaveBeenCalledWith('secret12', 'admin')
  })

  it('rejects an invalid setup username before calling the API', async () => {
    vi.spyOn(api, 'getSession').mockResolvedValue({
      authenticated: false,
      setupRequired: true,
    })
    const setupSpy = vi.spyOn(api, 'setup').mockResolvedValue(SESSION)
    await renderPage()

    setInput(container.querySelector('#username') as HTMLInputElement, 'bad name')
    setInput(container.querySelector('#password') as HTMLInputElement, 'secret12')
    setInput(container.querySelector('#password-confirmation') as HTMLInputElement, 'secret12')
    await submitForm()
    expect(setupSpy).not.toHaveBeenCalled()
    expect(container.querySelector('[role="alert"]')?.textContent).toBe(
      '用户名需为 3–32 位字母、数字、点、下划线或连字符',
    )
  })
})
