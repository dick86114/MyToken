package ai.routin.mytoken.update

import ai.routin.mytoken.feature.settings.AppUpdateController
import ai.routin.mytoken.feature.settings.AppReleaseHistoryItem
import ai.routin.mytoken.feature.settings.AppReleaseHistoryUiState
import ai.routin.mytoken.feature.settings.AppUpdateUiState
import android.content.Context
import android.content.Intent
import android.text.Html
import android.util.Xml
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 应用内更新。stable 通道优先请求阿里云分发源清单与历史索引，失败时依次回退 GitHub
 * 官方 Release 清单、API 与 Atom；preview 通道只走 GitHub 官方直连。APK 只来自本仓库
 * 的 HTTPS release asset 或国内分发源，下载完成后交给系统安装器，Android 仍会
 * 展示最终安装确认。
 */
class GitHubAppUpdateController(
    private val context: Context,
    private val currentVersionName: String,
    /** 本机 versionCode；0 表示未知，此时退回 versionName 比较。 */
    private val currentVersionCode: Long = 0L,
    private val repository: String = "dick86114/MyToken",
    private val cacheStore: ai.routin.mytoken.feature.settings.ReleaseNotesCacheStore? = null,
    /** 返回 GitHub API 访问令牌；空值/空白表示匿名请求。 */
    private val gitHubTokenProvider: suspend () -> String? = { null },
    private val network: suspend (String, Map<String, String>) -> UpdateResponse = { url, headers ->
        request(url, headers)
    },
    private val probeStatus: (suspend (String) -> Int)? = null,
    /** 测试注入：把 URL 内容写入目标文件；为空时使用真实 HTTP 下载。 */
    private val downloadOverride: (suspend (String, File) -> Unit)? = null,
    /** APK 下载字节上限（测试可注入更小值）。 */
    private val maxApkBytes: Long = MAX_APK_BYTES,
    /** 国内分发源清单地址；默认走阿里云分发平台，仅在 stable 通道启用。 */
    private val distributionManifestUrl: String = DistributionUpdateSource.DEFAULT_MANIFEST_URL,
    /** 国内分发源历史索引地址；默认走阿里云分发平台，仅在 stable 通道启用。 */
    private val distributionHistoryUrl: String = DistributionUpdateSource.DEFAULT_HISTORY_URL,
    /** 国内分发源安装包 URL 必须命中的主机。 */
    private val distributionAllowedHost: String = DistributionUpdateSource.DEFAULT_HOST,
    /** 发布通道；preview 等非 stable 通道仍只走 GitHub。 */
    private val releaseChannel: String = "stable",
) : AppUpdateController {

    private val probe: suspend (String) -> Int
        get() = probeStatus ?: { url -> headStatus(url) }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val _state = MutableStateFlow<AppUpdateUiState>(AppUpdateUiState.Idle)
    private val _releaseHistoryState =
        MutableStateFlow<AppReleaseHistoryUiState>(AppReleaseHistoryUiState.Idle)
    private var downloadedUpdate: DownloadedUpdate? = null
    /** 当前 Available 状态对应的完整发布信息（含清单 versionCode / sha256）。 */
    private var availableRelease: AvailableRelease? = null
    private val launchCheckRequested = AtomicBoolean(false)

    override val state: StateFlow<AppUpdateUiState> = _state.asStateFlow()
    override val releaseHistoryState: StateFlow<AppReleaseHistoryUiState> =
        _releaseHistoryState.asStateFlow()

    override fun checkForUpdates() {
        scope.launch {
            runCatching {
                mutex.withLock {
                    _state.update { AppUpdateUiState.Checking }
                    availableRelease = null
                    val release = fetchLatestRelease()
                    if (!release.isNewerThan(currentVersionName, currentVersionCode)) {
                        AppUpdateUiState.UpToDate(currentVersionName)
                    } else {
                        availableRelease = release
                        AppUpdateUiState.Available(
                            version = release.version,
                            releaseNotes = release.notes,
                            downloadUrl = release.downloadUrl,
                        )
                    }
                }
            }.onSuccess { nextState ->
                _state.update { nextState }
            }.onFailure { error ->
                ai.routin.mytoken.core.diagnostics.AppLog.log(
                    ai.routin.mytoken.core.diagnostics.AppLogLevel.Warning,
                    "update_check_failed",
                    error.userMessage(),
                )
                _state.update { AppUpdateUiState.Error(error.userMessage()) }
            }
        }
    }

    /** 启动自动检查每个进程只触发一次，避免 Activity 重建或页面重组重复请求。 */
    fun checkForUpdatesOnLaunch() {
        if (launchCheckRequested.compareAndSet(false, true)) {
            checkForUpdates()
        }
    }

    override fun loadReleaseHistory() {
        if (_releaseHistoryState.value is AppReleaseHistoryUiState.Loading) return
        scope.launch {
            _releaseHistoryState.value = AppReleaseHistoryUiState.Loading
            runCatching {
                fetchReleaseHistoryWithFallback()
            }.onSuccess { releases ->
                cacheStore?.save(releases)
                _releaseHistoryState.value = AppReleaseHistoryUiState.Loaded(releases)
            }.onFailure {
                _releaseHistoryState.value = AppReleaseHistoryUiState.Error("更新日志加载失败，请稍后重试")
            }
        }
    }

    override fun loadCachedReleaseHistory() {
        scope.launch {
            if (_releaseHistoryState.value is AppReleaseHistoryUiState.Loading) return@launch
            if (_releaseHistoryState.value is AppReleaseHistoryUiState.Loaded &&
                (_releaseHistoryState.value as AppReleaseHistoryUiState.Loaded)
                    .releases.any { it.version == currentVersionName }
            ) {
                return@launch
            }

            val cached = cacheStore?.cachedReleases?.let { flow ->
                runCatching { flow.first() }.getOrNull()
            } ?: return@launch
            if (cached.any { it.version == currentVersionName }) {
                _releaseHistoryState.value = AppReleaseHistoryUiState.Loaded(cached)
                return@launch
            }
            loadReleaseHistory()
        }
    }

    override fun downloadAndInstall(version: String, downloadUrl: String) {
        val currentState = _state.value
        if (currentState !is AppUpdateUiState.Available ||
            currentState.version != version ||
            currentState.downloadUrl != downloadUrl
        ) {
            return
        }
        val source = availableRelease
            ?.takeIf { it.version == version && it.downloadUrl == downloadUrl }
            ?: AvailableRelease(
                version = version,
                notes = currentState.releaseNotes,
                downloadUrl = downloadUrl,
            )
        scope.launch {
            runCatching {
                mutex.withLock {
                    downloadAndInstall(source)
                }
            }.onFailure { error ->
                _state.update { AppUpdateUiState.Error(error.userMessage()) }
            }
        }
    }

    override fun openInstallPermissionSettings() {
        val intent = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
            .setData(Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    override fun installDownloadedUpdate() {
        val update = downloadedUpdate ?: return
        if (!canRequestInstalls()) {
            _state.update {
                AppUpdateUiState.NeedsInstallPermission(update.version)
            }
            // 已下载但缺“安装未知应用”权限：直接把用户送到系统授权页，
            // 授权返回后再次点击「安装更新」即可交给系统安装器。
            openInstallPermissionSettings()
            return
        }
        install(update)
    }

    private suspend fun downloadAndInstall(update: AvailableRelease) {
        _state.update { AppUpdateUiState.Downloading(version = update.version, progress = null) }
        val file = download(update)
        downloadedUpdate = DownloadedUpdate(version = update.version, file = file)

        if (!canRequestInstalls()) {
            _state.update { AppUpdateUiState.NeedsInstallPermission(update.version) }
            return
        }
        install(downloadedUpdate ?: return)
    }

    private suspend fun download(update: AvailableRelease): File = withContext(Dispatchers.IO) {
        val directory = context.getExternalFilesDir("updates") ?: File(context.filesDir, "updates").apply { mkdirs() }
        directory.mkdirs()
        val target = File(directory, "MyToken-${update.version}.apk")
        val temporary = File(directory, "${target.name}.part")
        target.delete()
        temporary.delete()

        var connection: HttpURLConnection? = null
        try {
            val injector = downloadOverride
            if (injector != null) {
                injector(update.downloadUrl, temporary)
            } else {
                connection = openFollowingRedirects(
                    update.downloadUrl,
                    headers = emptyMap(),
                )
                if (connection.responseCode !in 200..299) {
                    // 复用 UpdateHttpException，让下载阶段的 403/429 也显示限流提示。
                    throw UpdateHttpException(
                        connection.responseCode,
                        "更新包下载失败（HTTP ${connection.responseCode}）",
                    )
                }
                val total = connection.contentLengthLong
                if (total > maxApkBytes) {
                    throw IOException("更新包超过大小上限")
                }
                val input = connection.inputStream
                val output = temporary.outputStream()
                val buffer = ByteArray(64 * 1024)
                var downloaded = 0L
                var lastReported = -1L

                input.use { source ->
                    output.use { destination ->
                        while (true) {
                            val count = source.read(buffer)
                            if (count == -1) break
                            if (count > maxApkBytes - downloaded) {
                                throw IOException("更新包超过大小上限")
                            }
                            destination.write(buffer, 0, count)
                            downloaded += count
                            if (total > 0) {
                                val progress = (downloaded * 100 / total).toInt()
                                if (progress.toLong() != lastReported) {
                                    lastReported = progress.toLong()
                                    _state.update {
                                        AppUpdateUiState.Downloading(
                                            version = update.version,
                                            progress = progress / 100f,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (total > 0 && downloaded != total) {
                    throw IOException("更新包下载不完整")
                }
            }

            // 测试注入下载路径同样强制大小上限，避免绕过真实 HTTP 分支的限制。
            if (temporary.length() > maxApkBytes) {
                throw IOException("更新包超过大小上限")
            }
            // 清单带 sha256 时先校验临时文件，未通过绝不进入安装器。
            update.sha256?.let { expected ->
                if (!sha256Hex(temporary).equals(expected, ignoreCase = true)) {
                    throw IOException("安装包校验失败")
                }
            }
            if (!temporary.renameTo(target)) {
                temporary.copyTo(target, overwrite = true)
                temporary.delete()
            }
            target
        } catch (error: Throwable) {
            temporary.delete()
            throw error
        } finally {
            connection?.disconnect()
        }
    }

    private suspend fun apiHeaders(): Map<String, String> {
        val baseHeaders = mapOf(
            "Accept" to "application/vnd.github+json",
            "X-GitHub-Api-Version" to "2022-11-28",
        )
        val token = gitHubTokenProvider()?.trim()?.takeIf { it.isNotEmpty() }
        return if (token == null) {
            baseHeaders
        } else {
            baseHeaders + ("Authorization" to "Bearer $token")
        }
    }

    /**
     * 更新检测顺序（stable 通道）：国内分发源清单 → GitHub Release 清单 latest.json
     * → GitHub API → releases.atom；preview 通道仍只认 GitHub 三级链路。
     * 前一级失败（404 / 网络 / 解析 / 字段非法 / URL 非法 / 无匹配资产）时继续下一级，
     * Atom 不含资产列表时仍按命名约定探测 APK。
     */
    private suspend fun fetchLatestRelease(): AvailableRelease =
        if (releaseChannel == STABLE_CHANNEL && distributionManifestUrl.isNotBlank()) {
            try {
                fetchLatestReleaseFromDistribution()
            } catch (distributionError: IOException) {
                ai.routin.mytoken.core.diagnostics.AppLog.log(
                    ai.routin.mytoken.core.diagnostics.AppLogLevel.Warning,
                    "update_distribution_fallback",
                    distributionError.message ?: "国内更新源检测失败",
                )
                fetchLatestReleaseFromGitHub(distributionError)
            }
        } else {
            fetchLatestReleaseFromGitHub(distributionError = null)
        }

    private suspend fun fetchLatestReleaseFromGitHub(
        distributionError: IOException?,
    ): AvailableRelease = try {
        fetchLatestReleaseFromManifest()
    } catch (manifestError: IOException) {
        try {
            fetchLatestReleaseFromApi()
        } catch (apiError: IOException) {
            try {
                fetchLatestReleaseFromAtom()
            } catch (atomError: IOException) {
                throw selectFetchError(distributionError, manifestError, apiError, atomError)
            }
        }
    }

    /** 国内分发源清单；响应大小沿用 AND-08 上限，字段与安装包地址必须严格合法。 */
    private suspend fun fetchLatestReleaseFromDistribution(): AvailableRelease {
        val body = network(
            distributionManifestUrl,
            mapOf("Accept" to "application/json"),
        ).body
        if (body.toByteArray(Charsets.UTF_8).size > MAX_METADATA_RESPONSE_BYTES) {
            throw IOException("国内更新源响应内容过大")
        }
        val release = DistributionUpdateSource.parseManifest(body, distributionAllowedHost)
        return AvailableRelease(
            version = release.version,
            notes = release.notes,
            downloadUrl = release.downloadUrl,
            versionCode = release.versionCode,
            sha256 = release.sha256,
        )
    }

    /** 清单由发布流程随 Release 上传，固定从 latest Release 的资产地址直连读取。 */
    private suspend fun fetchLatestReleaseFromManifest(): AvailableRelease {
        val body = network(
            "https://github.com/$repository/releases/latest/download/latest.json",
            mapOf("Accept" to "application/json"),
        ).body
        return parseLatestManifest(body)
    }

    private fun parseLatestManifest(body: String): AvailableRelease {
        val json = try {
            JSONObject(body)
        } catch (error: org.json.JSONException) {
            throw IOException("更新清单解析失败", error)
        }
        val versionName = json.optString("versionName").trim()
        if (!VERSION_NAME_REGEX.matches(versionName)) {
            throw IOException("更新清单版本号无效")
        }
        val versionCode = when (val raw = json.opt("versionCode")) {
            is Int -> raw.toLong()
            is Long -> raw
            else -> null
        }
        if (versionCode == null || versionCode <= 0) {
            throw IOException("更新清单 versionCode 无效")
        }
        // APK 只允许来自本仓库的 GitHub Release 资产，避免清单被篡改后指向任意主机。
        val apkUrl = json.optString("apkUrl").trim()
        if (!apkUrl.startsWith("https://github.com/$repository/releases/download/")) {
            throw IOException("更新清单安装包地址无效")
        }
        val sha256 = if (json.isNull("sha256")) {
            null
        } else {
            json.optString("sha256").trim().takeIf { it.isNotEmpty() }
        }
        if (sha256 != null && !SHA256_REGEX.matches(sha256)) {
            throw IOException("更新清单校验值无效")
        }
        return AvailableRelease(
            version = versionName,
            notes = if (json.isNull("releaseNotes")) "" else json.optString("releaseNotes"),
            downloadUrl = apkUrl,
            versionCode = versionCode,
            sha256 = sha256,
        )
    }

    /** 清单有 versionCode 时以其为准；API/Atom 没有 versionCode，继续按版本名比较。 */
    private fun AvailableRelease.isNewerThan(
        localVersionName: String,
        localVersionCode: Long,
    ): Boolean {
        val remoteCode = versionCode
        return if (remoteCode != null && localVersionCode > 0) {
            remoteCode > localVersionCode
        } else {
            compareVersions(version, localVersionName) > 0
        }
    }

    private suspend fun fetchReleaseHistory(): List<AppReleaseHistoryItem> {
        val result = mutableListOf<AppReleaseHistoryItem>()
        val seenVersions = mutableSetOf<String>()
        var page = 1
        while (page <= 50) {
            val body = network(
                "https://api.github.com/repos/$repository/releases?per_page=100&page=$page",
                apiHeaders(),
            ).body
            val releases = org.json.JSONArray(body)
            for (index in 0 until releases.length()) {
                val release = releases.getJSONObject(index)
                // 预览版与草稿只给维护者测试，不进入正式用户的更新历史。
                if (release.optBoolean("draft", false) ||
                    release.optBoolean("prerelease", false)
                ) {
                    continue
                }
                val tagName = release.optString("tag_name")
                val match = ANDROID_RELEASE_TAG_REGEX.matchEntire(tagName)
                if (match != null) {
                    val version = match.groupValues[1]
                    if (!seenVersions.add(version)) continue
                    val releaseUrl = release.optString("html_url")
                        .takeIf { it.isNotBlank() }
                        ?: continue
                    result += AppReleaseHistoryItem(
                        version = version,
                        releaseNotes = release.optString("body"),
                        releaseUrl = releaseUrl,
                        publishedAt = release.optString("published_at").takeIf { it.isNotBlank() },
                    )
                    continue
                }
                // 合并后的 vX Release：带 APK 资产才计入安卓历史。
                if (RELEASE_TAG_REGEX.matchEntire(tagName) != null &&
                    release.hasApkAsset()
                ) {
                    val version = tagName.removePrefix("v")
                    if (!seenVersions.add(version)) continue
                    val releaseUrl = release.optString("html_url")
                        .takeIf { it.isNotBlank() }
                        ?: continue
                    result += AppReleaseHistoryItem(
                        version = version,
                        releaseNotes = release.optString("body"),
                        releaseUrl = releaseUrl,
                        publishedAt = release.optString("published_at").takeIf { it.isNotBlank() },
                    )
                }
            }
            if (releases.length() < 100) break
            page += 1
        }
        return result.sortedWith { left, right ->
            compareVersions(right.version, left.version)
        }
    }

    private suspend fun fetchReleaseHistoryFromHtml(): List<AppReleaseHistoryItem> {
        val result = mutableListOf<AppReleaseHistoryItem>()
        var page = 1
        while (page <= 50) {
            val body = network(
                "https://github.com/$repository/releases?page=$page",
                mapOf("Accept" to "text/html,application/xhtml+xml"),
            ).body
            val releases = parseHtmlReleaseHistory(body)
            if (page > 1 && releases.isEmpty()) break
            result += releases
            if (!body.contains("rel=\"next\"")) break
            page += 1
        }
        if (result.isEmpty()) throw IOException("更新历史为空")
        return result.distinctBy { it.version }.sortedWith { left, right ->
            compareVersions(right.version, left.version)
        }
    }

    /**
     * 历史版本获取顺序：stable 且配置了国内分发源历史地址时先请求阿里云 `history.json`，
     * 失败（404 / 网络 / 解析 / 非法 envelope / 无有效条目）记录告警后回退现有
     * GitHub API → HTML → Atom 链路；preview 通道只走 GitHub 链路。
     * 历史失败不能拖垮整个更新页，因此阿里云失败不覆盖 GitHub 侧的错误结果。
     */
    private suspend fun fetchReleaseHistoryWithFallback(): List<AppReleaseHistoryItem> =
        if (releaseChannel == STABLE_CHANNEL && distributionHistoryUrl.isNotBlank()) {
            try {
                fetchReleaseHistoryFromDistribution()
            } catch (distributionError: IOException) {
                ai.routin.mytoken.core.diagnostics.AppLog.log(
                    ai.routin.mytoken.core.diagnostics.AppLogLevel.Warning,
                    "update_distribution_history_fallback",
                    distributionError.message ?: "国内更新源历史获取失败",
                )
                fetchReleaseHistoryFromGitHub()
            }
        } else {
            fetchReleaseHistoryFromGitHub()
        }

    private suspend fun fetchReleaseHistoryFromGitHub(): List<AppReleaseHistoryItem> = try {
        fetchReleaseHistory()
    } catch (error: IOException) {
        try {
            fetchReleaseHistoryFromHtml()
        } catch (_: Exception) {
            fetchReleaseHistoryFromAtom()
        }
    }

    /** 阿里云历史索引；响应大小沿用 AND-08 上限，解析结果缺失/非法 releasePageUrl 回落 GitHub。 */
    private suspend fun fetchReleaseHistoryFromDistribution(): List<AppReleaseHistoryItem> {
        val body = network(
            distributionHistoryUrl,
            mapOf("Accept" to "application/json"),
        ).body
        if (body.toByteArray(Charsets.UTF_8).size > MAX_METADATA_RESPONSE_BYTES) {
            throw IOException("国内更新源历史响应内容过大")
        }
        return DistributionUpdateSource.parseHistory(body).map { item ->
            AppReleaseHistoryItem(
                version = item.version,
                releaseNotes = item.notes,
                releaseUrl = item.releasePageUrl ?: fallbackReleasePageUrl(item.version),
                publishedAt = item.publishedAt,
            )
        }
    }

    private fun fallbackReleasePageUrl(version: String): String =
        "https://github.com/$repository/releases/tag/v$version"

    private suspend fun fetchReleaseHistoryFromAtom(): List<AppReleaseHistoryItem> {
        val body = network(
            "https://github.com/$repository/releases.atom",
            mapOf("Accept" to "application/atom+xml"),
        ).body
        val seenVersions = mutableSetOf<String>()
        return parseAndroidAtomReleases(body)
            .mapNotNull { release ->
                if (!seenVersions.add(release.version)) return@mapNotNull null
                AppReleaseHistoryItem(
                    version = release.version,
                    releaseNotes = release.notes,
                    releaseUrl = release.releaseUrl,
                    publishedAt = release.publishedAt,
                )
            }
            .sortedWith { left, right ->
                compareVersions(right.version, left.version)
            }
    }

    private suspend fun fetchLatestReleaseFromApi(): AvailableRelease {
        val body = network(
            "https://api.github.com/repos/$repository/releases?per_page=100",
            apiHeaders(),
        ).body
        // 服务端可能返回 200 的 HTML/截断内容：解析失败按 IOException 处理，
        // 让上层继续回退到 Atom，而不是直接以未知错误结束。
        val json = try {
            // v5.5.1 起双端合并进同一条 vX Release（DMG + APK），
            // 历史上的 android-vX 继续兼容，两种 tag 都参与版本比较。
            org.json.JSONArray(body)
                .let { releases ->
                    (0 until releases.length())
                        .asSequence()
                        .map { releases.getJSONObject(it) }
                        // GitHub 的预览版/草稿即使带正式 tag 和 APK，也不能推给正式用户。
                        .filter { !it.optBoolean("draft", false) && !it.optBoolean("prerelease", false) }
                        .filter { RELEASE_TAG_REGEX.matchEntire(it.optString("tag_name")) != null }
                        .filter { release -> release.hasApkAsset() }
                        .maxWithOrNull(Comparator { left, right ->
                                compareVersions(
                                    left.optString("tag_name").removePrefix("android-").removePrefix("v"),
                                    right.optString("tag_name").removePrefix("android-").removePrefix("v"),
                                )
                            })
                }
                ?: throw IOException("暂无 Android 发布版本")
        } catch (error: org.json.JSONException) {
            throw IOException("更新数据解析失败", error)
        }
        val tag = json.optString("tag_name").removePrefix("android-")
        val version = tag.removePrefix("v").takeIf { it.isNotEmpty() }
            ?: throw IOException("发布版本号无效")
        val asset = json.apkAssets().firstOrNull()
            ?: throw IOException("最新发布没有 Android 安装包")

        return AvailableRelease(
            version = version,
            notes = json.optString("body"),
            downloadUrl = asset.url,
        )
    }

    /**
     * Atom 源不含资产列表，按命名约定探测下载地址（优先正式包，再回退 debug 包）。
     */
    private suspend fun fetchLatestReleaseFromAtom(): AvailableRelease {
        val body = network(
            "https://github.com/$repository/releases.atom",
            mapOf("Accept" to "application/atom+xml"),
        ).body
        val candidates = try {
            parseAndroidAtomReleases(body, includeMergedVTag = true)
        } catch (error: Exception) {
            throw IOException("更新源解析失败", error)
        }.sortedByDescending { compareVersions(it.version, "0") }
        for (candidate in candidates) {
            val downloadUrl = probeAtomDownloadUrl(candidate.version) ?: continue
            return AvailableRelease(
                version = candidate.version,
                notes = "",
                downloadUrl = downloadUrl,
            )
        }
        throw IOException("暂无 Android 发布版本")
    }

    /** Atom 不含资产列表：按版本号在 v / android-v 两种 tag 下探测 GitHub 官方 APK 下载地址。 */
    private suspend fun probeAtomDownloadUrl(version: String): String? {
        val names = listOf(
            "MyToken-$version-android.apk",
            "MyToken-$version-android-debug.apk",
        )
        for (tag in listOf("v$version", "android-v$version")) {
            for (name in names) {
                val url = "https://github.com/$repository/releases/download/$tag/$name"
                val status = runCatching { probe(url) }.getOrNull() ?: continue
                if (status in 200..299) return url
            }
        }
        return null
    }

    private suspend fun headStatus(url: String): Int = withContext(Dispatchers.IO) {
        val connection = openFollowingRedirects(url, emptyMap())
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "MyToken-Android-Updater")
            connection.responseCode
        } finally {
            connection.disconnect()
        }
    }

    private fun parseHtmlReleaseHistory(body: String): List<AppReleaseHistoryItem> {
        val sectionRegex = Regex("<section id=\"release-([^\"]+)\"")
        val matches = sectionRegex.findAll(body).toList()
        return matches.mapIndexedNotNull { index, match ->
            val tagName = match.groupValues[1]
            val version = tagName.takeIf { ANDROID_RELEASE_TAG_REGEX.matches(it) }
                ?.removePrefix("android-v")
                ?: return@mapIndexedNotNull null
            val blockStart = match.range.first
            val blockEnd = matches.getOrNull(index + 1)?.range?.first ?: body.length
            val block = body.substring(blockStart, blockEnd)
            val publishedAt = Regex("datetime=\"([^\"]+)\"")
                .find(block)
                ?.groupValues
                ?.getOrNull(1)
            val notesHtml = extractDivInnerHtml(
                block = block,
                marker = "data-test-selector=\"body-content\"",
            ).orEmpty()
            val notes = Html.fromHtml(notesHtml, Html.FROM_HTML_MODE_LEGACY)
                .toString()
                .trim()
            AppReleaseHistoryItem(
                version = version,
                releaseNotes = notes,
                releaseUrl = "https://github.com/$repository/releases/tag/$tagName",
                publishedAt = publishedAt,
            )
        }
    }

    private fun extractDivInnerHtml(block: String, marker: String): String? {
        val markerIndex = block.indexOf(marker)
        if (markerIndex < 0) return null
        val openingEnd = block.indexOf('>', startIndex = markerIndex)
        if (openingEnd < 0) return null
        val contentStart = openingEnd + 1
        val tokenRegex = Regex("</?div\\b[^>]*>", RegexOption.IGNORE_CASE)
        var depth = 0
        for (match in tokenRegex.findAll(block, contentStart)) {
            val token = match.value
            if (token.startsWith("</")) {
                if (depth == 0) return block.substring(contentStart, match.range.first)
                depth -= 1
            } else if (!token.endsWith("/>")) {
                depth += 1
            }
        }
        return null
    }

    private fun parseAndroidAtomReleases(
        body: String,
        includeMergedVTag: Boolean = false,
    ): List<AndroidAtomRelease> {
        val parser = Xml.newPullParser()
        parser.setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(body.reader())
        var event = parser.eventType
        var inEntry = false
        var currentText = StringBuilder()
        var version: String? = null
        var releaseUrl: String? = null
        var notes = ""
        var publishedAt: String? = null
        val releases = mutableListOf<AndroidAtomRelease>()
        while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            when (event) {
                org.xmlpull.v1.XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "entry" -> {
                            inEntry = true
                            currentText = StringBuilder()
                            version = null
                            releaseUrl = null
                            notes = ""
                            publishedAt = null
                        }
                        "link" -> if (inEntry && parser.getAttributeValue(null, "rel") == "alternate") {
                            releaseUrl = parser.getAttributeValue(null, "href")
                        }
                    }
                    currentText = StringBuilder()
                }
                org.xmlpull.v1.XmlPullParser.TEXT -> if (inEntry) currentText.append(parser.text)
                org.xmlpull.v1.XmlPullParser.END_TAG -> when (parser.name) {
                    "id" -> if (inEntry && version == null) {
                        val tag = currentText.toString().trim().substringAfterLast('/')
                        version = if (isPreviewReleaseText(tag)) {
                            null
                        } else {
                            androidVersion(tag)
                                ?: if (includeMergedVTag) mergedVTagVersion(tag) else null
                        }
                    }
                    "title" -> if (inEntry && version == null) {
                        val title = currentText.toString().trim()
                        version = if (isPreviewReleaseText(title)) {
                            null
                        } else {
                            Regex("android-v\\d+(?:\\.\\d+)+")
                                .find(title)
                                ?.value
                                ?.let(::androidVersion)
                                ?: if (includeMergedVTag) mergedVTagVersion(title) else null
                        }
                    }
                    "content" -> if (inEntry) notes = currentText.toString().trim()
                    "published", "updated" -> if (inEntry && publishedAt == null) {
                        publishedAt = currentText.toString().trim().takeIf { it.isNotBlank() }
                    }
                    "entry" -> {
                        val currentVersion = version
                        val currentUrl = releaseUrl
                        if (currentVersion != null && currentUrl != null) {
                            releases += AndroidAtomRelease(
                                version = currentVersion,
                                releaseUrl = currentUrl,
                                notes = notes,
                                publishedAt = publishedAt,
                            )
                        }
                        inEntry = false
                    }
                }
            }
            event = parser.next()
        }
        return releases
    }

    private fun androidVersion(tag: String?): String? =
        tag?.takeIf { ANDROID_RELEASE_TAG_REGEX.matches(it) }?.removePrefix("android-v")

    private fun mergedVTagVersion(text: String): String? {
        val match = Regex("v(\\d+(?:\\.\\d+)+)").find(text) ?: return null
        return match.groupValues[1]
    }

    /** 预览版 tag/标题只用于维护者测试，不参与正式更新检测。 */
    private fun isPreviewReleaseText(text: String): Boolean =
        text.contains("preview", ignoreCase = true) || text.contains("预览")

    private fun install(update: DownloadedUpdate) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.update.fileprovider",
            update.file,
        )
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onSuccess {
                _state.update { AppUpdateUiState.ReadyToInstall(update.version) }
            }
            .onFailure { error ->
                _state.update { AppUpdateUiState.Error(error.userMessage()) }
            }
    }

    private fun canRequestInstalls(): Boolean =
        context.packageManager.canRequestPackageInstalls()

    private data class DownloadedUpdate(
        val version: String,
        val file: File,
    )

    private data class AvailableRelease(
        val version: String,
        val notes: String,
        val downloadUrl: String,
        /** 仅 latest.json 提供；有值时优先按 versionCode 判断新旧。 */
        val versionCode: Long? = null,
        /** 仅 latest.json 提供；非空时下载完成后必须校验。 */
        val sha256: String? = null,
    )

    private data class AndroidAtomRelease(
        val version: String,
        val releaseUrl: String,
        val notes: String,
        val publishedAt: String?,
    )

    private data class ReleaseAsset(
        val name: String,
        val url: String,
        val version: String,
        val isDebug: Boolean,
    )

    companion object {
        private val APK_ASSET_REGEX = Regex(
            "^MyToken-(\\d+(?:\\.\\d+)+)-android(-debug)?\\.apk$",
            option = RegexOption.IGNORE_CASE,
        )
        private val ANDROID_RELEASE_TAG_REGEX = Regex("^android-v(\\d+(?:\\.\\d+)+)$")
        private val RELEASE_TAG_REGEX = Regex("^(?:android-)?v(\\d+(?:\\.\\d+)+)$")
        private const val APK_MIME = "application/vnd.android.package-archive"

        private fun org.json.JSONObject.hasApkAsset(): Boolean {
            val assets = optJSONArray("assets") ?: return false
            for (index in 0 until assets.length()) {
                if (APK_ASSET_REGEX.matchEntire(assets.getJSONObject(index).optString("name")) != null) {
                    return true
                }
            }
            return false
        }

        private fun org.json.JSONObject.apkAssets(): List<ReleaseAsset> {
            val assets = optJSONArray("assets") ?: return emptyList()
            return buildList {
                for (index in 0 until assets.length()) {
                    val asset = assets.getJSONObject(index)
                    val name = asset.optString("name")
                    val url = asset.optString("browser_download_url")
                    APK_ASSET_REGEX.matchEntire(name)?.let { match ->
                        add(
                            ReleaseAsset(
                                name = name,
                                url = url,
                                version = match.groupValues[1],
                                isDebug = match.groupValues[2].isNotEmpty(),
                            )
                        )
                    }
                }
            }.sortedBy { it.isDebug }
        }

        internal fun compareVersions(left: String, right: String): Int {
            val leftParts = left.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
            val rightParts = right.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
            for (index in 0 until maxOf(leftParts.size, rightParts.size)) {
                val difference = leftParts.getOrElse(index) { 0 } - rightParts.getOrElse(index) { 0 }
                if (difference != 0) return difference
            }
            return 0
        }

        internal const val RATE_LIMIT_MESSAGE = "GitHub 接口受限流，可在更新设置填写 GitHub 令牌"
        internal const val NETWORK_UNAVAILABLE_MESSAGE = "网络不可用，请检查网络连接后重试"
        internal const val MAX_METADATA_RESPONSE_BYTES = 2 * 1024 * 1024
        internal const val MAX_APK_BYTES = 512L * 1024 * 1024
        internal const val MAX_REDIRECTS = 5
        private const val STABLE_CHANNEL = "stable"
        private const val TIMEOUT_MESSAGE = "网络连接超时，请稍后重试"

        private val VERSION_NAME_REGEX = Regex("^[0-9]+(?:\\.[0-9]+)+$")
        private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        internal suspend fun request(
            url: String,
            headers: Map<String, String>,
            maxResponseBytes: Int = MAX_METADATA_RESPONSE_BYTES,
        ): UpdateResponse = withContext(Dispatchers.IO) {
            val connection = openFollowingRedirects(url, headers)
            try {
                val code = connection.responseCode
                if (code !in 200..299) throw UpdateHttpException(code)
                val bytes = connection.inputStream.use { input ->
                    readLimitedBytes(input, maxResponseBytes)
                }
                UpdateResponse(String(bytes, Charsets.UTF_8))
            } finally {
                connection.disconnect()
            }
        }

        private fun readLimitedBytes(
            input: java.io.InputStream,
            maxBytes: Int,
        ): ByteArray {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count == -1) break
                if (count > maxBytes - output.size()) {
                    throw IOException("更新响应内容过大")
                }
                output.write(buffer, 0, count)
            }
            return output.toByteArray()
        }

        /** 多级回退都失败时，选出对用户最有诊断价值的错误；保留国内源与 GitHub 两侧原因。 */
        private fun selectFetchError(
            distributionError: IOException?,
            manifestError: IOException,
            apiError: IOException,
            atomError: IOException,
        ): IOException {
            val errors = listOfNotNull(distributionError, manifestError, apiError, atomError)
            errors.firstOrNull { it.isNetworkUnavailable() }?.let { return it }
            errors.firstOrNull { it.isRateLimited() }?.let { return it }
            errors.firstOrNull { it is SocketTimeoutException }?.let { return it }
            if (distributionError != null) {
                val distributionReason = distributionError.message
                    ?.takeIf { it.isNotBlank() }
                    ?: "更新检查失败"
                val githubReason = apiError.message
                    ?.takeIf { it.isNotBlank() }
                    ?: "更新检查失败"
                return IOException("国内更新源：$distributionReason；GitHub：$githubReason")
            }
            return apiError
        }

        private fun Throwable.isRateLimited(): Boolean =
            this is UpdateHttpException && statusCode in RATE_LIMIT_CODES

        private fun Throwable.isNetworkUnavailable(): Boolean =
            this is UnknownHostException ||
                this is ConnectException ||
                this is NoRouteToHostException ||
                this is SocketException

        private val RATE_LIMIT_CODES = setOf(403, 429)

        internal fun sha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }

        private fun openConnection(url: String, headers: Map<String, String>): HttpURLConnection {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", "MyToken-Android-Updater")
            headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            return connection
        }

        /**
         * 手动跟随重定向并校验目标：只允许「同源」跳转，或目标为 HTTPS 且命中 GitHub 官方域名，
         * 避免 API Token、更新包或国内分发源请求被 30x 带去第三方主机/明文地址。
         * 跨主机仅允许跳转到 GitHub 官方 Release 资产域名，不允许离开同源端口
         * 或重定向到非 GitHub 第三方主机。
         */
        internal fun openFollowingRedirects(
            url: String,
            headers: Map<String, String>,
            maxRedirects: Int = MAX_REDIRECTS,
        ): HttpURLConnection {
            var currentUrl = url
            var redirects = 0
            while (true) {
                val connection = openConnection(currentUrl, headers)
                val code = runCatching { connection.responseCode }.getOrElse { error ->
                    connection.disconnect()
                    throw error
                }
                if (code !in REDIRECT_CODES) return connection
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("更新地址重定向缺少目标")
                }
                val resolved = runCatching {
                    URI(currentUrl).resolve(location.trim()).toString()
                }.getOrNull() ?: throw IOException("更新地址重定向目标无效")
                if (!isRedirectAllowed(currentUrl, resolved)) {
                    throw IOException("更新地址重定向不受信任")
                }
                redirects++
                if (redirects > maxRedirects) {
                    throw IOException("更新地址重定向次数过多")
                }
                currentUrl = resolved
            }
        }

        internal fun isRedirectAllowed(fromUrl: String, toUrl: String): Boolean {
            val from = runCatching { URI(fromUrl) }.getOrNull() ?: return false
            val to = runCatching { URI(toUrl) }.getOrNull() ?: return false
            val fromHost = from.host?.lowercase(Locale.US) ?: return false
            val toHost = to.host?.lowercase(Locale.US) ?: return false
            val toScheme = to.scheme?.lowercase(Locale.US) ?: return false
            val fromScheme = from.scheme?.lowercase(Locale.US) ?: return false
            if (fromHost == toHost) {
                if (from.port != to.port) return false
                if (fromScheme == toScheme) return true
                return fromScheme == "http" && toScheme == "https"
            }
            if (toScheme != "https") return false
            return isGitHubOwnedHost(toHost)
        }

        /** GitHub 官方域名（含 Release 资产域名），允许跨主机重定向作为安全目标。 */
        private fun isGitHubOwnedHost(host: String): Boolean =
            host == "github.com" ||
                host.endsWith(".github.com") ||
                host == "githubusercontent.com" ||
                host.endsWith(".githubusercontent.com")

        private fun Throwable.userMessage(): String = when {
            isNetworkUnavailable() -> NETWORK_UNAVAILABLE_MESSAGE
            isRateLimited() -> RATE_LIMIT_MESSAGE
            this is SocketTimeoutException -> TIMEOUT_MESSAGE
            this is IOException -> message ?: "网络异常，请稍后重试"
            else -> "检查更新失败，请稍后重试"
        }
    }
}

/** HTTP 非 2xx 响应；保留状态码用于区分限流与普通失败。 */
internal class UpdateHttpException(
    val statusCode: Int,
    message: String = "GitHub 更新检查失败（HTTP $statusCode）",
) : IOException(message)

data class UpdateResponse(val body: String)
