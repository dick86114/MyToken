package ai.routin.mytoken.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetSizePolicyTest {

    @Test
    fun `thresholds map common launcher cells to five tiers`() {
        assertEquals(WidgetTier.Micro, WidgetSizePolicy.tierFor(70, 70))
        assertEquals(WidgetTier.Micro, WidgetSizePolicy.tierFor(109, 300))
        assertEquals(WidgetTier.Micro, WidgetSizePolicy.tierFor(90, 90))
        assertEquals(WidgetTier.Strip, WidgetSizePolicy.tierFor(180, 110))
        assertEquals(WidgetTier.Strip, WidgetSizePolicy.tierFor(300, 80))
        assertEquals(WidgetTier.Strip, WidgetSizePolicy.tierFor(180, 129))
        assertEquals(WidgetTier.Strip, WidgetSizePolicy.tierFor(300, 129))
        assertEquals(WidgetTier.Card, WidgetSizePolicy.tierFor(110, 110))
        assertEquals(WidgetTier.Card, WidgetSizePolicy.tierFor(148, 148))
        assertEquals(WidgetTier.Card, WidgetSizePolicy.tierFor(180, 130))
        assertEquals(WidgetTier.Card, WidgetSizePolicy.tierFor(250, 250))
        assertEquals(WidgetTier.Card, WidgetSizePolicy.tierFor(279, 180))
        assertEquals(WidgetTier.Card, WidgetSizePolicy.tierFor(279, 300))
        assertEquals(WidgetTier.Grid2, WidgetSizePolicy.tierFor(280, 130))
        assertEquals(WidgetTier.Grid2, WidgetSizePolicy.tierFor(300, 148))
        assertEquals(WidgetTier.Grid2, WidgetSizePolicy.tierFor(300, 199))
        assertEquals(WidgetTier.Grid4, WidgetSizePolicy.tierFor(280, 200))
        assertEquals(WidgetTier.Grid4, WidgetSizePolicy.tierFor(300, 300))
    }

    @Test
    fun `missing dimensions fall back to default tier per widget kind`() {
        assertEquals(WidgetTier.Card, WidgetSizePolicy.tierFor(0, 0, WidgetKind.Credential))
        assertEquals(WidgetTier.Grid2, WidgetSizePolicy.tierFor(0, 0, WidgetKind.Overview))
        assertEquals(WidgetTier.Micro, WidgetSizePolicy.tierFor(70, 70, WidgetKind.Overview))
    }

    @Test
    fun `overview capacity matches design 1 2 2 4 6`() {
        assertEquals(1, WidgetSizePolicy.overviewCapacity(WidgetTier.Micro, 1f))
        assertEquals(2, WidgetSizePolicy.overviewCapacity(WidgetTier.Strip, 1f))
        assertEquals(2, WidgetSizePolicy.overviewCapacity(WidgetTier.Card, 1f))
        assertEquals(4, WidgetSizePolicy.overviewCapacity(WidgetTier.Grid2, 1f))
        assertEquals(6, WidgetSizePolicy.overviewCapacity(WidgetTier.Grid4, 1f))
    }

    @Test
    fun `large font scale reduces capacity and columns`() {
        assertEquals(1, WidgetSizePolicy.overviewCapacity(WidgetTier.Card, 1.5f))
        assertEquals(1, WidgetSizePolicy.overviewCapacity(WidgetTier.Strip, 1.5f))
        assertEquals(2, WidgetSizePolicy.overviewCapacity(WidgetTier.Grid2, 1.6f))
        assertEquals(4, WidgetSizePolicy.overviewCapacity(WidgetTier.Grid4, 1.5f))
        assertEquals(2, WidgetSizePolicy.maxOverviewCells(WidgetTier.Grid2, 1.3f))
        assertEquals(3, WidgetSizePolicy.maxOverviewCells(WidgetTier.Grid2, 1.29f))
        assertEquals(1, WidgetSizePolicy.grid2SecondaryColumns(1.3f))
        assertEquals(2, WidgetSizePolicy.grid2SecondaryColumns(1.29f))
        assertEquals(1, WidgetSizePolicy.grid2SecondaryColumns(1.4f))
    }

    @Test
    fun `tier radii match design 22 with micro 18`() {
        WidgetTier.entries.filter { it != WidgetTier.Micro }.forEach {
            assertEquals(22, it.radiusDp)
        }
        assertEquals(18, WidgetTier.Micro.radiusDp)
    }
}
