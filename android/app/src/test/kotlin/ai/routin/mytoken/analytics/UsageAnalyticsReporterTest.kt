package ai.routin.mytoken.analytics

import ai.routin.mytoken.core.diagnostics.AppLogLevel
import ai.routin.mytoken.data.preferences.UsageAnalyticsStoredState
import android.os.Build
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UsageAnalyticsReporterTest {

    private val baseTime = 1_700_000_000_000L
    private val fixedUuid = "11111111-2222-4333-8444-555555555555"
    private val contractKeys = setOf(
        "schemaVersion",
        "product",
        "platform",
        "installId",
        "appVersion",
        "versionCode",
        "arch",
        "osVersion",
        "locale",
    )

    private fun reporter(
        store: FakeUsageAnalyticsStore,
        transport: FakeUsageAnalyticsTransport,
        appVersion: String = "6.6.0",
        versionCode: Long = 6600L,
        now: () -> Long = { baseTime },
        installIdGenerator: () -> String = { fixedUuid },
        deviceInfo: UsageAnalyticsDeviceInfo = FakeDeviceInfo(),
        ioDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        log: (AppLogLevel, String, String?) -> Unit = { _, _, _ -> },
    ) = UsageAnalyticsReporter(
        transport = transport,
        store = store,
        deviceInfo = deviceInfo,
        appVersion = appVersion,
        versionCode = versionCode,
        clock = now,
        installIdGenerator = installIdGenerator,
        ioDispatcher = ioDispatcher,
        log = log,
    )

    @Test
    fun defaultDisabledSendsNoRequestsAndGeneratesNoInstallId() = runBlocking {
        val store = FakeUsageAnalyticsStore()
        val transport = FakeUsageAnalyticsTransport()
        var generated = 0
        val reporter = reporter(
            store = store,
            transport = transport,
            installIdGenerator = {
                generated += 1
                fixedUuid
            },
        )

        reporter.reportOnLaunch()
        reporter.reportOnEnable()

        assertTrue(transport.requests.isEmpty())
        assertEquals(0, generated)
        assertNull(store.state.installId)
    }

    @Test
    fun enabledLaunchPostsContractPayload() = runBlocking {
        val store = FakeUsageAnalyticsStore(UsageAnalyticsStoredState(enabled = true))
        val transport = FakeUsageAnalyticsTransport(status = 204)
        val logs = mutableListOf<String>()
        val reporter = reporter(
            store = store,
            transport = transport,
            log = { level, event, details ->
                logs += "${level.name}|$event|${details.orEmpty()}"
            },
        )

        reporter.reportOnLaunch()

        assertEquals(1, transport.requests.size)
        val request = transport.requests.single()
        assertEquals("POST", request.method)
        assertEquals("https://download.ali.idickies.cc/api/v1/telemetry", request.url)
        assertEquals(UsageAnalyticsReporter.TELEMETRY_ENDPOINT, request.url)
        assertEquals("application/json", request.headers["Content-Type"])
        assertTrue("timeout 应 ≤ 8s", request.timeoutMillis <= 8_000)
        assertEquals(8_000, request.timeoutMillis)

        val json = JSONObject(request.body)
        assertEquals(contractKeys, json.keys().asSequence().toSet())
        assertEquals(1, json.getInt("schemaVersion"))
        assertEquals("mytoken", json.getString("product"))
        assertEquals("android", json.getString("platform"))
        assertEquals(fixedUuid, json.getString("installId"))
        assertEquals("6.6.0", json.getString("appVersion"))
        assertTrue(json.get("versionCode") is Number)
        assertEquals(6600L, json.getLong("versionCode"))
        assertEquals("arm64-v8a", json.getString("arch"))
        assertEquals("15", json.getString("osVersion"))
        assertEquals("zh-CN", json.getString("locale"))

        assertEquals(fixedUuid, store.state.installId)
        assertEquals(baseTime, store.state.lastAttemptAtMillis)
        assertEquals("6.6.0", store.state.lastReportedVersion)
        assertTrue(logs.any { it.contains(UsageAnalyticsReporter.EVENT_SUCCEEDED) && it.contains("status=204") })
        assertTrue("日志不得包含 installId 原文", logs.none { it.contains(fixedUuid) })
    }

    @Test
    fun installIdIsGeneratedOncePersistedAndStableAcrossRuns() = runBlocking {
        val store = FakeUsageAnalyticsStore(UsageAnalyticsStoredState(enabled = true))
        val transport = FakeUsageAnalyticsTransport()
        var generated = 0
        var now = baseTime

        reporter(
            store = store,
            transport = transport,
            now = { now },
            installIdGenerator = {
                generated += 1
                fixedUuid
            },
        ).reportOnLaunch()

        assertEquals(1, generated)
        assertEquals(fixedUuid, store.state.installId)

        now += UsageAnalyticsReporter.THROTTLE_MILLIS
        reporter(
            store = store,
            transport = transport,
            now = { now },
            installIdGenerator = {
                generated += 1
                "22222222-3333-4444-8555-666666666666"
            },
        ).reportOnLaunch()

        assertEquals(2, transport.requests.size)
        assertEquals(1, generated)
        val ids = transport.requests.map { JSONObject(it.body).getString("installId") }
        assertEquals(listOf(fixedUuid, fixedUuid), ids)
        assertEquals(fixedUuid, store.state.installId)
    }

    @Test
    fun defaultInstallIdGeneratorProducesPersistedUuidV4() = runBlocking {
        val store = FakeUsageAnalyticsStore(UsageAnalyticsStoredState(enabled = true))
        val transport = FakeUsageAnalyticsTransport(status = 204)

        reporter(
            store = store,
            transport = transport,
            installIdGenerator = { UUID.randomUUID().toString() },
        ).reportOnLaunch()

        val installId = requireNotNull(store.state.installId)
        val parsed = UUID.fromString(installId)
        assertEquals(4, parsed.version())
        assertEquals(2, parsed.variant())
        assertEquals(installId, JSONObject(transport.requests.single().body).getString("installId"))
    }

    @Test
    fun launchReportsOnlyWhenDueByTwentyFourHours() = runBlocking {
        val store = FakeUsageAnalyticsStore(
            UsageAnalyticsStoredState(
                enabled = true,
                installId = fixedUuid,
                lastAttemptAtMillis = baseTime,
                lastReportedVersion = "6.6.0",
            ),
        )
        val transport = FakeUsageAnalyticsTransport(status = 204)
        var now = baseTime + 23L * 60L * 60L * 1_000L
        val reporter = reporter(store = store, transport = transport, now = { now })

        reporter.reportOnLaunch()
        assertTrue(transport.requests.isEmpty())

        now = baseTime + UsageAnalyticsReporter.THROTTLE_MILLIS - 1L
        reporter.reportOnLaunch()
        assertTrue(transport.requests.isEmpty())

        now = baseTime + UsageAnalyticsReporter.THROTTLE_MILLIS
        reporter.reportOnLaunch()
        assertEquals(1, transport.requests.size)
        assertEquals(now, store.state.lastAttemptAtMillis)

        // 成功后的下一次启动仍在 24h 窗口内，不再上报。
        val nextRunTime = now + 23L * 60L * 60L * 1_000L
        reporter(store = store, transport = transport, now = { nextRunTime }).reportOnLaunch()
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun versionChangeReportsImmediatelyEvenWithinThrottleWindow() = runBlocking {
        val store = FakeUsageAnalyticsStore(
            UsageAnalyticsStoredState(
                enabled = true,
                installId = fixedUuid,
                lastAttemptAtMillis = baseTime - 60L * 60L * 1_000L,
                lastReportedVersion = "6.5.9",
            ),
        )
        val transport = FakeUsageAnalyticsTransport(status = 204)

        reporter(
            store = store,
            transport = transport,
            appVersion = "6.6.0",
            versionCode = 6600L,
            now = { baseTime },
        ).reportOnLaunch()

        assertEquals(1, transport.requests.size)
        val json = JSONObject(transport.requests.single().body)
        assertEquals("6.6.0", json.getString("appVersion"))
        assertEquals(6600L, json.getLong("versionCode"))
        assertEquals(baseTime, store.state.lastAttemptAtMillis)
        assertEquals("6.6.0", store.state.lastReportedVersion)
    }

    @Test
    fun sameRunDoesNotRepeatRequests() = runBlocking {
        val store = FakeUsageAnalyticsStore(UsageAnalyticsStoredState(enabled = true))
        val transport = FakeUsageAnalyticsTransport(status = 204)
        val reporter = reporter(store = store, transport = transport)

        reporter.reportOnLaunch()
        reporter.reportOnLaunch()
        reporter.reportOnEnable()

        assertEquals(1, transport.requests.size)
    }

    @Test
    fun enablingSwitchReportsImmediatelyOnceAndDisablingStopsRequests() = runBlocking {
        val store = FakeUsageAnalyticsStore(UsageAnalyticsStoredState(enabled = false))
        val transport = FakeUsageAnalyticsTransport(status = 204)
        var now = baseTime
        val reporter = reporter(store = store, transport = transport, now = { now })

        reporter.reportOnLaunch()
        assertTrue(transport.requests.isEmpty())

        store.state = store.state.copy(enabled = true)
        reporter.reportOnEnable()
        assertEquals(1, transport.requests.size)
        assertEquals(fixedUuid, store.state.installId)

        // 同一次运行再次调用（开关重复切换/启动回调）不会重复刷请求。
        reporter.reportOnEnable()
        reporter.reportOnLaunch()
        assertEquals(1, transport.requests.size)

        // 关闭开关后，即便是新的运行且已过 24h，也绝不发请求。
        store.state = store.state.copy(enabled = false)
        now += UsageAnalyticsReporter.THROTTLE_MILLIS
        val nextRun = reporter(store = store, transport = transport, now = { now })
        nextRun.reportOnLaunch()
        nextRun.reportOnEnable()
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun enablingSwitchReportsImmediatelyEvenWhenThrottleWindowIsActive() = runBlocking {
        val store = FakeUsageAnalyticsStore(
            UsageAnalyticsStoredState(
                enabled = true,
                installId = fixedUuid,
                lastAttemptAtMillis = baseTime - 60_000L,
                lastReportedVersion = "6.6.0",
            ),
        )
        val transport = FakeUsageAnalyticsTransport(status = 204)
        val reporter = reporter(store = store, transport = transport, now = { baseTime })

        reporter.reportOnLaunch()
        assertTrue(transport.requests.isEmpty())

        reporter.reportOnEnable()
        assertEquals(1, transport.requests.size)
        assertEquals(baseTime, store.state.lastAttemptAtMillis)
    }

    @Test
    fun networkFailureIsSilentUpdatesLastAttemptAndDoesNotStorm() = runBlocking {
        val store = FakeUsageAnalyticsStore(UsageAnalyticsStoredState(enabled = true))
        val transport = FakeUsageAnalyticsTransport(failure = IOException("offline"))
        val logs = mutableListOf<String>()
        var now = baseTime
        val reporter = reporter(
            store = store,
            transport = transport,
            now = { now },
            log = { level, event, details ->
                logs += "${level.name}|$event|${details.orEmpty()}"
            },
        )

        reporter.reportOnLaunch()

        assertEquals(1, transport.requests.size)
        assertEquals(baseTime, store.state.lastAttemptAtMillis)
        assertEquals("6.6.0", store.state.lastReportedVersion)
        assertEquals(fixedUuid, store.state.installId)
        assertTrue(logs.any { it.contains("IOException") })
        assertTrue("日志不得包含 installId 原文", logs.none { it.contains(fixedUuid) })

        // 本次运行不重试；下一次运行 24h 内被节流。
        reporter.reportOnLaunch()
        assertEquals(1, transport.requests.size)
        now = baseTime + 23L * 60L * 60L * 1_000L
        reporter(store = store, transport = transport, now = { now }).reportOnLaunch()
        assertEquals(1, transport.requests.size)

        // 超过 24h 后只再尝试一次，不会风暴式重试。
        now = baseTime + UsageAnalyticsReporter.THROTTLE_MILLIS
        reporter(store = store, transport = transport, now = { now }).reportOnLaunch()
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun non2xxResponseIsSilentUpdatesLastAttemptAndDoesNotStorm() = runBlocking {
        val store = FakeUsageAnalyticsStore(UsageAnalyticsStoredState(enabled = true))
        val transport = FakeUsageAnalyticsTransport(status = 500)
        val logs = mutableListOf<String>()
        var now = baseTime
        val reporter = reporter(
            store = store,
            transport = transport,
            now = { now },
            log = { level, event, details ->
                logs += "${level.name}|$event|${details.orEmpty()}"
            },
        )

        reporter.reportOnLaunch()

        assertEquals(1, transport.requests.size)
        assertEquals(baseTime, store.state.lastAttemptAtMillis)
        assertEquals("6.6.0", store.state.lastReportedVersion)
        assertTrue(logs.any { it.contains("status=500") })
        assertTrue("日志不得包含 installId 原文", logs.none { it.contains(fixedUuid) })

        now += 60_000L
        reporter(store = store, transport = transport, now = { now }).reportOnLaunch()
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun transportRunsOnInjectedIoDispatcher() = runBlocking {
        val store = FakeUsageAnalyticsStore(UsageAnalyticsStoredState(enabled = true))
        val transport = FakeUsageAnalyticsTransport(status = 204)
        val executor = Executors.newSingleThreadExecutor()
        val dispatcher = executor.asCoroutineDispatcher()
        try {
            reporter(
                store = store,
                transport = transport,
                ioDispatcher = dispatcher,
            ).reportOnLaunch()

            assertEquals(1, transport.requests.size)
            assertSame(dispatcher, transport.capturedDispatcher)
        } finally {
            dispatcher.close()
        }
    }

    @Test
    fun deviceInfoFallsBackAndSanitizesFieldsToContractLimits() {
        val info = AndroidUsageAnalyticsDeviceInfo(
            supportedAbis = { emptyArray() },
            osRelease = { "1".repeat(40) },
            localeTag = { "\u0001zh-CN" },
        )

        assertEquals("universal", info.arch())
        assertEquals(32, info.osVersion().length)
        assertEquals("zh-CN", info.locale())
    }

    @Test
    fun deviceInfoDefaultsMatchAndroidBuildAndLocale() {
        val info = AndroidUsageAnalyticsDeviceInfo()

        assertEquals(Build.SUPPORTED_ABIS.firstOrNull() ?: "universal", info.arch())
        assertEquals(Build.VERSION.RELEASE, info.osVersion())
        assertEquals(Locale.getDefault().toLanguageTag(), info.locale())
    }
}

private class FakeUsageAnalyticsStore(
    initial: UsageAnalyticsStoredState = UsageAnalyticsStoredState(),
) : UsageAnalyticsStore {
    var state: UsageAnalyticsStoredState = initial

    override suspend fun read(): UsageAnalyticsStoredState = state

    override suspend fun installIdOrCreate(generator: () -> String): String {
        state.installId?.takeIf(String::isNotBlank)?.let { return it }
        return generator().also { state = state.copy(installId = it) }
    }

    override suspend fun recordAttempt(attemptAtMillis: Long, version: String) {
        state = state.copy(
            lastAttemptAtMillis = attemptAtMillis,
            lastReportedVersion = version,
        )
    }
}

private class FakeUsageAnalyticsTransport(
    private val status: Int = 204,
    private val failure: Throwable? = null,
) : UsageAnalyticsTransport {
    val requests = mutableListOf<UsageAnalyticsHttpRequest>()
    var capturedDispatcher: ContinuationInterceptor? = null

    override suspend fun execute(request: UsageAnalyticsHttpRequest): Int {
        capturedDispatcher = currentCoroutineContext()[ContinuationInterceptor]
        requests += request
        failure?.let { throw it }
        return status
    }
}

private class FakeDeviceInfo(
    private val archValue: String = "arm64-v8a",
    private val osVersionValue: String = "15",
    private val localeValue: String = "zh-CN",
) : UsageAnalyticsDeviceInfo {
    override fun arch(): String = archValue
    override fun osVersion(): String = osVersionValue
    override fun locale(): String = localeValue
}
