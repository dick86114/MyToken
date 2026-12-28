package ai.routin.mytoken.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateChangelogParserTest {

    @Test
    fun parseDocumentAcceptsValidSchemaAndSkipsInvalidEntries() {
        val json = """
            {
              "schemaVersion": 1,
              "entries": [
                {"versionName": "6.6.5", "versionCode": 6605, "publishedAt": "2026-12-28T00:00:00Z", "notes": "- 新增：A"},
                {"versionName": "", "versionCode": 6604, "notes": "bad name"},
                {"versionName": "6.6.3", "versionCode": 0, "notes": "bad code"},
                {"versionName": "6.6.2", "versionCode": -1, "notes": "bad code"},
                {"versionName": "6.6.1", "versionCode": "6601", "notes": "string code"},
                {"versionName": "6.6.0", "versionCode": 6600, "notes": 42},
                "not-an-object",
                {"versionName": "6.6.4", "versionCode": 6604, "notes": "- 修复：B"},
                {"versionName": "6.6.3", "versionCode": 6603, "publishedAt": " ", "notes": null}
              ]
            }
        """.trimIndent()
        val document = UpdateChangelogParser.parseDocument(json)
        assertNotNull(document)
        requireNotNull(document)
        assertEquals(1, document.schemaVersion)
        assertEquals(listOf("6.6.5", "6.6.4", "6.6.3"), document.entries.map { it.versionName })
        assertEquals(6605L, document.entries[0].versionCode)
        assertEquals("2026-12-28T00:00:00Z", document.entries[0].publishedAt)
        assertNull(document.entries[1].publishedAt)
        assertNull(document.entries[2].publishedAt)
        assertEquals("", document.entries[2].notes)
    }

    @Test
    fun parseDocumentRejectsCorruptOrIncompatibleDocuments() {
        assertNull(UpdateChangelogParser.parseDocument(null))
        assertNull(UpdateChangelogParser.parseDocument(""))
        assertNull(UpdateChangelogParser.parseDocument("   "))
        assertNull(UpdateChangelogParser.parseDocument("not json"))
        assertNull(UpdateChangelogParser.parseDocument("{}"))
        assertNull(UpdateChangelogParser.parseDocument("""{"schemaVersion": 2, "entries": []}"""))
        assertNull(UpdateChangelogParser.parseDocument("""{"schemaVersion": 1}"""))
        assertNull(UpdateChangelogParser.parseDocument("""{"schemaVersion": 1, "entries": {}}"""))
        val empty = UpdateChangelogParser.parseDocument("""{"schemaVersion": 1, "entries": []}""")
        assertNotNull(empty)
        assertEquals(0, empty?.entries?.size)
    }

    @Test
    fun findEntryPrefersVersionCodeThenFallsBackToVersionName() {
        val document = UpdateChangelogDocument(
            schemaVersion = 1,
            entries = listOf(
                UpdateChangelogEntry("6.6.5", 6605L, null, "notes5"),
                UpdateChangelogEntry("6.6.4", 6604L, null, "notes4"),
            ),
        )
        assertEquals(
            "notes5",
            UpdateChangelogParser.findEntry(document, versionCode = 6605L, versionName = "wrong")?.notes,
        )
        assertEquals(
            "notes4",
            UpdateChangelogParser.findEntry(document, versionCode = 9999L, versionName = "6.6.4")?.notes,
        )
        assertNull(UpdateChangelogParser.findEntry(document, versionCode = 9999L, versionName = "9.9.9"))
        assertNull(UpdateChangelogParser.findEntry(document, versionCode = 9999L, versionName = "  "))
    }

    @Test
    fun contentForReturnsNullWhenNotesHaveNoItems() {
        val entry = UpdateChangelogEntry("6.6.5", 6605L, "2026-12-28T00:00:00Z", "   ")
        assertNull(UpdateChangelogParser.contentFor(entry))
        val headingOnly = UpdateChangelogEntry("6.6.5", 6605L, null, "## 更新日志\n# Android\n")
        assertNull(UpdateChangelogParser.contentFor(headingOnly))
        val content = UpdateChangelogParser.contentFor(
            UpdateChangelogEntry("6.6.5", 6605L, "2026-12-28T08:00:00Z", "- 新增：A")
        )
        assertNotNull(content)
        assertEquals("6.6.5", content?.versionName)
        assertEquals(6605L, content?.versionCode)
        assertEquals("2026-12-28T08:00:00Z", content?.publishedAt)
        assertEquals(1, content?.items?.size)
    }

    @Test
    fun parseItemsSupportsCategoryPrefixes() {
        val notes = """
            - 新增：更新日志弹窗
            - 添加: 赞赏入口
            - 修复：滚动异常
            - 修正: 崩溃
            - 优化：图片加载
            - 改进：启动速度
            - 提升：稳定性
        """.trimIndent()
        val items = UpdateChangelogParser.parseItems(notes)
        assertEquals(
            listOf(
                UpdateChangelogCategory.Added to "更新日志弹窗",
                UpdateChangelogCategory.Added to "赞赏入口",
                UpdateChangelogCategory.Fixed to "滚动异常",
                UpdateChangelogCategory.Fixed to "崩溃",
                UpdateChangelogCategory.Improved to "图片加载",
                UpdateChangelogCategory.Improved to "启动速度",
                UpdateChangelogCategory.Improved to "稳定性",
            ),
            items.map { it.category to it.text },
        )
    }

    @Test
    fun parseItemsSupportsSectionHeadingsAndResetsOnWrapperHeading() {
        val notes = """
            ## 更新内容
            ## 新增
            - 弹窗
            - 赞赏入口
            ## 问题修复
            - 滚动异常
            ## 优化改进
            - 离线内置
            ## 其他
            - 文档说明
            ## 新增
            - 无前缀条目
        """.trimIndent()
        val items = UpdateChangelogParser.parseItems(notes)
        assertEquals(
            listOf(
                UpdateChangelogCategory.Added to "弹窗",
                UpdateChangelogCategory.Added to "赞赏入口",
                UpdateChangelogCategory.Fixed to "滚动异常",
                UpdateChangelogCategory.Improved to "离线内置",
                UpdateChangelogCategory.Other to "文档说明",
                UpdateChangelogCategory.Added to "无前缀条目",
            ),
            items.map { it.category to it.text },
        )
    }

    @Test
    fun parseItemsInfersCategoriesWhenNoPrefixOrSection() {
        val notes = """
            - 修复闪退问题
            - Fix startup crash
            - 优化首页加载速度
            - Improve scroll performance
            - 新增欢迎页
            - Add support for widgets
            - 杂项整理
        """.trimIndent()
        val items = UpdateChangelogParser.parseItems(notes)
        assertEquals(
            listOf(
                UpdateChangelogCategory.Fixed to "修复闪退问题",
                UpdateChangelogCategory.Fixed to "Fix startup crash",
                UpdateChangelogCategory.Improved to "优化首页加载速度",
                UpdateChangelogCategory.Improved to "Improve scroll performance",
                UpdateChangelogCategory.Added to "新增欢迎页",
                UpdateChangelogCategory.Added to "Add support for widgets",
                UpdateChangelogCategory.Other to "杂项整理",
            ),
            items.map { it.category to it.text },
        )
    }

    @Test
    fun parseItemsKeepsOnlyAndroidSectionWhenDualPlatformNotes() {
        val notes = """
            ## macOS
            - 新增：Mac 专属变化
            ## Android
            - 新增：Android 专属变化
            - 修复：Android 问题
            ## 其他
            - Android 其他补充
        """.trimIndent()
        val items = UpdateChangelogParser.parseItems(notes)
        assertEquals(
            listOf(
                UpdateChangelogCategory.Added to "Android 专属变化",
                UpdateChangelogCategory.Fixed to "Android 问题",
                UpdateChangelogCategory.Other to "Android 其他补充",
            ),
            items.map { it.category to it.text },
        )

        val onlyAndroid = "## Android\n- 优化：只显示安卓"
        assertEquals(
            listOf(UpdateChangelogCategory.Improved to "只显示安卓"),
            UpdateChangelogParser.parseItems(onlyAndroid).map { it.category to it.text },
        )

        val macOnly = "## macOS\n- 新增：Mac only"
        assertTrue(UpdateChangelogParser.parseItems(macOnly).isEmpty())
    }

    @Test
    fun parseItemsFlattensHtmlSafelyAndDecodesEntities() {
        val notes = """
            <h2>新增</h2>
            <ul>
              <li>更新日志弹窗 <b>问题</b></li>
              <li>优化加载 &amp; 提速</li>
            </ul>
            <h2>修复</h2>
            <p>支持 &lt;audio&gt; 标签 &amp; &#39;引号&#39;</p>
            <br/>
            <img src="x" alt="示意图">
        """.trimIndent()
        val items = UpdateChangelogParser.parseItems(notes)
        assertEquals(
            listOf(
                UpdateChangelogCategory.Added to "更新日志弹窗 问题",
                UpdateChangelogCategory.Added to "优化加载 & 提速",
                UpdateChangelogCategory.Fixed to "支持 <audio> 标签 & '引号'",
                UpdateChangelogCategory.Fixed to "示意图",
            ),
            items.map { it.category to it.text },
        )
        assertTrue(items.none { it.text.contains('<') && it.text != "支持 <audio> 标签 & '引号'" })
    }

    @Test
    fun parseItemsHandlesTablesQuotesCodeBlocksLinksAndNoise() {
        val notes = """
            # 更新日志
            > 本次更新
            | 项目 | 说明 |
            | --- | --- |
            | 修复 | 滚动位置异常 |
            - [x] 优化：加载速度
            - [文档](https://example.com/docs)
            - [图片](https://example.com/x.png)
            ---
            Full Changelog: https://github.com/dick86114/MyToken/compare/v1...v2
            https://example.com/raw-link
            ```
            fun sample() = 1
            ```
        """.trimIndent()
        val items = UpdateChangelogParser.parseItems(notes)
        val texts = items.map { it.text }
        assertTrue(texts.none { it.startsWith("http") })
        assertTrue(texts.none { it.contains("Full Changelog") })
        assertTrue(texts.none { it == "本次更新" })
        assertTrue(texts.none { it == "更新日志" })
        assertTrue(texts.contains("滚动位置异常"))
        assertTrue(texts.contains("加载速度"))
        assertTrue(texts.contains("文档"))
        assertTrue(texts.contains("fun sample() = 1"))
        // 表格行保留语义且不崩溃。
        assertTrue(items.any { it.text.contains("项目") || it.text.contains("滚动位置异常") })
        assertTrue(items.all { it.text.isNotBlank() })
    }

    @Test
    fun parseDocumentCapsEntriesAtMaxEntries() {
        val entriesJson = (1..25).joinToString(",") { index ->
            """{"versionName": "6.6.${index}", "versionCode": ${6000 + index}, "notes": "- 新增：第 $index 条"}"""
        }
        val document = UpdateChangelogParser.parseDocument(
            """{"schemaVersion": 1, "entries": [$entriesJson]}"""
        )
        assertNotNull(document)
        requireNotNull(document)
        assertEquals(UpdateChangelogParser.MAX_ENTRIES, document.entries.size)
        assertEquals(
            (1..UpdateChangelogParser.MAX_ENTRIES).map { index -> 6000L + index },
            document.entries.map { it.versionCode },
        )
        assertEquals("6.6.1", document.entries.first().versionName)
        assertEquals("6.6.20", document.entries.last().versionName)
    }

    @Test
    fun parseItemsTruncatesOverlongTextSafelyWithoutUnpairedSurrogates() {
        val longLine = "修复" + "很长的内容".repeat(5_000)
        val longNotes = buildString {
            append("- 新增：首条\n")
            append("- ")
            append(longLine)
            append("\n")
        }
        val items = UpdateChangelogParser.parseItems(longNotes)
        assertEquals(2, items.size)
        assertEquals("首条", items[0].text)
        assertEquals(UpdateChangelogCategory.Fixed, items[1].category)
        assertTrue(items[1].text.length <= UpdateChangelogParser.MAX_ITEM_LENGTH)
        assertTrue(items[1].text.endsWith("…"))
        assertFalse(hasUnpairedSurrogate(items[1].text))

        // 断点落在 emoji 代理对中间时也不能切出孤立代理。
        val emojiLine = "- 新增：" + "😀".repeat(300)
        val emojiItem = UpdateChangelogParser.parseItems(emojiLine).single()
        assertTrue(emojiItem.text.length <= UpdateChangelogParser.MAX_ITEM_LENGTH)
        assertTrue(emojiItem.text.endsWith("…"))
        assertFalse(hasUnpairedSurrogate(emojiItem.text))
        assertTrue(emojiItem.text.dropLast(1).isNotEmpty())

        // 输入中已有孤立代理时被安全丢弃，不输出非法字符。
        val malformed = UpdateChangelogParser.parseItems("- 修复：\uD800坏字符\uDC00")
        assertEquals(1, malformed.size)
        assertFalse(hasUnpairedSurrogate(malformed[0].text))
        assertEquals("坏字符", malformed[0].text)

        // 条目数量与行数同样受限，防止超长输入放大渲染成本。
        val manyItems = (1..80).joinToString("\n") { index -> "- 新增：条目 $index" }
        val capped = UpdateChangelogParser.parseItems(manyItems)
        assertEquals(UpdateChangelogParser.MAX_ITEMS, capped.size)
        assertEquals("条目 1", capped.first().text)
        assertEquals("条目 50", capped.last().text)
    }

    @Test
    fun parseItemsStripsScriptStyleCommentsAndRejectsSurrogateEntities() {
        val notes = """
            <script type="text/javascript">
            - 新增：不应出现的脚本
            </script>
            <!-- 多行注释
            - 修复：不应出现的注释 -->
            <STYLE>
            .hidden { color: red; }
            </STYLE>
            <h2>新增</h2>
            <ul>
              <li>保留正文 &amp; &#x1F60A;</li>
              <li>非法实体 &#xD800; &#55296; &#xDFFF; &#x110000;</li>
            </ul>
        """.trimIndent()
        val items = UpdateChangelogParser.parseItems(notes)
        assertEquals(
            listOf(
                UpdateChangelogCategory.Added to "保留正文 & 😊",
                UpdateChangelogCategory.Added to "非法实体 &#xD800; &#55296; &#xDFFF; &#x110000;",
            ),
            items.map { it.category to it.text },
        )
        val joined = items.joinToString("") { it.text }
        assertFalse(joined.contains("不应出现"))
        assertFalse(joined.contains("color: red"))
        assertFalse(hasUnpairedSurrogate(joined))
    }

    @Test
    fun parseItemsHandlesEmptyNotes() {
        assertTrue(UpdateChangelogParser.parseItems(null).isEmpty())
        assertTrue(UpdateChangelogParser.parseItems("").isEmpty())
        assertTrue(UpdateChangelogParser.parseItems("\n \r\n").isEmpty())
    }

    private fun hasUnpairedSurrogate(text: String): Boolean {
        var index = 0
        while (index < text.length) {
            val current = text[index]
            if (Character.isHighSurrogate(current)) {
                if (index + 1 >= text.length || !Character.isLowSurrogate(text[index + 1])) return true
                index += 2
            } else if (Character.isLowSurrogate(current)) {
                return true
            } else {
                index += 1
            }
        }
        return false
    }
}
