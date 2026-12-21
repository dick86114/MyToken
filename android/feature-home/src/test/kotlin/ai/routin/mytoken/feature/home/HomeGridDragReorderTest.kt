package ai.routin.mytoken.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeGridDragReorderTest {

    private fun card(
        id: String,
        index: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ) = GridCardBounds(id = id, index = index, left = left, top = top, right = right, bottom = bottom)

    /**
     * A two-column layout:
     *   0: [0..100] x [0..100]      1: [110..210] x [0..100]
     *   2: [0..100] x [110..210]
     */
    private fun twoColumnCards() = listOf(
        card("c0", 0, 0f, 0f, 100f, 100f),
        card("c1", 1, 110f, 0f, 210f, 100f),
        card("c2", 2, 0f, 110f, 100f, 210f),
    )

    /**
     * Scrolled sparse layout: only cards 4..9 are composed/on screen, so the
     * list size is 6 while the indices remain 4..9.
     */
    private fun sparseScrolledCards() = listOf(
        card("c4", 4, 0f, 0f, 100f, 100f),
        card("c5", 5, 110f, 0f, 210f, 100f),
        card("c6", 6, 0f, 110f, 100f, 210f),
        card("c7", 7, 110f, 110f, 210f, 210f),
        card("c8", 8, 0f, 220f, 100f, 320f),
        card("c9", 9, 110f, 220f, 210f, 320f),
    )

    @Test
    fun `gridDragTargetIndex selects the card whose bounds contain the probe`() {
        val cards = twoColumnCards()
        assertEquals(1, gridDragTargetIndex(160f, 50f, fromIndex = 0, cards = cards))
        assertEquals(2, gridDragTargetIndex(50f, 160f, fromIndex = 0, cards = cards))
        assertEquals(0, gridDragTargetIndex(50f, 50f, fromIndex = 1, cards = cards))
    }

    @Test
    fun `gridDragTargetIndex treats card edges as a hit`() {
        val cards = listOf(
            card("c0", 0, 0f, 0f, 100f, 100f),
            card("c1", 1, 110f, 0f, 210f, 100f),
            card("self", 2, 300f, 300f, 400f, 400f),
        )
        assertEquals(1, gridDragTargetIndex(110f, 0f, fromIndex = 2, cards = cards))
        assertEquals(1, gridDragTargetIndex(210f, 100f, fromIndex = 2, cards = cards))
        assertEquals(0, gridDragTargetIndex(0f, 0f, fromIndex = 2, cards = cards))
        assertEquals(0, gridDragTargetIndex(100f, 100f, fromIndex = 2, cards = cards))
    }

    @Test
    fun `gridDragTargetIndex keeps the dragged card while probe stays over its own slot`() {
        val cards = twoColumnCards()
        assertEquals(0, gridDragTargetIndex(50f, 50f, fromIndex = 0, cards = cards))
        assertEquals(0, gridDragTargetIndex(95f, 95f, fromIndex = 0, cards = cards))
    }

    @Test
    fun `gridDragTargetIndex picks the nearest card in the gap between cards`() {
        val cards = twoColumnCards()
        // Probe in the 10px gap between columns, with card 2 as the dragged slot.
        assertEquals(0, gridDragTargetIndex(104f, 50f, fromIndex = 2, cards = cards))
        assertEquals(1, gridDragTargetIndex(106f, 50f, fromIndex = 2, cards = cards))
    }

    @Test
    fun `gridDragTargetIndex keeps fromIndex on an equal distance tie`() {
        val cards = twoColumnCards()
        // Exactly midway between the dragged card 0 and card 1.
        assertEquals(0, gridDragTargetIndex(105f, 50f, fromIndex = 0, cards = cards))
        // One pixel past the midpoint is enough to target the neighbour.
        assertEquals(1, gridDragTargetIndex(106f, 50f, fromIndex = 0, cards = cards))
        // One pixel before the midpoint stays on the original slot.
        assertEquals(0, gridDragTargetIndex(104f, 50f, fromIndex = 0, cards = cards))
    }

    @Test
    fun `gridDragTargetIndex resolves ties between other cards by smaller index`() {
        val cards = twoColumnCards()
        // Midway between card 0 and card 1 while dragging card 2: tie keeps card 0.
        assertEquals(0, gridDragTargetIndex(105f, 50f, fromIndex = 2, cards = cards))
        // Reordering the input list must not change the deterministic result.
        assertEquals(
            0,
            gridDragTargetIndex(105f, 50f, fromIndex = 2, cards = cards.reversed()),
        )
    }

    @Test
    fun `gridDragTargetIndex excludes the dragged card from hit and nearest selection`() {
        val cards = listOf(
            // Huge dragged card covering everything: it must never be selected.
            card("dragged", 0, 0f, 0f, 400f, 400f),
            card("small", 1, 20f, 20f, 60f, 60f),
        )
        assertEquals(1, gridDragTargetIndex(30f, 30f, fromIndex = 0, cards = cards))
        // Probe outside the small card but still inside the huge dragged card:
        // equal comparison against own slot keeps the start index.
        assertEquals(0, gridDragTargetIndex(300f, 300f, fromIndex = 0, cards = cards))
    }

    @Test
    fun `gridDragTargetIndex prefers smallest area for overlapping hit cards`() {
        val cards = listOf(
            card("dragged", 0, 300f, 300f, 350f, 350f),
            card("large", 1, 0f, 0f, 100f, 100f),
            card("smallB", 2, 10f, 10f, 50f, 50f),
            card("smallA", 3, 20f, 20f, 60f, 60f),
        )
        // Probe hits large, smallB and smallA; equal smallest area picks smaller index.
        assertEquals(2, gridDragTargetIndex(30f, 30f, fromIndex = 0, cards = cards))
        assertEquals(
            2,
            gridDragTargetIndex(30f, 30f, fromIndex = 0, cards = cards.reversed()),
        )
    }

    @Test
    fun `gridDragTargetIndex handles a single column layout`() {
        val cards = listOf(
            card("c0", 0, 0f, 0f, 100f, 100f),
            card("c1", 1, 0f, 110f, 100f, 210f),
            card("c2", 2, 0f, 220f, 100f, 320f),
        )
        assertEquals(1, gridDragTargetIndex(50f, 160f, fromIndex = 0, cards = cards))
        assertEquals(0, gridDragTargetIndex(50f, 104f, fromIndex = 0, cards = cards))
        assertEquals(1, gridDragTargetIndex(50f, 106f, fromIndex = 0, cards = cards))
        assertEquals(0, gridDragTargetIndex(50f, 30f, fromIndex = 2, cards = cards))
    }

    @Test
    fun `gridDragTargetIndex picks the nearest edge card when dragged outside bounds`() {
        val cards = twoColumnCards()
        // Far above and to the left: card 0's top-left corner is nearest.
        assertEquals(0, gridDragTargetIndex(-500f, -500f, fromIndex = 2, cards = cards))
        // Far right on the first row: card 1 is nearest.
        assertEquals(1, gridDragTargetIndex(600f, 50f, fromIndex = 0, cards = cards))
        // Far below: both bottom-row candidates... card 2 is closer than the top row.
        assertEquals(2, gridDragTargetIndex(50f, 500f, fromIndex = 0, cards = cards))
    }

    @Test
    fun `gridDragTargetIndex falls back for empty list single card and invalid probes`() {
        assertEquals(0, gridDragTargetIndex(10f, 10f, fromIndex = 0, cards = emptyList()))
        assertEquals(0, gridDragTargetIndex(10f, 10f, fromIndex = 4, cards = emptyList()))

        val single = listOf(card("only", 0, 0f, 0f, 100f, 100f))
        assertEquals(0, gridDragTargetIndex(50f, 50f, fromIndex = 0, cards = single))
        assertEquals(0, gridDragTargetIndex(500f, 500f, fromIndex = 0, cards = single))

        val cards = twoColumnCards()
        assertEquals(2, gridDragTargetIndex(Float.NaN, 50f, fromIndex = 2, cards = cards))
        assertEquals(2, gridDragTargetIndex(50f, Float.POSITIVE_INFINITY, fromIndex = 2, cards = cards))
        assertEquals(2, gridDragTargetIndex(Float.NEGATIVE_INFINITY, Float.NaN, fromIndex = 2, cards = cards))
        assertEquals(2, gridDragTargetIndex(Float.NaN, 50f, fromIndex = 99, cards = cards))
    }

    @Test
    fun `gridDragTargetIndex keeps sparse scrolled indices beyond list size`() {
        val cards = sparseScrolledCards()

        // Probe hits the bottom-right visible card: index 9, not cards.lastIndex (5).
        assertEquals(9, gridDragTargetIndex(160f, 270f, fromIndex = 7, cards = cards))
        // Probe falls outside all cards but is nearest to card index 4.
        assertEquals(4, gridDragTargetIndex(-10f, 50f, fromIndex = 7, cards = cards))
        // Probe stays on the dragged card's own slot: keep fromIndex 7.
        assertEquals(7, gridDragTargetIndex(160f, 160f, fromIndex = 7, cards = cards))
        // Equal distance between the dragged slot 7 and card 9 keeps 7.
        assertEquals(7, gridDragTargetIndex(160f, 215f, fromIndex = 7, cards = cards))
        // Non-finite probe keeps the clamped start index 7 (and clamps 12 to max 9).
        assertEquals(7, gridDragTargetIndex(Float.NaN, 160f, fromIndex = 7, cards = cards))
        assertEquals(9, gridDragTargetIndex(160f, Float.POSITIVE_INFINITY, fromIndex = 12, cards = cards))
    }

    @Test
    fun `HomeGridDragState reports sparse scrolled target indices`() {
        val cards = sparseScrolledCards()
        val state = HomeGridDragState()
        state.start(id = "c7", index = 7)

        // Dragged centre (160,160) + delta (0,110) lands on card index 9's centre.
        state.drag(deltaX = 0f, deltaY = 110f, cards = cards)
        assertEquals(9, state.targetIndex)

        // Moving back to the original slot restores 7.
        state.drag(deltaX = 0f, deltaY = -110f, cards = cards)
        assertEquals(7, state.targetIndex)

        // Dragging up-left onto card index 4's centre (50,50).
        state.drag(deltaX = -110f, deltaY = -110f, cards = cards)
        assertEquals(4, state.targetIndex)
        assertEquals(7 to 4, state.finish())
    }

    @Test
    fun `gridDragTargetIndex keeps results on visible card indices`() {
        val cards = twoColumnCards()
        val visibleIndices = cards.map { it.index }.toSet()
        for (x in listOf(-1000f, 0f, 50f, 160f, 1000f)) {
            for (y in listOf(-1000f, 0f, 50f, 160f, 1000f)) {
                for (from in -2..5) {
                    val target = gridDragTargetIndex(x, y, from, cards)
                    assertTrue(
                        "target=$target for ($x,$y) from $from",
                        target in visibleIndices,
                    )
                }
            }
        }

        val sparse = sparseScrolledCards()
        val sparseIndices = sparse.map { it.index }.toSet()
        for (x in listOf(-1000f, 0f, 50f, 160f, 1000f)) {
            for (y in listOf(-1000f, 0f, 160f, 270f, 1000f)) {
                for (from in -2..12) {
                    val target = gridDragTargetIndex(x, y, from, sparse)
                    assertTrue(
                        "target=$target for ($x,$y) from $from",
                        target in sparseIndices,
                    )
                }
            }
        }
    }

    @Test
    fun `gridDragTargetIndex skips non-finite card bounds`() {
        val cards = listOf(
            card("broken", 0, Float.NaN, 0f, 100f, 100f),
            card("ok", 1, 200f, 200f, 300f, 300f),
        )
        assertEquals(1, gridDragTargetIndex(250f, 250f, fromIndex = 0, cards = cards))
        assertEquals(0, gridDragTargetIndex(250f, 250f, fromIndex = 0, cards = cards.take(1)))
    }

    @Test
    fun `HomeGridDragState accumulates 2D offsets and updates target every drag`() {
        val cards = twoColumnCards()
        val state = HomeGridDragState()
        state.start(id = "c0", index = 0)
        assertTrue(state.isDragging)
        assertEquals("c0", state.draggingId)
        assertEquals(0, state.fromIndex)
        assertEquals(0, state.targetIndex)
        assertEquals(0f, state.offsetX, 0.001f)
        assertEquals(0f, state.offsetY, 0.001f)

        // Small movement: probe (55, 53) stays inside the dragged card's own slot.
        state.drag(deltaX = 5f, deltaY = 3f, cards = cards)
        assertEquals(5f, state.offsetX, 0.001f)
        assertEquals(3f, state.offsetY, 0.001f)
        assertEquals(0, state.targetIndex)

        // Move the probe to card 1's centre (160, 50): original centre (50,50) + (110, 0).
        state.drag(deltaX = 105f, deltaY = -3f, cards = cards)
        assertEquals(110f, state.offsetX, 0.001f)
        assertEquals(0f, state.offsetY, 0.001f)
        assertEquals(1, state.targetIndex)

        // Drag down onto card 2's centre (50, 160): total offset (0, 110).
        state.drag(deltaX = -110f, deltaY = 110f, cards = cards)
        assertEquals(0f, state.offsetX, 0.001f)
        assertEquals(110f, state.offsetY, 0.001f)
        assertEquals(2, state.targetIndex)
    }

    @Test
    fun `HomeGridDragState finish returns the move and resets drag state`() {
        val cards = twoColumnCards()
        val state = HomeGridDragState()
        state.start(id = "c0", index = 0)
        state.drag(deltaX = 110f, deltaY = 0f, cards = cards)

        val move = state.finish()
        assertEquals(0 to 1, move)
        assertFalse(state.isDragging)
        assertNull(state.draggingId)
        assertEquals(-1, state.fromIndex)
        assertEquals(-1, state.targetIndex)
        assertEquals(0f, state.offsetX, 0.001f)
        assertEquals(0f, state.offsetY, 0.001f)
        assertNull(state.finish())

        // A new drag starts clean even when the previous drag had offsets.
        state.start(id = "c1", index = 1)
        assertEquals(0f, state.offsetX, 0.001f)
        assertEquals(0f, state.offsetY, 0.001f)
        assertEquals(1, state.targetIndex)
    }

    @Test
    fun `HomeGridDragState cancel discards the pending move`() {
        val cards = twoColumnCards()
        val state = HomeGridDragState()
        state.start(id = "c0", index = 0)
        state.drag(deltaX = 110f, deltaY = 0f, cards = cards)
        assertEquals(1, state.targetIndex)

        state.cancel()

        assertFalse(state.isDragging)
        assertNull(state.finish())
        assertEquals(0f, state.offsetX, 0.001f)
        assertEquals(0f, state.offsetY, 0.001f)
    }

    @Test
    fun `HomeGridDragState ignores drags when idle or with non-finite deltas`() {
        val cards = twoColumnCards()
        val state = HomeGridDragState()
        state.drag(deltaX = 110f, deltaY = 0f, cards = cards)
        assertFalse(state.isDragging)
        assertEquals(0f, state.offsetX, 0.001f)

        state.start(id = "c0", index = 0)
        state.drag(deltaX = Float.NaN, deltaY = 10f, cards = cards)
        state.drag(deltaX = 10f, deltaY = Float.POSITIVE_INFINITY, cards = cards)
        assertEquals(0f, state.offsetX, 0.001f)
        assertEquals(0f, state.offsetY, 0.001f)
        assertEquals(0, state.targetIndex)
    }

    @Test
    fun `HomeGridDragState keeps fromIndex when the dragged card has no valid bounds`() {
        val cards = listOf(
            card("c0", 0, 0f, 0f, 100f, 100f),
            card("c1", 1, 110f, 0f, 210f, 100f),
        )
        val state = HomeGridDragState()
        state.start(id = "missing", index = 2)
        state.drag(deltaX = 130f, deltaY = 0f, cards = cards)
        assertEquals(2, state.targetIndex)
        assertEquals(130f, state.offsetX, 0.001f)
    }

    @Test
    fun `HomeGridDragState click suppression consumes only the matching card once`() {
        val state = HomeGridDragState()
        state.suppressClick("a")

        assertFalse(state.consumeSuppressedClick("b"))
        assertTrue(state.consumeSuppressedClick("a"))
        assertFalse(state.consumeSuppressedClick("a"))

        state.suppressClick("b")
        state.clearSuppressedClick("b")
        assertFalse(state.consumeSuppressedClick("b"))

        // Suppression survives a finished drag until consumed or cleared.
        state.suppressClick("c")
        state.start(id = "c", index = 0)
        state.finish()
        assertTrue(state.consumeSuppressedClick("c"))
    }
}
