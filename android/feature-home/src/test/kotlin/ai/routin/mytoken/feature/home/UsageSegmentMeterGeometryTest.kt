package ai.routin.mytoken.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 锁定与 macOS 一致的 12 格刻度条部分填充几何。 */
class UsageSegmentMeterGeometryTest {
    private val delta = 0.0001f

    private data class Case(
        val percent: Float,
        val fullSegments: Int,
        val partialFraction: Float,
        val trackSegments: Int,
    )

    @Test
    fun `前N格全亮最后一格按比例填充`() {
        val cases = listOf(
            // percent, 全亮格数, 部分格比例, 轨道色格数
            Case(0f, 0, 0f, 12),
            Case(0.1f, 0, 0.083f, 11),
            Case(0.5f, 0, 0.083f, 11),
            Case(3f, 0, 0.36f, 11),
            Case(37f, 4, 0.44f, 7),
            Case(79.6f, 9, 0.552f, 2),
            Case(99.9f, 11, 0.988f, 0),
            Case(100f, 12, 0f, 0),
        )
        cases.forEach { case ->
            val fill = UsageSegmentMeterGeometry.fill(case.percent)
            assertEquals("full @ ${case.percent}%", case.fullSegments, fill.fullSegments)
            assertEquals(
                "partial @ ${case.percent}%",
                case.partialFraction,
                fill.partialFraction,
                delta,
            )
            assertEquals("track @ ${case.percent}%", case.trackSegments, fill.trackSegments)
        }
    }

    @Test
    fun `最小八点三百分比部分格的生效边界`() {
        // frac < 8.3% 时抬到 8.3%；边界约在 percent = 0.6917。
        assertEquals(
            UsageSegmentMeterGeometry.minimumPartialFraction,
            UsageSegmentMeterGeometry.fill(0.69f).partialFraction,
            delta,
        )
        assertEquals(0.084f, UsageSegmentMeterGeometry.fill(0.7f).partialFraction, delta)

        // 最后一格（full = 11）同样适用最小填充。
        val lastSegmentMin = UsageSegmentMeterGeometry.fill(91.8f)
        assertEquals(11, lastSegmentMin.fullSegments)
        assertEquals(0.083f, lastSegmentMin.partialFraction, delta)
        assertEquals(0.1f, UsageSegmentMeterGeometry.fill(92.5f).partialFraction, delta)
    }

    @Test
    fun `部分格比例不超过一整格`() {
        var percent = 0f
        while (percent <= 100f) {
            val fill = UsageSegmentMeterGeometry.fill(percent)
            assertTrue("partial @ $percent", fill.partialFraction in 0f..1f)
            assertTrue("full @ $percent", fill.fullSegments in 0..SegmentCells)
            percent += 0.7f
        }
    }

    @Test
    fun `全亮格与部分格及轨道格恰好填满十二格`() {
        var percent = 0f
        while (percent <= 100f) {
            val fill = UsageSegmentMeterGeometry.fill(percent)
            val occupied = fill.fullSegments + if (fill.hasPartialSegment) 1 else 0
            assertEquals("total @ $percent", SegmentCells, occupied + fill.trackSegments)
            percent += 0.7f
        }
    }

    @Test
    fun `满格无部分格也无轨道格`() {
        val full = UsageSegmentMeterGeometry.fill(100f)
        assertEquals(12, full.fullSegments)
        assertEquals(0f, full.partialFraction, delta)
        assertEquals(0, full.trackSegments)

        val over = UsageSegmentMeterGeometry.fill(150f)
        assertEquals(12, over.fullSegments)
        assertEquals(0f, over.partialFraction, delta)
        assertEquals(0, over.trackSegments)
    }

    @Test
    fun `非法值与负数不点亮`() {
        val percents = listOf<Float?>(null, Float.NaN, Float.POSITIVE_INFINITY, -5f)
        percents.forEach { percent ->
            val fill = UsageSegmentMeterGeometry.fill(percent)
            assertEquals("full @ $percent", 0, fill.fullSegments)
            assertEquals("partial @ $percent", 0f, fill.partialFraction, delta)
            assertEquals("track @ $percent", 12, fill.trackSegments)
        }
    }
}
