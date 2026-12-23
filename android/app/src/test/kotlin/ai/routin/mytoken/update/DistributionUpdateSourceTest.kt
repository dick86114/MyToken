package ai.routin.mytoken.update

import java.io.IOException
import org.junit.Assert.assertEquals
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
        assertEquals("download.ali.idickies.cc", DistributionUpdateSource.DEFAULT_HOST)
    }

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
