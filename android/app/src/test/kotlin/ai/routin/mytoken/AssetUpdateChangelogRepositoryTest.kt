package ai.routin.mytoken

import ai.routin.mytoken.feature.settings.AssetUpdateChangelogRepository
import ai.routin.mytoken.feature.settings.UpdateChangelogParser
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AssetUpdateChangelogRepositoryTest {

    @Test
    fun bundledAssetMatchesSchemaAndLoadsItsEntry() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val json = context.assets.open("android_changelog.json")
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        val document = UpdateChangelogParser.parseDocument(json)
        assertNotNull("内置 android_changelog.json 应符合 schema v1", document)
        requireNotNull(document)
        assertEquals(1, document.schemaVersion)
        assertTrue("应至少包含当前条目录", document.entries.isNotEmpty())
        assertTrue("entries 最多保留 20 条", document.entries.size <= UpdateChangelogParser.MAX_ENTRIES)

        val entry = document.entries.first()
        val repository = AssetUpdateChangelogRepository(context)
        val content = repository.loadCurrentContent(entry.versionCode, entry.versionName)
        assertNotNull("仓库应能按 versionCode 命中内置条目", content)
        requireNotNull(content)
        assertEquals(entry.versionName, content.versionName)
        assertEquals(entry.versionCode, content.versionCode)
        assertEquals(entry.publishedAt, content.publishedAt)
        assertTrue(content.items.isNotEmpty())

        // 找不到当前版本或 asset 缺失时不崩溃，返回 null（不弹空窗）。
        assertNull(repository.loadCurrentContent(999_999L, "0.0.0"))
        val missingAssetRepository = AssetUpdateChangelogRepository(
            context,
            assetName = "missing_android_changelog.json",
        )
        assertNull(missingAssetRepository.loadCurrentContent(entry.versionCode, entry.versionName))
    }
}
