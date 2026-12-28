package ai.routin.mytoken.feature.settings

import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** 更新日志条目的类别标签：文字标签与颜色同时呈现，不只依赖颜色。 */
enum class UpdateChangelogCategory(val label: String) {
    Added("新增"),
    Fixed("修复"),
    Improved("优化"),
    Other("更新"),
}

data class UpdateChangelogItem(
    val category: UpdateChangelogCategory,
    val text: String,
)

data class UpdateChangelogEntry(
    val versionName: String,
    val versionCode: Long,
    val publishedAt: String?,
    val notes: String,
)

data class UpdateChangelogDocument(
    val schemaVersion: Int,
    val entries: List<UpdateChangelogEntry>,
)

/** 当前版本可展示的更新日志内容（已按 versionCode 匹配并解析为分类条目）。 */
data class UpdateChangelogContent(
    val versionName: String,
    val versionCode: Long,
    val publishedAt: String?,
    val items: List<UpdateChangelogItem>,
)

/**
 * 离线内置更新日志（`android_changelog.json`, schema v1）与发布说明 Markdown 的纯解析器。
 *
 * JSON 校验严格但容错：根或 schema 非法返回 null，非法条目跳过，不抛异常；
 * 匹配优先 `versionCode`，找不到时按 `versionName` 兜底。发布说明解析沿用 macOS
 * 更新完成弹窗的类别口径（新增/修复/优化/更新），支持 `## 新增` 分节、`- 新增：…`
 * 前缀、无类别关键词推断，以及 HTML、表格、引用、代码块的安全压平；不执行 HTML/脚本。
 */
object UpdateChangelogParser {

    const val SCHEMA_VERSION = 1
    const val MAX_ENTRIES = 20
    const val MAX_ITEMS = 50
    const val MAX_ITEM_LENGTH = 500
    const val MAX_NOTES_LENGTH = 64_000
    const val MAX_LINES = 500
    private const val ELLIPSIS = "…"

    fun parseDocument(json: String?): UpdateChangelogDocument? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val root = JSONObject(json)
            val schema = root.optInt("schemaVersion", -1)
            if (schema != SCHEMA_VERSION) return null
            val entriesArray: JSONArray = root.optJSONArray("entries") ?: return null
            val entries = buildList {
                for (index in 0 until entriesArray.length()) {
                    if (size >= MAX_ENTRIES) break
                    parseEntry(entriesArray.optJSONObject(index))?.let(::add)
                }
            }
            UpdateChangelogDocument(schemaVersion = schema, entries = entries)
        }.getOrNull()
    }

    private fun parseEntry(obj: JSONObject?): UpdateChangelogEntry? {
        if (obj == null) return null
        val code: Long = when (val raw = obj.opt("versionCode")) {
            is Int -> raw.toLong()
            is Long -> raw
            else -> return null
        }
        if (code <= 0L) return null
        val name = (obj.opt("versionName") as? String)?.trim().orEmpty()
        if (name.isEmpty()) return null
        val notes = when (val raw = obj.opt("notes")) {
            is String -> boundedText(raw)
            null, JSONObject.NULL -> ""
            else -> return null
        }
        val publishedAt = (obj.opt("publishedAt") as? String)?.trim()?.takeIf { it.isNotEmpty() }
        return UpdateChangelogEntry(
            versionName = name,
            versionCode = code,
            publishedAt = publishedAt,
            notes = notes,
        )
    }

    fun findEntry(
        document: UpdateChangelogDocument,
        versionCode: Long,
        versionName: String,
    ): UpdateChangelogEntry? {
        document.entries.firstOrNull { it.versionCode == versionCode }?.let { return it }
        val normalizedName = versionName.trim()
        if (normalizedName.isEmpty()) return null
        return document.entries.firstOrNull { it.versionName == normalizedName }
    }

    /** 解析当前版本条目；无条目或日志为空（解析不出任何条目）时返回 null，不弹空窗。 */
    fun contentFor(entry: UpdateChangelogEntry): UpdateChangelogContent? {
        val items = parseItems(entry.notes)
        if (items.isEmpty()) return null
        return UpdateChangelogContent(
            versionName = entry.versionName,
            versionCode = entry.versionCode,
            publishedAt = entry.publishedAt,
            items = items,
        )
    }

    fun parseItems(notes: String?): List<UpdateChangelogItem> {
        if (notes.isNullOrBlank()) return emptyList()
        val lines = extractLines(notes)
        if (lines.isEmpty()) return emptyList()

        val hasAndroidSection = lines.any { it.isHeading && isPlatformHeading(it.text, "android") }
        var reading = !hasAndroidSection
        var sectionCategory: UpdateChangelogCategory? = null
        val result = mutableListOf<UpdateChangelogItem>()

        for (line in lines) {
            if (line.isHeading) {
                if (isPlatformHeading(line.text, "android")) {
                    reading = true
                    sectionCategory = null
                    continue
                }
                if (isPlatformHeading(line.text, "macos")) {
                    reading = false
                    sectionCategory = null
                    continue
                }
            }
            if (!reading) continue
            val content = line.text
            if (isNoise(content)) continue
            if (isWrapperHeading(content)) {
                sectionCategory = null
                continue
            }
            val headingCategory = categoryHeading(content)
            if (headingCategory != null) {
                sectionCategory = headingCategory
                continue
            }
            if (result.size >= MAX_ITEMS) break
            val split = splitCategoryPrefix(content)
            val text = truncateSafely(split?.text ?: content)
            if (text.isEmpty()) continue
            val category = split?.category ?: sectionCategory ?: inferredCategory(text)
            result += UpdateChangelogItem(category = category, text = text)
        }
        return result
    }

    private data class RawLine(val text: String, val isHeading: Boolean)

    private fun extractLines(notes: String): List<RawLine> {
        val flattened = flattenHtml(boundedText(notes))
        val lines = mutableListOf<RawLine>()
        var inCodeBlock = false
        var processedLines = 0
        for (rawLine in flattened.split('\n')) {
            if (processedLines >= MAX_LINES) break
            processedLines += 1
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("```")) {
                inCodeBlock = !inCodeBlock
                continue
            }
            if (inCodeBlock) {
                if (trimmed.isNotEmpty()) {
                    lines += RawLine(text = trimEmphasis(trimmed), isHeading = false)
                }
                continue
            }
            if (trimmed.isEmpty()) continue
            if (HORIZONTAL_RULE_REGEX.matches(trimmed)) continue

            var line = trimmed
            while (line.startsWith(">")) {
                line = line.removePrefix(">").trimStart()
            }
            if (line.isEmpty()) continue
            if (line.startsWith("|") && line.contains('|')) {
                val cells = line.split('|')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                if (cells.isEmpty() || cells.all { TABLE_SEPARATOR_REGEX.matches(it) }) continue
                val joined = cells.filterNot { TABLE_SEPARATOR_REGEX.matches(it) }
                    .joinToString("：")
                if (joined.isNotEmpty()) lines += RawLine(text = trimEmphasis(joined), isHeading = false)
                continue
            }

            val headingMatch = HEADING_REGEX.find(line)
            val isHeading = headingMatch != null
            var content = if (headingMatch != null) line.removeRange(headingMatch.range) else line
            content = content.replace(LEADING_BULLET_REGEX, "")
            content = content.replace(TASK_LIST_REGEX, "")
            content = content.replace(NUMBERED_LIST_REGEX, "")
            content = content.replace(IMAGE_REGEX) { match -> match.groupValues[1] }
            content = content.replace(LINK_REGEX) { match -> match.groupValues[1] }
            content = trimEmphasis(content).trim()
            if (content.isEmpty()) continue
            lines += RawLine(text = content, isHeading = isHeading)
        }
        return lines
    }

    private fun flattenHtml(notes: String): String {
        var text = notes.replace("\r\n", "\n").replace('\r', '\n')
        if (text.contains("<")) {
            text = text.replace(HTML_COMMENT_REGEX, "")
            text = text.replace(SCRIPT_BLOCK_REGEX, "")
            text = text.replace(STYLE_BLOCK_REGEX, "")
            text = text.replace(BR_TAG_REGEX, "\n")
            text = text.replace(LIST_ITEM_OPEN_TAG_REGEX, "\n- ")
            text = text.replace(LIST_ITEM_CLOSE_TAG_REGEX, "\n")
            text = text.replace(HEADING_OPEN_TAG_REGEX, "\n## ")
            text = text.replace(IMAGE_TAG_REGEX) { match ->
                val alt = match.groupValues.getOrNull(1).orEmpty()
                if (alt.isBlank()) " " else " $alt "
            }
            text = text.replace(BLOCK_TAG_REGEX, "\n")
            text = text.replace(CELL_TAG_REGEX, " ")
            text = text.replace(ANY_TAG_REGEX, "")
        }
        if (text.contains('&')) {
            text = decodeEntities(text)
        }
        return text
    }

    private fun decodeEntities(text: String): String {
        var result = text
            .replace("&nbsp;", " ")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&hellip;", "…")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
        result = NUMERIC_DEC_ENTITY_REGEX.replace(result) { match ->
            match.groupValues[1].toIntOrNull()
                ?.takeIf(::isValidCodePoint)
                ?.let { String(Character.toChars(it)) } ?: match.value
        }
        result = NUMERIC_HEX_ENTITY_REGEX.replace(result) { match ->
            match.groupValues[1].toIntOrNull(16)
                ?.takeIf(::isValidCodePoint)
                ?.let { String(Character.toChars(it)) } ?: match.value
        }
        return result
    }

    private fun isValidCodePoint(codePoint: Int): Boolean =
        codePoint in 0..0x10FFFF && codePoint !in 0xD800..0xDFFF

    /**
     * 先按 UTF-16 安全上限截断原始说明，再移除输入中可能存在的孤立代理项，
     * 防止超长或畸形输入放大内存/CPU 或向 UI 输出非法字符。
     */
    private fun boundedText(text: String): String {
        if (text.length <= MAX_NOTES_LENGTH) return sanitizeSurrogates(text)
        var end = MAX_NOTES_LENGTH
        if (Character.isHighSurrogate(text[end - 1])) end -= 1
        return sanitizeSurrogates(text.substring(0, end))
    }

    private fun sanitizeSurrogates(text: String): String {
        if (text.none { Character.isSurrogate(it) }) return text
        val result = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val current = text[index]
            if (Character.isHighSurrogate(current) &&
                index + 1 < text.length &&
                Character.isLowSurrogate(text[index + 1])
            ) {
                result.append(current).append(text[index + 1])
                index += 2
            } else if (Character.isSurrogate(current)) {
                // 丢弃无法配对的孤立代理项。
                index += 1
            } else {
                result.append(current)
                index += 1
            }
        }
        return result.toString()
    }

    /** 单条日志超长时截断并追加省略号，截断点不会切开代理对。 */
    private fun truncateSafely(text: String): String {
        val sanitized = sanitizeSurrogates(text)
        if (sanitized.length <= MAX_ITEM_LENGTH) return sanitized
        var end = (MAX_ITEM_LENGTH - ELLIPSIS.length).coerceAtLeast(0)
        if (end > 0 && Character.isHighSurrogate(sanitized[end - 1])) end -= 1
        return sanitized.substring(0, end).trimEnd() + ELLIPSIS
    }

    private fun trimEmphasis(text: String): String =
        text.replace("**", "")
            .replace("__", "")
            .replace("~~", "")
            .replace("`", "")

    private fun isPlatformHeading(text: String, platform: String): Boolean {
        val value = text.trim().lowercase(Locale.ROOT)
        return value == platform ||
            value.startsWith("$platform ") ||
            value.startsWith("$platform:") ||
            value.startsWith("$platform：") ||
            value.startsWith("$platform·") ||
            value.startsWith("${platform}更新")
    }

    private fun isWrapperHeading(text: String): Boolean {
        val value = text.trim().lowercase(Locale.ROOT).trimEnd('：', ':', ' ')
        return value in WRAPPER_HEADINGS
    }

    private fun isNoise(text: String): Boolean {
        val value = text.trim().lowercase(Locale.ROOT)
        return value == "full changelog" ||
            value.startsWith("full changelog") ||
            value.startsWith("http://") ||
            value.startsWith("https://")
    }

    private fun categoryHeading(text: String): UpdateChangelogCategory? {
        val value = text.trim().trim('：', ':', ' ')
        return when (value) {
            "新增", "新功能", "新增功能" -> UpdateChangelogCategory.Added
            "修复", "问题修复" -> UpdateChangelogCategory.Fixed
            "优化", "改进", "优化改进", "性能优化" -> UpdateChangelogCategory.Improved
            "其他", "更新" -> UpdateChangelogCategory.Other
            else -> null
        }
    }

    private data class PrefixedCategory(
        val category: UpdateChangelogCategory,
        val text: String,
    )

    private fun splitCategoryPrefix(text: String): PrefixedCategory? {
        for ((prefix, category) in CATEGORY_PREFIXES) {
            for (separator in PREFIX_SEPARATORS) {
                val marker = prefix + separator
                if (!text.startsWith(marker)) continue
                val remaining = text.removePrefix(marker).trim()
                if (remaining.isNotEmpty()) return PrefixedCategory(category, remaining)
            }
        }
        return null
    }

    private fun inferredCategory(text: String): UpdateChangelogCategory {
        val value = text.lowercase(Locale.ROOT)
        if (value.contains("修复") || value.contains("修正") || value.contains("fix")) {
            return UpdateChangelogCategory.Fixed
        }
        if (value.contains("优化") ||
            value.contains("改进") ||
            value.contains("提升") ||
            value.contains("性能") ||
            value.contains("improve")
        ) {
            return UpdateChangelogCategory.Improved
        }
        if (value.contains("新增") ||
            value.contains("新功能") ||
            value.contains("添加") ||
            value.contains("support")
        ) {
            return UpdateChangelogCategory.Added
        }
        return UpdateChangelogCategory.Other
    }

    private val CATEGORY_PREFIXES: List<Pair<String, UpdateChangelogCategory>> = listOf(
        "新增" to UpdateChangelogCategory.Added,
        "添加" to UpdateChangelogCategory.Added,
        "新功能" to UpdateChangelogCategory.Added,
        "修复" to UpdateChangelogCategory.Fixed,
        "修正" to UpdateChangelogCategory.Fixed,
        "优化" to UpdateChangelogCategory.Improved,
        "改进" to UpdateChangelogCategory.Improved,
        "提升" to UpdateChangelogCategory.Improved,
    )

    private val PREFIX_SEPARATORS = listOf("：", ":", " ", "\t")

    private val WRAPPER_HEADINGS = setOf(
        "更新日志",
        "更新内容",
        "更新说明",
        "本次更新",
        "版本更新",
        "新版本更新",
        "发布说明",
        "变更",
        "变更内容",
        "变更日志",
        "changelog",
        "changes",
        "release notes",
        "what's new",
        "whats new",
    )

    private val HORIZONTAL_RULE_REGEX = Regex("""^[-*_\s]{3,}$""")
    private val HEADING_REGEX = Regex("""^#{1,6}\s+""")
    private val LEADING_BULLET_REGEX = Regex("""^[\s•·*+\-]+\s*""")
    private val TASK_LIST_REGEX = Regex("""^\[[ xX]]\s*""")
    private val NUMBERED_LIST_REGEX = Regex("""^\d+[.)、]\s*""")
    private val IMAGE_REGEX = Regex("""!\[([^\]]*)]\([^)]*\)""")
    private val LINK_REGEX = Regex("""\[([^\]]+)]\([^)]*\)""")
    private val TABLE_SEPARATOR_REGEX = Regex("""^:?-{2,}:?$""")
    private val HTML_COMMENT_REGEX = Regex("""(?is)<!--.*?(?:-->|$)""")
    private val SCRIPT_BLOCK_REGEX = Regex("""(?is)<script\b[^>]*>.*?(?:</script\s*>|$)""")
    private val STYLE_BLOCK_REGEX = Regex("""(?is)<style\b[^>]*>.*?(?:</style\s*>|$)""")
    private val BR_TAG_REGEX = Regex("""(?i)<br\s*/?>""")
    private val LIST_ITEM_OPEN_TAG_REGEX = Regex("""(?i)<li[^>]*>""")
    private val LIST_ITEM_CLOSE_TAG_REGEX = Regex("""(?i)</li\s*>""")
    private val HEADING_OPEN_TAG_REGEX = Regex("""(?i)<h[1-6][^>]*>""")
    private val IMAGE_TAG_REGEX = Regex("""(?i)<img[^>]*\balt=["']([^"']*)["'][^>]*>""")
    private val BLOCK_TAG_REGEX = Regex("""(?i)</?(p|div|ul|ol|h[1-6]|tr|pre|blockquote)[^>]*>""")
    private val CELL_TAG_REGEX = Regex("""(?i)</?(td|th)[^>]*>""")
    private val ANY_TAG_REGEX = Regex("""<[^>]+>""")
    private val NUMERIC_DEC_ENTITY_REGEX = Regex("""&#(\d+);""")
    private val NUMERIC_HEX_ENTITY_REGEX = Regex("""&#[xX]([0-9a-fA-F]+);""")
}
