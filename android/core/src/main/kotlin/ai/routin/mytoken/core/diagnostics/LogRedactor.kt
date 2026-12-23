package ai.routin.mytoken.core.diagnostics

/**
 * 诊断日志统一脱敏器：应用日志、崩溃日志与导出的 logcat 共用同一套规则，
 * 任何 Cookie、Token、API Key、密码、签名参数都只保留字段名。
 */
object LogRedactor {
    fun redact(raw: String): String {
        var result = raw
        SECRET_PATTERNS.forEach { pattern ->
            result = pattern.replace(result, "$1=<redacted>")
        }
        return result
    }

    private val SECRET_PATTERNS = listOf(
        Regex(
            """(?i)\b([A-Za-z0-9_-]*(?:apikey|api[_-]?key|token|secret|password|passwd|cookie))""" +
                """\s*[:=]\s*[^\s;&,"']+""",
        ),
        Regex(
            """(?i)\b(api-platform_servicetoken|api-platform_ph|api-platform_slh|servicetoken|""" +
                """passtoken|cuserid|userid|authorization|signature|sign)\s*[:=]\s*""" +
                """(?:bearer\s+)?[^\s;&,"']+""",
        ),
        Regex("""(?i)\b(bearer)\s+[A-Za-z0-9._~+/_\-]+=*"""),
    )
}
