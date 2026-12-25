package ai.routin.mytoken.core.diagnostics

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

enum class AppLogLevel(val label: String) {
    Info("info"),
    Warning("warning"),
    Error("error"),
}

/**
 * 应用内的诊断日志文件。
 *
 * 用户可以在「设置 → 关于」长按导出这份日志，所以写入前必须脱敏：
 * 任何 Cookie、Token、API Key、密码、签名参数都只留字段名。
 */
class AppLogStore(
    private val directory: File,
    private val maxBytes: Int = DEFAULT_MAX_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val file: File get() = File(directory, FILE_NAME)

    private val lock = Any()

    fun log(level: AppLogLevel, event: String, details: String? = null) {
        val line = buildString {
            append(timestamp())
            append(" [").append(level.label).append("] ").append(event)
            if (!details.isNullOrEmpty()) {
                append(" - ").append(sanitize(details))
            }
            append('\n')
        }
        synchronized(lock) {
            runCatching {
                directory.mkdirs()
                file.appendText(line)
                trimToLimit()
            }
        }
    }

    fun logThrowable(event: String, throwable: Throwable) {
        log(AppLogLevel.Error, event, throwable.stackTraceToString())
    }

    fun recentText(maxCharacters: Int = DEFAULT_MAX_CHARACTERS): String {
        val text = synchronized(lock) {
            runCatching { if (file.exists()) file.readText() else "" }.getOrDefault("")
        }
        return if (maxCharacters <= 0 || text.length <= maxCharacters) {
            text
        } else {
            text.takeLast(maxCharacters)
        }
    }

    private fun timestamp(): String =
        (FORMATTER.get() ?: SimpleDateFormat(TIMESTAMP_PATTERN, Locale.getDefault()))
            .format(Date(clock()))

    /** 超过上限时只保留尾部，并切到整行边界，避免留下半行。 */
    private fun trimToLimit() {
        if (file.length() <= maxBytes) return
        val kept = file.readText().takeLast(maxBytes)
        val firstBreak = kept.indexOf('\n')
        file.writeText(if (firstBreak >= 0) kept.substring(firstBreak + 1) else kept)
    }

    private fun sanitize(raw: String): String =
        LogRedactor.redact(raw.take(MAX_DETAIL_CHARS))

    companion object {
        const val FILE_NAME = "app.log"
        const val DEFAULT_MAX_BYTES: Int = 256 * 1024
        const val DEFAULT_MAX_CHARACTERS: Int = 60_000
        private const val MAX_DETAIL_CHARS = 2_000
        private const val TIMESTAMP_PATTERN = "yyyy-MM-dd HH:mm:ss.SSS"

        private val FORMATTER = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue(): SimpleDateFormat =
                SimpleDateFormat(TIMESTAMP_PATTERN, Locale.getDefault())
        }
    }
}

/**
 * 进程级日志入口。未初始化时所有写入静默丢弃，
 * 这样独立模块的单测不会因为缺少日志设施而失败。
 */
object AppLog {
    @Volatile
    private var store: AppLogStore? = null

    /** 写日志是文件 IO；主线程路径使用异步入口，避免同步落盘阻塞 UI。默认 scope 在 Dispatchers.IO 上执行。 */
    private val asyncLogScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun init(context: Context) = install(AppLogStore(File(context.filesDir, "logs")))

    fun install(appLogStore: AppLogStore) {
        store = appLogStore
    }

    /** 仅测试使用：回到未安装存储的状态，验证未初始化路径。 */
    internal fun resetForTest() {
        store = null
    }

    fun log(level: AppLogLevel, event: String, details: String? = null) {
        store?.log(level, event, details)
    }

    fun logThrowable(event: String, throwable: Throwable) {
        store?.logThrowable(event, throwable)
    }

    /**
     * 不阻塞调用方（如主线程异常路径）；写入顺序不保证。
     * 未安装存储时直接返回不提交协程；[scope] 默认是进程级 Dispatchers.IO scope，测试可注入确定性 scope。
     */
    fun logThrowableAsync(
        event: String,
        throwable: Throwable,
        scope: CoroutineScope = asyncLogScope,
    ) {
        val target = store ?: return
        scope.launch { target.logThrowable(event, throwable) }
    }

    fun recentText(maxCharacters: Int = AppLogStore.DEFAULT_MAX_CHARACTERS): String =
        store?.recentText(maxCharacters).orEmpty()

    /** 导出时把文件原样打包，没有文件则返回 null。 */
    fun file(): File? = store?.file?.takeIf(File::exists)
}
