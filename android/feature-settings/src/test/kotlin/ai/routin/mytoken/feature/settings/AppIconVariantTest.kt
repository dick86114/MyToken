package ai.routin.mytoken.feature.settings

import android.content.ComponentName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 图标变体的持久化取值、alias 选择与组件名解析。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppIconVariantTest {

    @Test
    fun `默认变体是原版且未知取值回退到默认`() {
        assertEquals(AppIconVariant.ORIGINAL, AppIconVariant.default)
        assertEquals(AppIconVariant.ORIGINAL, AppIconVariant.fromStorage(null))
        assertEquals(AppIconVariant.ORIGINAL, AppIconVariant.fromStorage("not-a-variant"))
        assertEquals(AppIconVariant.ORIGINAL, AppIconVariant.fromStorage("original"))
        assertEquals(AppIconVariant.YELLOW, AppIconVariant.fromStorage("yellow"))
        // 新增第三套不影响旧设置值：original/yellow 的含义保持不变。
        assertEquals(AppIconVariant.WHITE, AppIconVariant.fromStorage("white"))
    }

    @Test
    fun `显示名称使用定名文案且内部标识保持不变`() {
        assertEquals("原版", AppIconVariant.ORIGINAL.displayName)
        assertEquals("琥珀", AppIconVariant.YELLOW.displayName)
        assertEquals("瓷白", AppIconVariant.WHITE.displayName)
        // 改名只影响 UI：持久化取值与 alias 名继续沿用旧标识，避免破坏已保存设置。
        assertEquals(
            listOf("original", "yellow", "white"),
            AppIconVariant.entries.map { it.storageValue },
        )
        assertEquals(
            listOf("LauncherOriginal", "LauncherYellow", "LauncherWhite"),
            AppIconVariant.entries.map { it.aliasSimpleName },
        )
    }

    @Test
    fun `每个变体只启用自己的 alias`() {
        AppIconVariant.entries.forEach { selected ->
            val states = AppIconVariant.enabledAliases(selected)
            assertEquals(AppIconVariant.entries.size, states.size)
            assertTrue("选中的变体必须启用：$selected", states.getValue(selected))
            states.filterKeys { it != selected }.values.forEach { enabled ->
                assertFalse("未选中的变体必须禁用", enabled)
            }
        }
    }

    @Test
    fun `组件包名用 applicationId 类名用 namespace`() {
        // release：两部分都是 ai.routin.mytoken。
        assertEquals(
            ComponentName("ai.routin.mytoken", "ai.routin.mytoken.LauncherOriginal"),
            AppIconVariant.ORIGINAL.componentName(
                applicationPackage = "ai.routin.mytoken",
                componentNamespace = "ai.routin.mytoken",
            ),
        )
        // debug：package 带 .debug 后缀，className 仍是 manifest 相对名展开的结果。
        assertEquals(
            ComponentName("ai.routin.mytoken.debug", "ai.routin.mytoken.LauncherYellow"),
            AppIconVariant.YELLOW.componentName(
                applicationPackage = "ai.routin.mytoken.debug",
                componentNamespace = "ai.routin.mytoken",
            ),
        )
        assertEquals(
            ComponentName("ai.routin.mytoken.debug", "ai.routin.mytoken.LauncherWhite"),
            AppIconVariant.WHITE.componentName(
                applicationPackage = "ai.routin.mytoken.debug",
                componentNamespace = "ai.routin.mytoken",
            ),
        )
    }
}
