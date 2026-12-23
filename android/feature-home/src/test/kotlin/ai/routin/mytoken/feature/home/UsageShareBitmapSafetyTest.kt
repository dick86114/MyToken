package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.domain.usage.RefreshStatus
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UsageShareBitmapSafetyTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val now = Instant.parse("2026-10-26T10:00:00Z")

    @Test
    fun qrCodeFallsBackToDefaultSiteFor3000And4000CharacterUrls() {
        val defaultQr = requireNotNull(UsageShareBitmapFactory.qrCode(128))
        for (length in listOf(3000, 4000)) {
            val overlong = "https://x.test/" + "a".repeat(length)
            val qr = UsageShareBitmapFactory.qrCode(128, overlong)
            assertNotNull("超长 URL 应回退默认站点二维码而不是抛异常（len=$length）", qr)
            assertTrue("回退内容应与默认站点一致", qr!!.sameAs(defaultQr))
            qr.recycle()
        }
        defaultQr.recycle()
    }

    @Test
    fun brandingIgnoresOversizedWebsiteUrlAndShareRenderStillSucceeds() {
        val overlong = "https://x.test/" + "a".repeat(3000)
        assertNull(ProviderShareBranding.make(ProviderId.Routin, overlong))

        val credential = Credential(
            id = UUID.randomUUID(),
            providerId = ProviderId.Routin,
            credentialKind = CredentialKind.ApiKey,
            name = "超长网址",
            metadata = mapOf(CredentialMetadataKey.WebsiteURL to overlong),
        )
        val cardUi = CredentialCardUi(
            credential = credential,
            status = RefreshStatus.Ready,
            snapshot = UsageSnapshot(
                credentialId = credential.id,
                fetchedAt = now,
                metrics = emptyList(),
                planName = "Agent",
            ),
            isStale = false,
            error = null,
            freshness = Freshness(FreshnessLevel.JUST_NOW, "刚刚更新"),
        )
        val content = requireNotNull(UsageShareContentBuilder.build(cardUi, now))
        val rendered = UsageShareContentBuilder.render(content, UsageShareContentBuilder.makeDraft(content))
        val bitmap = renderUsageShareBitmap(rendered, context)
        assertTrue(bitmap.width > 0)
        bitmap.recycle()
    }

    @Test
    fun pruneShareCacheFilesKeepsNewestFilesAndPreservesCurrent() {
        val directory = Files.createTempDirectory("mytoken-share-cache").toFile()
        try {
            val files = (0 until 12).map { index ->
                File(directory, "share-$index.png").apply {
                    writeText("x")
                    setLastModified(1_000_000L + index * 1_000L)
                }
            }
            val current = File(directory, "share-current.png").apply {
                writeText("x")
                setLastModified(100L) // 故意比旧文件更“旧”，也必须保留
            }
            File(directory, "keep.txt").writeText("not-an-image")

            pruneShareCacheFiles(directory, keep = 8, preserve = current)

            assertTrue("当前分享文件必须保留", current.exists())
            val remainingPng = directory.listFiles { file -> file.name.endsWith(".png") }!!
            assertEquals(9, remainingPng.size)
            // 保留最新 8 个旧文件中最新的那些。
            assertTrue(files.drop(4).all { it.exists() })
            assertTrue(files.take(4).none { it.exists() })
            assertTrue(File(directory, "keep.txt").exists())
        } finally {
            directory.deleteRecursively()
        }
    }
}
