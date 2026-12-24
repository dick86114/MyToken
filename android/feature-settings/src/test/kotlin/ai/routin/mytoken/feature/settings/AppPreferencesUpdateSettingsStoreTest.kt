package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.data.preferences.AppPreferencesRepository
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 旧版本持久化的 `updateMirrorBase` 必须被忽略并清理：更新设置不再暴露镜像前缀，
 * 回退只走 GitHub 官方直连。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppPreferencesUpdateSettingsStoreTest {

    @Test
    fun legacyUpdateMirrorBaseIsIgnoredAndClearedOnFirstRead() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "update-settings-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        val legacyKey = stringPreferencesKey("updateMirrorBase")
        try {
            dataStore.edit { it[legacyKey] = "https://ghproxy.net" }

            val repository = AppPreferencesRepository(context, dataStore)
            val store = AppPreferencesUpdateSettingsStore(repository)
            val settings = store.settings.first()

            assertEquals(UpdateSettings(), settings)
            assertNull(dataStore.data.first()[legacyKey])
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun usageAnalyticsToggleDefaultsOffAndPersistsAcrossReload() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "update-usage-analytics-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        try {
            val store = AppPreferencesUpdateSettingsStore(AppPreferencesRepository(context, dataStore))
            assertFalse(store.settings.first().usageAnalyticsEnabled)

            store.setUsageAnalyticsEnabled(true)
            assertTrue(store.settings.first().usageAnalyticsEnabled)

            val reloaded = AppPreferencesUpdateSettingsStore(AppPreferencesRepository(context, dataStore))
            assertTrue(reloaded.settings.first().usageAnalyticsEnabled)
        } finally {
            scope.cancel()
            file.delete()
        }
    }
}
