package ai.routin.mytoken.domain.model

/** Shared metadata limits enforced by both the editor and every import path. */
object CredentialMetadataConstraints {
    /** QR version 40-L holds roughly 2953 bytes; keep a generous margin for URL safety. */
    const val MAX_WEBSITE_URL_CHARS = 2048
    const val MAX_WEBSITE_URL_BYTES = 2048

    fun isWebsiteURLWithinLimits(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.length <= MAX_WEBSITE_URL_CHARS &&
            trimmed.toByteArray(Charsets.UTF_8).size <= MAX_WEBSITE_URL_BYTES
    }
}
