package ai.routin.mytoken.provider.http

import ai.routin.mytoken.domain.usage.UsageProviderException
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class JavaHttpTransportTest {

    private val servers = mutableListOf<HttpServer>()

    @AfterTest
    fun tearDown() {
        servers.forEach { it.stop(0) }
        servers.clear()
    }

    private fun startServer(configure: (HttpServer) -> Unit): String {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        configure(server)
        server.start()
        servers += server
        return "http://127.0.0.1:${server.address.port}"
    }

    private fun respond(
        exchange: com.sun.net.httpserver.HttpExchange,
        status: Int,
        body: String,
        headers: Map<String, String> = emptyMap(),
    ) {
        val bytes = body.toByteArray()
        headers.forEach { (name, value) -> exchange.responseHeaders.add(name, value) }
        exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
        exchange.close()
    }

    @Test
    fun readsResponseAndSendsRequestHeaders() = runBlocking {
        var receivedHeader: String? = null
        val baseUrl = startServer { server ->
            server.createContext("/ok") { exchange ->
                receivedHeader = exchange.requestHeaders.getFirst("X-Test")
                respond(exchange, 200, """{"ok":true}""")
            }
        }
        val transport = JavaHttpTransport()

        val response = transport.execute(
            ProviderHttpRequest(
                method = "GET",
                url = "$baseUrl/ok",
                headers = mapOf("X-Test" to "header-value"),
            )
        )

        assertEquals(200, response.statusCode)
        assertEquals("""{"ok":true}""", response.body.decodeToString())
        assertEquals("header-value", receivedHeader)
    }

    @Test
    fun readsErrorBodyForNon2xxResponses() = runBlocking {
        val baseUrl = startServer { server ->
            server.createContext("/limited") { exchange -> respond(exchange, 429, """{"error":"slow down"}""") }
        }
        val response = JavaHttpTransport().execute(
            ProviderHttpRequest(method = "GET", url = "$baseUrl/limited")
        )

        assertEquals(429, response.statusCode)
        assertEquals("""{"error":"slow down"}""", response.body.decodeToString())
    }

    @Test
    fun rejectsOversizedResponseBody() = runBlocking {
        val baseUrl = startServer { server ->
            server.createContext("/huge") { exchange ->
                respond(exchange, 200, "x".repeat(256))
            }
        }
        val transport = JavaHttpTransport(maxResponseBytes = 64)

        val error = runCatching {
            transport.execute(ProviderHttpRequest(method = "GET", url = "$baseUrl/huge"))
        }.exceptionOrNull()

        assertIs<UsageProviderException.InvalidResponse>(error)
    }

    @Test
    fun doesNotFollowRedirectsOrForwardHeadersToTarget() = runBlocking {
        val targetHits = AtomicInteger()
        val baseUrl = startServer { server ->
            server.createContext("/start") { exchange ->
                respond(
                    exchange,
                    302,
                    "",
                    headers = mapOf("Location" to "http://127.0.0.1:${server.address.port}/target"),
                )
            }
            server.createContext("/target") { exchange ->
                targetHits.incrementAndGet()
                respond(exchange, 200, "redirected")
            }
        }
        val response = JavaHttpTransport().execute(
            ProviderHttpRequest(
                method = "GET",
                url = "$baseUrl/start",
                headers = mapOf("Authorization" to "Bearer secret-token"),
            )
        )

        assertEquals(302, response.statusCode)
        assertEquals(0, targetHits.get())
        assertTrue(!response.body.decodeToString().contains("redirected"))
    }
}
