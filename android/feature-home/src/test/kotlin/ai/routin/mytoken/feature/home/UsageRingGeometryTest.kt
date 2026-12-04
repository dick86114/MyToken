package ai.routin.mytoken.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 锁定与 macOS/Web 一致的聚焦环部分填充几何。 */
class UsageRingGeometryTest {
    private val delta = 0.001f

    private data class Case(
        val percent: Float,
        val fullSegments: Int,
        val partialSweep: Float,
        val trackStart: Float,
    )

    @Test
    fun `前N段全亮最后一段按比例部分填充`() {
        val cases = listOf(
            // percent, full 段数, 部分弧角度, 未点亮轨道起点
            Case(0f, 0, 0f, 137.2f),
            Case(0.1f, 0, 1.5f, 138.7f),
            Case(0.5f, 0, 1.5f, 138.7f),
            Case(3f, 0, 6.516f, 143.716f),
            Case(37f, 4, 7.964f, 235.164f),
            Case(79.6f, 9, 9.9912f, 349.6912f),
            Case(99.9f, 11, 17.8828f, 402.5828f),
            Case(100f, 12, 0f, 407.2f),
        )
        cases.forEach { case ->
            val fill = UsageRingGeometry.fill(case.percent)
            assertEquals("full @ ${case.percent}%", case.fullSegments, fill.fullSegments)
            assertEquals(
                "partial @ ${case.percent}%",
                case.partialSweep,
                fill.partialSweepDegrees,
                delta,
            )
            assertEquals(
                "track start @ ${case.percent}%",
                case.trackStart,
                UsageRingGeometry.unlitTrackStartAngle(fill),
                delta,
            )
        }
    }

    @Test
    fun `最小一点五度弧的生效边界`() {
        assertEquals(1.5f, UsageRingGeometry.fill(0.69f).partialSweepDegrees, delta)
        assertEquals(1.5204f, UsageRingGeometry.fill(0.7f).partialSweepDegrees, delta)

        val lastSegmentMin = UsageRingGeometry.fill(92.357f)
        assertEquals(11, lastSegmentMin.fullSegments)
        assertEquals(1.5f, lastSegmentMin.partialSweepDegrees, delta)
        assertEquals(1.81f, UsageRingGeometry.fill(92.5f).partialSweepDegrees, delta)
    }

    @Test
    fun `未点亮轨道从部分弧结束处画到最后一段结束`() {
        assertEquals(402.8f, UsageRingGeometry.unlitTrackEndAngle, delta)
        assertEquals(
            265.6f,
            UsageRingGeometry.unlitTrackEndAngle -
                UsageRingGeometry.unlitTrackStartAngle(UsageRingGeometry.fill(0f)),
            delta,
        )
        assertEquals(
            264.1f,
            UsageRingGeometry.unlitTrackEndAngle -
                UsageRingGeometry.unlitTrackStartAngle(UsageRingGeometry.fill(0.1f)),
            delta,
        )
        assertEquals(
            130.6f,
            UsageRingGeometry.unlitTrackEndAngle -
                UsageRingGeometry.unlitTrackStartAngle(UsageRingGeometry.fill(50f)),
            delta,
        )
        val full = UsageRingGeometry.fill(100f)
        assertEquals(12, full.fullSegments)
        assertTrue("满环不画未点亮轨道", full.fullSegments >= 12)
    }

    @Test
    fun `部分弧不超过一整段且不低于零`() {
        var percent = 0.0f
        while (percent <= 100f) {
            val fill = UsageRingGeometry.fill(percent)
            assertTrue(fill.partialSweepDegrees <= 18.1f)
            assertTrue(fill.partialSweepDegrees >= 0f)
            assertTrue(fill.fullSegments in 0..12)
            percent += 1f
        }
    }

    @Test
    fun `非有限值与负数不点亮`() {
        listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -5f).forEach { percent ->
            val fill = UsageRingGeometry.fill(percent)
            assertEquals(0, fill.fullSegments)
            assertEquals(0f, fill.partialSweepDegrees, delta)
        }
        assertEquals(12, UsageRingGeometry.fill(150f).fullSegments)
    }

    @Test
    fun `部分段高光保持两端内缩`() {
        assertEquals(0f, UsageRingGeometry.partialHighlightSweep(1.5f), delta)
        assertEquals(3.516f, UsageRingGeometry.partialHighlightSweep(6.516f), delta)
        assertEquals(15.1f, UsageRingGeometry.partialHighlightSweep(18.1f), delta)
    }
}
