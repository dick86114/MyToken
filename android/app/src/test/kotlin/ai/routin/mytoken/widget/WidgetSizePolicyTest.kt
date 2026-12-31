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
    fun `credential bar style default is segmented and adaptive narrow spec keeps chunky cells`() {
        // 第三轮：默认切换为窄格自适应粗刻度（SegmentedAdaptive），不再是连续粗条。
        assertEquals(WidgetSizePolicy.CredentialBarStyle.SegmentedAdaptive, WidgetSizePolicy.CREDENTIAL_BAR_STYLE_DEFAULT)

        // Segmented（PR #163 规则）：宽排 12 段，Card 次排 56dp / 最小宽次排 37dp 退回连续条。
        fun spec(style: WidgetSizePolicy.CredentialBarStyle, width: Float, cells: Int = 12, gap: Float = 2f, thr: Float = 5.4f) =
            WidgetSizePolicy.credentialBarSpec(style, width, cells, gap, thr)
        val wide = spec(WidgetSizePolicy.CredentialBarStyle.Segmented, 272f)
        assertTrue(wide.segmented)
        assertEquals(12, wide.cells)
        assertEquals(2f, wide.gapDp, 0.001f)
        assertTrue("272dp 主排格宽 ≥ 20dp", wide.cellWidthDp(272f) >= 20f)
        assertTrue("Card 最小宽 82dp：w/c=6.83 ≥ 5.4 仍画 12 段", spec(WidgetSizePolicy.CredentialBarStyle.Segmented, 82f).segmented)
        assertEquals("Card 最小宽 82dp 实际格宽", 5.0f, spec(WidgetSizePolicy.CredentialBarStyle.Segmented, 82f).cellWidthDp(82f), 0.01f)
        assertFalse("Card 次排 56dp 退回连续条", spec(WidgetSizePolicy.CredentialBarStyle.Segmented, 56f, gap = 1.5f).segmented)
        assertFalse("Card 最小宽次排 37dp 退回连续条", spec(WidgetSizePolicy.CredentialBarStyle.Segmented, 37f, gap = 1.5f).segmented)
        assertTrue("Micro 50dp / 10 格 保留 10 段", spec(WidgetSizePolicy.CredentialBarStyle.Segmented, 50f, cells = 10, gap = 1.4f, thr = 4.8f).segmented)

        // SegmentedAdaptive：宽排规格与 Segmented 相同；窄排收窄格距并减格，每格 ≥ 4.8dp。
        assertEquals(wide, spec(WidgetSizePolicy.CredentialBarStyle.SegmentedAdaptive, 272f))
        listOf(
            Triple(82f, 12, 2f), Triple(56f, 12, 1.5f), Triple(37f, 12, 1.5f), Triple(50f, 10, 1.4f),
        ).forEach { (width, cells, gap) ->
            val adaptive = spec(WidgetSizePolicy.CredentialBarStyle.SegmentedAdaptive, width, cells, gap)
            assertTrue("adaptive $width dp stays segmented", adaptive.segmented)
            assertTrue("adaptive $width dp cell ≥ 4.8dp (${adaptive.cellWidthDp(width)})", adaptive.cellWidthDp(width) >= WidgetSizePolicy.ADAPTIVE_MIN_SEGMENT_CELL_DP - 0.01f)
            assertTrue("adaptive $width dp cells ≥ 4", adaptive.cells >= WidgetSizePolicy.ADAPTIVE_MIN_SEGMENT_CELLS)
            assertTrue("adaptive $width dp cells ≤ original", adaptive.cells <= cells)
            assertTrue("adaptive $width dp gap ≤ original", adaptive.gapDp <= gap)
        }
        val cardSecondary = spec(WidgetSizePolicy.CredentialBarStyle.SegmentedAdaptive, 56f, 12, 1.5f)
        assertEquals(9, cardSecondary.cells)
        assertEquals(1f, cardSecondary.gapDp, 0.001f)
        val cardMinSecondary = spec(WidgetSizePolicy.CredentialBarStyle.SegmentedAdaptive, 37f, 12, 1.5f)
        assertEquals(6, cardMinSecondary.cells)
        assertEquals(5.33f, cardMinSecondary.cellWidthDp(37f), 0.01f)
        val micro = spec(WidgetSizePolicy.CredentialBarStyle.SegmentedAdaptive, 50f, 10, 1.4f)
        assertEquals(8, micro.cells)
        assertEquals(5.375f, micro.cellWidthDp(50f), 0.01f)

        // 默认样式（SegmentedAdaptive）各档实际格数/格距/每格宽（主人拍板：宽排 12/10 格不变，窄排减格保持粗刻度）。
        data class Exp(val tier: WidgetTier, val width: Int, val mainCells: Int, val mainGap: Float, val secSegmented: Boolean, val secCells: Int, val secGap: Float)
        val tierExpect = listOf(
            Exp(WidgetTier.Grid4, 300, 12, 2f, true, 12, 1.5f),
            Exp(WidgetTier.Grid2, 300, 12, 2f, true, 12, 1.5f),
            Exp(WidgetTier.Strip, 300, 12, 2f, true, 12, 1.5f),
            Exp(WidgetTier.Card, 148, 12, 2f, true, 9, 1f),
            Exp(WidgetTier.Card, 110, 12, 2f, true, 6, 1f),
            Exp(WidgetTier.Micro, 70, 8, 1f, false, 0, 0f),
        )
        tierExpect.forEach { exp ->
            val main = WidgetSizePolicy.credentialMainBarSpec(WidgetSizePolicy.CREDENTIAL_BAR_STYLE_DEFAULT, exp.tier, exp.width)
            assertTrue("${exp.tier} ${exp.width} default main segmented", main.segmented)
            assertEquals("${exp.tier} ${exp.width} default main cells", exp.mainCells, main.cells)
            assertEquals("${exp.tier} ${exp.width} default main gap", exp.mainGap, main.gapDp, 0.001f)
            assertTrue("${exp.tier} ${exp.width} default main cell ≥ 4.8dp", main.cellWidthDp(if (exp.tier == WidgetTier.Micro) WidgetSizePolicy.MICRO_BAR_WIDTH_DP else WidgetSizePolicy.credentialMainDotsWidthDp(exp.tier, exp.width)) >= 4.8f - 0.01f)
            if (exp.tier != WidgetTier.Micro) {
                val sec = WidgetSizePolicy.credentialSecondaryBarSpec(WidgetSizePolicy.CREDENTIAL_BAR_STYLE_DEFAULT, exp.tier, exp.width)
                assertTrue("${exp.tier} ${exp.width} default secondary segmented", sec.segmented == exp.secSegmented)
                assertEquals("${exp.tier} ${exp.width} default secondary cells", exp.secCells, sec.cells)
                assertEquals("${exp.tier} ${exp.width} default secondary gap", exp.secGap, sec.gapDp, 0.001f)
                assertTrue("${exp.tier} ${exp.width} default secondary cell ≥ 4.8dp", sec.cellWidthDp(WidgetSizePolicy.credentialSecondaryDotsWidthDp(exp.tier, exp.width)) >= 4.8f - 0.01f)
            }
        }
        // 极端窄条（合成尺寸）低于可读下限时退回连续条。
        assertFalse(spec(WidgetSizePolicy.CredentialBarStyle.SegmentedAdaptive, 15f, 12, 1.5f).segmented)
        // Continuous 永远连续。
        assertFalse(spec(WidgetSizePolicy.CredentialBarStyle.Continuous, 272f).segmented)
    }

    @Test
    fun `tier radii match design 22 with micro 18`() {
        WidgetTier.entries.filter { it != WidgetTier.Micro }.forEach {
            assertEquals(22, it.radiusDp)
        }
        assertEquals(18, WidgetTier.Micro.radiusDp)
    }
}
