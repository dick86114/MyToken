package ai.routin.mytoken.analytics

import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.core.diagnostics.AppLogLevel
import android.os.Build
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** 设备属性仅为匿名、非个人字段；单测可注入 fake。 */
interface UsageAnalyticsDeviceInfo {
    fun arch(): String
    fun osVersion(): String
    fun locale(): String
}

/**
 * Android 设备属性：ABI、系统版本与语言地区；单字段截断到 32 字符并剔除控制字符，
 * 与服务端校验口径一致。
 */
class AndroidUsageAnalyticsDeviceInfo(
    private val supportedAbis: () -> Array<String> = { Build.SUPPORTED_ABIS },
    private val osRelease: () -> String = { Build.VERSION.RELEASE },
    private val localeTag: () -> String = { Locale.getDefault().toLanguageTag() },
) : UsageAnalyticsDeviceInfo {

    override fun arch(): String =
        supportedAbis().firstOrNull { it.isNotBlank() } ?: UsageAnalyticsReporter.DEFAULT_ARCH

    override fun osVersion(): String =
        sanitizeField(osRelease()).ifEmpty { UsageAnalyticsReporter.DEFAULT_OS_VERSION }

    override fun locale(): String =
        sanitizeField(localeTag()).ifEmpty { UsageAnalyticsReporter.DEFAULT_LOCALE }

    private fun sanitizeField(raw: String): String =
        raw.filterNot { it.isISOControl() }.trim().take(UsageAnalyticsReporter.MAX_FIELD_LENGTH)
}

/** 匿名使用统计心跳请求体；只包含契约字段，不含账号、密钥、用量或任何个人数据。 */
data class UsageAnalyticsPayload(
    val installId: String,
    val appVersion: String,
    val versionCode: Long,
    val arch: String,
    val osVersion: String,
    val locale: String,
    val schemaVersion: Int = UsageAnalyticsReporter.SCHEMA_VERSION,
    val product: String = UsageAnalyticsReporter.PRODUCT,
    val platform: String = UsageAnalyticsReporter.PLATFORM,
) {
    fun toJson(): String = JSONObject()
        .put("schemaVersion", schemaVersion)
        .put("product", product)
        .put("platform", platform)
        .put("installId", installId)
        .put("appVersion", appVersion)
        .put("versionCode", versionCode)
        .put("arch", arch)
        .put("osVersion", osVersion)
        .put("locale", locale)
        .toString()
}

/**
 * 匿名使用统计上报器。
 *
 * 行为契约：
 * - 开关（`usageAnalyticsEnabled`）默认关闭；关闭时不发任何请求、不生成 installId。
 * - 启动后尝试上报：距上次尝试 ≥ 24h，或本地记录的版本与当前版本不同（更新后首次启动）。
 * - 用户打开开关时立即尝试上报一次（不受 24h 节流限制），关闭后不再发请求。
 * - 同一次运行最多尝试一次，失败（网络异常或非 2xx）静默且同样记录 lastAttempt，
 *   不重试风暴，也不影响调用方。
 * - 请求体只有契约字段；日志只记录状态码/异常类型，不打印 installId 原文。
 */
class UsageAnalyticsReporter(
    private val transport: UsageAnalyticsTransport,
    private val store: UsageAnalyticsStore,
    private val deviceInfo: UsageAnalyticsDeviceInfo,
    private val appVersion: String,
    private val versionCode: Long,
    private val clock: () -> Long = System::currentTimeMillis,
    private val installIdGenerator: () -> String = { UUID.randomUUID().toString() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val log: (AppLogLevel, String, String?) -> Unit = { level, event, details ->
        AppLog.log(level, event, details)
    },
) {
    private val mutex = Mutex()

    /** 同一次进程运行内只尝试一次；关闭/节流跳过不消耗机会，之后打开开关仍可立即上报。 */
    private var attemptedThisRun = false

    /** 应用启动触发：遵守 24h 节流与版本变化立即上报规则。 */
    suspend fun reportOnLaunch() = attempt(force = false)

    /** 用户在设置中打开开关触发：立即尝试一次（仍受本次运行去重保护）。 */
    suspend fun reportOnEnable() = attempt(force = true)

    private suspend fun attempt(force: Boolean) {
        mutex.withLock {
            try {
                attemptLocked(force)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                // 存储等意外错误也必须静默，日志只保留异常类型。
                log(AppLogLevel.Warning, EVENT_FAILED, "error=${error.javaClass.simpleName}")
            }
        }
    }

    private suspend fun attemptLocked(force: Boolean) {
        if (attemptedThisRun) return
        val state = store.read()
        if (!state.enabled) return
        val now = clock()
        val versionChanged = state.lastReportedVersion != appVersion
        val lastAttemptAt = state.lastAttemptAtMillis
        val dueByTime = lastAttemptAt == null || now - lastAttemptAt >= THROTTLE_MILLIS
        if (!force && !versionChanged && !dueByTime) return

        attemptedThisRun = true
        val installId = store.installIdOrCreate(installIdGenerator)
        val payload = UsageAnalyticsPayload(
            installId = installId,
            appVersion = appVersion,
            versionCode = versionCode,
            arch = deviceInfo.arch(),
            osVersion = deviceInfo.osVersion(),
            locale = deviceInfo.locale(),
        )
        val request = UsageAnalyticsHttpRequest(
            method = "POST",
            url = TELEMETRY_ENDPOINT,
            headers = mapOf("Content-Type" to "application/json"),
            body = payload.toJson(),
            timeoutMillis = REQUEST_TIMEOUT_MILLIS,
        )
        val statusCode = try {
            withContext(ioDispatcher) { transport.execute(request) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            log(AppLogLevel.Warning, EVENT_FAILED, "error=${error.javaClass.simpleName}")
            null
        }
        when {
            statusCode == null -> Unit
            statusCode in 200..299 ->
                log(AppLogLevel.Info, EVENT_SUCCEEDED, "status=$statusCode")
            else ->
                log(AppLogLevel.Warning, EVENT_REJECTED, "status=$statusCode")
        }
        // 成功与失败都记录尝试：同一版本 24h 内不再重试，新版本仍会立即触发。
        store.recordAttempt(attemptAtMillis = now, version = appVersion)
    }

    companion object {
        const val TELEMETRY_ENDPOINT = "https://download.ali.idickies.cc/api/v1/telemetry"
        const val SCHEMA_VERSION = 1
        const val PRODUCT = "mytoken"
        const val PLATFORM = "android"
        const val REQUEST_TIMEOUT_MILLIS = 8_000
        const val THROTTLE_MILLIS = 24L * 60L * 60L * 1_000L
        const val MAX_FIELD_LENGTH = 32
        const val DEFAULT_ARCH = "universal"
        const val DEFAULT_OS_VERSION = "unknown"
        const val DEFAULT_LOCALE = "und"

        const val EVENT_SUCCEEDED = "usage_analytics_report_succeeded"
        const val EVENT_REJECTED = "usage_analytics_report_rejected"
        const val EVENT_FAILED = "usage_analytics_report_failed"
    }
}
