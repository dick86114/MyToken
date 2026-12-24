package ai.routin.mytoken.analytics

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UsageAnalyticsTransportTest {

    private data class CapturedRequest(
        val requestLine: String,
        val headers: Map<String, String>,
        val body: String,
    )

    @Test
    fun postsJsonBodyWithContentTypeAndReturnsStatus() = runBlocking {
        val server = OneShotServer(status = 204, reason = "No Content")
        try {
            val transport = HttpUrlConnectionUsageAnalyticsTransport()
            val status = transport.execute(
                UsageAnalyticsHttpRequest(
                    method = "POST",
                    url = "http://127.0.0.1:${server.port}/api/v1/telemetry",
                    headers = mapOf("Content-Type" to "application/json"),
                    body = "{\"schemaVersion\":1}",
                    timeoutMillis = 8_000,
                ),
            )

            assertEquals(204, status)
            val request = server.awaitRequest()
            assertEquals("POST /api/v1/telemetry HTTP/1.1", request.requestLine)
            assertEquals("application/json", request.headers["content-type"])
            assertEquals("{\"schemaVersion\":1}", request.body)
        } finally {
            server.close()
        }
    }

    @Test
    fun non2xxStatusStillReturnsStatusCodeWithoutThrowing() = runBlocking {
        val server = OneShotServer(status = 500, reason = "Internal Server Error", responseBody = "boom")
        try {
            val transport = HttpUrlConnectionUsageAnalyticsTransport()
            val status = transport.execute(
                UsageAnalyticsHttpRequest(
                    method = "POST",
                    url = "http://127.0.0.1:${server.port}/api/v1/telemetry",
                    headers = mapOf("Content-Type" to "application/json"),
                    body = "{}",
                    timeoutMillis = 8_000,
                ),
            )

            assertEquals(500, status)
            assertNotNull(server.awaitRequest())
        } finally {
            server.close()
        }
    }

    private class OneShotServer(
        private val status: Int,
        private val reason: String,
        private val responseBody: String = "",
    ) {
        private val socket = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        private val captured = AtomicReference<CapturedRequest?>()
        private val thread = Thread({ serveOnce() }, "usage-analytics-transport-test").apply {
            isDaemon = true
            start()
        }

        val port: Int get() = socket.localPort

        fun awaitRequest(): CapturedRequest {
            thread.join(5_000)
            return requireNotNull(captured.get()) { "未收到 HTTP 请求" }
        }

        fun close() {
            runCatching { socket.close() }
            thread.join(1_000)
        }

        private fun serveOnce() {
            try {
                socket.accept().use { client ->
                    val reader = client.getInputStream().bufferedReader(Charsets.UTF_8)
                    val requestLine = reader.readLine() ?: return
                    val headers = mutableMapOf<String, String>()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        val separator = line.indexOf(':')
                        if (separator > 0) {
                            headers[line.substring(0, separator).trim().lowercase()] =
                                line.substring(separator + 1).trim()
                        }
                    }
                    val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                    val body = buildString {
                        repeat(contentLength) {
                            val char = reader.read()
                            if (char >= 0) append(char.toChar())
                        }
                    }
                    captured.set(CapturedRequest(requestLine, headers, body))
                    val out = client.getOutputStream()
                    val bytes = responseBody.toByteArray(Charsets.UTF_8)
                    val head = buildString {
                        append("HTTP/1.1 $status $reason\r\n")
                        append("Content-Length: ${bytes.size}\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(head.toByteArray(Charsets.US_ASCII))
                    out.write(bytes)
                    out.flush()
                }
            } catch (_: IOException) {
                // 测试结束后关闭 socket 会中断 accept，可忽略。
            }
        }
    }
}
