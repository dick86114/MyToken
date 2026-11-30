package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.ui.MyTokenDecoration
import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import ai.routin.mytoken.domain.model.UsageCardDensity
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DataStoreDisplaySettingsStoreTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val store = DataStoreDisplaySettingsStore(context)

    @Test
    fun freshInstallDefaultsToCompactUpgradeUsersKeepFullAndDensityRoundTrips() = runTest {
        // 全新安装：没有任何旧显示设置，默认简洁；主题配色默认琥珀。
        assertEquals(UsageCardDensity.COMPACT, store.settings.first().usageCardDensity)
        assertEquals(MyTokenThemeFamily.AMBER, store.settings.first().themeFamily)
        assertEquals(MyTokenDecoration.GUILLOCHE, store.settings.first().decoration)
        assertEquals(AppIconVariant.ORIGINAL, store.settings.first().appIcon)

        // 升级用户：已有其他显示设置但从未写过密度键，维持完整。
        store.setThemeMode(AppThemeMode.DARK)
        assertEquals(UsageCardDensity.FULL, store.settings.first().usageCardDensity)

        // 用户显式选择后写回并持久化。
        store.setUsageCardDensity(UsageCardDensity.COMPACT)
        assertEquals(UsageCardDensity.COMPACT, store.settings.first().usageCardDensity)

        // 主题配色同样持久化，重建 store 仍能读回。
        store.setThemeFamily(MyTokenThemeFamily.IRIS)
        assertEquals(MyTokenThemeFamily.IRIS, store.settings.first().themeFamily)
        assertEquals(
            MyTokenThemeFamily.IRIS,
            DataStoreDisplaySettingsStore(context).settings.first().themeFamily,
        )

        store.setDecoration(MyTokenDecoration.AURORA)
        assertEquals(MyTokenDecoration.AURORA, store.settings.first().decoration)
        assertEquals(
            MyTokenDecoration.AURORA,
            DataStoreDisplaySettingsStore(context).settings.first().decoration,
        )

        // 应用图标同样持久化；重建 store 仍能读回黄黑变体。
        store.setAppIcon(AppIconVariant.YELLOW)
        assertEquals(AppIconVariant.YELLOW, store.settings.first().appIcon)
        assertEquals(
            AppIconVariant.YELLOW,
            DataStoreDisplaySettingsStore(context).settings.first().appIcon,
        )

        // 新增的白底黄黑变体也走同一条持久化路径，重建 store 仍能读回。
        store.setAppIcon(AppIconVariant.WHITE)
        assertEquals(AppIconVariant.WHITE, store.settings.first().appIcon)
        assertEquals(
            AppIconVariant.WHITE,
            DataStoreDisplaySettingsStore(context).settings.first().appIcon,
        )
    }
}
