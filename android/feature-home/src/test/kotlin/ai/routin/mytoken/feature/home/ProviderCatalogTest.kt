package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.ProviderId
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderCatalogTest {
    @Test
    fun providerLogosMapToDistinctDrawables() {
        val expected = mapOf(
            ProviderId.Routin to R.drawable.share_provider_routin_logo,
            ProviderId.DeepSeek to R.drawable.share_provider_deepseek_logo,
            ProviderId.Glm to R.drawable.share_provider_glm_logo,
            ProviderId.Volcengine to R.drawable.share_provider_volcengine_logo,
            ProviderId.NewAPI to R.drawable.share_provider_newapi_logo,
            ProviderId.CommandCode to R.drawable.share_provider_commandcode_logo,
            ProviderId.Xiaomi to R.drawable.share_provider_xiaomi_logo,
            ProviderId.OpenCode to R.drawable.share_provider_opencode_logo,
            ProviderId.StepFun to R.drawable.share_provider_stepfun_logo,
            ProviderId.MiniMax to R.drawable.share_provider_minimax_logo,
            ProviderId.OpenDesign to R.drawable.share_provider_opendesign_logo,
            ProviderId.Grsai to R.drawable.share_provider_grsai_logo,
        )

        assertEquals(expected, ProviderId.entries.associateWith(ProviderCatalog::logoRes))
        assertEquals(expected.size, expected.values.toSet().size)
    }

    @Test
    fun grsaiCatalogDeclaresOfficialNameWebsiteAndLogo() {
        assertEquals("Grsai", ProviderCatalog.displayName(ProviderId.Grsai))
        assertEquals("https://grsai.com", ProviderCatalog.consoleUrl(ProviderId.Grsai))
        assertEquals(R.drawable.share_provider_grsai_logo, ProviderCatalog.logoRes(ProviderId.Grsai))
        assertEquals("grsai", ProviderId.Grsai.rawValue)

        // 两处分享图必须与官网图标一致。
        val credentials = repoFile(
            "android/feature-credentials/src/main/res/drawable-nodpi/share_provider_grsai_logo.png",
        ).readBytes()
        val home = repoFile(
            "android/feature-home/src/main/res/drawable-nodpi/share_provider_grsai_logo.png",
        ).readBytes()
        assertArrayEquals(credentials, home)
        assertTrue(credentials.isNotEmpty())
    }

    @Test
    fun opendesignDrawablesAreByteIdenticalToArchivedBrandSource() {
        // 官方 PNG 留档于 docs/brand/opendesign.png，两处分享图必须与之逐字节一致。
        val source = repoFile("docs/brand/opendesign.png").readBytes()
        val credentials = repoFile(
            "android/feature-credentials/src/main/res/drawable-nodpi/share_provider_opendesign_logo.png",
        ).readBytes()
        val home = repoFile(
            "android/feature-home/src/main/res/drawable-nodpi/share_provider_opendesign_logo.png",
        ).readBytes()

        assertArrayEquals(source, credentials)
        assertArrayEquals(source, home)
    }

    @Test
    fun accentColorIsRemovedFromCatalog() {
        // 设计规范 P0：颜色只来自 token，供应商主题色已废弃（编译期即可发现引用）。
        val source = sourceText("ProviderCatalog.kt")
        assertFalse("ProviderCatalog 不应再提供 accentColor", source.contains("accentColor"))
    }

}

private fun sourceText(name: String): String {
    val workingDir = File(System.getProperty("user.dir") ?: "/tmp")
    val candidates = listOf(
        workingDir.resolve("src/main/kotlin/ai/routin/mytoken/feature/home/$name"),
        workingDir.resolve("android/feature-home/src/main/kotlin/ai/routin/mytoken/feature/home/$name"),
    )
    val file = candidates.firstOrNull(File::isFile) ?: throw AssertionError("找不到源文件：$name")
    return file.readText()
}

/** 相对仓库根或 android/ 模块目录解析文件（Gradle 测试工作目录按模块而异）。 */
private fun repoFile(relative: String): File {
    val workingDir = File(System.getProperty("user.dir") ?: "/tmp")
    val candidates = listOf(
        workingDir.resolve(relative),
        workingDir.resolve("../$relative"),
        workingDir.resolve("../../$relative"),
        workingDir.resolve("../../../$relative"),
    )
    return candidates.firstOrNull(File::isFile)
        ?: throw AssertionError("找不到仓库文件：$relative")
}
