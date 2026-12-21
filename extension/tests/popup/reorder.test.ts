import { beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('../../src/domain/messages', () => ({
  sendBackgroundMessage: vi.fn(),
}))

import { sendBackgroundMessage } from '../../src/domain/messages'
import {
  commitReorderedDisplayOrder,
  isPopupDragReorderEnabled,
  reorderedFullDisplayOrder,
} from '../../src/popup/reorder'

const sendMock = vi.mocked(sendBackgroundMessage)

function visibleOf(order: string[], visibleIds: string[]): string[] {
  const visible = new Set(visibleIds)
  return order.filter((id) => visible.has(id))
}

function hiddenOf(order: string[], visibleIds: string[]): string[] {
  const visible = new Set(visibleIds)
  return order.filter((id) => !visible.has(id))
}

describe('extension popup drag reorder eligibility', () => {
  it('requires standalone mode, the all filter and at least two cards', () => {
    expect(isPopupDragReorderEnabled('standalone', 'all', 0)).toBe(false)
    expect(isPopupDragReorderEnabled('standalone', 'all', 1)).toBe(false)
    expect(isPopupDragReorderEnabled('standalone', 'all', 2)).toBe(true)
    expect(isPopupDragReorderEnabled('standalone', 'all', 8)).toBe(true)
    expect(isPopupDragReorderEnabled('docker', 'all', 2)).toBe(false)
    expect(isPopupDragReorderEnabled('docker', 'all', 8)).toBe(false)
    expect(isPopupDragReorderEnabled('unconfigured', 'all', 2)).toBe(false)
    expect(isPopupDragReorderEnabled('standalone', 'glm', 2)).toBe(false)
    expect(isPopupDragReorderEnabled('standalone', 'deepseek', 8)).toBe(false)
    expect(isPopupDragReorderEnabled('standalone', '', 2)).toBe(false)
  })
})

describe('reorderedFullDisplayOrder', () => {
  it('reorders the visible list at the start, middle and end', () => {
    const full = ['a', 'b', 'c', 'd']
    expect(reorderedFullDisplayOrder(full, full, 0, 3)).toEqual(['b', 'c', 'd', 'a'])
    expect(reorderedFullDisplayOrder(full, full, 3, 0)).toEqual(['d', 'a', 'b', 'c'])
    expect(reorderedFullDisplayOrder(full, full, 0, 2)).toEqual(['b', 'c', 'a', 'd'])
    expect(reorderedFullDisplayOrder(full, full, 2, 1)).toEqual(['a', 'c', 'b', 'd'])
    expect(reorderedFullDisplayOrder(full, full, 0, 1)).toEqual(['b', 'a', 'c', 'd'])
    expect(reorderedFullDisplayOrder(full, full, 2, 2)).toEqual(full)
  })

  it('keeps hidden credentials in place when moving down', () => {
    const full = ['a', 'h1', 'b', 'c', 'h2', 'd']
    const visible = ['a', 'b', 'c', 'd']

    const movedA = reorderedFullDisplayOrder(full, visible, 0, 2)
    expect(visibleOf(movedA, visible)).toEqual(['b', 'c', 'a', 'd'])
    expect(hiddenOf(movedA, visible)).toEqual(['h1', 'h2'])

    const movedB = reorderedFullDisplayOrder(full, visible, 1, 3)
    expect(visibleOf(movedB, visible)).toEqual(['a', 'c', 'd', 'b'])
    expect(hiddenOf(movedB, visible)).toEqual(['h1', 'h2'])
  })

  it('keeps hidden credentials in place when moving up', () => {
    const full = ['a', 'h1', 'b', 'c', 'h2', 'd']
    const visible = ['a', 'b', 'c', 'd']

    const movedD = reorderedFullDisplayOrder(full, visible, 3, 1)
    expect(visibleOf(movedD, visible)).toEqual(['a', 'd', 'b', 'c'])
    expect(hiddenOf(movedD, visible)).toEqual(['h1', 'h2'])

    const movedC = reorderedFullDisplayOrder(full, visible, 2, 1)
    expect(visibleOf(movedC, visible)).toEqual(['a', 'c', 'b', 'd'])
    expect(hiddenOf(movedC, visible)).toEqual(['h1', 'h2'])

    const movedB = reorderedFullDisplayOrder(full, visible, 1, 0)
    expect(visibleOf(movedB, visible)).toEqual(['b', 'a', 'c', 'd'])
    expect(hiddenOf(movedB, visible)).toEqual(['h1', 'h2'])
  })

  it('keeps leading and trailing hidden credentials in relative order', () => {
    const full = ['h0', 'a', 'b', 'h1', 'c']
    const visible = ['a', 'b', 'c']

    const movedA = reorderedFullDisplayOrder(full, visible, 0, 2)
    expect(visibleOf(movedA, visible)).toEqual(['b', 'c', 'a'])
    expect(hiddenOf(movedA, visible)).toEqual(['h0', 'h1'])

    const movedC = reorderedFullDisplayOrder(full, visible, 2, 0)
    expect(visibleOf(movedC, visible)).toEqual(['c', 'a', 'b'])
    expect(hiddenOf(movedC, visible)).toEqual(['h0', 'h1'])
  })

  it('preserves the full array when there are duplicates in the full order or visible list', () => {
    expect(reorderedFullDisplayOrder(['a', 'b', 'a', 'c'], ['a', 'b', 'c'], 0, 2)).toEqual([
      'b',
      'c',
      'a',
    ])
    expect(reorderedFullDisplayOrder(['a', 'b', 'c'], ['a', 'b', 'b', 'c'], 0, 2)).toEqual([
      'b',
      'c',
      'a',
    ])
    expect(reorderedFullDisplayOrder(['a', 'b', 'c', 'a'], ['a', 'b', 'c'], 1, 1)).toEqual([
      'a',
      'b',
      'c',
    ])
  })

  it('ignores unknown visible IDs and handles empty or degenerate lists', () => {
    expect(reorderedFullDisplayOrder([], [], 0, 0)).toEqual([])
    expect(reorderedFullDisplayOrder([], ['a', 'b'], 0, 1)).toEqual([])
    expect(reorderedFullDisplayOrder(['a', 'b', 'c'], [], 0, 1)).toEqual(['a', 'b', 'c'])
    expect(reorderedFullDisplayOrder(['a', 'b', 'c'], ['a'], 0, 0)).toEqual(['a', 'b', 'c'])
    expect(reorderedFullDisplayOrder(['a', 'b', 'c'], ['a', 'b', 'ghost'], 0, 2)).toEqual([
      'b',
      'a',
      'c',
    ])
    expect(reorderedFullDisplayOrder(['a', 'b', 'c'], ['a', 'b', 'ghost'], 2, 0)).toEqual([
      'a',
      'b',
      'c',
    ])
    expect(reorderedFullDisplayOrder(['a', 'b', 'c'], ['a', 'b'], 5, 0)).toEqual(['a', 'b', 'c'])
    expect(reorderedFullDisplayOrder(['a', 'b', 'c'], ['a', 'b'], -1, 0)).toEqual(['a', 'b', 'c'])
    expect(reorderedFullDisplayOrder(['a', 'b', 'c'], ['a', 'b'], 0.5, 1)).toEqual(['a', 'b', 'c'])
    expect(reorderedFullDisplayOrder(['a', 'b', 'c'], ['a', 'b'], 0, 1.2)).toEqual(['a', 'b', 'c'])
    expect(reorderedFullDisplayOrder(['a', 'b', 'c'], ['a', 'b'], 0, -5)).toEqual(['a', 'b', 'c'])
    expect(reorderedFullDisplayOrder(['a', 'b', 'c'], ['a', 'b'], 1, -5)).toEqual(['b', 'a', 'c'])
    expect(reorderedFullDisplayOrder(['a', 'b', 'c'], ['a', 'b'], 0, 99)).toEqual(['b', 'a', 'c'])
  })

  it('maps drop-on-target semantics consistently for upward and downward drops', () => {
    const full = ['a', 'b', 'c', 'd']
    // Dropping a onto c puts a at c's old visible index.
    expect(reorderedFullDisplayOrder(full, full, 0, 2)).toEqual(['b', 'c', 'a', 'd'])
    // Dropping d onto b puts d at b's old visible index.
    expect(reorderedFullDisplayOrder(full, full, 3, 1)).toEqual(['a', 'd', 'b', 'c'])
    // Dropping b onto d puts b at the end.
    expect(reorderedFullDisplayOrder(full, full, 1, 3)).toEqual(['a', 'c', 'd', 'b'])
  })
})

describe('commitReorderedDisplayOrder', () => {
  beforeEach(() => {
    sendMock.mockReset()
  })

  it('updates optimistically, sends setDisplayOrder with the full order and reloads', async () => {
    sendMock.mockResolvedValue({ ok: true, data: null })
    const optimistic: Array<string[] | null> = []
    const reload = vi.fn(async () => undefined)

    const changed = await commitReorderedDisplayOrder({
      currentFull: ['a', 'h', 'b', 'c'],
      visibleIds: ['a', 'b', 'c'],
      draggedId: 'a',
      targetId: 'c',
      onOptimisticOrder: (order) => optimistic.push(order),
      reload,
    })

    expect(changed).toBe(true)
    expect(sendMock).toHaveBeenCalledTimes(1)
    expect(sendMock).toHaveBeenCalledWith({
      type: 'setDisplayOrder',
      order: ['h', 'b', 'c', 'a'],
    })
    expect(optimistic).toEqual([['h', 'b', 'c', 'a'], null])
    expect(reload).toHaveBeenCalledTimes(1)
  })

  it('applies the optimistic order before the background response settles', async () => {
    let resolveSend: (value: { ok: true; data: null }) => void = () => undefined
    sendMock.mockImplementation(
      () =>
        new Promise((resolve) => {
          resolveSend = resolve
        }),
    )
    const optimistic: Array<string[] | null> = []
    const reload = vi.fn(async () => undefined)

    const pending = commitReorderedDisplayOrder({
      currentFull: ['a', 'b', 'c'],
      visibleIds: ['a', 'b', 'c'],
      draggedId: 'c',
      targetId: 'a',
      onOptimisticOrder: (order) => optimistic.push(order),
      reload,
    })

    expect(optimistic).toEqual([['c', 'a', 'b']])
    expect(reload).not.toHaveBeenCalled()
    resolveSend({ ok: true, data: null })
    await expect(pending).resolves.toBe(true)
    expect(optimistic).toEqual([['c', 'a', 'b'], null])
    expect(reload).toHaveBeenCalledTimes(1)
  })

  it('reverts the optimistic order and reloads when setDisplayOrder fails', async () => {
    sendMock.mockResolvedValue({ ok: false, error: '后台不可用' })
    const optimistic: Array<string[] | null> = []
    const reload = vi.fn(async () => undefined)

    const changed = await commitReorderedDisplayOrder({
      currentFull: ['a', 'b', 'c'],
      visibleIds: ['a', 'b', 'c'],
      draggedId: 'a',
      targetId: 'b',
      onOptimisticOrder: (order) => optimistic.push(order),
      reload,
    })

    expect(changed).toBe(false)
    expect(optimistic).toEqual([['b', 'a', 'c'], null])
    expect(reload).toHaveBeenCalledTimes(1)
  })

  it('does nothing when the drop is a no-op or references unknown cards', async () => {
    sendMock.mockResolvedValue({ ok: true, data: null })
    const optimistic = vi.fn()
    const reload = vi.fn(async () => undefined)

    await expect(
      commitReorderedDisplayOrder({
        currentFull: ['a', 'b', 'c'],
        visibleIds: ['a', 'b', 'c'],
        draggedId: 'a',
        targetId: 'a',
        onOptimisticOrder: optimistic,
        reload,
      }),
    ).resolves.toBe(false)

    await expect(
      commitReorderedDisplayOrder({
        currentFull: ['a', 'b', 'c'],
        visibleIds: ['a', 'b', 'c'],
        draggedId: 'a',
        targetId: 'ghost',
        onOptimisticOrder: optimistic,
        reload,
      }),
    ).resolves.toBe(false)

    // Visible order already matches the target outcome: no message needed.
    await expect(
      commitReorderedDisplayOrder({
        currentFull: ['b', 'a'],
        visibleIds: ['a', 'b'],
        draggedId: 'a',
        targetId: 'b',
        onOptimisticOrder: optimistic,
        reload,
      }),
    ).resolves.toBe(false)

    expect(sendMock).not.toHaveBeenCalled()
    expect(optimistic).not.toHaveBeenCalled()
    expect(reload).not.toHaveBeenCalled()
  })
})
