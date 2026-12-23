package ai.routin.mytoken.provider.http

import ai.routin.mytoken.domain.usage.UsageProviderException
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout

/**
 * Production [HttpTransport] over Android's built-in [HttpURLConnection]
 * (15s timeouts, like the macOS client). Deliberately avoids
 * `java.net.http.HttpClient`, which does not exist on Android.
 *
 * Hardening mirrors `ServerSyncTransport`:
 * - response bodies are read in chunks and capped at [maxResponseBytes];
 * - automatic redirects are disabled so Authorization headers never follow a 30x
 *   to another host (providers treat 3xx as an error response).
 */
class JavaHttpTransport(
    private val connectTimeoutMillis: Int = DEFAULT_TIMEOUT_MILLIS,
    private val requestTimeoutMillis: Int = DEFAULT_TIMEOUT_MILLIS,
    private val maxResponseBytes: Int = DEFAULT_MAX_RESPONSE_BYTES,
) : HttpTransport {

    init {
        require(maxResponseBytes > 0) { "maxResponseBytes must be positive" }
    }

    override suspend fun execute(request: ProviderHttpRequest): ProviderHttpResponse =
        try {
            val requestTimeout = request.timeoutMillis ?: requestTimeoutMillis
            withTimeout(requestTimeout.toLong() + TIMEOUT_GRACE_MILLIS) {
                runInterruptible(Dispatchers.IO) {
                    val method = when (request.method.uppercase()) {
                        "POST" -> "POST"
                        "PUT" -> "PUT"
                        else -> "GET"
                    }
                    val connection = URI.create(request.url).toURL().openConnection() as HttpURLConnection
                    try {
                        connection.apply {
                            connectTimeout = connectTimeoutMillis
                            readTimeout = requestTimeout
                            requestMethod = method
                            instanceFollowRedirects = false
                            useCaches = false
                            for ((name, value) in request.headers) {
                                addRequestProperty(name, value)
                            }
                            if (request.body != null && method != "GET") {
                                doOutput = true
                                setFixedLengthStreamingMode(request.body.size)
                            }
                        }
                        if (request.body != null && method != "GET") {
                            connection.outputStream.use { it.write(request.body) }
                        }
                        val statusCode = connection.responseCode
                        val stream = if (statusCode in 200..299) {
                            connection.inputStream
                        } else {
                            connection.errorStream
                        }
                        val body = readBody(stream, maxResponseBytes)
                        ProviderHttpResponse(statusCode, body)
                    } finally {
                        connection.disconnect()
                    }
                }
            }
        } catch (error: TimeoutCancellationException) {
            // HttpURLConnection 的 DNS 阶段可能不受 connect/read timeout 约束，
            // 这里把整个请求包一层协程超时，避免 UI 永远停留在“刷新中”。
            throw UsageProviderException.Transport("网络请求超时")
        }

    private fun readBody(stream: InputStream?, maxBytes: Int): ByteArray {
        if (stream == null) return ByteArray(0)
        return stream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                if (read > maxBytes - output.size()) {
                    throw UsageProviderException.InvalidResponse("供应商响应内容过大")
                }
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
    }

    private companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 15_000
        const val TIMEOUT_GRACE_MILLIS = 5_000L
        const val DEFAULT_MAX_RESPONSE_BYTES = 4 * 1024 * 1024
    }
}
