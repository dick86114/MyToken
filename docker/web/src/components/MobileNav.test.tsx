// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ThemeProvider } from '../theme/ThemeProvider'
import { MobileNav } from './MobileNav'

const hoisted = vi.hoisted(() => ({
  route: 'dashboard' as string,
  navigateTo: vi.fn(),
}))

vi.mock('../auth/AuthProvider', () => ({
  useAuth: () => ({ mock: false }),
}))

vi.mock('../data/SummaryProvider', () => ({
  useSummary: () => ({
    summary: {
      version: '0.0.5',
      kpis: { activeAlerts: 0, syncSuccessRate24h: 1, syncTotal24h: 2, syncFailed24h: 0 },
      accounts: [],
    },
    streamStatus: 'open',
    nextRefreshSeconds: 60,
  }),
}))

vi.mock('../hooks/useHashRoute', () => ({
  useHashRoute: () => hoisted.route,
  navigateTo: hoisted.navigateTo,
}))

let container: HTMLDivElement
let root: Root

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  hoisted.route = 'dashboard'
  hoisted.navigateTo.mockReset()
  window.localStorage.clear()
  container = document.createElement('div')
  document.body.appendChild(container)
  root = createRoot(container)
})

afterEach(() => {
  act(() => root.unmount())
  container.remove()
  window.localStorage.clear()
  delete document.documentElement.dataset.material
  delete document.documentElement.dataset.mode
  delete document.documentElement.dataset.theme
  vi.restoreAllMocks()
})

async function renderNav() {
  await act(async () => {
    root.render(
      <ThemeProvider>
        <MobileNav />
      </ThemeProvider>,
    )
  })
}

describe('MobileNav support entry', () => {
  it('lists 支持 last in the 更多 sheet after 系统设置 and navigates to its own route', async () => {
    await renderNav()
    const moreButton = container.querySelector(
      'button[aria-haspopup="dialog"]',
    ) as HTMLButtonElement | null
    expect(moreButton).not.toBeNull()

    await act(async () => {
      moreButton?.click()
    })

    const items = Array.from(container.querySelectorAll('[role="menu"] [role="menuitem"]'))
    expect(items).toHaveLength(6)
    expect(items[items.length - 2]?.textContent).toContain('系统设置')
    const supportItem = items[items.length - 1] as HTMLButtonElement
    expect(supportItem.textContent?.trim()).toBe('支持')
    expect(supportItem.textContent).not.toContain('主题')

    await act(async () => {
      supportItem.click()
    })
    expect(hoisted.navigateTo).toHaveBeenCalledWith('support')
  })

  it('marks 更多 as the active tab while on the support route', async () => {
    hoisted.route = 'support'
    await renderNav()
    const moreButton = container.querySelector(
      'button[aria-haspopup="dialog"]',
    ) as HTMLButtonElement | null
    expect(moreButton?.getAttribute('aria-current')).toBe('page')
  })
})
