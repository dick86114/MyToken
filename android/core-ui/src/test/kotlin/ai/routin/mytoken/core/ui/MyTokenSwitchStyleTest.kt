package ai.routin.mytoken.core.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** 锁定开关滑块的主题色：浅色强调色配白滑块，深色或深强调色配 accentInk。 */
class MyTokenSwitchStyleTest {
    private val source = File(System.getProperty("user.dir") ?: error("缺少 user.dir"))
        .resolve("src/main/kotlin/ai/routin/mytoken/core/ui/Components.kt")
        .readText()

    @Test
    fun `开关滑块跟随主题强调色并保持浅色白滑块`() {
        val switch = source
            .substringAfter("fun MyTokenSwitch(")
            .substringBefore("/** 筛选 chip")

        assertTrue(
            "选中轨道应使用主题 accent",
            switch.contains("targetValue = if (checked) palette.accent else colors.track"),
        )
        assertTrue(
            "深色外观或深强调色使用 accentInk 滑块",
            switch.contains("palette.dark -> palette.accentInk"),
        )
        assertTrue(
            "浅色外观保持白滑块",
            switch.contains("else -> colors.surface"),
        )
        assertTrue(
            "需要读取当前主题",
            switch.contains("MyTokenThemeTokens.palette"),
        )
    }
}
