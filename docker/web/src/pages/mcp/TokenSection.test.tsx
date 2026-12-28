// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ApiToken } from '../../api/types'
import { ThemeProvider } from '../../theme/ThemeProvider'
import { TokenSection, TokenReveal } from './TokenSection'

let container: HTMLDivElement
let root: Root
let writeText: ReturnType<typeof vi.fn>
let originalClipboard: PropertyDescriptor | undefined

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  originalClipboard = Object.getOwnPropertyDescriptor(navigator, 'clipboard')
  writeText = vi.fn(async () => undefined)
  Object.defineProperty(navigator, 'clipboard', {
    value: { writeText },
    configurable: true,
  })
  window.localStorage.clear()
  window.sessionStorage.clear()
  window.history.replaceState(null, '', '/')
  container = document.createElement('div')
  document.body.appendChild(container)
  root = createRoot(container)
})

afterEach(() => {
  act(() => root.unmount())
  container.remove()
  if (originalClipboard) {
    Object.defineProperty(navigator, 'clipboard', originalClipboard)
  } else {
    Reflect.deleteProperty(navigator, 'clipboard')
  }
  window.localStorage.clear()
  window.sessionStorage.clear()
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

function storageContains(secret: string): boolean {
  for (const storage of [window.localStorage, window.sessionStorage]) {
    for (let index = 0; index < storage.length; index += 1) {
      const key = storage.key(index)
      if (!key) continue
      if (key.includes(secret) || (storage.getItem(key) ?? '').includes(secret)) return true
    }
  }
  return false
}

function expectNotPersistedOrLeaked(plaintext: string) {
  for (const secret of [plaintext, encodeURIComponent(plaintext), 'token=']) {
    expect(storageContains(secret), `storage contains ${secret}`).toBe(false)
    expect(window.location.href, `location.href contains ${secret}`).not.toContain(secret)
    expect(window.location.search, `location.search contains ${secret}`).not.toContain(secret)
    expect(document.title, `document.title contains ${secret}`).not.toContain(secret)
  }
}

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
            endpoint="https://mytoken.example.com/mcp"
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
            endpoint="https://mytoken.example.com/mcp"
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


describe('TokenReveal copy-URL action', () => {
  const securityPhrases = [
    '安全提示',
    'URL 内含长期凭证',
    '代理/访问日志',
    '浏览器历史',
    '仅含 mcp scope 的专用 Token',
    '勿在公开场合分享',
    'MYTOKEN_MCP_QUERY_TOKEN（默认关闭）',
    'MCP 客户端配置文件',
    '系统剪贴板/Universal Clipboard',
    '用完请撤销 Token',
  ]

  function findCopyUrlButton(): HTMLButtonElement | undefined {
    return Array.from(container.querySelectorAll('button')).find((candidate) =>
      candidate.textContent?.includes('复制带 Token 的 URL'),
    ) as HTMLButtonElement | undefined
  }

  function statusRegion(): HTMLElement | null {
    return container.querySelector('[role="status"]')
  }

  it('renders the complete security hint and an accessible copy-URL button', () => {
    act(() => {
      root.render(
        <ThemeProvider>
          <TokenReveal plaintext="mt_abc" endpoint="https://mytoken.example.com/mcp" />
        </ThemeProvider>,
      )
    })
    for (const phrase of securityPhrases) {
      expect(container.textContent).toContain(phrase)
    }
    const button = findCopyUrlButton()
    expect(button).toBeDefined()
    expect(button?.getAttribute('aria-label')).toBeNull()
    expect(statusRegion()).not.toBeNull()
    expect(statusRegion()?.getAttribute('aria-live')).toBe('polite')
  })

  it('copies the token URL with the correct base without persisting the plaintext', async () => {
    const plaintext = 'mt_AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-'
    const endpoint = 'https://token.example.com:8443/base/mcp'
    const initialLocation = window.location.href
    act(() => {
      root.render(
        <ThemeProvider>
          <TokenReveal plaintext={plaintext} endpoint={endpoint} />
        </ThemeProvider>,
      )
    })

    const button = findCopyUrlButton()
    expect(button).toBeDefined()
    await act(async () => {
      button?.click()
      await Promise.resolve()
    })

    expect(writeText).toHaveBeenCalledWith(
      `${endpoint}?token=${encodeURIComponent(plaintext)}`,
    )
    expect(button?.textContent).toContain('已复制')
    expect(statusRegion()?.textContent).toContain('已复制')
    expectNotPersistedOrLeaked(plaintext)
    expect(window.location.href).toBe(initialLocation)
  })

  it('percent-encodes reserved characters in the copied token URL', async () => {
    const plaintext = 'mt_reserved+/=chars'
    const endpoint = 'https://mytoken.example.com/mcp'
    const initialLocation = window.location.href
    act(() => {
      root.render(
        <ThemeProvider>
          <TokenReveal plaintext={plaintext} endpoint={endpoint} />
        </ThemeProvider>,
      )
    })

    const button = findCopyUrlButton()
    expect(button).toBeDefined()
    await act(async () => {
      button?.click()
      await Promise.resolve()
    })

    const expected = `${endpoint}?token=mt_reserved%2B%2F%3Dchars`
    expect(expected).toBe(`${endpoint}?token=${encodeURIComponent(plaintext)}`)
    expect(writeText).toHaveBeenCalledWith(expected)
    expect(container.textContent).not.toContain(encodeURIComponent(plaintext))
    expectNotPersistedOrLeaked(plaintext)
    expect(window.location.href).toBe(initialLocation)
  })

  it('reports a copy failure without displaying or leaking the token URL', async () => {
    writeText.mockRejectedValueOnce(new Error('clipboard denied'))
    const plaintext = 'mt_failureSecret123'
    const endpoint = 'https://mytoken.example.com/mcp'
    const initialLocation = window.location.href
    act(() => {
      root.render(
        <ThemeProvider>
          <TokenReveal plaintext={plaintext} endpoint={endpoint} />
        </ThemeProvider>,
      )
    })

    const button = findCopyUrlButton()
    expect(button).toBeDefined()
    await act(async () => {
      button?.click()
      await Promise.resolve()
    })

    expect(button?.textContent).toContain('复制失败')
    expect(statusRegion()?.textContent).toContain('复制失败')
    expect(container.textContent).not.toContain('?token=')
    expect(container.textContent).not.toContain(`${endpoint}?token=`)
    expectNotPersistedOrLeaked(plaintext)
    expect(window.location.href).toBe(initialLocation)
  })

  it('disables the copy-URL action when the token is empty', () => {
    act(() => {
      root.render(
        <ThemeProvider>
          <TokenReveal plaintext="   " endpoint="https://mytoken.example.com/mcp" />
        </ThemeProvider>,
      )
    })
    const button = findCopyUrlButton()
    expect(button).toBeDefined()
    expect(button?.disabled).toBe(true)
  })

  it('removes the plaintext and copy action after dismissal or remount', () => {
    const plaintext = 'mt_createdOnceSecret123'
    const createdToken: ApiToken = {
      ...tokens[0],
      id: 'tok-created',
      name: 'New MCP',
      prefix: plaintext.slice(0, 11),
      scopes: ['mcp'],
      revoked: false,
    }
    const renderSection = (created: { token: ApiToken; plaintext: string } | null) => {
      act(() => {
        root.render(
          <ThemeProvider>
            <TokenSection
              tokens={[createdToken, ...tokens]}
              accounts={[]}
              created={created}
              busy={false}
              error={null}
              resetKey={0}
              endpoint="https://mytoken.example.com/mcp"
              onCreate={vi.fn(async () => false)}
              onRevoke={vi.fn()}
              onDismissCreated={vi.fn()}
              now={now}
            />
          </ThemeProvider>,
        )
      })
    }

    renderSection({ token: createdToken, plaintext })
    expect(container.textContent).toContain(plaintext)
    expect(container.textContent).toContain('复制带 Token 的 URL')

    renderSection(null)
    expect(container.textContent).not.toContain(plaintext)
    expect(container.textContent).not.toContain('复制带 Token 的 URL')
    expect(container.textContent).toContain('mt_createdO…')
    expectNotPersistedOrLeaked(plaintext)

    // Simulate closing/reopening the page: a fresh mount only has list data.
    act(() => root.unmount())
    root = createRoot(container)
    container.innerHTML = ''
    renderSection(null)
    expect(container.textContent).not.toContain(plaintext)
    expect(container.textContent).not.toContain('复制带 Token 的 URL')
    expectNotPersistedOrLeaked(plaintext)
  })
})
