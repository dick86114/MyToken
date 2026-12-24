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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 更新日志缓存从旧 GitHub key（`releaseNotesCache`）切到独立 key（`releaseNotesCacheV2`）：
 * 升级后旧缓存必须被忽略并清理，新缓存保存后跨重启可读。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReleaseNotesCacheStoreV2Test {

    @Test
    fun 旧GitHub缓存key被忽略且保存时清理并写入v2() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "release-notes-cache-${System.nanoTime()}.preferences_pb")
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        val legacyKey = stringPreferencesKey("releaseNotesCache")
        val v2Key = stringPreferencesKey("releaseNotesCacheV2")
        val legacyJson =
            """[{"version":"1.1.0","releaseNotes":"旧 GitHub 缓存","releaseUrl":"https://github.com/old","publishedAt":""}]"""
        try {
            dataStore.edit { it[legacyKey] = legacyJson }
            val repository = AppPreferencesRepository(context, dataStore)
            val store = AppPreferencesReleaseNotesCacheStore(repository)

            // 升级后首次进入设置页：旧 key 不会被当作缓存读出。
            assertNull(store.cachedReleases.first())

            // 收集偏好时顺带清理遗留 key。
            repository.preferences.first()
            assertNull(dataStore.data.first()[legacyKey])

            val releases = listOf(
                AppReleaseHistoryItem(
                    version = "6.5.9",
                    releaseNotes = "阿里云更新说明",
                    releaseUrl = "https://github.com/dick86114/MyToken/releases/tag/v6.5.9",
                    publishedAt = "2026-12-23T17:33:22Z",
                )
            )
            store.save(releases)

            val prefs = dataStore.data.first()
            assertTrue(prefs.contains(v2Key))
            assertNull(prefs[legacyKey])
            assertEquals(releases, store.cachedReleases.first())

            // 模拟重启后重新构造仓库与缓存存储：新 key 仍可读出。
            val restarted = AppPreferencesReleaseNotesCacheStore(
                AppPreferencesRepository(context, dataStore)
            )
            assertEquals(releases, restarted.cachedReleases.first())
        } finally {
            scope.cancel()
            file.delete()
        }
    }
}
