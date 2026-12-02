// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ApiToken } from '../../api/types'
import { ThemeProvider } from '../../theme/ThemeProvider'
import { TokenSection } from './TokenSection'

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

const now = 1_796_070_000

const tokens: ApiToken[] = [
  {
    id: 'tok-active',
    name: 'Grafana',
    prefix: 'mt_9f2a4c81',
    scopes: ['read', 'metrics'],
    allowedCredentialIds: [],
    lastUsedAt: now - 60,
    expiresAt: now + 86_400,
    revoked: false,
    createdAt: now - 3600,
  },
  {
    id: 'tok-revoked',
    name: '旧脚本',
    prefix: 'mt_3c9d8e10',
    scopes: ['read'],
    allowedCredentialIds: [],
    lastUsedAt: null,
    expiresAt: now - 10,
    revoked: true,
    createdAt: now - 7200,
  },
]

describe('TokenSection revoked folding and account disambiguation', () => {
  it('folds revoked tokens by default and reveals them on toggle', () => {
    act(() => {
      root.render(
        <ThemeProvider>
          <TokenSection
            tokens={tokens}
            accounts={[
              { id: 'c1', name: '生产主号', providerId: 'deepseek' },
              { id: 'c2', name: '生产主号', providerId: 'newAPI' },
            ]}
            created={null}
            busy={false}
            error={null}
            resetKey={0}
            onCreate={vi.fn(async () => false)}
            onRevoke={vi.fn()}
            onDismissCreated={vi.fn()}
            now={now}
          />
        </ThemeProvider>,
      )
    })

    expect(container.textContent).toContain('Grafana')
    expect(container.textContent).not.toContain('旧脚本')

    const restrictLabel = Array.from(container.querySelectorAll('label')).find((el) =>
      el.textContent?.includes('限制账户'),
    )
    const restrictCheckbox = restrictLabel?.querySelector('input[type="checkbox"]') as HTMLInputElement | null
    expect(restrictCheckbox).not.toBeNull()
    act(() => {
      restrictCheckbox?.click()
    })
    expect(container.textContent).toContain('生产主号 · DeepSeek')
    expect(container.textContent).toContain('生产主号 · New API')

    const toggle = Array.from(container.querySelectorAll('button')).find((btn) =>
      btn.textContent?.includes('已撤销 Token'),
    )
    expect(toggle).toBeDefined()
    expect(toggle?.getAttribute('aria-expanded')).toBe('false')

    act(() => {
      toggle?.click()
    })

    expect(toggle?.getAttribute('aria-expanded')).toBe('true')
    expect(container.textContent).toContain('旧脚本')
    expect(container.textContent).toContain('mt_3c9d8e10…')
  })

  it('supports two-step permanent delete on revoked tokens and bulk clear without touching active tokens', () => {
    const onDeleteRevoked = vi.fn()
    const onClearRevoked = vi.fn()
    act(() => {
      root.render(
        <ThemeProvider>
          <TokenSection
            tokens={tokens}
            accounts={[]}
            created={null}
            busy={false}
            error={null}
            resetKey={0}
            onCreate={vi.fn(async () => false)}
            onRevoke={vi.fn()}
            onDeleteRevoked={onDeleteRevoked}
            onClearRevoked={onClearRevoked}
            onDismissCreated={vi.fn()}
            now={now}
          />
        </ThemeProvider>,
      )
    })

    const toggle = Array.from(container.querySelectorAll('button')).find((btn) =>
      btn.textContent?.includes('已撤销 Token'),
    )
    act(() => {
      toggle?.click()
    })

    // Active token keeps only "撤销" (no permanent delete button).
    expect(container.querySelector('button[aria-label="删除已撤销 Token Grafana"]')).toBeNull()

    const deleteBtn = container.querySelector(
      'button[aria-label="删除已撤销 Token 旧脚本"]',
    ) as HTMLButtonElement | null
    expect(deleteBtn).not.toBeNull()

    act(() => {
      deleteBtn?.click()
    })
    expect(onDeleteRevoked).not.toHaveBeenCalled()

    const confirmDelete = Array.from(container.querySelectorAll('button')).find(
      (btn) => btn.textContent?.trim() === '确认删除',
    )
    expect(confirmDelete).toBeDefined()
    act(() => {
      confirmDelete?.click()
    })
    expect(onDeleteRevoked).toHaveBeenCalledWith('tok-revoked')

    const clearBtn = Array.from(container.querySelectorAll('button')).find((btn) =>
      btn.textContent?.includes('清空已撤销'),
    )
    expect(clearBtn).toBeDefined()
    act(() => {
      clearBtn?.click()
    })
    expect(onClearRevoked).not.toHaveBeenCalled()

    const confirmClear = Array.from(container.querySelectorAll('button')).find(
      (btn) => btn.textContent?.trim() === '确认清空',
    )
    expect(confirmClear).toBeDefined()
    act(() => {
      confirmClear?.click()
    })
    expect(onClearRevoked).toHaveBeenCalledTimes(1)
  })
})
