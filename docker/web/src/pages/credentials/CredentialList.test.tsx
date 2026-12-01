// @vitest-environment jsdom
import { act, type ReactElement } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Credential } from '../../api/types'
import { ThemeProvider } from '../../theme/ThemeProvider'
import { CredentialList, type CredentialTestView } from './CredentialList'

function credential(id: string, patch: Partial<Credential> = {}): Credential {
  return {
    id,
    name: `凭证 ${id}`,
    providerId: 'glm',
    credentialKind: 'apiKey',
    keySuffix: '9f2a',
    maskedSecret: 'sk-****9f2a',
    metadata: {},
    sortOrder: 0,
    enabled: true,
    autoPaused: false,
    pauseReason: '',
    refreshIntervalSec: 300,
    createdAt: 0,
    updatedAt: 0,
    ...patch,
  }
}

function props(overrides: Partial<Parameters<typeof CredentialList>[0]> = {}) {
  return {
    credentials: [credential('a'), credential('b', { sortOrder: 1 })],
    loading: false,
    busy: false,
    testResults: {} as Record<string, CredentialTestView>,
    fetchedAtById: {},
    onCreate: vi.fn(),
    onEdit: vi.fn(),
    onDelete: vi.fn(),
    onToggle: vi.fn(),
    onTest: vi.fn(),
    onMove: vi.fn(),
    ...overrides,
  }
}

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

function render(element: ReactElement) {
  act(() => {
    root.render(<ThemeProvider>{element}</ThemeProvider>)
  })
  return container
}

function button(label: string): HTMLButtonElement {
  const found = Array.from(container.querySelectorAll('button')).find(
    (item) => item.textContent?.trim() === label,
  )
  if (!found) throw new Error(`button ${label} not found`)
  return found as HTMLButtonElement
}

describe('credential list', () => {
  it('renders provider, masked secret, interval and every row action', () => {
    render(<CredentialList {...props()} />)
    expect(container.textContent).toContain('凭证 a')
    expect(container.textContent).toContain('sk-****9f2a')
    expect(container.textContent).toContain('5m')
    expect(container.textContent).toContain('测连')
    expect(container.textContent).toContain('编辑')
    expect(container.textContent).toContain('删除')
    expect(container.querySelector('[role="switch"]')?.getAttribute('aria-checked')).toBe('true')
    expect(container.innerHTML).not.toMatch(/text-\[(?:9|10|11)px\]/)
  })

  it('requires a second click before deleting', () => {
    const onDelete = vi.fn()
    render(<CredentialList {...props({ onDelete })} />)

    act(() => button('删除').click())
    expect(onDelete).not.toHaveBeenCalled()
    expect(container.textContent).toContain('确认删除')

    act(() => button('确认删除').click())
    expect(onDelete).toHaveBeenCalledWith('a')
  })

  it('cancels the inline delete confirmation', () => {
    const onDelete = vi.fn()
    render(<CredentialList {...props({ onDelete })} />)

    act(() => button('删除').click())
    act(() => button('取消').click())
    expect(onDelete).not.toHaveBeenCalled()
    expect(container.textContent).not.toContain('确认删除')
    expect(container.textContent).toContain('删除')
  })

  it('shows test progress, success latency and failure reason inline', () => {
    const onTest = vi.fn()
    render(
      <CredentialList
        {...props({ onTest, testResults: { a: { state: 'testing' } } })}
      />,
    )
    expect(container.textContent).toContain('测试中…')
    expect(button('测连').disabled).toBe(true)

    act(() => {
      root.render(
        <ThemeProvider>
          <CredentialList
            {...props({
              onTest,
              testResults: { a: { state: 'done', status: 'ok', latencyMs: 320 } },
            })}
          />
        </ThemeProvider>,
      )
    })
    expect(container.textContent).toContain('连接正常 · 320ms')

    act(() => {
      root.render(
        <ThemeProvider>
          <CredentialList
            {...props({
              onTest,
              testResults: {
                a: {
                  state: 'done',
                  status: 'unauthorized',
                  message: '凭据已失效',
                  latencyMs: 90,
                },
              },
            })}
          />
        </ThemeProvider>,
      )
    })
    expect(container.textContent).toContain('认证失败 · 凭据已失效')

    act(() => button('测连').click())
    expect(onTest).toHaveBeenCalledWith('a')
  })

  it('toggles enablement and moves rows in both directions', () => {
    const onToggle = vi.fn()
    const onMove = vi.fn()
    render(<CredentialList {...props({ onToggle, onMove })} />)

    act(() => {
      ;(container.querySelector('[role="switch"]') as HTMLButtonElement).click()
    })
    expect(onToggle).toHaveBeenCalledWith(expect.objectContaining({ id: 'a' }))

    act(() => {
      ;(container.querySelector('[aria-label="下移 凭证 a"]') as HTMLButtonElement).click()
    })
    expect(onMove).toHaveBeenCalledWith('a', 'down')

    expect(
      (container.querySelector('[aria-label="上移 凭证 a"]') as HTMLButtonElement).disabled,
    ).toBe(true)
    expect(
      (container.querySelector('[aria-label="下移 凭证 b"]') as HTMLButtonElement).disabled,
    ).toBe(true)
  })

  it('shows autoPaused reasons without hiding the row name', () => {
    render(
      <CredentialList
        {...props({
          credentials: [
            credential('a', {
              enabled: false,
              autoPaused: true,
              pauseReason: 'credential test returned unauthorized',
            }),
          ],
        })}
      />,
    )
    expect(container.textContent).toContain('已自动暂停 · credential test returned unauthorized')
    expect(container.querySelector('[role="switch"]')?.getAttribute('aria-checked')).toBe('false')
  })

  it('renders the empty state as one line plus the add button', () => {
    const onCreate = vi.fn()
    render(<CredentialList {...props({ credentials: [], onCreate })} />)
    const text = (container.textContent ?? '').replace(/\s+/g, ' ').trim()
    expect(text).toBe('暂无凭证+ 新增')
    act(() => button('+ 新增').click())
    expect(onCreate).toHaveBeenCalledTimes(1)
  })
})
