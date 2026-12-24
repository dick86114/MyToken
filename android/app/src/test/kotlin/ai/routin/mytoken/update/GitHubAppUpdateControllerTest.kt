package ai.routin.mytoken.update

import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.core.diagnostics.AppLogStore
import ai.routin.mytoken.data.preferences.AppPreferencesRepository
import ai.routin.mytoken.feature.settings.AppPreferencesReleaseNotesCacheStore
import ai.routin.mytoken.feature.settings.AppUpdateUiState
import ai.routin.mytoken.feature.settings.AppReleaseHistoryUiState
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GitHubAppUpdateControllerTest {

    private val atom = """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <entry>
            <id>tag:github.com,2008:Repository/1/android-v0.0.9</id>
            <updated>2026-09-08T12:00:00Z</updated>
            <link rel="alternate" href="https://github.com/dick86114/MyToken/releases/tag/android-v0.0.9" />
            <title>MyToken Android v0.0.9</title>
          </entry>
        </feed>
    """.trimIndent()

    @Test
    fun 启动检查同一进程只触发一次() = runBlocking {
        val requests = AtomicInteger()
        val body = """
        [
          {"tag_name":"v5.5.0","assets":[
            {"name":"MyToken-5.5.0-android.apk","browser_download_url":"https://example.com/MyToken-5.5.0-android.apk"}
          ],"html_url":"https://github.com/dick86114/MyToken/releases/tag/v5.5.0"}
        ]
        """.trimIndent()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "5.5.0",
            network = { _, _ ->
                requests.incrementAndGet()
                UpdateResponse(body)
            },
        )

        controller.checkForUpdatesOnLaunch()
        controller.checkForUpdatesOnLaunch()

        withTimeout(5_000) {
            controller.state.first {
                it is AppUpdateUiState.UpToDate ||
                    it is AppUpdateUiState.Available ||
                    it is AppUpdateUiState.Error
            }
        }
        // 检查链首先请求国内分发源清单，再请求 latest.json（失败后回退 API），
        // 两次启动调用只应产生一轮请求。
        assertEquals(3, requests.get())
    }

    @Test
    fun GitHub回退全部直连官方域名且不改写为第三方镜像() = runBlocking {
        val requested = mutableListOf<String>()
        val probed = mutableListOf<String>()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "0.0.1",
            network = { url, _ ->
                requested.add(url)
                if (url.startsWith("https://api.github.com")) throw IOException("blocked")
                UpdateResponse(atom)
            },
            probeStatus = { url ->
                probed.add(url)
                200
            },
        )

        controller.checkForUpdates()
        val state = withTimeout(5_000) {
            // 等终态而不是“非 Checking”：checkForUpdates 异步启动时状态仍是 Idle，
            // “非 Checking”会立即匹配到 Idle 造成竞态（CI 上必然复现）。
            controller.state.first {
                it is AppUpdateUiState.Available ||
                    it is AppUpdateUiState.Error ||
                    it is AppUpdateUiState.UpToDate
            }
        }

        val officialPrefixes = listOf(
            "https://github.com/dick86114/MyToken/",
            "https://api.github.com/",
            "https://download.ali.idickies.cc/",
        )
        assertTrue(
            "requests=$requested",
            requested.all { url -> officialPrefixes.any { url.startsWith(it) } },
        )
        assertTrue(
            "requests=$requested",
            requested.contains(
                "https://github.com/dick86114/MyToken/releases/latest/download/latest.json",
            ),
        )
        assertTrue(
            "requests=$requested",
            requested.contains("https://github.com/dick86114/MyToken/releases.atom"),
        )
        assertTrue(
            "requests=$requested",
            requested.none { url ->
                url.contains("ghfast.top") || url.contains("gh-proxy") || url.contains("ghproxy")
            },
        )
        assertTrue(
            "probed=$probed",
            probed.isNotEmpty() &&
                probed.all { it.startsWith("https://github.com/dick86114/MyToken/releases/download/") },
        )
        assertTrue(state is AppUpdateUiState.Available)
        val available = state as AppUpdateUiState.Available
        assertEquals(
            "https://github.com/dick86114/MyToken/releases/download/v0.0.9/MyToken-0.0.9-android.apk",
            available.downloadUrl,
        )
    }

    @Test
    fun API请求携带GitHub令牌() = runBlocking {
        val body = """
        [
          {"tag_name":"v5.5.1","assets":[
            {"name":"MyToken-5.5.1-android.apk","browser_download_url":"https://example.com/MyToken-5.5.1-android.apk"}
          ],"html_url":"https://github.com/dick86114/MyToken/releases/tag/v5.5.1"}
        ]
        """.trimIndent()
        val headersByUrl = mutableMapOf<String, Map<String, String>>()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "5.5.0",
            gitHubTokenProvider = { " ghp_test-token " },
            network = { url, requestHeaders ->
                headersByUrl[url] = requestHeaders
                UpdateResponse(body)
            },
        )

        controller.checkForUpdates()
        val state = withTimeout(5_000) {
            controller.state.first {
                it is AppUpdateUiState.Available ||
                    it is AppUpdateUiState.Error ||
                    it is AppUpdateUiState.UpToDate
            }
        }

        assertTrue(state is AppUpdateUiState.Available)
        val apiRequest = headersByUrl.entries.single { it.key.startsWith("https://api.github.com") }
        assertEquals("Bearer ghp_test-token", apiRequest.value["Authorization"])
    }

    @Test
    fun 合并Release下vTag携带APK时可检测更新() = runBlocking {
        val body = """
        [
          {"tag_name":"v5.5.1","assets":[
            {"name":"MyToken.dmg","browser_download_url":"https://example.com/MyToken.dmg"},
            {"name":"MyToken-5.5.1-android.apk","browser_download_url":"https://example.com/MyToken-5.5.1-android.apk"}
          ],"body":"双端合并"},
          {"tag_name":"v5.5.0","assets":[{"name":"MyToken.dmg","browser_download_url":"https://example.com/MyToken.dmg"}],"body":"仅 macOS"}
        ]
        """.trimIndent()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "5.5.0",
            network = { _, _ -> UpdateResponse(body) },
        )

        controller.checkForUpdates()
        val state = withTimeout(5_000) {
            controller.state.first {
                it is AppUpdateUiState.Available ||
                    it is AppUpdateUiState.Error ||
                    it is AppUpdateUiState.UpToDate
            }
        }

        assertTrue(state is AppUpdateUiState.Available)
        val available = state as AppUpdateUiState.Available
        assertEquals("5.5.1", available.version)
        assertEquals("https://example.com/MyToken-5.5.1-android.apk", available.downloadUrl)
    }

    @Test
    fun 预览版与草稿Release不会被当作可用更新() = runBlocking {
        val body = """
        [
          {"tag_name":"v6.3.0","draft":true,"assets":[
            {"name":"MyToken-6.3.0-android.apk","browser_download_url":"https://example.com/draft.apk"}
          ]},
          {"tag_name":"v6.2.0","prerelease":true,"assets":[
            {"name":"MyToken-6.2.0-android.apk","browser_download_url":"https://example.com/preview.apk"}
          ]},
          {"tag_name":"v6.1.0","prerelease":false,"assets":[
            {"name":"MyToken-6.1.0-android.apk","browser_download_url":"https://example.com/stable.apk"}
          ]}
        ]
        """.trimIndent()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.1.0",
            network = { _, _ -> UpdateResponse(body) },
        )

        controller.checkForUpdates()
        val state = withTimeout(5_000) {
            controller.state.first {
                it is AppUpdateUiState.UpToDate ||
                    it is AppUpdateUiState.Available ||
                    it is AppUpdateUiState.Error
            }
        }

        assertTrue("预览版/草稿不应触发正式版更新：$state", state is AppUpdateUiState.UpToDate)
    }

    @Test
    fun 预览版命名即使未标记prerelease也不会进入更新() = runBlocking {
        val body = """
        [
          {"tag_name":"android-preview-6.2.0-1","prerelease":false,"assets":[
            {"name":"MyToken-6.2.0-android-preview.1.apk","browser_download_url":"https://example.com/preview.apk"}
          ]},
          {"tag_name":"v6.1.0","prerelease":false,"assets":[
            {"name":"MyToken-6.1.0-android.apk","browser_download_url":"https://example.com/stable.apk"}
          ]}
        ]
        """.trimIndent()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.1.0",
            network = { _, _ -> UpdateResponse(body) },
        )

        controller.checkForUpdates()
        val state = withTimeout(5_000) {
            controller.state.first {
                it is AppUpdateUiState.UpToDate ||
                    it is AppUpdateUiState.Available ||
                    it is AppUpdateUiState.Error
            }
        }

        assertTrue("预览版命名不应匹配正式更新：$state", state is AppUpdateUiState.UpToDate)
    }

    @Test
    fun 历史版本不包含预览版与草稿Release() = runBlocking {
        val body = """
        [
          {"tag_name":"v6.3.0","draft":true,"html_url":"https://github.com/dick86114/MyToken/releases/tag/v6.3.0","body":"草稿","published_at":"2026-10-03T00:00:00Z","assets":[
            {"name":"MyToken-6.3.0-android.apk","browser_download_url":"https://example.com/draft.apk"}
          ]},
          {"tag_name":"v6.2.0","prerelease":true,"html_url":"https://github.com/dick86114/MyToken/releases/tag/v6.2.0","body":"预览","published_at":"2026-10-02T00:00:00Z","assets":[
            {"name":"MyToken-6.2.0-android.apk","browser_download_url":"https://example.com/preview.apk"}
          ]},
          {"tag_name":"v6.1.0","prerelease":false,"html_url":"https://github.com/dick86114/MyToken/releases/tag/v6.1.0","body":"正式","published_at":"2026-10-01T00:00:00Z","assets":[
            {"name":"MyToken-6.1.0-android.apk","browser_download_url":"https://example.com/stable.apk"}
          ]}
        ]
        """.trimIndent()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.1.0",
            network = { _, _ -> UpdateResponse(body) },
        )

        controller.loadReleaseHistory()
        val state = withTimeout(5_000) {
            controller.releaseHistoryState.first { it is AppReleaseHistoryUiState.Loaded }
        } as AppReleaseHistoryUiState.Loaded

        assertEquals(listOf("6.1.0"), state.releases.map { it.version })
    }

    @Test
    fun Atom中的预览版不会覆盖正式版() = runBlocking {
        val previewAndStableAtom = """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <entry>
            <id>tag:github.com,2008:Repository/1/android-preview-v0.0.9-1</id>
            <updated>2026-10-02T12:00:00Z</updated>
            <link rel="alternate" href="https://github.com/dick86114/MyToken/releases/tag/android-preview-v0.0.9-1" />
            <title>MyToken Android v0.0.9 预览版 1</title>
          </entry>
          <entry>
            <id>tag:github.com,2008:Repository/1/android-v0.0.8</id>
            <updated>2026-10-01T12:00:00Z</updated>
            <link rel="alternate" href="https://github.com/dick86114/MyToken/releases/tag/android-v0.0.8" />
            <title>MyToken Android v0.0.8</title>
          </entry>
        </feed>
        """.trimIndent()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "0.0.1",
            network = { url, _ ->
                if (url.startsWith("https://api.github.com")) throw IOException("blocked")
                UpdateResponse(previewAndStableAtom)
            },
            probeStatus = { _ -> 200 },
        )

        controller.checkForUpdates()
        val state = withTimeout(5_000) {
            controller.state.first {
                it is AppUpdateUiState.Available ||
                    it is AppUpdateUiState.Error ||
                    it is AppUpdateUiState.UpToDate
            }
        }

        assertTrue("预览版不应成为更新候选：$state", state is AppUpdateUiState.Available)
        val available = state as AppUpdateUiState.Available
        assertEquals("0.0.8", available.version)
        assertEquals(
            "https://github.com/dick86114/MyToken/releases/download/v0.0.8/MyToken-0.0.8-android.apk",
            available.downloadUrl,
        )
    }

    @Test
    fun 历史版本纳入带APK的vTag并排除仅macOS的vTag() = runBlocking {
        val body = """
        [
          {"tag_name":"v5.5.1","html_url":"https://github.com/dick86114/MyToken/releases/tag/v5.5.1","body":"双端合并","published_at":"2026-09-22T15:59:44Z","assets":[
            {"name":"MyToken-5.5.1-android.apk","browser_download_url":"https://example.com/MyToken-5.5.1-android.apk"}
          ]},
          {"tag_name":"v5.5.0","html_url":"https://github.com/dick86114/MyToken/releases/tag/v5.5.0","body":"仅 macOS","published_at":"2026-09-22T14:19:39Z","assets":[
            {"name":"MyToken.dmg","browser_download_url":"https://example.com/MyToken.dmg"}
          ]},
          {"tag_name":"android-v5.4.4","html_url":"https://github.com/dick86114/MyToken/releases/tag/android-v5.4.4","body":"旧版","published_at":"2026-09-22T09:01:02Z"}
        ]
        """.trimIndent()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "5.4.4",
            network = { _, _ -> UpdateResponse(body) },
        )

        controller.loadReleaseHistory()
        val state = withTimeout(5_000) {
            controller.releaseHistoryState.first { it is AppReleaseHistoryUiState.Loaded }
        } as AppReleaseHistoryUiState.Loaded

        assertEquals(listOf("5.5.1", "5.4.4"), state.releases.map { it.version })
    }

    @Test
    fun 历史版本只保留Android发布并按版本倒序去重() = runBlocking {
        val body = """
        [
          {"tag_name":"android-v0.0.8","html_url":"https://github.com/dick86114/MyToken/releases/tag/android-v0.0.8","body":"旧版本","published_at":"2026-08-01T10:00:00Z"},
          {"tag_name":"macos-v0.0.9","html_url":"https://github.com/dick86114/MyToken/releases/tag/macos-v0.0.9","body":"macOS","published_at":"2026-09-08T12:00:00Z"},
          {"tag_name":"android-v0.0.9","html_url":"https://github.com/dick86114/MyToken/releases/tag/android-v0.0.9","body":"新版本","published_at":"2026-09-09T12:00:00Z"},
          {"tag_name":"android-v0.0.9","html_url":"https://github.com/dick86114/MyToken/releases/tag/android-v0.0.9-copy","body":"重复版本","published_at":"2026-09-10T12:00:00Z"}
        ]
        """.trimIndent()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "0.0.9",
            network = { _, _ -> UpdateResponse(body) },
        )

        controller.loadReleaseHistory()
        val state = withTimeout(5_000) {
            controller.releaseHistoryState.first { it is AppReleaseHistoryUiState.Loaded }
        } as AppReleaseHistoryUiState.Loaded

        assertEquals(listOf("0.0.9", "0.0.8"), state.releases.map { it.version })
        assertEquals("新版本", state.releases.first().releaseNotes)
        assertFalse(state.releases.any { it.releaseNotes == "macOS" })
    }

    @Test
    fun API限流时HTML分页补齐完整历史() = runBlocking {
        val firstPage = """
        <html>
          <section id="release-android-v0.1.0">
            <a href="/dick86114/MyToken/releases/tag/android-v0.1.0">MyToken Android v0.1.0</a>
            <div data-test-selector="body-content" class="markdown-body"><p>当前版本</p></div>
            <relative-time datetime="2026-09-11T04:37:54Z"></relative-time>
          </section>
          <a rel="next" href="/dick86114/MyToken/releases?page=2">Next</a>
        </html>
        """.trimIndent()
        val secondPage = """
        <html>
          <section id="release-android-v0.0.9">
            <a href="/dick86114/MyToken/releases/tag/android-v0.0.9">MyToken Android v0.0.9</a>
            <div data-test-selector="body-content" class="markdown-body"><p>旧版本</p></div>
            <relative-time datetime="2026-09-08T12:00:00Z"></relative-time>
          </section>
        </html>
        """.trimIndent()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "0.1.0",
            network = { url, _ ->
                if (url.startsWith("https://api.github.com")) throw IOException("rate limited")
                UpdateResponse(if (url.contains("page=2")) secondPage else firstPage)
            },
        )

        controller.loadReleaseHistory()
        val state = withTimeout(5_000) {
            controller.releaseHistoryState.first { it is AppReleaseHistoryUiState.Loaded }
        } as AppReleaseHistoryUiState.Loaded

        assertEquals(listOf("0.1.0", "0.0.9"), state.releases.map { it.version })
        assertEquals("当前版本", state.releases.first().releaseNotes)
        assertEquals("旧版本", state.releases.last().releaseNotes)
    }

    @Test
    fun 历史版本在API限流时回退到AtomFeed() = runBlocking {
        val historyAtom = """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns="http://www.w3.org/2005/Atom">
          <entry>
            <id>tag:github.com,2008:Repository/1/android-v0.0.9</id>
            <updated>2026-09-09T12:00:00Z</updated>
            <link rel="alternate" href="https://github.com/dick86114/MyToken/releases/tag/android-v0.0.9" />
            <title>MyToken Android v0.0.9</title>
            <content type="html">&lt;p&gt;当前版本&lt;/p&gt;</content>
          </entry>
          <entry>
            <id>tag:github.com,2008:Repository/1/android-v0.0.8</id>
            <updated>2026-08-01T10:00:00Z</updated>
            <link rel="alternate" href="https://github.com/dick86114/MyToken/releases/tag/android-v0.0.8" />
            <title>MyToken Android v0.0.8</title>
            <content type="html">&lt;p&gt;旧版本&lt;/p&gt;</content>
          </entry>
        </feed>
        """.trimIndent()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "0.0.9",
            network = { url, _ ->
                if (url.startsWith("https://api.github.com")) throw IOException("rate limited")
                UpdateResponse(historyAtom)
            },
        )

        controller.loadReleaseHistory()
        val state = withTimeout(5_000) {
            controller.releaseHistoryState.first { it is AppReleaseHistoryUiState.Loaded }
        } as AppReleaseHistoryUiState.Loaded

        assertEquals(listOf("0.0.9", "0.0.8"), state.releases.map { it.version })
        assertEquals("<p>当前版本</p>", state.releases.first().releaseNotes)
    }

    @Test
    fun 清单可用时按versionCode返回可用更新且不请求API() = runBlocking {
        val requested = mutableListOf<String>()
        val apkUrl =
            "https://github.com/dick86114/MyToken/releases/download/v6.3.0/MyToken-6.3.0-android.apk"
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.2.3",
            currentVersionCode = 623,
            network = { url, _ ->
                requested += url
                if (url.endsWith("/latest.json")) {
                    UpdateResponse(manifestJson(notes = "清单更新说明"))
                } else {
                    UpdateResponse("[]")
                }
            },
        )

        controller.checkForUpdates()
        val state = awaitUpdateState(controller)

        assertTrue("state=$state", state is AppUpdateUiState.Available)
        val available = state as AppUpdateUiState.Available
        assertEquals("6.3.0", available.version)
        assertEquals("清单更新说明", available.releaseNotes)
        assertEquals(apkUrl, available.downloadUrl)
        assertEquals(
            listOf(
                DistributionUpdateSource.DEFAULT_MANIFEST_URL,
                "https://github.com/dick86114/MyToken/releases/latest/download/latest.json",
            ),
            requested,
        )
    }

    @Test
    fun 清单versionCode不高于本地时判定为最新() = runBlocking {
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            // 版本名比清单低，但 versionCode 相同：清单的 versionCode 说了算。
            currentVersionName = "6.2.0",
            currentVersionCode = 623,
            network = { _, _ -> UpdateResponse(manifestJson(versionName = "6.2.3", versionCode = 623)) },
        )

        controller.checkForUpdates()
        val state = awaitUpdateState(controller)

        assertTrue("state=$state", state is AppUpdateUiState.UpToDate)
    }

    @Test
    fun 清单不可用时回退API() = runBlocking {
        val requested = mutableListOf<String>()
        val apiBody = """
        [
          {"tag_name":"v6.3.0","assets":[
            {"name":"MyToken-6.3.0-android.apk","browser_download_url":"https://example.com/api.apk"}
          ]}
        ]
        """.trimIndent()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.2.3",
            currentVersionCode = 623,
            network = { url, _ ->
                requested += url
                if (url.endsWith("/latest.json")) throw UpdateHttpException(404)
                UpdateResponse(apiBody)
            },
        )

        controller.checkForUpdates()
        val state = awaitUpdateState(controller)

        assertTrue("state=$state", state is AppUpdateUiState.Available)
        assertEquals("6.3.0", (state as AppUpdateUiState.Available).version)
        assertEquals("https://example.com/api.apk", state.downloadUrl)
        assertTrue(requested.any { it.startsWith("https://api.github.com") })
    }

    @Test
    fun 清单校验值格式错误时回退API() = runBlocking {
        val requested = mutableListOf<String>()
        val apiBody = """
        [
          {"tag_name":"v6.3.0","assets":[
            {"name":"MyToken-6.3.0-android.apk","browser_download_url":"https://example.com/api.apk"}
          ]}
        ]
        """.trimIndent()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.2.3",
            currentVersionCode = 623,
            network = { url, _ ->
                requested += url
                if (url.endsWith("/latest.json")) {
                    UpdateResponse(manifestJson(sha256 = "not-a-sha256"))
                } else {
                    UpdateResponse(apiBody)
                }
            },
        )

        controller.checkForUpdates()
        val state = awaitUpdateState(controller)

        assertTrue("state=$state", state is AppUpdateUiState.Available)
        assertEquals("https://example.com/api.apk", (state as AppUpdateUiState.Available).downloadUrl)
        assertTrue(requested.any { it.startsWith("https://api.github.com") })
    }

    @Test
    fun 清单安装包指向非本仓库地址时回退API() = runBlocking {
        val requested = mutableListOf<String>()
        val apiBody = """
        [
          {"tag_name":"v6.3.0","assets":[
            {"name":"MyToken-6.3.0-android.apk","browser_download_url":"https://example.com/api.apk"}
          ]}
        ]
        """.trimIndent()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.2.3",
            currentVersionCode = 623,
            network = { url, _ ->
                requested += url
                if (url.endsWith("/latest.json")) {
                    UpdateResponse(manifestJson(apkUrl = "https://evil.example.com/MyToken.apk"))
                } else {
                    UpdateResponse(apiBody)
                }
            },
        )

        controller.checkForUpdates()
        val state = awaitUpdateState(controller)

        assertTrue("state=$state", state is AppUpdateUiState.Available)
        assertEquals("https://example.com/api.apk", (state as AppUpdateUiState.Available).downloadUrl)
        assertTrue(requested.any { it.startsWith("https://api.github.com") })
    }

    @Test
    fun 清单与下载地址直连GitHub官方域名() = runBlocking {
        val requested = mutableListOf<String>()
        val apkUrl =
            "https://github.com/dick86114/MyToken/releases/download/v6.3.0/MyToken-6.3.0-android.apk"
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.2.3",
            currentVersionCode = 623,
            network = { url, _ ->
                requested += url
                if (url.endsWith("/latest.json")) {
                    UpdateResponse(manifestJson(apkUrl = apkUrl))
                } else {
                    UpdateResponse("[]")
                }
            },
        )

        controller.checkForUpdates()
        val state = awaitUpdateState(controller)

        assertTrue("state=$state", state is AppUpdateUiState.Available)
        assertEquals(
            listOf(
                DistributionUpdateSource.DEFAULT_MANIFEST_URL,
                "https://github.com/dick86114/MyToken/releases/latest/download/latest.json",
            ),
            requested,
        )
        assertTrue(
            "国内分发源失败后的 GitHub 请求必须直连官方域名：$requested",
            requested.drop(1).all { it.startsWith("https://github.com/dick86114/MyToken/") },
        )
        assertEquals(apkUrl, (state as AppUpdateUiState.Available).downloadUrl)
    }

    @Test
    fun 清单与API都失败时直连Atom回退() = runBlocking {
        val requested = mutableListOf<String>()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "0.0.1",
            network = { url, _ ->
                requested += url
                when {
                    url.endsWith("/latest.json") -> throw UpdateHttpException(404)
                    url.startsWith("https://api.github.com") -> throw UpdateHttpException(429)
                    else -> UpdateResponse(atom)
                }
            },
            probeStatus = { url ->
                if (url.startsWith("https://github.com/dick86114/MyToken/releases/download/")) 200 else 404
            },
        )

        controller.checkForUpdates()
        val state = awaitUpdateState(controller)

        assertTrue("state=$state", state is AppUpdateUiState.Available)
        val available = state as AppUpdateUiState.Available
        assertEquals("0.0.9", available.version)
        assertEquals(
            "https://github.com/dick86114/MyToken/releases/download/v0.0.9/MyToken-0.0.9-android.apk",
            available.downloadUrl,
        )
        assertEquals(
            "国内源失败后应按官方清单→API→Atom 顺序回退",
            listOf(
                DistributionUpdateSource.DEFAULT_MANIFEST_URL,
                "https://github.com/dick86114/MyToken/releases/latest/download/latest.json",
                "https://api.github.com/repos/dick86114/MyToken/releases?per_page=100",
                "https://github.com/dick86114/MyToken/releases.atom",
            ),
            requested,
        )
        assertTrue(
            "GitHub 回退请求不得指向第三方镜像：$requested",
            requested.drop(1).all {
                it.startsWith("https://github.com/") || it.startsWith("https://api.github.com/")
            },
        )
    }

    @Test
    fun 接口限流时给出GitHub令牌提示() = runBlocking {
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.2.3",
            network = { url, _ ->
                when {
                    url.endsWith("/latest.json") -> throw UpdateHttpException(404)
                    url.startsWith("https://api.github.com") -> throw UpdateHttpException(403)
                    else -> throw UpdateHttpException(429)
                }
            },
        )

        controller.checkForUpdates()
        val state = awaitUpdateState(controller)

        assertTrue("state=$state", state is AppUpdateUiState.Error)
        val message = (state as AppUpdateUiState.Error).message
        assertEquals(GitHubAppUpdateController.RATE_LIMIT_MESSAGE, message)
        assertFalse("限流提示不再引导配置镜像：$message", message.contains("镜像"))
        assertTrue("限流提示应引导填写 GitHub 令牌：$message", message.contains("GitHub 令牌"))
    }

    @Test
    fun 网络不可用时给出独立文案() = runBlocking {
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.2.3",
            network = { _, _ -> throw UnknownHostException("offline") },
        )

        controller.checkForUpdates()
        val state = awaitUpdateState(controller)

        assertTrue("state=$state", state is AppUpdateUiState.Error)
        assertEquals(
            GitHubAppUpdateController.NETWORK_UNAVAILABLE_MESSAGE,
            (state as AppUpdateUiState.Error).message,
        )
    }

    @Test
    fun 清单校验值不一致时删除临时包且不安装() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = GitHubAppUpdateController(
            context = context,
            currentVersionName = "6.2.3",
            currentVersionCode = 623,
            network = { url, _ ->
                if (url.endsWith("/latest.json")) {
                    UpdateResponse(manifestJson(sha256 = "0".repeat(64)))
                } else {
                    throw UpdateHttpException(404)
                }
            },
            downloadOverride = { _, file -> file.writeBytes("tampered-apk".toByteArray()) },
        )

        controller.checkForUpdates()
        val available = withTimeout(5_000) {
            controller.state.first { it is AppUpdateUiState.Available }
        } as AppUpdateUiState.Available
        controller.downloadAndInstall(available.version, available.downloadUrl)
        val state = withTimeout(5_000) {
            controller.state.first {
                it is AppUpdateUiState.NeedsInstallPermission ||
                    it is AppUpdateUiState.ReadyToInstall ||
                    it is AppUpdateUiState.Error
            }
        }

        assertTrue("应拒绝安装：$state", state is AppUpdateUiState.Error)
        assertEquals("安装包校验失败", (state as AppUpdateUiState.Error).message)
        val directory = context.getExternalFilesDir("updates") ?: File(context.filesDir, "updates")
        assertTrue(
            "临时文件应被删除：${directory.listFiles()?.toList()}",
            directory.listFiles().isNullOrEmpty(),
        )
    }

    @Test
    fun 清单校验值一致时下载完成并进入安装流程() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val apkBytes = "real-apk-bytes".toByteArray()
        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(apkBytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val controller = GitHubAppUpdateController(
            context = context,
            currentVersionName = "6.2.3",
            currentVersionCode = 623,
            network = { url, _ ->
                if (url.endsWith("/latest.json")) {
                    UpdateResponse(manifestJson(sha256 = sha256))
                } else {
                    throw UpdateHttpException(404)
                }
            },
            downloadOverride = { _, file -> file.writeBytes(apkBytes) },
        )

        controller.checkForUpdates()
        val available = withTimeout(5_000) {
            controller.state.first { it is AppUpdateUiState.Available }
        } as AppUpdateUiState.Available
        controller.downloadAndInstall(available.version, available.downloadUrl)
        val state = withTimeout(5_000) {
            controller.state.first {
                it is AppUpdateUiState.NeedsInstallPermission ||
                    it is AppUpdateUiState.ReadyToInstall ||
                    it is AppUpdateUiState.Error
            }
        }

        assertTrue(
            "下载完成后应进入安装权限或安装器流程：$state",
            state is AppUpdateUiState.NeedsInstallPermission || state is AppUpdateUiState.ReadyToInstall,
        )
        val directory = context.getExternalFilesDir("updates") ?: File(context.filesDir, "updates")
        val target = File(directory, "MyToken-6.3.0.apk")
        assertTrue("安装包应保留：${directory.listFiles()?.toList()}", target.isFile)
        assertTrue(target.readBytes().contentEquals(apkBytes))
    }

    /** 轻量本地 HTTP mock；Android 单测编译 classpath 不含 JDK 的 com.sun.net.httpserver。 */
    private class LocalHttpServer(
        private val handler: (LocalHttpServer, String) -> RawResponse,
    ) : Closeable {
        data class RawResponse(
            val status: Int,
            val body: ByteArray = ByteArray(0),
            val headers: Map<String, String> = emptyMap(),
        )

        private val serverSocket = ServerSocket(0, 16, InetAddress.getLoopbackAddress())
        private val thread = Thread({ acceptLoop() }, "local-http-mock").apply {
            isDaemon = true
            start()
        }
        val port: Int get() = serverSocket.localPort
        val baseUrl: String get() = "http://127.0.0.1:$port"

        override fun close() {
            runCatching { serverSocket.close() }
            thread.join(1_000)
        }

        private fun acceptLoop() {
            while (!serverSocket.isClosed) {
                try {
                    serverSocket.accept().use { socket -> handle(socket) }
                } catch (_: IOException) {
                    if (serverSocket.isClosed) return
                }
            }
        }

        private fun handle(socket: Socket) {
            val reader = socket.getInputStream().bufferedReader()
            val requestLine = reader.readLine() ?: return
            val path = requestLine.split(" ").getOrNull(1) ?: "/"
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
            }
            val response = handler(this, path)
            val out = socket.getOutputStream()
            val reason = when (response.status) {
                200 -> "OK"
                302 -> "Found"
                else -> "Mock"
            }
            val head = buildString {
                append("HTTP/1.1 ${response.status} $reason\r\n")
                response.headers.forEach { (name, value) -> append("$name: $value\r\n") }
                append("Content-Length: ${response.body.size}\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(head.toByteArray(Charsets.US_ASCII))
            out.write(response.body)
            out.flush()
        }
    }

    private fun startHttpServer(handler: (LocalHttpServer, String) -> LocalHttpServer.RawResponse): LocalHttpServer =
        LocalHttpServer(handler)

    @Test
    fun 更新响应超过大小上限时拒绝读取() = runBlocking {
        val server = startHttpServer { _, path ->
            if (path == "/huge") {
                LocalHttpServer.RawResponse(200, ByteArray(256) { 'x'.code.toByte() })
            } else {
                LocalHttpServer.RawResponse(404)
            }
        }
        try {
            val error = runCatching {
                GitHubAppUpdateController.request(
                    url = "${server.baseUrl}/huge",
                    headers = emptyMap(),
                    maxResponseBytes = 64,
                )
            }.exceptionOrNull()

            assertTrue("应抛出 IOException：$error", error is IOException)
            assertTrue(error!!.message!!.contains("过大"))
        } finally {
            server.close()
        }
    }

    @Test
    fun 同源HTTPS重定向会被跟随() = runBlocking {
        val server = startHttpServer { server, path ->
            when (path) {
                "/from" -> LocalHttpServer.RawResponse(
                    302,
                    headers = mapOf("Location" to "${server.baseUrl}/to"),
                )
                "/to" -> LocalHttpServer.RawResponse(200, "redirected-ok".toByteArray())
                else -> LocalHttpServer.RawResponse(404)
            }
        }
        try {
            val response = GitHubAppUpdateController.request(
                url = "${server.baseUrl}/from",
                headers = emptyMap(),
            )
            assertEquals("redirected-ok", response.body)
        } finally {
            server.close()
        }
    }

    @Test
    fun 跨主机重定向被拒绝且不访问目标() = runBlocking {
        val targetHits = AtomicInteger()
        val server = startHttpServer { _, path ->
            if (path == "/from") {
                LocalHttpServer.RawResponse(
                    302,
                    headers = mapOf("Location" to "https://evil.example/steal"),
                )
            } else {
                targetHits.incrementAndGet()
                LocalHttpServer.RawResponse(200, "should-not-hit".toByteArray())
            }
        }
        try {
            val error = runCatching {
                GitHubAppUpdateController.request(
                    url = "${server.baseUrl}/from",
                    headers = mapOf("Authorization" to "Bearer secret"),
                )
            }.exceptionOrNull()
            assertTrue("跨主机重定向应被拒绝：$error", error is IOException)
            assertTrue(error!!.message!!.contains("不受信任"))
            assertEquals(0, targetHits.get())
        } finally {
            server.close()
        }
    }

    @Test
    fun 重定向策略只允许HTTPS同源或GitHub官方域名() {
        assertTrue(
            GitHubAppUpdateController.isRedirectAllowed(
                "https://github.com/dick86114/MyToken/releases/download/v1/a.apk",
                "https://objects.githubusercontent.com/github-production-release-asset/1",
            ),
        )
        assertTrue(
            GitHubAppUpdateController.isRedirectAllowed(
                "https://github.com/dick86114/MyToken/releases/download/v1/a.apk",
                "https://github.com/dick86114/MyToken/releases/download/v1/a.apk?retry=1",
            ),
        )
        assertTrue(
            GitHubAppUpdateController.isRedirectAllowed(
                "https://api.github.com/repos/x/y/releases",
                "https://api.github.com/repos/x/y/releases?page=2",
            ),
        )
        assertTrue(
            GitHubAppUpdateController.isRedirectAllowed(
                "https://github.com/dick86114/MyToken/releases/download/v1/a.apk",
                "https://release-assets.githubusercontent.com/github-production-release-asset/1",
            ),
        )
        assertFalse(
            GitHubAppUpdateController.isRedirectAllowed(
                "https://api.github.com/repos/x/y",
                "https://evil.example/collect",
            ),
        )
        assertFalse(
            GitHubAppUpdateController.isRedirectAllowed(
                "https://github.com/dick86114/MyToken/releases/download/v1/a.apk",
                "https://evil.example/steal",
            ),
        )
        assertFalse(
            GitHubAppUpdateController.isRedirectAllowed(
                "https://github.com/dick86114/MyToken/releases/download/v1/a.apk",
                "http://objects.githubusercontent.com/github-production-release-asset/1",
            ),
        )
        assertFalse(
            GitHubAppUpdateController.isRedirectAllowed(
                "https://github.com/x/y",
                "http://github.com/x/y",
            ),
        )
        assertFalse(
            GitHubAppUpdateController.isRedirectAllowed(
                "https://github.com/dick86114/MyToken/releases/download/v1/a.apk",
                "https://other-cdn.example/x",
            ),
        )
        assertFalse(
            GitHubAppUpdateController.isRedirectAllowed(
                "https://github.com:443/dick86114/MyToken/releases/download/v1/a.apk",
                "https://github.com:8443/dick86114/MyToken/releases/download/v1/a.apk",
            ),
        )
    }

    @Test
    fun APK下载超过大小上限时报错并清理临时文件() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var requestedDownloadUrl: String? = null
        val controller = GitHubAppUpdateController(
            context = context,
            currentVersionName = "6.2.3",
            currentVersionCode = 623,
            network = { url, _ ->
                when {
                    url == DistributionUpdateSource.DEFAULT_MANIFEST_URL ->
                        throw UpdateHttpException(404)
                    url.endsWith("/latest.json") ->
                        UpdateResponse(manifestJson(versionName = "9.9.1", versionCode = 991))
                    else -> throw IOException("不应请求其他地址：$url")
                }
            },
            downloadOverride = { url, file ->
                requestedDownloadUrl = url
                file.writeBytes(ByteArray(100) { 'a'.code.toByte() })
            },
            maxApkBytes = 50,
        )
        controller.checkForUpdates()
        val available = withTimeout(5_000) {
            controller.state.first { it is AppUpdateUiState.Available }
        } as AppUpdateUiState.Available
        controller.downloadAndInstall(available.version, available.downloadUrl)
        val state = withTimeout(5_000) {
            controller.state.first { it is AppUpdateUiState.Error }
        } as AppUpdateUiState.Error

        assertTrue("应提示更新包过大：${state.message}", state.message.contains("大小上限"))
        assertEquals(
            "https://github.com/dick86114/MyToken/releases/download/v9.9.1/MyToken-9.9.1-android.apk",
            requestedDownloadUrl,
        )
        val directory = context.getExternalFilesDir("updates") ?: File(context.filesDir, "updates")
        assertFalse(File(directory, "MyToken-9.9.1.apk.part").exists())
        assertFalse(File(directory, "MyToken-9.9.1.apk").exists())
    }

    @Test
    fun 国内源清单可用时返回可用更新且不请求GitHub() = runBlocking {
        val requested = mutableListOf<String>()
        val sha = "a".repeat(64)
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.5.7",
            currentVersionCode = 6507,
            network = { url, _ ->
                requested += url
                UpdateResponse(distributionManifestJson(version = "6.6.0", versionCode = 6600, sha256 = sha))
            },
        )

        controller.checkForUpdates()
        val state = awaitUpdateState(controller)

        assertTrue("state=$state", state is AppUpdateUiState.Available)
        val available = state as AppUpdateUiState.Available
        assertEquals("6.6.0", available.version)
        assertEquals("国内源更新说明", available.releaseNotes)
        assertEquals(distributionApkUrl, available.downloadUrl)
        assertEquals(listOf(DistributionUpdateSource.DEFAULT_MANIFEST_URL), requested)
        assertTrue("国内源成功时不应请求 GitHub：$requested", requested.none { it.contains("github") })
    }

    @Test
    fun 国内源versionCode不高于本地时判定为最新() = runBlocking {
        val requested = mutableListOf<String>()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.5.7",
            currentVersionCode = 6600,
            network = { url, _ ->
                requested += url
                UpdateResponse(distributionManifestJson(version = "6.6.0", versionCode = 6600))
            },
        )

        controller.checkForUpdates()
        val state = awaitUpdateState(controller)

        assertTrue("state=$state", state is AppUpdateUiState.UpToDate)
        assertEquals(listOf(DistributionUpdateSource.DEFAULT_MANIFEST_URL), requested)
    }

    @Test
    fun 国内源失败时回退GitHub清单且保持检测顺序() = runBlocking {
        val requested = mutableListOf<String>()
        val sha = "b".repeat(64)
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.5.7",
            currentVersionCode = 6507,
            network = { url, _ ->
                requested += url
                when {
                    url == DistributionUpdateSource.DEFAULT_MANIFEST_URL -> throw UpdateHttpException(503)
                    url.endsWith("/latest.json") -> UpdateResponse(
                        manifestJson(versionName = "6.6.0", versionCode = 6600, sha256 = sha)
                    )
                    else -> throw IOException("不应请求其他地址：$url")
                }
            },
        )

        controller.checkForUpdates()
        val state = awaitUpdateState(controller)

        assertTrue("state=$state", state is AppUpdateUiState.Available)
        assertEquals("6.6.0", (state as AppUpdateUiState.Available).version)
        assertEquals(
            listOf(
                DistributionUpdateSource.DEFAULT_MANIFEST_URL,
                "https://github.com/dick86114/MyToken/releases/latest/download/latest.json",
            ),
            requested,
        )
    }

    @Test
    fun 国内源清单字段非法或超限时回退GitHubAPI并保留顺序() = runBlocking {
        val apiBody = """
        [
          {"tag_name":"v6.6.0","assets":[
            {"name":"MyToken-6.6.0-android.apk","browser_download_url":"https://example.com/api.apk"}
          ]}
        ]
        """.trimIndent()
        val invalidBodies = listOf(
            "{broken json",
            distributionManifestJson(platform = "mac"),
            distributionManifestJson(channel = "beta"),
            distributionManifestJson(schemaVersion = 2),
            distributionManifestJson(apkUrl = "https://evil.example.com/MyToken.apk"),
            distributionManifestJson(sha256 = "not-a-sha256"),
            distributionManifestJson().replace("\"versionCode\": 6600,", ""),
            "x".repeat(GitHubAppUpdateController.MAX_METADATA_RESPONSE_BYTES + 1),
        )
        for (body in invalidBodies) {
            val requested = mutableListOf<String>()
            val controller = GitHubAppUpdateController(
                context = ApplicationProvider.getApplicationContext<Context>(),
                currentVersionName = "6.5.7",
                currentVersionCode = 6507,
                network = { url, _ ->
                    requested += url
                    when {
                        url == DistributionUpdateSource.DEFAULT_MANIFEST_URL -> UpdateResponse(body)
                        url.endsWith("/latest.json") -> throw UpdateHttpException(404)
                        url.startsWith("https://api.github.com") -> UpdateResponse(apiBody)
                        else -> throw IOException("不应请求 Atom：$url")
                    }
                },
            )

            controller.checkForUpdates()
            val state = awaitUpdateState(controller)

            assertTrue("body=${body.take(40)} state=$state", state is AppUpdateUiState.Available)
            assertEquals(
                "https://example.com/api.apk",
                (state as AppUpdateUiState.Available).downloadUrl,
            )
            assertEquals(
                DistributionUpdateSource.DEFAULT_MANIFEST_URL,
                requested.first(),
            )
            assertTrue(requested.any { it.endsWith("/latest.json") })
            assertTrue(requested.any { it.startsWith("https://api.github.com") })
        }
    }

    @Test
    fun 国内源与GitHub全部失败时合并保留两侧失败原因() = runBlocking {
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.5.7",
            currentVersionCode = 6507,
            network = { url, _ ->
                when {
                    url == DistributionUpdateSource.DEFAULT_MANIFEST_URL ->
                        throw IOException("国内源错误A")
                    url.endsWith("/latest.json") -> throw IOException("清单错误B")
                    url.startsWith("https://api.github.com") -> throw IOException("API错误C")
                    else -> throw IOException("Atom错误D")
                }
            },
        )

        controller.checkForUpdates()
        val state = awaitUpdateState(controller)

        assertTrue("state=$state", state is AppUpdateUiState.Error)
        val message = (state as AppUpdateUiState.Error).message
        assertTrue("message=$message", message.contains("国内更新源：国内源错误A"))
        assertTrue("message=$message", message.contains("GitHub：API错误C"))
    }

    @Test
    fun preview通道不访问国内分发源() = runBlocking {
        val requested = mutableListOf<String>()
        val apiBody = """
        [
          {"tag_name":"v6.6.0","assets":[
            {"name":"MyToken-6.6.0-android.apk","browser_download_url":"https://example.com/api.apk"}
          ]}
        ]
        """.trimIndent()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.5.7",
            currentVersionCode = 6507,
            releaseChannel = "preview",
            network = { url, _ ->
                requested += url
                when {
                    url.startsWith("https://api.github.com") -> UpdateResponse(apiBody)
                    else -> throw UpdateHttpException(404)
                }
            },
        )

        controller.checkForUpdates()
        val state = awaitUpdateState(controller)

        assertTrue("state=$state", state is AppUpdateUiState.Available)
        assertTrue(
            "preview 通道不应请求国内源：$requested",
            requested.none { it.startsWith("https://download.ali.idickies.cc") },
        )
        assertTrue(
            "preview 通道的 GitHub 请求必须走官方域名：$requested",
            requested.all { it.startsWith("https://github.com/") || it.startsWith("https://api.github.com/") },
        )
        assertTrue(
            requested.contains("https://github.com/dick86114/MyToken/releases/latest/download/latest.json"),
        )
    }

    @Test
    fun 国内源下载校验失败时删除临时包且不安装() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = GitHubAppUpdateController(
            context = context,
            currentVersionName = "6.5.7",
            currentVersionCode = 6507,
            network = { url, _ ->
                if (url == DistributionUpdateSource.DEFAULT_MANIFEST_URL) {
                    UpdateResponse(distributionManifestJson(sha256 = "0".repeat(64)))
                } else {
                    throw UpdateHttpException(404)
                }
            },
            downloadOverride = { _, file -> file.writeBytes("tampered-apk".toByteArray()) },
        )

        controller.checkForUpdates()
        val available = withTimeout(5_000) {
            controller.state.first { it is AppUpdateUiState.Available }
        } as AppUpdateUiState.Available
        controller.downloadAndInstall(available.version, available.downloadUrl)
        val state = withTimeout(5_000) {
            controller.state.first {
                it is AppUpdateUiState.NeedsInstallPermission ||
                    it is AppUpdateUiState.ReadyToInstall ||
                    it is AppUpdateUiState.Error
            }
        }

        assertTrue("应拒绝安装：$state", state is AppUpdateUiState.Error)
        assertEquals("安装包校验失败", (state as AppUpdateUiState.Error).message)
        val directory = context.getExternalFilesDir("updates") ?: File(context.filesDir, "updates")
        assertTrue(
            "临时文件应被删除：${directory.listFiles()?.toList()}",
            directory.listFiles().isNullOrEmpty(),
        )
    }

    @Test
    fun 国内源下载校验通过时进入安装流程且保持国内地址() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val apkBytes = "real-domestic-apk".toByteArray()
        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(apkBytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        var requestedDownloadUrl: String? = null
        val controller = GitHubAppUpdateController(
            context = context,
            currentVersionName = "6.5.7",
            currentVersionCode = 6507,
            network = { url, _ ->
                if (url == DistributionUpdateSource.DEFAULT_MANIFEST_URL) {
                    UpdateResponse(distributionManifestJson(sha256 = sha256))
                } else {
                    throw UpdateHttpException(404)
                }
            },
            downloadOverride = { url, file ->
                requestedDownloadUrl = url
                file.writeBytes(apkBytes)
            },
        )

        controller.checkForUpdates()
        val available = withTimeout(5_000) {
            controller.state.first { it is AppUpdateUiState.Available }
        } as AppUpdateUiState.Available
        assertEquals(distributionApkUrl, available.downloadUrl)
        controller.downloadAndInstall(available.version, available.downloadUrl)
        val state = withTimeout(5_000) {
            controller.state.first {
                it is AppUpdateUiState.NeedsInstallPermission ||
                    it is AppUpdateUiState.ReadyToInstall ||
                    it is AppUpdateUiState.Error
            }
        }

        assertTrue(
            "下载完成后应进入安装流程：$state",
            state is AppUpdateUiState.NeedsInstallPermission || state is AppUpdateUiState.ReadyToInstall,
        )
        assertEquals("国内源下载地址不得被改写", distributionApkUrl, requestedDownloadUrl)
        val directory = context.getExternalFilesDir("updates") ?: File(context.filesDir, "updates")
        val target = File(directory, "MyToken-6.6.0.apk")
        assertTrue("安装包应保留：${directory.listFiles()?.toList()}", target.isFile)
        assertTrue(target.readBytes().contentEquals(apkBytes))
    }

    @Test
    fun 国内源APK超过大小上限时拒绝并清理临时文件() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = GitHubAppUpdateController(
            context = context,
            currentVersionName = "6.5.7",
            currentVersionCode = 6507,
            network = { url, _ ->
                if (url == DistributionUpdateSource.DEFAULT_MANIFEST_URL) {
                    UpdateResponse(distributionManifestJson(sha256 = "a".repeat(64)))
                } else {
                    throw UpdateHttpException(404)
                }
            },
            downloadOverride = { _, file -> file.writeBytes(ByteArray(100) { 'a'.code.toByte() }) },
            maxApkBytes = 50,
        )

        controller.checkForUpdates()
        val available = withTimeout(5_000) {
            controller.state.first { it is AppUpdateUiState.Available }
        } as AppUpdateUiState.Available
        controller.downloadAndInstall(available.version, available.downloadUrl)
        val state = withTimeout(5_000) {
            controller.state.first { it is AppUpdateUiState.Error }
        } as AppUpdateUiState.Error

        assertTrue("应提示更新包过大：${state.message}", state.message.contains("大小上限"))
        val directory = context.getExternalFilesDir("updates") ?: File(context.filesDir, "updates")
        assertFalse(File(directory, "MyToken-6.6.0.apk.part").exists())
        assertFalse(File(directory, "MyToken-6.6.0.apk").exists())
    }

    @Test
    fun 国内源下载沿用重定向白名单与拒绝HTTPS降级() {
        assertTrue(
            GitHubAppUpdateController.isRedirectAllowed(
                "https://download.ali.idickies.cc/files/mytoken/android/6.6.0/a.apk",
                "https://download.ali.idickies.cc/files/mytoken/android/6.6.0/a.apk?e=1",
            ),
        )
        assertTrue(
            GitHubAppUpdateController.isRedirectAllowed(
                "https://download.ali.idickies.cc/files/mytoken/android/6.6.0/a.apk",
                "https://objects.githubusercontent.com/github-production-release-asset/1",
            ),
        )
        assertFalse(
            GitHubAppUpdateController.isRedirectAllowed(
                "https://download.ali.idickies.cc/files/mytoken/android/6.6.0/a.apk",
                "http://download.ali.idickies.cc/files/mytoken/android/6.6.0/a.apk",
            ),
        )
        assertFalse(
            GitHubAppUpdateController.isRedirectAllowed(
                "https://download.ali.idickies.cc/files/mytoken/android/6.6.0/a.apk",
                "https://evil.example/files/a.apk",
            ),
        )
    }

    @Test
    fun stable历史优先阿里云history且不请求GitHub() = runBlocking {
        val requested = mutableListOf<String>()
        val headersByUrl = mutableMapOf<String, Map<String, String>>()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.5.9",
            network = { url, headers ->
                requested += url
                headersByUrl[url] = headers
                when (url) {
                    DistributionUpdateSource.DEFAULT_HISTORY_URL -> UpdateResponse(
                        distributionHistoryJson(
                            releases = listOf(
                                historyEntry(
                                    version = "6.5.9",
                                    notes = "阿里云当前版本说明",
                                    releasePageURL = "https://github.com/dick86114/MyToken/releases/tag/v6.5.9",
                                ),
                                historyEntry(
                                    version = "6.5.8",
                                    notes = "阿里云旧版本说明",
                                    releasePageURL = null,
                                ),
                            )
                        )
                    )
                    else -> throw IOException("不应请求其他地址：$url")
                }
            },
        )

        controller.loadReleaseHistory()
        val state = awaitHistoryLoaded(controller)

        assertEquals(listOf("6.5.9", "6.5.8"), state.releases.map { it.version })
        assertEquals("阿里云当前版本说明", state.releases.first().releaseNotes)
        assertEquals(
            "https://github.com/dick86114/MyToken/releases/tag/v6.5.9",
            state.releases.first().releaseUrl,
        )
        assertEquals("2026-12-23T17:33:22Z", state.releases.first().publishedAt)
        assertEquals(
            "https://github.com/dick86114/MyToken/releases/tag/v6.5.8",
            state.releases.last().releaseUrl,
        )
        assertEquals(
            "application/json",
            headersByUrl[DistributionUpdateSource.DEFAULT_HISTORY_URL]?.get("Accept"),
        )
        assertEquals(listOf(DistributionUpdateSource.DEFAULT_HISTORY_URL), requested)
        assertTrue("阿里云历史成功时不应请求 GitHub：$requested", requested.none { it.contains("github") })
    }

    @Test
    fun 阿里云history返回404时记录告警并回退GitHubAPI链路() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val logStore = AppLogStore(File(context.cacheDir, "update-history-log-${System.nanoTime()}"))
        AppLog.install(logStore)
        val requested = mutableListOf<String>()
        val apiBody = """
        [
          {"tag_name":"android-v6.5.9","html_url":"https://github.com/dick86114/MyToken/releases/tag/android-v6.5.9","body":"GitHub说明","published_at":"2026-12-23T17:33:22Z"}
        ]
        """.trimIndent()
        val controller = GitHubAppUpdateController(
            context = context,
            currentVersionName = "6.5.9",
            network = { url, _ ->
                requested += url
                when {
                    url == DistributionUpdateSource.DEFAULT_HISTORY_URL -> throw UpdateHttpException(404)
                    url.startsWith("https://api.github.com") -> UpdateResponse(apiBody)
                    else -> throw IOException("不应请求其他地址：$url")
                }
            },
        )

        controller.loadReleaseHistory()
        val state = awaitHistoryLoaded(controller)

        assertEquals(listOf("6.5.9"), state.releases.map { it.version })
        assertEquals("GitHub说明", state.releases.first().releaseNotes)
        assertEquals(
            listOf(
                DistributionUpdateSource.DEFAULT_HISTORY_URL,
                "https://api.github.com/repos/dick86114/MyToken/releases?per_page=100&page=1",
            ),
            requested,
        )
        val logText = logStore.recentText()
        assertTrue(
            "应记录阿里云历史回退告警：$logText",
            logText.contains("[warning] update_distribution_history_fallback"),
        )
    }

    @Test
    fun 阿里云history非法JSON或非法envelope时回退GitHub历史链路() = runBlocking {
        val invalidBodies = listOf(
            "{broken json",
            distributionHistoryJson().replace("\"schemaVersion\": 1,", "\"schemaVersion\": 2,"),
            distributionHistoryJson().replace("\"platform\": \"android\"", "\"platform\": \"mac\""),
            """{"schemaVersion":1,"product":"mytoken","platform":"android","channel":"stable","releases":[]}""",
            "x".repeat(GitHubAppUpdateController.MAX_METADATA_RESPONSE_BYTES + 1),
        )
        for (body in invalidBodies) {
            val requested = mutableListOf<String>()
            val apiBody = """
            [
              {"tag_name":"android-v6.5.9","html_url":"https://github.com/dick86114/MyToken/releases/tag/android-v6.5.9","body":"GitHub说明"}
            ]
            """.trimIndent()
            val controller = GitHubAppUpdateController(
                context = ApplicationProvider.getApplicationContext<Context>(),
                currentVersionName = "6.5.9",
                network = { url, _ ->
                    requested += url
                    when {
                        url == DistributionUpdateSource.DEFAULT_HISTORY_URL -> UpdateResponse(body)
                        url.startsWith("https://api.github.com") -> UpdateResponse(apiBody)
                        else -> throw IOException("不应请求其他地址：$url")
                    }
                },
            )

            controller.loadReleaseHistory()
            val state = awaitHistoryLoaded(controller)

            val label = "body=${body.take(40)}"
            assertEquals(label, listOf("6.5.9"), state.releases.map { it.version })
            assertEquals(label, "GitHub说明", state.releases.first().releaseNotes)
            assertEquals(
                label,
                listOf(
                    DistributionUpdateSource.DEFAULT_HISTORY_URL,
                    "https://api.github.com/repos/dick86114/MyToken/releases?per_page=100&page=1",
                ),
                requested.take(2),
            )
        }
    }

    @Test
    fun preview通道历史不请求阿里云history() = runBlocking {
        val requested = mutableListOf<String>()
        val apiBody = """
        [
          {"tag_name":"android-v6.5.9","html_url":"https://github.com/dick86114/MyToken/releases/tag/android-v6.5.9","body":"preview通道说明"}
        ]
        """.trimIndent()
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.5.9",
            releaseChannel = "preview",
            network = { url, _ ->
                requested += url
                when {
                    url.startsWith("https://api.github.com") -> UpdateResponse(apiBody)
                    else -> throw IOException("preview 通道不应请求：$url")
                }
            },
        )

        controller.loadReleaseHistory()
        val state = awaitHistoryLoaded(controller)

        assertEquals(listOf("6.5.9"), state.releases.map { it.version })
        assertTrue(
            "preview 通道不应请求阿里云历史：$requested",
            requested.none { it.startsWith("https://download.ali.idickies.cc") },
        )
        assertEquals(
            listOf("https://api.github.com/repos/dick86114/MyToken/releases?per_page=100&page=1"),
            requested,
        )
    }

    @Test
    fun 阿里云history的releasePageUrl为空或非法时回落GitHub链接() = runBlocking {
        val history = distributionHistoryJson(
            releases = listOf(
                historyEntry("6.5.9", "缺失链接", null),
                historyEntry("6.5.8", "空链接", ""),
                historyEntry("6.5.7", "http 链接", "http://github.com/dick86114/MyToken/releases/tag/v6.5.7"),
                historyEntry("6.5.6", "相对链接", "/dick86114/MyToken/releases/tag/v6.5.6"),
                historyEntry("6.5.5", "合法链接", "https://github.com/dick86114/MyToken/releases/tag/v6.5.5"),
            )
        )
        val controller = GitHubAppUpdateController(
            context = ApplicationProvider.getApplicationContext<Context>(),
            currentVersionName = "6.5.9",
            network = { url, _ ->
                if (url == DistributionUpdateSource.DEFAULT_HISTORY_URL) {
                    UpdateResponse(history)
                } else {
                    throw IOException("不应请求：$url")
                }
            },
        )

        controller.loadReleaseHistory()
        val state = awaitHistoryLoaded(controller)

        assertEquals(
            listOf("6.5.9", "6.5.8", "6.5.7", "6.5.6", "6.5.5"),
            state.releases.map { it.version },
        )
        for (version in listOf("6.5.9", "6.5.8", "6.5.7", "6.5.6")) {
            assertEquals(
                "https://github.com/dick86114/MyToken/releases/tag/v$version",
                state.releases.first { it.version == version }.releaseUrl,
            )
        }
        assertEquals(
            "https://github.com/dick86114/MyToken/releases/tag/v6.5.5",
            state.releases.first { it.version == "6.5.5" }.releaseUrl,
        )
    }

    @Test
    fun 阿里云history写入v2缓存并清理旧GitHub缓存key() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "controller-history-cache-${System.nanoTime()}.preferences_pb")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        val legacyKey = stringPreferencesKey("releaseNotesCache")
        val v2Key = stringPreferencesKey("releaseNotesCacheV2")
        val legacyJson =
            """[{"version":"6.5.9","releaseNotes":"旧 GitHub 缓存","releaseUrl":"https://github.com/old","publishedAt":""}]"""
        try {
            dataStore.edit { it[legacyKey] = legacyJson }
            val store = AppPreferencesReleaseNotesCacheStore(
                AppPreferencesRepository(context, dataStore)
            )
            assertNull("旧 v1 缓存不应被读出", store.cachedReleases.first())

            val controller = GitHubAppUpdateController(
                context = context,
                currentVersionName = "6.5.9",
                cacheStore = store,
                network = { url, _ ->
                    if (url == DistributionUpdateSource.DEFAULT_HISTORY_URL) {
                        UpdateResponse(distributionHistoryJson())
                    } else {
                        throw IOException("不应请求其他地址：$url")
                    }
                },
            )
            controller.loadCachedReleaseHistory()
            controller.loadReleaseHistory()
            val state = awaitHistoryLoaded(controller)

            assertEquals("阿里云更新说明", state.releases.first().releaseNotes)
            val prefs = dataStore.data.first()
            assertTrue(prefs.contains(v2Key))
            assertNull(prefs[legacyKey])
            assertEquals("阿里云更新说明", store.cachedReleases.first()?.first()?.releaseNotes)
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    private suspend fun awaitHistoryLoaded(
        controller: GitHubAppUpdateController,
    ): AppReleaseHistoryUiState.Loaded = withTimeout(5_000) {
        controller.releaseHistoryState.first { it is AppReleaseHistoryUiState.Loaded }
    } as AppReleaseHistoryUiState.Loaded

    private fun distributionHistoryJson(
        releases: List<String> = listOf(historyEntry()),
    ): String = """
        {
          "schemaVersion": 1,
          "product": "mytoken",
          "platform": "android",
          "channel": "stable",
          "generatedAt": "2026-12-24T02:00:00Z",
          "releases": [
            ${releases.joinToString(",\n    ")}
          ]
        }
    """.trimIndent()

    private fun historyEntry(
        version: String = "6.5.9",
        notes: String = "阿里云更新说明",
        releasePageURL: String? = "https://github.com/dick86114/MyToken/releases/tag/v$version",
        publishedAt: String = "2026-12-23T17:33:22Z",
    ): String {
        val urlField = if (releasePageURL == null) "null" else "\"$releasePageURL\""
        return """
        {
          "version": "$version",
          "publishedAt": "$publishedAt",
          "notes": "$notes",
          "releasePageURL": $urlField
        }
        """.trimIndent()
    }

    private suspend fun awaitUpdateState(
        controller: GitHubAppUpdateController,
    ): AppUpdateUiState = withTimeout(5_000) {
        controller.state.first {
            it is AppUpdateUiState.Available ||
                it is AppUpdateUiState.Error ||
                it is AppUpdateUiState.UpToDate
        }
    }

    private val distributionApkUrl =
        "https://download.ali.idickies.cc/files/mytoken/android/6.6.0/MyToken-6.6.0-android.apk"

    private fun distributionManifestJson(
        schemaVersion: Int = 1,
        platform: String = "android",
        channel: String = "stable",
        version: String = "6.6.0",
        versionCode: Long = 6600,
        sha256: String = "a".repeat(64),
        notes: String = "国内源更新说明",
        apkUrl: String = distributionApkUrl,
    ): String = """
        {
          "schemaVersion": $schemaVersion,
          "product": "mytoken",
          "platform": "$platform",
          "channel": "$channel",
          "version": "$version",
          "versionCode": $versionCode,
          "publishedAt": "2026-12-23T12:00:00Z",
          "notes": "$notes",
          "mandatory": false,
          "minSupportedVersion": null,
          "releasePageURL": "https://github.com/dick86114/MyToken/releases/tag/v$version",
          "assets": [
            {
              "arch": "universal",
              "filename": "MyToken-$version-android.apk",
              "url": "$apkUrl",
              "sha256": "$sha256",
              "size": 12345
            }
          ]
        }
    """.trimIndent()

    private fun manifestJson(
        versionName: String = "6.3.0",
        versionCode: Long = 630,
        sha256: String = "a".repeat(64),
        notes: String = "清单更新说明",
        apkUrl: String =
            "https://github.com/dick86114/MyToken/releases/download/v$versionName/MyToken-$versionName-android.apk",
    ): String = """
        {
          "versionName": "$versionName",
          "versionCode": $versionCode,
          "apkUrl": "$apkUrl",
          "sha256": "$sha256",
          "releaseNotes": "$notes",
          "publishedAt": "2026-11-01T00:00:00Z",
          "mandatory": false
        }
    """.trimIndent()
}
