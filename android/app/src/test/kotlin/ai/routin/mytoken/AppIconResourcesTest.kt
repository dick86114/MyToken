package ai.routin.mytoken

import ai.routin.mytoken.feature.settings.AppIconVariant
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** 锁定三套启动图标资源与桌面 alias 配置，避免自适应图标退回旧色块版本。 */
class AppIconResourcesTest {
    private val mainRoot = File(System.getProperty("user.dir") ?: error("缺少 user.dir"))
        .resolve("src/main")
    private val resRoot = mainRoot.resolve("res")

    private fun res(path: String): File {
        val file = resRoot.resolve(path)
        assertTrue("找不到资源：$path", file.isFile)
        return file
    }

    /** 资源前缀 → 自适应图标 XML；原版、琥珀与瓷白互不覆盖。 */
    private val adaptiveIcons = mapOf(
        "ic_launcher" to listOf(
            "mipmap-anydpi-v26/ic_launcher.xml",
            "mipmap-anydpi-v26/ic_launcher_round.xml",
        ),
        "ic_launcher_original" to listOf(
            "mipmap-anydpi-v26/ic_launcher_original.xml",
            "mipmap-anydpi-v26/ic_launcher_original_round.xml",
        ),
        "ic_launcher_white" to listOf(
            "mipmap-anydpi-v26/ic_launcher_white.xml",
            "mipmap-anydpi-v26/ic_launcher_white_round.xml",
        ),
    )

    @Test
    fun `三套自适应图标都包含背景前景与单色层`() {
        adaptiveIcons.forEach { (prefix, xmlPaths) ->
            xmlPaths.forEach { path ->
                val xml = res(path).readText()
                assertTrue("$path 应引用 $prefix 背景", xml.contains("@mipmap/${prefix}_background"))
                assertTrue("$path 应引用 $prefix 前景", xml.contains("@mipmap/${prefix}_foreground"))
                assertTrue("$path 应包含 Android 13 单色层", xml.contains("<monochrome"))
                assertTrue("$path 应引用 $prefix 单色层", xml.contains("@mipmap/${prefix}_monochrome"))
            }
        }
    }

    @Test
    fun `三套图标在各密度都包含完整素材`() {
        listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi").forEach { density ->
            adaptiveIcons.keys.forEach { prefix ->
                listOf(
                    "${prefix}_foreground.png",
                    "${prefix}_background.png",
                    "${prefix}_monochrome.png",
                ).forEach { name ->
                    res("mipmap-$density/$name")
                }
            }
        }
        res("drawable-nodpi/playstore_icon_512.png")
    }

    @Test
    fun `传统整图标PNG已移除仅保留自适应层`() {
        listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi").forEach { density ->
            adaptiveIcons.keys.forEach { prefix ->
                listOf("$prefix.png", "${prefix}_round.png").forEach { name ->
                    val legacy = resRoot.resolve("mipmap-$density/$name")
                    assertFalse(
                        "minSdk 29 走 adaptive XML，不应保留传统图标：$legacy",
                        legacy.exists(),
                    )
                }
            }
        }
    }

    @Test
    fun `manifest 由三个图标别名提供桌面入口且默认原版`() {
        val manifest = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(mainRoot.resolve("AndroidManifest.xml"))
        val application = manifest.getElementsByTagName("application").item(0) as Element
        assertEquals("@mipmap/ic_launcher_original", application.getAttribute("android:icon"))
        assertEquals("@mipmap/ic_launcher_original_round", application.getAttribute("android:roundIcon"))

        val activities = manifest.getElementsByTagName("activity")
        val mainActivity = (0 until activities.length)
            .map { activities.item(it) as Element }
            .first { it.getAttribute("android:name") == ".MainActivity" }
        val mainFilters = mainActivity.getElementsByTagName("intent-filter")
        assertTrue(
            "MainActivity 不应再直接挂 LAUNCHER 入口",
            (0 until mainFilters.length).none { index ->
                hasLauncherAction(mainFilters.item(index) as Element)
            },
        )

        val aliasNodes = manifest.getElementsByTagName("activity-alias")
        val aliases = (0 until aliasNodes.length)
            .map { aliasNodes.item(it) as Element }
        assertEquals("应恰好有三个图标别名", 3, aliases.size)
        AppIconVariant.entries.forEach { variant ->
            val alias = aliases.firstOrNull {
                it.getAttribute("android:name") == ".${variant.aliasSimpleName}"
            }
            assertNotNull("manifest 缺少 ${variant.aliasSimpleName}", alias)
            assertEquals(".MainActivity", alias!!.getAttribute("android:targetActivity"))
            assertTrue("${variant.aliasSimpleName} 需要 MAIN/LAUNCHER", hasLauncherAction(alias))
            val enabled = alias.getAttribute("android:enabled").toBoolean()
            assertEquals(
                "${variant.aliasSimpleName} 默认启用状态应与默认设置一致",
                variant == AppIconVariant.default,
                enabled,
            )
        }
        val original = aliases.first {
            it.getAttribute("android:name") == ".${AppIconVariant.ORIGINAL.aliasSimpleName}"
        }
        assertEquals("@mipmap/ic_launcher_original", original.getAttribute("android:icon"))
        assertEquals("@mipmap/ic_launcher_original_round", original.getAttribute("android:roundIcon"))
        val yellow = aliases.first {
            it.getAttribute("android:name") == ".${AppIconVariant.YELLOW.aliasSimpleName}"
        }
        assertEquals("@mipmap/ic_launcher", yellow.getAttribute("android:icon"))
        assertEquals("@mipmap/ic_launcher_round", yellow.getAttribute("android:roundIcon"))
        val white = aliases.first {
            it.getAttribute("android:name") == ".${AppIconVariant.WHITE.aliasSimpleName}"
        }
        assertEquals("@mipmap/ic_launcher_white", white.getAttribute("android:icon"))
        assertEquals("@mipmap/ic_launcher_white_round", white.getAttribute("android:roundIcon"))
    }

    private fun hasLauncherAction(element: Element): Boolean {
        val actions = element.getElementsByTagName("action")
        val categories = element.getElementsByTagName("category")
        val main = (0 until actions.length).any {
            actions.item(it).let { node ->
                (node as Element).getAttribute("android:name") == "android.intent.action.MAIN"
            }
        }
        val launcher = (0 until categories.length).any {
            categories.item(it).let { node ->
                (node as Element).getAttribute("android:name") == "android.intent.category.LAUNCHER"
            }
        }
        return main && launcher
    }
}
