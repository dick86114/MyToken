package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.domain.model.UsageCardDensity
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 极简第三档的持久化与旧值兼容（默认模式不变）；使用独立 DataStore 文件避免跨测试串数据。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MinimalModePreferenceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun minimalDensityPersistsAndLegacyDefaultsStayUnchanged() = runTest {
        val file = File(context.cacheDir, "minimal_display_settings_${UUID.randomUUID()}.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(produceFile = { file })
        val store = DataStoreDisplaySettingsStore(context, dataStore)

        // 全新安装默认仍为简洁。
        assertEquals(UsageCardDensity.COMPACT, store.settings.first().usageCardDensity)

        // 升级用户：已有其他显示设置但从未写过密度键，维持完整。
        store.setThemeMode(AppThemeMode.DARK)
        assertEquals(UsageCardDensity.FULL, store.settings.first().usageCardDensity)

        // 写入极简并重建 store（同一 DataStore 文件）仍能读回。
        store.setUsageCardDensity(UsageCardDensity.MINIMAL)
        assertEquals(UsageCardDensity.MINIMAL, store.settings.first().usageCardDensity)
        assertEquals(
            UsageCardDensity.MINIMAL,
            DataStoreDisplaySettingsStore(context, dataStore).settings.first().usageCardDensity,
        )

        // 旧值 COMPACT / FULL 仍能正常写读，不被丢弃或迁移。
        store.setUsageCardDensity(UsageCardDensity.COMPACT)
        assertEquals(UsageCardDensity.COMPACT, store.settings.first().usageCardDensity)
        store.setUsageCardDensity(UsageCardDensity.FULL)
        assertEquals(UsageCardDensity.FULL, store.settings.first().usageCardDensity)
        assertEquals(
            UsageCardDensity.FULL,
            DataStoreDisplaySettingsStore(context, dataStore).settings.first().usageCardDensity,
        )
    }

    @Test
    fun corruptedDensityValueFallsBackWithoutCrashing() = runTest {
        val file = File(context.cacheDir, "corrupted_display_settings_${UUID.randomUUID()}.preferences_pb")
        val dataStore = PreferenceDataStoreFactory.create(produceFile = { file })
        // 模拟旧版本/损坏的密度值；键名与 DisplaySettingsStore 持久化键一致。
        dataStore.edit { it[stringPreferencesKey("usageCardDensity")] = "BOGUS" }
        val store = DataStoreDisplaySettingsStore(context, dataStore)
        // 已存在其他偏好但值无法识别：回退到完整，不抛异常也不丢其他设置。
        assertEquals(UsageCardDensity.FULL, store.settings.first().usageCardDensity)
        store.setUsageCardDensity(UsageCardDensity.MINIMAL)
        assertEquals(UsageCardDensity.MINIMAL, store.settings.first().usageCardDensity)
    }
}
