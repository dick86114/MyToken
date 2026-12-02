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
    onReorder: vi.fn(),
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
    (item) => item.textContent?.trim() === label || item.getAttribute('aria-label') === label,
  )
  if (!found) throw new Error(`button ${label} not found`)
  return found as HTMLButtonElement
}

function pointerEvent(
  type: string,
  init: { pointerId: number; pointerType: string; clientY: number; button?: number },
): Event {
  const evt = new MouseEvent(type, {
    bubbles: true,
    cancelable: true,
    clientY: init.clientY,
    button: init.button ?? 0,
  })
  Object.defineProperty(evt, 'pointerId', { value: init.pointerId })
  Object.defineProperty(evt, 'pointerType', { value: init.pointerType })
  return evt
}

describe('credential list', () => {
  it('renders provider, masked secret, interval and vector icon actions without up/down arrows', () => {
    render(<CredentialList {...props()} />)
    expect(container.textContent).toContain('凭证 a')
    expect(container.textContent).toContain('sk-****9f2a')
    expect(container.textContent).toContain('5m')

    // Arrow buttons must be completely removed.
    expect(container.querySelector('[aria-label^="上移"]')).toBeNull()
    expect(container.querySelector('[aria-label^="下移"]')).toBeNull()

    // Grip drag handle remains intact.
    expect(container.querySelector('button[aria-label="拖动排序 凭证 a"]')).not.toBeNull()

    // Icon actions have 32x32 (h-8 w-8) hit area, title, aria-label and 16px SVG icon.
    for (const [action, label, icon] of [
      ['test', '测试连接', 'link'],
      ['edit', '编辑凭证', 'edit'],
      ['delete', '删除凭证', 'trash'],
    ] as const) {
      const btn = container.querySelector(`button[data-action="${action}"]`) as HTMLButtonElement | null
      expect(btn).not.toBeNull()
      expect(btn?.getAttribute('aria-label')).toBe(label)
      expect(btn?.getAttribute('title')).toBe(label)
      expect(btn?.getAttribute('data-icon')).toBe(icon)
      expect(btn?.className).toContain('h-8')
      expect(btn?.className).toContain('w-8')
      const svg = btn?.querySelector('svg')
      expect(svg?.getAttribute('width')).toBe('16')
      expect(svg?.getAttribute('height')).toBe('16')
    }
    // The test action is a connection glyph, never a check or lightning mark.
    const testIcon = container.querySelector('button[data-action="test"] svg')
    expect(testIcon?.innerHTML).toContain('M8.3 11.7')
    expect(container.querySelector('[role="switch"]')?.getAttribute('aria-checked')).toBe('true')
    expect(container.innerHTML).not.toMatch(/text-\[(?:9|10|11)px\]/)
  })

  it('requires a second click before deleting', () => {
    const onDelete = vi.fn()
    render(<CredentialList {...props({ onDelete })} />)

    act(() => button('删除凭证').click())
    expect(onDelete).not.toHaveBeenCalled()
    expect(container.textContent).toContain('确认删除')

    act(() => button('确认删除').click())
    expect(onDelete).toHaveBeenCalledWith('a')
  })

  it('cancels the inline delete confirmation', () => {
    const onDelete = vi.fn()
    render(<CredentialList {...props({ onDelete })} />)

    act(() => button('删除凭证').click())
    act(() => button('取消').click())
    expect(onDelete).not.toHaveBeenCalled()
    expect(container.textContent).not.toContain('确认删除')
    expect(container.querySelector('button[aria-label="删除凭证"]')).not.toBeNull()
  })

  it('shows test spinner, success latency and failure reason inline', () => {
    const onTest = vi.fn()
    render(
      <CredentialList
        {...props({ onTest, testResults: { a: { state: 'testing' } } })}
      />,
    )
    expect(container.textContent).toContain('测试中…')
    const testingBtn = button('测试连接')
    expect(testingBtn.disabled).toBe(true)
    expect(testingBtn.getAttribute('aria-busy')).toBe('true')
    expect(testingBtn.querySelector('svg')?.getAttribute('class')).toContain('animate-spin')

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

    act(() => button('测试连接').click())
    expect(onTest).toHaveBeenCalledWith('a')
  })

  it('toggles enablement and supports keyboard ArrowUp/ArrowDown reorder on grip handle', () => {
    const onToggle = vi.fn()
    const onReorder = vi.fn()
    render(<CredentialList {...props({ onToggle, onReorder })} />)

    act(() => {
      ;(container.querySelector('[role="switch"]') as HTMLButtonElement).click()
    })
    expect(onToggle).toHaveBeenCalledWith(expect.objectContaining({ id: 'a' }))

    const handleA = container.querySelector(
      'button[aria-label="拖动排序 凭证 a"]',
    ) as HTMLButtonElement
    act(() => {
      handleA.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }))
    })
    expect(onReorder).toHaveBeenCalledWith(['b', 'a'])

    const handleB = container.querySelector(
      'button[aria-label="拖动排序 凭证 b"]',
    ) as HTMLButtonElement
    act(() => {
      handleB.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowUp', bubbles: true }))
    })
    expect(onReorder).toHaveBeenCalledWith(['b', 'a'])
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

  it('supports pointer drag reorder with 6px threshold and never fires on micro-movements', () => {
    const onReorder = vi.fn()
    render(
      <CredentialList
        {...props({
          credentials: [
            credential('a', { sortOrder: 0 }),
            credential('b', { sortOrder: 1 }),
            credential('c', { sortOrder: 2 }),
          ],
          onReorder,
        })}
      />,
    )

    const items = Array.from(container.querySelectorAll('li'))
    expect(items).toHaveLength(3)
    items.forEach((item, idx) => {
      vi.spyOn(item, 'getBoundingClientRect').mockReturnValue({
        top: idx * 90,
        bottom: idx * 90 + 80,
        height: 80,
        left: 0,
        right: 600,
        width: 600,
        x: 0,
        y: idx * 90,
        toJSON: () => ({}),
      })
    })

    const handleA = container.querySelector(
      'button[aria-label="拖动排序 凭证 a"]',
    ) as HTMLButtonElement
    expect(handleA).not.toBeNull()

    // 1. Sub-threshold movement (4px) must NOT trigger drag or reorder
    act(() => {
      handleA.dispatchEvent(
        pointerEvent('pointerdown', { pointerId: 1, pointerType: 'mouse', clientY: 40 }),
      )
      window.dispatchEvent(
        pointerEvent('pointermove', { pointerId: 1, pointerType: 'mouse', clientY: 44 }),
      )
      window.dispatchEvent(
        pointerEvent('pointerup', { pointerId: 1, pointerType: 'mouse', clientY: 44 }),
      )
    })
    expect(onReorder).not.toHaveBeenCalled()

    // 2. Full drag from row 0 across row 1 & row 2 midpoint -> ['b', 'c', 'a']
    act(() => {
      handleA.dispatchEvent(
        pointerEvent('pointerdown', { pointerId: 2, pointerType: 'mouse', clientY: 40 }),
      )
      window.dispatchEvent(
        pointerEvent('pointermove', { pointerId: 2, pointerType: 'mouse', clientY: 240 }),
      )
    })
    expect(items[0].getAttribute('data-dragging')).toBe('true')

    act(() => {
      window.dispatchEvent(
        pointerEvent('pointerup', { pointerId: 2, pointerType: 'mouse', clientY: 240 }),
      )
    })
    expect(onReorder).toHaveBeenCalledTimes(1)
    expect(onReorder).toHaveBeenCalledWith(['b', 'c', 'a'])
  })
})
