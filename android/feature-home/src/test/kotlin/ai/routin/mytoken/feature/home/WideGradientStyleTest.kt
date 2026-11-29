package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import ai.routin.mytoken.core.ui.MyTokenThemes
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 锁定大屏整窗渐变铺满整屏，并且收合后顶部行与下方列表连续无断层。 */
class WideGradientStyleTest {
    @Test
    fun `大屏渐变铺满导航栏上方的整屏高度`() {
        val source = sourceText("WideHomeLayout.kt")

        // 不允许再出现固定渐变距离。
        assertFalse(source.contains("headerFadeDistance"))
        // 渐变终点由窗口高度减去系统导航栏高度得到。
        assertTrue(source.contains("size.height - systemBarBottomDp.toPx()"))
        assertTrue(source.contains("gradientBottomPx"))
        // 整窗只画一条对齐到顶部行的 wash，不再在渐变上另压独立实色块。
        assertTrue(source.contains("drawRect(brush = wideWash.toBrush())"))
        assertTrue(source.contains("wideWash.verticalSlice("))
        assertFalse(source.contains("drawRect(brush = palette.washBrush)"))
    }

    @Test
    fun `实色平台对齐顶部行底边且颜色连续`() {
        val families = MyTokenThemeFamily.entries
        for (family in families) {
            for (dark in listOf(false, true)) {
                val palette = MyTokenThemes.palette(family, dark)
                for (header in listOf(0.06f, 0.18f, 0.32f)) {
                    val wash = wideWashGradient(palette, header)
                    val label = "$family dark=$dark header=$header"

                    assertEquals("$label 起点应为顶部行实色", palette.solid, wash.colorAt(0f))
                    assertEquals("$label 行底应为顶部行实色", palette.solid, wash.colorAt(header))
                    val justBelow = wash.colorAt(header + 0.002f)
                    val delta = maxOf(
                        abs(justBelow.red - palette.solid.red),
                        abs(justBelow.green - palette.solid.green),
                        abs(justBelow.blue - palette.solid.blue),
                    )
                    assertTrue("$label 行底下方不应跳色（delta=$delta）", delta < 0.02f)
                    assertEquals(
                        "$label 终点保持原渐变末端",
                        palette.washGradient.colorAt(1f),
                        wash.colorAt(1f),
                    )
                    assertEquals("$label 首个色标从 0 开始", 0f, wash.stops.first().offset)
                    assertEquals("$label 末个色标到 1", 1f, wash.stops.last().offset)
                    wash.stops.zipWithNext().forEach { (left, right) ->
                        assertTrue("$label 色标必须单调递增", left.offset <= right.offset)
                    }
                }
            }
        }
    }

    @Test
    fun `无顶部行高度时保持原渐变`() {
        val palette = MyTokenThemes.palette(MyTokenThemeFamily.AMBER, darkTheme = true)
        assertSame(palette.washGradient, wideWashGradient(palette, 0f))
    }

    private fun sourceText(name: String): String {
        val workingDir = File(System.getProperty("user.dir") ?: error("缺少 user.dir"))
        val candidates = listOf(
            workingDir.resolve("src/main/kotlin/ai/routin/mytoken/feature/home/$name"),
            workingDir.resolve("android/feature-home/src/main/kotlin/ai/routin/mytoken/feature/home/$name"),
        )
        val file = candidates.firstOrNull(File::isFile) ?: error("找不到源文件：$name")
        return file.readText()
    }
}
