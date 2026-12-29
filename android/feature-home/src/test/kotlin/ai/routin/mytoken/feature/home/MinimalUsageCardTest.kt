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
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import java.io.File
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    /**
     * 列几何：4 列及以上仍是固定窄列（[expectedColumnWidthDp]）；1–3 列走铺满模式——
     * 进度区 = 卡片宽 − 右内距 14 − logo 触控宽 44 − 左右间距 − 别名槽 72，各列等分、
     * 列距 [spacingDp]、右缘距卡片右边框 14dp、进度条与列等宽。
     */
    private fun assertColumnGeometry(
        cardId: UUID,
        cardTag: String = "credential_card_$cardId",
        columnIds: List<String>,
        spacingDp: Float,
        expectedColumnWidthDp: Float = 52f,
        fill: Boolean = false,
    ) {
        val card = bounds(cardTag)
        val cols = columnIds.map { id -> bounds("minimal_column_$id", cardTag) }
        val columnWidths = cols.map { width(it) }
        val logoRight = bounds("minimal_logo_$cardId", cardTag).right.value
        val nameWidth = width(bounds("credential_name_$cardId", cardTag))
        // 等分落在像素网格上：列宽与理论值、最多相差 1px（真机 ≥2x 密度下 ≤0.5dp）。
        val pixelTolerance = maxOf(0.5f, 1f / composeRule.density.density + 0.05f)
        if (fill) {
            val progressArea = card.right.value - 14f - (logoRight + 72f + spacingDp)
            val expected = (progressArea - spacingDp * (columnIds.size - 1)) / columnIds.size
            cols.forEachIndexed { index, col ->
                assertEquals(
                    "铺满列 ${columnIds[index]} 宽应等分进度区（≈${expected}dp，容差 ≤1px）",
                    expected,
                    width(col),
                    pixelTolerance,
                )
            }
            assertEquals("铺满模式别名槽应为 72dp", 72f, nameWidth, 0.6f)
            assertEquals(
                "进度区左缘应在 logo 右侧 72+${spacingDp}dp",
                logoRight + 72f + spacingDp,
                cols.first().left.value,
                0.6f,
            )
            assertTrue(
                "铺满列宽彼此相等（像素网格容差 ≤1px≈${pixelTolerance}dp），实际 $columnWidths",
                columnWidths.max() - columnWidths.min() <= pixelTolerance,
            )
        } else {
            cols.forEachIndexed { index, col ->
                assertEquals(
                    "列 ${columnIds[index]} 宽应为 ${expectedColumnWidthDp}dp",
                    expectedColumnWidthDp,
                    width(col),
                    0.5f,
                )
            }
            assertTrue(
                "同卡所有窗格列宽应相等（容差 ≤0.1dp），实际 $columnWidths",
                columnWidths.max() - columnWidths.min() <= 0.1f,
            )
        }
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
                if (!fill) {
                    assertEquals(
                        "进度条 $id 宽应为 ${expectedColumnWidthDp}dp",
                        expectedColumnWidthDp,
                        barWidth,
                        0.5f,
                    )
                }
                barWidth
            } else {
                null
            }
        }
        if (barWidths.size > 1) {
            assertTrue(
                "同一卡片内所有进度条宽度应相等（像素网格容差 ≤1px），实际 $barWidths",
                barWidths.max() - barWidths.min() <= pixelTolerance,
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
            val percentTag = "minimal_percent_$id"
            val resetTag = "minimal_reset_$id"
            val valueTag = "minimal_value_$id"
            if (hasTextTag(percentTag, cardTag)) {
                // P2 进度列：左簇 = 周期图标（或自定义短字）+ 百分比，右侧去「剩」倒计时。
                val percent = bounds(percentTag, cardTag)
                assertNoVisualOverflow(percentTag, cardTag)
                assertInside(percent, column, "百分比 $percentTag")
                val clusterRight = if (hasTextTag(labelTag, cardTag)) {
                    assertNoVisualOverflow(labelTag, cardTag)
                    val label = bounds(labelTag, cardTag)
                    assertInside(label, column, "自定义周期短字 $labelTag")
                    assertFalse("自定义周期短字列不应再画图标", hasTextTag("minimal_period_icon_$id", cardTag))
                    label.right
                } else {
                    val iconTag = "minimal_period_icon_$id"
                    assertTrue("图标列 $id 应有周期图标", hasTextTag(iconTag, cardTag))
                    val icon = bounds(iconTag, cardTag)
                    assertInside(icon, column, "周期图标 $iconTag")
                    assertEquals("周期图标应为 12dp", 12f, width(icon), 0.5f)
                    assertEquals("周期图标应为 12dp", 12f, height(icon), 0.5f)
                    icon.right
                }
                if (hasTextTag(resetTag, cardTag)) {
                    assertNoVisualOverflow(resetTag, cardTag)
                    val reset = bounds(resetTag, cardTag)
                    assertInside(reset, column, "倒计时 $resetTag")
                    // 常规字体同一行左右排布；大字体两行表头时上下排布，两种都不得重叠。
                    val sideBySide = clusterRight.value <= reset.left.value + 0.5f
                    val stacked = percent.bottom.value <= reset.top.value + 0.5f
                    assertTrue(
                        "左簇与倒计时 $resetTag 不应重叠：clusterRight=$clusterRight reset=$reset",
                        sideBySide || stacked,
                    )
                }
            } else {
                assertNoVisualOverflow(labelTag, cardTag)
                assertInside(bounds(labelTag, cardTag), column, "标签 $labelTag")
                if (hasTextTag(valueTag, cardTag)) {
                    assertNoVisualOverflow(valueTag, cardTag)
                    assertInside(bounds(valueTag, cardTag), column, "数值 $valueTag")
                }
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
    fun `single row layout logo alias filled progress area with P2 icon cluster`() {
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

        // 无状态圆点、无分享/跳转按钮；进度列不再渲染周期文字与紧凑值。
        assertEquals(0, composeRule.onAllNodesWithTag("credential_status_dot_${credential.id}", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("正常", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertFalse(hasTextTag("minimal_value_five-hour"))
        assertFalse(hasTextTag("minimal_value_weekly"))
        assertFalse("图标列不再渲染周期短标题", hasTextTag("minimal_label_five-hour", cardTag))
        assertFalse("图标列不再渲染周期短标题", hasTextTag("minimal_label_weekly", cardTag))
        // P2 左簇：图标 + 百分比；右侧去「剩」倒计时。
        composeRule.onNodeWithTag("minimal_period_icon_five-hour", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("minimal_period_icon_weekly", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("minimal_percent_five-hour", useUnmergedTree = true).assertTextEquals("68%")
        composeRule.onNodeWithTag("minimal_reset_five-hour", useUnmergedTree = true).assertTextEquals("2h13m")
        composeRule.onNodeWithTag("minimal_percent_weekly", useUnmergedTree = true).assertTextEquals("12%")
        composeRule.onNodeWithTag("minimal_reset_weekly", useUnmergedTree = true).assertTextEquals("4d02h")
        composeRule.onNodeWithTag("minimal_bar_five-hour", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("minimal_bar_weekly", useUnmergedTree = true).assertExists()
        // 进度区铺满：两列等分，列距 10dp，别名槽 72dp，进度条与列等宽、等高 5dp。
        assertColumnGeometry(
            credential.id,
            columnIds = listOf("five-hour", "weekly"),
            spacingDp = 10f,
            fill = true,
        )
        val colA = bounds("minimal_column_five-hour", cardTag)
        val colB = bounds("minimal_column_weekly", cardTag)
        assertTrue("铺满列应明显宽于旧 52dp 窄列，实际 ${width(colA)}", width(colA) > 80f)
        assertEquals(10f, colB.left.value - colA.right.value, 0.6f)
        val bars = listOf("five-hour", "weekly").map { id ->
            val bar = bounds("minimal_bar_$id", cardTag)
            assertEquals("进度条 $id 宽应与列等宽", width(bounds("minimal_column_$id", cardTag)), width(bar), 0.5f)
            assertEquals("进度条 $id 高应为 5dp", 5f, height(bar), 0.5f)
            // 进度条直接复用简洁 / 完整档同一分段刻度条节点。
            val shared = nodeUnder("minimal_bar_$id", "usage_segment_meter")
            assertEquals(width(bar), width(shared.getUnclippedBoundsInRoot()), 0.5f)
            assertEquals(5f, height(shared.getUnclippedBoundsInRoot()), 0.5f)
            bar
        }
        // 同一卡多列的刻度条必须上下对齐（列顶对齐，而不是随字形行高中心漂移）。
        assertEquals("多列刻度条应在同一水平线", bars[0].top.value, bars[1].top.value, 0.5f)

        // P2 顶行：左簇贴列左缘、倒计时贴列右缘，中间弹性间距。
        listOf("five-hour" to colA, "weekly" to colB).forEach { (id, col) ->
            val icon = bounds("minimal_period_icon_$id", cardTag)
            val percent = bounds("minimal_percent_$id", cardTag)
            val reset = bounds("minimal_reset_$id", cardTag)
            assertEquals("左簇图标应贴列左缘", col.left.value, icon.left.value, 0.6f)
            assertTrue("百分比应在图标右侧", percent.left.value >= icon.right.value)
            assertEquals("倒计时应贴列右缘", col.right.value, reset.right.value, 0.6f)
            assertTrue(
                "左簇与倒计时之间应留弹性间距：percent=${percent.right} reset=${reset.left}",
                reset.left.value - percent.right.value >= 1f,
            )
            assertEquals("顶行与进度条同列宽", width(col), col.right.value - col.left.value, 0.5f)
        }

        // TalkBack：卡片总述含别名、供应商、状态、各列合并朗读（周期全称 + 已用 + 口语化重置）。
        composeRule.onNodeWithTag(cardTag)
            .assertContentDescriptionContains(
                "主账号，智谱 GLM，正常，5 小时，已用 68%，2 小时 13 分钟后重置，周，已用 12%，4 天 2 小时后重置",
                substring = true,
            )
        assertEquals(
            2,
            composeRule.onAllNodesWithTag("usage_segment_meter", useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
        assertEquals(
            1,
            composeRule.onAllNodesWithContentDescription("5 小时，已用 68%", substring = true, useUnmergedTree = true)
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
        assertTrue(mergedDescriptions.single().contains("5 小时，已用 68%"))
        // 装饰图标不单独朗读：合并树里没有任何图标节点，图标节点自身也没有描述。
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("minimal_period_icon_five-hour").fetchSemanticsNodes().size,
        )
        val iconNode = composeRule.onNodeWithTag("minimal_period_icon_five-hour", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertFalse(iconNode.config.contains(SemanticsProperties.ContentDescription))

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
            .assertContentDescriptionContains("5 小时，暂无数据", substring = true)
        // 无数据时左簇百分比读作 `—`，仍保留周期图标。
        composeRule.onNodeWithTag("minimal_percent_five-hour", useUnmergedTree = true)
            .assertTextEquals("—")
        composeRule.onNodeWithTag("minimal_period_icon_five-hour", useUnmergedTree = true).assertExists()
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
            .assertContentDescriptionContains("5 小时，已用 86%", substring = true)
    }

    @Test
    fun `balance variant centers amount and puts composition bottom right`() {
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
        // 总额在卡片内容区水平居中；构成小字贴内容区右下角并右对齐；二者水平恒有净距。
        listOf(deepSeek, miniMax, grsai).forEach { credential ->
            val cardTag = "credential_card_${credential.id}"
            val card = bounds(cardTag)
            val contentCenterX = card.left.value + (width(card) - 14f) / 2f
            val contentRight = card.right.value - 14f
            val amount = bounds("minimal_balance_amount", cardTag)
            assertEquals(
                "余额型 ${credential.name} 总额应在内容区水平居中",
                contentCenterX,
                (amount.left.value + amount.right.value) / 2f,
                1f,
            )
            assertTrue(
                "余额型 ${credential.name} 总额不应贴右",
                contentRight - amount.right.value > 20f,
            )
            val name = bounds("credential_name_${credential.id}", cardTag)
            assertTrue(
                "别名不得进入总额区域：name=${name.right} amount=${amount.left}",
                name.right.value <= amount.left.value - 10f + 0.6f,
            )
            if (credential != grsai) {
                val composition = bounds("minimal_balance_composition", cardTag)
                assertEquals(
                    "余额型 ${credential.name} 构成小字应右对齐到内容区右缘",
                    contentRight,
                    composition.right.value,
                    0.6f,
                )
                assertEquals(
                    "余额型 ${credential.name} 构成小字应距内容区底边 8dp",
                    card.bottom.value - 8f,
                    composition.bottom.value,
                    0.6f,
                )
                assertTrue(
                    "构成小字不得压到总额：amount=${amount.right} composition=${composition.left}",
                    composition.left.value >= amount.right.value + 10f - 0.6f,
                )
                assertTrue(
                    "构成小字应在总额下方（右下角）",
                    composition.top.value >= amount.top.value,
                )
            } else {
                assertFalse("纯积分卡无构成小字", hasTextTag("minimal_balance_composition", cardTag))
            }
            // logo 仍是独立的刷新入口（余额布局不能把 logo 语义一起清掉）。
            composeRule.onNodeWithTag("minimal_logo_${credential.id}").assertExists()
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
        composeRule.onNodeWithTag("minimal_percent_five-hour", useUnmergedTree = true).assertTextEquals("2%")
        composeRule.onNodeWithTag("minimal_percent_weekly", useUnmergedTree = true).assertTextEquals("7%")
        composeRule.onNodeWithTag("minimal_reset_five-hour", useUnmergedTree = true).assertTextEquals("1h58m")
        composeRule.onNodeWithTag("minimal_reset_weekly", useUnmergedTree = true).assertTextEquals("6d11h")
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
        // 两列等分铺满进度区，列距 10dp，右侧 14dp。
        val cardTag = "credential_card_${openDesign.id}"
        val colA = bounds("minimal_column_five-hour", cardTag)
        val colB = bounds("minimal_column_weekly", cardTag)
        assertColumnGeometry(
            openDesign.id,
            columnIds = listOf("five-hour", "weekly"),
            spacingDp = 10f,
            fill = true,
        )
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
            composeRule.onNodeWithTag("minimal_percent_five-hour", useUnmergedTree = true)
                .assertTextEquals("68%")
            composeRule.onNodeWithTag("minimal_reset_five-hour", useUnmergedTree = true)
                .assertTextEquals("2h13m")
            composeRule.onNodeWithTag("minimal_period_icon_five-hour", useUnmergedTree = true)
                .assertExists()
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
        // 铺满 + P2 左簇 + 余额卡新布局 token。
        assertEquals(72.dp, MinimalUsageCardMetrics.aliasSlotWidth)
        assertEquals(12.dp, MinimalUsageCardMetrics.periodIconSize)
        assertEquals(1.25.dp, MinimalUsageCardMetrics.periodIconLineWidth)
        assertEquals(2.5.dp, MinimalUsageCardMetrics.periodClusterSpacing)
        assertEquals(1.dp, MinimalUsageCardMetrics.periodMinimumGap)
        assertEquals(64.dp, MinimalUsageCardMetrics.balanceAliasMinSlot)
        assertEquals(10.dp, MinimalUsageCardMetrics.balanceCompositionSpacing)
        assertEquals(8.dp, MinimalUsageCardMetrics.balanceCompositionBottomInset)
        assertEquals(11.6f, MinimalUsageCardMetrics.balanceAmountMinFontSp, 0.01f)
        assertEquals(7.2f, MinimalUsageCardMetrics.balanceCompositionMinFontSp, 0.01f)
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
        assertTrue("P2 周期映射", presentationSource.contains("fun period(metric: UsageMetric)"))
        assertTrue("去「剩」展示变形", presentationSource.contains("fun displayRemainingText(remainingText: String)"))
        assertTrue("口语化重置文案", presentationSource.contains("fun spokenResetText(displayText: String?)"))
        assertTrue("进度列百分比读数", presentationSource.contains("fun percentText(metric: UsageMetric)"))
        assertTrue("P2 图标", viewSource.contains("private fun MinimalPeriodIcon("))
        assertTrue("自绘「7」日历页", viewSource.contains("private fun MinimalWeekCalendarIcon("))
        assertTrue("余额总额居中 + 构成右下角", viewSource.contains("private fun MinimalBalanceContent("))
    }

    @Test
    @Config(qualifiers = "w411dp-h900dp")
    fun `411dp alias stays readable in bounded slot and columns fill progress area`() {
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
            // 411dp 下四个代表性名称都完整显示：进度卡别名槽 72dp（最多两行、整词不拆），
            // 余额卡身份区随总额居中更宽。
            assertEquals(
                "411dp 别名 ${credential.name} 应完整显示，实际行=${aliasLineTexts(credential.id)}",
                nonWhitespaceLength(credential.name),
                visibleNonWhitespaceCount(credential.id),
            )
            assertNoOrphanLine(credential.id)
            assertAliasWordBoundaries(credential.id)
            assertNoVisualOverflow("credential_name_${credential.id}")
        }
        // 进度区铺满：2 列等分 / 3 列等分，列距 10dp，别名槽 72dp，右侧 14dp。
        assertColumnGeometry(glm.id, columnIds = listOf("five-hour", "weekly"), spacingDp = 10f, fill = true)
        assertColumnGeometry(openDesign.id, columnIds = listOf("five-hour", "weekly"), spacingDp = 10f, fill = true)
        assertColumnGeometry(
            volcengine.id,
            columnIds = listOf("fiveHour", "weekly", "monthly"),
            spacingDp = 10f,
            fill = true,
        )
        assertAliasGapAtLeast(glm.id, rightTag = "minimal_column_five-hour", minGapDp = 10f)
        assertAliasGapAtLeast(openDesign.id, rightTag = "minimal_column_five-hour", minGapDp = 10f)
        assertAliasGapAtLeast(volcengine.id, rightTag = "minimal_column_fiveHour", minGapDp = 10f)
        assertNoVisualOverflow("minimal_balance_composition", "credential_card_${deepSeek.id}")
        // 411dp 余额卡：总额居中、构成右下角居右，别名不进入总额区域。
        val deepSeekCard = bounds("credential_card_${deepSeek.id}")
        val deepSeekTag = "credential_card_${deepSeek.id}"
        val amount = bounds("minimal_balance_amount", deepSeekTag)
        assertEquals(
            "余额总额应在内容区水平居中",
            deepSeekCard.left.value + (width(deepSeekCard) - 14f) / 2f,
            (amount.left.value + amount.right.value) / 2f,
            1f,
        )
        val composition = bounds("minimal_balance_composition", deepSeekTag)
        assertEquals(
            "构成小字应右对齐到内容区右缘",
            deepSeekCard.right.value - 14f,
            composition.right.value,
            0.6f,
        )
        assertTrue(
            "别名不得进入总额区域",
            bounds("credential_name_${deepSeek.id}", deepSeekTag).right.value <= amount.left.value - 10f + 0.6f,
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
        assertColumnGeometry(glm.id, columnIds = listOf("five-hour", "weekly"), spacingDp = 10f, fill = true)
        assertColumnGeometry(
            volcengine.id,
            columnIds = listOf("fiveHour", "weekly", "monthly"),
            spacingDp = 10f,
            fill = true,
        )
        assertColumnGeometry(
            newApi.id,
            columnIds = newApiColumns,
            spacingDp = 4f,
            expectedColumnWidthDp = 46f,
        )
        assertColumnGeometry(
            openDesign.id,
            columnIds = listOf("five-hour", "weekly"),
            spacingDp = 10f,
            fill = true,
        )
        assertAliasGapAtLeast(glm.id, rightTag = "minimal_column_five-hour", minGapDp = 10f)
        assertAliasGapAtLeast(volcengine.id, rightTag = "minimal_column_fiveHour", minGapDp = 10f)
        assertAliasGapAtLeast(newApi.id, rightTag = "minimal_column_today-token", minGapDp = 8f)
        assertAliasGapAtLeast(openDesign.id, rightTag = "minimal_column_five-hour", minGapDp = 10f)
        // 余额卡：别名右缘与居中总额左缘至少留 10dp。
        assertTrue(
            "余额卡别名不得进入总额区域",
            bounds("credential_name_${miniMax.id}").right.value <=
                bounds("minimal_balance_amount", "credential_card_${miniMax.id}").left.value - 10f + 0.6f,
        )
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
        assertInside(bounds("minimal_balance_amount"), miniMaxCard, "余额大字")
        assertInside(bounds("minimal_balance_composition"), miniMaxCard, "余额构成")
        // 窄屏构成小字先缩字、不压总额；仍放不下时允许尾截断，但必须留在卡内。
        assertTrue(
            "窄屏构成小字不得压到总额",
            bounds("minimal_balance_composition", "credential_card_${miniMax.id}").left.value >=
                bounds("minimal_balance_amount", "credential_card_${miniMax.id}").right.value + 10f - 0.6f,
        )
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
            listOf(miniMax, deepSeek).forEach { credential ->
                val cardTag = "credential_card_${credential.id}"
                val amount = bounds("minimal_balance_amount", cardTag)
                val composition = bounds("minimal_balance_composition", cardTag)
                val card = bounds(cardTag)
                assertTrue(
                    "fontScale=$scale ${credential.name} 别名不得进入总额区域",
                    bounds("credential_name_${credential.id}", cardTag).right.value <= amount.left.value - 10f + 0.6f,
                )
                assertEquals(
                    "fontScale=$scale ${credential.name} 总额应在内容区水平居中",
                    card.left.value + (width(card) - 14f) / 2f,
                    (amount.left.value + amount.right.value) / 2f,
                    1f,
                )
                assertTrue(
                    "fontScale=$scale ${credential.name} 构成小字不得压到总额：amount=$amount composition=$composition card=$card",
                    composition.left.value >= amount.right.value + 10f - 0.6f,
                )
                assertEquals(
                    "fontScale=$scale ${credential.name} 构成小字应右对齐到内容区右缘",
                    card.right.value - 14f,
                    composition.right.value,
                    0.6f,
                )
            }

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
                        "fontScale=$scale ${credential.name} 列 $id 倒计时不应为空且已去「剩」：$resetText",
                        resetText.isNotBlank() && !resetText.contains("剩"),
                    )
                    assertNoVisualOverflow(resetTag, cardTag)
                    val cluster = bounds("minimal_percent_$id", cardTag)
                    val reset = bounds(resetTag, cardTag)
                    assertTrue(
                        "fontScale=$scale 倒计时 $resetTag 应在左簇下方（两行表头）：cluster=$cluster reset=$reset",
                        reset.top.value >= cluster.bottom.value - 0.5f,
                    )
                    val bar = bounds("minimal_bar_$id", cardTag)
                    assertEquals(
                        "fontScale=$scale 进度条 $id 应与列等宽",
                        width(bounds("minimal_column_$id", cardTag)),
                        width(bar),
                        0.5f,
                    )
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

    // ---- 铺满 / P2 左簇 / 余额卡新布局的新增覆盖 ----

    /** 直接渲染极简卡（可固定宽度与 now），用于几何与时间文案矩阵。 */
    private fun renderMinimalCard(
        card: CredentialCardUi,
        width: Dp? = null,
        darkTheme: Boolean = false,
        fontScale: Float = 1f,
        now: Instant = Instant.now(),
    ) {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            MyTokenTheme(darkTheme = darkTheme) {
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale),
                ) {
                    Box(
                        modifier = if (width != null) {
                            Modifier.width(width)
                        } else {
                            Modifier.fillMaxWidth()
                        },
                    ) {
                        MinimalUsageCard(
                            card = card,
                            onOpen = {},
                            onRefresh = {},
                            now = now,
                        )
                    }
                }
            }
        }
    }

    /** 直接渲染任意周期列（覆盖真实供应商清单到不了的加油 / 自定义周期）。 */
    private fun renderColumns(columns: List<MinimalColumn>, progressAreaWidth: Dp = 300.dp) {
        composeRule.setContent {
            val density = LocalDensity.current
            MyTokenTheme {
                MinimalWindowColumnsRow(
                    columns = columns,
                    fill = true,
                    columnWidth = 52.dp,
                    columnWidthPx = with(density) {
                        (progressAreaWidth / columns.size).roundToPx()
                    },
                    progressAreaWidth = progressAreaWidth,
                )
            }
        }
    }

    private fun minimalColumn(
        id: String,
        label: String,
        percent: Double,
        end: Instant?,
        now: Instant,
    ): MinimalColumn = MinimalUsageCardPresentation.column(
        metric = progress(id, label, percent, end),
        showsResetTime = true,
        now = now,
    )

    @Test
    fun `progress area fills content width for one two and three columns`() {
        // 小米套餐：单列月周期且不展示重置时间。
        val one = credential("单列", ProviderId.Xiaomi).copy(
            metadata = mapOf(CredentialMetadataKey.UsageKind to "plan"),
        )
        val two = credential("双列", ProviderId.Glm)
        val three = credential("三列", ProviderId.Volcengine)
        renderMinimal(
            listOf(
                card(
                    one,
                    listOf(progress("plan-total", "套餐总量", 38.0, endInDaysHours(12, 0))),
                ),
                card(
                    two,
                    listOf(
                        progress("five-hour", "5 小时用量", 68.0, endInMinutes(2 * 60 + 13)),
                        progress("weekly", "每周用量", 12.0, endInDaysHours(4, 2)),
                    ),
                ),
                card(
                    three,
                    listOf(
                        progress("fiveHour", "近 5 小时", 45.0, endInMinutes(60)),
                        progress("weekly", "周", 60.0, endInDaysHours(2, 0)),
                        progress("monthly", "月", 30.0, endInDaysHours(18, 0)),
                    ),
                ),
            ),
        )
        // 1 列：单条铺满整块进度区；2 列 / 3 列：等分铺满。
        assertColumnGeometry(one.id, columnIds = listOf("plan-total"), spacingDp = 10f, fill = true)
        assertColumnGeometry(two.id, columnIds = listOf("five-hour", "weekly"), spacingDp = 10f, fill = true)
        assertColumnGeometry(
            three.id,
            columnIds = listOf("fiveHour", "weekly", "monthly"),
            spacingDp = 10f,
            fill = true,
        )
        listOf(
            one.id to listOf("plan-total"),
            two.id to listOf("five-hour", "weekly"),
            three.id to listOf("fiveHour", "weekly", "monthly"),
        ).forEach { (cardId, ids) ->
            val cardTag = "credential_card_$cardId"
            val card = bounds(cardTag)
            val logoRight = bounds("minimal_logo_$cardId", cardTag).right.value
            val columns = bounds("minimal_usage_columns", cardTag)
            assertEquals(
                "进度区左缘 = logo 右缘 + 72 + 10",
                logoRight + 82f,
                columns.left.value,
                0.6f,
            )
            assertEquals("进度区右缘距卡片右边框 14dp", card.right.value - 14f, columns.right.value, 0.6f)
            // 进度条与列等宽、等高 5dp，且全部落在进度区内。
            ids.forEach { id ->
                val bar = bounds("minimal_bar_$id", cardTag)
                val column = bounds("minimal_column_$id", cardTag)
                assertEquals("进度条 $id 与列等宽", width(column), width(bar), 0.5f)
                assertEquals("进度条 $id 高 5dp", 5f, height(bar), 0.5f)
                assertInside(bar, columns, "进度条 $id")
            }
        }
        // 单列（小米套餐无重置时间）进度条铺满整块进度区，明显宽于双列 / 三列单条。
        val oneBar = width(bounds("minimal_bar_plan-total", "credential_card_${one.id}"))
        val twoBar = width(bounds("minimal_bar_five-hour", "credential_card_${two.id}"))
        val threeBar = width(bounds("minimal_bar_fiveHour", "credential_card_${three.id}"))
        assertTrue("单列条 $oneBar 应宽于双列条 $twoBar", oneBar > twoBar)
        assertTrue("双列条 $twoBar 应宽于三列条 $threeBar", twoBar > threeBar)
        // 各卡进度区总宽一致（都占满内容区可用宽度）。
        listOf(one.id, two.id, three.id).forEach { cardId ->
            assertEquals(
                "各卡进度区总宽一致",
                width(bounds("minimal_usage_columns", "credential_card_$cardId")),
                width(bounds("minimal_usage_columns", "credential_card_${one.id}")),
                0.6f,
            )
        }
    }

    @Test
    @Config(qualifiers = "w480dp-h900dp")
    fun `412dp card gives three 84dp columns matching macOS C1 geometry`() {
        val three = credential("三列", ProviderId.Volcengine)
        renderMinimalCard(
            card(
                three,
                listOf(
                    progress("fiveHour", "近 5 小时", 45.0, endInMinutes(60)),
                    progress("weekly", "周", 60.0, endInDaysHours(2, 0)),
                    progress("monthly", "月", 30.0, endInDaysHours(18, 0)),
                ),
            ),
            width = 412.dp,
        )
        val cardTag = "credential_card_${three.id}"
        listOf("fiveHour", "weekly", "monthly").forEach { id ->
            assertEquals(
                "412dp 卡 3 列每列应为 84dp（macOS C1 口径）",
                84f,
                width(bounds("minimal_column_$id", cardTag)),
                0.6f,
            )
        }
        assertEquals(
            "进度区总宽应为 272dp（3×84 + 2×10）",
            272f,
            width(bounds("minimal_usage_columns", cardTag)),
            0.6f,
        )
    }

    @Test
    fun `P2 head renders macOS time formats with icon cluster left and reset right`() {
        val now = Instant.parse("2027-01-15T08:00:00Z")
        fun endIn(minutes: Long) = now.plusSeconds(minutes * 60 + 30)
        val first = credential("时间一", ProviderId.Volcengine)
        renderMinimalCard(
            card(
                first,
                listOf(
                    progress("fiveHour", "近 5 小时", 22.0, endIn(4 * 60 + 7)),
                    progress("weekly", "周", 78.0, endIn((5 * 24 + 3) * 60)),
                    progress("monthly", "月", 34.0, endIn((2 * 24 + 2) * 60)),
                ),
            ),
            now = now,
        )
        listOf(
            "fiveHour" to "4h07m",
            "weekly" to "5d03h",
            "monthly" to "2d02h",
        ).forEach { (id, expected) ->
            composeRule.onNodeWithTag("minimal_reset_$id", useUnmergedTree = true).assertTextEquals(expected)
        }
        // 第二组格式（3h / 38m / 2d）由纯函数矩阵覆盖；这里再验证「已结束」与无重置。
        assertEquals("3h", MinimalUsageCardPresentation.displayRemainingText(endIn(3 * 60), now))
        assertEquals("38m", MinimalUsageCardPresentation.displayRemainingText(endIn(38), now))
        assertEquals("2d", MinimalUsageCardPresentation.displayRemainingText(endIn(2 * 24 * 60), now))
        assertEquals("12d", MinimalUsageCardPresentation.displayRemainingText(endIn(12 * 24 * 60), now))
        assertEquals("已结束", MinimalUsageCardPresentation.displayRemainingText(now.minusSeconds(60), now))
        assertNull(MinimalUsageCardPresentation.displayRemainingText(null, now))

        val cardTag = "credential_card_${first.id}"
        val card = bounds(cardTag)
        assertCardContained(first.id, columnIds = listOf("fiveHour", "weekly", "monthly"))
        listOf("fiveHour", "weekly", "monthly").forEach { id ->
            val column = bounds("minimal_column_$id", cardTag)
            val icon = bounds("minimal_period_icon_$id", cardTag)
            val percent = bounds("minimal_percent_$id", cardTag)
            val reset = bounds("minimal_reset_$id", cardTag)
            assertEquals("左簇图标贴列左缘", column.left.value, icon.left.value, 0.6f)
            assertEquals("倒计时贴列右缘", column.right.value, reset.right.value, 0.6f)
            assertTrue("百分比在图标右侧", percent.left.value >= icon.right.value)
            assertTrue("左簇与倒计时之间留弹性间距", reset.left.value - percent.right.value >= 1f)
            assertTrue("顶行不越出列", icon.left.value >= column.left.value - 0.5f)
            assertTrue("倒计时不越出卡片", reset.right.value <= card.right.value - 14f + 0.6f)
            assertNoVisualOverflow("minimal_reset_$id", cardTag)
            assertNoVisualOverflow("minimal_percent_$id", cardTag)
        }
        // 图标映射：5h=时钟、周=「7」日历页、月=日历。
        listOf("fiveHour", "weekly", "monthly").forEach { id ->
            assertTrue("列 $id 应有周期图标", hasTextTag("minimal_period_icon_$id", cardTag))
            assertFalse("图标列不再渲染周期短标题", hasTextTag("minimal_label_$id", cardTag))
        }
        // 合并朗读：周期全称 + 已用 + 口语化重置。
        val description = cardDescriptionText(cardTag)
        assertTrue(description, description.contains("5 小时，已用 22%，4 小时 7 分钟后重置"))
        assertTrue(description, description.contains("周，已用 78%，5 天 3 小时后重置"))
        assertTrue(description, description.contains("月，已用 34%，2 天 2 小时后重置"))
        assertFalse("总述不含「剩」", description.contains("剩"))
    }

    @Test
    fun `single column without reset shows only left cluster and ended text stays`() {
        val now = Instant.parse("2027-01-15T08:00:00Z")
        val ended = credential("已结束", ProviderId.Xiaomi).copy(
            metadata = mapOf(CredentialMetadataKey.UsageKind to "plan"),
        )
        val noReset = credential("无重置", ProviderId.Xiaomi).copy(
            metadata = mapOf(CredentialMetadataKey.UsageKind to "plan"),
        )
        composeRule.setContent {
            MyTokenTheme {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MinimalUsageCard(
                        card = card(ended, listOf(progress("plan-total", "套餐总量", 38.0, now.minusSeconds(60)))),
                        onOpen = {},
                        onRefresh = {},
                        now = now,
                    )
                    MinimalUsageCard(
                        card = card(noReset, listOf(progress("plan-total", "套餐总量", 38.0, null))),
                        onOpen = {},
                        onRefresh = {},
                        now = now,
                    )
                }
            }
        }
        // 小米套餐不展示倒计时：即使已结束也不渲染 reset，顶行仅左簇。
        listOf(ended, noReset).forEach { credential ->
            val cardTag = "credential_card_${credential.id}"
            val column = bounds("minimal_column_plan-total", cardTag)
            val icon = bounds("minimal_period_icon_plan-total", cardTag)
            val percent = bounds("minimal_percent_plan-total", cardTag)
            assertFalse("无重置列不应渲染倒计时", hasTextTag("minimal_reset_plan-total", cardTag))
            assertEquals("左簇图标贴列左缘", column.left.value, icon.left.value, 0.6f)
            assertTrue("百分比紧随图标", percent.left.value >= icon.right.value)
            assertTrue("左簇在列内", percent.right.value <= column.right.value + 0.5f)
            // 单条进度条仍铺满整块进度区。
            val bar = bounds("minimal_bar_plan-total", cardTag)
            assertEquals(width(column), width(bar), 0.5f)
        }
        // 「已结束」文案在有重置时间的供应商上原样保留。
        val endedColumn = MinimalUsageCardPresentation.column(
            metric = progress("five-hour", "5 小时用量", 50.0, now.minusSeconds(60)),
            showsResetTime = true,
            now = now,
        )
        assertEquals("已结束", endedColumn.resetText)
        assertEquals(
            "5 小时，已用 50%，已结束",
            MinimalUsageCardPresentation.columnAccessibilityLabel(endedColumn),
        )
    }

    @Test
    fun `period icons map clock week calendar flame and custom short text`() {
        val now = Instant.parse("2027-01-15T08:00:00Z")
        val columns = listOf(
            minimalColumn("five-hour", "5 小时用量", 54.0, now.plusSeconds(4 * 3600 + 7 * 60 + 30), now),
            minimalColumn("weekly", "每周用量", 78.0, now.plusSeconds((5 * 24 + 3) * 3600 + 30), now),
            minimalColumn("monthly", "月", 34.0, now.plusSeconds(11 * 86400 + 30), now),
            minimalColumn("bonus-bonus", "加油包额度", 70.0, now.plusSeconds(9 * 86400 + 30), now),
            minimalColumn("period-30", "30 天用量", 34.0, now.plusSeconds(11 * 86400 + 30), now),
        )
        renderColumns(columns)
        // 图标列：图标 + 百分比，不再渲染周期短标题。
        listOf("five-hour", "weekly", "monthly", "bonus-bonus").forEach { id ->
            assertTrue("列 $id 应有周期图标", hasTextTag("minimal_period_icon_$id"))
            assertFalse("图标列不应渲染周期短标题", hasTextTag("minimal_label_$id"))
            assertTrue("图标列应有百分比", hasTextTag("minimal_percent_$id"))
        }
        composeRule.onNodeWithTag("minimal_percent_five-hour", useUnmergedTree = true).assertTextEquals("54%")
        composeRule.onNodeWithTag("minimal_reset_five-hour", useUnmergedTree = true).assertTextEquals("4h07m")
        composeRule.onNodeWithTag("minimal_percent_weekly", useUnmergedTree = true).assertTextEquals("78%")
        composeRule.onNodeWithTag("minimal_reset_weekly", useUnmergedTree = true).assertTextEquals("5d03h")
        composeRule.onNodeWithTag("minimal_percent_monthly", useUnmergedTree = true).assertTextEquals("34%")
        composeRule.onNodeWithTag("minimal_reset_monthly", useUnmergedTree = true).assertTextEquals("11d")
        composeRule.onNodeWithTag("minimal_percent_bonus-bonus", useUnmergedTree = true).assertTextEquals("70%")
        composeRule.onNodeWithTag("minimal_reset_bonus-bonus", useUnmergedTree = true).assertTextEquals("9d")
        // 自定义周期：无图标，左簇回退短字「30天」+ 百分比。
        assertFalse("自定义周期不应画图标", hasTextTag("minimal_period_icon_period-30"))
        composeRule.onNodeWithTag("minimal_label_period-30", useUnmergedTree = true).assertTextEquals("30天")
        composeRule.onNodeWithTag("minimal_percent_period-30", useUnmergedTree = true).assertTextEquals("34%")
        composeRule.onNodeWithTag("minimal_reset_period-30", useUnmergedTree = true).assertTextEquals("11d")
        val label = bounds("minimal_label_period-30")
        val percent = bounds("minimal_percent_period-30")
        val column = bounds("minimal_column_period-30")
        assertEquals("自定义短字贴列左缘", column.left.value, label.left.value, 0.6f)
        assertTrue("百分比在短字右侧", percent.left.value >= label.right.value)
        // 装饰图标不进入无障碍树。
        listOf("five-hour", "weekly", "monthly", "bonus-bonus").forEach { id ->
            val iconNode = composeRule.onNodeWithTag("minimal_period_icon_$id", useUnmergedTree = true)
                .fetchSemanticsNode()
            assertFalse(iconNode.config.contains(SemanticsProperties.ContentDescription))
            assertFalse(iconNode.config.contains(SemanticsProperties.Text))
        }
        // 合并朗读用周期全称。
        assertEquals(
            "5 小时，已用 54%，4 小时 7 分钟后重置",
            MinimalUsageCardPresentation.columnAccessibilityLabel(columns[0]),
        )
        assertEquals(
            "加油包，已用 70%，9 天后重置",
            MinimalUsageCardPresentation.columnAccessibilityLabel(columns[3]),
        )
        assertEquals(
            "30 天，已用 34%，11 天后重置",
            MinimalUsageCardPresentation.columnAccessibilityLabel(columns[4]),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h2400dp")
    fun `balance amount stays centered and composition bottom right across alias amount and composition matrix`() {
        val aliases = listOf("DS", "DeepSeek 主力号", "火山方舟团队主力凭证（华东节点）超长别名")
        val amounts = listOf("12.40", "12345.67", "123456.78")
        val compositions = listOf(
            listOf(
                currencyValue("toppedUpBalance", "充值余额", "10.00"),
                currencyValue("grantedBalance", "赠金余额", "2.40"),
            ),
            listOf(
                currencyValue("toppedUpBalance", "充值余额", "12345.00"),
                currencyValue("grantedBalance", "赠金余额", "2345.67"),
            ),
            emptyList(),
        )
        val cards = mutableListOf<Pair<Credential, List<UsageMetric>>>()
        aliases.forEach { alias ->
            amounts.forEach { amount ->
                compositions.forEach { composition ->
                    val credential = credential(alias, ProviderId.DeepSeek)
                    cards += credential to listOf(balance(amount)) + composition
                }
            }
        }
        renderMinimal(cards.map { (credential, metrics) -> card(credential, metrics) })

        cards.forEach { (credential, metrics) ->
            val cardTag = "credential_card_${credential.id}"
            val card = bounds(cardTag)
            val contentCenterX = card.left.value + (width(card) - 14f) / 2f
            val contentRight = card.right.value - 14f
            val amount = bounds("minimal_balance_amount", cardTag)
            val name = bounds("credential_name_${credential.id}", cardTag)
            // 总额水平居中、完整可读、不贴右。
            assertEquals(
                "${credential.name} / ${metrics.first().value} 总额应在内容区水平居中",
                contentCenterX,
                (amount.left.value + amount.right.value) / 2f,
                1f,
            )
            assertNoVisualOverflow("minimal_balance_amount", cardTag)
            assertInside(amount, card, "总额 ${credential.name}")
            assertTrue("总额不贴右", contentRight - amount.right.value >= 10f)
            // 别名不进入总额区域，且留在卡片内。
            assertTrue(
                "别名不得进入总额区域：name=${name.right} amount=${amount.left}",
                name.right.value <= amount.left.value - 10f + 0.6f,
            )
            assertInside(name, card, "别名 ${credential.name}")
            assertAliasWordBoundaries(credential.id)
            val hasComposition = metrics.size > 1
            if (hasComposition) {
                val composition = bounds("minimal_balance_composition", cardTag)
                assertEquals(
                    "构成小字应右对齐到内容区右缘",
                    contentRight,
                    composition.right.value,
                    0.6f,
                )
                assertEquals(
                    "构成小字应距内容区底边 8dp",
                    card.bottom.value - 8f,
                    composition.bottom.value,
                    0.6f,
                )
                assertTrue(
                    "构成小字不得压到总额：amount=${amount.right} composition=${composition.left}",
                    composition.left.value >= amount.right.value + 10f - 0.6f,
                )
                assertInside(composition, card, "构成 ${credential.name}")
                // 构成可缩字或尾截断，但绝不换行、绝不越界。
                val layout = textLayouts("minimal_balance_composition", cardTag).single()
                assertEquals("构成小字应单行", 1, layout.lineCount)
                assertTrue(
                    "构成小字行宽不得超出节点宽",
                    layout.getLineRight(0) - layout.getLineLeft(0) <= layout.size.width + 1f,
                )
            } else {
                assertFalse("无构成时不渲染构成小字", hasTextTag("minimal_balance_composition", cardTag))
            }
        }
    }

    @Test
    fun `filled columns stay inside card in light and dark themes and at large font scale`() {
        val now = Instant.parse("2027-01-15T08:00:00Z")
        val three = credential("三列", ProviderId.Volcengine)
        val item = card(
            three,
            listOf(
                progress("fiveHour", "近 5 小时", 100.0, now.plusSeconds(4 * 3600 + 7 * 60 + 30)),
                progress("weekly", "周", 100.0, now.plusSeconds((5 * 24 + 3) * 3600 + 30)),
                progress("monthly", "月", 100.0, now.plusSeconds(11 * 86400 + 30)),
            ),
        )
        var dark by mutableStateOf(false)
        var scale by mutableStateOf(1f)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            MyTokenTheme(darkTheme = dark) {
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, scale),
                ) {
                    MinimalUsageCard(card = item, onOpen = {}, onRefresh = {}, now = now)
                }
            }
        }
        listOf(false to 1f, true to 1f, false to 1.5f).forEach { (darkTheme, fontScale) ->
            composeRule.runOnIdle {
                dark = darkTheme
                scale = fontScale
            }
            composeRule.waitForIdle()
            val dark = darkTheme
            val scale = fontScale
            val cardTag = "credential_card_${three.id}"
            assertCardContained(three.id, columnIds = listOf("fiveHour", "weekly", "monthly"))
            assertColumnGeometry(
                three.id,
                columnIds = listOf("fiveHour", "weekly", "monthly"),
                spacingDp = 10f,
                fill = true,
            )
            listOf("fiveHour", "weekly", "monthly").forEach { id ->
                assertTrue("倒计时 $id 必须保留", hasTextTag("minimal_reset_$id", cardTag))
                assertNoVisualOverflow("minimal_reset_$id", cardTag)
                assertNoVisualOverflow("minimal_percent_$id", cardTag)
                assertEquals("100%", textOf("minimal_percent_$id", cardTag))
            }
            val card = bounds(cardTag)
            assertTrue("卡片高度不应异常（dark=$dark scale=$scale）", height(card) in 51f..90f)
        }
    }

    private fun textOf(tag: String, cardTag: String): String =
        nodeInCard(cardTag, tag).fetchSemanticsNode().config[SemanticsProperties.Text]
            .joinToString("") { it.text }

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
