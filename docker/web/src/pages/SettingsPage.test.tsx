// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../api/client'
import { ThemeProvider } from '../theme/ThemeProvider'
import { SettingsPage } from './SettingsPage'

let container: HTMLDivElement
let root: Root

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

describe('SettingsPage (#2 remove card density)', () => {
  it('omits 卡片密度 control and saves only theme and appearance', async () => {
    vi.spyOn(api, 'getEmbedPolicy').mockResolvedValue({
      enabled: false,
      requireToken: false,
      forceHideBalance: true,
      frameAncestors: "'self'",
    })
    const saveSpy = vi.spyOn(api, 'saveSettings').mockResolvedValue()

    await act(async () => {
      root.render(
        <ThemeProvider>
          <SettingsPage />
        </ThemeProvider>,
      )
    })

    expect(container.textContent).not.toContain('卡片密度')
    expect(container.querySelector('[aria-label="卡片密度"]')).toBeNull()
    expect(container.textContent).toContain('外观模式')
    expect(container.textContent).toContain('默认')
    expect(container.textContent).toContain('网页嵌入范围：仅限本站')
    expect(container.textContent).not.toContain('CSP frame-ancestors')
    expect(container.textContent).not.toContain("'self'")
    expect(container.textContent).not.toContain('缓存命中')
    expect(container.textContent).toContain('24h 同步健康与运行统计')
    expect(container.innerHTML).not.toMatch(/text-\[(?:9|10|11)px\]/)

    const saveBtn = Array.from(container.querySelectorAll('button')).find((btn) =>
      btn.textContent?.includes('保存外观设置'),
    )
    expect(saveBtn).toBeDefined()

    await act(async () => {
      saveBtn?.click()
    })

    expect(saveSpy).toHaveBeenCalledTimes(1)
    const sent = saveSpy.mock.calls[0]?.[0] as Record<string, unknown>
    expect(sent).toEqual({ theme: 'default', appearance: 'system' })
    expect('density' in sent).toBe(false)
  })

  it('displays plain Chinese embed scope summaries for custom origins, none, and wildcard', async () => {
    vi.spyOn(api, 'getEmbedPolicy')
      .mockResolvedValueOnce({
        enabled: true,
        requireToken: false,
        forceHideBalance: true,
        frameAncestors: "'self' https://home.example.com https://dash.example.com",
      })
      .mockResolvedValueOnce({
        enabled: true,
        requireToken: false,
        forceHideBalance: true,
        frameAncestors: "'none'",
      })
      .mockResolvedValueOnce({
        enabled: true,
        requireToken: false,
        forceHideBalance: true,
        frameAncestors: '*',
      })

    await act(async () => {
      root.render(
        <ThemeProvider>
          <SettingsPage />
        </ThemeProvider>,
      )
    })
    expect(container.textContent).toContain(
      '网页嵌入范围：仅允许指定网站（https://home.example.com、https://dash.example.com）',
    )

    act(() => root.unmount())
    root = createRoot(container)
    await act(async () => {
      root.render(
        <ThemeProvider>
          <SettingsPage />
        </ThemeProvider>,
      )
    })
    expect(container.textContent).toContain('网页嵌入范围：禁止嵌入')

    act(() => root.unmount())
    root = createRoot(container)
    await act(async () => {
      root.render(
        <ThemeProvider>
          <SettingsPage />
        </ThemeProvider>,
      )
    })
    expect(container.textContent).toContain('网页嵌入范围：允许所有网页')
  })
})
