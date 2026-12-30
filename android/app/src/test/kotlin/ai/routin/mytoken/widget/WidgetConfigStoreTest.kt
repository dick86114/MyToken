package ai.routin.mytoken.widget

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetConfigStoreTest {

    private fun clear(context: Context) {
        context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @Test
    fun `legacy credential selection migrates without losing widget id`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        clear(context)
        val credentialId = UUID.randomUUID()
        context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
            .edit()
            .putString("credential_7", credentialId.toString())
            .commit()
        val store = WidgetConfigStore(context)

        val config = store.load(appWidgetId = 7, kind = WidgetKind.Credential)

        assertEquals(WidgetKind.Credential, config.kind)
        assertEquals(credentialId, config.credentialId)
        assertEquals(WidgetThemeMode.FollowApp, config.themeMode)
        assertEquals(WidgetAutoRefreshInterval.Min30, config.autoRefreshInterval)
        assertNotNull(
            context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
                .getString("credential_7", null)
        )
    }

    @Test
    fun `old v2 config fields sizePreference style and primaryMetric are ignored but kept`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        clear(context)
        val credentialId = UUID.randomUUID()
        val legacyJson = """
            {
              "kind": "Credential",
              "credentialId": "$credentialId",
              "overviewCredentialIds": [],
              "style": "ScanBand",
              "primaryMetricId": "five-hour",
              "overviewSource": "Manual",
              "themeMode": "Dark",
              "autoRefreshInterval": "Min60",
              "sizePreference": "Expanded"
            }
        """.trimIndent()
        context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
            .edit()
            .putString("config_21", legacyJson)
            .commit()

        val store = WidgetConfigStore(context)
        val config = store.load(21, WidgetKind.Credential)

        assertEquals(credentialId, config.credentialId)
        assertEquals(WidgetThemeMode.Dark, config.themeMode)
        assertEquals(WidgetAutoRefreshInterval.Min60, config.autoRefreshInterval)
        // 读取旧配置不破坏旧键。
        val raw = JSONObject(
            context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
                .getString("config_21", null)!!
        )
        assertEquals("Expanded", raw.getString("sizePreference"))
        assertTrue(!raw.has("sizePreference") || raw.getString("sizePreference") == "Expanded")
    }

    @Test
    fun `theme mode and auto refresh round trip`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        clear(context)
        val store = WidgetConfigStore(context)
        val config = WidgetConfig(
            kind = WidgetKind.Credential,
            credentialId = UUID.randomUUID(),
            themeMode = WidgetThemeMode.Dark,
            autoRefreshInterval = WidgetAutoRefreshInterval.Min60,
        )

        store.save(12, config)

        assertEquals(config, store.load(12, WidgetKind.Credential))
    }

    @Test
    fun `manual overview is capped at eight credentials and preserves order`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        clear(context)
        val ids = List(10) { UUID.randomUUID() }
        val store = WidgetConfigStore(context)

        store.save(
            9,
            WidgetConfig(
                kind = WidgetKind.Overview,
                overviewCredentialIds = ids,
                overviewSource = WidgetOverviewSource.Manual,
            ),
        )

        assertEquals(ids.take(8), store.load(9, WidgetKind.Overview).overviewCredentialIds)
    }

    @Test
    fun `loadAll reads configured widgets plus legacy-only entries`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        clear(context)
        val store = WidgetConfigStore(context)
        val legacyId = UUID.randomUUID()
        context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
            .edit()
            .putString("credential_1", legacyId.toString())
            .commit()
        store.save(2, WidgetConfig(kind = WidgetKind.Credential, credentialId = UUID.randomUUID()))
        store.save(3, WidgetConfig(kind = WidgetKind.Overview, autoRefreshInterval = WidgetAutoRefreshInterval.Off))

        val all = store.loadAll()

        assertEquals(3, all.size)
        assertTrue(all.any { it.credentialId == legacyId })
        store.load(1, WidgetKind.Credential)
        assertEquals(3, store.loadAll().size)
    }

    @Test
    fun `corrupt config falls back to legacy selection`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        clear(context)
        val credentialId = UUID.randomUUID()
        context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
            .edit()
            .putString("config_11", "{not-json")
            .putString("credential_11", credentialId.toString())
            .commit()

        val config = WidgetConfigStore(context).load(11, WidgetKind.Credential)

        assertEquals(credentialId, config.credentialId)
        assertEquals(WidgetKind.Credential, config.kind)
    }

    @Test
    fun `prune removes deleted credential ids from widget configs`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        clear(context)
        val store = WidgetConfigStore(context)
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        store.save(1, WidgetConfig(kind = WidgetKind.Credential, credentialId = first))
        store.save(
            2,
            WidgetConfig(
                kind = WidgetKind.Overview,
                overviewSource = WidgetOverviewSource.Manual,
                overviewCredentialIds = listOf(first, second),
            ),
        )

        store.pruneMissingCredentials(setOf(second))

        assertEquals(null, store.load(1, WidgetKind.Credential).credentialId)
        assertEquals(listOf(second), store.load(2, WidgetKind.Overview).limitedOverviewCredentialIds)
    }

    @Test
    fun `requiredCredentialIds and requiresAllEnabledCredentials aggregate configs`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        clear(context)
        val store = WidgetConfigStore(context)
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        store.save(1, WidgetConfig(kind = WidgetKind.Credential, credentialId = first))
        store.save(
            2,
            WidgetConfig(
                kind = WidgetKind.Overview,
                overviewSource = WidgetOverviewSource.Manual,
                overviewCredentialIds = listOf(second),
            ),
        )
        assertEquals(setOf(first, second), store.requiredCredentialIds())
        assertEquals(false, store.requiresAllEnabledCredentials())
        store.save(3, WidgetConfig(kind = WidgetKind.Overview, overviewSource = WidgetOverviewSource.AllEnabled))
        assertEquals(true, store.requiresAllEnabledCredentials())
    }

    @Test
    fun `peekKind reads stored kind or returns null`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        clear(context)
        val store = WidgetConfigStore(context)
        assertEquals(null, store.peekKind(4))
        store.save(4, WidgetConfig(kind = WidgetKind.Overview))
        assertEquals(WidgetKind.Overview, store.peekKind(4))
    }
}
