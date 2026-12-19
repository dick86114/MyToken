package ai.routin.mytoken.feature.serversync

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout

/**
 * 一次服务器同步 HTTP 请求。`toString` 只暴露请求头名称和请求体字节数，
 * 不包含 Cookie、密码或响应内容，避免被日志打印泄露。
 */
data class ServerSyncHttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null,
    val timeoutMillis: Int = DEFAULT_TIMEOUT_MILLIS,
) {
    override fun toString(): String =
        "ServerSyncHttpRequest(method=$method, url=$url, " +
            "headers=${headers.keys.sorted()}, bodyBytes=${body?.size ?: 0})"

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 15_000
    }
}

/** 原始 HTTP 响应：保留多条响应头（例如多条 Set-Cookie）和受上限约束的响应体。 */
class ServerSyncHttpResponse(
    val statusCode: Int,
    val headers: Map<String, List<String>> = emptyMap(),
    val body: ByteArray = ByteArray(0),
) {
    fun headerValues(name: String): List<String> =
        headers.entries
            .filter { it.key.equals(name, ignoreCase = true) }
            .flatMap { it.value }

    fun firstHeader(name: String): String? = headerValues(name).firstOrNull()
}

class ServerSyncTransportException(
    val kind: Kind,
    message: String = kind.name,
) : Exception(message) {
    enum class Kind {
        TOO_LARGE,
        TIMEOUT,
        UNREACHABLE,
    }
}

/** 可注入传输层：单测用 fake，生产使用 [HttpUrlConnectionServerSyncTransport]。 */
fun interface ServerSyncTransport {
    suspend fun execute(
        request: ServerSyncHttpRequest,
        maxResponseBytes: Int,
    ): ServerSyncHttpResponse
}

/**
 * 基于 Android 内置 [HttpURLConnection] 的传输实现：
 * - 禁用重定向与缓存，不把会话 Cookie 持久化到任何 CookieStore；
 * - 读取响应体时一旦超过 [maxResponseBytes] 立即中止，避免异常响应占满内存；
 * - 用协程超时包住整个请求（含 DNS 阶段），并按 macOS 口径映射超时/不可达。
 */
class HttpUrlConnectionServerSyncTransport(
    private val connectTimeoutMillis: Int = DEFAULT_CONNECT_TIMEOUT_MILLIS,
) : ServerSyncTransport {

    override suspend fun execute(
        request: ServerSyncHttpRequest,
        maxResponseBytes: Int,
    ): ServerSyncHttpResponse {
        val requestTimeout = request.timeoutMillis
        return try {
            withTimeout(requestTimeout.toLong() + TIMEOUT_GRACE_MILLIS) {
                runInterruptible(Dispatchers.IO) {
                    executeBlocking(request, maxResponseBytes)
                }
            }
        } catch (cancellation: TimeoutCancellationException) {
            throw ServerSyncTransportException(ServerSyncTransportException.Kind.TIMEOUT)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: ServerSyncTransportException) {
            throw error
        } catch (error: SocketTimeoutException) {
            throw ServerSyncTransportException(ServerSyncTransportException.Kind.TIMEOUT)
        } catch (error: IOException) {
            throw ServerSyncTransportException(ServerSyncTransportException.Kind.UNREACHABLE)
        }
    }

    private fun executeBlocking(
        request: ServerSyncHttpRequest,
        maxResponseBytes: Int,
    ): ServerSyncHttpResponse {
        try {
            val method = request.method.uppercase(Locale.US)
            val connection = URI(request.url).toURL().openConnection() as HttpURLConnection
            try {
                connection.apply {
                    connectTimeout = minOf(connectTimeoutMillis, request.timeoutMillis)
                    readTimeout = request.timeoutMillis
                    requestMethod = method
                    instanceFollowRedirects = false
                    useCaches = false
                }
                for ((name, value) in request.headers) {
                    connection.setRequestProperty(name, value)
                }
                val body = request.body
                if (body != null && method != "GET") {
                    connection.doOutput = true
                    connection.setFixedLengthStreamingMode(body.size)
                    connection.outputStream.use { it.write(body) }
                }
                val statusCode = connection.responseCode
                val headerFields = LinkedHashMap<String, List<String>>()
                connection.headerFields?.forEach { (key, values) ->
                    if (key != null) {
                        headerFields[key] = values?.toList().orEmpty()
                    }
                }
                val stream = if (statusCode in 200..299) connection.inputStream else connection.errorStream
                val responseBody = readBody(stream, maxResponseBytes)
                return ServerSyncHttpResponse(statusCode, headerFields, responseBody)
            } finally {
                connection.disconnect()
            }
        } catch (error: ServerSyncTransportException) {
            throw error
        } catch (error: SocketTimeoutException) {
            throw ServerSyncTransportException(ServerSyncTransportException.Kind.TIMEOUT)
        } catch (error: IOException) {
            throw ServerSyncTransportException(ServerSyncTransportException.Kind.UNREACHABLE)
        }
    }

    private fun readBody(stream: InputStream?, maxResponseBytes: Int): ByteArray {
        if (stream == null) return ByteArray(0)
        return stream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                if (read > maxResponseBytes - output.size()) {
                    throw ServerSyncTransportException(ServerSyncTransportException.Kind.TOO_LARGE)
                }
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
    }

    private companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MILLIS = 10_000
        const val TIMEOUT_GRACE_MILLIS = 5_000L
    }
}
