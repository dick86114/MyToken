package ai.routin.mytoken.widget

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetSnapshotStoreTest {

    private lateinit var tempDir: File
    private var now = WidgetTestFixtures.NOW

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        tempDir = File(context.cacheDir, "widget-snapshot-test-${System.nanoTime()}")
        tempDir.mkdirs()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun store() = WidgetSnapshotStore(
        context = ApplicationProvider.getApplicationContext(),
        directory = tempDir,
        clock = { now },
    )

    @Test
    fun `missing snapshot reads empty`() {
        val snapshot = store().read()
        assertEquals(WidgetSnapshot.EMPTY, snapshot)
        assertEquals(0L, snapshot.revision)
    }

    @Test
    fun `round trip preserves credentials metrics balance and values`() {
        val floats = listOf(
            WidgetTestFixtures.windowsCredential(),
            WidgetTestFixtures.balanceCredential(),
            WidgetTestFixtures.snapCredential(
                WidgetTestFixtures.credential(ai.routin.mytoken.domain.model.ProviderId.NewAPI, "New API"),
                listOf(
                    WidgetTestFixtures.valueMetric(
                        "today-token", "今日 Token", "1200000",
                        ai.routin.mytoken.domain.model.UsageMetricUnit.Token,
                    ),
                ),
            ),
        )
        val snapshot = WidgetTestFixtures.snapshot(floats, themeFamily = "FJORD").copy(
            refreshStartedAtEpochMs = now - 500,
        )
        val store = store()
        store.update { snapshot.copy(revision = 0) }

        val read = store.read()
        assertEquals(floats.map { it.id }, read.credentials.map { it.id })
        assertEquals(floats, read.credentials)
        assertEquals("FJORD", read.themeFamily)
        assertEquals(WidgetSnapshot.SCHEMA_VERSION, read.schemaVersion)
        assertTrue(read.revision >= 1)
    }

    @Test
    fun `update increments revision and writes atomically`() {
        val store = store()
        store.update { WidgetTestFixtures.snapshot(listOf(WidgetTestFixtures.windowsCredential())) }
        val first = store.read().revision
        store.update { snapshot -> snapshot.copy(themeFamily = "SAND") }
        val second = store.read()
        assertEquals(first + 1, second.revision)
        assertEquals("SAND", second.themeFamily)
        assertFalse(File(tempDir, "${WidgetSnapshotStore.SNAPSHOT_FILE}.tmp").exists())
    }

    @Test
    fun `corrupt main file falls back to backup copy`() {
        val store = store()
        val credential = WidgetTestFixtures.windowsCredential()
        store.update { WidgetTestFixtures.snapshot(listOf(credential), themeFamily = "AMBER") }
        store.update { WidgetTestFixtures.snapshot(listOf(credential), themeFamily = "CELADON") }
        // 人为破坏主文件，读取应回落到上一份好副本。
        File(tempDir, WidgetSnapshotStore.SNAPSHOT_FILE).writeText("{not-json")
        val read = store.read()
        assertEquals("AMBER", read.themeFamily)
        assertEquals(listOf(credential.id), read.credentials.map { it.id })
    }

    @Test
    fun `both corrupt returns empty without throwing`() {
        File(tempDir, WidgetSnapshotStore.SNAPSHOT_FILE).writeText("bad")
        File(tempDir, WidgetSnapshotStore.BACKUP_FILE).writeText("bad")
        assertEquals(WidgetSnapshot.EMPTY, store().read())
    }

    @Test
    fun `unsupported schema version falls back`() {
        val encoded = WidgetSnapshotStore.encode(WidgetTestFixtures.snapshot(emptyList()))
        encoded.put("schemaVersion", 99)
        File(tempDir, WidgetSnapshotStore.SNAPSHOT_FILE).writeText(encoded.toString())
        assertEquals(WidgetSnapshot.EMPTY, store().read())
    }

    @Test
    fun `mark refreshing sets and clears timestamp`() {
        val store = store()
        store.update { WidgetTestFixtures.snapshot(listOf(WidgetTestFixtures.windowsCredential())) }
        store.markRefreshing(true)
        assertTrue(store.isRefreshing(now))
        assertFalse(store.isRefreshing(now + WidgetSnapshot.REFRESHING_STALE_MS + 1))
        store.markRefreshing(false)
        assertFalse(store.isRefreshing(now))
    }

    @Test
    fun `mark attempt failure keeps previous data and records result`() {
        val credential = WidgetTestFixtures.windowsCredential()
        val store = store()
        store.update { WidgetTestFixtures.snapshot(listOf(credential)) }

        store.markAttemptFailure(credential.id, WidgetAttemptResult.Network, now)

        val updated = store.read().credentials.single()
        assertEquals(WidgetAttemptResult.Network, updated.lastAttemptResult)
        assertEquals(credential.metrics, updated.metrics)
        assertTrue(updated.isStale)
    }

    @Test
    fun `snapshot file never persists secret fields`() {
        val store = store()
        store.update { WidgetTestFixtures.snapshot(listOf(WidgetTestFixtures.windowsCredential())) }
        val raw = File(tempDir, WidgetSnapshotStore.SNAPSHOT_FILE).readText()
        listOf("\"apiKey\"", "\"secret\"", "\"password\"", "\"authorization\"", "\"cookie\"", "\"bearer\"").forEach { marker ->
            assertFalse("snapshot must not persist $marker", raw.contains(marker, ignoreCase = true))
        }
    }

    @Test
    fun `refresh started flag persisted in snapshot survives reload`() {
        val store = store()
        store.update { WidgetTestFixtures.snapshot(listOf(WidgetTestFixtures.windowsCredential())) }
        store.markRefreshing(true)
        val reloaded = WidgetSnapshotStore(
            ApplicationProvider.getApplicationContext(),
            tempDir,
            clock = { now },
        )
        assertTrue(reloaded.isRefreshing(now))
    }
}
