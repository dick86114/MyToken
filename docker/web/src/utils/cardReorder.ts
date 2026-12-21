export type CardDropPosition = 'before' | 'after'

/** True when both ID lists have the same length and identical order. */
export function sameIdOrder(a: readonly string[], b: readonly string[]): boolean {
  return a.length === b.length && a.every((id, index) => id === b[index])
}

/** True when both ID lists contain the same IDs, regardless of order. */
export function sameIdSet(a: readonly string[], b: readonly string[]): boolean {
  if (a.length !== b.length) return false
  const seen = new Set(a)
  return b.every((id) => seen.has(id))
}

/**
 * Applies an optimistic ID order to a list, keeping unknown items in their
 * original relative order at the end. Never mutates the input.
 */
export function applyItemOrder<T extends { id: string }>(
  items: readonly T[],
  order: readonly string[] | null | undefined,
): T[] {
  if (!order || order.length === 0) return [...items]
  const byId = new Map(items.map((item) => [item.id, item]))
  const ordered: T[] = []
  for (const id of order) {
    const item = byId.get(id)
    if (item) {
      ordered.push(item)
      byId.delete(item.id)
    }
  }
  for (const item of items) {
    if (byId.has(item.id)) ordered.push(item)
  }
  return ordered
}

/**
 * Moves `draggedId` next to `targetId` and returns the full new ID order.
 *
 * - With a pointer-derived `position` ('before' / 'after'), the dragged card
 *   lands on that edge of the target card.
 * - Without a pointer position (keyboard or synthetic drop), the dragged card
 *   takes the target's original slot.
 *
 * Returns null for invalid, no-op or unchanged moves.
 */
export function moveIdToTarget(
  ids: readonly string[],
  draggedId: string,
  targetId: string,
  position: CardDropPosition | null = null,
): string[] | null {
  if (draggedId === targetId) return null
  const fromIndex = ids.indexOf(draggedId)
  const targetIndex = ids.indexOf(targetId)
  if (fromIndex < 0 || targetIndex < 0) return null

  const next = ids.filter((_, index) => index !== fromIndex)
  let insertIndex: number
  if (position === 'before' || position === 'after') {
    const remainingTarget = next.indexOf(targetId)
    insertIndex = remainingTarget + (position === 'after' ? 1 : 0)
  } else {
    insertIndex = Math.min(targetIndex, next.length)
  }
  next.splice(insertIndex, 0, draggedId)
  return sameIdOrder(next, ids) ? null : next
}

/** Resolves whether the pointer sits above or below the card's vertical midpoint. */
export function dropPositionForPoint(
  clientY: number | null | undefined,
  rect: { top: number; height: number } | null | undefined,
): CardDropPosition | null {
  if (typeof clientY !== 'number' || !Number.isFinite(clientY)) return null
  if (!rect || !Number.isFinite(rect.height) || rect.height <= 0) return null
  return clientY < rect.top + rect.height / 2 ? 'before' : 'after'
}
