package ai.routin.mytoken.update

import java.io.IOException
import java.net.URI
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONException

/** 国内分发源清单解析结果；下载阶段沿用控制器的 APK 大小上限与 SHA-256 校验。 */
internal data class DistributionRelease(
    val version: String,
    val versionCode: Long,
    val notes: String,
    val downloadUrl: String,
    val sha256: String,
)

/** 国内分发源历史索引（history.json）单条记录；已按契约校验并规范化为可展示数据。 */
internal data class DistributionHistoryItem(
    val version: String,
    val notes: String,
    /** 为空表示清单缺失或地址非法，由控制器回落到 GitHub Release 链接。 */
    val releasePageUrl: String?,
    val publishedAt: String?,
)

/**
 * 解析并校验 schemaVersion 1 更新指针（`latest.json`）与历史索引（`history.json`）。
 * 任一步字段非法都抛 `IOException`，供控制器自动回退 GitHub 通道并保留失败原因。
 */
internal object DistributionUpdateSource {
    const val DEFAULT_HOST = "download.ali.idickies.cc"
    const val DEFAULT_MANIFEST_URL =
        "https://download.ali.idickies.cc/manifests/mytoken/android/stable/latest.json"
    const val DEFAULT_HISTORY_URL =
        "https://download.ali.idickies.cc/manifests/mytoken/android/stable/history.json"

    private const val MAX_HISTORY_ITEMS = 100

    private const val EXPECTED_SCHEMA_VERSION = 1L
    private const val EXPECTED_PRODUCT = "mytoken"
    private const val EXPECTED_PLATFORM = "android"
    private const val EXPECTED_CHANNEL = "stable"

    private val SEMVER_REGEX = Regex("^[0-9]+\\.[0-9]+\\.[0-9]+$")
    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")

    internal fun parseManifest(
        body: String,
        allowedHost: String = DEFAULT_HOST,
    ): DistributionRelease {
        val json = try {
            JSONObject(body)
        } catch (error: JSONException) {
            throw IOException("国内更新源清单解析失败", error)
        }
        val schemaVersion = parseInteger(json.opt("schemaVersion"))
        if (schemaVersion != EXPECTED_SCHEMA_VERSION) {
            throw IOException("国内更新源清单 schemaVersion 无效")
        }
        if (json.opt("product") as? String != EXPECTED_PRODUCT) {
            throw IOException("国内更新源清单 product 不匹配")
        }
        if (json.opt("platform") as? String != EXPECTED_PLATFORM) {
            throw IOException("国内更新源清单 platform 不匹配")
        }
        if (json.opt("channel") as? String != EXPECTED_CHANNEL) {
            throw IOException("国内更新源清单 channel 不匹配")
        }
        val version = (json.opt("version") as? String)?.trim().orEmpty()
        if (!SEMVER_REGEX.matches(version)) {
            throw IOException("国内更新源清单版本号无效")
        }
        val versionCode = parseVersionCode(json)
            ?: throw IOException("国内更新源清单 versionCode 无效")

        val notes = when {
            json.has("notes") && !json.isNull("notes") -> {
                json.opt("notes") as? String
                    ?: throw IOException("国内更新源清单 notes 无效")
            }
            json.has("releaseNotes") && !json.isNull("releaseNotes") -> {
                json.opt("releaseNotes") as? String
                    ?: throw IOException("国内更新源清单 releaseNotes 无效")
            }
            else -> ""
        }

        val (downloadUrl, rawSha256) = resolveDownloadInfo(json)
        validateDownloadUrl(downloadUrl, allowedHost)
        val sha256 = rawSha256.trim()
        if (!SHA256_REGEX.matches(sha256)) {
            throw IOException("国内更新源清单校验值无效")
        }
        return DistributionRelease(
            version = version,
            versionCode = versionCode,
            notes = notes,
            downloadUrl = downloadUrl,
            sha256 = sha256.lowercase(Locale.US),
        )
    }

    /**
     * 解析 `history.json`：校验 envelope 身份字段与 `releases` 数组，逐条校验版本号与字段类型，
     * 跳过重复与非法条目，按 semver 降序最多返回 100 条。未知字段宽容忽略；
     * envelope 非法或没有任何有效条目时抛 `IOException`，触发 GitHub 历史回退。
     *
     * `releasePageURL` 允许缺失/为空；非空但不是合法 HTTPS 绝对地址时按缺失处理（返回 null），
     * 由调用方回落到 GitHub Release 链接，避免把非法地址透传给 UI。
     */
    internal fun parseHistory(body: String): List<DistributionHistoryItem> {
        val json = try {
            JSONObject(body)
        } catch (error: JSONException) {
            throw IOException("国内更新源历史解析失败", error)
        }
        val schemaVersion = parseInteger(json.opt("schemaVersion"))
        if (schemaVersion != EXPECTED_SCHEMA_VERSION) {
            throw IOException("国内更新源历史 schemaVersion 无效")
        }
        if (json.opt("product") as? String != EXPECTED_PRODUCT) {
            throw IOException("国内更新源历史 product 不匹配")
        }
        if (json.opt("platform") as? String != EXPECTED_PLATFORM) {
            throw IOException("国内更新源历史 platform 不匹配")
        }
        if (json.opt("channel") as? String != EXPECTED_CHANNEL) {
            throw IOException("国内更新源历史 channel 不匹配")
        }
        val releases = json.optJSONArray("releases")
            ?: throw IOException("国内更新源历史缺少 releases")

        val seenVersions = mutableSetOf<String>()
        val items = mutableListOf<DistributionHistoryItem>()
        for (index in 0 until releases.length()) {
            val entry = releases.optJSONObject(index) ?: continue
            val item = parseHistoryItem(entry) ?: continue
            if (!seenVersions.add(item.version)) continue
            items += item
        }
        if (items.isEmpty()) {
            throw IOException("国内更新源历史为空")
        }
        return items
            .sortedWith { left, right ->
                GitHubAppUpdateController.compareVersions(right.version, left.version)
            }
            .take(MAX_HISTORY_ITEMS)
    }

    private fun parseHistoryItem(json: JSONObject): DistributionHistoryItem? {
        val version = (json.opt("version") as? String)?.trim().orEmpty()
        if (!SEMVER_REGEX.matches(version)) return null

        val notes = when {
            !json.has("notes") || json.isNull("notes") -> ""
            else -> json.opt("notes") as? String ?: return null
        }
        val publishedAt = (json.opt("publishedAt") as? String)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val releasePageUrl = when {
            !json.has("releasePageURL") || json.isNull("releasePageURL") -> null
            else -> {
                val raw = json.opt("releasePageURL") as? String ?: return null
                normalizeReleasePageUrl(raw)
            }
        }
        return DistributionHistoryItem(
            version = version,
            notes = notes,
            releasePageUrl = releasePageUrl,
            publishedAt = publishedAt,
        )
    }

    private fun normalizeReleasePageUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.any { it.isISOControl() || it.isWhitespace() }) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.isAbsolute) return null
        if (uri.scheme?.lowercase(Locale.US) != "https") return null
        if (uri.host?.lowercase(Locale.US).isNullOrBlank()) return null
        if (uri.rawUserInfo != null) return null
        return trimmed
    }

    private fun parseVersionCode(json: JSONObject): Long? {
        if (!json.has("versionCode") || json.isNull("versionCode")) return null
        val value = parseInteger(json.opt("versionCode")) ?: return null
        return value.takeIf { it > 0 }
    }

    private fun parseInteger(raw: Any?): Long? = when (raw) {
        is Int -> raw.toLong()
        is Long -> raw
        is Short -> raw.toLong()
        is Byte -> raw.toLong()
        is Number -> {
            val double = raw.toDouble()
            if (!double.isFinite() || double % 1.0 != 0.0) {
                null
            } else {
                runCatching { raw.toLong() }.getOrNull()
            }
        }
        else -> null
    }

    /** 取 `universal` 资产，否则首个资产；兼容顶层 `apkUrl` + `sha256` 形式。 */
    private fun resolveDownloadInfo(json: JSONObject): Pair<String, String> {
        val assets: JSONArray? = json.optJSONArray("assets")
        if (assets != null) {
            if (assets.length() == 0) {
                throw IOException("国内更新源清单缺少安装包")
            }
            var fallback: JSONObject? = null
            var universal: JSONObject? = null
            for (index in 0 until assets.length()) {
                val asset = assets.optJSONObject(index) ?: continue
                if (universal == null) {
                    val arch = asset.optString("arch").trim().lowercase(Locale.US)
                    if (arch == "universal") universal = asset
                }
                if (fallback == null) fallback = asset
            }
            val asset = universal ?: fallback
                ?: throw IOException("国内更新源清单缺少安装包")
            val url = (asset.opt("url") as? String)?.trim().orEmpty()
            if (url.isEmpty()) {
                throw IOException("国内更新源清单安装包地址缺失")
            }
            val sha256 = (asset.opt("sha256") as? String)?.trim().orEmpty()
            if (sha256.isEmpty()) {
                throw IOException("国内更新源清单校验值缺失")
            }
            return url to sha256
        }
        if (json.has("apkUrl") && !json.isNull("apkUrl")) {
            val url = (json.opt("apkUrl") as? String)?.trim().orEmpty()
            if (url.isEmpty()) {
                throw IOException("国内更新源清单安装包地址缺失")
            }
            val sha256 = if (json.has("sha256") && !json.isNull("sha256")) {
                (json.opt("sha256") as? String)?.trim().orEmpty()
            } else {
                ""
            }
            if (sha256.isEmpty()) {
                throw IOException("国内更新源清单校验值缺失")
            }
            return url to sha256
        }
        throw IOException("国内更新源清单缺少安装包")
    }

    private fun validateDownloadUrl(raw: String, allowedHost: String) {
        val uri = try {
            URI(raw)
        } catch (error: Exception) {
            throw IOException("国内更新源清单安装包地址无效", error)
        }
        val scheme = uri.scheme?.lowercase(Locale.US)
        val host = uri.host?.lowercase(Locale.US)
        if (scheme != "https" || host != allowedHost.lowercase(Locale.US)) {
            throw IOException("国内更新源清单安装包地址无效")
        }
        if (uri.rawUserInfo != null) {
            throw IOException("国内更新源清单安装包地址无效")
        }
        if (uri.port != -1 && uri.port != 443) {
            throw IOException("国内更新源清单安装包地址无效")
        }
    }
}
