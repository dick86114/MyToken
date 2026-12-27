package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenAdaptiveContent
import ai.routin.mytoken.core.ui.MyTokenTheme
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHasNoClickAction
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
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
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
import org.robolectric.shadows.ShadowToast

private class FakeUriHandler : UriHandler {
    val opened = mutableListOf<String>()
    override fun openUri(uri: String) {
        opened += uri
    }
}

private class ThrowingUriHandler : UriHandler {
    override fun openUri(uri: String) {
        throw IllegalStateException("no browser")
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
        if (cardTag == null) {
            composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        } else {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true)
                .filterToOne(hasAnyAncestor(hasTestTag(cardTag)))
        }

    private fun bounds(tag: String, cardTag: String? = null): DpRect =
        nodeInCard(cardTag, tag).getUnclippedBoundsInRoot()

    private fun width(b: DpRect): Float = b.right.value - b.left.value
    private fun height(b: DpRect): Float = b.bottom.value - b.top.value
    private fun centerY(b: DpRect): Float = (b.top.value + b.bottom.value) / 2f

    private fun textLayouts(tag: String, cardTag: String? = null): List<TextLayoutResult> {
        val node = nodeInCard(cardTag, tag).fetchSemanticsNode()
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
            assertEquals(
                "文本 $tag 应完整排版，不应被截断/省略（text=$text layoutW=${layout.size.width} lineEnd=${layout.getLineEnd(lastLine)} lineW=${layout.getLineRight(lastLine) - layout.getLineLeft(lastLine)}）",
                text.length,
                layout.getLineEnd(lastLine),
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
                composeRule.onAllNodesWithTag(tag, useUnmergedTree = true)
                    .filterToOne(hasAnyAncestor(hasTestTag(cardTag)))
                    .fetchSemanticsNode()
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

    private fun assertSingleLineContained(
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
                val reset = bounds(resetTag, cardTag)
                assertInside(reset, column, "倒计时 $resetTag")
                assertTrue(
                    "标签 $labelTag 与倒计时 $resetTag 不应重叠",
                    bounds(labelTag, cardTag).right.value <= reset.left.value + 0.5f,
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
        uriHandler: UriHandler = FakeUriHandler(),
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
    fun `single row layout order no percent no status dot no share and touch targets`() {
        val uriHandler = FakeUriHandler()
        val credential = credential("主账号", ProviderId.Glm)
        val item = card(
            credential,
            metrics = listOf(
                progress("five-hour", "5 小时用量", 68.0, endInMinutes(2 * 60 + 13)),
                progress("weekly", "每周用量", 12.0, endInDaysHours(4, 2)),
            ),
        )
        var opened = false
        renderMinimal(listOf(item), uriHandler = uriHandler, onOpen = { opened = true })

        val cardTag = "credential_card_${credential.id}"
        val cardBounds = bounds(cardTag)
        // 目标高度约 40–48dp。
        assertTrue("整卡高度应约 48dp，实际 ${height(cardBounds)}", height(cardBounds) in 44f..52f)

        // 顺序：logo → 别名 → 刷新 → 用量列；整卡单行垂直居中。
        val logo = bounds("minimal_logo_${credential.id}")
        val name = bounds("credential_name_${credential.id}")
        val refresh = bounds("credential_refresh_${credential.id}")
        val columns = bounds("minimal_usage_columns")
        val ordered = listOf(
            "logo" to logo,
            "别名" to name,
            "刷新" to refresh,
            "用量列" to columns,
        )
        ordered.zipWithNext().forEach { (a, b) ->
            assertTrue("${a.first} 应在 ${b.first} 左侧：${a.second.right} vs ${b.second.left}", a.second.right.value <= b.second.left.value + 0.5f)
        }
        ordered.forEach { (label, b) ->
            assertEquals("$label 应与整卡垂直居中", centerY(cardBounds), centerY(b), 2.5f)
        }

        // 触控目标：logo 与常驻紧凑刷新均 ≥40dp 宽、48dp 高。
        assertTrue("logo 触控宽 ≥40dp，实际 ${width(logo)}", width(logo) >= 40f)
        assertTrue("logo 触控高 ≥48dp，实际 ${height(logo)}", height(logo) >= 48f)
        assertTrue("刷新触控宽 ≥40dp，实际 ${width(refresh)}", width(refresh) >= 40f)
        assertTrue("刷新触控高 ≥48dp，实际 ${height(refresh)}", height(refresh) >= 48f)

        // 无状态圆点、无分享/跳转按钮。
        assertEquals(0, composeRule.onAllNodesWithTag("credential_status_dot_${credential.id}", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("正常", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithContentDescription("分享", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithContentDescription("跳转", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)

        // 进度列：周期标签 + 紧凑倒计时 + 短横条，不显示百分比数字/数值文本。
        assertEquals(0, composeRule.onAllNodesWithText("%", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        assertFalse(hasTextTag("minimal_value_five-hour"))
        assertFalse(hasTextTag("minimal_value_weekly"))
        composeRule.onNodeWithTag("minimal_label_five-hour", useUnmergedTree = true).assertTextEquals("5h")
        composeRule.onNodeWithTag("minimal_reset_five-hour", useUnmergedTree = true).assertTextEquals("剩 2h13m")
        composeRule.onNodeWithTag("minimal_label_weekly", useUnmergedTree = true).assertTextEquals("周")
        composeRule.onNodeWithTag("minimal_reset_weekly", useUnmergedTree = true).assertTextEquals("剩 4d02h")
        composeRule.onNodeWithTag("minimal_bar_five-hour", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("minimal_bar_weekly", useUnmergedTree = true).assertExists()

        // TalkBack：卡片总述含别名、供应商、状态、各周期百分比与倒计时。
        composeRule.onNodeWithTag(cardTag)
            .assertContentDescriptionContains(
                "主账号，智谱 GLM，正常，5h 68%，剩 2h13m，周 12%，剩 4d02h",
                substring = true,
            )
        // 装饰性进度条不重复朗读：百分比只出现在卡片总述一处。
        assertEquals(
            1,
            composeRule.onAllNodesWithContentDescription("5h 68%", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
        // 合并语义只保留卡片总述：子展示文本/单位内容描述不能重复进入合并节点。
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
        // logo 与刷新带独立无障碍描述；点击 logo 打开默认控制台且不触发进入详情。
        composeRule.onNodeWithTag("minimal_logo_${credential.id}")
            .assertContentDescriptionContains("打开 智谱 GLM 官网")
        composeRule.onNodeWithTag("credential_refresh_${credential.id}")
            .assertContentDescriptionContains("刷新 主账号")
        composeRule.onNodeWithTag("minimal_logo_${credential.id}").performClick()
        assertEquals(listOf("https://open.bigmodel.cn"), uriHandler.opened)
        assertFalse(opened)
    }

    @Test
    fun `logo uses website url first falls back to default and disables when neither exists`() {
        val uriHandler = FakeUriHandler()
        val custom = credential("GLM 自定义", ProviderId.Glm, website = "https://custom.example.com/console")
        val noDestination = credential("自建 New API", ProviderId.NewAPI)
        val invalidWebsite = credential("非法官网", ProviderId.Glm, website = "javascript:alert(1)")
        val cards = listOf(
            card(custom, listOf(balance("10.00"))),
            card(noDestination, listOf(balance("10.00"))),
            card(invalidWebsite, listOf(balance("10.00"))),
        )
        var openedId: UUID? = null
        var refreshedId: UUID? = null
        renderMinimal(
            cards,
            uriHandler = uriHandler,
            onOpen = { openedId = it },
            onRefresh = { refreshedId = it },
        )

        composeRule.onNodeWithTag("minimal_logo_${custom.id}").performClick()
        assertEquals(listOf("https://custom.example.com/console"), uriHandler.opened)
        assertEquals(null, openedId)

        // 官网与默认控制台均无：logo 不可点且不出现「打开官网」描述。
        composeRule.onNodeWithTag("minimal_logo_${noDestination.id}", useUnmergedTree = true)
            .assertHasNoClickAction()
        assertEquals(
            0,
            composeRule.onAllNodesWithContentDescription("打开 New API 官网", useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )

        // 非 http/https 或 host 为空的官网同样不可点，也不回退默认控制台。
        val invalidLogo = composeRule.onNodeWithTag("minimal_logo_${invalidWebsite.id}", useUnmergedTree = true)
        invalidLogo.assertHasNoClickAction()
        val invalidLogoNode = invalidLogo.fetchSemanticsNode()
        val invalidLogoDescriptions = if (invalidLogoNode.config.contains(SemanticsProperties.ContentDescription)) {
            invalidLogoNode.config[SemanticsProperties.ContentDescription]
        } else {
            emptyList()
        }
        assertTrue(
            "非法官网不应出现打开官网描述：$invalidLogoDescriptions",
            invalidLogoDescriptions.none { it.contains("打开") },
        )

        // 卡片其余区域进入详情；刷新按钮触发单卡刷新。
        composeRule.onNodeWithTag("credential_card_${custom.id}").performClick()
        assertEquals(custom.id, openedId)
        composeRule.onNodeWithTag("credential_refresh_${custom.id}").performClick()
        assertEquals(custom.id, refreshedId)
    }

    @Test
    fun `logo open failure shows a toast instead of crashing`() {
        val credential = credential("GLM 官网失败", ProviderId.Glm)
        renderMinimal(
            listOf(card(credential, listOf(balance("10.00")))),
            uriHandler = ThrowingUriHandler(),
        )
        composeRule.onNodeWithTag("minimal_logo_${credential.id}").performClick()
        assertEquals("无法打开浏览器", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `refresh button is always visible clicks refresh and disables while loading`() {
        val credential = credential("刷新账号", ProviderId.Routin)
        var refreshes = 0
        renderMinimal(
            listOf(card(credential, listOf(progress("fiveHour", "5 小时", 20.0, endInMinutes(60))))),
            onRefresh = { refreshes += 1 },
        )
        composeRule.onNodeWithTag("credential_refresh_${credential.id}")
            .assertContentDescriptionContains("刷新 刷新账号")
            .performClick()
        assertEquals(1, refreshes)
        composeRule.onNodeWithTag("credential_refresh_icon_${credential.id}", useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun `loading shows single-line skeleton and disables refresh`() {
        val credential = credential("加载中", ProviderId.Routin)
        var refreshes = 0
        val loading = card(
            credential,
            metrics = emptyList(),
            status = RefreshStatus.Loading,
            hasSnapshot = false,
        )
        renderMinimal(listOf(loading), onRefresh = { refreshes += 1 })

        composeRule.onNodeWithTag("minimal_card_skeleton", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("credential_refresh_${credential.id}")
            .assertContentDescriptionContains("刷新 加载中")
            .assertIsNotEnabled()
            .performClick()
        composeRule.onNodeWithTag("credential_refresh_icon_${credential.id}", useUnmergedTree = true)
            .assertExists()
        val cardBounds = bounds("credential_card_${credential.id}")
        assertTrue("骨架单行高度应约 48dp，实际 ${height(cardBounds)}", height(cardBounds) in 44f..52f)
        assertEquals("加载中刷新按钮不应触发回调", 0, refreshes)
    }

    @Test
    fun `empty ready card shows no data text and talkback description`() {
        val credential = credential("空态账号", ProviderId.Glm)
        val item = card(
            credential,
            metrics = emptyList(),
            status = RefreshStatus.Ready,
            hasSnapshot = false,
        )
        renderMinimal(listOf(item))
        composeRule.onNodeWithTag("minimal_status_text", useUnmergedTree = true)
            .assertTextEquals("暂无用量数据")
        composeRule.onNodeWithTag("credential_card_${credential.id}")
            .assertContentDescriptionContains("空态账号，智谱 GLM，暂无用量数据", substring = true)
        assertEquals(
            0,
            composeRule.onAllNodesWithContentDescription("正常", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
        val mergedCard = composeRule.onNodeWithTag("credential_card_${credential.id}").fetchSemanticsNode()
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
    fun `disabled credential disables refresh without calling callback`() {
        val credential = credential("停用账号", ProviderId.Glm).copy(isEnabled = false)
        var refreshes = 0
        renderMinimal(
            listOf(
                card(
                    credential,
                    listOf(progress("five-hour", "5 小时用量", 20.0, endInMinutes(60))),
                ),
            ),
            onRefresh = { refreshes += 1 },
        )
        composeRule.onNodeWithTag("credential_refresh_${credential.id}")
            .assertIsNotEnabled()
            .performClick()
        assertEquals(0, refreshes)
    }

    @Test
    fun `failure state shows badge and logo opens failure details instead of website`() {
        val uriHandler = FakeUriHandler()
        val credential = credential("失败账号", ProviderId.Glm, website = "https://custom.example.com")
        var retries = 0
        val failed = card(
            credential,
            metrics = listOf(
                progress("five-hour", "5 小时用量", 42.0, endInMinutes(2 * 60 + 13)),
            ),
            status = RefreshStatus.Failed,
            error = AppError.Authentication("凭证无效"),
            isStale = true,
        )
        renderMinimal(listOf(failed), uriHandler = uriHandler, onRetry = { retries += 1 })

        composeRule.onNodeWithTag("minimal_logo_failure_badge_${credential.id}", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithTag("credential_card_${credential.id}")
            .assertContentDescriptionContains("更新失败", substring = true)
        composeRule.onNodeWithTag("minimal_logo_${credential.id}")
            .assertContentDescriptionContains("查看刷新失败详情")
            .performClick()

        assertTrue("失败态点击 logo 不应打开官网", uriHandler.opened.isEmpty())
        composeRule.onNodeWithText("刷新失败").assertIsDisplayed()
        composeRule.onNodeWithText("凭证无效").assertIsDisplayed()
        composeRule.onNodeWithText("重试").performClick()
        assertEquals(1, retries)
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
    fun `balance variant shows large amount and composition with compact points unit`() {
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
        assertTrue("余额型卡高度应约 48dp，实际 ${height(deepSeekBounds)}", height(deepSeekBounds) in 44f..52f)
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
        // Grsai 合并节点只保留总述里的精确「3,800 积分」，不重复合并可见「3.8k 积分」。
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
    fun `aggregate provider keeps windows and puts balance small at row end`() {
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
        composeRule.onNodeWithTag("minimal_trailing_balance", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("minimal_trailing_balance_amount", useUnmergedTree = true)
            .assertTextEquals("$1.20")
        composeRule.onNodeWithTag("credential_card_${openDesign.id}")
            .assertContentDescriptionContains("余额 $1.20", substring = true)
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
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h900dp")
    fun `411dp alias remains readable instead of truncating to two or three chars`() {
        val glm = credential("GLM 主账号", ProviderId.Glm)
        val openDesign = credential("OpenDesign 主账号", ProviderId.OpenDesign)
        val volcengine = credential("火山方舟主账号", ProviderId.Volcengine)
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
            ),
        )
        assertSingleLineContained(glm.id, columnIds = listOf("five-hour", "weekly"))
        assertSingleLineContained(openDesign.id, columnIds = listOf("five-hour", "weekly"))
        assertSingleLineContained(volcengine.id, columnIds = listOf("fiveHour", "weekly", "monthly"))
        listOf(glm, openDesign, volcengine).forEach { credential ->
            val visible = visibleCharCount(credential.id)
            val expected = minOf(8, credential.name.length)
            assertTrue(
                "411dp 别名 ${credential.name} 可见字符 $visible 应 ≥$expected",
                visible >= expected,
            )
            assertTrue(
                "411dp 别名 ${credential.name} 不应被截到 3 字符以内",
                visible > 3,
            )
        }
        // GLM 主账号 7 字符短别名应完整可见；OpenDesign 长别名至少 8 字符可读。
        assertEquals(glm.name.length, visibleCharCount(glm.id))
        assertTrue(visibleCharCount(openDesign.id) >= 8)
    }

    @Test
    @Config(qualifiers = "w360dp-h1200dp")
    fun `360dp narrow screen keeps columns inside card without overlap or clipping`() {
        val glm = credential("GLM 主账号", ProviderId.Glm)
        val volcengine = credential("火山方舟主账号", ProviderId.Volcengine)
        val newApi = credential("New API 一百零八层代理超长名称账号", ProviderId.NewAPI)
        val miniMax = credential("MiniMax 按量账号", ProviderId.MiniMax)
        val openDesign = credential("OpenDesign", ProviderId.OpenDesign)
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

        assertSingleLineContained(glm.id, columnIds = listOf("five-hour", "weekly"))
        // 360dp 标准字体下 GLM 双列的倒计时应完整保留。
        assertTrue(hasTextTag("minimal_reset_five-hour", "credential_card_${glm.id}"))
        assertSingleLineContained(volcengine.id, columnIds = listOf("fiveHour", "weekly", "monthly"))
        assertSingleLineContained(newApi.id, columnIds = listOf("today-token", "one-day-token", "seven-day-token", "thirty-day-token"))
        assertSingleLineContained(openDesign.id, columnIds = listOf("five-hour", "weekly"))
        // 窄屏别名至少可读 6 个字符，不被截到 2–3 字符。
        listOf(glm, volcengine, newApi, openDesign).forEach { credential ->
            val visible = visibleCharCount(credential.id)
            assertTrue(
                "360dp 别名 ${credential.name} 可见字符 $visible 应 ≥6",
                visible >= 6,
            )
        }

        val miniMaxCard = bounds("credential_card_${miniMax.id}")
        assertTrue("窄屏别名不挤出卡片", bounds("credential_name_${miniMax.id}").right.value <= miniMaxCard.right.value + 1f)
        composeRule.onNodeWithTag("minimal_balance_amount", useUnmergedTree = true).assertTextEquals("¥12.40")
        composeRule.onNodeWithTag("minimal_balance_composition", useUnmergedTree = true).assertExists()
        assertNoVisualOverflow("minimal_balance_composition")
        assertInside(bounds("minimal_balance_amount"), miniMaxCard, "余额大字")
        assertInside(bounds("minimal_balance_composition"), miniMaxCard, "余额构成")
    }

    @Test
    @Config(qualifiers = "w360dp-h1400dp")
    fun `360dp large font scale keeps minimal cards contained without clipping`() {
        val glm = credential("GLM 主账号", ProviderId.Glm)
        val volcengine = credential("火山方舟主账号", ProviderId.Volcengine)
        val newApi = credential("New API 超长名称账号", ProviderId.NewAPI)
        val miniMax = credential("MiniMax 按量账号", ProviderId.MiniMax)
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

        listOf(1.3f, 1.5f).forEach { scale ->
            composeRule.runOnIdle { fontScale = scale }
            composeRule.waitForIdle()
            assertSingleLineContained(glm.id, columnIds = listOf("five-hour", "weekly"))
            assertSingleLineContained(volcengine.id, columnIds = listOf("fiveHour", "weekly", "monthly"))
            assertSingleLineContained(newApi.id, columnIds = listOf("today-token", "one-day-token", "seven-day-token", "thirty-day-token"))
            val miniMaxCard = bounds("credential_card_${miniMax.id}")
            val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
            assertInside(miniMaxCard, rootBounds, "fontScale=$scale 余额卡")
            assertTrue("fontScale=$scale 余额卡高度不应异常 ${height(miniMaxCard)}", height(miniMaxCard) in 44f..120f)
            assertInside(bounds("minimal_balance_amount"), miniMaxCard, "fontScale=$scale 余额大字")
            assertInside(bounds("minimal_balance_composition"), miniMaxCard, "fontScale=$scale 余额构成")
            assertNoVisualOverflow("minimal_balance_amount")
            assertNoVisualOverflow("minimal_balance_composition")
            // 别名至少可读 6 个字符、允许两行/省略号收尾，但不得越过卡片边界。
            assertTrue(
                "fontScale=$scale 别名不应挤出卡片",
                bounds("credential_name_${miniMax.id}").right.value <= miniMaxCard.right.value + 1f,
            )
            listOf(glm, volcengine, newApi, miniMax).forEach { credential ->
                val visible = visibleCharCount(credential.id)
                assertTrue(
                    "fontScale=$scale 别名 ${credential.name} 可见字符 $visible 应 ≥6",
                    visible >= 6,
                )
                assertAliasInsideCard(
                    credential.id,
                    columnIds = when (credential.id) {
                        glm.id -> listOf("five-hour", "weekly")
                        volcengine.id -> listOf("fiveHour", "weekly", "monthly")
                        newApi.id -> listOf("today-token", "one-day-token", "seven-day-token", "thirty-day-token")
                        else -> emptyList()
                    },
                )
            }
            // 触控目标在放大字体下仍达标。
            assertTrue(width(bounds("minimal_logo_${glm.id}")) >= 40f)
            assertTrue(width(bounds("credential_refresh_${glm.id}")) >= 40f)
            assertTrue(height(bounds("credential_refresh_${glm.id}")) >= 48f)
        }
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
    }
}
