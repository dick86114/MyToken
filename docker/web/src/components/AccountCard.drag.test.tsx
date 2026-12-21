// @vitest-environment jsdom
import { act } from 'react'
import { createRoot, type Root } from 'react-dom/client'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { AccountSummary } from '../api/types'
import { THEMES } from '../theme/palettes'
import { ThemeProvider } from '../theme/ThemeProvider'
import { AccountCard, type AccountCardDragProps } from './AccountCard'

const palette = THEMES.default.light

const account: AccountSummary = {
  id: 'cred-drag',
  name: 'GLM 主号',
  providerId: 'glm',
  kind: 'progress',
  healthStatus: 'normal',
  enabled: true,
  metrics: [{ id: 'fiveHour', label: '5 小时', semantic: 'usedQuota', percent: 35 }],
}

let container: HTMLDivElement
let root: Root

beforeEach(() => {
  ;(globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true
  vi.useFakeTimers()
  vi.setSystemTime(new Date(2026, 11, 2, 10, 30, 0))
  container = document.createElement('div')
  document.body.appendChild(container)
  root = createRoot(container)
})

afterEach(() => {
  act(() => root.unmount())
  container.remove()
  vi.useRealTimers()
  vi.restoreAllMocks()
})

function renderCard(
  drag: AccountCardDragProps | undefined,
  onSelect = vi.fn(),
  interactive = true,
): HTMLButtonElement | HTMLDivElement {
  act(() => {
    root.render(
      <ThemeProvider>
        <AccountCard
          account={account}
          palette={palette}
          mode="light"
          density="full"
          interactive={interactive}
          drag={drag}
          onSelect={onSelect}
        />
      </ThemeProvider>,
    )
  })
  const node = container.querySelector('[data-account-id="cred-drag"]') as
    | HTMLButtonElement
    | HTMLDivElement
  expect(node).not.toBeNull()
  return node
}

describe('AccountCard drag and click conflict handling (#165)', () => {
  it('binds draggable only when drag is enabled and the card is interactive', () => {
    const draggableNode = renderCard({ draggable: true })
    expect(draggableNode.getAttribute('draggable')).toBe('true')
    expect(draggableNode.tagName).toBe('BUTTON')
    expect(draggableNode.className).toContain('is-draggable')

    const noDragNode = renderCard(undefined)
    expect(noDragNode.hasAttribute('draggable')).toBe(false)

    const readOnlyNode = renderCard({ draggable: true }, vi.fn(), false)
    expect(readOnlyNode.tagName).toBe('DIV')
    expect(readOnlyNode.hasAttribute('draggable')).toBe(false)
    expect(readOnlyNode.className).not.toContain('is-draggable')
  })

  it('keeps normal clicks and keyboard clicks working', () => {
    const onSelect = vi.fn()
    const node = renderCard({ draggable: true }, onSelect)

    act(() => {
      node.dispatchEvent(new MouseEvent('click', { bubbles: true, detail: 0 }))
    })
    expect(onSelect).toHaveBeenCalledTimes(1)

    act(() => {
      node.dispatchEvent(
        new MouseEvent('pointerdown', { bubbles: true, button: 0, clientX: 20, clientY: 20 }),
      )
      node.dispatchEvent(
        new MouseEvent('click', { bubbles: true, detail: 1, clientX: 22, clientY: 21 }),
      )
    })
    expect(onSelect).toHaveBeenCalledTimes(2)
  })

  it('suppresses state-change clicks after a drag and on large pointer movement', () => {
    const onSelect = vi.fn()
    const onDragStart = vi.fn()
    const onDragEnd = vi.fn()
    const node = renderCard({ draggable: true, onDragStart, onDragEnd }, onSelect)

    act(() => {
      node.dispatchEvent(new Event('dragstart', { bubbles: true, cancelable: true }))
    })
    expect(onDragStart).toHaveBeenCalledTimes(1)
    act(() => {
      node.dispatchEvent(new MouseEvent('click', { bubbles: true, detail: 1 }))
    })
    expect(onSelect).not.toHaveBeenCalled()

    act(() => {
      node.dispatchEvent(new Event('dragend', { bubbles: true }))
    })
    expect(onDragEnd).toHaveBeenCalledTimes(1)
    // A click fired right after drop is swallowed.
    act(() => {
      node.dispatchEvent(new MouseEvent('click', { bubbles: true, detail: 1 }))
    })
    expect(onSelect).not.toHaveBeenCalled()

    act(() => {
      vi.advanceTimersByTime(400)
    })
    act(() => {
      node.dispatchEvent(new MouseEvent('click', { bubbles: true, detail: 1 }))
    })
    expect(onSelect).toHaveBeenCalledTimes(1)

    // A pointer that moved beyond the drag threshold is not treated as a click.
    act(() => {
      node.dispatchEvent(
        new MouseEvent('pointerdown', { bubbles: true, button: 0, clientX: 10, clientY: 10 }),
      )
      node.dispatchEvent(
        new MouseEvent('click', { bubbles: true, detail: 1, clientX: 40, clientY: 10 }),
      )
    })
    expect(onSelect).toHaveBeenCalledTimes(1)
  })
})
