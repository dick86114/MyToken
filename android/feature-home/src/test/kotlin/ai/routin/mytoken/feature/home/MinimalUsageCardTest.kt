package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenAdaptiveContent
import ai.routin.mytoken.core.ui.MyTokenTheme
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.domain.model.AppError
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageCardDensity
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.model.UsageMetricUnit
import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.domain.usage.RefreshStatus
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import java.io.File
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private class RecordingUriHandler : UriHandler {
    val opened = mutableListOf<String>()
    override fun openUri(uri: String) {
        opened += uri
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h900dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MinimalUsageCardTest {
    @get:Rule
    val composeRule = createComposeRule()

    // ---- fixtures ----

    private fun credential(
        name: String,
        provider: ProviderId = ProviderId.Glm,
        website: String? = null,
        isEnabled: Boolean = true,
    ) = Credential(
        id = UUID.randomUUID(),
        providerId = provider,
        credentialKind = CredentialKind.ApiKey,
        name = name,
        metadata = if (website == null) {
            emptyMap()
        } else {
            mapOf(CredentialMetadataKey.WebsiteURL to website)
        },
        isEnabled = isEnabled,
    )

    private fun progress(
        id: String,
        label: String,
        percent: Double,
        end: Instant?,
        health: UsageMetricHealthState = UsageMetricHealthState.Normal,
    ) = UsageMetric(
        id = id,
        label = label,
        used = BigDecimal.valueOf(percent),
        limit = BigDecimal.valueOf(100),
        remaining = BigDecimal.valueOf(100 - percent),
        unit = UsageMetricUnit.Token,
        windowEnd = end,
        presentation = UsageMetricPresentation.Progress,
        semantic = UsageMetricSemantic.UsedQuota,
        healthState = health,
    )

    private fun balance(
        value: String,
        currency: String = "CNY",
        id: String = "balance",
        label: String = "可用余额",
    ) = UsageMetric(
        id = id,
        label = label,
        value = BigDecimal(value),
        unit = UsageMetricUnit.Currency,
        presentation = UsageMetricPresentation.Balance,
        semantic = UsageMetricSemantic.Balance,
        currencyCode = currency,
        healthState = UsageMetricHealthState.Normal,
    )

    private fun currencyValue(id: String, label: String, value: String, currency: String = "CNY") =
        UsageMetric(
            id = id,
            label = label,
            value = BigDecimal(value),
            unit = UsageMetricUnit.Currency,
            presentation = UsageMetricPresentation.Value,
            semantic = UsageMetricSemantic.Value,
            currencyCode = currency,
            healthState = UsageMetricHealthState.Normal,
        )

    private fun tokenValue(id: String, label: String, value: String) = UsageMetric(
        id = id,
        label = label,
        value = BigDecimal(value),
        unit = UsageMetricUnit.Token,
        presentation = UsageMetricPresentation.Value,
        semantic = UsageMetricSemantic.Value,
        healthState = UsageMetricHealthState.Normal,
    )

    private fun card(
        credential: Credential,
        metrics: List<UsageMetric>,
        status: RefreshStatus = RefreshStatus.Ready,
        error: AppError? = null,
        isStale: Boolean = false,
        hasSnapshot: Boolean = true,
    ) = CredentialCardUi(
        credential = credential,
        status = status,
        snapshot = if (hasSnapshot) {
            UsageSnapshot(
                credentialId = credential.id,
                fetchedAt = Instant.now(),
                metrics = metrics,
            )
        } else {
            null
        },
        isStale = isStale,
        error = error,
        freshness = Freshness(FreshnessLevel.JUST_NOW, "刚刚更新"),
    )

    private fun endInMinutes(minutes: Long): Instant =
        Instant.now().plusSeconds(minutes * 60 + 30)

    private fun endInDaysHours(days: Long, hours: Long): Instant =
        Instant.now().plusSeconds((days * 24 + hours) * 3600 + 30)

    // ---- bounds helpers ----

    private fun nodeInCard(cardTag: String?, tag: String) =
        composeRule.onAllNodesWithTag(tag, useUnmergedTree = true)
            .filterToOne(hasAnyAncestor(hasTestTag(cardTag!!)))

    private fun nodeUnder(ancestorTag: String, tag: String) =
        composeRule.onAllNodesWithTag(tag, useUnmergedTree = true)
            .filterToOne(hasAnyAncestor(hasTestTag(ancestorTag)))

    private fun bounds(tag: String, cardTag: String? = null): DpRect =
        if (cardTag == null) {
            composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        } else {
            nodeInCard(cardTag, tag).getUnclippedBoundsInRoot()
        }

    private fun width(b: DpRect): Float = b.right.value - b.left.value
    private fun height(b: DpRect): Float = b.bottom.value - b.top.value
    private fun centerY(b: DpRect): Float = (b.top.value + b.bottom.value) / 2f
    private fun cardDescriptionText(cardTag: String): String =
        composeRule.onNodeWithTag(cardTag).fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .joinToString("，")


    private fun textLayouts(tag: String, cardTag: String? = null): List<TextLayoutResult> {
        val node = if (cardTag == null) {
            composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        } else {
            nodeInCard(cardTag, tag).fetchSemanticsNode()
        }
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult]?.action?.invoke(layouts)
        return layouts
    }

    private fun assertNoVisualOverflow(tag: String, cardTag: String? = null) {
        val layouts = textLayouts(tag, cardTag)
        assertTrue("节点 $tag 应包含文本布局结果", layouts.isNotEmpty())
        layouts.forEach { layout ->
            val text = layout.layoutInput.text.text
            assertTrue("文本 $tag 至少应有一行", layout.lineCount >= 1)
            val lastLine = layout.lineCount - 1
            val visibleEnd = layout.getLineEnd(lastLine, visibleEnd = true)
            assertFalse(
                "文本 $tag 末行不应省略（text=$text lines=${layout.lineCount} ellipsized=${layout.isLineEllipsized(lastLine)}）",
                layout.isLineEllipsized(lastLine),
            )
            assertEquals(
                "文本 $tag 应完整排版，不应被截断/省略（text=$text layoutW=${layout.size.width} visibleEnd=$visibleEnd lineEnd=${layout.getLineEnd(lastLine)} lineW=${layout.getLineRight(lastLine) - layout.getLineLeft(lastLine)} lineCount=${layout.lineCount} fontSize=${layout.layoutInput.style.fontSize} maxLines=${layout.layoutInput.maxLines} softWrap=${layout.layoutInput.softWrap} constraints=${layout.layoutInput.constraints}）",
                text.length,
                visibleEnd,
            )
            (0..lastLine).forEach { line ->
                val lineWidth = layout.getLineRight(line) - layout.getLineLeft(line)
                assertTrue(
                    "文本 $tag 第 $line 行宽 $lineWidth 不应超过节点宽 ${layout.size.width}",
                    lineWidth <= layout.size.width + 1f,
                )
            }
            if (layout.layoutInput.maxLines == 1) {
                assertEquals("单行文本 $tag 不应换行", 1, layout.lineCount)
            }
        }
    }

    private fun assertInside(child: DpRect, parent: DpRect, label: String) {
        assertTrue("$label left ${child.left} 应在父级 ${parent.left} 内", child.left.value >= parent.left.value - 1f)
        assertTrue("$label right ${child.right} 应在父级 ${parent.right} 内", child.right.value <= parent.right.value + 1f)
        assertTrue("$label top ${child.top} 应在父级 ${parent.top} 内", child.top.value >= parent.top.value - 1f)
        assertTrue("$label bottom ${child.bottom} 应在父级 ${parent.bottom} 内", child.bottom.value <= parent.bottom.value + 1f)
    }

    private fun hasTextTag(tag: String, cardTag: String? = null): Boolean =
        if (cardTag == null) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        } else {
            runCatching {
                nodeInCard(cardTag, tag).fetchSemanticsNode()
            }.isSuccess
        }

    /** 统计别名文本实际可见字符数（省略号前的可见内容；跨行累加）。 */
    private fun visibleCharCount(cardId: UUID, cardTag: String = "credential_card_$cardId"): Int {
        val tag = "credential_name_$cardId"
        val layouts = textLayouts(tag, cardTag)
        assertTrue("别名 $tag 应有唯一文本布局", layouts.size == 1)
        val layout = layouts.single()
        var visible = 0
        for (line in 0 until layout.lineCount) {
            val start = layout.getLineStart(line)
            val end = layout.getLineEnd(line, visibleEnd = true)
            visible += (end - start).coerceAtLeast(0)
        }
        return visible
    }

    private fun assertAliasRule(
        cardId: UUID,
        cardTag: String = "credential_card_$cardId",
        minVisible: Int = 4,
    ) {
        val tag = "credential_name_$cardId"
        val layouts = textLayouts(tag, cardTag)
        assertTrue("别名 $tag 应有唯一文本布局", layouts.size == 1)
        val layout = layouts.single()
        assertEquals("别名 maxLines 应为 2", 2, layout.layoutInput.maxLines)
        assertTrue("别名最多两行，实际 ${layout.lineCount}", layout.lineCount in 1..2)
        (0 until layout.lineCount).forEach { line ->
            val lineWidth = layout.getLineRight(line) - layout.getLineLeft(line)
            assertTrue(
                "别名第 $line 行宽 $lineWidth 不应超过节点宽 ${layout.size.width}",
                lineWidth <= layout.size.width + 1f,
            )
        }
        val visible = visibleCharCount(cardId, cardTag)
        assertTrue("别名 ${layout.layoutInput.text.text} 可见字符 $visible 应 ≥$minVisible", visible >= minVisible)
    }

    private fun visibleNonWhitespaceCount(
        cardId: UUID,
        cardTag: String = "credential_card_$cardId",
    ): Int = aliasLineTexts(cardId, cardTag).sumOf { line ->
        line.count { !it.isWhitespace() }
    }

    private fun visibleCjkCount(
        cardId: UUID,
        cardTag: String = "credential_card_$cardId",
    ): Int = aliasLineTexts(cardId, cardTag).sumOf { line ->
        line.count { it.code in 0x3400..0x9FFF }
    }

    private fun nonWhitespaceLength(text: String): Int = text.count { !it.isWhitespace() }

    private fun aliasLineTexts(
        cardId: UUID,
        cardTag: String = "credential_card_$cardId",
    ): List<String> {
        val layout = textLayouts("credential_name_$cardId", cardTag).single()
        return (0 until layout.lineCount).map { line ->
            val text = layout.layoutInput.text.text
            text.substring(
                layout.getLineStart(line),
                layout.getLineEnd(line, visibleEnd = true),
            )
        }
    }

    /** 英文 / 数字单词不可被换行拆开（例如 DeepSee / k 或 DeepSe / ek）。 */
    private fun assertAliasWordBoundaries(
        cardId: UUID,
        cardTag: String = "credential_card_$cardId",
    ) {
        val lines = aliasLineTexts(cardId, cardTag)
        val name = textLayouts("credential_name_$cardId", cardTag).single().layoutInput.text.text
        val words = Regex("[A-Za-z0-9]+(?:[._'-][A-Za-z0-9]+)*")
            .findAll(name)
            .map { it.value }
            .toList()
        words.forEach { word ->
            assertTrue(
                "别名单词 $word 不应跨行拆开，实际行=$lines",
                lines.any { it.contains(word) },
            )
        }
    }

    private fun aliasPhysicalFontDp(
        cardId: UUID,
        fontScale: Float,
        cardTag: String = "credential_card_$cardId",
    ): Float = textLayouts("credential_name_$cardId", cardTag).single()
        .layoutInput.style.fontSize.value * fontScale

    /** 多行别名不得出现孤字行（除总长本就只有 1 字的别名）。 */
    private fun assertNoOrphanLine(
        cardId: UUID,
        cardTag: String = "credential_card_$cardId",
    ) {
        val layout = textLayouts("credential_name_$cardId", cardTag).single()
        if (layout.lineCount <= 1) return
        val lines = aliasLineTexts(cardId, cardTag)
        lines.forEach { line ->
            assertTrue(
                "别名不应出现孤字行：lines=$lines",
                line.trim().length >= 2,
            )
        }
    }

    private fun assertAliasGapAtLeast(
        cardId: UUID,
        cardTag: String = "credential_card_$cardId",
        rightTag: String,
        minGapDp: Float,
    ) {
        val name = bounds("credential_name_$cardId", cardTag)
        val right = bounds(rightTag, cardTag)
        val gap = right.left.value - name.right.value
        assertTrue(
            "别名区 $rightTag 间距应 ≥${minGapDp}dp，实际 $gap（name=${name.right}, right=${right.left}）",
            gap >= minGapDp - 0.5f,
        )
    }

    private fun assertColumnGeometry(
        cardId: UUID,
        cardTag: String = "credential_card_$cardId",
        columnIds: List<String>,
        spacingDp: Float,
        expectedColumnWidthDp: Float = 52f,
    ) {
        val card = bounds(cardTag)
        val cols = columnIds.map { id -> bounds("minimal_column_$id", cardTag) }
        cols.forEachIndexed { index, col ->
            assertEquals(
                "列 ${columnIds[index]} 宽应为 ${expectedColumnWidthDp}dp",
                expectedColumnWidthDp,
                width(col),
                0.5f,
            )
        }
        val columnWidths = cols.map { width(it) }
        assertTrue(
            "同卡所有窗格列宽应相等（容差 ≤0.1dp），实际 $columnWidths",
            columnWidths.max() - columnWidths.min() <= 0.1f,
        )
        cols.zipWithNext().forEach { (a, b) ->
            assertEquals("列间距应为 ${spacingDp}dp", spacingDp, b.left.value - a.right.value, 0.6f)
        }
        assertEquals(
            "右侧用量区应距卡片右边框 14dp",
            14f,
            card.right.value - cols.last().right.value,
            0.6f,
        )
        val barWidths = columnIds.mapNotNull { id ->
            val barTag = "minimal_bar_$id"
            if (hasTextTag(barTag, cardTag)) {
                val barWidth = width(bounds(barTag, cardTag))
                assertEquals(
                    "进度条 $id 宽应为 ${expectedColumnWidthDp}dp",
                    expectedColumnWidthDp,
                    barWidth,
                    0.5f,
                )
                barWidth
            } else {
                null
            }
        }
        if (barWidths.size > 1) {
            assertTrue(
                "同一卡片内所有进度条宽度应相等（容差 ≤0.1dp），实际 $barWidths",
                barWidths.max() - barWidths.min() <= 0.1f,
            )
        }
    }

    private fun assertAliasInsideCard(
        cardId: UUID,
        cardTag: String = "credential_card_$cardId",
        columnIds: List<String>,
    ) {
        val card = bounds(cardTag)
        val nameTag = "credential_name_$cardId"
        val name = bounds(nameTag, cardTag)
        assertInside(name, card, "别名 $nameTag")
        if (columnIds.isNotEmpty()) {
            val firstColumn = bounds("minimal_column_${columnIds.first()}", cardTag)
            assertTrue(
                "别名 $nameTag 不应压到用量列：${name.right} vs ${firstColumn.left}",
                name.right.value <= firstColumn.left.value + 0.5f,
            )
        }
    }

    private fun assertCardContained(
        cardId: UUID,
        cardTag: String = "credential_card_$cardId",
        columnIds: List<String>,
    ) {
        val cardBounds = bounds(cardTag)
        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        assertInside(cardBounds, rootBounds, "极简卡 $cardTag")
        assertAliasInsideCard(cardId, cardTag, columnIds)
        val columnBounds = columnIds.map { id ->
            val tag = "minimal_column_$id"
            assertTrue("列 $tag 应存在", hasTextTag(tag, cardTag))
            val b = bounds(tag, cardTag)
            assertInside(b, cardBounds, "列 $tag")
            id to b
        }
        columnBounds.zipWithNext().forEach { (a, b) ->
            assertTrue(
                "列 ${a.first} 与 ${b.first} 不应重叠：${a.second.right} vs ${b.second.left}",
                a.second.right.value <= b.second.left.value + 0.5f,
            )
        }
        columnBounds.forEach { (id, column) ->
            val labelTag = "minimal_label_$id"
            assertNoVisualOverflow(labelTag, cardTag)
            assertInside(bounds(labelTag, cardTag), column, "标签 $labelTag")
            val resetTag = "minimal_reset_$id"
            if (hasTextTag(resetTag, cardTag)) {
                assertNoVisualOverflow(resetTag, cardTag)
                val label = bounds(labelTag, cardTag)
                val reset = bounds(resetTag, cardTag)
                assertInside(reset, column, "倒计时 $resetTag")
                // 常规字体同一行左右排布；大字体两行表头时上下排布，两种都不得重叠。
                val sideBySide = label.right.value <= reset.left.value + 0.5f
                val stacked = label.bottom.value <= reset.top.value + 0.5f
                assertTrue(
                    "标签 $labelTag 与倒计时 $resetTag 不应重叠：label=$label reset=$reset",
                    sideBySide || stacked,
                )
            }
            val valueTag = "minimal_value_$id"
            if (hasTextTag(valueTag, cardTag)) {
                assertNoVisualOverflow(valueTag, cardTag)
                assertInside(bounds(valueTag, cardTag), column, "数值 $valueTag")
            }
        }
    }

    private fun renderMinimal(
        cards: List<CredentialCardUi>,
        uriHandler: UriHandler = RecordingUriHandler(),
        darkTheme: Boolean = false,
        fontScale: Float = 1f,
        onOpen: (UUID) -> Unit = {},
        onRefresh: (UUID) -> Unit = {},
        onRetry: (UUID) -> Unit = {},
    ) {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            MyTokenTheme(darkTheme = darkTheme) {
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale),
                    LocalUriHandler provides uriHandler,
                ) {
                    MyTokenAdaptiveContent(maxWidth = 1440.dp) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            cards.forEach { item ->
                                CredentialUsageCard(
                                    card = item,
                                    usageCardDensity = UsageCardDensity.MINIMAL,
                                    onOpen = { onOpen(item.credential.id) },
                                    onRefresh = { onRefresh(item.credential.id) },
                                    onRetry = { onRetry(item.credential.id) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // ---- tests ----

    @Test
    fun `single row layout logo alias right aligned columns no independent refresh and no percent`() {
        val uriHandler = RecordingUriHandler()
        val credential = credential("主账号", ProviderId.Glm, website = "https://custom.example.com/console")
        val item = card(
            credential,
            metrics = listOf(
                progress("five-hour", "5 小时用量", 68.0, endInMinutes(2 * 60 + 13)),
                progress("weekly", "每周用量", 12.0, endInDaysHours(4, 2)),
            ),
        )
        var opened: UUID? = null
        var refreshed: UUID? = null
        renderMinimal(
            listOf(item),
            uriHandler = uriHandler,
            onOpen = { opened = it },
            onRefresh = { refreshed = it },
        )

        val cardTag = "credential_card_${credential.id}"
        val cardBounds = bounds(cardTag)
        // 卡片最小高度 52dp，四角 16dp 圆角来自同一 Metrics token。
        assertEquals(52f, height(cardBounds), 1f)
        assertEquals(16.dp, MinimalUsageCardMetrics.cardCornerRadius)

        // 顺序：logo → 别名 → 用量列；整卡单行垂直居中；没有独立刷新按钮。
        val logo = bounds("minimal_logo_${credential.id}")
        val avatar = bounds("credential_avatar_${credential.id}")
        val name = bounds("credential_name_${credential.id}")
        val columns = bounds("minimal_usage_columns")
        listOf(
            "logo" to logo,
            "别名" to name,
            "用量列" to columns,
        ).zipWithNext().forEach { (a, b) ->
            assertTrue(
                "${a.first} 应在 ${b.first} 左侧：${a.second.right} vs ${b.second.left}",
                a.second.right.value <= b.second.left.value + 0.5f,
            )
        }
        listOf("logo" to logo, "别名" to name, "用量列" to columns).forEach { (label, b) ->
            assertEquals("$label 应与整卡垂直居中", centerY(cardBounds), centerY(b), 2.5f)
        }
        assertAliasGapAtLeast(credential.id, rightTag = "minimal_column_five-hour", minGapDp = 10f)
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("credential_refresh_${credential.id}", useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
        // logo 触控区 ≥40–44dp；头像视觉左内距 12dp；右侧用量距卡片右边框 14dp。
        assertTrue("logo 触控宽 ≥44dp，实际 ${width(logo)}", width(logo) >= 44f)
        assertTrue("logo 触控高 ≥44dp，实际 ${height(logo)}", height(logo) >= 44f)
        assertEquals(
            "头像视觉左内距应为 12dp",
            12f,
            avatar.left.value - cardBounds.left.value,
            0.6f,
        )
        assertEquals(
            "右侧用量区应距卡片右边框 14dp",
            14f,
            cardBounds.right.value - columns.right.value,
            0.6f,
        )

        // 无状态圆点、无分享/跳转按钮。
        assertEquals(0, composeRule.onAllNodesWithTag("credential_status_dot_${credential.id}", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("正常", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("%", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        assertFalse(hasTextTag("minimal_value_five-hour"))
        assertFalse(hasTextTag("minimal_value_weekly"))
        composeRule.onNodeWithTag("minimal_label_five-hour", useUnmergedTree = true).assertTextEquals("5h")
        composeRule.onNodeWithTag("minimal_reset_five-hour", useUnmergedTree = true).assertTextEquals("剩 2h13m")
        composeRule.onNodeWithTag("minimal_label_weekly", useUnmergedTree = true).assertTextEquals("周")
        composeRule.onNodeWithTag("minimal_reset_weekly", useUnmergedTree = true).assertTextEquals("剩 4d02h")
        composeRule.onNodeWithTag("minimal_bar_five-hour", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("minimal_bar_weekly", useUnmergedTree = true).assertExists()
        // 每列宽 52dp、列距 10dp、进度条 52×5dp 等长。
        val colA = bounds("minimal_column_five-hour", cardTag)
        val colB = bounds("minimal_column_weekly", cardTag)
        assertEquals(52f, width(colA), 0.5f)
        assertEquals(52f, width(colB), 0.5f)
        assertEquals(10f, colB.left.value - colA.right.value, 0.6f)
        val bars = listOf("five-hour", "weekly").map { id ->
            val bar = bounds("minimal_bar_$id", cardTag)
            assertEquals("进度条 $id 宽应为 52dp", 52f, width(bar), 0.5f)
            assertEquals("进度条 $id 高应为 5dp", 5f, height(bar), 0.5f)
            // 进度条直接复用简洁 / 完整档同一分段刻度条节点。
            val shared = nodeUnder("minimal_bar_$id", "usage_segment_meter")
            assertEquals(52f, width(shared.getUnclippedBoundsInRoot()), 0.5f)
            assertEquals(5f, height(shared.getUnclippedBoundsInRoot()), 0.5f)
            bar
        }
        // 同一卡多列的刻度条必须上下对齐（列顶对齐，而不是随字形行高中心漂移）。
        assertEquals("多列刻度条应在同一水平线", bars[0].top.value, bars[1].top.value, 0.5f)

        // TalkBack：卡片总述含别名、供应商、状态、各周期百分比与倒计时。
        composeRule.onNodeWithTag(cardTag)
            .assertContentDescriptionContains(
                "主账号，智谱 GLM，正常，5h 68%，剩 2h13m，周 12%，剩 4d02h",
                substring = true,
            )
        assertEquals(
            2,
            composeRule.onAllNodesWithTag("usage_segment_meter", useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
        assertEquals(
            1,
            composeRule.onAllNodesWithContentDescription("5h 68%", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
        val mergedCard = composeRule.onNodeWithTag(cardTag).fetchSemanticsNode()
        val mergedTexts = if (mergedCard.config.contains(SemanticsProperties.Text)) {
            mergedCard.config[SemanticsProperties.Text]
        } else {
            emptyList()
        }
        assertTrue("合并节点不应携带重复子文本：$mergedTexts", mergedTexts.isEmpty())
        val mergedDescriptions = mergedCard.config[SemanticsProperties.ContentDescription]
        assertEquals("合并节点只应有卡片总述一条描述", 1, mergedDescriptions.size)
        assertTrue(mergedDescriptions.single().contains("5h 68%"))

        // 点 logo = 刷新该凭证，不再打开官网；卡片其余区域进入详情。
        composeRule.onNodeWithTag("minimal_logo_${credential.id}")
            .assertContentDescriptionContains("刷新 主账号")
            .performClick()
        assertEquals(credential.id, refreshed)
        assertTrue("点 logo 不应再打开供应商官网", uriHandler.opened.isEmpty())
        assertEquals(null, opened)
        composeRule.onNodeWithTag(cardTag).performClick()
        assertEquals(credential.id, opened)
    }

    @Test
    fun `logo click refreshes each credential and never resolves website url`() {
        val uriHandler = RecordingUriHandler()
        val custom = credential("GLM 自定义", ProviderId.Glm, website = "https://custom.example.com/console")
        val noWebsite = credential("自建 New API", ProviderId.NewAPI)
        val invalidWebsite = credential("非法官网", ProviderId.Glm, website = "javascript:alert(1)")
        val cards = listOf(
            card(custom, listOf(balance("10.00"))),
            card(noWebsite, listOf(balance("10.00"))),
            card(invalidWebsite, listOf(balance("10.00"))),
        )
        var openedId: UUID? = null
        val refreshedIds = mutableListOf<UUID>()
        renderMinimal(
            cards,
            uriHandler = uriHandler,
            onOpen = { openedId = it },
            onRefresh = { refreshedIds += it },
        )

        listOf(custom, noWebsite, invalidWebsite).forEach { credential ->
            composeRule.onNodeWithTag("minimal_logo_${credential.id}").performClick()
        }
        assertEquals(listOf(custom.id, noWebsite.id, invalidWebsite.id), refreshedIds)
        assertTrue("logo 不再解析 websiteURL 或默认控制台", uriHandler.opened.isEmpty())
        assertEquals(null, openedId)
        // 任何凭证都不再出现「打开官网」语义。
        assertEquals(
            0,
            composeRule.onAllNodesWithContentDescription("打开", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
    }

    @Test
    fun `loading shows logo ring progress disables retry and skeleton when no cache`() {
        val withCache = credential("刷新中", ProviderId.Glm)
        val noCache = credential("加载中", ProviderId.Routin)
        val refreshes = mutableListOf<UUID>()
        renderMinimal(
            listOf(
                card(
                    withCache,
                    metrics = listOf(progress("five-hour", "5 小时用量", 68.0, endInMinutes(60))),
                    status = RefreshStatus.Loading,
                ),
                card(
                    noCache,
                    metrics = emptyList(),
                    status = RefreshStatus.Loading,
                    hasSnapshot = false,
                ),
            ),
            onRefresh = { refreshes += it },
        )

        listOf(withCache, noCache).forEach { credential ->
            val cardTag = "credential_card_${credential.id}"
            composeRule.onNodeWithTag("minimal_logo_spinner_${credential.id}", useUnmergedTree = true)
                .assertExists()
            val avatar = bounds("credential_avatar_${credential.id}", cardTag)
            val spinner = bounds("minimal_logo_spinner_${credential.id}", cardTag)
            // M-1：28dp 环直接挂在 44×52dp logo 触控容器下，不再被 24dp 头像盒钳制。
            assertEquals("刷新环宽应为 28dp", 28f, width(spinner), 0.5f)
            assertEquals("刷新环高应为 28dp", 28f, height(spinner), 0.5f)
            assertEquals(
                "刷新环应与 24dp 头像同心",
                (avatar.left.value + avatar.right.value) / 2f,
                (spinner.left.value + spinner.right.value) / 2f,
                0.6f,
            )
            assertEquals(
                "刷新环应与 24dp 头像同高",
                centerY(avatar),
                centerY(spinner),
                0.6f,
            )
            composeRule.onNodeWithTag("minimal_logo_${credential.id}")
                .assertContentDescriptionContains("正在刷新 ${credential.name}")
                .assertIsNotEnabled()
                .performClick()
            assertEquals(
                "28dp 外圈不应撑开卡片最小高度",
                52f,
                height(bounds(cardTag)),
                1f,
            )
        }
        composeRule.onNodeWithTag("minimal_card_skeleton", useUnmergedTree = true).assertExists()
        listOf(withCache, noCache).forEach { credential ->
            val description = cardDescriptionText("credential_card_${credential.id}")
            assertTrue(
                "加载态总述应说明正在刷新：$description",
                description.contains("正在刷新，请稍候"),
            )
            assertFalse(
                "加载态总述不应提示点 logo 刷新：$description",
                description.contains("点 logo 刷新"),
            )
        }
        composeRule.onNodeWithTag("credential_card_${noCache.id}")
            .assertContentDescriptionContains("刷新中", substring = true)
        assertEquals("加载中 logo 不应触发刷新", 0, refreshes.size)
    }

    @Test
    fun `failure shows red badge logo retries while card click opens detail`() {
        val uriHandler = RecordingUriHandler()
        val credential = credential("失败账号", ProviderId.Glm, website = "https://custom.example.com")
        val retries = mutableListOf<UUID>()
        val opened = mutableListOf<UUID>()
        val failed = card(
            credential,
            metrics = listOf(
                progress("five-hour", "5 小时用量", 42.0, endInMinutes(2 * 60 + 13)),
            ),
            status = RefreshStatus.Failed,
            error = AppError.Authentication("凭证无效"),
            isStale = true,
        )
        renderMinimal(
            listOf(failed),
            uriHandler = uriHandler,
            onOpen = { opened += it },
            onRefresh = { retries += it },
        )

        composeRule.onNodeWithTag("minimal_logo_failure_badge_${credential.id}", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithTag("credential_card_${credential.id}")
            .assertContentDescriptionContains("更新失败", substring = true)
        val failedDescription = cardDescriptionText("credential_card_${credential.id}")
        assertTrue(
            "失败态总述应提示点 logo 重试：$failedDescription",
            failedDescription.contains("点 logo 重试"),
        )
        assertFalse(
            "失败态总述不应提示点 logo 刷新：$failedDescription",
            failedDescription.contains("点 logo 刷新"),
        )
        // 失败红点：点 logo 重试（走既有刷新规则），不打开官网也不弹独立失败框。
        composeRule.onNodeWithTag("minimal_logo_${credential.id}")
            .assertContentDescriptionContains("刷新失败，点按重试 失败账号")
            .performClick()
        assertEquals(listOf(credential.id), retries)
        assertTrue(uriHandler.opened.isEmpty())
        assertEquals(0, composeRule.onAllNodesWithText("刷新失败", useUnmergedTree = true).fetchSemanticsNodes().size)
        // 失败详情仍可经点击卡片进入详情查看。
        composeRule.onNodeWithTag("credential_card_${credential.id}").performClick()
        assertEquals(listOf(credential.id), opened)
    }

    @Test
    fun `minimal failed card click into detail shows concrete failure reason`() {
        val credential = credential("极简失败账号", ProviderId.Glm)
        val failed = card(
            credential,
            metrics = listOf(
                progress("five-hour", "5 小时用量", 42.0, endInMinutes(2 * 60 + 13)),
            ),
            status = RefreshStatus.Failed,
            error = AppError.Authentication("凭证无效"),
            isStale = true,
        )
        var showDetail by mutableStateOf(false)
        composeRule.setContent {
            MyTokenTheme {
                MyTokenAdaptiveContent(maxWidth = 1440.dp) {
                    if (showDetail) {
                        CredentialDetailScreen(
                            card = failed,
                            onBack = { showDetail = false },
                            onRefresh = {},
                            onEdit = {},
                            onDelete = {},
                        )
                    } else {
                        CredentialUsageCard(
                            card = failed,
                            usageCardDensity = UsageCardDensity.MINIMAL,
                            onOpen = { showDetail = true },
                            onRefresh = {},
                            onRetry = {},
                        )
                    }
                }
            }
        }
        composeRule.onNodeWithTag("credential_card_${credential.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("detail_failure_reason", useUnmergedTree = true)
            .assertExists()
            .assertTextEquals("失败原因：凭证无效")
    }

    @Test
    fun `disabled credential and disabled status disable logo refresh`() {
        val disabledCredential = credential("停用账号", ProviderId.Glm, isEnabled = false)
        val disabledStatus = credential("自动暂停", ProviderId.Routin)
        val refreshes = mutableListOf<UUID>()
        renderMinimal(
            listOf(
                card(
                    disabledCredential,
                    listOf(progress("five-hour", "5 小时用量", 20.0, endInMinutes(60))),
                ),
                card(
                    disabledStatus,
                    metrics = emptyList(),
                    status = RefreshStatus.Disabled,
                    hasSnapshot = false,
                ),
            ),
            onRefresh = { refreshes += it },
        )
        composeRule.onNodeWithTag("minimal_logo_${disabledCredential.id}")
            .assertContentDescriptionContains("刷新 停用账号，已停用")
            .assertIsNotEnabled()
            .performClick()
        composeRule.onNodeWithTag("minimal_logo_${disabledStatus.id}")
            .assertContentDescriptionContains("刷新 自动暂停，已停用")
            .assertIsNotEnabled()
            .performClick()
        assertEquals(0, refreshes.size)
        listOf(disabledCredential, disabledStatus).forEach { credential ->
            val description = cardDescriptionText("credential_card_${credential.id}")
            assertTrue(
                "停用态总述应说明 logo 已停用：$description",
                description.contains("logo 已停用"),
            )
            assertFalse(
                "停用态总述不应提示点 logo 刷新：$description",
                description.contains("点 logo 刷新"),
            )
        }
        composeRule.onNodeWithTag("credential_card_${disabledStatus.id}")
            .assertContentDescriptionContains("已停用", substring = true)
    }

    @Test
    fun `empty ready card shows no data text right aligned and talkback description`() {
        val credential = credential("空态账号", ProviderId.Glm)
        val item = card(
            credential,
            metrics = emptyList(),
            status = RefreshStatus.Ready,
            hasSnapshot = false,
        )
        renderMinimal(listOf(item))
        val cardTag = "credential_card_${credential.id}"
        composeRule.onNodeWithTag("minimal_status_text", useUnmergedTree = true)
            .assertTextEquals("暂无用量数据")
        assertEquals(
            "空态文案右对齐到 14dp 右边距",
            14f,
            bounds(cardTag).right.value - bounds("minimal_status_text", cardTag).right.value,
            0.6f,
        )
        composeRule.onNodeWithTag(cardTag)
            .assertContentDescriptionContains("空态账号，智谱 GLM，暂无用量数据", substring = true)
        assertEquals(
            0,
            composeRule.onAllNodesWithContentDescription("正常", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
        val mergedCard = composeRule.onNodeWithTag(cardTag).fetchSemanticsNode()
        val mergedTexts = if (mergedCard.config.contains(SemanticsProperties.Text)) {
            mergedCard.config[SemanticsProperties.Text]
        } else {
            emptyList()
        }
        assertTrue("空态合并节点不应重复子文本：$mergedTexts", mergedTexts.isEmpty())
    }

    @Test
    fun `missing values render dash and no data in talkback description`() {
        val valueNull = credential("NewAPI 空值", ProviderId.NewAPI)
        val progressNull = credential("GLM 空进度", ProviderId.Glm)
        renderMinimal(
            listOf(
                card(
                    valueNull,
                    metrics = listOf(
                        UsageMetric(
                            id = "today-token",
                            label = "今日 Token",
                            value = null,
                            unit = UsageMetricUnit.Token,
                            presentation = UsageMetricPresentation.Value,
                            semantic = UsageMetricSemantic.Value,
                            healthState = UsageMetricHealthState.Normal,
                        ),
                    ),
                ),
                card(
                    progressNull,
                    metrics = listOf(
                        UsageMetric(
                            id = "five-hour",
                            label = "5 小时用量",
                            used = null,
                            limit = BigDecimal(100),
                            remaining = null,
                            unit = UsageMetricUnit.Token,
                            presentation = UsageMetricPresentation.Progress,
                            semantic = UsageMetricSemantic.UsedQuota,
                            healthState = UsageMetricHealthState.Normal,
                        ),
                    ),
                ),
            ),
        )
        composeRule.onNodeWithTag("minimal_value_today-token", useUnmergedTree = true)
            .assertTextEquals("-")
        composeRule.onNodeWithTag("credential_card_${valueNull.id}")
            .assertContentDescriptionContains("今日 暂无数据", substring = true)
        composeRule.onNodeWithTag("credential_card_${progressNull.id}")
            .assertContentDescriptionContains("5h 暂无数据", substring = true)
    }

    @Test
    fun `failure without cache shows status text and stale reads as refresh pending`() {
        val failedCredential = credential("无缓存失败", ProviderId.Routin)
        val staleCredential = credential("待刷新账号", ProviderId.Glm)
        renderMinimal(
            listOf(
                card(
                    failedCredential,
                    metrics = emptyList(),
                    status = RefreshStatus.Failed,
                    error = AppError.Network("网络错误"),
                    hasSnapshot = false,
                ),
                card(
                    staleCredential,
                    metrics = listOf(progress("five-hour", "5 小时用量", 42.0, endInMinutes(60))),
                    isStale = true,
                ),
            ),
        )
        composeRule.onAllNodesWithTag("minimal_status_text", useUnmergedTree = true).onFirst()
            .assertTextEquals("更新失败")
        composeRule.onNodeWithTag("credential_card_${failedCredential.id}")
            .assertContentDescriptionContains("更新失败", substring = true)
        composeRule.onNodeWithTag("credential_card_${staleCredential.id}")
            .assertContentDescriptionContains("待刷新", substring = true)
    }

    @Test
    fun `warning metric reads as approaching limit in card description`() {
        val credential = credential("告警账号", ProviderId.Glm)
        renderMinimal(
            listOf(
                card(
                    credential,
                    metrics = listOf(
                        progress(
                            "five-hour",
                            "5 小时用量",
                            86.0,
                            endInMinutes(60),
                            health = UsageMetricHealthState.Warning,
                        ),
                    ),
                ),
            ),
        )
        composeRule.onNodeWithTag("credential_card_${credential.id}")
            .assertContentDescriptionContains("接近上限", substring = true)
            .assertContentDescriptionContains("5h 86%", substring = true)
    }

    @Test
    fun `balance variant shows large amount composition and points unit right aligned`() {
        val deepSeek = credential("DeepSeek 主账号", ProviderId.DeepSeek)
        val miniMax = credential("MiniMax 按量", ProviderId.MiniMax)
        val grsai = credential("Grsai", ProviderId.Grsai)
        renderMinimal(
            listOf(
                card(
                    deepSeek,
                    metrics = listOf(
                        balance("12.40"),
                        currencyValue("toppedUpBalance", "充值余额", "10.00"),
                        currencyValue("grantedBalance", "赠金余额", "2.40"),
                    ),
                ),
                card(
                    miniMax,
                    metrics = listOf(
                        balance("12.40"),
                        currencyValue("cashBalance", "现金余额", "100.00"),
                        currencyValue("voucherBalance", "代金券", "28.40"),
                    ),
                ),
                card(
                    grsai,
                    metrics = listOf(
                        balance("3800", currency = "积分", label = "剩余积分"),
                        currencyValue("key-remaining", "本 Key 剩余积分", "1200", currency = "积分"),
                    ),
                ),
            ),
        )

        val deepSeekBounds = bounds("credential_card_${deepSeek.id}")
        assertTrue("余额型卡高度应 ≥52dp，实际 ${height(deepSeekBounds)}", height(deepSeekBounds) in 51f..80f)
        // 余额型不渲染进度列。
        composeRule.onNodeWithTag("minimal_usage_columns", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(
            3,
            composeRule.onAllNodesWithTag("minimal_balance_row", useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
        composeRule.onAllNodesWithTag("minimal_balance_amount", useUnmergedTree = true).onFirst()
            .assertTextEquals("¥12.40")
        composeRule.onAllNodesWithTag("minimal_balance_composition", useUnmergedTree = true).onFirst()
            .assertTextEquals("充值 ¥10.00 / 赠金 ¥2.40")
        composeRule.onAllNodesWithTag("minimal_balance_composition", useUnmergedTree = true)[1]
            .assertTextEquals("现金 ¥100.00 / 代金券 ¥28.40")
        // 积分：紧凑 k/M/B + 可见「积分」单位，TalkBack 读精确千分位。
        composeRule.onAllNodesWithTag("minimal_balance_amount", useUnmergedTree = true)[2]
            .assertTextEquals("3.8k 积分")
            .assertContentDescriptionContains("3,800 积分", substring = true)
        composeRule.onNodeWithTag("credential_card_${grsai.id}")
            .assertContentDescriptionContains("余额 3,800 积分", substring = true)
        composeRule.onNodeWithTag("credential_card_${deepSeek.id}")
            .assertContentDescriptionContains("余额 ¥12.40，构成 充值 ¥10.00，赠金 ¥2.40", substring = true)
        // 右侧余额整体右对齐，距卡片右边框 14dp。
        listOf(deepSeek, miniMax, grsai).forEach { credential ->
            val cardTag = "credential_card_${credential.id}"
            val row = bounds("minimal_balance_row", cardTag)
            assertEquals(
                "余额型 ${credential.name} 应右对齐到 14dp",
                14f,
                bounds(cardTag).right.value - row.right.value,
                0.6f,
            )
            // 内容本身（构成小字或纯积分金额）同样贴齐 14dp，而不是只靠容器右对齐。
            val lastTag = if (credential == grsai) {
                "minimal_balance_amount"
            } else {
                "minimal_balance_composition"
            }
            assertEquals(
                "余额型 ${credential.name} 内容应右对齐到 14dp",
                14f,
                bounds(cardTag).right.value - bounds(lastTag, cardTag).right.value,
                0.6f,
            )
        }
        val grsaiMerged = composeRule.onNodeWithTag("credential_card_${grsai.id}").fetchSemanticsNode()
        val grsaiTexts = if (grsaiMerged.config.contains(SemanticsProperties.Text)) {
            grsaiMerged.config[SemanticsProperties.Text]
        } else {
            emptyList()
        }
        assertTrue("Grsai 合并节点不应含可见子文本：$grsaiTexts", grsaiTexts.isEmpty())
        val grsaiDescriptions = grsaiMerged.config[SemanticsProperties.ContentDescription]
        assertEquals("Grsai 合并节点只应有一条总述", 1, grsaiDescriptions.size)
        assertTrue(grsaiDescriptions.single().contains("余额 3,800 积分"))
        assertFalse(grsaiDescriptions.single().contains("3.8k 积分"))
    }

    @Test
    fun `aggregate provider renders only period columns without row end balance`() {
        val openDesign = credential("OpenDesign 主账号", ProviderId.OpenDesign)
        renderMinimal(
            listOf(
                card(
                    openDesign,
                    metrics = listOf(
                        progress("five-hour", "5 小时用量", 2.0, endInMinutes(1 * 60 + 58)),
                        progress("weekly", "每周用量", 7.0, endInDaysHours(6, 11)),
                        balance("1.20", currency = "USD", label = "可用余额"),
                    ),
                ),
            ),
        )
        composeRule.onNodeWithTag("minimal_usage_columns", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("minimal_label_five-hour", useUnmergedTree = true).assertTextEquals("5h")
        composeRule.onNodeWithTag("minimal_label_weekly", useUnmergedTree = true).assertTextEquals("周")
        composeRule.onNodeWithTag("minimal_reset_five-hour", useUnmergedTree = true).assertTextEquals("剩 1h58m")
        composeRule.onNodeWithTag("minimal_reset_weekly", useUnmergedTree = true).assertTextEquals("剩 6d11h")
        // 主人确认：OpenDesign 去掉行尾余额，不渲染 tail，也不进总述。
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("minimal_trailing_balance", useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
        assertEquals(
            0,
            composeRule.onAllNodesWithText("$1.20", useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
        val description = composeRule.onNodeWithTag("credential_card_${openDesign.id}")
            .fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        assertFalse("聚合型总述不应包含行尾余额：$description", description.contains("余额"))
        assertFalse(description.contains("$1.20"))
        // 仅两列宽度 52dp，右侧 14dp。
        val cardTag = "credential_card_${openDesign.id}"
        val colA = bounds("minimal_column_five-hour", cardTag)
        val colB = bounds("minimal_column_weekly", cardTag)
        assertEquals(52f, width(colB), 0.5f)
        assertEquals(10f, colB.left.value - colA.right.value, 0.6f)
        assertEquals(14f, bounds(cardTag).right.value - colB.right.value, 0.6f)
    }

    @Test
    fun `minimal card renders in light and dark themes`() {
        val credential = credential("主题账号", ProviderId.Glm)
        val item = card(
            credential,
            metrics = listOf(
                progress("five-hour", "5 小时用量", 68.0, endInMinutes(2 * 60 + 13)),
                progress("weekly", "每周用量", 12.0, endInDaysHours(4, 2)),
            ),
        )
        var dark by mutableStateOf(false)
        composeRule.setContent {
            MyTokenTheme(darkTheme = dark) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    CredentialUsageCard(
                        card = item,
                        usageCardDensity = UsageCardDensity.MINIMAL,
                        onOpen = {},
                        onRefresh = {},
                        onRetry = {},
                    )
                }
            }
        }
        listOf(false, true).forEach { darkTheme ->
            composeRule.runOnIdle { dark = darkTheme }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("credential_card_${credential.id}").assertExists()
            composeRule.onNodeWithTag("minimal_label_five-hour", useUnmergedTree = true)
                .assertTextEquals("5h")
            composeRule.onNodeWithTag("minimal_reset_five-hour", useUnmergedTree = true)
                .assertTextEquals("剩 2h13m")
            composeRule.onNodeWithTag("minimal_bar_five-hour", useUnmergedTree = true).assertExists()
        }
    }

    @Test
    fun `segment meter palette reuses compact full tokens in light and dark and never positiveFill`() {
        data class PaletteSnapshot(
            val actionFill: Int,
            val warningFill: Int,
            val criticalFill: Int,
            val positiveFill: Int,
            val track: Int,
            val normal: UsageSegmentMeterPalette,
            val warning: UsageSegmentMeterPalette,
            val critical: UsageSegmentMeterPalette,
        )
        var light: PaletteSnapshot? = null
        var dark: PaletteSnapshot? = null
        composeRule.setContent {
            MyTokenTheme(darkTheme = false) {
                val colors = MyTokenThemeTokens.colors
                light = PaletteSnapshot(
                    actionFill = colors.actionFill.toArgb(),
                    warningFill = colors.warningFill.toArgb(),
                    criticalFill = colors.criticalFill.toArgb(),
                    positiveFill = colors.positiveFill.toArgb(),
                    track = themeGaugeTickColor().toArgb(),
                    normal = usageSegmentMeterPalette(UsageMetricTone.Normal),
                    warning = usageSegmentMeterPalette(UsageMetricTone.Warning),
                    critical = usageSegmentMeterPalette(UsageMetricTone.Critical),
                )
            }
            MyTokenTheme(darkTheme = true) {
                val colors = MyTokenThemeTokens.colors
                dark = PaletteSnapshot(
                    actionFill = colors.actionFill.toArgb(),
                    warningFill = colors.warningFill.toArgb(),
                    criticalFill = colors.criticalFill.toArgb(),
                    positiveFill = colors.positiveFill.toArgb(),
                    track = themeGaugeTickColor().toArgb(),
                    normal = usageSegmentMeterPalette(UsageMetricTone.Normal),
                    warning = usageSegmentMeterPalette(UsageMetricTone.Warning),
                    critical = usageSegmentMeterPalette(UsageMetricTone.Critical),
                )
            }
        }
        listOf("light" to light!!, "dark" to dark!!).forEach { (label, snapshot) ->
            assertEquals("$label 正常刻度用主题 accent", snapshot.actionFill, snapshot.normal.lit.toArgb())
            assertEquals("$label 告警刻度用 warningFill", snapshot.warningFill, snapshot.warning.lit.toArgb())
            assertEquals("$label 超限刻度用 criticalFill", snapshot.criticalFill, snapshot.critical.lit.toArgb())
            assertEquals("$label 轨道用主题刻度色", snapshot.track, snapshot.normal.track.toArgb())
            assertEquals("$label 轨道用主题刻度色", snapshot.track, snapshot.warning.track.toArgb())
            assertEquals("$label 轨道用主题刻度色", snapshot.track, snapshot.critical.track.toArgb())
            assertTrue(
                "$label 极简刻度不再用绿色 positiveFill",
                snapshot.normal.lit.toArgb() != snapshot.positiveFill,
            )
        }
        // 浅 / 深色轨道与点亮色来自主题 token，而不是写死色值。
        assertTrue(light!!.normal.track.toArgb() != dark!!.normal.track.toArgb())
        assertTrue(light!!.warning.lit.toArgb() != dark!!.warning.lit.toArgb())

        val viewSource = sourceText("MinimalUsageCardView.kt")
        val meterSource = sourceText("UsageSegmentMeter.kt")
        assertTrue("极简卡复用共享 UsageSegmentMeter", viewSource.contains("UsageSegmentMeter("))
        assertFalse("极简卡不再使用 positiveFill", viewSource.contains("positiveFill"))
        assertTrue("共享配色解析函数", meterSource.contains("fun usageSegmentMeterPalette("))
        assertTrue("简洁/完整默认参数保持不变", meterSource.contains("framed: Boolean = true"))
        assertTrue("12 段刻度共用", meterSource.contains("SegmentCells = 12"))
    }

    @Test
    fun `card style contract corners 16dp shared meter and no legacy refresh`() {
        assertEquals(16.dp, MinimalUsageCardMetrics.cardCornerRadius)
        assertEquals(52.dp, MinimalUsageCardMetrics.cardMinHeight)
        assertEquals(0.dp, MinimalUsageCardMetrics.cardStartPadding)
        assertEquals(2.dp, MinimalUsageCardMetrics.logoContentOffset)
        assertEquals(44.dp, MinimalUsageCardMetrics.logoButtonWidth)
        assertEquals(14.dp, MinimalUsageCardMetrics.cardEndPadding)
        assertEquals(52.dp, MinimalUsageCardMetrics.columnWidth)
        assertEquals(10.dp, MinimalUsageCardMetrics.columnSpacing)
        assertEquals(4.dp, MinimalUsageCardMetrics.columnSpacingDense)
        assertEquals(10.dp, MinimalUsageCardMetrics.leftRightGap)
        assertEquals(8.dp, MinimalUsageCardMetrics.leftRightGapDense)
        assertEquals(28.dp, MinimalUsageCardMetrics.logoSpinnerSize)
        assertEquals(5.dp, MinimalUsageCardMetrics.barHeight)
        val viewSource = sourceText("MinimalUsageCardView.kt")
        assertTrue(viewSource.contains("RoundedCornerShape(MinimalUsageCardMetrics.cardCornerRadius)"))
        assertFalse("不再有独立刷新按钮", viewSource.contains("credential_refresh_"))
        assertFalse("不再用独立刷新图标", viewSource.contains("Icons.Filled.Refresh"))
        assertFalse("不再有官网跳转", viewSource.contains("LocalUriHandler"))
        assertFalse("不再渲染行尾余额", viewSource.contains("MinimalTrailingBalance"))
        assertTrue("刻度条与简洁/完整同一实现", viewSource.contains("UsageSegmentMeter("))
        assertTrue("极简刻度无框样式参数", viewSource.contains("framed = false"))
        val presentationSource = sourceText("MinimalUsageCardPresentation.kt")
        assertFalse("旧官网 URL 解析已移除", presentationSource.contains("logoDestination"))
        assertFalse("旧 logoAction 已移除", presentationSource.contains("logoAction"))
        assertTrue("点 logo 为刷新语义", presentationSource.contains("fun logoRefreshDescription("))
    }

    @Test
    @Config(qualifiers = "w411dp-h900dp")
    fun `411dp alias shows naturally in at most two lines without truncating short names`() {
        val glm = credential("GLM 主账号", ProviderId.Glm)
        val openDesign = credential("OpenDesign 主账号", ProviderId.OpenDesign)
        val volcengine = credential("火山方舟 主账号", ProviderId.Volcengine)
        val deepSeek = credential("DeepSeek 主账号", ProviderId.DeepSeek)
        renderMinimal(
            listOf(
                card(
                    glm,
                    listOf(
                        progress("five-hour", "5 小时用量", 68.0, endInMinutes(2 * 60 + 13)),
                        progress("weekly", "每周用量", 12.0, endInDaysHours(4, 2)),
                    ),
                ),
                card(
                    openDesign,
                    listOf(
                        progress("five-hour", "5 小时用量", 2.0, endInMinutes(1 * 60 + 58)),
                        progress("weekly", "每周用量", 7.0, endInDaysHours(6, 11)),
                        balance("1.20", currency = "USD"),
                    ),
                ),
                card(
                    volcengine,
                    listOf(
                        progress("fiveHour", "近 5 小时", 45.0, endInMinutes(60)),
                        progress("weekly", "周", 60.0, endInDaysHours(2, 0)),
                        progress("monthly", "月", 30.0, endInDaysHours(18, 0)),
                    ),
                ),
                card(
                    deepSeek,
                    listOf(
                        balance("12.40"),
                        currencyValue("toppedUpBalance", "充值余额", "10.00"),
                        currencyValue("grantedBalance", "赠金余额", "2.40"),
                    ),
                ),
            ),
        )
        assertCardContained(glm.id, columnIds = listOf("five-hour", "weekly"))
        assertCardContained(openDesign.id, columnIds = listOf("five-hour", "weekly"))
        assertCardContained(volcengine.id, columnIds = listOf("fiveHour", "weekly", "monthly"))
        assertCardContained(deepSeek.id, columnIds = emptyList())
        listOf(glm, openDesign, volcengine, deepSeek).forEach { credential ->
            assertAliasRule(credential.id, minVisible = minOf(8, credential.name.length))
            val layout = textLayouts("credential_name_${credential.id}").single()
            val visible = visibleCharCount(credential.id)
            // 411dp 下四个代表性名称都完整显示；DeepSeek 主账号必须单行，不再「主账 / 号」。
            assertEquals(
                "411dp 别名 ${credential.name} 应单行显示，实际 ${aliasLineTexts(credential.id)}",
                1,
                layout.lineCount,
            )
            assertEquals(
                "411dp 别名 ${credential.name} 应完整显示，实际行=${aliasLineTexts(credential.id)}",
                nonWhitespaceLength(credential.name),
                visibleNonWhitespaceCount(credential.id),
            )
            assertNoOrphanLine(credential.id)
            assertAliasWordBoundaries(credential.id)
            assertNoVisualOverflow("credential_name_${credential.id}")
        }
        // 列宽 / 间距 / 右对齐与别名→右区最小间距 10dp。
        assertColumnGeometry(glm.id, columnIds = listOf("five-hour", "weekly"), spacingDp = 10f)
        assertColumnGeometry(openDesign.id, columnIds = listOf("five-hour", "weekly"), spacingDp = 10f)
        assertColumnGeometry(
            volcengine.id,
            columnIds = listOf("fiveHour", "weekly", "monthly"),
            spacingDp = 10f,
        )
        assertAliasGapAtLeast(glm.id, rightTag = "minimal_column_five-hour", minGapDp = 10f)
        assertAliasGapAtLeast(openDesign.id, rightTag = "minimal_column_five-hour", minGapDp = 10f)
        assertAliasGapAtLeast(volcengine.id, rightTag = "minimal_column_fiveHour", minGapDp = 10f)
        assertAliasGapAtLeast(deepSeek.id, rightTag = "minimal_balance_row", minGapDp = 10f)
        assertNoVisualOverflow("minimal_balance_composition", "credential_card_${deepSeek.id}")
        // 411dp 余额仍保持大字 + 构成同一行右对齐，不靠压缩别名换空间。
        val deepSeekCard = bounds("credential_card_${deepSeek.id}")
        assertEquals(
            14f,
            deepSeekCard.right.value - bounds("minimal_balance_row", "credential_card_${deepSeek.id}").right.value,
            0.6f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h1200dp")
    fun `360dp narrow screen keeps columns inside card without overlap or clipping`() {
        val glm = credential("GLM 主账号", ProviderId.Glm)
        val volcengine = credential("火山方舟 主账号", ProviderId.Volcengine)
        val newApi = credential("New API 一百零八层代理超长名称账号", ProviderId.NewAPI)
        val miniMax = credential("MiniMax 按量账号", ProviderId.MiniMax)
        val openDesign = credential("OpenDesign 主账号", ProviderId.OpenDesign)
        renderMinimal(
            listOf(
                card(
                    glm,
                    metrics = listOf(
                        progress("five-hour", "5 小时用量", 68.0, endInMinutes(2 * 60 + 13)),
                        progress("weekly", "每周用量", 12.0, endInDaysHours(4, 2)),
                    ),
                ),
                card(
                    volcengine,
                    metrics = listOf(
                        progress("fiveHour", "近 5 小时", 45.0, endInMinutes(60)),
                        progress("weekly", "周", 60.0, endInDaysHours(2, 0)),
                        progress("monthly", "月", 30.0, endInDaysHours(18, 0)),
                    ),
                ),
                card(
                    newApi,
                    metrics = listOf(
                        tokenValue("today-token", "今日 Token", "1234567"),
                        tokenValue("one-day-token", "近 24 小时 Token", "2500"),
                        tokenValue("seven-day-token", "近 7 天 Token", "12000000"),
                        tokenValue("thirty-day-token", "近 30 天 Token", "999"),
                    ),
                ),
                card(
                    miniMax,
                    metrics = listOf(
                        balance("12.40"),
                        currencyValue("cashBalance", "现金余额", "100.00"),
                        currencyValue("voucherBalance", "代金券", "28.40"),
                    ),
                ),
                card(
                    openDesign,
                    metrics = listOf(
                        progress("five-hour", "5 小时用量", 2.0, endInMinutes(1 * 60 + 58)),
                        progress("weekly", "每周用量", 7.0, endInDaysHours(6, 11)),
                        balance("1.20", currency = "USD"),
                    ),
                ),
            ),
        )

        assertCardContained(glm.id, columnIds = listOf("five-hour", "weekly"))
        assertTrue(hasTextTag("minimal_reset_five-hour", "credential_card_${glm.id}"))
        assertCardContained(volcengine.id, columnIds = listOf("fiveHour", "weekly", "monthly"))
        // 360dp 标准字体下 3 列的周期标签与倒计时都应保留。
        listOf("fiveHour", "weekly", "monthly").forEach { id ->
            assertTrue(
                "360dp 3 列应保留倒计时 $id",
                hasTextTag("minimal_reset_$id", "credential_card_${volcengine.id}"),
            )
        }
        assertCardContained(newApi.id, columnIds = listOf("today-token", "one-day-token", "seven-day-token", "thirty-day-token"))
        assertCardContained(openDesign.id, columnIds = listOf("five-hour", "weekly"))
        val newApiColumns = listOf("today-token", "one-day-token", "seven-day-token", "thirty-day-token")
        assertColumnGeometry(glm.id, columnIds = listOf("five-hour", "weekly"), spacingDp = 10f)
        assertColumnGeometry(
            volcengine.id,
            columnIds = listOf("fiveHour", "weekly", "monthly"),
            spacingDp = 10f,
        )
        assertColumnGeometry(
            newApi.id,
            columnIds = newApiColumns,
            spacingDp = 4f,
            expectedColumnWidthDp = 46f,
        )
        assertColumnGeometry(openDesign.id, columnIds = listOf("five-hour", "weekly"), spacingDp = 10f)
        assertAliasGapAtLeast(glm.id, rightTag = "minimal_column_five-hour", minGapDp = 10f)
        assertAliasGapAtLeast(volcengine.id, rightTag = "minimal_column_fiveHour", minGapDp = 10f)
        assertAliasGapAtLeast(newApi.id, rightTag = "minimal_column_today-token", minGapDp = 8f)
        assertAliasGapAtLeast(openDesign.id, rightTag = "minimal_column_five-hour", minGapDp = 10f)
        assertAliasGapAtLeast(miniMax.id, rightTag = "minimal_balance_row", minGapDp = 10f)
        // 窄屏别名允许折两行：整词不拆、不孤字；混合名保留 ≥3 个汉字，纯中文 ≥6 字。
        listOf(glm, volcengine, newApi, miniMax, openDesign).forEach { credential ->
            assertAliasRule(credential.id, minVisible = 3)
            assertNoOrphanLine(credential.id)
            assertAliasWordBoundaries(credential.id)
        }
        assertTrue(
            "360dp 4 列混合别名应保留 ≥3 个全角汉字，实际行=${aliasLineTexts(newApi.id)}",
            visibleCjkCount(newApi.id) >= 3,
        )
        assertAliasRule(openDesign.id, minVisible = 6)
        assertTrue(
            "360dp 2 列 OpenDesign 常见别名可见汉字应 ≥3，实际行=${aliasLineTexts(openDesign.id)}",
            visibleCjkCount(openDesign.id) >= 3,
        )
        listOf(glm, volcengine).forEach { credential ->
            assertTrue(
                "360dp 常见别名 ${credential.name} 可见汉字应充足",
                visibleCjkCount(credential.id) >= 3,
            )
        }
        // 2/3 列及常见名称完整显示：火山方舟 无「主账 / 号」孤字。
        listOf(glm, volcengine, miniMax, openDesign).forEach { credential ->
            assertEquals(
                "360dp 别名 ${credential.name} 应完整显示，实际行=${aliasLineTexts(credential.id)}",
                nonWhitespaceLength(credential.name),
                visibleNonWhitespaceCount(credential.id),
            )
        }
        assertAliasRule(volcengine.id, minVisible = volcengine.name.length)
        assertNoVisualOverflow("credential_name_${volcengine.id}")

        val miniMaxCard = bounds("credential_card_${miniMax.id}")
        assertTrue("窄屏别名不挤出卡片", bounds("credential_name_${miniMax.id}").right.value <= miniMaxCard.right.value + 1f)
        composeRule.onNodeWithTag("minimal_balance_amount", useUnmergedTree = true).assertTextEquals("¥12.40")
        composeRule.onNodeWithTag("minimal_balance_composition", useUnmergedTree = true).assertExists()
        assertNoVisualOverflow("minimal_balance_composition")
        assertInside(bounds("minimal_balance_amount"), miniMaxCard, "余额大字")
        assertInside(bounds("minimal_balance_composition"), miniMaxCard, "余额构成")
    }

    @Test
    @Config(qualifiers = "w360dp-h1800dp")
    fun `360dp large font scale keeps minimal cards contained without clipping`() {
        val glm = credential("GLM 主账号", ProviderId.Glm)
        val volcengine = credential("火山方舟 主账号", ProviderId.Volcengine)
        val newApi = credential("New API 超长名称账号", ProviderId.NewAPI)
        val miniMax = credential("MiniMax 按量账号", ProviderId.MiniMax)
        val openDesign = credential("OpenDesign 主账号", ProviderId.OpenDesign)
        val deepSeek = credential("DeepSeek 主账号", ProviderId.DeepSeek)
        val items = listOf(
            card(
                glm,
                metrics = listOf(
                    progress("five-hour", "5 小时用量", 68.0, endInMinutes(2 * 60 + 13)),
                    progress("weekly", "每周用量", 12.0, endInDaysHours(4, 2)),
                ),
            ),
            card(
                volcengine,
                metrics = listOf(
                    progress("fiveHour", "近 5 小时", 45.0, endInMinutes(60)),
                    progress("weekly", "周", 60.0, endInDaysHours(2, 0)),
                    progress("monthly", "月", 30.0, endInDaysHours(18, 0)),
                ),
            ),
            card(
                newApi,
                metrics = listOf(
                    tokenValue("today-token", "今日 Token", "1234567"),
                    tokenValue("one-day-token", "近 24 小时 Token", "2500"),
                    tokenValue("seven-day-token", "近 7 天 Token", "12000000"),
                    tokenValue("thirty-day-token", "近 30 天 Token", "999"),
                ),
            ),
            card(
                miniMax,
                metrics = listOf(
                    balance("12.40"),
                    currencyValue("cashBalance", "现金余额", "100.00"),
                    currencyValue("voucherBalance", "代金券", "28.40"),
                ),
            ),
            card(
                openDesign,
                metrics = listOf(
                    progress("five-hour", "5 小时用量", 2.0, endInMinutes(1 * 60 + 58)),
                    progress("weekly", "每周用量", 7.0, endInDaysHours(6, 11)),
                    balance("1.20", currency = "USD"),
                ),
            ),
            card(
                deepSeek,
                metrics = listOf(
                    balance("12.40"),
                    currencyValue("toppedUpBalance", "充值余额", "10.00"),
                    currencyValue("grantedBalance", "赠金余额", "2.40"),
                ),
            ),
        )
        var fontScale by mutableStateOf(1f)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            MyTokenTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale),
                ) {
                    MyTokenAdaptiveContent(maxWidth = 1440.dp) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items.forEach { item ->
                                CredentialUsageCard(
                                    card = item,
                                    usageCardDensity = UsageCardDensity.MINIMAL,
                                    onOpen = {},
                                    onRefresh = {},
                                    onRetry = {},
                                )
                            }
                        }
                    }
                }
            }
        }

        val columnsByCard = mapOf(
            glm.id to listOf("five-hour", "weekly"),
            volcengine.id to listOf("fiveHour", "weekly", "monthly"),
            newApi.id to listOf("today-token", "one-day-token", "seven-day-token", "thirty-day-token"),
            openDesign.id to listOf("five-hour", "weekly"),
        )
        val countdownCards = listOf(glm, volcengine, openDesign)
        listOf(1.3f, 1.5f).forEach { scale ->
            composeRule.runOnIdle { fontScale = scale }
            composeRule.waitForIdle()
            val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
            listOf(glm, volcengine, newApi, openDesign).forEach { credential ->
                assertCardContained(credential.id, columnIds = columnsByCard.getValue(credential.id))
                assertAliasGapAtLeast(
                    credential.id,
                    rightTag = "minimal_column_${columnsByCard.getValue(credential.id).first()}",
                    minGapDp = if (columnsByCard.getValue(credential.id).size >= 4) 8f else 10f,
                )
            }
            assertCardContained(miniMax.id, columnIds = emptyList())
            assertCardContained(deepSeek.id, columnIds = emptyList())
            assertAliasGapAtLeast(miniMax.id, rightTag = "minimal_balance_row", minGapDp = 10f)
            assertAliasGapAtLeast(deepSeek.id, rightTag = "minimal_balance_row", minGapDp = 10f)

            listOf(glm, volcengine, openDesign, deepSeek).forEach { credential ->
                val cardTag = "credential_card_${credential.id}"
                val cardBounds = bounds(cardTag)
                assertInside(cardBounds, rootBounds, "fontScale=$scale ${credential.name}")
                assertTrue(
                    "fontScale=$scale 卡片高度应 ≥52dp 且不异常，实际 ${height(cardBounds)}",
                    height(cardBounds) in 51f..90f,
                )
            }
            listOf(miniMax, deepSeek).forEach { credential ->
                val cardTag = "credential_card_${credential.id}"
                val cardBounds = bounds(cardTag)
                assertInside(cardBounds, rootBounds, "fontScale=$scale ${credential.name}")
                assertTrue(
                    "fontScale=$scale 余额卡高度不应异常 ${height(cardBounds)}",
                    height(cardBounds) in 51f..160f,
                )
                assertInside(bounds("minimal_balance_amount", cardTag), cardBounds, "fontScale=$scale 余额大字")
                assertInside(
                    bounds("minimal_balance_composition", cardTag),
                    cardBounds,
                    "fontScale=$scale 余额构成",
                )
                assertNoVisualOverflow("minimal_balance_amount", cardTag)
                assertNoVisualOverflow("minimal_balance_composition", cardTag)
            }

            // A1：大字体下按词换行、不拆英文单词、无孤字；混合名 ≥3 个全角汉字（纯中文见单独用例）。
            listOf(glm, volcengine, openDesign, deepSeek, miniMax, newApi).forEach { credential ->
                assertAliasRule(credential.id, minVisible = 3)
                assertAliasInsideCard(
                    credential.id,
                    columnIds = columnsByCard[credential.id].orEmpty(),
                )
                assertNoOrphanLine(credential.id)
                assertAliasWordBoundaries(credential.id)
            }
            assertTrue(
                "fontScale=$scale 4 列混合别名应保留 ≥3 个全角汉字，实际行=${aliasLineTexts(newApi.id)}",
                visibleCjkCount(newApi.id) >= 3,
            )
            assertColumnGeometry(
                newApi.id,
                columnIds = columnsByCard.getValue(newApi.id),
                spacingDp = 4f,
                expectedColumnWidthDp = 46f,
            )
            listOf(glm, volcengine, openDesign, deepSeek, miniMax).forEach { credential ->
                val visible = visibleNonWhitespaceCount(credential.id)
                assertEquals(
                    "fontScale=$scale 别名 ${credential.name} 应完整显示，实际行=${aliasLineTexts(credential.id)}",
                    nonWhitespaceLength(credential.name),
                    visible,
                )
                assertNoVisualOverflow("credential_name_${credential.id}")
            }

            // A2：fontScale 1.3 / 1.5 下所有周期列倒计时都必须存在、非空、不裁切且在两行表头内。
            countdownCards.forEach { credential ->
                val cardTag = "credential_card_${credential.id}"
                val columnIds = columnsByCard.getValue(credential.id)
                val barTops = mutableListOf<Float>()
                columnIds.forEach { id ->
                    val resetTag = "minimal_reset_$id"
                    assertTrue(
                        "fontScale=$scale ${credential.name} 列 $id 倒计时必须存在",
                        hasTextTag(resetTag, cardTag),
                    )
                    val resetNode = nodeInCard(cardTag, resetTag).fetchSemanticsNode()
                    val resetText = resetNode.config[SemanticsProperties.Text]
                        .joinToString("") { it.text }
                    assertTrue(
                        "fontScale=$scale ${credential.name} 列 $id 倒计时不应为空：$resetText",
                        resetText.isNotBlank() && resetText.contains("剩"),
                    )
                    assertNoVisualOverflow(resetTag, cardTag)
                    val label = bounds("minimal_label_$id", cardTag)
                    val reset = bounds(resetTag, cardTag)
                    assertTrue(
                        "fontScale=$scale 倒计时 $resetTag 应在标签下方（两行表头）：label=$label reset=$reset",
                        reset.top.value >= label.bottom.value - 0.5f,
                    )
                    val bar = bounds("minimal_bar_$id", cardTag)
                    assertEquals(52f, width(bar), 0.5f)
                    barTops += bar.top.value
                }
                barTops.zipWithNext().forEach { (a, b) ->
                    assertEquals("fontScale=$scale ${credential.name} 各列刻度条仍应顶对齐", a, b, 0.5f)
                }
            }
            // 触控目标在放大字体下仍达标；logo 点按可刷新。
            val logoBounds = bounds("minimal_logo_${glm.id}")
            assertTrue(width(logoBounds) >= 44f)
            assertTrue(height(logoBounds) >= 44f)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h1200dp")
    fun `360dp four column NewAPI pure Chinese alias at font scale 1_5 keeps six characters readable`() {
        val newApi = credential("长风客栈青云", ProviderId.NewAPI)
        val columns = listOf("today-token", "one-day-token", "seven-day-token", "thirty-day-token")
        renderMinimal(
            listOf(
                card(
                    newApi,
                    metrics = listOf(
                        tokenValue("today-token", "今日 Token", "1234567"),
                        tokenValue("one-day-token", "近 24 小时 Token", "2500"),
                        tokenValue("seven-day-token", "近 7 天 Token", "12000000"),
                        tokenValue("thirty-day-token", "近 30 天 Token", "999"),
                    ),
                ),
            ),
            fontScale = 1.5f,
        )
        val cardTag = "credential_card_${newApi.id}"
        assertCardContained(newApi.id, columnIds = columns)
        assertColumnGeometry(
            newApi.id,
            columnIds = columns,
            spacingDp = 4f,
            expectedColumnWidthDp = 46f,
        )
        assertAliasGapAtLeast(newApi.id, rightTag = "minimal_column_today-token", minGapDp = 8f)
        assertAliasRule(newApi.id, minVisible = 6)
        assertNoOrphanLine(newApi.id)
        assertAliasWordBoundaries(newApi.id)
        assertNoVisualOverflow("credential_name_${newApi.id}")
        assertEquals(
            "纯中文 6 字别名在 360dp 4 列 fontScale 1.5 下应完整可见",
            nonWhitespaceLength(newApi.name),
            visibleNonWhitespaceCount(newApi.id),
        )
        val lines = aliasLineTexts(newApi.id)
        assertEquals("应平衡折为两行 3+3", 2, lines.size)
        lines.forEach { line ->
            val visibleChars = line.trim().length
            assertTrue(
                "纯中文别名每行应 ≥3 个全角字，实际行=$lines",
                visibleChars >= 3,
            )
        }
        val card = bounds(cardTag)
        assertTrue("360dp 极简卡高度应 ≥52dp，实际 ${height(card)}", height(card) in 51f..90f)
        assertTrue(
            "4 列 360dp 下列为 46dp，别名槽仍保留 66dp 可读宽度",
            width(bounds("credential_name_${newApi.id}", cardTag)) >= 64f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h1800dp")
    fun `360dp four column tight aliases keep whole Latin words and Chinese minimums at all font scales`() {
        val deepSeek = credential("DeepSeek", ProviderId.NewAPI)
        val openCode = credential("OpenCode", ProviderId.NewAPI)
        val openDesign = credential("OpenDesign", ProviderId.NewAPI)
        val mixed = credential("New API 超长名称账号", ProviderId.NewAPI)
        val pureChinese = credential("长风客栈青云", ProviderId.NewAPI)
        val columns = listOf("today-token", "one-day-token", "seven-day-token", "thirty-day-token")
        val items = listOf(deepSeek, openCode, openDesign, mixed, pureChinese).map { credential ->
            card(
                credential,
                metrics = listOf(
                    tokenValue("today-token", "今日 Token", "1234567"),
                    tokenValue("one-day-token", "近 24 小时 Token", "2500"),
                    tokenValue("seven-day-token", "近 7 天 Token", "12000000"),
                    tokenValue("thirty-day-token", "近 30 天 Token", "999"),
                ),
            )
        }
        var fontScale by mutableStateOf(1f)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            MyTokenTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale),
                ) {
                    MyTokenAdaptiveContent(maxWidth = 1440.dp) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items.forEach { item ->
                                CredentialUsageCard(
                                    card = item,
                                    usageCardDensity = UsageCardDensity.MINIMAL,
                                    onOpen = {},
                                    onRefresh = {},
                                    onRetry = {},
                                )
                            }
                        }
                    }
                }
            }
        }

        listOf(1f, 1.3f, 1.5f).forEach { scale ->
            composeRule.runOnIdle { fontScale = scale }
            composeRule.waitForIdle()
            val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
            listOf(deepSeek, openCode, openDesign, mixed, pureChinese).forEach { credential ->
                val cardTag = "credential_card_${credential.id}"
                assertCardContained(credential.id, columnIds = columns)
                assertColumnGeometry(
                    credential.id,
                    columnIds = columns,
                    spacingDp = 4f,
                    expectedColumnWidthDp = 46f,
                )
                assertAliasGapAtLeast(
                    credential.id,
                    rightTag = "minimal_column_today-token",
                    minGapDp = 8f,
                )
                assertAliasRule(
                    credential.id,
                    minVisible = if (credential == deepSeek || credential == openCode || credential == openDesign) {
                        credential.name.length
                    } else {
                        6
                    },
                )
                assertAliasInsideCard(credential.id, columnIds = columns)
                assertNoOrphanLine(credential.id)
                assertAliasWordBoundaries(credential.id)
                val cardBounds = bounds(cardTag)
                assertInside(cardBounds, rootBounds, "fontScale=$scale ${credential.name}")
                assertTrue(
                    "fontScale=$scale 4 列卡片高度应保持稳定且不裁切，实际 ${height(cardBounds)}",
                    height(cardBounds) in 51f..140f,
                )
            }
            // 长英文词单行整词完整显示（不拆行），字号/槽位配合后 360dp 4 列仍放得下。
            listOf(deepSeek, openCode, openDesign).forEach { credential ->
                assertNoVisualOverflow("credential_name_${credential.id}")
                assertEquals(
                    "fontScale=$scale 英文别名 ${credential.name} 应单行显示，实际行=${aliasLineTexts(credential.id)}",
                    1,
                    textLayouts("credential_name_${credential.id}").single().lineCount,
                )
                assertEquals(
                    "fontScale=$scale 英文别名 ${credential.name} 应完整显示，实际行=${aliasLineTexts(credential.id)}",
                    nonWhitespaceLength(credential.name),
                    visibleNonWhitespaceCount(credential.id),
                )
            }
            // 混合名至少 3 个全角汉字且 New API 两词完整；纯中文至少 6 字。
            assertTrue(
                "fontScale=$scale 4 列混合别名应保留 ≥3 个全角汉字，实际行=${aliasLineTexts(mixed.id)}",
                visibleCjkCount(mixed.id) >= 3,
            )
            assertTrue(
                "fontScale=$scale 4 列纯中文别名应保留 ≥6 个全角汉字，实际行=${aliasLineTexts(pureChinese.id)}",
                visibleCjkCount(pureChinese.id) >= 6,
            )
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h900dp")
    fun `411dp four column keeps 52dp columns and wide alias slot`() {
        val newApi = credential("New API 超长名称账号", ProviderId.NewAPI)
        val columns = listOf("today-token", "one-day-token", "seven-day-token", "thirty-day-token")
        renderMinimal(
            listOf(
                card(
                    newApi,
                    metrics = listOf(
                        tokenValue("today-token", "今日 Token", "1234567"),
                        tokenValue("one-day-token", "近 24 小时 Token", "2500"),
                        tokenValue("seven-day-token", "近 7 天 Token", "12000000"),
                        tokenValue("thirty-day-token", "近 30 天 Token", "999"),
                    ),
                ),
            ),
        )
        assertCardContained(newApi.id, columnIds = columns)
        assertColumnGeometry(
            newApi.id,
            columnIds = columns,
            spacingDp = 4f,
            expectedColumnWidthDp = 52f,
        )
        assertAliasGapAtLeast(newApi.id, rightTag = "minimal_column_today-token", minGapDp = 8f)
        assertAliasRule(newApi.id, minVisible = 6)
        assertNoOrphanLine(newApi.id)
        assertAliasWordBoundaries(newApi.id)
        assertNoVisualOverflow("credential_name_${newApi.id}")
        assertEquals(
            "411dp 4 列混合别名应完整可见，实际行=${aliasLineTexts(newApi.id)}",
            nonWhitespaceLength(newApi.name),
            visibleNonWhitespaceCount(newApi.id),
        )
        assertTrue(
            "411dp 4 列混合别名应保留 ≥3 个全角汉字，实际行=${aliasLineTexts(newApi.id)}",
            visibleCjkCount(newApi.id) >= 3,
        )
        assertTrue(
            "411dp 4 列应保留比 360dp 更宽的别名槽（≥80dp），实际 ${width(bounds("credential_name_${newApi.id}"))}",
            width(bounds("credential_name_${newApi.id}")) >= 80f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h1800dp")
    fun `360dp four column double long mixed aliases keep whole Latin words and documented CJK boundary at all scales`() {
        val names = listOf(
            "DeepSeek OpenCode 主账号",
            "DeepSeek OpenDesign 主账号",
        )
        val creds = names.map { credential(it, ProviderId.NewAPI) }
        val columns = listOf("today-token", "one-day-token", "seven-day-token", "thirty-day-token")
        val items = creds.map { credential ->
            card(
                credential,
                metrics = listOf(
                    tokenValue("today-token", "今日 Token", "1234567"),
                    tokenValue("one-day-token", "近 24 小时 Token", "2500"),
                    tokenValue("seven-day-token", "近 7 天 Token", "12000000"),
                    tokenValue("thirty-day-token", "近 30 天 Token", "999"),
                ),
            )
        }
        var fontScale by mutableStateOf(1f)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            MyTokenTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale),
                ) {
                    MyTokenAdaptiveContent(maxWidth = 1440.dp) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items.forEach { item ->
                                CredentialUsageCard(
                                    card = item,
                                    usageCardDensity = UsageCardDensity.MINIMAL,
                                    onOpen = {},
                                    onRefresh = {},
                                    onRetry = {},
                                )
                            }
                        }
                    }
                }
            }
        }
        listOf(1f, 1.5f).forEach { scale ->
            composeRule.runOnIdle { fontScale = scale }
            composeRule.waitForIdle()
            listOf(creds[0] to "DeepSeek", creds[1] to "DeepSeek").forEach { (credential, word) ->
                val cardTag = "credential_card_${credential.id}"
                assertCardContained(credential.id, columnIds = columns)
                assertColumnGeometry(
                    credential.id,
                    columnIds = columns,
                    spacingDp = 4f,
                    expectedColumnWidthDp = 46f,
                )
                assertAliasGapAtLeast(
                    credential.id,
                    rightTag = "minimal_column_today-token",
                    minGapDp = 8f,
                )
                // 无孤字、所有拉丁词整词不拆（原问题曾被折成 OpenCod/OpenDesi）。
                assertNoOrphanLine(credential.id)
                assertAliasWordBoundaries(credential.id)
                val lines = aliasLineTexts(credential.id)
                assertEquals(
                    "fontScale=$scale 双长英词混合别名应两行排布，实际行=$lines",
                    2,
                    lines.size,
                )
                assertTrue(
                    "fontScale=$scale 双长英词混合别名应保留整词 ${credential.name}，实际行=$lines",
                    word in lines.first(),
                )
                // 10dp 可读下限内两行长英文词占满两行，文档明确此边界下 CJK=0。
                assertEquals(
                    "fontScale=$scale 双长英词混合别名文档边界应可见 0 个全角汉字，实际行=$lines",
                    0,
                    visibleCjkCount(credential.id),
                )
                assertTrue(
                    "fontScale=$scale 双长英词别名物理字号应 ≥10dp 可读下限，实际 ${aliasPhysicalFontDp(credential.id, scale)}",
                    aliasPhysicalFontDp(credential.id, scale) >= 10f,
                )
                val cardBounds = bounds(cardTag)
                assertTrue(
                    "fontScale=$scale 双长英词别名卡片不应异常增高，实际 ${height(cardBounds)}",
                    height(cardBounds) in 51f..60f,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h1200dp")
    fun `360dp extreme long Latin word stays whole above extreme physical floor at both scales`() {
        val wordOnly = credential("SuperLongAccountName", ProviderId.NewAPI)
        val mixed = credential("SuperLongAccountName 主账号", ProviderId.NewAPI)
        val columns = listOf("today-token", "one-day-token", "seven-day-token", "thirty-day-token")
        val items = listOf(wordOnly, mixed).map { credential ->
            card(
                credential,
                metrics = listOf(
                    tokenValue("today-token", "今日 Token", "1234567"),
                    tokenValue("one-day-token", "近 24 小时 Token", "2500"),
                    tokenValue("seven-day-token", "近 7 天 Token", "12000000"),
                    tokenValue("thirty-day-token", "近 30 天 Token", "999"),
                ),
            )
        }
        var fontScale by mutableStateOf(1f)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            MyTokenTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale),
                ) {
                    MyTokenAdaptiveContent(maxWidth = 1440.dp) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items.forEach { item ->
                                CredentialUsageCard(
                                    card = item,
                                    usageCardDensity = UsageCardDensity.MINIMAL,
                                    onOpen = {},
                                    onRefresh = {},
                                    onRetry = {},
                                )
                            }
                        }
                    }
                }
            }
        }
        listOf(1f, 1.5f).forEach { scale ->
            composeRule.runOnIdle { fontScale = scale }
            composeRule.waitForIdle()
            listOf(wordOnly, mixed).forEach { credential ->
                assertCardContained(credential.id, columnIds = columns)
                assertColumnGeometry(
                    credential.id,
                    columnIds = columns,
                    spacingDp = 4f,
                    expectedColumnWidthDp = 46f,
                )
                assertAliasGapAtLeast(
                    credential.id,
                    rightTag = "minimal_column_today-token",
                    minGapDp = 8f,
                )
                assertAliasWordBoundaries(credential.id)
                assertNoVisualOverflow("credential_name_${credential.id}")
                assertEquals(
                    "fontScale=$scale ${credential.name} 应完整显示，实际行=${aliasLineTexts(credential.id)}",
                    nonWhitespaceLength(credential.name),
                    visibleNonWhitespaceCount(credential.id),
                )
                val physical = aliasPhysicalFontDp(credential.id, scale)
                assertTrue(
                    "fontScale=$scale 极端长词应高于 4dp 绝对下限，实际 $physical",
                    physical >= 4f,
                )
                if (credential == mixed) {
                    assertNoOrphanLine(credential.id)
                    assertTrue(
                        "fontScale=$scale 极端长词 + 主账号应保留 ≥3 个全角汉字，实际行=${aliasLineTexts(credential.id)}",
                        visibleCjkCount(credential.id) >= 3,
                    )
                } else {
                    assertEquals(
                        "fontScale=$scale 20 字符单词应保持单行整词，实际行=${aliasLineTexts(credential.id)}",
                        1,
                        textLayouts("credential_name_${credential.id}").single().lineCount,
                    )
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h900dp")
    fun `360dp four column mixed progress and value columns keep equal 46dp column and bar widths`() {
        val mixed = credential("4 列混排账号", ProviderId.NewAPI)
        val columns = listOf("today-token", "one-day-token", "seven-day-token", "thirty-day-token")
        renderMinimal(
            listOf(
                card(
                    mixed,
                    metrics = listOf(
                        progress("today-token", "今日 Token", 42.0, endInMinutes(60)),
                        tokenValue("one-day-token", "近 24 小时 Token", "2500"),
                        progress("seven-day-token", "近 7 天 Token", 68.0, endInDaysHours(3, 4)),
                        tokenValue("thirty-day-token", "近 30 天 Token", "999"),
                    ),
                ),
            ),
        )
        val cardTag = "credential_card_${mixed.id}"
        assertCardContained(mixed.id, columnIds = columns)
        assertColumnGeometry(
            mixed.id,
            columnIds = columns,
            spacingDp = 4f,
            expectedColumnWidthDp = 46f,
        )
        // 同卡混排：两条 Progress 列渲染真实进度条，两条 Value 列不渲染进度条。
        val barIds = listOf("today-token", "seven-day-token")
        barIds.forEach { id ->
            assertTrue("混排 Progress 列 $id 应渲染进度条", hasTextTag("minimal_bar_$id", cardTag))
            assertEquals(46f, width(bounds("minimal_bar_$id", cardTag)), 0.5f)
        }
        listOf("one-day-token", "thirty-day-token").forEach { id ->
            assertFalse("混排 Value 列 $id 不应有进度条", hasTextTag("minimal_bar_$id", cardTag))
            assertTrue("混排 Value 列 $id 应显示数值", hasTextTag("minimal_value_$id", cardTag))
        }
        val barWidths = barIds.map { width(bounds("minimal_bar_$it", cardTag)) }
        assertTrue(
            "同卡混排所有进度条宽度应相等（容差 ≤0.1dp），实际 $barWidths",
            barWidths.max() - barWidths.min() <= 0.1f,
        )
        val colWidths = columns.map { width(bounds("minimal_column_$it", cardTag)) }
        assertTrue(
            "同卡混排所有列宽应相等（容差 ≤0.1dp），实际 $colWidths",
            colWidths.max() - colWidths.min() <= 0.1f,
        )
        assertAliasGapAtLeast(mixed.id, rightTag = "minimal_column_today-token", minGapDp = 8f)
        assertTrue("4 列混排卡高度应 ≥52dp，实际 ${height(bounds(cardTag))}", height(bounds(cardTag)) in 51f..60f)
    }

    @Test
    fun `decorative progress bar exposes no extra semantics`() {
        val credential = credential("语义账号", ProviderId.Glm)
        renderMinimal(
            listOf(card(credential, listOf(progress("five-hour", "5 小时用量", 68.0, endInMinutes(60))))),
        )
        val barNode = composeRule.onNodeWithTag("minimal_bar_five-hour", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertFalse(barNode.config.contains(SemanticsProperties.ContentDescription))
        assertFalse(barNode.config.contains(SemanticsActions.OnClick))
        assertFalse(barNode.config.contains(SemanticsProperties.Text))
        val sharedMeter = nodeUnder("minimal_bar_five-hour", "usage_segment_meter")
            .fetchSemanticsNode()
        assertFalse(sharedMeter.config.contains(SemanticsProperties.ContentDescription))
        assertFalse(sharedMeter.config.contains(SemanticsActions.OnClick))
        assertFalse(sharedMeter.config.contains(SemanticsProperties.Text))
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
