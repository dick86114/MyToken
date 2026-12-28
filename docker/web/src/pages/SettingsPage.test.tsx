// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../api/client'
import type { SessionInfo } from '../api/types'
import { AuthProvider } from '../auth/AuthProvider'
import { ThemeProvider } from '../theme/ThemeProvider'
import { SettingsPage } from './SettingsPage'

let container: HTMLDivElement
let root: Root

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  window.localStorage.clear()
  window.location.hash = ''
  vi.spyOn(api, 'getLLMSettings').mockResolvedValue({
    enabled: true,
    provider: 'deepseek',
    baseUrl: 'https://api.deepseek.com/v1',
    model: 'deepseek-chat',
    apiKeyMasked: 'sk-****demo',
    cacheTtlMinutes: 10,
    source: 'db',
  })
  container = document.createElement('div')
  document.body.appendChild(container)
  root = createRoot(container)
})

afterEach(() => {
  act(() => root.unmount())
  container.remove()
  window.localStorage.clear()
  delete document.documentElement.dataset.material
  vi.restoreAllMocks()
})

describe('SettingsPage (#2 remove card density & #6 background material)', () => {
  it('omits 卡片密度 control, previews 5 background materials and saves backgroundMaterial', async () => {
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
    expect(container.textContent).toContain('背景材质')
    for (const label of ['纯色', '棉纸', '拉丝铝', '液态玻璃', '纸张褶皱']) {
      expect(container.textContent).toContain(label)
    }
    expect(container.textContent).toContain('默认')
    expect(container.textContent).not.toContain('帮助 MyToken 继续成长')
    expect(container.textContent).not.toContain('微信扫码赞赏')
    expect(container.textContent).toContain('网页嵌入范围：仅限本站')
    expect(container.textContent).not.toContain('CSP frame-ancestors')
    expect(container.textContent).not.toContain("'self'")
    expect(container.textContent).not.toContain('缓存命中')
    expect(container.textContent).toContain('24h 同步健康与运行统计')
    expect(container.innerHTML).not.toMatch(/text-\[(?:9|10|11)px\]/)

    const liquidBtn = container.querySelector(
      'button[data-material-option="liquidGlass"]',
    ) as HTMLButtonElement | null
    expect(liquidBtn).not.toBeNull()
    await act(async () => {
      liquidBtn?.click()
    })
    expect(document.documentElement.dataset.material).toBe('liquidGlass')
    expect(window.localStorage.getItem('mytoken.backgroundMaterial')).toBe('liquidGlass')

    // Theme and appearance also apply immediately and persist locally.
    const themeBtn = Array.from(container.querySelectorAll('button')).find((btn) =>
      btn.textContent?.includes('峡湾雾蓝'),
    )
    expect(themeBtn).toBeDefined()
    await act(async () => {
      themeBtn?.click()
    })
    expect(document.documentElement.dataset.theme).toBe('fjord')
    expect(window.localStorage.getItem('mytoken.theme')).toBe('fjord')

    const darkBtn = Array.from(container.querySelectorAll('button')).find(
      (btn) => btn.textContent?.trim() === '深色',
    )
    expect(darkBtn).toBeDefined()
    await act(async () => {
      darkBtn?.click()
    })
    expect(document.documentElement.dataset.mode).toBe('dark')
    expect(window.localStorage.getItem('mytoken.appearance')).toBe('dark')

    const saveBtn = Array.from(container.querySelectorAll('button')).find((btn) =>
      btn.textContent?.includes('同步到服务器'),
    )
    expect(saveBtn).toBeDefined()
    expect(saveBtn?.getAttribute('title')).toContain('已在当前浏览器实时生效')

    await act(async () => {
      saveBtn?.click()
    })

    expect(saveSpy).toHaveBeenCalledTimes(1)
    const sent = saveSpy.mock.calls[0]?.[0] as Record<string, unknown>
    expect(sent).toEqual({
      theme: 'fjord',
      appearance: 'dark',
      backgroundMaterial: 'liquidGlass',
    })
    expect('density' in sent).toBe(false)
    expect(container.textContent).toContain('已同步到服务器')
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

  it('scrolls to and focuses the AI section when deep-linked', async () => {
    vi.spyOn(api, 'getEmbedPolicy').mockResolvedValue({
      enabled: false,
      requireToken: false,
      forceHideBalance: true,
      frameAncestors: "'self'",
    })
    window.location.hash = '#/settings?section=llm'

    await act(async () => {
      root.render(
        <ThemeProvider>
          <SettingsPage />
        </ThemeProvider>,
      )
      await Promise.resolve()
    })

    const section = container.querySelector('#settings-llm')
    expect(section).not.toBeNull()
    expect(section?.textContent).toContain('AI 分析')
    const toggle = section?.querySelector('[role="switch"]')
    expect(toggle).not.toBeNull()
    expect(document.activeElement).toBe(toggle)
  })
})

describe('SettingsPage multi-account sections', () => {
  async function renderWithSession(authenticatedSession: SessionInfo) {
    vi.spyOn(api, 'getEmbedPolicy').mockResolvedValue({
      enabled: false,
      requireToken: false,
      forceHideBalance: true,
      frameAncestors: "'self'",
    })
    vi.spyOn(api, 'getSession').mockResolvedValue(authenticatedSession)
    await act(async () => {
      root.render(
        <ThemeProvider>
          <AuthProvider>
            <SettingsPage />
          </AuthProvider>
        </ThemeProvider>,
      )
    })
    await act(async () => {
      await Promise.resolve()
      await Promise.resolve()
      await Promise.resolve()
    })
  }

  it('shows 账号 and 成员 sections for an instance-admin owner', async () => {
    vi.spyOn(api, 'listAdminUsers').mockResolvedValue([
      {
        id: 'u-admin',
        username: 'admin',
        displayName: '管理员',
        isInstanceAdmin: true,
        isDisabled: false,
        createdAt: 1760000000,
        lastLoginAt: null,
      },
    ])
    vi.spyOn(api, 'listWorkspaceMembers').mockResolvedValue([
      { userId: 'u-admin', username: 'admin', displayName: '管理员', role: 'owner' },
      { userId: 'u-bob', username: 'bob', displayName: 'Bob', role: 'member' },
    ])
    await renderWithSession({
      authenticated: true,
      user: {
        id: 'u-admin',
        username: 'admin',
        displayName: '管理员',
        isInstanceAdmin: true,
      },
      workspace: { id: 'ws-1', name: '默认空间', role: 'owner' },
      workspaces: [{ id: 'ws-1', name: '默认空间', role: 'owner' }],
    })

    expect(container.querySelector('#settings-accounts')).not.toBeNull()
    expect(container.querySelector('#settings-members')).not.toBeNull()
    expect(container.textContent).toContain('实例管理员管理登录账号')
    expect(container.textContent).toContain('当前空间「默认空间」')
    expect(container.textContent).toContain('新建用户')
    expect(container.textContent).toContain('按用户名添加成员')
    expect(container.textContent).toContain('Bob')
    expect(container.querySelector('[data-testid="llm-readonly-notice"]')).toBeNull()
    const llmToggle = container.querySelector('#settings-llm [role="switch"]') as HTMLButtonElement
    expect(llmToggle.disabled).toBe(false)
  })

  it('renders AI settings read-only for non-instance-admin workspace owners', async () => {
    vi.spyOn(api, 'listWorkspaceMembers').mockResolvedValue([
      { userId: 'u-owner', username: 'owner', displayName: 'Owner', role: 'owner' },
    ])
    await renderWithSession({
      authenticated: true,
      user: {
        id: 'u-owner',
        username: 'owner',
        displayName: 'Owner',
        isInstanceAdmin: false,
      },
      workspace: { id: 'ws-1', name: '默认空间', role: 'owner' },
      workspaces: [{ id: 'ws-1', name: '默认空间', role: 'owner' }],
    })

    const section = container.querySelector('#settings-llm')
    expect(section).not.toBeNull()
    expect(section?.querySelector('[data-testid="llm-readonly-notice"]')?.textContent).toBe(
      'AI 分析为实例级设置，仅实例管理员可修改',
    )
    const toggle = section?.querySelector('[role="switch"]') as HTMLButtonElement
    expect(toggle.disabled).toBe(true)
    const buttons = Array.from(section?.querySelectorAll('button') ?? [])
    for (const label of ['获取可用模型', '测试连接', '保存 AI 配置']) {
      const target = buttons.find((button) => button.textContent?.includes(label))
      expect(target, label).toBeDefined()
      expect(target?.disabled, label).toBe(true)
    }
    expect((section?.querySelector('[aria-label="模型"]') as HTMLInputElement).disabled).toBe(true)
  })

  it('hides 账号 for regular users and shows 成员 read-only for members', async () => {
    vi.spyOn(api, 'listWorkspaceMembers').mockResolvedValue([
      { userId: 'u-admin', username: 'admin', displayName: '管理员', role: 'owner' },
      { userId: 'u-bob', username: 'bob', displayName: 'Bob', role: 'member' },
    ])
    await renderWithSession({
      authenticated: true,
      user: { id: 'u-bob', username: 'bob', displayName: 'Bob', isInstanceAdmin: false },
      workspace: { id: 'ws-1', name: '默认空间', role: 'member' },
      workspaces: [{ id: 'ws-1', name: '默认空间', role: 'member' }],
    })

    expect(container.querySelector('#settings-accounts')).toBeNull()
    expect(container.querySelector('#settings-members')).not.toBeNull()
    expect(container.textContent).toContain('当前角色：成员，只读')
    expect(container.querySelector('#member-add-username')).toBeNull()
    expect(container.querySelector('button[aria-label^="移除"]')).toBeNull()
  })
})
