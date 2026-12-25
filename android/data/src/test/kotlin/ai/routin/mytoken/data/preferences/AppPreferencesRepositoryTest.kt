package ai.routin.mytoken.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppPreferencesRepositoryTest {

    @Test
    fun legacyUpdateMirrorBaseIsClearedOnFirstRead() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "app-preferences-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        val legacyKey = stringPreferencesKey("updateMirrorBase")
        try {
            dataStore.edit { it[legacyKey] = "https://ghfast.top" }

            val repository = AppPreferencesRepository(context, dataStore)
            val preferences = repository.preferences.first()

            assertTrue(preferences.openAppRefresh)
            assertNull(dataStore.data.first()[legacyKey])
            assertFalse(dataStore.data.first().contains(legacyKey))

            repository.setRetryOnFailure(false)
            assertFalse(repository.preferences.first().retryOnFailure)
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun legacyRefreshPreferencesAreClearedOnFirstRead() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "app-preferences-refresh-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        val autoRefreshKey = booleanPreferencesKey("autoRefreshEnabled")
        val intervalKey = intPreferencesKey("refreshIntervalMinutes")
        val wifiOnlyKey = booleanPreferencesKey("wifiOnly")
        try {
            dataStore.edit {
                it[autoRefreshKey] = false
                it[intervalKey] = 30
                it[wifiOnlyKey] = true
            }

            val repository = AppPreferencesRepository(context, dataStore)
            repository.preferences.first()

            val prefs = dataStore.data.first()
            assertFalse(prefs.contains(autoRefreshKey))
            assertFalse(prefs.contains(intervalKey))
            assertFalse(prefs.contains(wifiOnlyKey))
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun usageAnalyticsDefaultsOffAndPersistsStateAcrossReload() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "usage-analytics-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        try {
            val repository = AppPreferencesRepository(context, dataStore)

            val initial = repository.usageAnalyticsState.first()
            assertFalse(initial.enabled)
            assertNull(initial.installId)
            assertNull(initial.lastAttemptAtMillis)
            assertNull(initial.lastReportedVersion)
            assertFalse(repository.preferences.first().usageAnalyticsEnabled)

            repository.setUsageAnalyticsEnabled(true)
            val installId = repository.getOrCreateUsageAnalyticsInstallId { "generated-install-id" }
            repository.recordUsageAnalyticsAttempt(attemptAtMillis = 1_700_000_000_000L, version = "6.6.0")

            // 重新创建仓库实例读取同一个 DataStore，模拟应用重启后重载。
            val reloaded = AppPreferencesRepository(context, dataStore)
            val state = reloaded.usageAnalyticsState.first()
            assertTrue(state.enabled)
            assertEquals("generated-install-id", state.installId)
            assertEquals(1_700_000_000_000L, state.lastAttemptAtMillis)
            assertEquals("6.6.0", state.lastReportedVersion)
            assertTrue(reloaded.preferences.first().usageAnalyticsEnabled)
            assertEquals("generated-install-id", installId)

            // 再次获取 installId 不会重新生成；关闭开关也不会删除。
            var regenerated = 0
            val stable = reloaded.getOrCreateUsageAnalyticsInstallId {
                regenerated += 1
                "second-id"
            }
            assertEquals("generated-install-id", stable)
            assertEquals(0, regenerated)
            reloaded.setUsageAnalyticsEnabled(false)
            assertFalse(reloaded.usageAnalyticsState.first().enabled)
            assertEquals("generated-install-id", reloaded.usageAnalyticsState.first().installId)
        } finally {
            scope.cancel()
            file.delete()
        }
    }
}
