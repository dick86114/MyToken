import type { DataSourceMode } from '../domain/types'
import { sendBackgroundMessage } from '../domain/messages'

function uniqueIds(ids: string[]): string[] {
  const seen = new Set<string>()
  const result: string[] = []
  for (const id of ids) {
    if (seen.has(id)) continue
    seen.add(id)
    result.push(id)
  }
  return result
}

function sameOrder(left: string[], right: string[]): boolean {
  return left.length === right.length && left.every((id, index) => id === right[index])
}

/**
 * Drag reordering is only available in standalone mode, on the unfiltered
 * list and with at least two rendered cards. Unconfigured/docker modes show
 * server-side accounts where the local displayOrder has no meaning; a
 * provider filter would make visible indices disagree with the full order.
 */
export function isPopupDragReorderEnabled(
  mode: DataSourceMode,
  filter: string,
  visibleCount: number,
): boolean {
  return mode === 'standalone' && filter === 'all' && visibleCount >= 2
}

/**
 * Maps a reorder inside the visible card sequence onto the full persisted
 * displayOrder (which also covers disabled/hidden credentials).
 *
 * Mirrors macOS `fullOrderTargetIndex`: the visible IDs are reordered among
 * themselves and hidden IDs keep their relative order instead of being pulled
 * into the visible sequence. `fromVisibleIndex` / `toVisibleIndex` index the
 * deduplicated visible ID list; `toVisibleIndex` is the final visible index of
 * the dragged card after insertion (same as remove-then-insert). Duplicate and
 * unknown IDs are ignored.
 */
export function reorderedFullDisplayOrder(
  currentFull: string[],
  visibleIds: string[],
  fromVisibleIndex: number,
  toVisibleIndex: number,
): string[] {
  const full = uniqueIds(currentFull)
  const fullSet = new Set(full)
  const visible = uniqueIds(visibleIds).filter((id) => fullSet.has(id))
  if (
    full.length === 0 ||
    visible.length < 2 ||
    !Number.isInteger(fromVisibleIndex) ||
    !Number.isInteger(toVisibleIndex) ||
    fromVisibleIndex < 0 ||
    fromVisibleIndex >= visible.length ||
    fromVisibleIndex === toVisibleIndex
  ) {
    return full
  }

  const movingId = visible[fromVisibleIndex]
  const remainingVisible = visible.filter((id) => id !== movingId)
  const remainingFull = full.filter((id) => id !== movingId)
  const boundedTarget = Math.max(0, Math.min(toVisibleIndex, remainingVisible.length))

  let insertionIndex: number
  if (boundedTarget < remainingVisible.length) {
    const anchorId = remainingVisible[boundedTarget]
    const anchorIndex = remainingFull.indexOf(anchorId)
    if (anchorIndex < 0) return full
    insertionIndex = anchorIndex
  } else {
    const lastVisibleId = remainingVisible[remainingVisible.length - 1]
    const anchorIndex = remainingFull.indexOf(lastVisibleId)
    if (anchorIndex < 0) return full
    insertionIndex = anchorIndex + 1
  }

  remainingFull.splice(insertionIndex, 0, movingId)
  return remainingFull
}

export interface CommitDisplayOrderOptions {
  /** Full order (all credentials, disabled included). */
  currentFull: string[]
  /** Rendered (enabled) credential IDs in display order. */
  visibleIds: string[]
  draggedId: string
  targetId: string
  onOptimisticOrder: (order: string[] | null) => void
  reload: () => Promise<void>
}

/**
 * Persists a drop between two visible cards. The full order is updated
 * optimistically, then `setDisplayOrder` is sent; afterwards runtime state is
 * re-read so both success and failure settle on persisted truth. Returns
 * whether anything changed.
 */
export async function commitReorderedDisplayOrder({
  currentFull,
  visibleIds,
  draggedId,
  targetId,
  onOptimisticOrder,
  reload,
}: CommitDisplayOrderOptions): Promise<boolean> {
  if (draggedId === targetId) return false
  const fromVisibleIndex = visibleIds.indexOf(draggedId)
  const toVisibleIndex = visibleIds.indexOf(targetId)
  if (fromVisibleIndex < 0 || toVisibleIndex < 0) return false

  const nextOrder = reorderedFullDisplayOrder(
    currentFull,
    visibleIds,
    fromVisibleIndex,
    toVisibleIndex,
  )
  if (sameOrder(nextOrder, uniqueIds(currentFull))) return false

  onOptimisticOrder(nextOrder)
  const response = await sendBackgroundMessage<unknown>({
    type: 'setDisplayOrder',
    order: nextOrder,
  })
  await reload()
  onOptimisticOrder(null)
  return response.ok
}
