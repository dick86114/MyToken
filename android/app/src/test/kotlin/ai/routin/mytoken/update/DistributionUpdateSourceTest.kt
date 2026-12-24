package ai.routin.mytoken.update

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DistributionUpdateSourceTest {

    private val manifestUrl =
        "https://download.ali.idickies.cc/files/mytoken/android/6.6.0/MyToken-6.6.0-android.apk"
    private val sha = "a".repeat(64)

    @Test
    fun `解析 schemaVersion 1 清单并映射字段`() {
        val release = DistributionUpdateSource.parseManifest(
            distributionManifestJson(version = "6.6.0", versionCode = 6600, notes = "国内源修订")
        )

        assertEquals("6.6.0", release.version)
        assertEquals(6600L, release.versionCode)
        assertEquals("国内源修订", release.notes)
        assertEquals(manifestUrl, release.downloadUrl)
        assertEquals(sha, release.sha256)
    }

    @Test
    fun `优先选择 universal 资产否则取首个资产`() {
        val body = """
            {
              "schemaVersion": 1,
              "product": "mytoken",
              "platform": "android",
              "channel": "stable",
              "version": "6.6.0",
              "versionCode": 6600,
              "notes": "多资产",
              "assets": [
                {"arch": "arm64", "filename": "a.apk", "url": "https://download.ali.idickies.cc/files/mytoken/android/6.6.0/arm64.apk", "sha256": "$sha"},
                {"arch": "universal", "filename": "MyToken-6.6.0-android.apk", "url": "$manifestUrl", "sha256": "$sha"}
              ]
            }
        """.trimIndent()

        val release = DistributionUpdateSource.parseManifest(body)
        assertEquals(manifestUrl, release.downloadUrl)

        val noUniversal = """
            {
              "schemaVersion": 1,
              "product": "mytoken",
              "platform": "android",
              "channel": "stable",
              "version": "6.6.0",
              "versionCode": 6600,
              "assets": [
                {"arch": "arm64", "url": "$manifestUrl", "sha256": "$sha"}
              ]
            }
        """.trimIndent()
        assertEquals(manifestUrl, DistributionUpdateSource.parseManifest(noUniversal).downloadUrl)
    }

    @Test
    fun `兼容顶层 apkUrl 与 sha256 形式`() {
        val body = """
            {
              "schemaVersion": 1,
              "product": "mytoken",
              "platform": "android",
              "channel": "stable",
              "version": "6.6.0",
              "versionCode": 6600,
              "apkUrl": "$manifestUrl",
              "sha256": "$sha"
            }
        """.trimIndent()

        val release = DistributionUpdateSource.parseManifest(body)
        assertEquals(manifestUrl, release.downloadUrl)
        assertEquals(sha, release.sha256)
        assertEquals("", release.notes)
    }

    @Test
    fun `大写 sha256 会规范化为小写`() {
        val release = DistributionUpdateSource.parseManifest(
            distributionManifestJson(sha256 = "A".repeat(64))
        )
        assertEquals("a".repeat(64), release.sha256)
    }

    @Test
    fun `schemaVersion product platform channel 与语义版本非法时拒绝`() {
        val invalidBodies = listOf(
            "schemaVersion=2" to distributionManifestJson(schemaVersion = 2),
            "缺少 schemaVersion" to distributionManifestJson().replace("\"schemaVersion\": 1,", ""),
            "product 错误" to distributionManifestJson(product = "other"),
            "platform 错误" to distributionManifestJson(platform = "mac"),
            "channel 错误" to distributionManifestJson(channel = "preview"),
            "version 两段" to distributionManifestJson(version = "6.6"),
            "version 带 v" to distributionManifestJson(version = "v6.6.0"),
            "version 非数字" to distributionManifestJson(version = "abc"),
            "JSON 损坏" to "{broken json",
        )
        for ((name, body) in invalidBodies) {
            val error = assertThrows(name, IOException::class.java) {
                DistributionUpdateSource.parseManifest(body)
            }
            assertTrue("$name 应给出原因：${error.message}", !error.message.isNullOrBlank())
        }
    }

    @Test
    fun `versionCode 必填且必须为正整数`() {
        val invalidBodies = listOf(
            distributionManifestJson().replace("\"versionCode\": 6600,", ""),
            distributionManifestJson(versionCode = 0),
            distributionManifestJson(versionCode = -1),
            distributionManifestJson().replace("\"versionCode\": 6600", "\"versionCode\": \"6600\""),
            distributionManifestJson().replace("\"versionCode\": 6600", "\"versionCode\": 66.5"),
        )
        for (body in invalidBodies) {
            assertThrows(IOException::class.java) {
                DistributionUpdateSource.parseManifest(body)
            }
        }
    }

    @Test
    fun `安装包地址必须为 HTTPS 且主机命中分发域名`() {
        val invalidUrls = listOf(
            "http://download.ali.idickies.cc/files/mytoken/android/6.6.0/MyToken.apk",
            "https://evil.example/files/mytoken/android/6.6.0/MyToken.apk",
            "https://download.ali.idickies.cc.evil.example/files/MyToken.apk",
            "https://download.ali.idickies.cc:8443/files/MyToken.apk",
            "https://user@download.ali.idickies.cc/files/MyToken.apk",
            "not-a-url",
        )
        for (url in invalidUrls) {
            val error = assertThrows(url, IOException::class.java) {
                DistributionUpdateSource.parseManifest(
                    distributionManifestJson(apkUrl = url)
                )
            }
            assertTrue(error.message!!.contains("地址"))
        }
    }

    @Test
    fun `sha256 必填且必须为 64 位十六进制`() {
        val missing = """
            {
              "schemaVersion": 1,
              "product": "mytoken",
              "platform": "android",
              "channel": "stable",
              "version": "6.6.0",
              "versionCode": 6600,
              "assets": [{"arch": "universal", "url": "$manifestUrl"}]
            }
        """.trimIndent()
        val invalidBodies = listOf(
            missing,
            distributionManifestJson(sha256 = ""),
            distributionManifestJson(sha256 = "abc"),
            distributionManifestJson(sha256 = "a".repeat(63)),
            distributionManifestJson(sha256 = "g".repeat(64)),
        )
        for (body in invalidBodies) {
            val error = assertThrows(IOException::class.java) {
                DistributionUpdateSource.parseManifest(body)
            }
            assertTrue(error.message!!.contains("校验值"))
        }
    }

    @Test
    fun `缺少资产或资产为空时拒绝`() {
        val bodies = listOf(
            """
            {
              "schemaVersion": 1,
              "product": "mytoken",
              "platform": "android",
              "channel": "stable",
              "version": "6.6.0",
              "versionCode": 6600,
              "assets": []
            }
            """.trimIndent(),
            """
            {
              "schemaVersion": 1,
              "product": "mytoken",
              "platform": "android",
              "channel": "stable",
              "version": "6.6.0",
              "versionCode": 6600
            }
            """.trimIndent(),
        )
        for (body in bodies) {
            val error = assertThrows(IOException::class.java) {
                DistributionUpdateSource.parseManifest(body)
            }
            assertTrue(error.message!!.contains("缺少安装包"))
        }
    }

    @Test
    fun `默认清单地址指向阿里云分发平台`() {
        assertEquals(
            "https://download.ali.idickies.cc/manifests/mytoken/android/stable/latest.json",
            DistributionUpdateSource.DEFAULT_MANIFEST_URL,
        )
        assertEquals(
            "https://download.ali.idickies.cc/manifests/mytoken/android/stable/history.json",
            DistributionUpdateSource.DEFAULT_HISTORY_URL,
        )
        assertEquals("download.ali.idickies.cc", DistributionUpdateSource.DEFAULT_HOST)
    }

    @Test
    fun `history 解析成功并按语义版本降序保留字段`() {
        val body = historyJson(
            releases = listOf(
                historyRelease(version = "6.5.8", notes = "旧版说明", publishedAt = "2026-12-20T10:00:00Z"),
                historyRelease(version = "6.5.10", notes = "新版说明", publishedAt = "2026-12-23T10:00:00Z"),
                historyRelease(version = "6.5.9", notes = "中间版本"),
            )
        )

        val items = DistributionUpdateSource.parseHistory(body)

        assertEquals(listOf("6.5.10", "6.5.9", "6.5.8"), items.map { it.version })
        val newest = items.first()
        assertEquals("新版说明", newest.notes)
        assertEquals("https://github.com/dick86114/MyToken/releases/tag/v6.5.10", newest.releasePageUrl)
        assertEquals("2026-12-23T10:00:00Z", newest.publishedAt)
        assertEquals("旧版说明", items.last().notes)
    }

    @Test
    fun `history 条目缺失或非法字段时宽容处理并跳过非法条目`() {
        val body = """
            {
              "schemaVersion": 1,
              "product": "mytoken",
              "platform": "android",
              "channel": "stable",
              "generatedAt": "2026-12-24T02:00:00Z",
              "unknownField": {"nested": true},
              "releases": [
                {"version": "6.5.9"},
                {"version": "6.5.8", "notes": null, "publishedAt": null, "releasePageURL": null, "versionCode": 6508, "mandatory": false, "minSupportedVersion": null},
                {"version": "6.5.7", "notes": "说明", "releasePageURL": ""},
                {"version": "6.5.6", "notes": "说明", "releasePageURL": "http://github.com/dick86114/MyToken/releases/tag/v6.5.6"},
                {"version": "6.5.5", "notes": "说明", "releasePageURL": "/relative/path"},
                {"version": "6.5.4", "notes": "说明", "releasePageURL": "not-a-url"},
                {"version": "6.5.3", "notes": "说明", "releasePageURL": "https://example.com/releases/v6.5.3"},
                {"version": "6.5.2", "notes": 123},
                {"version": "6.5", "notes": "两段版本"},
                {"version": "v6.5.1", "notes": "带 v"},
                {"notes": "缺少版本"},
                "not-an-object"
              ]
            }
        """.trimIndent()

        val items = DistributionUpdateSource.parseHistory(body)

        assertEquals(
            listOf("6.5.9", "6.5.8", "6.5.7", "6.5.6", "6.5.5", "6.5.4", "6.5.3"),
            items.map { it.version },
        )
        val missing = items.first { it.version == "6.5.9" }
        assertEquals("", missing.notes)
        assertNull(missing.releasePageUrl)
        assertNull(missing.publishedAt)
        val nullFields = items.first { it.version == "6.5.8" }
        assertEquals("", nullFields.notes)
        assertNull(nullFields.releasePageUrl)
        assertNull(nullFields.publishedAt)
        for (version in listOf("6.5.7", "6.5.6", "6.5.5", "6.5.4")) {
            assertNull(
                "$version 的非法 releasePageURL 应回落为 null",
                items.first { it.version == version }.releasePageUrl,
            )
        }
        assertEquals(
            "https://example.com/releases/v6.5.3",
            items.first { it.version == "6.5.3" }.releasePageUrl,
        )
        assertFalse(items.any { it.version in setOf("6.5.2", "6.5", "v6.5.1") })
    }

    @Test
    fun `history envelope 非法时拒绝并抛错`() {
        val invalidBodies = listOf(
            "schemaVersion=2" to historyJson(schemaVersion = 2),
            "缺少 schemaVersion" to historyJson().replace("\"schemaVersion\": 1,", ""),
            "product 错误" to historyJson(product = "other"),
            "platform 错误" to historyJson(platform = "mac"),
            "channel 错误" to historyJson(channel = "preview"),
            "releases 非数组" to """
                {"schemaVersion":1,"product":"mytoken","platform":"android","channel":"stable","releases":"oops"}
            """.trimIndent(),
            "缺少 releases" to """
                {"schemaVersion":1,"product":"mytoken","platform":"android","channel":"stable"}
            """.trimIndent(),
            "JSON 损坏" to "{broken json",
        )
        for ((name, body) in invalidBodies) {
            val error = assertThrows(name, IOException::class.java) {
                DistributionUpdateSource.parseHistory(body)
            }
            assertTrue("$name 应给出原因：${error.message}", !error.message.isNullOrBlank())
        }
    }

    @Test
    fun `history 空 releases 或无有效条目时拒绝`() {
        val bodies = listOf(
            """
                {"schemaVersion":1,"product":"mytoken","platform":"android","channel":"stable","releases":[]}
            """.trimIndent(),
            """
                {"schemaVersion":1,"product":"mytoken","platform":"android","channel":"stable","releases":[{"version":"bad"},{"notes":"缺少版本"}]}
            """.trimIndent(),
        )
        for (body in bodies) {
            val error = assertThrows(IOException::class.java) {
                DistributionUpdateSource.parseHistory(body)
            }
            assertTrue(!error.message.isNullOrBlank())
        }
    }

    @Test
    fun `history 去重并按版本降序限制最多 100 条`() {
        val releases = buildList {
            add(historyRelease(version = "6.5.9", notes = "首次"))
            add(historyRelease(version = "6.5.9", notes = "重复"))
            for (index in 1..105) {
                add(historyRelease(version = "5.0.$index", notes = "说明$index"))
            }
        }

        val items = DistributionUpdateSource.parseHistory(historyJson(releases = releases))

        assertEquals(100, items.size)
        assertEquals("6.5.9", items.first().version)
        assertEquals("首次", items.first().notes)
        assertEquals("5.0.105", items[1].version)
        assertEquals("5.0.7", items.last().version)
        assertEquals(100, items.map { it.version }.distinct().size)
    }

    private fun historyJson(
        schemaVersion: Int = 1,
        product: String = "mytoken",
        platform: String = "android",
        channel: String = "stable",
        releases: List<String> = listOf(historyRelease()),
    ): String = """
        {
          "schemaVersion": $schemaVersion,
          "product": "$product",
          "platform": "$platform",
          "channel": "$channel",
          "generatedAt": "2026-12-24T02:00:00Z",
          "releases": [
            ${releases.joinToString(",\n    ")}
          ]
        }
    """.trimIndent()

    private fun historyRelease(
        version: String = "6.5.9",
        notes: String = "更新说明",
        publishedAt: String = "2026-12-23T17:33:22Z",
        releasePageURL: String = "https://github.com/dick86114/MyToken/releases/tag/v$version",
    ): String = """
        {
          "version": "$version",
          "versionCode": 0,
          "publishedAt": "$publishedAt",
          "notes": "$notes",
          "mandatory": false,
          "minSupportedVersion": null,
          "releasePageURL": "$releasePageURL"
        }
    """.trimIndent()

    private fun distributionManifestJson(
        schemaVersion: Int = 1,
        product: String = "mytoken",
        platform: String = "android",
        channel: String = "stable",
        version: String = "6.6.0",
        versionCode: Long = 6600,
        notes: String = "国内源更新说明",
        sha256: String = sha,
        apkUrl: String = manifestUrl,
        arch: String = "universal",
    ): String = """
        {
          "schemaVersion": $schemaVersion,
          "product": "$product",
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
              "arch": "$arch",
              "filename": "MyToken-$version-android.apk",
              "url": "$apkUrl",
              "sha256": "$sha256",
              "size": 12345
            }
          ]
        }
    """.trimIndent()
}
