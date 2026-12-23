package ai.routin.mytoken.diagnostics

import ai.routin.mytoken.core.diagnostics.LogRedactor
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃日志写入器：写前统一脱敏，并按字节上限只保留最新尾部（轮转裁剪），
 * 避免循环崩溃把崩溃日志无限膨胀。
 */
internal object CrashLogWriter {
    const val FILE_NAME = "crash_log.txt"
    const val MAX_BYTES = 256 * 1024

    fun formatEntry(
        threadName: String,
        throwable: Throwable,
        nowMillis: Long = System.currentTimeMillis(),
    ): String {
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(nowMillis))
        val raw = buildString {
            append("\n=== ").append(timestamp).append(" ===\n")
            append("Thread: ").append(threadName).append('\n')
            append(throwable.stackTraceToString()).append('\n')
            throwable.cause?.let { append("Caused by:\n").append(it.stackTraceToString()).append('\n') }
        }
        return LogRedactor.redact(raw)
    }

    fun append(
        directory: File,
        entry: String,
        maxBytes: Int = MAX_BYTES,
    ): File {
        directory.mkdirs()
        val file = File(directory, FILE_NAME)
        val existing = if (file.exists()) runCatching { file.readText() }.getOrDefault("") else ""
        val sanitized = LogRedactor.redact(entry)
        val combined = existing + sanitized
        file.writeText(trimToTail(combined, maxBytes))
        return file
    }

    internal fun trimToTail(text: String, maxBytes: Int): String {
        if (maxBytes <= 0) return ""
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return text
        val tail = String(bytes.copyOfRange(bytes.size - maxBytes, bytes.size), Charsets.UTF_8)
        val firstBreak = tail.indexOf('\n')
        return if (firstBreak >= 0) tail.substring(firstBreak + 1) else tail
    }
}
