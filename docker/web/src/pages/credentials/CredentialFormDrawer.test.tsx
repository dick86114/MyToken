// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Credential } from '../../api/types'
import { ThemeProvider } from '../../theme/ThemeProvider'
import { CredentialForm } from './CredentialFormDrawer'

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
})

function credential(overrides: Partial<Credential> = {}): Credential {
  return {
    id: 'cred-1',
    name: 'DeepSeek 主号',
    providerId: 'deepseek',
    credentialKind: 'apiKey',
    keySuffix: '9f2a',
    maskedSecret: 'sk-****9f2a',
    metadata: {},
    sortOrder: 0,
    enabled: true,
    autoPaused: false,
    pauseReason: '',
    refreshIntervalSec: 900,
    createdAt: 0,
    updatedAt: 0,
    ...overrides,
  }
}

function renderForm(overrides: {
  mode: 'create' | 'edit'
  credential: Credential | null
}) {
  act(() => {
    root.render(
      <ThemeProvider>
        <CredentialForm
          open
          mode={overrides.mode}
          credential={overrides.credential}
          saving={false}
          serverError={null}
          onCreate={vi.fn(async () => true)}
          onUpdate={vi.fn(async () => true)}
          onClose={vi.fn()}
        />
      </ThemeProvider>,
    )
  })
}

describe('CredentialForm newAPI access-token guidance', () => {
  it('switches the secret copy and hints to the newAPI access token, and back', () => {
    renderForm({ mode: 'create', credential: null })

    const secretInput = () => container.querySelector('input[type="password"]') as HTMLInputElement
    // Default provider (GLM) keeps the generic copy and shows no newAPI hint.
    expect(container.textContent).toContain('Secret')
    expect(secretInput().placeholder).toBe('sk-…')
    expect(container.textContent).not.toContain('用户访问令牌')
    expect(container.textContent).not.toContain('模型 API Key（sk-）')

    const select = container.querySelector('select') as HTMLSelectElement
    act(() => {
      select.value = 'newAPI'
      select.dispatchEvent(new Event('change', { bubbles: true }))
    })

    expect(container.textContent).toContain('用户访问令牌')
    expect(container.textContent).toContain(
      '在 New API 个人设置 → 访问令牌 生成；模型 API Key（sk-）不能用于用量查询',
    )
    expect(container.textContent).toContain('数字用户 ID')
    expect(container.textContent).toContain('个人资料页显示的数字 ID')
    expect(secretInput().placeholder).toBe('粘贴 New API 用户访问令牌')

    act(() => {
      select.value = 'deepseek'
      select.dispatchEvent(new Event('change', { bubbles: true }))
    })
    expect(container.textContent).not.toContain('用户访问令牌')
    expect(container.textContent).not.toContain('数字用户 ID')
    expect(secretInput().placeholder).toBe('sk-…')
  })

  it('keeps the access-token label and hint when editing a newAPI credential', () => {
    renderForm({
      mode: 'edit',
      credential: credential({
        providerId: 'newAPI',
        credentialKind: 'bearerAPIKey',
        maskedSecret: 'sk-****881d',
        metadata: { baseURL: 'https://newapi.example.com', userID: '42' },
      }),
    })

    expect(container.textContent).toContain('用户访问令牌')
    expect(container.textContent).toContain('模型 API Key（sk-）不能用于用量查询')
    expect(container.textContent).toContain('数字用户 ID')
    expect(container.textContent).toContain('个人资料页显示的数字 ID')
    const secretInput = container.querySelector('input[type="password"]') as HTMLInputElement
    expect(secretInput.placeholder).toBe('留空保持不变 · sk-****881d')
  })
})

describe('CredentialForm drawer state synchronization & provider lock', () => {
  it('prefills non-default providers, locks provider selector in edit mode, and resets when switching credentials or modes', () => {
    const deepseek = credential()
    const newapi = credential({
      id: 'cred-2',
      name: 'New API 节点',
      providerId: 'newAPI',
      refreshIntervalSec: 1800,
      metadata: {
        baseURL: 'https://newapi.example.com',
        userID: '42',
      },
    })

    act(() => {
      root.render(
        <ThemeProvider>
          <CredentialForm
            open
            mode="edit"
            credential={deepseek}
            saving={false}
            serverError={null}
            onCreate={vi.fn(async () => true)}
            onUpdate={vi.fn(async () => true)}
            onClose={vi.fn()}
          />
        </ThemeProvider>,
      )
    })

    const providerSelect = container.querySelector('select') as HTMLSelectElement
    expect(providerSelect.value).toBe('deepseek')
    expect(providerSelect.disabled).toBe(true)
    expect(container.textContent).toContain('已锁定')
    expect(container.textContent).toContain('已保存')

    const textInputs = Array.from(container.querySelectorAll('input'))
    expect(textInputs.some((input) => input.value === 'DeepSeek 主号')).toBe(true)
    expect(textInputs.some((input) => input.value === '15')).toBe(true)

    // Switch directly to a different non-default credential (New API with metadata).
    act(() => {
      root.render(
        <ThemeProvider>
          <CredentialForm
            open
            mode="edit"
            credential={newapi}
            saving={false}
            serverError={null}
            onCreate={vi.fn(async () => true)}
            onUpdate={vi.fn(async () => true)}
            onClose={vi.fn()}
          />
        </ThemeProvider>,
      )
    })

    const nextSelect = container.querySelector('select') as HTMLSelectElement
    expect(nextSelect.value).toBe('newAPI')
    expect(nextSelect.disabled).toBe(true)
    const nextInputs = Array.from(container.querySelectorAll('input'))
    expect(nextInputs.some((input) => input.value === 'New API 节点')).toBe(true)
    expect(nextInputs.some((input) => input.value === '30')).toBe(true)
    expect(nextInputs.some((input) => input.value === 'https://newapi.example.com')).toBe(true)
    expect(nextInputs.some((input) => input.value === '42')).toBe(true)

    // Switch back to create mode: form resets blank and provider unlocks.
    act(() => {
      root.render(
        <ThemeProvider>
          <CredentialForm
            open
            mode="create"
            credential={null}
            saving={false}
            serverError={null}
            onCreate={vi.fn(async () => true)}
            onUpdate={vi.fn(async () => true)}
            onClose={vi.fn()}
          />
        </ThemeProvider>,
      )
    })

    const createSelect = container.querySelector('select') as HTMLSelectElement
    expect(createSelect.disabled).toBe(false)
    const createInputs = Array.from(container.querySelectorAll('input'))
    expect(createInputs.some((input) => input.value === 'New API 节点')).toBe(false)
    expect(createInputs.some((input) => input.value === 'https://newapi.example.com')).toBe(false)
  })
})

describe('CredentialForm MiniMax billing mode guidance', () => {
  it('switches the key label and hint between M Plan and 按量余额', () => {
    renderForm({ mode: 'create', credential: null })

    const providerSelect = container.querySelector('select') as HTMLSelectElement
    act(() => {
      providerSelect.value = 'minimax'
      providerSelect.dispatchEvent(new Event('change', { bubbles: true }))
    })

    // M Plan is the default mode: the key is a subscription key.
    expect(container.textContent).toContain('计费方式')
    expect(container.textContent).toContain('订阅 Key')
    expect(container.textContent).toContain('M Plan / Token Plan 订阅密钥')
    let secretInput = container.querySelector('input[type="password"]') as HTMLInputElement
    expect(secretInput.placeholder).toBe('粘贴 M Plan 订阅 Key')

    const modeSelect = container.querySelectorAll('select')[1] as HTMLSelectElement
    expect(modeSelect.value).toBe('plan')
    act(() => {
      modeSelect.value = 'api'
      modeSelect.dispatchEvent(new Event('change', { bubbles: true }))
    })

    expect(container.textContent).toContain('Admin Key')
    expect(container.textContent).toContain('Admin API 为 Beta')
    expect(container.textContent).toContain('Admin Key 与订阅/推理 Key 不通用')
    secretInput = container.querySelector('input[type="password"]') as HTMLInputElement
    expect(secretInput.placeholder).toBe('粘贴 Admin Key')
  })
})

describe('CredentialForm OpenDesign guidance', () => {
  it('shows Control Key copy, help link and optional Workspace ID field', () => {
    renderForm({ mode: 'create', credential: null })

    const providerSelect = container.querySelector('select') as HTMLSelectElement
    act(() => {
      providerSelect.value = 'opendesign'
      providerSelect.dispatchEvent(new Event('change', { bubbles: true }))
    })

    expect(container.textContent).toContain('Control Key')
    expect(container.textContent).toContain('open-design.ai/cloud/api-keys')
    expect(container.textContent).toContain('桌面客户端')
    expect(container.textContent).toContain('同一账号')
    expect(container.textContent).toContain('~/.amr/config.json')
    expect(container.textContent).toContain('C:\\Users\\<用户名>\\.amr\\config.json')
    expect(container.textContent).toContain('config.json')
    expect(container.textContent).toContain('C:\\Users')
    expect(container.textContent).toContain('文本编辑器')
    expect(container.textContent).toContain('Workspace ID（可选）')
    expect(container.textContent).toContain('留空时自动解析当前工作区')
    const secretInput = container.querySelector('input[type="password"]') as HTMLInputElement
    expect(secretInput.placeholder).toBe('粘贴 vela_ctrl_ 开头的 Control Key')
    const workspaceInput = container.querySelector('input[placeholder="留空自动识别"]')
    expect(workspaceInput).not.toBeNull()
  })
})


describe('CredentialForm Grsai guidance', () => {
  it('shows the API Key hint and optional credit warning threshold field', () => {
    renderForm({ mode: 'create', credential: null })

    const providerSelect = container.querySelector('select') as HTMLSelectElement
    act(() => {
      providerSelect.value = 'grsai'
      providerSelect.dispatchEvent(new Event('change', { bubbles: true }))
    })

    expect(container.textContent).toContain('API Key')
    expect(container.textContent).toContain('grsai.com/api-keys')
    expect(container.textContent).toContain('Grsai 控制台')
    expect(container.textContent).toContain('余额预警阈值（积分，可选）')
    expect(container.textContent).toContain('剩余积分低于该值时标记为预警')
    const secretInput = container.querySelector('input[type="password"]') as HTMLInputElement
    expect(secretInput.placeholder).toBe('粘贴 Grsai API Key')
    expect(container.querySelector('input[placeholder="例如：500"]')).not.toBeNull()
  })

  it('prefills the saved balanceWarningThreshold when editing a Grsai credential', () => {
    renderForm({
      mode: 'edit',
      credential: credential({
        providerId: 'grsai',
        credentialKind: 'apiKey',
        maskedSecret: 'sk-****8d3e',
        metadata: { balanceWarningThreshold: '500' },
        refreshIntervalSec: 900,
      }),
    })

    const thresholdInput = container.querySelector(
      'input[placeholder="例如：500"]',
    ) as HTMLInputElement
    expect(thresholdInput.value).toBe('500')
    expect(container.textContent).toContain('余额预警阈值（积分，可选）')
    expect(container.textContent).toContain('grsai.com/api-keys')
  })
})
