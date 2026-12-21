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
