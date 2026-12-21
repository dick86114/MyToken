// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../api/errors'
import type { SessionUser, WorkspaceSummary } from '../api/types'
import { ThemeProvider } from '../theme/ThemeProvider'
import { SessionMenu, type SessionMenuProps } from './SessionMenu'

let container: HTMLDivElement
let root: Root

const USER: SessionUser = {
  id: 'u-alice',
  username: 'alice',
  displayName: 'Alice',
  isInstanceAdmin: false,
}
const WORKSPACE: WorkspaceSummary = { id: 'ws-1', name: '默认空间', role: 'owner' }
const WORKSPACES: WorkspaceSummary[] = [
  WORKSPACE,
  { id: 'ws-2', name: '团队空间', role: 'member' },
]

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

function renderMenu(props: SessionMenuProps) {
  act(() => {
    root.render(
      <ThemeProvider>
        <SessionMenu {...props} />
      </ThemeProvider>,
    )
  })
}

describe('SessionMenu', () => {
  it('shows the current user and workspace without a switcher for a single workspace', () => {
    renderMenu({ user: USER, workspace: WORKSPACE, workspaces: [WORKSPACE] })
    expect(container.textContent).toContain('Alice')
    expect(container.textContent).toContain('@alice')
    expect(container.textContent).toContain('默认空间')
    expect(container.querySelector('select[aria-label="切换空间"]')).toBeNull()
  })

  it('offers workspace switching and updates through the callback', async () => {
    const onSwitch = vi.fn(async () => {})
    renderMenu({
      user: USER,
      workspace: WORKSPACE,
      workspaces: WORKSPACES,
      onSwitchWorkspace: onSwitch,
    })
    const select = container.querySelector(
      'select[aria-label="切换空间"]',
    ) as HTMLSelectElement | null
    expect(select).not.toBeNull()
    expect(select?.value).toBe('ws-1')
    expect(Array.from(select?.options ?? []).map((option) => option.textContent)).toEqual([
      '默认空间 · 所有者',
      '团队空间 · 成员',
    ])

    await act(async () => {
      select!.value = 'ws-2'
      select!.dispatchEvent(new Event('change', { bubbles: true }))
      await Promise.resolve()
    })
    expect(onSwitch).toHaveBeenCalledWith('ws-2')
  })

  it('reports a non-member 404 clearly when switching workspaces', async () => {
    const onSwitch = vi.fn(async () => {
      throw new ApiError(404, 'not found', { code: 'not_found' })
    })
    renderMenu({
      user: USER,
      workspace: WORKSPACE,
      workspaces: WORKSPACES,
      onSwitchWorkspace: onSwitch,
    })
    const select = container.querySelector(
      'select[aria-label="切换空间"]',
    ) as HTMLSelectElement | null
    await act(async () => {
      select!.value = 'ws-2'
      select!.dispatchEvent(new Event('change', { bubbles: true }))
      await Promise.resolve()
      await Promise.resolve()
    })
    expect(container.querySelector('[role="alert"]')?.textContent).toBe(
      '无法切换到该空间：你不是该空间的成员',
    )
  })

  it('logs out through the callback', async () => {
    const onLogout = vi.fn(async () => {})
    renderMenu({ user: USER, workspace: WORKSPACE, onLogout })
    const button = container.querySelector('button[aria-label="退出登录"]') as HTMLButtonElement
    expect(button).not.toBeNull()
    await act(async () => {
      button.click()
      await Promise.resolve()
    })
    expect(onLogout).toHaveBeenCalledTimes(1)
  })

  it('renders a compact glyph variant for rails and top nav bars', () => {
    const onLogout = vi.fn(async () => {})
    renderMenu({ user: USER, workspace: WORKSPACE, onLogout, compact: true })
    expect(container.textContent).toContain('A')
    expect(container.textContent).not.toContain('Alice')
    expect(container.querySelector('button[aria-label="退出登录"]')).not.toBeNull()
  })
})
