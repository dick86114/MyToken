package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.model.UsageMetricUnit
import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.domain.usage.RefreshStatus
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 极简模式别名列宽自适应纯函数（对齐 macOS PR #159；Android 411dp 卡宽口径）。 */
class MinimalUsageCardAliasLayoutTest {
    // 屏幕 w411dp 经 MyTokenAdaptiveContent 左右各 16dp 后的卡片宽 379dp（内容宽 365 = 379 − 14）。
    private val cardWidth379 = 379.dp
    private val content379 = 365.dp
    // 412dp 卡（历史 C1 口径测试显式宽度）：内容宽 398，现网进度区 272（3×84+2×10）。
    private val content412 = 398.dp
    // 360dp 屏：卡片宽 328dp，内容宽 314。
    private val content328 = 314.dp
    // 宽屏极简限宽 720dp。
    private val content720 = 706.dp

    private val now = Instant.parse("2027-01-15T08:00:00Z")

    private fun progress(id: String, label: String, percent: Int = 50) = UsageMetric(
        id = id,
        label = label,
        used = BigDecimal(percent),
        limit = BigDecimal(100),
        remaining = BigDecimal(100 - percent),
        unit = UsageMetricUnit.Token,
        windowEnd = now.plusSeconds(3600),
        presentation = UsageMetricPresentation.Progress,
        semantic = UsageMetricSemantic.UsedQuota,
        healthState = UsageMetricHealthState.Normal,
    )

    private fun balance(value: String = "12.40") = UsageMetric(
        id = "balance",
        label = "可用余额",
        value = BigDecimal(value),
        unit = UsageMetricUnit.Currency,
        presentation = UsageMetricPresentation.Balance,
        semantic = UsageMetricSemantic.Balance,
        currencyCode = "CNY",
        healthState = UsageMetricHealthState.Normal,
    )

    private fun tokenValue(id: String, value: String = "1234567") = UsageMetric(
        id = id,
        label = "Token",
        value = BigDecimal(value),
        unit = UsageMetricUnit.Token,
        presentation = UsageMetricPresentation.Value,
        semantic = UsageMetricSemantic.Value,
        healthState = UsageMetricHealthState.Normal,
    )

    private fun card(
        name: String,
        provider: ProviderId = ProviderId.Glm,
        metrics: List<UsageMetric>,
        metadata: Map<CredentialMetadataKey, String> = emptyMap(),
        hasSnapshot: Boolean = true,
    ): CredentialCardUi {
        val credential = Credential(
            id = UUID.randomUUID(),
            providerId = provider,
            credentialKind = CredentialKind.ApiKey,
            name = name,
            metadata = metadata,
            isEnabled = true,
        )
        return CredentialCardUi(
            credential = credential,
            status = RefreshStatus.Ready,
            snapshot = if (hasSnapshot) {
                UsageSnapshot(credentialId = credential.id, fetchedAt = now, metrics = metrics)
            } else {
                null
            },
            isStale = false,
            error = null,
            freshness = Freshness(FreshnessLevel.JUST_NOW, "刚刚更新"),
        )
    }

    private fun glm2(name: String) = card(
        name,
        ProviderId.Glm,
        listOf(progress("five-hour", "5 小时用量"), progress("weekly", "每周用量")),
    )

    private fun volcengine3(name: String) = card(
        name,
        ProviderId.Volcengine,
        listOf(
            progress("fiveHour", "近 5 小时"),
            progress("weekly", "周"),
            progress("monthly", "月"),
        ),
    )

    private fun xiaomi1(name: String) = card(
        name,
        ProviderId.Xiaomi,
        listOf(progress("plan-total", "套餐总量")),
        metadata = mapOf(CredentialMetadataKey.UsageKind to "plan"),
    )

    private fun newApi4(name: String) = card(
        name,
        ProviderId.NewAPI,
        listOf(
            tokenValue("today-token"),
            tokenValue("one-day-token"),
            tokenValue("seven-day-token"),
            tokenValue("thirty-day-token"),
        ),
    )

    private fun deepSeekBalance(name: String, value: String = "12.40") = card(
        name,
        ProviderId.DeepSeek,
        listOf(balance(value)),
    )

    @Test
    fun `constants match Android minimal card tokens`() {
        assertEquals(48.dp, MinimalUsageCardMetrics.aliasColumnMin)
        assertEquals(56.dp, MinimalUsageCardMetrics.progressColumnMin)
        assertEquals(72.dp, MinimalUsageCardMetrics.aliasSlotWidth)
        assertEquals(44.dp, MinimalUsageCardMetrics.logoButtonWidth)
        assertEquals(10.dp, MinimalUsageCardMetrics.leftRightGap)
        assertEquals(14.dp, MinimalUsageCardMetrics.cardEndPadding)
        // 回退现状：M = 72，进度区 = contentWidth − 44 − 10 − 72。
        assertEquals(239.dp, MinimalUsageCardMetrics.fallbackProgressAreaWidth(content379))
        assertEquals(272.dp, MinimalUsageCardMetrics.fallbackProgressAreaWidth(content412))
        assertEquals(188.dp, MinimalUsageCardMetrics.fallbackProgressAreaWidth(content328))
        assertTrue(MinimalAliasLayout.Legacy.isFallback)
        assertEquals(0, MinimalAliasLayout.Legacy.maxColumns)
        assertEquals(72.dp, MinimalAliasLayout.Legacy.aliasColumnWidth)
    }

    @Test
    fun `progressMin and maxAliasLimit match Android width table`() {
        // w411dp 屏幕（卡 379 / 内容 365 / 现网进度区 239）：K=3 保持现网 239；K=2 −32；K=1 −72。
        assertEquals(239.dp, MinimalUsageCardMetrics.progressMin(3, content379))
        assertEquals(207.dp, MinimalUsageCardMetrics.progressMin(2, content379))
        assertEquals(167.dp, MinimalUsageCardMetrics.progressMin(1, content379))
        assertEquals(72.dp, MinimalUsageCardMetrics.maxAliasLimit(3, content379))
        assertEquals(104.dp, MinimalUsageCardMetrics.maxAliasLimit(2, content379))
        assertEquals(144.dp, MinimalUsageCardMetrics.maxAliasLimit(1, content379))

        // 412dp 卡与 macOS progressMin 240/200 同值：272 / 240 / 200 → M 上限 72 / 104 / 144。
        assertEquals(272.dp, MinimalUsageCardMetrics.progressMin(3, content412))
        assertEquals(240.dp, MinimalUsageCardMetrics.progressMin(2, content412))
        assertEquals(200.dp, MinimalUsageCardMetrics.progressMin(1, content412))
        assertEquals(72.dp, MinimalUsageCardMetrics.maxAliasLimit(3, content412))
        assertEquals(104.dp, MinimalUsageCardMetrics.maxAliasLimit(2, content412))
        assertEquals(144.dp, MinimalUsageCardMetrics.maxAliasLimit(1, content412))

        // 360dp 屏（卡 328 / 内容 314 / 现网进度区 188）：188 / 156 / 116 → M 上限 72 / 104 / 144。
        assertEquals(188.dp, MinimalUsageCardMetrics.progressMin(3, content328))
        assertEquals(156.dp, MinimalUsageCardMetrics.progressMin(2, content328))
        assertEquals(116.dp, MinimalUsageCardMetrics.progressMin(1, content328))
        assertEquals(72.dp, MinimalUsageCardMetrics.maxAliasLimit(3, content328))
        assertEquals(104.dp, MinimalUsageCardMetrics.maxAliasLimit(2, content328))
        assertEquals(144.dp, MinimalUsageCardMetrics.maxAliasLimit(1, content328))

        // 宽屏 720dp 卡：现网进度区 580；K=2 → 548；K=1 → 508。
        assertEquals(580.dp, MinimalUsageCardMetrics.progressMin(3, content720))
        assertEquals(548.dp, MinimalUsageCardMetrics.progressMin(2, content720))
        assertEquals(508.dp, MinimalUsageCardMetrics.progressMin(1, content720))
        assertEquals(72.dp, MinimalUsageCardMetrics.maxAliasLimit(3, content720))
        assertEquals(104.dp, MinimalUsageCardMetrics.maxAliasLimit(2, content720))
        assertEquals(144.dp, MinimalUsageCardMetrics.maxAliasLimit(1, content720))

        // 极窄 320dp 屏（卡 288 / 内容 274 / 现网进度区 148）：148 − 72 = 76 > 56 未触下限。
        assertEquals(76.dp, MinimalUsageCardMetrics.progressMin(1, 274.dp))
        assertEquals(122.dp, MinimalUsageCardMetrics.progressMin(2, 274.dp))
        assertEquals(148.dp, MinimalUsageCardMetrics.progressMin(3, 274.dp))
        assertEquals(72.dp, MinimalUsageCardMetrics.maxAliasLimit(3, 274.dp))
        // 内容宽 < 182dp 的极端窄卡：进度区不低于最低可读列宽（1 列 56、2 列 122）。
        assertEquals(56.dp, MinimalUsageCardMetrics.progressMin(1, 170.dp))
        assertEquals(122.dp, MinimalUsageCardMetrics.progressMin(2, 170.dp))
    }

    @Test
    fun `adaptiveAliasWidth clamps ceil max plus 1 between 48 and max alias limit`() {
        fun m(width: Float, k: Int, content: androidx.compose.ui.unit.Dp = content379) =
            MinimalUsageCardMetrics.adaptiveAliasWidth(width, k, content)

        // 公式：ceil(maxW + 1dp) 后夹取 [48, MAX_ALIAS(K)]。
        assertEquals(48.dp, m(34.33f, 3)) // 亮-qq：ceil(35.33)=36 → 夹到 48
        assertEquals(48.dp, m(46.9f, 3)) // ceil(47.9)=48 恰为下限
        assertEquals(48.dp, m(47.0f, 3)) // ceil(48.0)=48（+1 余量后恰为下限）
        assertEquals(50.dp, m(48.01f, 3)) // ceil(49.01)=50
        assertEquals(56.dp, m(54.33f, 3)) // 火山方舟：ceil(55.33)=56
        assertEquals(69.dp, m(67.67f, 3)) // 小米备用号：ceil(68.67)=69
        assertEquals(70.dp, m(68.6f, 3)) // ceil(69.6)=70
        assertEquals(72.dp, m(72.67f, 3)) // GLM 主账号：ceil(73.67)=74 → 夹到 72
        assertEquals(72.dp, m(215.33f, 3)) // 超长 → 上限 72

        // K=2 上限 104；K=1 上限 144。
        assertEquals(104.dp, m(139.0f, 2))
        assertEquals(98.dp, m(96.5f, 2)) // ceil(97.5)=98 未触上限
        assertEquals(104.dp, m(158.0f, 2)) // DeepSeek 企业主账号余额 → 上限 104
        assertEquals(135.dp, m(133.67f, 1)) // MiMo-办公室主力账号：ceil(134.67)=135
        assertEquals(144.dp, m(186.33f, 1)) // 触 K=1 上限
        assertEquals(144.dp, m(500f, 1))

        // K ≤ 0 回退现状固定槽 72dp。
        assertEquals(72.dp, m(34.33f, 0))
        assertEquals(72.dp, m(200f, 0))

        // 360dp 屏公式相同（上限按同一 delta 随宽度缩放，非固定槽）。
        assertEquals(48.dp, m(34.33f, 3, content328))
        assertEquals(56.dp, m(54.33f, 3, content328))
        assertEquals(72.dp, m(215.33f, 3, content328))
        assertEquals(144.dp, m(186.33f, 1, content328))
    }

    @Test
    fun `column width divides remaining minus spacing and single column fills remaining`() {
        val short = MinimalAliasLayout.adaptiveLayout(34.33f, 3, content379)
        assertEquals(3, short.maxColumns)
        assertFalse(short.isFallback)
        assertEquals(48.dp, short.aliasColumnWidth)
        // remaining = 365 − 44 − 10 − 48 = 263。
        assertEquals(263.dp, short.progressAreaWidth(content379))
        // 统一左缘 x = 44 + M + 10 = 102（相对卡片左缘；logo 右缘 44 → 距 logo 58 = M+10）。
        assertEquals(102.dp, short.progressAreaLeft)
        assertEquals(263.dp, short.columnWidth(1, content379))
        assertEquals(126.5.dp, short.columnWidth(2, content379))
        assertEquals(81.dp, short.columnWidth(3, content379))

        // 触上限 M=72：remaining 239 → 239 / 114.5 / 73（与现网 72dp 固定槽逐项一致）。
        val capped = MinimalAliasLayout.adaptiveLayout(215.33f, 3, content379)
        assertEquals(72.dp, capped.aliasColumnWidth)
        assertEquals(239.dp, capped.progressAreaWidth(content379))
        assertEquals(126.dp, capped.progressAreaLeft)
        assertEquals(239.dp, capped.columnWidth(1, content379))
        assertEquals(114.5.dp, capped.columnWidth(2, content379))
        assertEquals(73.dp, capped.columnWidth(3, content379))

        // K=2 长别名 M=104：remaining 207 → 2 列 (207−10)/2 = 98.5。
        val two = MinimalAliasLayout.adaptiveLayout(139f, 2, content379)
        assertEquals(104.dp, two.aliasColumnWidth)
        assertEquals(207.dp, two.progressAreaWidth(content379))
        assertEquals(158.dp, two.progressAreaLeft)
        assertEquals(98.5.dp, two.columnWidth(2, content379))

        // K=1 未触上限 M=135：remaining 176，单列占满 176。
        val one = MinimalAliasLayout.adaptiveLayout(133.67f, 1, content379)
        assertEquals(135.dp, one.aliasColumnWidth)
        assertEquals(176.dp, one.progressAreaWidth(content379))
        assertEquals(189.dp, one.progressAreaLeft)
        assertEquals(176.dp, one.columnWidth(1, content379))

        // 412dp 卡 M=72 → remaining 272 → 3 列 84、2 列 131、1 列 272（与现网固定槽一致）。
        val card412 = MinimalAliasLayout.adaptiveLayout(215f, 3, content412)
        assertEquals(84.dp, card412.columnWidth(3, content412))
        assertEquals(131.dp, card412.columnWidth(2, content412))
        assertEquals(272.dp, card412.columnWidth(1, content412))
        assertEquals(272.dp, card412.progressAreaWidth(content412))
        // K=2 触上限 M=104 → remaining 240 → 2 列 115（macOS progressMin(2)=240 同值）。
        val card412K2 = MinimalAliasLayout.adaptiveLayout(215f, 2, content412)
        assertEquals(240.dp, card412K2.progressAreaWidth(content412))
        assertEquals(115.dp, card412K2.columnWidth(2, content412))
        // K=1 触上限 M=144 → remaining 200 → 单列 200（macOS progressMin(1)=200 同值）。
        val card412K1 = MinimalAliasLayout.adaptiveLayout(215f, 1, content412)
        assertEquals(200.dp, card412K1.progressAreaWidth(content412))
        assertEquals(200.dp, card412K1.columnWidth(1, content412))

        // 任意 K：列宽 ≥ 最低可读口径 56dp 或保持现网 3 列口径。
        listOf(content328, content379, content412, content720).forEach { content ->
            (1..3).forEach { k ->
                val layout = MinimalAliasLayout.adaptiveLayout(500f, k, content)
                (1..k).forEach { n ->
                    assertTrue(
                        "content=$content K=$k n=$n 列宽 ${layout.columnWidth(n, content)} ≥ 56dp",
                        layout.columnWidth(n, content) >= MinimalUsageCardMetrics.progressColumnMin,
                    )
                }
                // 统一右缘：列总宽 + 列距 = remaining。
                assertEquals(
                    layout.progressAreaWidth(content),
                    layout.columnWidth(k, content) * k +
                        MinimalUsageCardMetrics.columnSpacing * (k - 1),
                )
            }
        }
    }

    @Test
    fun `adaptive layout from aliases skips measurement when empty or fallback`() {
        var measured = 0
        fun measure(alias: String): Float {
            measured += 1
            return alias.length * 10f
        }
        val empty = MinimalAliasLayout.adaptiveLayout(emptyList(), 3, content379, ::measure)
        assertEquals(MinimalAliasLayout.Legacy, empty)
        assertEquals(0, measured)

        val noProgress = MinimalAliasLayout.adaptiveLayout(listOf("火山方舟团队主力凭证"), 0, content379, ::measure)
        assertEquals(MinimalAliasLayout.Legacy, noProgress)
        assertEquals(0, measured)

        val layout = MinimalAliasLayout.adaptiveLayout(listOf("GLM", "火山方舟-主力团队"), 3, content379, ::measure)
        assertEquals(2, measured)
        // 最长 8 字 × 10 = 80 → ceil(81) = 81 → 夹到 K=3 上限 72。
        assertEquals(72.dp, layout.aliasColumnWidth)
        // 取最短列表 → 下限 48。
        assertEquals(48.dp, MinimalAliasLayout.adaptiveLayout(listOf("A"), 2, content379, ::measure).aliasColumnWidth)
    }

    @Test
    fun `maxProgressColumns uses only 1-3 column progress cards`() {
        assertEquals(3, MinimalAliasLayout.maxProgressColumns(listOf(glm2("A"), volcengine3("B"))))
        assertEquals(2, MinimalAliasLayout.maxProgressColumns(listOf(glm2("A"), deepSeekBalance("B"))))
        assertEquals(1, MinimalAliasLayout.maxProgressColumns(listOf(xiaomi1("A"), deepSeekBalance("B"))))
        // 4 列密排 / 纯余额 / 无快照 / 空列表均不计入进度列数 → 0 回退。
        assertEquals(0, MinimalAliasLayout.maxProgressColumns(listOf(newApi4("New API"))))
        assertEquals(0, MinimalAliasLayout.maxProgressColumns(listOf(deepSeekBalance("DS"))))
        assertEquals(
            0,
            MinimalAliasLayout.maxProgressColumns(listOf(card("无快照", metrics = emptyList(), hasSnapshot = false))),
        )
        assertEquals(0, MinimalAliasLayout.maxProgressColumns(emptyList()))
        // 4 列卡与 3 列卡混合：4 列不计入，K 仍取 3。
        assertEquals(3, MinimalAliasLayout.maxProgressColumns(listOf(newApi4("New API"), volcengine3("三列"))))
    }

    @Test
    fun `adaptive layout from cards measures every visible alias and recomputes on list changes`() {
        val shortList = listOf(glm2("小米"), volcengine3("火山方舟"))
        val layout = MinimalAliasLayout.adaptiveLayout(
            cards = shortList,
            contentWidth = content379,
            measureAliasWidthDp = { alias -> if (alias == "火山方舟") 54.33f else 27.33f },
        )
        // 最长 54.33 → ceil 55.33 = 56；K=3 → M=56 → remaining 255。
        assertEquals(56.dp, layout.aliasColumnWidth)
        assertEquals(255.dp, layout.progressAreaWidth(content379))
        assertEquals(110.dp, layout.progressAreaLeft)

        // 列表加入长别名（含余额卡）→ 所有别名参与测量，M 收紧到 K=3 上限 72。
        val mixed = shortList + deepSeekBalance("DeepSeek 企业主账号余额")
        val capped = MinimalAliasLayout.adaptiveLayout(
            cards = mixed,
            contentWidth = content379,
            measureAliasWidthDp = { alias ->
                when (alias) {
                    "DeepSeek 企业主账号余额" -> 158f
                    "火山方舟" -> 54.33f
                    else -> 27.33f
                }
            },
        )
        assertEquals(72.dp, capped.aliasColumnWidth)
        assertEquals(239.dp, capped.progressAreaWidth(content379))

        // 仅余额/纯数值/空列表 → 回退现状 72dp。
        val balanceOnly = MinimalAliasLayout.adaptiveLayout(
            cards = listOf(deepSeekBalance("火山方舟团队主力凭证华东专用节点")),
            contentWidth = content379,
            measureAliasWidthDp = { 215f },
        )
        assertEquals(MinimalAliasLayout.Legacy, balanceOnly)
        val valueOnly = MinimalAliasLayout.adaptiveLayout(
            cards = listOf(newApi4("火山方舟团队主力凭证华东专用节点")),
            contentWidth = content379,
            measureAliasWidthDp = { 215f },
        )
        assertEquals(MinimalAliasLayout.Legacy, valueOnly)
        val noSnapshot = MinimalAliasLayout.adaptiveLayout(
            cards = listOf(card("长别名", volcengine3("x").credential.providerId, emptyList(), hasSnapshot = false)),
            contentWidth = content379,
            measureAliasWidthDp = { 215f },
        )
        assertEquals(MinimalAliasLayout.Legacy, noSnapshot)
    }

    @Test
    fun `alias width cache measures once per alias and invalidates on font change`() {
        val cache = MinimalAliasWidthCache()
        var calls = 0
        fun measure(alias: String): Float {
            calls += 1
            return alias.length * 10f
        }
        assertEquals(70f, cache.widthDp("GLM 主账号", "1.0|3.0|13.5", ::measure), 0.01f)
        assertEquals(70f, cache.widthDp("GLM 主账号", "1.0|3.0|13.5", ::measure), 0.01f)
        assertEquals(1, calls)
        assertEquals(1, cache.measureCount)
        assertEquals(30f, cache.widthDp("GLM", "1.0|3.0|13.5", ::measure), 0.01f)
        assertEquals(2, calls)
        // 同一别名换字体缩放 → 清空重测（fake 测量值不变，调用计数 +1）。
        assertEquals(70f, cache.widthDp("GLM 主账号", "1.5|3.0|13.5", ::measure), 0.01f)
        assertEquals(3, calls)
        assertEquals(3, cache.measureCount)
        cache.clear()
        assertEquals(0, cache.measureCount)
        cache.widthDp("GLM 主账号", "1.5|3.0|13.5", ::measure)
        assertEquals(4, calls)
    }
}
