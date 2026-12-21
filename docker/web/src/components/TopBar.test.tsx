// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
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
