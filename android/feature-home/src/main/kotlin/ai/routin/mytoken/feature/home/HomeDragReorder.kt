package ai.routin.mytoken.feature.home

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow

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
 * Vertical auto-scroll speed, in pixels per second, for a dragged card whose
 * visual centre is at [centerY] inside the visible content area
 * `[viewportTop, viewportBottom]` (all in root coordinates).
 *
 * The top hot zone (`centerY - viewportTop <= hotZonePx`) scrolls toward the
 * start of the list (negative speed) and the bottom hot zone
 * (`viewportBottom - centerY <= hotZonePx`) scrolls toward the end (positive
 * speed). Speed ramps as `maxSpeed * ((hotZone - distance) / hotZone)^1.5`, so
 * it accelerates as the card gets closer to the edge and reaches `maxSpeed` at
 * the viewport edge. Outside both hot zones, or for degenerate inputs
 * (non-finite values, empty viewport, non-positive hot zone / max speed), the
 * result is `0f`.
 */
internal fun dragAutoScrollVelocity(
    centerY: Float,
    viewportTop: Float,
    viewportBottom: Float,
    hotZonePx: Float,
    maxSpeedPxPerSec: Float,
): Float {
    if (!centerY.isFinite() || !viewportTop.isFinite() || !viewportBottom.isFinite() ||
        !hotZonePx.isFinite() || !maxSpeedPxPerSec.isFinite()
    ) {
        return 0f
    }
    if (viewportBottom <= viewportTop || hotZonePx <= 0f || maxSpeedPxPerSec <= 0f) return 0f
    val topDistance = centerY - viewportTop
    if (topDistance < hotZonePx) {
        val strength = ((hotZonePx - topDistance) / hotZonePx).coerceIn(0f, 1f)
        return -maxSpeedPxPerSec * strength.pow(1.5f)
    }
    val bottomDistance = viewportBottom - centerY
    if (bottomDistance < hotZonePx) {
        val strength = ((hotZonePx - bottomDistance) / hotZonePx).coerceIn(0f, 1f)
        return maxSpeedPxPerSec * strength.pow(1.5f)
    }
    return 0f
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
 * its layout slot and follows the finger, while the cards between [fromIndex]
 * and [targetIndex] shift by one slot. Keeping the layout stable also keeps
 * pointer coordinates stable for the gesture detector, so drag deltas never
 * feed back into the layout.
 *
 * [dragOffsetY] is the dragged card's layer offset relative to its layout slot
 * plus the auto-scrolled distance: when the list scrolls forward by
 * `scrolledPx` (see [applyAutoScroll]), the dragged card's slot moves up by
 * that amount, so [dragOffsetY] grows by the same value and the target index
 * advances as if the finger had moved further along the content.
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
    private var itemCount: Int = 0
    private var suppressedClickId: String? by mutableStateOf(null)

    val isDragging: Boolean get() = draggingId != null

    fun start(id: String, index: Int, slotHeightPx: Float, itemCount: Int = 0) {
        draggingId = id
        fromIndex = index
        targetIndex = index
        dragOffsetY = 0f
        this.slotHeightPx = slotHeightPx
        this.itemCount = itemCount.coerceAtLeast(0)
    }

    fun drag(deltaY: Float, itemCount: Int) {
        if (!isDragging || !deltaY.isFinite()) return
        this.itemCount = itemCount.coerceAtLeast(0)
        dragOffsetY += deltaY
        targetIndex = dragTargetIndex(fromIndex, dragOffsetY, slotHeightPx, this.itemCount)
    }

    /**
     * Applies auto-scroll consumption while dragging. [scrolledPx] is signed
     * like `scrollBy`: positive means the list scrolled forward (toward the
     * end), so the dragged card's slot moved up and its layer offset grows by
     * the same amount to stay under the finger; negative scrolls backward.
     * The target index is recomputed from the corrected offset.
     */
    fun applyAutoScroll(scrolledPx: Float) {
        if (!isDragging || !scrolledPx.isFinite()) return
        dragOffsetY += scrolledPx
        if (itemCount > 0) {
            targetIndex = dragTargetIndex(fromIndex, dragOffsetY, slotHeightPx, itemCount)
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
        itemCount = 0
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

private const val GRID_LIVE_REORDER_MARGIN = 0.2f

/**
 * Returns [order] with the item at [from] moved to [to]. Out-of-range or
 * no-op moves return [order] unchanged.
 */
internal fun moveOrderItem(order: List<String>, from: Int, to: Int): List<String> {
    if (from == to || from !in order.indices || to !in order.indices) return order
    val mutable = order.toMutableList()
    val moved = mutable.removeAt(from)
    mutable.add(to, moved)
    return mutable
}

/**
 * Live reorder state for the home staggered grids (`CompactGrid` and
 * `FullWideGrid`).
 *
 * Unlike [HomeGridDragState], the rendered order changes while the drag is in
 * flight: [order] is a permutation of the visible card ids that follows the
 * finger so other cards make room immediately. The grid renders [order] while
 * [isDragging] and the dragged card compensates its slot movement with a layer
 * translation, so the card stays under the finger without jumping.
 *
 * The probe is the dragged card's visual centre: [startCenterX]/[startCenterY]
 * plus every accumulated finger delta passed to [updateFinger]. Auto-scroll
 * never changes the probe; it moves the layout bounds under it instead.
 *
 * [reorderTarget] is intentionally sticky: a target card is only accepted once
 * the probe is well inside it (the central 80% of its bounds) or has crossed
 * the target's centre on the way from the dragged card's current slot. That
 * hysteresis keeps a probe hovering on a card boundary from flipping the order
 * on every frame.
 */
@Stable
internal class GridLiveReorderState {
    var draggingId: String? by mutableStateOf(null)
        private set
    var order: List<String> by mutableStateOf(emptyList())
        private set
    var initialOrder: List<String> by mutableStateOf(emptyList())
        private set
    var boundsAtStart: List<GridCardBounds> = emptyList()
        private set
    var startIndex: Int by mutableIntStateOf(-1)
        private set
    var currentIndex: Int by mutableIntStateOf(-1)
        private set
    var startCenterX: Float by mutableFloatStateOf(0f)
        private set
    var startCenterY: Float by mutableFloatStateOf(0f)
        private set
    var fingerCenterX: Float by mutableFloatStateOf(0f)
        private set
    var fingerCenterY: Float by mutableFloatStateOf(0f)
        private set
    private var suppressedClickId: String? by mutableStateOf(null)

    val isDragging: Boolean get() = draggingId != null

    /**
     * Starts a live grid drag. Returns false (without touching state) when
     * there are fewer than two cards, the dragged id is not in [orderedIds],
     * or the start centre is non-finite.
     */
    fun start(
        orderedIds: List<String>,
        draggedId: String,
        startCenterX: Float,
        startCenterY: Float,
        bounds: List<GridCardBounds> = emptyList(),
    ): Boolean {
        if (orderedIds.size < 2) return false
        if (!startCenterX.isFinite() || !startCenterY.isFinite()) return false
        val index = orderedIds.indexOf(draggedId)
        if (index < 0) return false
        this.draggingId = draggedId
        initialOrder = orderedIds.toList()
        order = orderedIds.toList()
        boundsAtStart = bounds.toList()
        startIndex = index
        currentIndex = index
        this.startCenterX = startCenterX
        this.startCenterY = startCenterY
        fingerCenterX = startCenterX
        fingerCenterY = startCenterY
        return true
    }

    /** Accumulates the finger's 2D movement into the visual probe. */
    fun updateFinger(dx: Float, dy: Float) {
        if (!isDragging || !dx.isFinite() || !dy.isFinite()) return
        fingerCenterX += dx
        fingerCenterY += dy
    }

    /**
     * Target index in the current [order] for the probe at
     * ([fingerCenterX], [fingerCenterY]) given each card's current layout
     * [cardBounds] (indices label the current rendered order). Returns null
     * when the probe should keep [currentIndex]; the dragged card is never a
     * candidate and cards without bounds are not considered.
     */
    fun reorderTarget(
        fingerCenterX: Float,
        fingerCenterY: Float,
        cardBounds: List<GridCardBounds>,
        currentIndex: Int,
    ): Int? {
        if (!fingerCenterX.isFinite() || !fingerCenterY.isFinite()) return null
        if (cardBounds.isEmpty()) return null
        val draggedId = draggingId
        val normalized = cardBounds.map { card ->
            if (draggedId != null && card.id == draggedId) card.copy(index = currentIndex) else card
        }
        val candidates = normalized.filter { it.id != draggedId && it.isValid() }
        if (candidates.isEmpty()) return null
        if (draggedId != null && currentIndex !in order.indices) return null

        val candidateIndex = gridDragTargetIndex(
            centerX = fingerCenterX,
            centerY = fingerCenterY,
            fromIndex = currentIndex,
            cards = normalized,
        )
        if (candidateIndex == currentIndex) return null
        if (draggedId != null && candidateIndex !in order.indices) return null
        val target = candidates.firstOrNull { it.index == candidateIndex } ?: return null
        if (target.width <= 0f || target.height <= 0f) return null

        val marginX = target.width * GRID_LIVE_REORDER_MARGIN
        val marginY = target.height * GRID_LIVE_REORDER_MARGIN
        val inCore = fingerCenterX >= target.left + marginX &&
            fingerCenterX <= target.right - marginX &&
            fingerCenterY >= target.top + marginY &&
            fingerCenterY <= target.bottom - marginY
        if (inCore) return candidateIndex

        val slot = normalized.firstOrNull { it.id == draggedId && it.isValid() }
        if (slot != null && target.contains(fingerCenterX, fingerCenterY)) {
            val dx = target.centerX - slot.centerX
            val dy = target.centerY - slot.centerY
            val beyondCentre = if (kotlin.math.abs(dx) >= kotlin.math.abs(dy)) {
                when {
                    dx > 0f -> fingerCenterX >= target.centerX
                    dx < 0f -> fingerCenterX <= target.centerX
                    else -> false
                }
            } else {
                when {
                    dy > 0f -> fingerCenterY >= target.centerY
                    dy < 0f -> fingerCenterY <= target.centerY
                    else -> false
                }
            }
            if (beyondCentre) return candidateIndex
        }
        return null
    }

    /**
     * Applies an order move (dragged id from [from] to [to]) to [order] and
     * records the dragged card's new index. Invalid moves are ignored.
     */
    fun applyOrderMove(order: List<String>, from: Int, to: Int) {
        if (!isDragging) return
        if (from !in order.indices || to !in order.indices || from == to) return
        val moved = moveOrderItem(order, from, to)
        if (moved === order) return
        this.order = moved
        val draggedIndex = draggingId?.let(moved::indexOf) ?: -1
        currentIndex = if (draggedIndex >= 0) draggedIndex else to
    }

    /**
     * Ends the drag. Returns (start index, final index) when the dragged card
     * changed position, or null when it stayed put. Always resets the state.
     */
    fun finish(): Pair<Int, Int>? {
        if (!isDragging) return null
        val move = if (startIndex != currentIndex) startIndex to currentIndex else null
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
        order = emptyList()
        initialOrder = emptyList()
        boundsAtStart = emptyList()
        startIndex = -1
        currentIndex = -1
        startCenterX = 0f
        startCenterY = 0f
        fingerCenterX = 0f
        fingerCenterY = 0f
    }
}
