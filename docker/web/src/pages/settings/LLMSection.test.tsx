// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../../api/client'
import type { LLMModelsResult, LLMSettings, SessionInfo } from '../../api/types'
import { AuthProvider } from '../../auth/AuthProvider'
import { ThemeProvider } from '../../theme/ThemeProvider'
import { LLMSection } from './LLMSection'

function makeSettings(overrides: Partial<LLMSettings> = {}): LLMSettings {
  return {
    enabled: true,
    provider: 'deepseek',
    baseUrl: 'https://api.deepseek.com/v1',
    model: 'deepseek-chat',
    apiKeyMasked: 'sk-****abcd',
    cacheTtlMinutes: 10,
    source: 'db',
    ...overrides,
  }
}

let container: HTMLDivElement
let root: Root

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  window.location.hash = ''
  container = document.createElement('div')
  document.body.appendChild(container)
  root = createRoot(container)
})

afterEach(() => {
  act(() => root.unmount())
  container.remove()
  vi.restoreAllMocks()
})

async function mount() {
  await act(async () => {
    root.render(
      <ThemeProvider>
        <LLMSection />
      </ThemeProvider>,
    )
    await Promise.resolve()
  })
}

function sessionFor(isInstanceAdmin: boolean): SessionInfo {
  return {
    authenticated: true,
    user: {
      id: isInstanceAdmin ? 'u-admin' : 'u-owner',
      username: isInstanceAdmin ? 'admin' : 'owner',
      displayName: isInstanceAdmin ? '管理员' : '空间所有者',
      isInstanceAdmin,
    },
    // A workspace owner is still read-only for instance-level AI settings
    // unless the account itself is an instance admin.
    workspace: { id: 'ws-1', name: '默认空间', role: 'owner' },
    workspaces: [{ id: 'ws-1', name: '默认空间', role: 'owner' }],
  }
}

async function mountWithSession(session: SessionInfo) {
  vi.spyOn(api, 'getSession').mockResolvedValue(session)
  await act(async () => {
    root.render(
      <ThemeProvider>
        <AuthProvider>
          <LLMSection />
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

function field(label: string): HTMLInputElement {
  const element = container.querySelector(`[aria-label="${label}"]`)
  if (!element) throw new Error(`field ${label} not found`)
  return element as HTMLInputElement
}

function button(label: string): HTMLButtonElement {
  const element = Array.from(container.querySelectorAll('button')).find((item) =>
    item.textContent?.includes(label),
  )
  if (!element) throw new Error(`button ${label} not found`)
  return element as HTMLButtonElement
}

function setInputValue(element: HTMLInputElement, value: string) {
  const setter = Object.getOwnPropertyDescriptor(
    window.HTMLInputElement.prototype,
    'value',
  )?.set
  setter?.call(element, value)
  element.dispatchEvent(new Event('input', { bubbles: true }))
}

describe('LLMSection', () => {
  it('shows the masked key and current model for a saved configuration', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(makeSettings())
    await mount()

    expect(container.textContent).toContain('已配置（sk-****abcd）')
    expect(field('模型').value).toBe('deepseek-chat')
    expect(field('Base URL').value).toBe('https://api.deepseek.com/v1')
    expect(field('供应商').value).toBe('deepseek')
    expect(container.querySelector('[role="switch"]')?.getAttribute('aria-checked')).toBe('true')
    expect(container.textContent).toContain('当前使用网页保存的配置')
  })

  it('autofills the base URL and model when the preset changes', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(
      makeSettings({ provider: '', baseUrl: '', model: '', apiKeyMasked: '', source: 'none' }),
    )
    await mount()

    const select = field('供应商') as unknown as HTMLSelectElement
    await act(async () => {
      select.value = 'openai'
      select.dispatchEvent(new Event('change', { bubbles: true }))
    })
    expect(field('Base URL').value).toBe('https://api.openai.com/v1')
    expect(field('模型').value).toBe('gpt-4o-mini')

    await act(async () => {
      select.value = 'custom'
      select.dispatchEvent(new Event('change', { bubbles: true }))
    })
    expect(field('Base URL').value).toBe('')
    expect(field('模型').value).toBe('')
  })

  it('saves the configuration and omits a blank API key to keep the stored one', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(makeSettings())
    const saveSpy = vi
      .spyOn(api, 'saveLLMSettings')
      .mockResolvedValue(makeSettings({ model: 'deepseek-reasoner', apiKeyMasked: 'sk-****abcd' }))
    await mount()

    await act(async () => {
      setInputValue(field('模型'), 'deepseek-reasoner')
    })
    await act(async () => {
      button('保存 AI 配置').click()
      await Promise.resolve()
    })

    expect(saveSpy).toHaveBeenCalledTimes(1)
    const sent = saveSpy.mock.calls[0][0] as unknown as Record<string, unknown>
    expect(sent).toEqual({
      enabled: true,
      provider: 'deepseek',
      baseUrl: 'https://api.deepseek.com/v1',
      model: 'deepseek-reasoner',
      cacheTtlMinutes: 10,
    })
    expect('apiKey' in sent).toBe(false)
    expect(container.textContent).toContain('已保存并立即生效')

    await act(async () => {
      setInputValue(field('API Key'), 'sk-new-secret-9876wxyz')
    })
    await act(async () => {
      button('保存 AI 配置').click()
      await Promise.resolve()
    })
    const withKey = saveSpy.mock.calls[1][0] as unknown as Record<string, unknown>
    expect(withKey.apiKey).toBe('sk-new-secret-9876wxyz')
  })

  it('blocks saving a custom provider without a base URL or model', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(
      makeSettings({ provider: '', baseUrl: '', model: '', apiKeyMasked: '', source: 'none' }),
    )
    const saveSpy = vi.spyOn(api, 'saveLLMSettings')
    await mount()

    const select = field('供应商') as unknown as HTMLSelectElement
    await act(async () => {
      select.value = 'custom'
      select.dispatchEvent(new Event('change', { bubbles: true }))
    })
    await act(async () => {
      button('保存 AI 配置').click()
      await Promise.resolve()
    })
    expect(saveSpy).not.toHaveBeenCalled()
    expect(container.textContent).toContain('自定义供应商必须填写 Base URL')
  })

  it('reports test connection success and failure without saving', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(makeSettings())
    const testSpy = vi
      .spyOn(api, 'testLLMSettings')
      .mockResolvedValueOnce({ ok: true, message: '连接成功，模型已响应' })
      .mockResolvedValueOnce({
        ok: false,
        code: 'llm_unauthorized',
        message: 'API Key 无效或无权限',
      })
    const saveSpy = vi.spyOn(api, 'saveLLMSettings')
    await mount()

    await act(async () => {
      button('测试连接').click()
      await Promise.resolve()
    })
    expect(testSpy).toHaveBeenCalledTimes(1)
    expect(container.textContent).toContain('连接成功：连接成功，模型已响应')

    await act(async () => {
      button('测试连接').click()
      await Promise.resolve()
    })
    expect(container.textContent).toContain('连接失败：API Key 无效或无权限')
    expect(saveSpy).not.toHaveBeenCalled()
  })

  it('fetches available models, filters them and fills the field on selection', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(makeSettings())
    const listSpy = vi.spyOn(api, 'listLLMModels').mockResolvedValue({
      ok: true,
      models: ['deepseek-chat', 'deepseek-reasoner', 'deepseek-coder'],
    })
    await mount()

    await act(async () => {
      button('获取可用模型').click()
      await Promise.resolve()
      await Promise.resolve()
    })
    expect(listSpy).toHaveBeenCalledWith({
      provider: 'deepseek',
      baseUrl: 'https://api.deepseek.com/v1',
    })
    expect(container.querySelector('[data-testid="model-options"]')).not.toBeNull()

    await act(async () => {
      setInputValue(field('搜索模型'), 'reason')
    })
    expect(container.textContent).toContain('deepseek-reasoner')
    expect(container.textContent).not.toContain('deepseek-coder')

    await act(async () => {
      button('deepseek-reasoner').click()
      await Promise.resolve()
    })
    expect(field('模型').value).toBe('deepseek-reasoner')
    expect(container.querySelector('[data-testid="model-options"]')).toBeNull()
  })

  it('shows a loading state and carries an unsaved key only in the list request', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(makeSettings())
    let resolveList: ((value: LLMModelsResult) => void) | null = null
    const listSpy = vi.spyOn(api, 'listLLMModels').mockReturnValue(
      new Promise<LLMModelsResult>((resolve) => {
        resolveList = resolve
      }),
    )
    const saveSpy = vi.spyOn(api, 'saveLLMSettings')
    await mount()

    await act(async () => {
      setInputValue(field('API Key'), 'sk-unsaved-1234')
    })
    await act(async () => {
      button('获取可用模型').click()
      await Promise.resolve()
    })
    const loading = button('获取中…')
    expect(loading.disabled).toBe(true)
    expect(listSpy).toHaveBeenCalledWith({
      provider: 'deepseek',
      baseUrl: 'https://api.deepseek.com/v1',
      apiKey: 'sk-unsaved-1234',
    })
    expect(saveSpy).not.toHaveBeenCalled()

    await act(async () => {
      resolveList?.({ ok: true, models: ['deepseek-chat'] })
      await Promise.resolve()
      await Promise.resolve()
    })
    expect(container.querySelector('[data-testid="model-options"]')).not.toBeNull()
  })

  it('reports list failures and an empty model list', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(makeSettings())
    const listSpy = vi
      .spyOn(api, 'listLLMModels')
      .mockResolvedValueOnce({
        ok: false,
        models: [],
        code: 'llm_unauthorized',
        message: 'API Key 无效或无权限',
      })
      .mockResolvedValueOnce({
        ok: true,
        models: [],
        message: '该 Key/套餐没有返回可用模型',
      })
    await mount()

    await act(async () => {
      button('获取可用模型').click()
      await Promise.resolve()
      await Promise.resolve()
    })
    expect(container.querySelector('[data-testid="model-error"]')?.textContent).toContain(
      'API Key 无效或无权限',
    )
    expect(container.querySelector('[data-testid="model-options"]')).toBeNull()

    await act(async () => {
      button('获取可用模型').click()
      await Promise.resolve()
      await Promise.resolve()
    })
    expect(container.querySelector('[data-testid="model-empty"]')?.textContent).toContain(
      '该 Key/套餐没有返回可用模型',
    )
    expect(listSpy).toHaveBeenCalledTimes(2)
  })

  it('clears the fetched list when the provider or base URL changes', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(makeSettings())
    vi.spyOn(api, 'listLLMModels').mockResolvedValue({
      ok: true,
      models: ['deepseek-chat', 'deepseek-reasoner'],
    })
    await mount()

    await act(async () => {
      button('获取可用模型').click()
      await Promise.resolve()
      await Promise.resolve()
    })
    expect(container.querySelector('[data-testid="model-options"]')).not.toBeNull()

    const select = field('供应商') as unknown as HTMLSelectElement
    await act(async () => {
      select.value = 'openai'
      select.dispatchEvent(new Event('change', { bubbles: true }))
    })
    expect(container.querySelector('[data-testid="model-options"]')).toBeNull()

    await act(async () => {
      button('获取可用模型').click()
      await Promise.resolve()
      await Promise.resolve()
    })
    expect(container.querySelector('[data-testid="model-options"]')).not.toBeNull()

    await act(async () => {
      setInputValue(field('Base URL'), 'https://gateway.example.com/v1')
    })
    expect(container.querySelector('[data-testid="model-options"]')).toBeNull()
  })

  it('blocks saving or testing a GLM config without a model', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(
      makeSettings({ provider: '', baseUrl: '', model: '', apiKeyMasked: '', source: 'none' }),
    )
    const saveSpy = vi.spyOn(api, 'saveLLMSettings')
    const testSpy = vi.spyOn(api, 'testLLMSettings')
    await mount()

    const select = field('供应商') as unknown as HTMLSelectElement
    await act(async () => {
      select.value = 'glm'
      select.dispatchEvent(new Event('change', { bubbles: true }))
    })
    expect(field('模型').value).toBe('')
    expect(container.textContent).not.toContain('glm-4-flash')

    await act(async () => {
      button('保存 AI 配置').click()
      await Promise.resolve()
    })
    expect(saveSpy).not.toHaveBeenCalled()
    expect(container.textContent).toContain('请填写模型，或点击「获取可用模型」')

    await act(async () => {
      button('测试连接').click()
      await Promise.resolve()
    })
    expect(testSpy).not.toHaveBeenCalled()
    expect(container.textContent).toContain('请填写模型，或点击「获取可用模型」')

    // Choosing a model from the fetched list makes the configuration valid.
    await act(async () => {
      setInputValue(field('模型'), 'glm-5.3-flash')
    })
    await act(async () => {
      button('保存 AI 配置').click()
      await Promise.resolve()
    })
    expect(saveSpy).toHaveBeenCalledTimes(1)
    expect(saveSpy.mock.calls[0][0]).toMatchObject({
      provider: 'glm',
      model: 'glm-5.3-flash',
    })
  })

  it('shows a fetch hint instead of static model recommendations', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(
      makeSettings({ provider: '', baseUrl: '', model: '', apiKeyMasked: '', source: 'none' }),
    )
    await mount()

    const hint = container.querySelector('[data-testid="model-hint"]')
    expect(hint?.textContent).toContain('获取可用模型')
    expect(container.querySelector('[data-testid="model-presets"]')).toBeNull()
    expect(container.textContent).not.toContain('预设模型')

    const select = field('供应商') as unknown as HTMLSelectElement
    await act(async () => {
      select.value = 'glm'
      select.dispatchEvent(new Event('change', { bubbles: true }))
    })
    expect(field('模型').value).toBe('')
    expect(field('模型').placeholder).toContain('获取可用模型')
    expect(container.querySelector('[data-testid="model-note"]')?.textContent).toContain(
      '套餐内可用模型请点击「获取可用模型」用当前 Key 确认',
    )
    expect(container.textContent).not.toContain('glm-4-flash')

    await act(async () => {
      select.value = 'custom'
      select.dispatchEvent(new Event('change', { bubbles: true }))
    })
    expect(container.querySelector('[data-testid="model-hint"]')?.textContent).toContain(
      '也可手动填写',
    )
    expect(container.querySelector('[data-testid="model-note"]')).toBeNull()
  })

  it('renders the AI fields in configuration order', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(makeSettings())
    await mount()

    const labels = Array.from(container.querySelectorAll('[aria-label]')).map((element) =>
      element.getAttribute('aria-label'),
    )
    const order = ['供应商', 'Base URL', 'API Key', '模型', '分析刷新间隔']
    const positions = order.map((label) => labels.indexOf(label))
    expect(positions.every((position) => position >= 0)).toBe(true)
    expect([...positions].sort((a, b) => a - b)).toEqual(positions)

    const text = container.textContent ?? ''
    const testPosition = text.indexOf('测试连接')
    const savePosition = text.indexOf('保存 AI 配置')
    expect(testPosition).toBeGreaterThan(positions[positions.length - 1])
    expect(savePosition).toBeGreaterThan(testPosition)
  })

  it('groups MyToken providers first and the others second', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(makeSettings())
    await mount()

    const groups = Array.from(container.querySelectorAll('optgroup')).map((group) => ({
      label: group.label,
      values: Array.from(group.querySelectorAll('option')).map((option) => option.value),
    }))
    expect(groups.map((group) => group.label)).toEqual(['MyToken 供应商', '其他'])
    expect(groups[0].values).toEqual(['deepseek', 'glm', 'xiaomi', 'volcengine', 'newapi'])
    expect(groups[1].values).toEqual([
      'openai',
      'anthropic',
      'gemini',
      'moonshot',
      'qwen',
      'ollama',
      'custom',
    ])
  })

  it('fills the Xiaomi, Volcengine and New API presets', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(
      makeSettings({ provider: '', baseUrl: '', model: '', apiKeyMasked: '', source: 'none' }),
    )
    await mount()
    const select = field('供应商') as unknown as HTMLSelectElement

    await act(async () => {
      select.value = 'xiaomi'
      select.dispatchEvent(new Event('change', { bubbles: true }))
    })
    expect(field('Base URL').value).toBe('https://api.xiaomimimo.com/v1')
    expect(field('模型').value).toBe('')
    expect(field('模型').placeholder).toContain('mimo-v2.5-pro')
    expect(container.querySelector('[data-testid="model-note"]')?.textContent).toContain(
      'token-plan-cn.xiaomimimo.com',
    )

    await act(async () => {
      select.value = 'volcengine'
      select.dispatchEvent(new Event('change', { bubbles: true }))
    })
    expect(field('Base URL').value).toBe('https://ark.cn-beijing.volces.com/api/v3')
    expect(field('模型').value).toBe('')
    expect(field('模型').placeholder).toContain('endpoint id')

    await act(async () => {
      select.value = 'newapi'
      select.dispatchEvent(new Event('change', { bubbles: true }))
    })
    expect(field('Base URL').value).toBe('')
    expect(field('模型').value).toBe('')

    const saveSpy = vi.spyOn(api, 'saveLLMSettings')
    await act(async () => {
      button('保存 AI 配置').click()
      await Promise.resolve()
    })
    expect(saveSpy).not.toHaveBeenCalled()
    expect(container.textContent).toContain('New API 必须填写 Base URL')
  })

  it('saves the analysis refresh interval', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(makeSettings())
    const saveSpy = vi.spyOn(api, 'saveLLMSettings').mockResolvedValue(makeSettings())
    await mount()

    const select = field('分析刷新间隔') as unknown as HTMLSelectElement
    expect(select.value).toBe('10')
    await act(async () => {
      select.value = '30'
      select.dispatchEvent(new Event('change', { bubbles: true }))
    })
    await act(async () => {
      button('保存 AI 配置').click()
      await Promise.resolve()
    })

    expect(saveSpy.mock.calls[0][0]).toMatchObject({ cacheTtlMinutes: 30 })
  })

})

describe('LLMSection instance-admin gating', () => {
  it('shows a read-only notice and disables every control for non-instance-admin sessions', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(makeSettings())
    const saveSpy = vi.spyOn(api, 'saveLLMSettings')
    const testSpy = vi.spyOn(api, 'testLLMSettings')
    const listSpy = vi.spyOn(api, 'listLLMModels')
    await mountWithSession(sessionFor(false))

    const notice = container.querySelector('[data-testid="llm-readonly-notice"]')
    expect(notice?.textContent).toBe('AI 分析为实例级设置，仅实例管理员可修改')
    expect(field('供应商').disabled).toBe(true)
    expect(field('Base URL').disabled).toBe(true)
    expect(field('API Key').disabled).toBe(true)
    expect(field('模型').disabled).toBe(true)
    expect(field('分析刷新间隔').disabled).toBe(true)

    const toggle = container.querySelector('[role="switch"]') as HTMLButtonElement
    expect(toggle.disabled).toBe(true)
    expect(button('获取可用模型').disabled).toBe(true)
    expect(button('测试连接').disabled).toBe(true)
    expect(button('保存 AI 配置').disabled).toBe(true)

    await act(async () => {
      button('保存 AI 配置').click()
      button('测试连接').click()
      button('获取可用模型').click()
      toggle.click()
      await Promise.resolve()
    })
    expect(saveSpy).not.toHaveBeenCalled()
    expect(testSpy).not.toHaveBeenCalled()
    expect(listSpy).not.toHaveBeenCalled()
    expect(toggle.getAttribute('aria-checked')).toBe('true')
  })

  it('allows instance admins to edit, test and save the configuration', async () => {
    vi.spyOn(api, 'getLLMSettings').mockResolvedValue(makeSettings())
    const saveSpy = vi
      .spyOn(api, 'saveLLMSettings')
      .mockResolvedValue(makeSettings({ model: 'deepseek-reasoner' }))
    await mountWithSession(sessionFor(true))

    expect(container.querySelector('[data-testid="llm-readonly-notice"]')).toBeNull()
    expect(field('模型').disabled).toBe(false)
    expect(field('API Key').disabled).toBe(false)
    const toggle = container.querySelector('[role="switch"]') as HTMLButtonElement
    expect(toggle.disabled).toBe(false)
    expect(button('获取可用模型').disabled).toBe(false)
    expect(button('测试连接').disabled).toBe(false)
    expect(button('保存 AI 配置').disabled).toBe(false)

    await act(async () => {
      setInputValue(field('模型'), 'deepseek-reasoner')
    })
    await act(async () => {
      button('保存 AI 配置').click()
      await Promise.resolve()
    })
    expect(saveSpy).toHaveBeenCalledTimes(1)
    expect(saveSpy.mock.calls[0][0]).toMatchObject({ model: 'deepseek-reasoner' })
  })
})
