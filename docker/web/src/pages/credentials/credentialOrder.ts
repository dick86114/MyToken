import type { Credential } from '../../api/types'

export type MoveDirection = 'up' | 'down'

export interface SortOrderUpdate {
  id: string
  sortOrder: number
}

/** Backend list order: sort_order, created_at, id. */
export function sortCredentials(credentials: Credential[]): Credential[] {
  return [...credentials].sort(
    (a, b) =>
      a.sortOrder - b.sortOrder ||
      a.createdAt - b.createdAt ||
      a.id.localeCompare(b.id),
  )
}

export function canMove(
  credentials: Credential[],
  id: string,
  direction: MoveDirection,
): boolean {
  const ordered = sortCredentials(credentials)
  const index = ordered.findIndex((credential) => credential.id === id)
  if (index < 0) return false
  return direction === 'up' ? index > 0 : index < ordered.length - 1
}

/** Returns the new display order, or null when the row is already at the end. */
export function moveCredential(
  credentials: Credential[],
  id: string,
  direction: MoveDirection,
): Credential[] | null {
  const ordered = sortCredentials(credentials)
  const index = ordered.findIndex((credential) => credential.id === id)
  if (index < 0) return null
  const target = direction === 'up' ? index - 1 : index + 1
  if (target < 0 || target >= ordered.length) return null
  const next = [...ordered]
  const moved = next[index]
  next[index] = next[target]
  next[target] = moved
  return next
}

/** PUT payload for rows whose 0..N-1 index changed. */
export function sortOrderUpdates(credentials: Credential[]): SortOrderUpdate[] {
  return credentials
    .map((credential, index) => ({ id: credential.id, sortOrder: index }))
    .filter((update, index) => credentials[index].sortOrder !== update.sortOrder)
}

/** Rewrites local sortOrder values after a successful reorder. */
export function withSortOrders(credentials: Credential[]): Credential[] {
  return credentials.map((credential, index) => ({ ...credential, sortOrder: index }))
}

/** Moves an item from fromIndex to toIndex in a sorted list copy. */
export function moveCredentialToIndex(
  credentials: Credential[],
  fromIndex: number,
  toIndex: number,
): Credential[] | null {
  if (
    fromIndex < 0 ||
    toIndex < 0 ||
    fromIndex >= credentials.length ||
    toIndex >= credentials.length ||
    fromIndex === toIndex
  ) {
    return null
  }
  const next = [...credentials]
  const [moved] = next.splice(fromIndex, 1)
  next.splice(toIndex, 0, moved)
  return withSortOrders(next)
}

/** Reorders credentials according to an explicit complete ID sequence. */
export function reorderCredentialsByIds(
  credentials: Credential[],
  ids: string[],
): Credential[] {
  const byId = new Map(credentials.map((item) => [item.id, item]))
  const ordered: Credential[] = []
  for (const id of ids) {
    const found = byId.get(id)
    if (found) {
      ordered.push(found)
      byId.delete(id)
    }
  }
  for (const remaining of byId.values()) {
    ordered.push(remaining)
  }
  return withSortOrders(ordered)
}
