package ai.routin.mytoken.core.diagnostics

import java.util.Locale
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogRedactorTest {

    @Test
    fun `redacts common credential shapes in url query headers and plain text`() {
        val raw = listOf(
            "https://api.example.com/v1?apiKey=SECRET_A&foo=bar",
            "Authorization: Bearer SECRET_B",
            "Cookie: sessionToken=SECRET_C; userId=42",
            "password=SECRET_D token=SECRET_E",
            "X-Api-Key: SECRET_F",
        ).joinToString("\n")

        val redacted = LogRedactor.redact(raw)

        listOf("SECRET_A", "SECRET_B", "SECRET_C", "SECRET_D", "SECRET_E", "SECRET_F").forEach { secret ->
            assertFalse("应脱敏 $secret: $redacted", redacted.contains(secret))
        }
        assertTrue(redacted.contains("foo=bar"))
        assertTrue(redacted.contains("<redacted>"))
    }

    @Test
    fun `keeps plain diagnostic text untouched`() {
        assertTrue(LogRedactor.redact("app_started package=ai.routin.mytoken").contains("app_started"))
    }
}
