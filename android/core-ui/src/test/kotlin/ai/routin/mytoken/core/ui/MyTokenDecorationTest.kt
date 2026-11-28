package ai.routin.mytoken.core.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 报告装饰枚举、持久化回退与主题 token 的契约。 */
class MyTokenDecorationTest {

    @Test
    fun `decoration ids match the design spec`() {
        assertEquals(
            listOf("none", "guilloche", "aurora", "facet", "contour"),
            MyTokenDecoration.entries.map { it.storageValue },
        )
        MyTokenDecoration.entries.forEach { decoration ->
            assertTrue(decoration.displayName.isNotBlank())
            assertTrue(decoration.shortLabel.isNotBlank())
            assertTrue(decoration.note.isNotBlank())
        }
        assertEquals("现行纯色", MyTokenDecoration.NONE.displayName)
        assertEquals("精密票券蚀刻", MyTokenDecoration.GUILLOCHE.displayName)
        assertEquals("极光柔雾光晕", MyTokenDecoration.AURORA.displayName)
        assertEquals("建筑几何切面", MyTokenDecoration.FACET.displayName)
        assertEquals("脉动等高波纹", MyTokenDecoration.CONTOUR.displayName)
        // 主题设置里只保留名称，不再带 A/B/C/D 方案字母。
        MyTokenDecoration.entries.forEach { decoration ->
            assertTrue(
                "装饰名称不应带方案字母：${decoration.displayName}",
                !decoration.displayName.contains("A ·") &&
                    !decoration.displayName.contains("B ·") &&
                    !decoration.displayName.contains("C ·") &&
                    !decoration.displayName.contains("D ·"),
            )
            val first = decoration.shortLabel.first()
            assertTrue(
                "摘要名称不应带方案字母：${decoration.shortLabel}",
                first !in 'A'..'Z' && first !in 'a'..'z',
            )
        }
    }

    @Test
    fun `decoration storage falls back to guilloche`() {
        assertEquals(MyTokenDecoration.GUILLOCHE, MyTokenDecoration.default)
        assertEquals(MyTokenDecoration.GUILLOCHE, MyTokenDecoration.fromStorage(null))
        assertEquals(MyTokenDecoration.GUILLOCHE, MyTokenDecoration.fromStorage(""))
        assertEquals(MyTokenDecoration.GUILLOCHE, MyTokenDecoration.fromStorage("unknown"))
        assertEquals(MyTokenDecoration.NONE, MyTokenDecoration.fromStorage("none"))
        assertEquals(MyTokenDecoration.AURORA, MyTokenDecoration.fromStorage("aurora"))
        assertEquals(MyTokenDecoration.FACET, MyTokenDecoration.fromStorage("facet"))
        assertEquals(MyTokenDecoration.CONTOUR, MyTokenDecoration.fromStorage("contour"))
    }

    @Test
    fun `every decoration has a render branch in the ticket canvas`() {
        val source = File(System.getProperty("user.dir") ?: error("缺少 user.dir"))
            .walkTopDown()
            .first { it.name == "MyTokenTicketDecoration.kt" }
            .readText()
        MyTokenDecoration.entries.forEach { decoration ->
            assertTrue(
                "缺少 ${decoration.name} 的渲染分支",
                source.contains("MyTokenDecoration.${decoration.name} ->"),
            )
        }
        assertTrue(source.contains("drawGuilloche("))
        assertTrue(source.contains("drawAurora("))
        assertTrue(source.contains("drawFacet("))
        assertTrue(source.contains("drawContour("))
        // 顶边不再绘制 rim 高光，避免报告卡片上沿出现亮线。
        assertTrue(
            "票头装饰不应再画顶部 rim 高光",
            !source.contains("start = Offset(0f, 0.5.dp.toPx())"),
        )
    }

    @Test
    fun `decoration tokens are defined for every theme and appearance`() {
        MyTokenThemeFamily.entries.forEach { family ->
            listOf(false, true).forEach { dark ->
                val palette = MyTokenThemes.palette(family, dark)
                assertTrue("${family.name} decStroke 透明", palette.decStroke.alpha > 0f)
                assertTrue("${family.name} decFill 透明", palette.decFill.alpha > 0f)
                assertTrue("${family.name} glowA 透明", palette.glowA.alpha > 0f)
                assertTrue("${family.name} glowB 透明", palette.glowB.alpha > 0f)
                assertTrue("${family.name} perf 透明", palette.perf.alpha > 0f)
                assertTrue("${family.name} gauge 不可见", palette.gauge.alpha > 0f)
                assertTrue("${family.name} gaugeTrack 不可见", palette.gaugeTrack.alpha > 0f)
            }
        }
    }
}
