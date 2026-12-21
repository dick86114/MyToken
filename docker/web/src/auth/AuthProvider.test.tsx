// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api, UNAUTHORIZED_EVENT } from '../api/client'
import { ApiError } from '../api/errors'
import type { SessionInfo } from '../api/types'
import { AuthProvider, useAuth, type AuthContextValue } from './AuthProvider'
import { LAST_USERNAME_KEY } from './lastUsername'

let container: HTMLDivElement
let root: Root
let latest: AuthContextValue | null = null

const SESSION: SessionInfo = {
  authenticated: true,
  version: '1.2.3',
  user: { id: 'u-alice', username: 'alice', displayName: 'Alice', isInstanceAdmin: true },
  workspace: { id: 'ws-1', name: '默认空间', role: 'owner' },
  workspaces: [
    { id: 'ws-1', name: '默认空间', role: 'owner' },
    { id: 'ws-2', name: '团队空间', role: 'member' },
  ],
}

function Probe() {
  const auth = useAuth()
  latest = auth
  return (
    <div>
      <span data-testid="state">{auth.state}</span>
      <span data-testid="user">
        {auth.user ? `${auth.user.username}:${String(auth.user.isInstanceAdmin)}` : 'none'}
      </span>
      <span data-testid="workspace">
        {auth.workspace
          ? `${auth.workspace.id}:${auth.workspace.name}:${auth.workspace.role}`
          : 'none'}
      </span>
      <span data-testid="workspaces">{auth.workspaces.map((entry) => entry.id).join(',')}</span>
      <span data-testid="error">{auth.error ?? ''}</span>
      <button
        type="button"
        data-action="login"
        onClick={() => void auth.login('secret', ' alice ').catch(() => undefined)}
      >
        login
      </button>
      <button
        type="button"
        data-action="login-blank"
        onClick={() => void auth.login('secret', '  ').catch(() => undefined)}
      >
        login blank
      </button>
      <button type="button" data-action="logout" onClick={() => void auth.logout()}>
        logout
      </button>
      <button
        type="button"
        data-action="switch"
        onClick={() => void auth.switchWorkspace('ws-2').catch(() => undefined)}
      >
        switch
      </button>
    </div>
  )
}

function text(id: string): string {
  return container.querySelector(`[data-testid="${id}"]`)?.textContent ?? ''
}

async function flush() {
  await act(async () => {
    await Promise.resolve()
    await Promise.resolve()
  })
}

async function renderProbe() {
  await act(async () => {
    root.render(
      <AuthProvider>
        <Probe />
      </AuthProvider>,
    )
  })
  await flush()
}

async function click(action: string) {
  const button = container.querySelector(`button[data-action="${action}"]`) as HTMLButtonElement
  expect(button).not.toBeNull()
  await act(async () => {
    button.click()
  })
  await flush()
}

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  window.localStorage.clear()
  latest = null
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

describe('AuthProvider multi-account session state', () => {
  it('restores user, workspace and workspaces from GET /api/auth/session', async () => {
    vi.spyOn(api, 'getSession').mockResolvedValue(SESSION)
    await renderProbe()
    expect(text('state')).toBe('authenticated')
    expect(text('user')).toBe('alice:true')
    expect(text('workspace')).toBe('ws-1:默认空间:owner')
    expect(text('workspaces')).toBe('ws-1,ws-2')
    expect(latest?.version).toBe('1.2.3')
  })

  it('applies the login session and remembers the last username', async () => {
    vi.spyOn(api, 'getSession').mockResolvedValue({ authenticated: false })
    const loginSpy = vi.spyOn(api, 'login').mockResolvedValue(SESSION)
    window.localStorage.setItem(LAST_USERNAME_KEY, 'old-name')
    await renderProbe()
    expect(text('state')).toBe('unauthenticated')

    await click('login')
    expect(loginSpy).toHaveBeenCalledWith('secret', ' alice ')
    expect(window.localStorage.getItem(LAST_USERNAME_KEY)).toBe('alice')
    expect(text('state')).toBe('authenticated')
    expect(text('user')).toBe('alice:true')
    expect(text('workspace')).toBe('ws-1:默认空间:owner')
  })

  it('falls back to the session username when logging in with a blank account field', async () => {
    vi.spyOn(api, 'getSession').mockResolvedValue({ authenticated: false })
    vi.spyOn(api, 'login').mockResolvedValue({
      ...SESSION,
      user: { id: 'u-admin', username: 'admin', displayName: '', isInstanceAdmin: true },
    })
    window.localStorage.setItem(LAST_USERNAME_KEY, 'stale')
    await renderProbe()

    await click('login-blank')
    expect(window.localStorage.getItem(LAST_USERNAME_KEY)).toBe('admin')
  })

  it('clears user, workspace and workspaces on logout', async () => {
    vi.spyOn(api, 'getSession').mockResolvedValue(SESSION)
    const logoutSpy = vi.spyOn(api, 'logout').mockResolvedValue()
    await renderProbe()
    expect(text('user')).toBe('alice:true')

    await click('logout')
    expect(logoutSpy).toHaveBeenCalledTimes(1)
    expect(text('state')).toBe('unauthenticated')
    expect(text('user')).toBe('none')
    expect(text('workspace')).toBe('none')
    expect(text('workspaces')).toBe('')
  })

  it('switches workspace and keeps the current user when the response omits it', async () => {
    vi.spyOn(api, 'getSession').mockResolvedValue(SESSION)
    const switchSpy = vi.spyOn(api, 'switchWorkspace').mockResolvedValue({
      authenticated: true,
      workspace: { id: 'ws-2', name: '团队空间', role: 'member' },
      workspaces: SESSION.workspaces,
    })
    await renderProbe()

    await click('switch')
    expect(switchSpy).toHaveBeenCalledWith('ws-2')
    expect(text('workspace')).toBe('ws-2:团队空间:member')
    expect(text('user')).toBe('alice:true')
    expect(text('workspaces')).toBe('ws-1,ws-2')
  })

  it('clears session state when a global unauthorized event fires', async () => {
    vi.spyOn(api, 'getSession').mockResolvedValue(SESSION)
    await renderProbe()
    expect(text('state')).toBe('authenticated')

    await act(async () => {
      window.dispatchEvent(new Event(UNAUTHORIZED_EVENT))
    })
    expect(text('state')).toBe('unauthenticated')
    expect(text('user')).toBe('none')
    expect(text('workspace')).toBe('none')
    expect(text('workspaces')).toBe('')
  })

  it('surfaces username_required as the multi-account hint', async () => {
    vi.spyOn(api, 'getSession').mockResolvedValue({ authenticated: false })
    vi.spyOn(api, 'login').mockRejectedValue(
      new ApiError(400, 'username required', { code: 'username_required' }),
    )
    await renderProbe()

    await click('login')
    expect(text('state')).toBe('unauthenticated')
    expect(text('error')).toBe('服务端已启用多账号，请填写用户名')
  })
})
