package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.MyTokenAdaptiveContent
import ai.routin.mytoken.core.ui.MyTokenTheme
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 极简模式别名列宽自适应（对齐 macOS PR #159）的 Compose 实测：
 * 卡宽 379dp（411dp 屏 − 左右 16dp）、密度 3（xxhdpi）、内容宽 365dp。
 * 别名自然宽来自 13.5sp 半粗 [MyTokenType.minimalAlias] 实测：
 * 亮-qq 34.33 / 小米 27.33 / GLM 28.67 / 火山方舟-主力 86.0 / 火山方舟-主力团队 112.67 /
 * 火山方舟团队主力凭证华东专用节点 215.33 / MiMo-办公室主力账号 133.67 /
 * StepFun 团队套餐-备用 139.0 / OpenDesign 73.67 / DeepSeek 企业主账号余额 158.0。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h1400dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MinimalAliasAdaptiveCardTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val now = Instant.parse("2027-01-15T08:00:00Z")

    private fun credential(
        name: String,
        provider: ProviderId,
        metadata: Map<CredentialMetadataKey, String> = emptyMap(),
    ) = Credential(
        id = UUID.randomUUID(),
        providerId = provider,
        credentialKind = CredentialKind.ApiKey,
        name = name,
        metadata = metadata,
        isEnabled = true,
    )

    private fun progress(id: String, label: String, percent: Int = 50, end: Instant = now.plusSeconds(3600)) =
        UsageMetric(
            id = id,
            label = label,
            used = BigDecimal(percent),
            limit = BigDecimal(100),
            remaining = BigDecimal(100 - percent),
            unit = UsageMetricUnit.Token,
            windowEnd = end,
            presentation = UsageMetricPresentation.Progress,
            semantic = UsageMetricSemantic.UsedQuota,
            healthState = UsageMetricHealthState.Normal,
        )

    private fun balance(value: String = "12.40", currency: String = "CNY") = UsageMetric(
        id = "balance",
        label = "可用余额",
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

    private fun card(credential: Credential, metrics: List<UsageMetric>) = CredentialCardUi(
        credential = credential,
        status = RefreshStatus.Ready,
        snapshot = UsageSnapshot(credentialId = credential.id, fetchedAt = now, metrics = metrics),
        isStale = false,
        error = null,
        freshness = Freshness(FreshnessLevel.JUST_NOW, "刚刚更新"),
    )

    private fun glm2(name: String) = card(
        credential(name, ProviderId.Glm),
        listOf(progress("five-hour", "5 小时用量", 68), progress("weekly", "每周用量", 12)),
    )

    private fun glm2Credential(name: String, percent: Int = 68) = card(
        credential(name, ProviderId.Glm),
        listOf(
            progress("five-hour", "5 小时用量", percent, now.plusSeconds((2 * 60 + 13) * 60)),
            progress("weekly", "每周用量", 12, now.plusSeconds((4 * 24 + 2) * 3600)),
        ),
    )

    private fun volcengine3(name: String) = card(
        credential(name, ProviderId.Volcengine),
        listOf(
            progress("fiveHour", "近 5 小时", 45, now.plusSeconds(4 * 3600 + 7 * 60)),
            progress("weekly", "周", 60, now.plusSeconds((5 * 24 + 3) * 3600)),
            progress("monthly", "月", 30, now.plusSeconds(11 * 86400)),
        ),
    )

    private fun xiaomi1(name: String) = card(
        credential(name, ProviderId.Xiaomi, mapOf(CredentialMetadataKey.UsageKind to "plan")),
        listOf(progress("plan-total", "套餐总量", 38, now.plusSeconds(12 * 86400))),
    )

    private fun deepSeekBalance(name: String, amount: String = "12.40") = card(
        credential(name, ProviderId.DeepSeek),
        listOf(
            balance(amount),
            currencyValue("toppedUpBalance", "充值余额", "10.00"),
            currencyValue("grantedBalance", "赠金余额", "2.40"),
        ),
    )

    private fun renderWithHost(
        cards: List<CredentialCardUi>,
        darkTheme: Boolean = false,
        fontScaleProvider: (() -> Float)? = null,
    ) {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val fontScale = fontScaleProvider?.invoke() ?: 1f
            MyTokenTheme(darkTheme = darkTheme) {
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale),
                ) {
                    MyTokenAdaptiveContent(maxWidth = 1440.dp) {
                        MinimalAliasLayoutHost(
                            cards = cards,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                cards.forEach { item ->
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
        }
    }

    private fun nodeInCard(cardTag: String, tag: String) =
        composeRule.onAllNodesWithTag(tag, useUnmergedTree = true)
            .filterToOne(hasAnyAncestor(hasTestTag(cardTag)))

    private fun bounds(tag: String, cardTag: String): DpRect =
        nodeInCard(cardTag, tag).getUnclippedBoundsInRoot()

    private fun cardBounds(cardTag: String): DpRect =
        composeRule.onNodeWithTag(cardTag).getUnclippedBoundsInRoot()

    private fun width(rect: DpRect): Float = rect.right.value - rect.left.value

    private fun cardTagOf(item: CredentialCardUi): String = "credential_card_${item.credential.id}"

    private fun aliasTagOf(item: CredentialCardUi): String = "credential_name_${item.credential.id}"

    /**
     * 断言一张 1–3 列进度卡的自适应几何：别名节点宽 = M，进度区左缘相对卡左 = 54 + M，
     * 进度区宽 = 365 − 54 − M，n 列各 (remaining − 10×(n−1)) / n，右缘距卡右 14dp。
     */
    private fun assertProgressCardGeometry(
        item: CredentialCardUi,
        columnIds: List<String>,
        expectedM: Float,
    ) {
        val cardTag = cardTagOf(item)
        val card = cardBounds(cardTag)
        val alias = bounds(aliasTagOf(item), cardTag)
        val columns = bounds("minimal_usage_columns", cardTag)
        assertEquals("${item.credential.name} 别名槽宽应为 M=$expectedM", expectedM, width(alias), 0.12f)
        val contentWidth = width(card) - 14f
        assertEquals("${item.credential.name} 卡宽应为 379dp", 379f, width(card), 0.6f)
        assertEquals(
            "${item.credential.name} 进度区左缘相对卡左 = 54 + M",
            54f + expectedM,
            columns.left.value - card.left.value,
            0.6f,
        )
        val remaining = contentWidth - 44f - 10f - expectedM
        assertEquals("${item.credential.name} 进度区宽 = 365 − 54 − M", remaining, width(columns), 0.6f)
        val expectedColumn = (remaining - 10f * (columnIds.size - 1)) / columnIds.size
        columnIds.forEach { id ->
            val col = bounds("minimal_column_$id", cardTag)
            assertEquals(
                "${item.credential.name} 列 $id 宽应为 ${expectedColumn}dp",
                expectedColumn,
                width(col),
                1.2f,
            )
            val bar = bounds("minimal_bar_$id", cardTag)
            assertEquals("${item.credential.name} 列 $id 进度条与列等宽", width(col), width(bar), 0.6f)
        }
        assertEquals("${item.credential.name} 进度区右缘距卡右 14dp", 14f, card.right.value - columns.right.value, 0.6f)
        columnIds.zipWithNext().forEach { (a, b) ->
            assertEquals(
                "${item.credential.name} 列距 10dp",
                10f,
                bounds("minimal_column_$b", cardTag).left.value - bounds("minimal_column_$a", cardTag).right.value,
                0.6f,
            )
        }
        // 别名不压进度区：别名右缘 + 10dp 间距 ≤ 进度区左缘。
        assertTrue(
            "${item.credential.name} 别名右缘 ${alias.right} 应在进度区左缘 ${columns.left} 左侧 10dp",
            alias.right.value <= columns.left.value - 10f + 0.6f,
        )
    }

    private fun assertAliasInsideSlot(item: CredentialCardUi, slotM: Float) {
        val cardTag = cardTagOf(item)
        val layout = aliasTextLayout(item)
        val text = layout.layoutInput.text.text
        assertEquals(item.credential.name, text)
        assertTrue("别名最多两行", layout.lineCount in 1..2)
        (0 until layout.lineCount).forEach { line ->
            val lineWidth = layout.getLineRight(line) - layout.getLineLeft(line)
            assertTrue(
                "别名 ${item.credential.name} 第 $line 行宽 $lineWidth 不应超过槽宽 ${layout.size.width}",
                lineWidth <= layout.size.width + 1f,
            )
        }
        val alias = bounds(aliasTagOf(item), cardTag)
        assertTrue(
            "别名 ${item.credential.name} 槽宽 ${width(alias)} 不应超过 M=$slotM",
            width(alias) <= slotM + 0.6f,
        )
        assertTrue("别名 ${item.credential.name} 至少显示 3 个字符", visibleCharCount(layout) >= 3)
    }

    private fun aliasTextLayout(item: CredentialCardUi): TextLayoutResult {
        val node = nodeInCard(cardTagOf(item), aliasTagOf(item)).fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult]?.action?.invoke(layouts)
        assertTrue("别名应有唯一文本布局", layouts.size == 1)
        return layouts.single()
    }

    private fun visibleCharCount(layout: TextLayoutResult): Int {
        var visible = 0
        for (line in 0 until layout.lineCount) {
            visible += (layout.getLineEnd(line, visibleEnd = true) - layout.getLineStart(line)).coerceAtLeast(0)
        }
        return visible
    }

    private fun cardDescription(cardTag: String): String =
        composeRule.onNodeWithTag(cardTag).fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription].joinToString("，")

    // ---- 场景 A：全短别名（K=3）→ M=48、remaining=263、x=102 ----

    @Test
    fun `all short aliases widen progress area and unify left edge`() {
        val two = glm2("亮-qq")
        val three = volcengine3("小米")
        val one = xiaomi1("GLM")
        renderWithHost(listOf(three, two, one))
        // 最长别名 34.33 → ceil(35.33)=36 → 夹到 MIN_ALIAS 48dp。
        assertProgressCardGeometry(three, listOf("fiveHour", "weekly", "monthly"), expectedM = 48f)
        assertProgressCardGeometry(two, listOf("five-hour", "weekly"), expectedM = 48f)
        assertProgressCardGeometry(one, listOf("plan-total"), expectedM = 48f)
        // 同帧所有进度卡进度区左缘一致（统一 x = 102dp）。
        val card3 = cardBounds(cardTagOf(three))
        val card2 = cardBounds(cardTagOf(two))
        val card1 = cardBounds(cardTagOf(one))
        val left3 = bounds("minimal_usage_columns", cardTagOf(three)).left.value - card3.left.value
        val left2 = bounds("minimal_usage_columns", cardTagOf(two)).left.value - card2.left.value
        val left1 = bounds("minimal_usage_columns", cardTagOf(one)).left.value - card1.left.value
        assertEquals(102f, left3, 0.6f)
        assertEquals(left3, left2, 0.2f)
        assertEquals(left3, left1, 0.2f)
        // 短别名列表的进度区明显宽于现状（现网 3 列 73dp、2 列 114.5dp、1 列 239dp）。
        assertTrue(width(bounds("minimal_column_fiveHour", cardTagOf(three))) > 80f)
        assertTrue(width(bounds("minimal_column_five-hour", cardTagOf(two))) > 120f)
        assertTrue(width(bounds("minimal_column_plan-total", cardTagOf(one))) > 260f)
        // 别名全部完整显示、不拆词、不溢出。
        listOf(two, three, one).forEach { item ->
            val layout = aliasTextLayout(item)
            assertFalse("短别名 ${item.credential.name} 不应被省略", layout.isLineEllipsized(layout.lineCount - 1))
            assertTrue(
                "短别名 ${item.credential.name} 应完整显示",
                visibleCharCount(layout) == item.credential.name.length,
            )
        }
        // TalkBack 仍读完整别名与各列合并语义。
        assertTrue(cardDescription(cardTagOf(three)).contains("小米，火山方舟"))
        assertTrue(cardDescription(cardTagOf(two)).contains("亮-qq，智谱 GLM"))
        assertTrue(cardDescription(cardTagOf(two)).contains("5 小时，已用 68%"))
    }

    // ---- 场景 B：混合别名（K=3）→ M=72 上限、remaining=239、x=126 ----

    @Test
    fun `mixed aliases cap at three column limit and keep unified left edge`() {
        val two = glm2("火山方舟-主力")
        val three = volcengine3("火山方舟-主力团队")
        renderWithHost(listOf(two, three))
        // 最长 112.67 → ceil(113.67)=114 → K=3 上限 72dp。
        assertProgressCardGeometry(three, listOf("fiveHour", "weekly", "monthly"), expectedM = 72f)
        assertProgressCardGeometry(two, listOf("five-hour", "weekly"), expectedM = 72f)
        // 触上限时 3 列列宽保持现网 73dp（411dp 卡口径不变形），2 列 114.5dp。
        assertEquals(73f, width(bounds("minimal_column_fiveHour", cardTagOf(three))), 1.2f)
        assertEquals(114.5f, width(bounds("minimal_column_five-hour", cardTagOf(two))), 1.2f)
        val cardLeft = cardBounds(cardTagOf(three)).left.value
        assertEquals(126f, bounds("minimal_usage_columns", cardTagOf(three)).left.value - cardLeft, 0.6f)
        // 超过 M 的长别名缩字/截断但不越槽、不压进度区。
        listOf(two, three).forEach { item -> assertAliasInsideSlot(item, slotM = 72f) }
    }

    // ---- 场景 C：超长别名（K=3）→ 触上限 M=72，进度列保持现网宽 ----

    @Test
    fun `overlong alias stays inside cap and never squeezes three columns`() {
        val long = volcengine3("火山方舟团队主力凭证华东专用节点")
        val short = glm2("GLM")
        renderWithHost(listOf(long, short))
        // 最长 215.33 → 217 → 夹到 K=3 上限 72dp；3 列 73dp 与现状一致。
        assertProgressCardGeometry(long, listOf("fiveHour", "weekly", "monthly"), expectedM = 72f)
        assertProgressCardGeometry(short, listOf("five-hour", "weekly"), expectedM = 72f)
        assertEquals(73f, width(bounds("minimal_column_fiveHour", cardTagOf(long))), 1.2f)
        assertAliasInsideSlot(long, slotM = 72f)
        // 完整别名可读途径：卡片 TalkBack 总述含完整别名。
        val description = cardDescription(cardTagOf(long))
        assertTrue("总述应包含完整别名：$description", description.contains("火山方舟团队主力凭证华东专用节点"))
        // 顶行百分比与倒计时仍在列内（100% + 4h07m 最坏顶行不溢出）。
        val percent = bounds("minimal_percent_fiveHour", cardTagOf(long))
        val reset = bounds("minimal_reset_fiveHour", cardTagOf(long))
        val column = bounds("minimal_column_fiveHour", cardTagOf(long))
        assertTrue(percent.left.value >= column.left.value - 0.6f)
        assertTrue(reset.right.value <= column.right.value + 0.6f)
        assertTrue(reset.left.value >= percent.right.value - 0.6f)
    }

    // ---- 场景 D1：单列（K=1）长别名 → M=135、remaining=176、x=189 ----

    @Test
    fun `single column long alias widens alias column and fills remaining progress area`() {
        val one = xiaomi1("MiMo-办公室主力账号")
        renderWithHost(listOf(one))
        // 最长 133.67 → ceil(134.67)=135，未触 K=1 上限 144dp。
        assertProgressCardGeometry(one, listOf("plan-total"), expectedM = 135f)
        assertEquals(176f, width(bounds("minimal_column_plan-total", cardTagOf(one))), 1.2f)
        // 进度区左缘 x = 54 + 135 = 189。
        val cardLeft = cardBounds(cardTagOf(one)).left.value
        assertEquals(189f, bounds("minimal_usage_columns", cardTagOf(one)).left.value - cardLeft, 0.6f)
        assertAliasInsideSlot(one, slotM = 135f)
        // 单列 135dp 槽内别名完整显示（原规则两行 / 缩字）。
        val layout = aliasTextLayout(one)
        assertFalse("单列长别名应完整显示", layout.isLineEllipsized(layout.lineCount - 1))
    }

    // ---- 场景 D2：双列长别名（K=2）→ M=104 上限、2 列 98.5dp；D2S 双列短 → 变宽 ----

    @Test
    fun `two column long alias caps at two column limit`() {
        val longTwo = glm2("StepFun 团队套餐-备用")
        renderWithHost(listOf(longTwo))
        // 最长 139 → 140 → 夹到 K=2 上限 104dp；remaining 207 → 2 列 (207−10)/2 = 98.5dp。
        assertProgressCardGeometry(longTwo, listOf("five-hour", "weekly"), expectedM = 104f)
        assertEquals(98.5f, width(bounds("minimal_column_five-hour", cardTagOf(longTwo))), 1.2f)
        assertAliasInsideSlot(longTwo, slotM = 104f)
    }

    @Test
    fun `two column short alias widens columns without touching cap`() {
        val shortTwo = glm2("OpenDesign")
        renderWithHost(listOf(shortTwo))
        // 最长 73.67 → 75，未触 K=2 上限 104；remaining 236 → 2 列 (236−10)/2 = 113dp。
        assertProgressCardGeometry(shortTwo, listOf("five-hour", "weekly"), expectedM = 75f)
        assertEquals(113f, width(bounds("minimal_column_five-hour", cardTagOf(shortTwo))), 1.2f)
    }

    // ---- 场景 E：余额 + 进度同屏（K=3）→ 余额别名槽 = min(M, 余额可用左槽) ----

    @Test
    fun `balance card caps alias slot at M without moving centered amount or composition`() {
        val balanceCard = deepSeekBalance("DeepSeek 企业主账号余额")
        val progressCard = volcengine3("火山方舟-主力")
        renderWithHost(listOf(balanceCard, progressCard))
        // 最长 158 → 159 → K=3 上限 72dp；进度卡统一 x = 126。
        assertProgressCardGeometry(progressCard, listOf("fiveHour", "weekly", "monthly"), expectedM = 72f)
        val cardTag = cardTagOf(balanceCard)
        val card = cardBounds(cardTag)
        val alias = bounds(aliasTagOf(balanceCard), cardTag)
        val amount = bounds("minimal_balance_amount", cardTag)
        val composition = bounds("minimal_balance_composition", cardTag)
        // 余额别名槽 = min(M=72, 余额左槽) = 72（余额左槽远宽于 72）。
        assertEquals("余额卡别名槽应封顶到 M=72", 72f, width(alias), 0.6f)
        assertTrue(
            "别名右缘 + 10dp ≤ 总额左缘",
            alias.right.value <= amount.left.value - 10f + 0.6f,
        )
        // 总额在内容区水平居中、构成右下角居右、不重叠。
        val contentCenter = card.left.value + (width(card) - 14f) / 2f
        assertEquals("余额总额仍在内容区居中", contentCenter, (amount.left.value + amount.right.value) / 2f, 1f)
        assertEquals("构成右对齐内容区右缘", card.right.value - 14f, composition.right.value, 0.6f)
        assertEquals("构成距底 8dp", card.bottom.value - 8f, composition.bottom.value, 0.6f)
        assertTrue("构成不压总额", composition.left.value >= amount.right.value + 10f - 0.6f)
        assertAliasInsideSlot(balanceCard, slotM = 72f)
        // 完整别名仍进 TalkBack 总述。
        assertTrue(cardDescription(cardTag).contains("DeepSeek 企业主账号余额"))
    }

    @Test
    fun `balance card slot min of raised M and available left slot keeps invariants`() {
        // K=1 长别名把 M 顶到 144dp，但大额余额使余额可让出左槽更窄 → 别名槽取 min。
        val balanceCard = deepSeekBalance("DeepSeek 企业主账号余额", amount = "123456.78")
        val single = xiaomi1("MiMo-办公室主力账号")
        renderWithHost(listOf(balanceCard, single))
        assertProgressCardGeometry(single, listOf("plan-total"), expectedM = 144f)
        val cardTag = cardTagOf(balanceCard)
        val card = cardBounds(cardTag)
        val alias = bounds(aliasTagOf(balanceCard), cardTag)
        val amount = bounds("minimal_balance_amount", cardTag)
        val composition = bounds("minimal_balance_composition", cardTag)
        val contentCenter = card.left.value + (width(card) - 14f) / 2f
        assertEquals("大额余额总额仍居中", contentCenter, (amount.left.value + amount.right.value) / 2f, 1.5f)
        assertTrue(
            "余额别名槽不得超过 M=144 且不得进入总额区域：aliasRight=${alias.right} amountLeft=${amount.left}",
            width(alias) <= 144f + 0.6f && alias.right.value <= amount.left.value - 10f + 0.6f,
        )
        assertTrue("构成不压总额", composition.left.value >= amount.right.value + 10f - 0.6f)
        assertEquals("构成仍右对齐内容区右缘", card.right.value - 14f, composition.right.value, 0.6f)
        assertAliasInsideSlot(balanceCard, slotM = 144f)
    }

    // ---- 动态重算：HomeScreen 列表变更（重命名 / 删卡 / 筛选 / 纯余额回退） ----

    @Test
    fun `home minimal list recomputes M when alias visible list changes`() {
        val short = glm2Credential("亮-qq")
        val three = volcengine3("小米")
        var cards by mutableStateOf(listOf(short, three))
        composeRule.setContent {
            MyTokenTheme {
                HomeScreen(
                    state = HomeUiState(
                        isLoading = false,
                        cards = cards,
                        groups = emptyList(),
                        credentialCount = cards.size,
                    ),
                    usageCardDensity = UsageCardDensity.MINIMAL,
                    onRefreshAll = {},
                    onRefreshCredential = {},
                    onOpenCredential = {},
                    onImportFromMac = {},
                    onAddManually = {},
                )
            }
        }
        fun activeAll(tag: String) = composeRule.onAllNodesWithTag(tag, useUnmergedTree = true)
            .filterToOne(hasAnyAncestor(hasTestTag("home_page_active")))
        fun activeInCard(cardTag: String, tag: String) = composeRule.onAllNodesWithTag(tag, useUnmergedTree = true)
            .filterToOne(
                hasAnyAncestor(hasTestTag(cardTag)) and hasAnyAncestor(hasTestTag("home_page_active")),
            )
        fun activeCard(cardTag: String) = activeAll(cardTag).getUnclippedBoundsInRoot()
        fun activeBounds(cardTag: String, tag: String) = activeInCard(cardTag, tag).getUnclippedBoundsInRoot()
        val shortCardTag = "credential_card_${short.credential.id}"
        val threeCardTag = "credential_card_${three.credential.id}"
        composeRule.waitUntil(5_000) {
            runCatching { activeCard(shortCardTag) }.isSuccess
        }
        // 初始：短别名列表 → M=48，进度区左缘相对卡左 102dp，别名槽 48dp。
        val cardLeft = activeCard(threeCardTag).left.value
        assertEquals(
            102f,
            activeBounds(threeCardTag, "minimal_usage_columns").left.value - cardLeft,
            1.5f,
        )
        val shortAlias = activeBounds(shortCardTag, "credential_name_${short.credential.id}")
        assertEquals(48f, shortAlias.right.value - shortAlias.left.value, 1.5f)

        // 重命名 short 为超长别名 → K=3 上限 M=72，进度区左缘回到 126dp，别名槽 = 72dp。
        composeRule.runOnIdle {
            cards = listOf(short.copy(credential = short.credential.copy(name = "火山方舟团队主力凭证华东专用节点")), three)
        }
        composeRule.waitForIdle()
        assertEquals(
            126f,
            activeBounds(threeCardTag, "minimal_usage_columns").left.value - cardLeft,
            1.5f,
        )
        val longAlias = activeBounds(shortCardTag, "credential_name_${short.credential.id}")
        assertEquals(72f, longAlias.right.value - longAlias.left.value, 1.5f)

        // 删掉超长卡 → 只剩短别名三列卡 → M 回到 48、x 回到 102。
        composeRule.runOnIdle { cards = listOf(three) }
        composeRule.waitForIdle()
        assertEquals(
            102f,
            activeBounds(threeCardTag, "minimal_usage_columns").left.value - cardLeft,
            1.5f,
        )

        // 只剩纯余额卡（长别名 + 小金额）→ 回退现状：别名不被封顶到 72dp，按余额左槽自然宽
        // （可用宽 = 总额左缘 − 10dp，远宽于 72）。
        val balanceCard = deepSeekBalance("DeepSeek 企业主账号余额")
        composeRule.runOnIdle { cards = listOf(balanceCard) }
        composeRule.waitForIdle()
        val balCardTag = "credential_card_${balanceCard.credential.id}"
        composeRule.waitUntil(5_000) {
            runCatching { activeBounds(balCardTag, "minimal_balance_amount") }.isSuccess
        }
        val balCard = activeCard(balCardTag)
        val amount = activeBounds(balCardTag, "minimal_balance_amount")
        assertEquals(
            "纯余额回退：总额仍居中",
            balCard.left.value + (balCard.right.value - balCard.left.value - 14f) / 2f,
            (amount.left.value + amount.right.value) / 2f,
            1.5f,
        )
        val balAlias = activeBounds(balCardTag, "credential_name_${balanceCard.credential.id}")
        assertTrue(
            "纯余额回退不把别名封顶到 72dp：槽宽 ${balAlias.right.value - balAlias.left.value}",
            balAlias.right.value - balAlias.left.value > 90f,
        )
        assertTrue(
            "纯余额回退别名仍不进入总额区域",
            balAlias.right.value <= amount.left.value - 10f + 1f,
        )
    }

    // ---- 大字体 1.3 / 1.5 / 2.0：不溢出、列宽不低于最低可读口径 ----

    @Test
    fun `adaptive aliases stay contained at font scale 1_3 1_5 and 2_0`() {
        val short = glm2("亮-qq")
        val mixed = volcengine3("火山方舟-主力团队")
        val long = glm2("火山方舟团队主力凭证华东专用节点")
        val single = xiaomi1("MiMo-办公室主力账号")
        val balanceCard = deepSeekBalance("DeepSeek 企业主账号余额")
        var fontScale by mutableStateOf(1f)
        renderWithHost(listOf(short, mixed, long, single, balanceCard), fontScaleProvider = { fontScale })
        listOf(1.3f, 1.5f, 2.0f).forEach { scale ->
            composeRule.runOnIdle { fontScale = scale }
            composeRule.waitForIdle()
            val root = composeRule.onRoot().getUnclippedBoundsInRoot()
            val cardTagOfMixed = cardTagOf(mixed)
            val cardBounds = cardBounds(cardTagOfMixed)
            assertTrue(
                "fontScale=$scale 卡片应在根内",
                cardBounds.left.value >= root.left.value - 1f &&
                    cardBounds.right.value <= root.right.value + 1f &&
                    cardBounds.top.value >= root.top.value - 1f,
            )
            assertTrue("fontScale=$scale 卡片高应 ≥52dp 且 ≤160dp", cardBounds.bottom.value - cardBounds.top.value in 51f..160f)
            // 大字体下别名自然宽增大：K 仍为 3，M 触上限 72dp，保持 3 列现网宽 73dp，不溢出。
            assertProgressCardGeometry(
                mixed,
                listOf("fiveHour", "weekly", "monthly"),
                expectedM = 72f,
            )
            listOf(short, mixed, long).forEach { item ->
                // 大字体下别名按既有缩字 / 两行规则不越槽、不压进度区。
                val layout = aliasTextLayout(item)
                assertTrue("fontScale=$scale 别名最多两行", layout.lineCount in 1..2)
                (0 until layout.lineCount).forEach { line ->
                    val lineWidth = layout.getLineRight(line) - layout.getLineLeft(line)
                    assertTrue(
                        "fontScale=$scale 别名第 $line 行宽 $lineWidth 不应超过槽宽 ${layout.size.width}",
                        lineWidth <= layout.size.width + 1f,
                    )
                }
                val alias = bounds(aliasTagOf(item), cardTagOf(item))
                val columns = bounds("minimal_usage_columns", cardTagOf(item))
                assertTrue(
                    "fontScale=$scale 别名不压进度区",
                    alias.right.value <= columns.left.value - 10f + 0.6f,
                )
            }
            // 单列 1 列在 2.0 下仍不低于最低可读列宽 56dp；余额卡不变量保持。
            val singleColumns = bounds("minimal_usage_columns", cardTagOf(single))
            val singleCol = bounds("minimal_column_plan-total", cardTagOf(single))
            assertTrue(
                "fontScale=$scale 单列列宽 ${width(singleCol)} ≥ 56dp",
                width(singleCol) >= 56f - 0.6f,
            )
            assertTrue(
                "fontScale=$scale 单列进度区右缘距卡右 14dp",
                kotlin.math.abs(
                    cardBounds(cardTagOf(single)).right.value - singleColumns.right.value - 14f,
                ) <= 0.6f,
            )
            val balTag = cardTagOf(balanceCard)
            val balCard = cardBounds(balTag)
            val balAlias = bounds(aliasTagOf(balanceCard), balTag)
            val amount = bounds("minimal_balance_amount", balTag)
            val composition = bounds("minimal_balance_composition", balTag)
            assertTrue(
                "fontScale=$scale 余额别名不得进入总额区域",
                balAlias.right.value <= amount.left.value - 10f + 0.6f,
            )
            assertEquals(
                "fontScale=$scale 余额总额仍居中",
                balCard.left.value + (width(balCard) - 14f) / 2f,
                (amount.left.value + amount.right.value) / 2f,
                1.5f,
            )
            assertTrue(
                "fontScale=$scale 构成不压总额",
                composition.left.value >= amount.right.value + 10f - 0.6f,
            )
            assertEquals(
                "fontScale=$scale 构成仍右对齐内容区右缘",
                balCard.right.value - 14f,
                composition.right.value,
                0.6f,
            )
        }
    }

    // ---- 源码结构：自适应入口与回退 ----

    @Test
    fun `source wires adaptive layout host local and alias cap`() {
        val viewSource = sourceFileText("MinimalUsageCardView.kt")
        val layoutSource = sourceFileText("MinimalUsageCardAliasLayout.kt")
        val homeSource = sourceFileText("HomeScreen.kt")
        val wideSource = sourceFileText("WideHomeLayout.kt")
        assertTrue(viewSource.contains("LocalMinimalAliasLayout.current"))
        assertTrue(viewSource.contains("aliasLayout.aliasColumnWidth"))
        assertTrue(viewSource.contains("aliasWidthCapPx"))
        assertTrue(viewSource.contains("fun adaptiveAliasWidth("))
        assertTrue(viewSource.contains("fun maxAliasLimit("))
        assertTrue(viewSource.contains("fun progressMin("))
        assertTrue(layoutSource.contains("val LocalMinimalAliasLayout"))
        assertTrue(layoutSource.contains("fun MinimalAliasLayoutHost("))
        assertTrue(homeSource.contains("MinimalAliasLayoutHost("))
        assertTrue(wideSource.contains("MinimalAliasLayoutHost("))
        // 不新增依赖 / 外链资源；不写死别名槽为 72 在进度区计算里（改为 aliasSlotPx）。
        assertTrue(viewSource.contains("- logoPx - gapPx - aliasSlotPx"))
    }
}

private fun sourceFileText(name: String): String {
    val workingDir = File(System.getProperty("user.dir") ?: "/tmp")
    val candidates = listOf(
        workingDir.resolve("src/main/kotlin/ai/routin/mytoken/feature/home/$name"),
        workingDir.resolve("android/feature-home/src/main/kotlin/ai/routin/mytoken/feature/home/$name"),
    )
    val file = candidates.firstOrNull(File::isFile) ?: throw AssertionError("找不到源文件：$name")
    return file.readText()
}
