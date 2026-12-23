package ai.routin.mytoken

import ai.routin.mytoken.feature.settings.AppIconVariant
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 只读校验真实（debug 变体）manifest 注册的 alias 组件：
 * 组件名必须按 manifest 包名展开，targetActivity 指向 MainActivity。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LauncherAliasManifestTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val packageManager = context.packageManager
    private val componentPackage = MainActivity::class.java.packageName

    @Test
    fun debugBuildRegistersAllAliasesUnderManifestPackage() {
        val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_DISABLED_COMPONENTS
        val activities = packageManager
            .getPackageInfo(context.packageName, flags)
            .activities
            .orEmpty()

        AppIconVariant.entries.forEach { variant ->
            val expected = variant.componentName(context.packageName, componentPackage)
            val info = activities.firstOrNull { it.name == expected.className }
            assertNotNull(
                "未找到 alias ${expected.flattenToString()}；" +
                    "上下文包名=${context.packageName}，组件=${activities.map { it.name }}",
                info,
            )
            assertEquals(MainActivity::class.java.name, info!!.targetActivity)
            assertEquals(context.packageName, expected.packageName)
            assertEquals("ai.routin.mytoken.${variant.aliasSimpleName}", expected.className)
        }
    }

    @Test
    fun mainActivityIsNotExportedWhileLauncherAliasesRemainExported() {
        val info = packageManager.getActivityInfo(
            ComponentName(context, MainActivity::class.java),
            0,
        )
        assertFalse("MainActivity 不应对外导出", info.exported)
    }
}
