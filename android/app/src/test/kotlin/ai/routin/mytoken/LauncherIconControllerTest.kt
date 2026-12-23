package ai.routin.mytoken

import ai.routin.mytoken.feature.settings.AppIconVariant
import ai.routin.mytoken.feature.settings.DisplaySettings
import android.content.ComponentName
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 图标 alias 的选择逻辑与启动自愈；PackageManager 由内存 fake 代替。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LauncherIconControllerTest {

    private val applicationPackage = "ai.routin.mytoken.debug"
    private val componentNamespace = "ai.routin.mytoken"
    private val fake = FakeAliasStateEditor()
    private val controller = LauncherIconController(
        fake,
        applicationPackage,
        componentNamespace,
    )

    private fun component(variant: AppIconVariant) =
        variant.componentName(applicationPackage, componentNamespace)

    @Test
    fun applyEnablesOnlySelectedAlias() {
        controller.apply(AppIconVariant.YELLOW)

        assertEquals(true, fake.states[component(AppIconVariant.YELLOW)])
        assertEquals(false, fake.states[component(AppIconVariant.ORIGINAL)])

        controller.apply(AppIconVariant.ORIGINAL)

        assertEquals(true, fake.states[component(AppIconVariant.ORIGINAL)])
        assertEquals(false, fake.states[component(AppIconVariant.YELLOW)])
        assertEquals(false, fake.states[component(AppIconVariant.WHITE)])

        controller.apply(AppIconVariant.WHITE)

        assertEquals(true, fake.states[component(AppIconVariant.WHITE)])
        assertEquals(false, fake.states[component(AppIconVariant.ORIGINAL)])
        assertEquals(false, fake.states[component(AppIconVariant.YELLOW)])
    }

    @Test
    fun applyUsesApplicationIdForPackageAndNamespaceForAliasClass() {
        // package 必须是 debug applicationId，className 不能带 .debug 后缀；
        // 混用会得到 “Unknown component”。
        controller.apply(AppIconVariant.YELLOW)

        assertEquals(
            setOf(
                ComponentName("ai.routin.mytoken.debug", "ai.routin.mytoken.LauncherOriginal"),
                ComponentName("ai.routin.mytoken.debug", "ai.routin.mytoken.LauncherYellow"),
                ComponentName("ai.routin.mytoken.debug", "ai.routin.mytoken.LauncherWhite"),
            ),
            fake.states.keys,
        )
        assertEquals(
            true,
            fake.states[
                ComponentName("ai.routin.mytoken.debug", "ai.routin.mytoken.LauncherYellow")
            ],
        )
    }

    @Test
    fun syncRepairsInconsistentAliasStateFromPersistedSetting() {
        // 旧版本残留/数据损坏：三个 alias 同时启用。
        fake.states[component(AppIconVariant.ORIGINAL)] = true
        fake.states[component(AppIconVariant.YELLOW)] = true
        fake.states[component(AppIconVariant.WHITE)] = true

        controller.sync(DisplaySettings(appIcon = AppIconVariant.WHITE))

        assertEquals(false, fake.states[component(AppIconVariant.ORIGINAL)])
        assertEquals(false, fake.states[component(AppIconVariant.YELLOW)])
        assertEquals(true, fake.states[component(AppIconVariant.WHITE)])

        // 三个都禁用时同样能按设置恢复。
        AppIconVariant.entries.forEach { fake.states[component(it)] = false }

        controller.sync(DisplaySettings(appIcon = AppIconVariant.YELLOW))

        assertEquals(false, fake.states[component(AppIconVariant.ORIGINAL)])
        assertEquals(true, fake.states[component(AppIconVariant.YELLOW)])
        assertEquals(false, fake.states[component(AppIconVariant.WHITE)])
    }

    @Test
    fun freshInstallDefaultsToOriginalAlias() {
        assertNull(fake.states[component(AppIconVariant.ORIGINAL)])

        controller.sync(DisplaySettings())

        assertEquals(true, fake.states[component(AppIconVariant.ORIGINAL)])
        assertEquals(false, fake.states[component(AppIconVariant.YELLOW)])
        assertEquals(false, fake.states[component(AppIconVariant.WHITE)])
    }

    @Test
    fun matchingAliasStateSkipsRedundantPackageManagerWrites() {
        controller.apply(AppIconVariant.YELLOW)
        fake.writes = 0

        controller.apply(AppIconVariant.YELLOW)

        assertEquals("状态已一致时不应重复写入", 0, fake.writes)
    }

    @Test
    fun contextConstructorUsesMainActivityPackageNotApplicationIdAsNamespace() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val contextController = LauncherIconController(context)

        assertEquals("ai.routin.mytoken", contextController.componentNamespace)
    }

    private class FakeAliasStateEditor : AliasStateEditor {
        val states = mutableMapOf<ComponentName, Boolean>()
        var writes = 0

        override fun isExplicitlyEnabled(component: ComponentName): Boolean? = states[component]

        override fun setEnabled(component: ComponentName, enabled: Boolean) {
            states[component] = enabled
            writes += 1
        }
    }
}
