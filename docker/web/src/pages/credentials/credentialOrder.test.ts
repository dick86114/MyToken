import { describe, expect, it } from 'vitest'
import type { Credential } from '../../api/types'
import {
  moveCredentialToIndex,
  reorderCredentialsByIds,
  sortCredentials,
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
    expect(
      sortCredentials([credential('c', 2), credential('a', 0), credential('b', 1)]).map(
        (item) => item.id,
      ),
    ).toEqual(['a', 'b', 'c'])
  })

  it('rewrites every sortOrder after a successful reorder', () => {
    const next = withSortOrders([credential('c', 7), credential('a', 2), credential('b', 5)])
    expect(next.map((item) => item.sortOrder)).toEqual([0, 1, 2])
  })

  it('moves to arbitrary index and reorders by explicit id array', () => {
    const moved = moveCredentialToIndex(list, 0, 2)
    expect(moved?.map((item) => item.id)).toEqual(['b', 'c', 'a'])
    expect(moved?.map((item) => item.sortOrder)).toEqual([0, 1, 2])
    expect(moveCredentialToIndex(list, 1, 1)).toBeNull()
    expect(moveCredentialToIndex(list, -1, 1)).toBeNull()
    expect(moveCredentialToIndex(list, 0, 99)).toBeNull()

    const byIds = reorderCredentialsByIds(list, ['c', 'a', 'b'])
    expect(byIds.map((item) => item.id)).toEqual(['c', 'a', 'b'])
    expect(byIds.map((item) => item.sortOrder)).toEqual([0, 1, 2])
  })
})
