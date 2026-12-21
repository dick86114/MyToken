package ai.routin.mytoken.feature.home

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Target index for a long-press drag that started at [fromIndex] and has
 * accumulated [dragOffsetY] pixels of vertical movement.
 *
 * [itemHeightPx] is the vertical slot height of one card (card height plus
 * item spacing). The dragged card changes slot once its centre passes the
 * midpoint of a neighbouring slot, so finger jitter smaller than half a card
 * never reorders anything. The result is always clamped to `0..itemCount-1`;
 * degenerate inputs (empty list, single card, non-positive height, non-finite
 * offset) keep the clamped start index.
 */
internal fun dragTargetIndex(
    fromIndex: Int,
    dragOffsetY: Float,
    itemHeightPx: Float,
    itemCount: Int,
): Int {
    if (itemCount <= 0) return 0
    val start = fromIndex.coerceIn(0, itemCount - 1)
    if (itemCount == 1 || itemHeightPx <= 0f || !dragOffsetY.isFinite()) return start
    val slots = dragOffsetY / itemHeightPx
    val steps = if (slots >= 0f) {
        floor(slots + 0.5f).toInt()
    } else {
        ceil(slots - 0.5f).toInt()
    }
    return (start + steps).coerceIn(0, itemCount - 1)
}

/**
 * How many slots the non-dragged card at [index] shifts to make room while a
 * card moves from [fromIndex] to [targetIndex]: -1 shifts up, +1 shifts down.
 */
internal fun dragShiftSlot(fromIndex: Int, targetIndex: Int, index: Int): Int = when {
    targetIndex > fromIndex && index in (fromIndex + 1)..targetIndex -> -1
    targetIndex < fromIndex && index in targetIndex until fromIndex -> 1
    else -> 0
}

/**
 * A card can be dragged when there are at least two rendered cards and the
 * card itself is not showing the first-load skeleton (refresh with cached
 * content stays draggable because its content and height are stable).
 */
internal fun isHomeCardDraggable(card: CredentialCardUi, cardCount: Int): Boolean {
    if (cardCount < 2) return false
    val showsSkeleton = usageCardHealth(card) == UsageCardHealth.Loading &&
        card.snapshot?.metrics.isNullOrEmpty()
    return !showsSkeleton
}

/**
 * Maps a move inside the rendered [visibleIds] list (which may be filtered by
 * provider or hide disabled credentials) onto indices in the full [allIds]
 * order used by the home state. Moving to a visible target card's global slot
 * preserves the relative order of hidden cards. Returns null for no-op or
 * out-of-range moves.
 */
internal fun mapDragMoveToFullOrder(
    visibleIds: List<String>,
    allIds: List<String>,
    fromVisibleIndex: Int,
    toVisibleIndex: Int,
): Pair<Int, Int>? {
    if (fromVisibleIndex == toVisibleIndex) return null
    val fromId = visibleIds.getOrNull(fromVisibleIndex) ?: return null
    val toId = visibleIds.getOrNull(toVisibleIndex) ?: return null
    val fromGlobal = allIds.indexOf(fromId)
    val toGlobal = allIds.indexOf(toId)
    if (fromGlobal < 0 || toGlobal < 0) return null
    return fromGlobal to toGlobal
}

/**
 * Drag state for the home full-list reorder gesture.
 *
 * The list is not reordered while a drag is in flight: the dragged card keeps
 * its layout slot and follows the finger through [dragOffsetY], while the
 * cards between [fromIndex] and [targetIndex] shift by one slot. Keeping the
 * layout stable also keeps pointer coordinates stable for the gesture detector,
 * so drag deltas never feed back into the layout. v1 does not auto-scroll near
 * the list edges; dragging is limited to the cards currently on screen.
 */
@Stable
internal class HomeDragState {
    var draggingId: String? by mutableStateOf(null)
        private set
    var fromIndex: Int by mutableIntStateOf(-1)
        private set
    var targetIndex: Int by mutableIntStateOf(-1)
        private set
    var dragOffsetY: Float by mutableFloatStateOf(0f)
        private set
    var slotHeightPx: Float by mutableFloatStateOf(0f)
        private set
    private var suppressedClickId: String? by mutableStateOf(null)

    val isDragging: Boolean get() = draggingId != null

    fun start(id: String, index: Int, slotHeightPx: Float) {
        draggingId = id
        fromIndex = index
        targetIndex = index
        dragOffsetY = 0f
        this.slotHeightPx = slotHeightPx
    }

    fun drag(deltaY: Float, itemCount: Int) {
        if (!isDragging || !deltaY.isFinite()) return
        dragOffsetY += deltaY
        targetIndex = dragTargetIndex(fromIndex, dragOffsetY, slotHeightPx, itemCount)
    }

    /** Ends the drag and returns the (fromIndex, targetIndex) move to commit. */
    fun finish(): Pair<Int, Int>? {
        if (!isDragging) return null
        val move = fromIndex to targetIndex
        resetDrag()
        return move
    }

    /** Cancels the drag without committing anything. */
    fun cancel() {
        resetDrag()
    }

    fun shiftFor(index: Int): Float {
        if (!isDragging) return 0f
        return dragShiftSlot(fromIndex, targetIndex, index) * slotHeightPx
    }

    /**
     * A long-press drag also arms the card's clickable child: releasing without
     * moving can still deliver a tap. The dragged card suppresses that one click
     * and clears the flag after the release has been dispatched.
     */
    fun suppressClick(id: String) {
        suppressedClickId = id
    }

    fun consumeSuppressedClick(id: String): Boolean {
        if (suppressedClickId != id) return false
        suppressedClickId = null
        return true
    }

    fun clearSuppressedClick(id: String) {
        if (suppressedClickId == id) suppressedClickId = null
    }

    private fun resetDrag() {
        draggingId = null
        fromIndex = -1
        targetIndex = -1
        dragOffsetY = 0f
        slotHeightPx = 0f
    }
}

/**
 * Bounds of one card laid out inside a home staggered grid, expressed in root
 * coordinates (see `boundsInRoot`). [index] is the card's index in the rendered
 * visible list, not in the full credential list.
 */
internal data class GridCardBounds(
    val id: String,
    val index: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    internal fun isValid(): Boolean =
        left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite()

    internal fun contains(x: Float, y: Float): Boolean =
        x >= left && x <= right && y >= top && y <= bottom

    /** Squared distance from (x, y) to the nearest point of this rectangle. */
    internal fun distanceSquaredTo(x: Float, y: Float): Float {
        val dx = when {
            x < left -> left - x
            x > right -> x - right
            else -> 0f
        }
        val dy = when {
            y < top -> top - y
            y > bottom -> y - bottom
            else -> 0f
        }
        return dx * dx + dy * dy
    }
}

/**
 * Target index for a 2D grid drag that started at [fromIndex] whose probe point
 * (the dragged card's original centre plus the accumulated drag offset) is at
 * ([centerX], [centerY]).
 *
 * The dragged card itself is never selected as a move target:
 * - a probe inside another card's bounds (edges inclusive) selects that card;
 *   overlapping candidates pick the smallest area, then the smallest index;
 * - otherwise the candidate with the smallest squared distance to its rectangle
 *   wins, ties resolved by the smaller index;
 * - while the probe is still closer to (or exactly as close as) the dragged
 *   card's own slot, [fromIndex] is returned so jitter never reorders anything.
 *
 * Degenerate inputs (empty list, non-finite coordinates, no bounds) keep the
 * start index clamped to `0..maxIndex`, where `maxIndex` is the largest visible
 * card index in [cards] (0 for an empty list). Card indices are visible-list
 * indices and may be sparse and non-zero-based after scrolling (off-screen
 * cards have no bounds), so results must never be clamped by `cards.lastIndex`.
 */
internal fun gridDragTargetIndex(
    centerX: Float,
    centerY: Float,
    fromIndex: Int,
    cards: List<GridCardBounds>,
): Int {
    if (cards.isEmpty()) return 0
    val maxIndex = cards.maxOf { it.index }
    val fallback = fromIndex.coerceIn(0, maxIndex)
    if (!centerX.isFinite() || !centerY.isFinite()) return fallback

    var hit: GridCardBounds? = null
    var hitArea = Float.POSITIVE_INFINITY
    var nearest: GridCardBounds? = null
    var nearestDistance = Float.POSITIVE_INFINITY
    var selfDistance: Float? = null

    for (card in cards) {
        if (!card.isValid()) continue
        if (card.index == fromIndex) {
            selfDistance = card.distanceSquaredTo(centerX, centerY)
            continue
        }
        if (card.contains(centerX, centerY)) {
            val area = card.width.coerceAtLeast(0f) * card.height.coerceAtLeast(0f)
            if (hit == null ||
                area < hitArea ||
                (area == hitArea && card.index < hit!!.index)
            ) {
                hit = card
                hitArea = area
            }
        }
        val distance = card.distanceSquaredTo(centerX, centerY)
        if (nearest == null ||
            distance < nearestDistance ||
            (distance == nearestDistance && card.index < nearest!!.index)
        ) {
            nearest = card
            nearestDistance = distance
        }
    }

    hit?.let { return it.index }
    val nearestCard = nearest ?: return fallback
    val self = selfDistance
    // Equal distance keeps the original slot so finger jitter around the start
    // position never flips the drop target to a neighbouring card.
    if (self != null && self <= nearestDistance) return fallback
    return nearestCard.index
}

/**
 * Drag state for the home staggered-grid reorder gesture (`CompactGrid` and
 * `FullWideGrid`). It is intentionally separate from the full-list
 * [HomeDragState]: grid cards follow the finger in 2D and the layout is not
 * reordered while the drag is in flight, so no other card shifts slots.
 *
 * Bounds are captured once at drag start (see [GridCardBounds]) and passed to
 * [drag] on every move: the probe is the dragged card's original centre plus
 * the accumulated ([offsetX], [offsetY]). v1 does not auto-scroll near the grid
 * edges; dragging is limited to the cards currently on screen.
 */
@Stable
internal class HomeGridDragState {
    var draggingId: String? by mutableStateOf(null)
        private set
    var fromIndex: Int by mutableIntStateOf(-1)
        private set
    var targetIndex: Int by mutableIntStateOf(-1)
        private set
    var offsetX: Float by mutableFloatStateOf(0f)
        private set
    var offsetY: Float by mutableFloatStateOf(0f)
        private set
    private var suppressedClickId: String? by mutableStateOf(null)

    val isDragging: Boolean get() = draggingId != null

    fun start(id: String, index: Int) {
        draggingId = id
        fromIndex = index
        targetIndex = index
        offsetX = 0f
        offsetY = 0f
    }

    fun drag(deltaX: Float, deltaY: Float, cards: List<GridCardBounds>) {
        if (!isDragging || !deltaX.isFinite() || !deltaY.isFinite()) return
        offsetX += deltaX
        offsetY += deltaY
        val self = cards.firstOrNull { it.index == fromIndex }
        targetIndex = if (self == null || !self.isValid()) {
            fromIndex
        } else {
            gridDragTargetIndex(
                centerX = self.centerX + offsetX,
                centerY = self.centerY + offsetY,
                fromIndex = fromIndex,
                cards = cards,
            )
        }
    }

    /** Ends the drag and returns the (fromIndex, targetIndex) move to commit. */
    fun finish(): Pair<Int, Int>? {
        if (!isDragging) return null
        val move = fromIndex to targetIndex
        resetDrag()
        return move
    }

    /** Cancels the drag without committing anything. */
    fun cancel() {
        resetDrag()
    }

    fun suppressClick(id: String) {
        suppressedClickId = id
    }

    fun consumeSuppressedClick(id: String): Boolean {
        if (suppressedClickId != id) return false
        suppressedClickId = null
        return true
    }

    fun clearSuppressedClick(id: String) {
        if (suppressedClickId == id) suppressedClickId = null
    }

    private fun resetDrag() {
        draggingId = null
        fromIndex = -1
        targetIndex = -1
        offsetX = 0f
        offsetY = 0f
    }
}
