package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.ProviderLogos
import ai.routin.mytoken.core.ui.R as CoreUiR
import ai.routin.mytoken.domain.model.ProviderId
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderCatalogTest {
    @Test
    fun providerLogosMapToDistinctDrawables() {
        val expected = mapOf(
            ProviderId.Routin to CoreUiR.drawable.share_provider_routin_logo,
            ProviderId.DeepSeek to CoreUiR.drawable.share_provider_deepseek_logo,
            ProviderId.Glm to CoreUiR.drawable.share_provider_glm_logo,
            ProviderId.Volcengine to CoreUiR.drawable.share_provider_volcengine_logo,
            ProviderId.NewAPI to CoreUiR.drawable.share_provider_newapi_logo,
            ProviderId.CommandCode to CoreUiR.drawable.share_provider_commandcode_logo,
            ProviderId.Xiaomi to CoreUiR.drawable.share_provider_xiaomi_logo,
            ProviderId.OpenCode to CoreUiR.drawable.share_provider_opencode_logo,
            ProviderId.StepFun to CoreUiR.drawable.share_provider_stepfun_logo,
            ProviderId.MiniMax to CoreUiR.drawable.share_provider_minimax_logo,
            ProviderId.OpenDesign to CoreUiR.drawable.share_provider_opendesign_logo,
            ProviderId.Grsai to CoreUiR.drawable.share_provider_grsai_logo,
        )

        assertEquals(expected, ProviderId.entries.associateWith(ProviderCatalog::logoRes))
        assertEquals(expected, ProviderId.entries.associateWith(ProviderLogos::logoRes))
        assertEquals(expected.size, expected.values.toSet().size)
    }

    @Test
    fun grsaiCatalogDeclaresOfficialNameAndLogo() {
        assertEquals("Grsai", ProviderCatalog.displayName(ProviderId.Grsai))
        assertEquals(CoreUiR.drawable.share_provider_grsai_logo, ProviderCatalog.logoRes(ProviderId.Grsai))
        assertEquals("grsai", ProviderId.Grsai.rawValue)

        // 分享图统一归 core-ui；feature-home / feature-credentials 的旧副本已删除。
        val logo = repoFile(
            "android/core-ui/src/main/res/drawable-nodpi/share_provider_grsai_logo.png",
        ).readBytes()
        assertTrue(logo.isNotEmpty())
        assertNull(
            repoFileOrNull("android/feature-home/src/main/res/drawable-nodpi/share_provider_grsai_logo.png"),
        )
        assertNull(
            repoFileOrNull("android/feature-credentials/src/main/res/drawable-nodpi/share_provider_grsai_logo.png"),
        )
    }

    @Test
    fun opendesignDrawablesAreByteIdenticalToArchivedBrandSource() {
        // 官方 PNG 留档于 docs/brand/opendesign.png，唯一分享图必须与之逐字节一致。
        val source = repoFile("docs/brand/opendesign.png").readBytes()
        val logo = repoFile(
            "android/core-ui/src/main/res/drawable-nodpi/share_provider_opendesign_logo.png",
        ).readBytes()

        assertTrue(logo.isNotEmpty())
        assertArrayEquals(source, logo)
    }

    @Test
    fun accentColorIsRemovedFromCatalog() {
        // 设计规范 P0：颜色只来自 token，供应商主题色已废弃（编译期即可发现引用）。
        val source = sourceText("ProviderCatalog.kt")
        assertFalse("ProviderCatalog 不应再提供 accentColor", source.contains("accentColor"))
        assertFalse("未接入详情页的 consoleUrl 死代码已删除", source.contains("consoleUrl"))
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
private fun repoFile(relative: String): File =
    repoFileOrNull(relative) ?: throw AssertionError("找不到仓库文件：$relative")

private fun repoFileOrNull(relative: String): File? {
    val workingDir = File(System.getProperty("user.dir") ?: "/tmp")
    val candidates = listOf(
        workingDir.resolve(relative),
        workingDir.resolve("../$relative"),
        workingDir.resolve("../../$relative"),
        workingDir.resolve("../../../$relative"),
    )
    return candidates.firstOrNull(File::isFile)
}
