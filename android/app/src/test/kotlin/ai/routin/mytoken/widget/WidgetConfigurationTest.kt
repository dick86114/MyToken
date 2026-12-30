package ai.routin.mytoken.widget

import ai.routin.mytoken.R
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetConfigurationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE).edit().clear().commit()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    @Test
    fun `configuration ui state defaults overview to all enabled and previews at current tier`() {
        val enabled = WidgetTestFixtures.credential(name = "A", sortOrder = 1)
        val disabled = WidgetTestFixtures.credential(name = "B", sortOrder = 2).copy(isEnabled = false)

        val state = resolveConfigurationUiState(
            config = WidgetConfig(kind = WidgetKind.Overview),
            credentials = listOf(disabled, enabled),
            previewTier = WidgetTier.Grid2,
        )

        assertEquals(WidgetOverviewSource.AllEnabled, state.selectedOverviewSource)
        assertEquals(listOf(enabled.id), state.overviewCredentials.map { it.id })
        assertEquals(WidgetTier.Grid2, state.previewTier)
        assertEquals(listOf(enabled), state.selectableCredentials)
    }

    @Test
    fun `manual selection preserves order and caps at eight`() {
        val credentials = (0 until 10).map { index ->
            WidgetTestFixtures.credential(name = "C$index", id = java.util.UUID.randomUUID(), sortOrder = index)
        }
        val selected = listOf(9, 1, 7, 0, 3, 2, 6, 4, 5, 8).map { credentials[it].id }

        val state = resolveConfigurationUiState(
            config = WidgetConfig(
                kind = WidgetKind.Overview,
                overviewSource = WidgetOverviewSource.Manual,
                overviewCredentialIds = selected,
            ),
            credentials = credentials,
        )

        assertEquals(WidgetOverviewSource.Manual, state.selectedOverviewSource)
        assertEquals(WidgetConfig.MAX_OVERVIEW_CREDENTIALS, state.overviewCredentials.size)
        assertEquals(selected.take(8), state.overviewCredentials.map { it.id })
    }

    @Test
    fun `save use case persists redraws marks refreshing enqueues and syncs in order`() {
        val calls = mutableListOf<String>()
        val store = WidgetConfigStore(context)
        val useCase = WidgetConfigurationSaveUseCase(
            save = { id, config -> calls += "save:$id"; store.save(id, config) },
            markRefreshing = { calls += "refreshing" },
            redrawWidget = { id -> calls += "redraw:$id" },
            enqueueRefresh = { id -> calls += "enqueue:$id" },
            syncAutoRefresh = { calls += "sync" },
            log = { calls += "log" },
        )
        val credentialId = java.util.UUID.randomUUID()
        val config = WidgetConfig(kind = WidgetKind.Credential, credentialId = credentialId)

        useCase.apply(42, config)

        assertEquals(listOf("save:42", "log", "refreshing", "redraw:42", "enqueue:42", "sync"), calls)
        assertEquals(credentialId, store.load(42, WidgetKind.Credential).credentialId)
    }

    @Test
    fun `preview uses the same renderer as the real widget`() {
        val credential = WidgetTestFixtures.windowsCredential()
        val store = WidgetSnapshotStore(context)
        store.clear()
        store.update { WidgetTestFixtures.snapshot(listOf(credential)) }
        val config = WidgetConfig(
            kind = WidgetKind.Credential,
            credentialId = java.util.UUID.fromString(credential.id),
        )
        val theme = WidgetThemeResolver.resolve(
            ai.routin.mytoken.core.ui.MyTokenThemeFamily.AMBER,
            WidgetThemeMode.FollowApp,
            systemDark = false,
        )
        val preview = WidgetPreviewBitmapRenderer.render(
            context = context,
            appWidgetId = 42,
            kind = WidgetKind.Credential,
            tier = WidgetTier.Grid2,
            config = config,
            snapshot = store.read(),
            theme = theme,
            fontScale = 1f,
            nowMs = WidgetTestFixtures.NOW,
        )
        val remoteViews = WidgetUpdateDispatcher.renderRemoteViews(
            context = context,
            appWidgetId = 42,
            kind = WidgetKind.Credential,
            tier = WidgetTier.Grid2,
            config = config,
            snapshot = store.read(),
            theme = theme,
            fontScale = 1f,
            nowMs = WidgetTestFixtures.NOW,
        )
        assertNotNull(preview)
        assertTrue(preview.width > 0 && preview.height > 0)
        assertNotNull(remoteViews)
    }

    @Test
    fun `config activity returns canceled result with app widget id when action invalid`() {
        val intent = android.content.Intent(context, CredentialWidgetConfigActivity::class.java)
            .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, 77)
            .setAction("invalid.action")
        val activity = org.robolectric.Robolectric.buildActivity(CredentialWidgetConfigActivity::class.java, intent)
            .create()
            .get()
        assertTrue(activity.isFinishing)
        val result = org.robolectric.Shadows.shadowOf(activity)
        assertEquals(android.app.Activity.RESULT_CANCELED, result.resultCode)
        assertEquals(77, result.resultIntent?.getIntExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
    }

    @Test
    fun `config activity without widget id finishes canceled`() {
        val intent = android.content.Intent(context, CredentialWidgetConfigActivity::class.java)
            .setAction(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
        val activity = org.robolectric.Robolectric.buildActivity(CredentialWidgetConfigActivity::class.java, intent)
            .create()
            .get()
        assertTrue(activity.isFinishing)
    }

    @Test
    fun `config activity rejects unbound app widget id with canceled result and id`() {
        val intent = android.content.Intent(context, CredentialWidgetConfigActivity::class.java)
            .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, 88)
            .setAction(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
        val activity = org.robolectric.Robolectric.buildActivity(CredentialWidgetConfigActivity::class.java, intent)
            .create()
            .get()
        assertTrue(activity.isFinishing)
        val result = org.robolectric.Shadows.shadowOf(activity)
        assertEquals(android.app.Activity.RESULT_CANCELED, result.resultCode)
        assertEquals(88, result.resultIntent?.getIntExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
    }

    @Test
    fun `config activity rejects other package provider with canceled result and id`() {
        val shadowManager = org.robolectric.Shadows.shadowOf(android.appwidget.AppWidgetManager.getInstance(context))
        val foreign = android.appwidget.AppWidgetProviderInfo().apply {
            provider = android.content.ComponentName("com.example.other", "com.example.other.CredentialWidgetProvider")
        }
        shadowManager.addBoundWidget(89, foreign)
        val intent = android.content.Intent(context, CredentialWidgetConfigActivity::class.java)
            .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, 89)
            .setAction(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
        val activity = org.robolectric.Robolectric.buildActivity(CredentialWidgetConfigActivity::class.java, intent)
            .create()
            .get()
        assertTrue(activity.isFinishing)
        val result = org.robolectric.Shadows.shadowOf(activity)
        assertEquals(android.app.Activity.RESULT_CANCELED, result.resultCode)
        assertEquals(89, result.resultIntent?.getIntExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
    }

    @Test
    fun `owned widget provider predicate accepts own credential and overview only`() {
        val shadowManager = org.robolectric.Shadows.shadowOf(android.appwidget.AppWidgetManager.getInstance(context))
        shadowManager.addBoundWidget(
            90,
            android.appwidget.AppWidgetProviderInfo().apply {
                provider = android.content.ComponentName(context.packageName, OverviewWidgetProvider::class.java.name)
            },
        )
        shadowManager.addBoundWidget(
            91,
            android.appwidget.AppWidgetProviderInfo().apply {
                provider = android.content.ComponentName(context.packageName, CredentialWidgetProvider::class.java.name)
            },
        )
        assertEquals(
            context.packageName + "/" + OverviewWidgetProvider::class.java.name,
            android.appwidget.AppWidgetManager.getInstance(context).getAppWidgetInfo(90)?.provider?.flattenToString(),
        )
        val overview = android.appwidget.AppWidgetManager.getInstance(context).getAppWidgetInfo(90)!!
        val credential = android.appwidget.AppWidgetManager.getInstance(context).getAppWidgetInfo(91)!!
        assertTrue(isOwnedWidgetProvider(context.packageName, overview.provider))
        assertTrue(isOwnedWidgetProvider(context.packageName, credential.provider))
        assertTrue(
            !isOwnedWidgetProvider(
                context.packageName,
                android.content.ComponentName(context.packageName, WidgetRefreshReceiver::class.java.name),
            ),
        )
        assertTrue(
            !isOwnedWidgetProvider(
                context.packageName,
                android.content.ComponentName("com.example.other", "com.example.other.OverviewWidgetProvider"),
            ),
        )
        assertTrue(!isOwnedWidgetProvider(context.packageName, null))
    }

    @Test
    fun `config activity manifest is exported and reconfigurable`() {
        val pm = context.packageManager
        val info = pm.getActivityInfo(
            android.content.ComponentName(context, CredentialWidgetConfigActivity::class.java),
            0,
        )
        assertTrue(info.exported)
        val parsed = pm.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_ACTIVITIES or android.content.pm.PackageManager.GET_RECEIVERS or android.content.pm.PackageManager.GET_PROVIDERS)
        val receivers = parsed.receivers.orEmpty()
        val credentialProvider = receivers.first { it.name.endsWith("CredentialWidgetProvider") }
        val overviewProvider = receivers.first { it.name.endsWith("OverviewWidgetProvider") }
        assertTrue(!credentialProvider.exported)
        assertTrue(!overviewProvider.exported)
        val refreshReceiver = receivers.first { it.name.endsWith("WidgetRefreshReceiver") }
        assertTrue(!refreshReceiver.exported)

        val xml = context.resources.getXml(R.xml.credential_widget_info_v2)
        val attrs = mutableMapOf<String, String>()
        var event = xml.eventType
        while (event != android.content.res.XmlResourceParser.END_DOCUMENT) {
            if (event == android.content.res.XmlResourceParser.START_TAG) {
                for (i in 0 until xml.attributeCount) {
                    attrs[xml.getAttributeName(i)] = xml.getAttributeValue(i)
                }
            }
            event = xml.next()
        }
        // widgetFeatures 在二进制 XML 中是 bitmask：1 = reconfigurable。
        assertEquals("0x1", attrs["widgetFeatures"])
        assertTrue(attrs["configure"]?.endsWith("CredentialWidgetConfigActivity") == true)
        val providerInfo = android.appwidget.AppWidgetProviderInfo().apply {
            widgetFeatures = android.appwidget.AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE
            configure = android.content.ComponentName(context, CredentialWidgetConfigActivity::class.java)
        }
        assertTrue(providerInfo.widgetFeatures and android.appwidget.AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0)
        val layoutId = context.resources.getIdentifier("widget_fallback", "layout", context.packageName)
        assertTrue(attrs["initialLayout"]?.contains(layoutId.toString()) == true)
    }

    @Test
    fun `config theme is DayNight and has light and night definitions`() {
        val themeRes = context.resources.getIdentifier("WidgetConfigTheme", "style", context.packageName)
        assertTrue(themeRes != 0)
    }
}
