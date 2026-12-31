package ai.routin.mytoken.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    fun `canonical period order is clock week calendar flame text`() {
        val ordered = listOf(
            WidgetPeriodKind.Text,
            WidgetPeriodKind.Flame,
            WidgetPeriodKind.Calendar,
            WidgetPeriodKind.Week,
            WidgetPeriodKind.Clock,
        ).map { kind ->
            WidgetMetricData(id = kind.name, label = kind.name, fullName = kind.name, period = kind, percent = 10, severity = WidgetMetricSeverity.Normal, resetAtEpochMs = null)
        }
        assertEquals(
            listOf(WidgetPeriodKind.Clock, WidgetPeriodKind.Week, WidgetPeriodKind.Calendar, WidgetPeriodKind.Flame, WidgetPeriodKind.Text),
            WidgetSizePolicy.sortedByPeriod(ordered).map { it.period },
        )
        assertEquals(0, WidgetSizePolicy.periodRank(WidgetPeriodKind.Clock))
        assertEquals(4, WidgetSizePolicy.periodRank(WidgetPeriodKind.Text))
    }

    @Test
    fun `overview plan always fits all items without dropping any`() {
        val widths = listOf(300, 280, 250, 200, 180, 148, 110, 90)
        val heights = listOf(300, 200, 148, 130, 110, 80, 60)
        val scales = listOf(1f, 1.3f, 1.5f, 2.0f)
        listOf(1, 2, 4, 6, 8).forEach { count ->
            widths.forEach { w ->
                heights.forEach { h ->
                    scales.forEach { fs ->
                        val plan = WidgetSizePolicy.overviewPlan(count, w, h, fs)
                        assertTrue("plan $count x$w x$h fs=$fs", plan.rows * plan.columns >= count)
                    }
                }
            }
        }
    }

    @Test
    fun `overview plan picks comfortable columns and compresses with height`() {
        // 300×300 8 项：Room 3 列×3 行或 2 列×4 行均可；高度降到 110 时压缩到 Compact 且列数增加。
        val tall = WidgetSizePolicy.overviewPlan(8, 300, 300, 1f)
        val short = WidgetSizePolicy.overviewPlan(8, 300, 110, 1f)
        assertTrue(tall.rows * tall.columns >= 8)
        assertTrue(short.rows * short.columns >= 8)
        assertTrue("short height should be compressed or denser", short.mode == OverviewMode.Compact || short.columns >= tall.columns)
        assertTrue("short pct not larger than tall", short.pctDp <= tall.pctDp + 0.01f)
        // 宽度 < 110 走 Micro 兜底。
        assertEquals(OverviewMode.Micro, WidgetSizePolicy.overviewPlan(3, 70, 70, 1f).mode)
    }

    @Test
    fun `credential main percentage only card is 2sp smaller and shared constants`() {
        // 第二轮：logo 放大到 24dp（Micro 16dp）、别名 14.5sp、粗进度条主 8dp / 次 6dp。
        assertEquals(24f, WidgetSizePolicy.CREDENTIAL_LOGO_DP, 0.01f)
        assertEquals(16f, WidgetSizePolicy.MICRO_LOGO_DP, 0.01f)
        assertEquals(14.5f, WidgetSizePolicy.CREDENTIAL_ALIAS_SP, 0.01f)
        assertEquals(8f, WidgetSizePolicy.CREDENTIAL_MAIN_BAR_HEIGHT_DP, 0.01f)
        assertEquals(6f, WidgetSizePolicy.CREDENTIAL_SECONDARY_BAR_HEIGHT_DP, 0.01f)
        assertEquals(6f, WidgetSizePolicy.MICRO_BAR_HEIGHT_DP, 0.01f)
        assertEquals(22f, WidgetSizePolicy.CREDENTIAL_MAIN_PCT_SP, 0.01f)
        assertEquals(20f, WidgetSizePolicy.credentialMainPctSp(WidgetTier.Card), 0.01f)
        assertEquals(22f, WidgetSizePolicy.credentialMainPctSp(WidgetTier.Grid4), 0.01f)
        assertEquals(22f, WidgetSizePolicy.credentialMainPctSp(WidgetTier.Grid2), 0.01f)
        assertEquals(22f, WidgetSizePolicy.credentialMainPctSp(WidgetTier.Strip), 0.01f)
        assertEquals(22f, WidgetSizePolicy.credentialMainPctSp(WidgetTier.Micro), 0.01f)
    }

    @Test
    fun `credential secondary hides only for strip at large font or below real min height`() {
        assertTrue(WidgetSizePolicy.credentialSecondaryVisible(WidgetTier.Grid4, 2.0f))
        assertTrue(WidgetSizePolicy.credentialSecondaryVisible(WidgetTier.Grid2, 2.0f))
        assertTrue(WidgetSizePolicy.credentialSecondaryVisible(WidgetTier.Card, 2.0f))
        assertTrue(WidgetSizePolicy.credentialSecondaryVisible(WidgetTier.Grid4, 2.0f, 110))
        assertFalse(WidgetSizePolicy.credentialSecondaryVisible(WidgetTier.Micro, 1.0f))
        // Strip 80dp 设计画布（低于真机 minHeight 110dp）：只保留主排；真机 110–129dp 完整显示。
        assertFalse(WidgetSizePolicy.credentialSecondaryVisible(WidgetTier.Strip, 1.0f))
        assertFalse(WidgetSizePolicy.credentialSecondaryVisible(WidgetTier.Strip, 1.0f, 80))
        assertFalse(WidgetSizePolicy.credentialSecondaryVisible(WidgetTier.Strip, 1.0f, WidgetSizePolicy.STRIP_SECONDARY_MIN_HEIGHT_DP - 1))
        assertTrue(WidgetSizePolicy.credentialSecondaryVisible(WidgetTier.Strip, 1.0f, WidgetSizePolicy.STRIP_SECONDARY_MIN_HEIGHT_DP))
        assertTrue(WidgetSizePolicy.credentialSecondaryVisible(WidgetTier.Strip, 1.0f, 110))
        assertFalse(WidgetSizePolicy.credentialSecondaryVisible(WidgetTier.Strip, 1.3f, 110))
        assertFalse(WidgetSizePolicy.credentialSecondaryVisible(WidgetTier.Strip, 1.1f, 110))
        assertEquals(1, WidgetSizePolicy.credentialMaxMetrics(WidgetTier.Micro, 1.0f))
        assertEquals(3, WidgetSizePolicy.credentialMaxMetrics(WidgetTier.Card, 2.0f))
        assertEquals(1, WidgetSizePolicy.credentialMaxMetrics(WidgetTier.Strip, 1.0f, 80))
        assertEquals(3, WidgetSizePolicy.credentialMaxMetrics(WidgetTier.Strip, 1.0f, 110))
    }

    @Test
    fun `tier radii match design 22 with micro 18`() {
        WidgetTier.entries.filter { it != WidgetTier.Micro }.forEach {
            assertEquals(22, it.radiusDp)
        }
        assertEquals(18, WidgetTier.Micro.radiusDp)
    }
}
