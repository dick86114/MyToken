import type { Credential } from '../../api/types'

/** Backend list order: sort_order, created_at, id. */
export function sortCredentials(credentials: Credential[]): Credential[] {
  return [...credentials].sort(
    (a, b) =>
      a.sortOrder - b.sortOrder ||
      a.createdAt - b.createdAt ||
      a.id.localeCompare(b.id),
  )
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
