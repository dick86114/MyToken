package ai.routin.mytoken.widget

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetSizeSelectionWiringTest {

    @Test
    fun `config screen binds size preference to selection preview and save`() {
        val source = widgetSource("CredentialWidgetConfigActivity.kt")

        assertTrue(
            source.contains(
                "var sizePreference by remember { mutableStateOf(initialConfig.sizePreference) }"
            )
        )
        assertTrue(source.contains("组件尺寸"))
        assertTrue(source.contains("自动（随桌面）"))
        assertTrue(source.contains("「自动」随桌面拉伸切换排版；指定尺寸作为上限，桌面缩小时自动降级。"))
        assertFalse(source.contains("预览尺寸"))
        // 预览配置与保存结果两处都要把当前选择写回 WidgetConfig。
        assertEquals(2, Regex("sizePreference\\s*=\\s*sizePreference").findAll(source).count())
        assertTrue(source.contains("size = initialSize"))
        assertTrue(source.contains("size = uiState.previewSize"))
    }

    @Test
    fun `glance widget resolves size preference instead of raw kindFor`() {
        val source = widgetSource("MyTokenGlanceWidget.kt")

        assertTrue(source.contains("WidgetSizeResolver.resolve("))
        assertTrue(source.contains("sizePreference = config.sizePreference"))
        assertFalse(source.contains("WidgetLayoutPolicy.kindFor"))
    }

    private fun widgetSource(fileName: String): String =
        File(System.getProperty("user.dir") ?: ".")
            .resolve("src/main/kotlin/ai/routin/mytoken/widget/$fileName")
            .readText()
}
