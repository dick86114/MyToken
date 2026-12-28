package ai.routin.mytoken.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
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
class UpdateChangelogClaimRepositoryTest {

    private val versionCodeKey = longPreferencesKey("lastLaunchedVersionCode")
    private val versionNameKey = stringPreferencesKey("lastLaunchedVersionName")

    @Test
    fun freshInstallSkipsAndPersistsBaselineAcrossReload() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "update-changelog-fresh-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        try {
            val repository = AppPreferencesRepository(context, dataStore)
            val claim = repository.claimUpdateChangelog(
                currentVersionCode = 6604L,
                currentVersionName = "6.6.4",
                isFreshInstall = true,
            )
            assertEquals(UpdateChangelogClaimResult.Skip, claim)
            val prefs = repository.preferences.first()
            assertEquals(6604L, prefs.lastLaunchedVersionCode)
            assertEquals("6.6.4", prefs.lastLaunchedVersionName)
            // 旧键不受影响。
            assertFalse(prefs.usageAnalyticsPromptShown)
            assertFalse(prefs.usageAnalyticsPromptDeclined)
            assertFalse(prefs.usageAnalyticsEnabled)

            // 同进程再次领取、重开仓库以及重启后同版本都不再展示。
            assertEquals(
                UpdateChangelogClaimResult.Skip,
                repository.claimUpdateChangelog(6604L, "6.6.4", isFreshInstall = true),
            )
            val reloaded = AppPreferencesRepository(context, dataStore)
            assertEquals(
                UpdateChangelogClaimResult.Skip,
                reloaded.claimUpdateChangelog(6604L, "6.6.4", isFreshInstall = false),
            )
            assertEquals(6604L, reloaded.preferences.first().lastLaunchedVersionCode)
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun legacyUpgradeWithoutBaselineShowsOnceThenNextUpgradeShowsPrevious() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "update-changelog-legacy-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        try {
            val repository = AppPreferencesRepository(context, dataStore)
            val first = repository.claimUpdateChangelog(6605L, "6.6.5", isFreshInstall = false)
            assertEquals(UpdateChangelogClaimResult.Show(previousVersionName = null), first)
            val afterFirst = repository.preferences.first()
            assertEquals(6605L, afterFirst.lastLaunchedVersionCode)
            assertEquals("6.6.5", afterFirst.lastLaunchedVersionName)

            // 重建/重启后同版本领取返回 Skip。
            val reloaded = AppPreferencesRepository(context, dataStore)
            assertEquals(
                UpdateChangelogClaimResult.Skip,
                reloaded.claimUpdateChangelog(6605L, "6.6.5", isFreshInstall = false),
            )
            assertEquals(
                UpdateChangelogClaimResult.Show(previousVersionName = "6.6.5"),
                reloaded.claimUpdateChangelog(6606L, "6.6.6", isFreshInstall = false),
            )
            assertEquals("6.6.6", reloaded.preferences.first().lastLaunchedVersionName)
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun newerVersionShowsStoredPreviousNameAndDowngradeRewritesBaseline() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "update-changelog-upgrade-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        try {
            dataStore.edit {
                it[versionCodeKey] = 6603L
                it[versionNameKey] = "6.6.3"
            }
            val repository = AppPreferencesRepository(context, dataStore)
            assertEquals(
                UpdateChangelogClaimResult.Show(previousVersionName = "6.6.3"),
                repository.claimUpdateChangelog(6604L, "6.6.4", isFreshInstall = false),
            )
            assertEquals(6604L, repository.preferences.first().lastLaunchedVersionCode)
            assertEquals("6.6.4", repository.preferences.first().lastLaunchedVersionName)

            // 降级：静默跳过并更新基线。
            assertEquals(
                UpdateChangelogClaimResult.Skip,
                repository.claimUpdateChangelog(6603L, "6.6.3", isFreshInstall = false),
            )
            assertEquals(6603L, repository.preferences.first().lastLaunchedVersionCode)
            assertEquals("6.6.3", repository.preferences.first().lastLaunchedVersionName)

            // 再次升级按新的基线展示。
            assertEquals(
                UpdateChangelogClaimResult.Show(previousVersionName = "6.6.3"),
                repository.claimUpdateChangelog(6604L, "6.6.4", isFreshInstall = false),
            )
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun invalidCurrentVersionSkipsWithoutWritingAnyKey() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "update-changelog-invalid-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        try {
            val repository = AppPreferencesRepository(context, dataStore)
            assertEquals(
                UpdateChangelogClaimResult.Skip,
                repository.claimUpdateChangelog(0L, "0.0.0", isFreshInstall = false),
            )
            assertEquals(
                UpdateChangelogClaimResult.Skip,
                repository.claimUpdateChangelog(-5L, "0.0.0", isFreshInstall = false),
            )
            val prefs = dataStore.data.first()
            assertNull(prefs[versionCodeKey])
            assertNull(prefs[versionNameKey])

            // 已有有效基线时，无效当前版本也不能覆盖基线。
            repository.claimUpdateChangelog(6604L, "6.6.4", isFreshInstall = true)
            repository.claimUpdateChangelog(0L, "0.0.0", isFreshInstall = false)
            assertEquals(6604L, repository.preferences.first().lastLaunchedVersionCode)
            assertEquals("6.6.4", repository.preferences.first().lastLaunchedVersionName)
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun blankVersionNameClearsStoredNameButKeepsBaseline() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "update-changelog-blank-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        try {
            dataStore.edit {
                it[versionCodeKey] = 6603L
                it[versionNameKey] = "6.6.3"
            }
            val repository = AppPreferencesRepository(context, dataStore)
            assertEquals(
                UpdateChangelogClaimResult.Show(previousVersionName = "6.6.3"),
                repository.claimUpdateChangelog(6604L, "   ", isFreshInstall = false),
            )
            val prefs = repository.preferences.first()
            assertEquals(6604L, prefs.lastLaunchedVersionCode)
            assertNull(prefs.lastLaunchedVersionName)
            assertEquals(
                UpdateChangelogClaimResult.Show(previousVersionName = null),
                repository.claimUpdateChangelog(6605L, "6.6.5", isFreshInstall = false),
            )
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun concurrentClaimsOnlyOneShows() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "update-changelog-concurrent-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        try {
            dataStore.edit {
                it[versionCodeKey] = 6604L
                it[versionNameKey] = "6.6.4"
            }
            val repository = AppPreferencesRepository(context, dataStore)
            val results = List(8) {
                async(Dispatchers.Default) {
                    repository.claimUpdateChangelog(6605L, "6.6.5", isFreshInstall = false)
                }
            }.awaitAll()

            assertEquals(
                1,
                results.count { it == UpdateChangelogClaimResult.Show(previousVersionName = "6.6.4") },
            )
            assertTrue(results.all { it is UpdateChangelogClaimResult.Show || it == UpdateChangelogClaimResult.Skip })
            assertEquals(6605L, repository.preferences.first().lastLaunchedVersionCode)
            assertEquals("6.6.5", repository.preferences.first().lastLaunchedVersionName)
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test
    fun legacyCleanupDoesNotRemoveUpdateChangelogKeys() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "update-changelog-legacy-cleanup-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        try {
            dataStore.edit {
                it[versionCodeKey] = 6604L
                it[versionNameKey] = "6.6.4"
                it[stringPreferencesKey("updateMirrorBase")] = "https://example.invalid"
            }
            val repository = AppPreferencesRepository(context, dataStore)
            val prefs = repository.preferences.first()
            assertEquals(6604L, prefs.lastLaunchedVersionCode)
            assertEquals("6.6.4", prefs.lastLaunchedVersionName)
            assertNull(dataStore.data.first()[stringPreferencesKey("updateMirrorBase")])
            assertEquals(6604L, dataStore.data.first()[versionCodeKey])
            assertEquals("6.6.4", dataStore.data.first()[versionNameKey])
        } finally {
            scope.cancel()
            file.delete()
        }
    }
}
