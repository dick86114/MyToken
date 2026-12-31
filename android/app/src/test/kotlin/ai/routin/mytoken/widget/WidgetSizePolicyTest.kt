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
    fun `overview plan follows direction F stack stack2 tall dense chain`() {
        // 方向 F 档位参照表（300dp 固定宽 · 8 项 · fontScale 1.0，与设计稿 direction-f TRUTH 表一致）。
        val grid4 = WidgetSizePolicy.overviewPlan(8, 300, 300, 1f)
        assertEquals(OverviewProfile.Stack, grid4.profile)
        assertEquals(1, grid4.columns)
        assertEquals(8, grid4.rows)
        assertEquals(0.76f, grid4.scale, 0.001f)
        assertTrue("300×300 单列轨道条目高约 29dp，实际 ${grid4.itemHeightDp}", grid4.itemHeightDp in 27f..31f)
        assertEquals(12, grid4.barCells)
        assertTrue("单列轨道满宽刻度 258dp 内容宽", grid4.contentWidthDp in 255f..272f)

        // 300×200：stack2 2 列 × 4 行 ×1.0（设计稿 TRUTH 表 132×38.5dp，12 格）。
        val h200 = WidgetSizePolicy.overviewPlan(8, 300, 200, 1f)
        assertEquals(OverviewProfile.Stack2, h200.profile)
        assertTrue("300×200 stack2 2×4：${h200.columns}×${h200.rows}", h200.columns == 2 && h200.rows == 4)
        assertEquals(1.0f, h200.scale, 0.001f)

        // 300×148：混排内容（含长余额）落 tall 4 列 × 2 行（设计稿 TRUTH 表 64.5×53dp，10 格）。
        val grid2 = WidgetSizePolicy.overviewPlan(8, 300, 148, 1f)
        assertEquals(OverviewProfile.Tall, grid2.profile)
        assertEquals(4, grid2.columns)
        assertEquals(2, grid2.rows)
        assertEquals(10, grid2.barCells)

        val h130 = WidgetSizePolicy.overviewPlan(8, 300, 130, 1f)
        assertEquals(OverviewProfile.Tall, h130.profile)
        assertEquals(4, h130.columns)
        assertEquals(2, h130.rows)
        assertEquals(10, h130.barCells)

        val h110 = WidgetSizePolicy.overviewPlan(8, 300, 110, 1f)
        assertEquals(OverviewProfile.Dense, h110.profile)
        assertTrue("300×110 8 项兜底 3 列 × 3 行", h110.columns == 3 && h110.rows == 3)

        val strip = WidgetSizePolicy.overviewPlan(8, 300, 80, 1f)
        assertEquals(OverviewProfile.Dense, strip.profile)
        val card = WidgetSizePolicy.overviewPlan(8, 148, 148, 1f)
        assertEquals(OverviewProfile.Dense, card.profile)
        val micro = WidgetSizePolicy.overviewPlan(8, 70, 70, 1f)
        assertEquals(OverviewProfile.Dense, micro.profile)
        assertFalse("1×1 无表头", micro.hasHeader)
        val one = WidgetSizePolicy.overviewPlan(1, 300, 300, 1f)
        assertEquals(OverviewProfile.Stack, one.profile)
        assertEquals(1, one.columns)
        val six = WidgetSizePolicy.overviewPlan(6, 300, 300, 1f)
        assertEquals(OverviewProfile.Stack, six.profile)
        assertEquals(6, six.rows)
        assertTrue("6 项 300×300 可用 ×1.0 字号", six.scale >= 1f)
        val two = WidgetSizePolicy.overviewPlan(2, 300, 148, 1f)
        assertEquals(OverviewProfile.Stack, two.profile)
        assertEquals(1, two.columns)
        assertEquals(2, two.rows)
    }

    @Test
    fun `overview plan font scale is capped at 1_3 and keeps all items equal height`() {
        // 设计稿对 fs=2.0 未做 1.3 上限；生产按既有规则封顶 1.3（大字体不溢出）。
        val capped = WidgetSizePolicy.overviewPlan(8, 300, 300, 2.0f)
        val atCap = WidgetSizePolicy.overviewPlan(8, 300, 300, 1.3f)
        assertEquals(atCap, capped)
        listOf(1f, 1.3f, 2.0f).forEach { fs ->
            val plan = WidgetSizePolicy.overviewPlan(8, 300, 148, fs)
            assertTrue(plan.itemHeightDp >= 20f)
            assertTrue("估算高度不超过画布 ${plan.estimatedHeightDp} <= 148", plan.estimatedHeightDp <= 148.5f)
            assertTrue(plan.columns >= 1 && plan.rows * plan.columns >= 8)
        }
    }

    @Test
    fun `overview bar cells follow 4_8dp minimum rule`() {
        // 格数优先 12；每格 < 4.8dp 时按 10/9/8/6/4 递减（与单凭证自适应同规则）。
        assertEquals(12, OverviewPlanBuilder.cellsFor(258f))
        assertEquals(12, OverviewPlanBuilder.cellsFor(69f))
        assertEquals(10, OverviewPlanBuilder.cellsFor(64.6f))
        assertEquals(10, OverviewPlanBuilder.cellsFor(60f))
        assertEquals(8, OverviewPlanBuilder.cellsFor(48f))
        assertEquals(6, OverviewPlanBuilder.cellsFor(36f))
        assertEquals(4, OverviewPlanBuilder.cellsFor(20f))
        assertEquals(12, WidgetSizePolicy.overviewPlan(8, 300, 300, 1f).barCells)
        // 兜底 dense 的小格按列宽自动减格（不出现细竖条）。
        val micro = WidgetSizePolicy.overviewPlan(8, 70, 70, 1f)
        assertTrue("1×1 兜底格数 ${micro.barCells} 在 4..12", micro.barCells in 4..12)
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
