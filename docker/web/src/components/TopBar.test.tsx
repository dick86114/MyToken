// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../api/client'
import { AuthProvider } from '../auth/AuthProvider'
import type { ViewportProfile } from '../hooks/useViewportProfile'
import { ThemeProvider } from '../theme/ThemeProvider'
import { TopBar } from './TopBar'

vi.mock('../data/SummaryProvider', () => ({
  useSummary: () => ({
    refresh: vi.fn(async () => {}),
    refreshing: false,
    cooldownSeconds: null,
    refreshNotice: null,
  }),
}))

let container: HTMLDivElement
let root: Root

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

function renderTopBar(profile: ViewportProfile) {
  act(() => {
    root.render(
      <ThemeProvider>
        <TopBar
          title="总览"
          providerIds={['glm', 'deepseek']}
          providerFilter="all"
          onProviderFilter={vi.fn()}
          profile={profile}
        />
      </ThemeProvider>,
    )
  })
}

function densityButtons(): HTMLButtonElement[] {
  const group = container.querySelector('[role="group"][aria-label="卡片密度"]')
  expect(group).not.toBeNull()
  return Array.from(group?.querySelectorAll('button') ?? [])
}

describe('TopBar density segmented order (#165)', () => {
  it('orders both desktop and tablet/mobile segmented controls as [简洁, 完整]', () => {
    for (const profile of ['16:9', '4:3', '9:16'] as const) {
      renderTopBar(profile)
      expect(densityButtons().map((button) => button.textContent)).toEqual(['简洁', '完整'])
    }
  })

  it('keeps compact/full density values and persistence unchanged', () => {
    renderTopBar('16:9')
    expect(window.localStorage.getItem('mytoken.density')).toBe('full')
    const [compactButton, fullButton] = densityButtons()
    // Default density is full, so 完整 is active even though it renders second.
    expect(compactButton.getAttribute('aria-pressed')).toBe('false')
    expect(fullButton.getAttribute('aria-pressed')).toBe('true')

    act(() => {
      compactButton.click()
    })
    expect(densityButtons()[0].getAttribute('aria-pressed')).toBe('true')
    expect(densityButtons()[1].getAttribute('aria-pressed')).toBe('false')
    expect(window.localStorage.getItem('mytoken.density')).toBe('compact')

    act(() => {
      densityButtons()[1].click()
    })
    expect(densityButtons()[1].getAttribute('aria-pressed')).toBe('true')
    expect(window.localStorage.getItem('mytoken.density')).toBe('full')
  })
})

describe('TopBar session controls', () => {
  it('shows the current user/workspace and switches workspace from TopBar', async () => {
    vi.spyOn(api, 'getSession').mockResolvedValue({
      authenticated: true,
      user: { id: 'u-alice', username: 'alice', displayName: 'Alice', isInstanceAdmin: false },
      workspace: { id: 'ws-1', name: '默认空间', role: 'owner' },
      workspaces: [
        { id: 'ws-1', name: '默认空间', role: 'owner' },
        { id: 'ws-2', name: '团队空间', role: 'member' },
      ],
    })
    const switchSpy = vi.spyOn(api, 'switchWorkspace').mockResolvedValue({
      authenticated: true,
      workspace: { id: 'ws-2', name: '团队空间', role: 'member' },
    })

    await act(async () => {
      root.render(
        <ThemeProvider>
          <AuthProvider>
            <TopBar
              title="总览"
              providerIds={['glm']}
              providerFilter="all"
              onProviderFilter={vi.fn()}
              profile="16:9"
            />
          </AuthProvider>
        </ThemeProvider>,
      )
    })
    await act(async () => {
      await Promise.resolve()
      await Promise.resolve()
    })

    expect(container.textContent).toContain('Alice')
    expect(container.textContent).toContain('@alice')
    const select = container.querySelector(
      'select[aria-label="切换空间"]',
    ) as HTMLSelectElement | null
    expect(select).not.toBeNull()
    await act(async () => {
      select!.value = 'ws-2'
      select!.dispatchEvent(new Event('change', { bubbles: true }))
      await Promise.resolve()
    })
    expect(switchSpy).toHaveBeenCalledWith('ws-2')
  })
})
