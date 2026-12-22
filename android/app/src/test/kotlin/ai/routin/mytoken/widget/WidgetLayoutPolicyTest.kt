package ai.routin.mytoken.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetLayoutPolicyTest {

    @Test
    fun `common launcher cells map to the four size tiers`() {
        // 1x1 / 1x2 竖条
        assertEquals(WidgetSizeKind.Compact, WidgetLayoutPolicy.kindFor(110, 110))
        // 2x1 / 3x1 / 4x1 横条
        assertEquals(WidgetSizeKind.Wide, WidgetLayoutPolicy.kindFor(180, 110))
        assertEquals(WidgetSizeKind.Wide, WidgetLayoutPolicy.kindFor(250, 110))
        assertEquals(WidgetSizeKind.Wide, WidgetLayoutPolicy.kindFor(320, 110))
        // 2x2 / 2x3 / 3x3
        assertEquals(WidgetSizeKind.Standard, WidgetLayoutPolicy.kindFor(180, 180))
        assertEquals(WidgetSizeKind.Standard, WidgetLayoutPolicy.kindFor(250, 180))
        assertEquals(WidgetSizeKind.Standard, WidgetLayoutPolicy.kindFor(250, 250))
        // 4x2 / 4x4
        assertEquals(WidgetSizeKind.Expanded, WidgetLayoutPolicy.kindFor(320, 180))
        assertEquals(WidgetSizeKind.Expanded, WidgetLayoutPolicy.kindFor(320, 250))
        assertEquals(WidgetSizeKind.Expanded, WidgetLayoutPolicy.kindFor(320, 320))
    }

    @Test
    fun `tier boundaries are stable`() {
        assertEquals(WidgetSizeKind.Compact, WidgetLayoutPolicy.kindFor(179, 180))
        assertEquals(WidgetSizeKind.Compact, WidgetLayoutPolicy.kindFor(179, 109))
        assertEquals(WidgetSizeKind.Compact, WidgetLayoutPolicy.kindFor(320, 109))
        assertEquals(WidgetSizeKind.Compact, WidgetLayoutPolicy.kindFor(180, 109))
        assertEquals(WidgetSizeKind.Wide, WidgetLayoutPolicy.kindFor(180, 110))
        assertEquals(WidgetSizeKind.Wide, WidgetLayoutPolicy.kindFor(180, 149))
        assertEquals(WidgetSizeKind.Wide, WidgetLayoutPolicy.kindFor(320, 149))
        assertEquals(WidgetSizeKind.Standard, WidgetLayoutPolicy.kindFor(180, 150))
        assertEquals(WidgetSizeKind.Standard, WidgetLayoutPolicy.kindFor(279, 180))
        assertEquals(WidgetSizeKind.Standard, WidgetLayoutPolicy.kindFor(280, 179))
        assertEquals(WidgetSizeKind.Expanded, WidgetLayoutPolicy.kindFor(280, 180))
        assertEquals(WidgetSizeKind.Expanded, WidgetLayoutPolicy.kindFor(300, 250))
    }

    @Test
    fun `responsive sizes cover every tier`() {
        val kinds = WidgetLayoutPolicy.responsiveSizeDps.map { (width, height) ->
            WidgetLayoutPolicy.kindFor(width, height)
        }.toSet()
        assertEquals(WidgetSizeKind.entries.toSet(), kinds)
        assertTrue(WidgetLayoutPolicy.responsiveSizeDps.contains(110 to 110))
        assertTrue(WidgetLayoutPolicy.responsiveSizeDps.contains(320 to 180))
        assertTrue(WidgetLayoutPolicy.responsiveSizeDps.contains(320 to 320))
    }

    @Test
    fun `layout spec varies by size instead of scaling`() {
        val compact = WidgetLayoutPolicy.specFor(WidgetSizeKind.Compact)
        val wide = WidgetLayoutPolicy.specFor(WidgetSizeKind.Wide)
        val standard = WidgetLayoutPolicy.specFor(WidgetSizeKind.Standard)
        val expanded = WidgetLayoutPolicy.specFor(WidgetSizeKind.Expanded)

        assertEquals(1, compact.maxMetrics)
        assertEquals(1, compact.maxOverviewEntries)
        assertEquals(1, wide.maxMetrics)
        assertEquals(2, wide.maxOverviewEntries)
        assertEquals(3, standard.maxMetrics)
        assertEquals(2, standard.maxOverviewEntries)
        assertEquals(3, expanded.maxMetrics)
        assertEquals(4, expanded.maxOverviewEntries)
        assertTrue(expanded.ringSizeDp > standard.ringSizeDp)
        assertTrue(standard.ringSizeDp > wide.ringSizeDp)
        assertTrue(expanded.primaryValueFontSp > standard.primaryValueFontSp)
        assertTrue(standard.primaryValueFontSp > wide.primaryValueFontSp)
    }

    @Test
    fun `overview capacity follows the size tier`() {
        assertEquals(1, WidgetSizeKind.Compact.overviewCapacity())
        assertEquals(2, WidgetSizeKind.Wide.overviewCapacity())
        assertEquals(2, WidgetSizeKind.Standard.overviewCapacity())
        assertEquals(4, WidgetSizeKind.Expanded.overviewCapacity())
    }

    @Test
    fun `all text roles use single line and ellipsize labels`() {
        for (role in WidgetTextRole.entries) {
            assertEquals(1, WidgetTextLayoutPolicy.lineLimit(role))
        }
        assertTrue(WidgetTextLayoutPolicy.usesEllipsis(WidgetTextRole.CredentialName))
        assertTrue(WidgetTextLayoutPolicy.usesEllipsis(WidgetTextRole.MetricLabel))
        assertFalse(WidgetTextLayoutPolicy.usesEllipsis(WidgetTextRole.MetricValue))
    }
}
