package ai.routin.mytoken.feature.serversync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ServerSyncAddressTest {

    @Test
    fun `normalizes http and https addresses`() {
        val plain = ServerSyncAddress.parse("  HTTP://Example.COM:80/  ")
        assertEquals("http://example.com", plain.canonicalString)
        assertTrue(plain.isPlainHttp)

        val secure = ServerSyncAddress.parse("https://example.com:443/mytoken/")
        assertEquals("https://example.com/mytoken", secure.canonicalString)
        assertFalse(secure.isPlainHttp)

        val customPort = ServerSyncAddress.parse("http://192.168.1.10:8080///")
        assertEquals("http://192.168.1.10:8080", customPort.canonicalString)

        val ipv6 = ServerSyncAddress.parse("http://[::1]:8080/")
        assertEquals("http://[::1]:8080", ipv6.canonicalString)

        val httpsDefault = ServerSyncAddress.parse("HTTPS://EXAMPLE.com:443/")
        assertEquals("https://example.com", httpsDefault.canonicalString)
        assertFalse(httpsDefault.isPlainHttp)

        val nonDefault = ServerSyncAddress.parse("https://example.com:8443/sub/path/")
        assertEquals("https://example.com:8443/sub/path", nonDefault.canonicalString)
    }

    @Test
    fun `builds endpoint urls from canonical base including subpath`() {
        val root = ServerSyncAddress.parse("http://192.168.1.10:8080/")
        assertEquals(
            "http://192.168.1.10:8080/healthz",
            root.endpointUrl("healthz"),
        )
        assertEquals(
            "http://192.168.1.10:8080/api/auth/login",
            root.endpointUrl("api/auth/login"),
        )
        assertEquals(
            "http://192.168.1.10:8080/api/v1/backup/export?mode=full",
            root.endpointUrl("api/v1/backup/export", "mode=full"),
        )

        val subpath = ServerSyncAddress.parse("https://example.com/mytoken/")
        assertEquals(
            "https://example.com/mytoken/healthz",
            subpath.endpointUrl("healthz"),
        )
    }

    @Test
    fun `rejects invalid addresses`() {
        val invalidInputs = listOf(
            "",
            "   ",
            "192.168.1.10:8080",
            "ftp://host",
            "file:///tmp/backup.json",
            "http://",
            "http:///",
            "http://user:pass@host",
            "http://user@host",
            "http://host?x=1",
            "http://host?",
            "http://host#frag",
            "http://host:99999",
            "http://host:0",
            "http://host:",
            "http://host/a b",
            "http://host/a/../b",
            "http://host/./a",
            "http://host/%2e%2e/a",
            "http://host/a b",
        )
        for (input in invalidInputs) {
            try {
                ServerSyncAddress.parse(input)
                fail("应拒绝地址：$input")
            } catch (failure: ServerSyncFailure) {
                assertEquals(ServerSyncFailure.InvalidAddress, failure)
            }
        }
    }
}
