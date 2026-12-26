package ai.routin.mytoken.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
    fun usageAnalyticsPromptDefaultsUnshownAndClaimsOnlyOnceAcrossReload() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "usage-prompt-defaults-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        try {
            val repository = AppPreferencesRepository(context, dataStore)
            val initial = repository.preferences.first()
            assertFalse(initial.usageAnalyticsEnabled)
            assertFalse(initial.usageAnalyticsPromptShown)
            assertFalse(initial.usageAnalyticsPromptDeclined)

            // 未开启且从未弹过 → 领取成功，并立刻落盘 promptShown，开关保持关闭。
            assertTrue(repository.claimUsageAnalyticsPrompt())
            val afterClaim = repository.preferences.first()
            assertTrue(afterClaim.usageAnalyticsPromptShown)
            assertFalse(afterClaim.usageAnalyticsPromptDeclined)
            assertFalse(afterClaim.usageAnalyticsEnabled)

            // 同进程再次领取、以及重启后重新创建仓库都不会再弹。
            assertFalse(repository.claimUsageAnalyticsPrompt())
            val reloaded = AppPreferencesRepository(context, dataStore)
            assertFalse(reloaded.claimUsageAnalyticsPrompt())
            val afterReload = reloaded.preferences.first()
            assertTrue(afterReload.usageAnalyticsPromptShown)
            assertFalse(afterReload.usageAnalyticsPromptDeclined)
            assertFalse(afterReload.usageAnalyticsEnabled)
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun usageAnalyticsPromptAcceptAndDeclinePersistWithoutEnablingAnalytics() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val acceptedFile = File(context.cacheDir, "usage-prompt-accept-${System.nanoTime()}.preferences_pb")
        val declinedFile = File(context.cacheDir, "usage-prompt-decline-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        try {
            val acceptedStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { acceptedFile })
            val acceptedRepo = AppPreferencesRepository(context, acceptedStore)
            acceptedRepo.markUsageAnalyticsPromptAccepted()
            val acceptedReloaded = AppPreferencesRepository(context, acceptedStore)
            val accepted = acceptedReloaded.preferences.first()
            assertTrue(accepted.usageAnalyticsPromptShown)
            assertFalse(accepted.usageAnalyticsPromptDeclined)
            assertFalse(accepted.usageAnalyticsEnabled)
            assertFalse(acceptedReloaded.claimUsageAnalyticsPrompt())

            val declinedStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { declinedFile })
            val declinedRepo = AppPreferencesRepository(context, declinedStore)
            declinedRepo.markUsageAnalyticsPromptDeclined()
            val declinedReloaded = AppPreferencesRepository(context, declinedStore)
            val declined = declinedReloaded.preferences.first()
            assertTrue(declined.usageAnalyticsPromptShown)
            assertTrue(declined.usageAnalyticsPromptDeclined)
            assertFalse(declined.usageAnalyticsEnabled)
            assertFalse(declinedReloaded.claimUsageAnalyticsPrompt())
        } finally {
            scope.cancel()
            acceptedFile.delete()
            declinedFile.delete()
        }
    }

    @Test
    fun usageAnalyticsPromptSkipsLegacyEnabledInstallAndNeverSurfacesAfterDisabling() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "usage-prompt-enabled-legacy-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        val legacyEnabledKey = booleanPreferencesKey("usageAnalyticsEnabled")
        try {
            // 旧版安装只写了开关：用户已手动开启，没有任何引导弹窗记录。
            dataStore.edit { it[legacyEnabledKey] = true }
            val repository = AppPreferencesRepository(context, dataStore)
            val legacy = repository.preferences.first()
            assertTrue(legacy.usageAnalyticsEnabled)
            assertFalse(legacy.usageAnalyticsPromptShown)
            assertFalse(legacy.usageAnalyticsPromptDeclined)

            assertFalse(repository.claimUsageAnalyticsPrompt())
            val handled = repository.preferences.first()
            assertTrue(handled.usageAnalyticsPromptShown)
            assertFalse(handled.usageAnalyticsPromptDeclined)
            assertTrue(handled.usageAnalyticsEnabled)

            // 即使用户之后关闭统计，也不会再被引导弹窗打扰。
            repository.setUsageAnalyticsEnabled(false)
            val disabled = repository.preferences.first()
            assertFalse(disabled.usageAnalyticsEnabled)
            assertTrue(disabled.usageAnalyticsPromptShown)
            assertFalse(repository.claimUsageAnalyticsPrompt())
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun legacyDeclinedWithoutShownIsNeverShownAndNormalizesShownFlag() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "usage-prompt-declined-legacy-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        val declinedKey = booleanPreferencesKey("usageAnalyticsPromptDeclined")
        try {
            dataStore.edit { it[declinedKey] = true }
            val repository = AppPreferencesRepository(context, dataStore)
            assertFalse(repository.preferences.first().usageAnalyticsPromptShown)
            assertTrue(repository.preferences.first().usageAnalyticsPromptDeclined)

            assertFalse(repository.claimUsageAnalyticsPrompt())
            val normalized = repository.preferences.first()
            assertTrue(normalized.usageAnalyticsPromptShown)
            assertTrue(normalized.usageAnalyticsPromptDeclined)
            assertFalse(normalized.usageAnalyticsEnabled)
            assertFalse(AppPreferencesRepository(context, dataStore).claimUsageAnalyticsPrompt())
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun concurrentClaimsOnlyOneSucceeds() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "usage-prompt-concurrent-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        try {
            val repository = AppPreferencesRepository(context, dataStore)
            val results = List(8) {
                async(Dispatchers.Default) {
                    repository.claimUsageAnalyticsPrompt()
                }
            }.awaitAll()

            assertEquals(1, results.count { it })
            assertTrue(repository.preferences.first().usageAnalyticsPromptShown)
            assertFalse(repository.preferences.first().usageAnalyticsEnabled)
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun usageAnalyticsPromptLegacyInstallWithoutNewKeysDefaultsToEligible() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "usage-prompt-legacy-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        val legacyEnabledKey = booleanPreferencesKey("usageAnalyticsEnabled")
        try {
            dataStore.edit { it[legacyEnabledKey] = false }
            val repository = AppPreferencesRepository(context, dataStore)
            val legacy = repository.preferences.first()
            assertFalse(legacy.usageAnalyticsEnabled)
            assertFalse(legacy.usageAnalyticsPromptShown)
            assertFalse(legacy.usageAnalyticsPromptDeclined)

            assertTrue(repository.claimUsageAnalyticsPrompt())
            assertTrue(repository.preferences.first().usageAnalyticsPromptShown)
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
