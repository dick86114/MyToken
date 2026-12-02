import { describe, expect, it } from 'vitest'
import type { Credential } from '../../api/types'
import {
  canMove,
  moveCredential,
  moveCredentialToIndex,
  reorderCredentialsByIds,
  sortCredentials,
  sortOrderUpdates,
  withSortOrders,
} from './credentialOrder'

function credential(id: string, sortOrder: number, createdAt = 0): Credential {
  return {
    id,
    name: id,
    providerId: 'glm',
    credentialKind: 'apiKey',
    keySuffix: '',
    maskedSecret: '',
    metadata: {},
    sortOrder,
    enabled: true,
    autoPaused: false,
    pauseReason: '',
    refreshIntervalSec: 300,
    createdAt,
    updatedAt: 0,
  }
}

describe('credential ordering', () => {
  const list = [credential('a', 0), credential('b', 1), credential('c', 2)]

  it('sorts by sortOrder like the backend list', () => {
    expect(sortCredentials([credential('c', 2), credential('a', 0), credential('b', 1)]).map(
      (item) => item.id,
    )).toEqual(['a', 'b', 'c'])
  })

  it('moves a row down and reports only the changed 0..N-1 payload', () => {
    const next = moveCredential(list, 'a', 'down')
    expect(next?.map((item) => item.id)).toEqual(['b', 'a', 'c'])
    expect(sortOrderUpdates(next ?? [])).toEqual([
      { id: 'b', sortOrder: 0 },
      { id: 'a', sortOrder: 1 },
    ])
  })

  it('moves a row up and reports only the changed 0..N-1 payload', () => {
    const next = moveCredential(list, 'c', 'up')
    expect(next?.map((item) => item.id)).toEqual(['a', 'c', 'b'])
    expect(sortOrderUpdates(next ?? [])).toEqual([
      { id: 'c', sortOrder: 1 },
      { id: 'b', sortOrder: 2 },
    ])
  })

  it('refuses to move past either end', () => {
    expect(canMove(list, 'a', 'up')).toBe(false)
    expect(canMove(list, 'c', 'down')).toBe(false)
    expect(moveCredential(list, 'a', 'up')).toBeNull()
    expect(moveCredential(list, 'c', 'down')).toBeNull()
    expect(moveCredential(list, 'missing', 'down')).toBeNull()
  })

  it('rewrites every sortOrder after a successful reorder', () => {
    const next = withSortOrders([credential('c', 7), credential('a', 2), credential('b', 5)])
    expect(next.map((item) => item.sortOrder)).toEqual([0, 1, 2])
  })

  it('updates all rows when stored sortOrder does not already match indexes', () => {
    expect(sortOrderUpdates([credential('a', 5), credential('b', 10)])).toEqual([
      { id: 'a', sortOrder: 0 },
      { id: 'b', sortOrder: 1 },
    ])
  })

  it('moves to arbitrary index and reorders by explicit id array', () => {
    const moved = moveCredentialToIndex(list, 0, 2)
    expect(moved?.map((item) => item.id)).toEqual(['b', 'c', 'a'])
    expect(moved?.map((item) => item.sortOrder)).toEqual([0, 1, 2])
    expect(moveCredentialToIndex(list, 1, 1)).toBeNull()

    const byIds = reorderCredentialsByIds(list, ['c', 'a', 'b'])
    expect(byIds.map((item) => item.id)).toEqual(['c', 'a', 'b'])
    expect(byIds.map((item) => item.sortOrder)).toEqual([0, 1, 2])
  })
})
