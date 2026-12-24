package ai.routin.mytoken.analytics

import java.net.HttpURLConnection
import java.net.URI

/** 一次匿名统计心跳请求；`toString` 不输出请求体，避免 installId 出现在日志里。 */
data class UsageAnalyticsHttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val body: String,
    val timeoutMillis: Int,
) {
    override fun toString(): String =
        "UsageAnalyticsHttpRequest(method=$method, url=$url, " +
            "headers=${headers.keys.sorted()}, timeoutMillis=$timeoutMillis, " +
            "bodyBytes=${body.toByteArray(Charsets.UTF_8).size})"
}

/** 可注入传输层：单测用 fake 断言请求字段与失败行为，生产使用 HttpURLConnection。 */
fun interface UsageAnalyticsTransport {
    /** 返回 HTTP 状态码；网络异常由实现抛出，由上报器统一静默处理。 */
    suspend fun execute(request: UsageAnalyticsHttpRequest): Int
}

/**
 * 基于 Android 内置 [HttpURLConnection] 的实现：不重定向、不缓存，
 * 连接与读取超时都受 8 秒上限约束。
 */
class HttpUrlConnectionUsageAnalyticsTransport(
    private val connectTimeoutMillis: Int = UsageAnalyticsReporter.REQUEST_TIMEOUT_MILLIS,
) : UsageAnalyticsTransport {

    override suspend fun execute(request: UsageAnalyticsHttpRequest): Int {
        var connection: HttpURLConnection? = null
        try {
            connection = (URI(request.url).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = request.method
                connectTimeout = minOf(connectTimeoutMillis, request.timeoutMillis)
                readTimeout = request.timeoutMillis
                instanceFollowRedirects = false
                useCaches = false
                doOutput = true
            }
            request.headers.forEach { (name, value) ->
                connection.setRequestProperty(name, value)
            }
            val body = request.body.toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            val statusCode = connection.responseCode
            runCatching {
                val stream = if (statusCode in 200..299) {
                    connection.inputStream
                } else {
                    connection.errorStream
                }
                stream?.close()
            }
            return statusCode
        } finally {
            connection?.disconnect()
        }
    }
}
