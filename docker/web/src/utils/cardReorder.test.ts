import { describe, expect, it } from 'vitest'
import {
  applyItemOrder,
  dropPositionForPoint,
  moveIdToTarget,
  sameIdOrder,
  sameIdSet,
} from './cardReorder'

describe('card reorder helpers (#165)', () => {
  const ids = ['a', 'b', 'c', 'd']

  it('moves a dragged id to an explicit before/after edge', () => {
    expect(moveIdToTarget(ids, 'a', 'c', 'after')).toEqual(['b', 'c', 'a', 'd'])
    expect(moveIdToTarget(ids, 'a', 'c', 'before')).toEqual(['b', 'a', 'c', 'd'])
    expect(moveIdToTarget(ids, 'd', 'a', 'before')).toEqual(['d', 'a', 'b', 'c'])
    expect(moveIdToTarget(ids, 'd', 'b', 'after')).toEqual(['a', 'b', 'd', 'c'])
    // Dropping on the edge where the card already sits is a no-op.
    expect(moveIdToTarget(ids, 'b', 'c', 'before')).toBeNull()
    expect(moveIdToTarget(ids, 'a', 'b', 'before')).toBeNull()
  })

  it('falls back to the target slot when no pointer edge is available', () => {
    expect(moveIdToTarget(ids, 'a', 'c')).toEqual(['b', 'c', 'a', 'd'])
    expect(moveIdToTarget(ids, 'c', 'a')).toEqual(['c', 'a', 'b', 'd'])
    expect(moveIdToTarget(ids, 'a', 'd')).toEqual(['b', 'c', 'd', 'a'])
    expect(moveIdToTarget(ids, 'd', 'a')).toEqual(['d', 'a', 'b', 'c'])
    expect(moveIdToTarget(ids, 'a', 'a')).toBeNull()
    expect(moveIdToTarget(ids, 'missing', 'a')).toBeNull()
  })

  it('applies an optimistic order without dropping unknown items', () => {
    const items = [{ id: 'a' }, { id: 'b' }, { id: 'c' }]
    expect(applyItemOrder(items, ['c', 'a', 'b']).map((item) => item.id)).toEqual(['c', 'a', 'b'])
    expect(applyItemOrder(items, ['c']).map((item) => item.id)).toEqual(['c', 'a', 'b'])
    expect(applyItemOrder(items, null).map((item) => item.id)).toEqual(['a', 'b', 'c'])
    expect(applyItemOrder(items, ['x', 'b']).map((item) => item.id)).toEqual(['b', 'a', 'c'])
  })

  it('detects pointer edge relative to the card midpoint', () => {
    const rect = { top: 100, height: 80 }
    expect(dropPositionForPoint(110, rect)).toBe('before')
    expect(dropPositionForPoint(139, rect)).toBe('before')
    expect(dropPositionForPoint(140, rect)).toBe('after')
    expect(dropPositionForPoint(179, rect)).toBe('after')
    expect(dropPositionForPoint(null, rect)).toBeNull()
    expect(dropPositionForPoint(120, { top: 0, height: 0 })).toBeNull()
    expect(dropPositionForPoint(Number.NaN, rect)).toBeNull()
  })

  it('compares id orders and id sets', () => {
    expect(sameIdOrder(['a', 'b'], ['a', 'b'])).toBe(true)
    expect(sameIdOrder(['a', 'b'], ['b', 'a'])).toBe(false)
    expect(sameIdOrder(['a'], ['a', 'b'])).toBe(false)
    expect(sameIdSet(['a', 'b'], ['b', 'a'])).toBe(true)
    expect(sameIdSet(['a', 'b'], ['a', 'c'])).toBe(false)
  })
})
