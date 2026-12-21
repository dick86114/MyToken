package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.model.UsageMetricUnit
import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.domain.usage.RefreshStatus
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeDragReorderTest {

    @Test
    fun `dragTargetIndex keeps start index without movement`() {
        assertEquals(1, dragTargetIndex(fromIndex = 1, dragOffsetY = 0f, itemHeightPx = 100f, itemCount = 5))
    }

    @Test
    fun `dragTargetIndex moves down once past half a slot`() {
        assertEquals(1, dragTargetIndex(1, 49.9f, 100f, 5))
        assertEquals(2, dragTargetIndex(1, 50f, 100f, 5))
        assertEquals(2, dragTargetIndex(1, 149f, 100f, 5))
        assertEquals(3, dragTargetIndex(1, 150f, 100f, 5))
    }

    @Test
    fun `dragTargetIndex moves up once past half a slot`() {
        assertEquals(1, dragTargetIndex(1, -49.9f, 100f, 5))
        assertEquals(0, dragTargetIndex(1, -50f, 100f, 5))
        assertEquals(0, dragTargetIndex(1, -149f, 100f, 5))
    }

    @Test
    fun `dragTargetIndex handles multiple slots in one gesture`() {
        assertEquals(3, dragTargetIndex(fromIndex = 0, dragOffsetY = 250f, itemHeightPx = 100f, itemCount = 5))
        assertEquals(1, dragTargetIndex(fromIndex = 4, dragOffsetY = -250f, itemHeightPx = 100f, itemCount = 5))
    }

    @Test
    fun `dragTargetIndex clamps to list bounds`() {
        assertEquals(0, dragTargetIndex(0, -1_000f, 100f, 5))
        assertEquals(0, dragTargetIndex(2, -1_000f, 100f, 5))
        assertEquals(4, dragTargetIndex(4, 1_000f, 100f, 5))
        assertEquals(4, dragTargetIndex(1, 1_000f, 100f, 5))
    }

    @Test
    fun `dragTargetIndex returns zero for an empty list`() {
        assertEquals(0, dragTargetIndex(0, 100f, 100f, 0))
        assertEquals(0, dragTargetIndex(3, 100f, 100f, 0))
    }

    @Test
    fun `dragTargetIndex never moves a single card`() {
        assertEquals(0, dragTargetIndex(0, 300f, 100f, 1))
        assertEquals(0, dragTargetIndex(0, -300f, 100f, 1))
    }

    @Test
    fun `dragTargetIndex keeps start index for invalid geometry or offset`() {
        assertEquals(2, dragTargetIndex(2, 150f, 0f, 5))
        assertEquals(2, dragTargetIndex(2, 150f, -100f, 5))
        assertEquals(2, dragTargetIndex(2, Float.NaN, 100f, 5))
        assertEquals(2, dragTargetIndex(2, Float.POSITIVE_INFINITY, 100f, 5))
    }

    @Test
    fun `dragTargetIndex clamps out of range start index`() {
        assertEquals(0, dragTargetIndex(-2, 0f, 100f, 4))
        assertEquals(3, dragTargetIndex(10, 0f, 100f, 4))
    }

    @Test
    fun `dragShiftSlot moves cards between origin and target out of the way`() {
        // Dragging card 0 down to 2: cards 1 and 2 shift up one slot.
        assertEquals(0, dragShiftSlot(fromIndex = 0, targetIndex = 2, index = 0))
        assertEquals(-1, dragShiftSlot(0, 2, 1))
        assertEquals(-1, dragShiftSlot(0, 2, 2))
        assertEquals(0, dragShiftSlot(0, 2, 3))

        // Dragging card 3 up to 1: cards 1 and 2 shift down one slot.
        assertEquals(0, dragShiftSlot(3, 1, 0))
        assertEquals(1, dragShiftSlot(3, 1, 1))
        assertEquals(1, dragShiftSlot(3, 1, 2))
        assertEquals(0, dragShiftSlot(3, 1, 3))
    }

    @Test
    fun `dragShiftSlot is zero when target equals origin`() {
        (0..3).forEach { index ->
            assertEquals(0, dragShiftSlot(fromIndex = 1, targetIndex = 1, index = index))
        }
    }

    @Test
    fun `mapDragMoveToFullOrder maps unfiltered move directly`() {
        val visible = listOf("a", "b", "c")
        val all = listOf("a", "b", "c")
        assertEquals(0 to 2, mapDragMoveToFullOrder(visible, all, 0, 2))
        assertEquals(2 to 0, mapDragMoveToFullOrder(visible, all, 2, 0))
    }

    @Test
    fun `mapDragMoveToFullOrder maps filtered move onto global slots`() {
        // Only Routin cards are visible: a (global 0), c (global 2), e (global 4).
        val all = listOf("a", "b", "c", "d", "e")
        val visible = listOf("a", "c", "e")
        assertEquals(0 to 2, mapDragMoveToFullOrder(visible, all, 0, 1))
        assertEquals(4 to 0, mapDragMoveToFullOrder(visible, all, 2, 0))
        assertEquals(2 to 4, mapDragMoveToFullOrder(visible, all, 1, 2))
    }

    @Test
    fun `mapDragMoveToFullOrder rejects no-op and invalid indices`() {
        val all = listOf("a", "b", "c")
        val visible = listOf("a", "c")
        assertNull(mapDragMoveToFullOrder(visible, all, 0, 0))
        assertNull(mapDragMoveToFullOrder(visible, all, -1, 1))
        assertNull(mapDragMoveToFullOrder(visible, all, 0, 2))
        assertNull(mapDragMoveToFullOrder(visible, listOf("a", "b"), 0, 1))
    }

    @Test
    fun `isHomeCardDraggable requires at least two cards`() {
        val ready = dragTestCard(status = RefreshStatus.Ready, snapshot = null)
        assertFalse(isHomeCardDraggable(ready, cardCount = 0))
        assertFalse(isHomeCardDraggable(ready, cardCount = 1))
        assertTrue(isHomeCardDraggable(ready, cardCount = 2))
    }

    @Test
    fun `isHomeCardDraggable rejects first-load skeleton cards`() {
        val skeleton = dragTestCard(status = RefreshStatus.Loading, snapshot = null)
        val emptySnapshot = dragTestCard(
            status = RefreshStatus.Loading,
            snapshot = UsageSnapshot(UUID.randomUUID(), Instant.EPOCH, emptyList()),
        )
        assertFalse(isHomeCardDraggable(skeleton, cardCount = 3))
        assertFalse(isHomeCardDraggable(emptySnapshot, cardCount = 3))
    }

    @Test
    fun `isHomeCardDraggable allows refreshing cards that still show cached metrics`() {
        val credentialId = UUID.randomUUID()
        val snapshot = UsageSnapshot(
            credentialId = credentialId,
            fetchedAt = Instant.EPOCH,
            metrics = listOf(
                UsageMetric(
                    id = "balance",
                    label = "余额",
                    value = BigDecimal.TEN,
                    unit = UsageMetricUnit.Currency,
                    presentation = UsageMetricPresentation.Balance,
                    semantic = UsageMetricSemantic.Balance,
                    currencyCode = "CNY",
                    healthState = UsageMetricHealthState.Normal,
                ),
            ),
        )
        val refreshing = dragTestCard(
            status = RefreshStatus.Loading,
            snapshot = snapshot,
            credentialId = credentialId,
        )
        assertTrue(isHomeCardDraggable(refreshing, cardCount = 2))
    }

    @Test
    fun `HomeDragState tracks drag offset target and shift`() {
        val state = HomeDragState()
        state.start(id = "a", index = 0, slotHeightPx = 100f)
        assertTrue(state.isDragging)
        assertEquals("a", state.draggingId)
        assertEquals(0, state.targetIndex)
        assertEquals(0f, state.shiftFor(1), 0.001f)

        state.drag(deltaY = 60f, itemCount = 3)
        assertEquals(60f, state.dragOffsetY, 0.001f)
        assertEquals(1, state.targetIndex)
        assertEquals(-100f, state.shiftFor(1), 0.001f)
        assertEquals(0f, state.shiftFor(2), 0.001f)
        assertEquals(0f, state.shiftFor(0), 0.001f)

        val move = state.finish()
        assertEquals(0 to 1, move)
        assertFalse(state.isDragging)
        assertEquals(0f, state.shiftFor(1), 0.001f)
        assertNull(state.finish())
    }

    @Test
    fun `HomeDragState cancel discards the pending move`() {
        val state = HomeDragState()
        state.start(id = "b", index = 2, slotHeightPx = 100f)
        state.drag(deltaY = -160f, itemCount = 4)
        assertEquals(0, state.targetIndex)

        state.cancel()

        assertFalse(state.isDragging)
        assertNull(state.finish())
        assertEquals(0f, state.shiftFor(1), 0.001f)
    }

    @Test
    fun `HomeDragState click suppression consumes only the matching card once`() {
        val state = HomeDragState()
        state.suppressClick("a")

        assertFalse(state.consumeSuppressedClick("b"))
        assertTrue(state.consumeSuppressedClick("a"))
        assertFalse(state.consumeSuppressedClick("a"))

        state.suppressClick("b")
        state.clearSuppressedClick("b")
        assertFalse(state.consumeSuppressedClick("b"))
    }

    private fun dragTestCard(
        status: RefreshStatus,
        snapshot: UsageSnapshot?,
        credentialId: UUID = UUID.randomUUID(),
    ): CredentialCardUi = CredentialCardUi(
        credential = Credential(
            id = credentialId,
            providerId = ProviderId.Routin,
            credentialKind = CredentialKind.ApiKey,
            name = "Card",
            isEnabled = true,
            sortOrder = 0,
        ),
        status = status,
        snapshot = snapshot,
        isStale = false,
        error = null,
        freshness = Freshness(FreshnessLevel.JUST_NOW, "刚刚更新"),
    )
}
