package ai.routin.mytoken.diagnostics

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashLogWriterTest {

    @Test
    fun `formatEntry redacts secrets from throwable messages and stack traces`() {
        val failure = IllegalStateException(
            "request failed https://api.example.com/v1?apiKey=SECRET_CRASH_TOKEN Authorization: Bearer SECRET_BEARER",
        )
        val entry = CrashLogWriter.formatEntry("main", failure, nowMillis = 0L)

        assertFalse(entry.contains("SECRET_CRASH_TOKEN"))
        assertFalse(entry.contains("SECRET_BEARER"))
        assertTrue(entry.contains("<redacted>"))
        assertTrue(entry.contains("Thread: main"))
        assertTrue(entry.contains("IllegalStateException"))
    }

    @Test
    fun `append keeps only the newest tail under byte limit`() {
        val directory = Files.createTempDirectory("mytoken-crash-log").toFile()
        try {
            repeat(20) { index ->
                CrashLogWriter.append(
                    directory = directory,
                    entry = "\n=== entry-$index ===\n" + "x".repeat(120) + "\n",
                    maxBytes = 1024,
                )
            }
            val file = File(directory, CrashLogWriter.FILE_NAME)
            assertTrue("崩溃日志必须受大小上限约束", file.length() <= 1024)
            val text = file.readText()
            assertTrue("应保留最新一次崩溃", text.contains("entry-19"))
            assertFalse("最早记录应被轮转掉", text.contains("entry-0"))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun `trimToTail keeps newline boundary when possible`() {
        val text = "old-line\nsecond-line\nnewest-line\n"
        val trimmed = CrashLogWriter.trimToTail(text, maxBytes = 24)
        assertTrue(trimmed.endsWith("newest-line\n"))
        assertEquals(12, trimmed.length)
    }
}
