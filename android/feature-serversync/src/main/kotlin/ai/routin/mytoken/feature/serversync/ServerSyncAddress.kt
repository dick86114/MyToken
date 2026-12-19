package ai.routin.mytoken.feature.serversync

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/**
 * 规范化后的 MyToken 服务端地址：仅允许 http/https，无 query/fragment/userinfo，
 * 去掉末尾 `/`，拒绝 `.`/`..` 路径段，并对 scheme/host 做小写规范化。
 * 规则与 macOS `ServerSyncAddress.parse` 对齐。
 */
data class ServerSyncAddress(
    val canonicalString: String,
    /** 明文 HTTP 地址会在 UI 中触发警告。 */
    val isPlainHttp: Boolean,
) {
    /** 基于规范化地址拼接接口路径（路径可以是多段，例如 `api/auth/login`）。 */
    fun endpointUrl(path: String, query: String? = null): String {
        val suffix = path.trimStart('/')
        val base = if (suffix.isEmpty()) canonicalString else "$canonicalString/$suffix"
        return if (query.isNullOrEmpty()) base else "$base?$query"
    }

    companion object {
        fun parse(raw: String): ServerSyncAddress {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) {
                throw ServerSyncFailure.InvalidAddress
            }
            // `?` 与 `#` 在 URI 中始终是 query/fragment 分隔符，直接拒绝（包括空值）。
            if (trimmed.contains('?') || trimmed.contains('#')) {
                throw ServerSyncFailure.InvalidAddress
            }
            val uri = try {
                URI(trimmed)
            } catch (_: Exception) {
                throw ServerSyncFailure.InvalidAddress
            }
            val scheme = uri.scheme?.lowercase(Locale.US) ?: throw ServerSyncFailure.InvalidAddress
            if (scheme != "http" && scheme != "https") {
                throw ServerSyncFailure.InvalidAddress
            }
            val host = uri.host?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() }
                ?: throw ServerSyncFailure.InvalidAddress
            if (uri.rawUserInfo != null || uri.rawAuthority?.contains('@') == true) {
                throw ServerSyncFailure.InvalidAddress
            }
            if (uri.rawQuery != null || uri.rawFragment != null) {
                throw ServerSyncFailure.InvalidAddress
            }
            val authority = uri.rawAuthority.orEmpty()
            if (authority.endsWith(":")) {
                // 显式空端口（http://host:）同样视为非法端口。
                throw ServerSyncFailure.InvalidAddress
            }
            val port = uri.port
            if (port != -1 && port !in 1..65535) {
                throw ServerSyncFailure.InvalidAddress
            }

            var path = uri.rawPath.orEmpty()
            while (path.endsWith("/")) {
                path = path.dropLast(1)
            }
            if (path.isNotEmpty()) {
                val segments = path.split('/')
                val hasUnsafeSegment = segments.any { segment ->
                    segment == "." || segment == ".." || decodeSegment(segment) in setOf(".", "..")
                }
                if (hasUnsafeSegment) {
                    throw ServerSyncFailure.InvalidAddress
                }
            }

            val isDefaultPort = (scheme == "http" && port == 80) ||
                (scheme == "https" && port == 443)
            val portPart = if (port == -1 || isDefaultPort) "" else ":$port"
            return ServerSyncAddress(
                canonicalString = "$scheme://$host$portPart$path",
                isPlainHttp = scheme == "http",
            )
        }

        private fun decodeSegment(segment: String): String? = try {
            @Suppress("DEPRECATION")
            URLDecoder.decode(segment, "UTF-8")
        } catch (_: Exception) {
            null
        }
    }
}
