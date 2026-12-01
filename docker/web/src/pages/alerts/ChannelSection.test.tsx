// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { AlertChannel } from '../../api/types'
import { ThemeProvider } from '../../theme/ThemeProvider'
import { ChannelSection } from './ChannelSection'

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

function setInputValue(input: HTMLInputElement, value: string) {
  const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')?.set
  setter?.call(input, value)
  input.dispatchEvent(new Event('input', { bubbles: true }))
}

describe('ChannelSection edit secret exemption', () => {
  it('shows saved badges & placeholders and submits edits without re-entering masked secrets', async () => {
    const channel: AlertChannel = {
      id: 'ch-feishu',
      type: 'feishu',
      name: '飞书 · 运维群',
      enabled: true,
      target: 'https://open.feishu.cn/…',
      config: { webhookUrl: 'https://open.feishu.cn/…', secret: '••••••' },
      createdAt: 0,
      updatedAt: 0,
    }
    const onUpdate = vi.fn(async () => true)

    act(() => {
      root.render(
        <ThemeProvider>
          <ChannelSection
            channels={[channel]}
            busy={false}
            error={null}
            testResults={{}}
            onCreate={vi.fn(async () => true)}
            onUpdate={onUpdate}
            onDelete={vi.fn()}
            onTest={vi.fn()}
            onToggle={vi.fn()}
          />
        </ThemeProvider>,
      )
    })

    const editBtn = Array.from(container.querySelectorAll('button')).find(
      (btn) => btn.textContent?.trim() === '编辑',
    )
    expect(editBtn).toBeDefined()

    act(() => {
      editBtn?.click()
    })

    expect(container.textContent).toContain('已保存')
    const inputs = Array.from(container.querySelectorAll('input'))
    const webhookInput = inputs.find((el) => el.getAttribute('placeholder') === '留空保持不变')
    expect(webhookInput).toBeDefined()
    expect(webhookInput?.value).toBe('')

    const nameInput = inputs.find((el) => el.getAttribute('placeholder') === '运维群')
    expect(nameInput).toBeDefined()

    act(() => {
      if (nameInput) setInputValue(nameInput, '飞书 · 核心告警群')
    })

    const saveBtn = Array.from(container.querySelectorAll('button')).find(
      (btn) => btn.textContent?.trim() === '保存',
    )
    expect(saveBtn).toBeDefined()

    await act(async () => {
      saveBtn?.click()
    })

    expect(onUpdate).toHaveBeenCalledTimes(1)
    expect(onUpdate).toHaveBeenCalledWith(
      'ch-feishu',
      expect.objectContaining({
        type: 'feishu',
        name: '飞书 · 核心告警群',
        enabled: true,
      }),
    )
  })
})
