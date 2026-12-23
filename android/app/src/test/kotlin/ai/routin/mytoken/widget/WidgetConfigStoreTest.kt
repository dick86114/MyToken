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

    @Test
    fun `legacy credential selection migrates without losing widget id`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val credentialId = UUID.randomUUID()
        context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
            .edit()
            .putString("credential_7", credentialId.toString())
            .commit()
        val store = WidgetConfigStore(context)

        val config = store.load(appWidgetId = 7, kind = WidgetKind.Credential)

        assertEquals(WidgetKind.Credential, config.kind)
        assertEquals(credentialId, config.credentialId)
        assertEquals(WidgetDisplayStyle.Auto, config.style)
        assertEquals(null, config.primaryMetricId)
        assertEquals(WidgetThemeMode.FollowApp, config.themeMode)
        assertEquals(WidgetAutoRefreshInterval.Min30, config.autoRefreshInterval)
        assertEquals(WidgetSizePreference.Auto, config.sizePreference)
        assertNotNull(
            context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
                .getString("credential_7", null)
        )
    }

    @Test
    fun `old v2 config without new fields decodes defaults and keeps legacy fields`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val credentialId = UUID.randomUUID()
        val legacyJson = """
            {
              "kind": "Credential",
              "credentialId": "$credentialId",
              "overviewCredentialIds": [],
              "style": "ScanBand",
              "primaryMetricId": "five-hour",
              "overviewSource": "Manual"
            }
        """.trimIndent()
        context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
            .edit()
            .putString("config_21", legacyJson)
            .commit()

        val config = WidgetConfigStore(context).load(21, WidgetKind.Credential)

        assertEquals(WidgetKind.Credential, config.kind)
        assertEquals(credentialId, config.credentialId)
        assertEquals(WidgetDisplayStyle.ScanBand, config.style)
        assertEquals("five-hour", config.primaryMetricId)
        assertEquals(WidgetOverviewSource.Manual, config.overviewSource)
        assertEquals(WidgetThemeMode.FollowApp, config.themeMode)
        assertEquals(WidgetAutoRefreshInterval.Min30, config.autoRefreshInterval)
        assertEquals(WidgetSizePreference.Auto, config.sizePreference)
    }

    @Test
    fun `size preference round trips through storage for every value`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = WidgetConfigStore(context)
        WidgetSizePreference.entries.forEach { preference ->
            val appWidgetId = 100 + preference.ordinal
            val config = WidgetConfig(
                kind = WidgetKind.Credential,
                credentialId = UUID.randomUUID(),
                sizePreference = preference,
            )

            store.save(appWidgetId, config)

            assertEquals(config, store.load(appWidgetId, WidgetKind.Credential))
            val raw = JSONObject(
                context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
                    .getString("config_$appWidgetId", null)!!
            )
            assertEquals(preference.name, raw.getString("sizePreference"))
        }
    }

    @Test
    fun `theme mode and auto refresh round trip through storage`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = WidgetConfigStore(context)
        val config = WidgetConfig(
            kind = WidgetKind.Credential,
            credentialId = UUID.randomUUID(),
            themeMode = WidgetThemeMode.Dark,
            autoRefreshInterval = WidgetAutoRefreshInterval.Min60,
        )

        store.save(12, config)

        assertEquals(config, store.load(12, WidgetKind.Credential))
        val raw = JSONObject(
            context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
                .getString("config_12", null)!!
        )
        assertEquals("Dark", raw.getString("themeMode"))
        assertEquals("Min60", raw.getString("autoRefreshInterval"))
    }

    @Test
    fun `manual overview is capped at eight credentials and preserves order`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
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
        val store = WidgetConfigStore(context)
        val legacyId = UUID.randomUUID()
        context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
            .edit()
            .putString("credential_1", legacyId.toString())
            .commit()
        store.save(
            2,
            WidgetConfig(
                kind = WidgetKind.Credential,
                credentialId = UUID.randomUUID(),
                autoRefreshInterval = WidgetAutoRefreshInterval.Min15,
            ),
        )
        store.save(
            3,
            WidgetConfig(
                kind = WidgetKind.Overview,
                overviewSource = WidgetOverviewSource.AllEnabled,
                autoRefreshInterval = WidgetAutoRefreshInterval.Off,
            ),
        )

        val all = store.loadAll()

        assertEquals(3, all.size)
        assertTrue(all.any { it.credentialId == legacyId })
        assertEquals(
            WidgetAutoRefreshInterval.Min15,
            all.first { it.autoRefreshInterval == WidgetAutoRefreshInterval.Min15 }.autoRefreshInterval,
        )
        // legacy_1 已迁移写入 config_1 后，不会在 loadAll 中重复出现。
        store.load(1, WidgetKind.Credential)
        assertEquals(3, store.loadAll().size)
    }

    @Test
    fun `corrupt v2 config falls back to automatic credential widget`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
            .edit()
            .putString("config_11", "{not-json")
            .commit()

        val config = WidgetConfigStore(context).load(11, WidgetKind.Credential)

        assertEquals(WidgetConfig(kind = WidgetKind.Credential), config)
    }

    @Test
    fun `unknown new enum values fall back instead of dropping the config`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val credentialId = UUID.randomUUID()
        val json = """
            {
              "kind": "Credential",
              "credentialId": "$credentialId",
              "style": "FutureStyle",
              "overviewSource": "FutureSource",
              "themeMode": "FutureMode",
              "autoRefreshInterval": "Min5",
              "sizePreference": "FutureSize"
            }
        """.trimIndent()
        context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
            .edit()
            .putString("config_31", json)
            .commit()

        val config = WidgetConfigStore(context).load(31, WidgetKind.Credential)

        assertEquals(credentialId, config.credentialId)
        assertEquals(WidgetDisplayStyle.Auto, config.style)
        assertEquals(WidgetOverviewSource.AllEnabled, config.overviewSource)
        assertEquals(WidgetThemeMode.FollowApp, config.themeMode)
        assertEquals(WidgetAutoRefreshInterval.Min30, config.autoRefreshInterval)
        assertEquals(WidgetSizePreference.Auto, config.sizePreference)
    }

    @Test
    fun `deleting a widget removes both config and legacy keys`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = WidgetConfigStore(context)
        val credentialId = UUID.randomUUID()
        context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
            .edit()
            .putString("credential_41", credentialId.toString())
            .commit()
        store.load(41, WidgetKind.Credential)

        store.remove(41)

        val prefs = context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
        assertEquals(null, prefs.getString("config_41", null))
        assertEquals(null, prefs.getString("credential_41", null))
        assertTrue(store.loadAll().isEmpty())
    }

    @Test
    fun `pruneMissingCredentials clears deleted single credential overview ids and legacy keys`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = WidgetConfigStore(context)
        val kept = UUID.randomUUID()
        val removed = UUID.randomUUID()
        val hidden = UUID.randomUUID()
        store.save(
            1,
            WidgetConfig(kind = WidgetKind.Credential, credentialId = removed),
        )
        store.save(
            2,
            WidgetConfig(kind = WidgetKind.Credential, credentialId = kept),
        )
        store.save(
            3,
            WidgetConfig(
                kind = WidgetKind.Overview,
                overviewSource = WidgetOverviewSource.Manual,
                overviewCredentialIds = listOf(kept, removed, hidden),
            ),
        )
        context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
            .edit()
            .putString("credential_4", removed.toString())
            .putString("credential_5", kept.toString())
            .commit()

        store.pruneMissingCredentials(setOf(kept))

        assertEquals(null, store.load(1, WidgetKind.Credential).credentialId)
        assertEquals(kept, store.load(2, WidgetKind.Credential).credentialId)
        assertEquals(listOf(kept), store.load(3, WidgetKind.Overview).overviewCredentialIds)
        val prefs = context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE)
        assertEquals(null, prefs.getString("credential_4", null))
        assertEquals(kept.toString(), prefs.getString("credential_5", null))
        // 再次 prune 幂等。
        val before = store.load(3, WidgetKind.Overview)
        store.pruneMissingCredentials(setOf(kept))
        assertEquals(before, store.load(3, WidgetKind.Overview))
    }
}
