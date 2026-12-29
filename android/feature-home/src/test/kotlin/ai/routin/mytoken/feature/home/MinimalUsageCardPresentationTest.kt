package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageCardDensity
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.model.UsageMetricUnit
import ai.routin.mytoken.domain.usage.RefreshStatus
import java.math.BigDecimal
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 极简第三档的纯展示规则（对齐 macOS MinimalUsageCardPresentationTests）。 */
class MinimalUsageCardPresentationTest {
    private val now = Instant.parse("2027-01-15T08:00:00Z")

    private fun progress(
        id: String,
        label: String,
        percent: Int,
        windowEnd: Instant? = now.plusSeconds(2 * 3600),
    ) = UsageMetric(
        id = id,
        label = label,
        used = BigDecimal(percent),
        limit = BigDecimal(100),
        remaining = BigDecimal(100 - percent),
        unit = UsageMetricUnit.Token,
        windowEnd = windowEnd,
        presentation = UsageMetricPresentation.Progress,
        semantic = UsageMetricSemantic.UsedQuota,
        healthState = UsageMetricHealthState.Normal,
    )

    private fun balance(value: String, currency: String = "CNY") = UsageMetric(
        id = "balance",
        label = "可用余额",
        value = BigDecimal(value),
        unit = UsageMetricUnit.Currency,
        presentation = UsageMetricPresentation.Balance,
        semantic = UsageMetricSemantic.Balance,
        currencyCode = currency,
        healthState = UsageMetricHealthState.Normal,
    )

    private fun value(id: String, label: String, value: String, currency: String = "CNY") = UsageMetric(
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

    @Test
    fun `density enum puts minimal first and keeps legacy names`() {
        assertEquals(
            listOf(UsageCardDensity.MINIMAL, UsageCardDensity.COMPACT, UsageCardDensity.FULL),
            UsageCardDensity.entries,
        )
        assertEquals(0, UsageCardDensity.MINIMAL.pageIndex())
        assertEquals(1, UsageCardDensity.COMPACT.pageIndex())
        assertEquals(2, UsageCardDensity.FULL.pageIndex())
        assertEquals(UsageCardDensity.MINIMAL, usageCardDensityForPage(0))
        assertEquals(UsageCardDensity.COMPACT, usageCardDensityForPage(1))
        assertEquals(UsageCardDensity.FULL, usageCardDensityForPage(2))
        assertEquals(UsageCardDensity.FULL, usageCardDensityForPage(9))
        assertTrue(UsageCardDensity.MINIMAL.isMinimal())
        assertFalse(UsageCardDensity.COMPACT.isMinimal())
        assertFalse(UsageCardDensity.FULL.isMinimal())
        // 旧两档判断保持不变。
        assertTrue(UsageCardDensity.COMPACT.isCompact())
        assertFalse(UsageCardDensity.MINIMAL.isCompact())
    }

    @Test
    fun `minimal scroll mode is always a single column list`() {
        listOf(360, 400, 700, 1200).forEach { width ->
            assertEquals(HomeScrollMode.MinimalList, homeScrollMode(UsageCardDensity.MINIMAL, width))
            assertEquals(1, homeGridColumns(HomeScrollMode.MinimalList, width, 1f))
            assertEquals("home_list_minimal", homeGridTag(HomeScrollMode.MinimalList, 1))
        }
        // 简洁/完整既有布局不变。
        assertEquals(HomeScrollMode.CompactGrid, homeScrollMode(UsageCardDensity.COMPACT, 400))
        assertEquals(HomeScrollMode.FullList, homeScrollMode(UsageCardDensity.FULL, 400))
        assertEquals(HomeScrollMode.FullWideGrid, homeScrollMode(UsageCardDensity.FULL, 700))
        assertEquals("home_grid_2_columns", homeGridTag(HomeScrollMode.CompactGrid, 2))
        assertEquals("home_list_full", homeGridTag(HomeScrollMode.FullList, 1))
    }

    @Test
    fun `column selection reuses compact spec and expands to metric count`() {
        val fiveHour = progress("five-hour", "5 小时用量", 68, now.plusSeconds((2 * 60 + 13) * 60))
        val weekly = progress("weekly", "每周用量", 12, now.plusSeconds((4 * 24 + 2) * 3600))
        val glm = MinimalUsageCardPresentation.content(
            providerId = ProviderId.Glm,
            metadata = emptyMap(),
            metrics = listOf(
                progress("zcode-mcp", "MCP 调用量", 34),
                // GLM 适配器与 macOS compactSpec 均只有 5h/周（无「月」窗口），
                // 即使上游误报 monthly 也不应擅自扩列，保持与 macOS 一致的两列。
                progress("monthly", "月", 20),
                fiveHour,
                weekly,
            ),
            now = now,
        )
        glm as MinimalCardContent.Windows
        assertEquals(listOf("five-hour", "weekly"), glm.columns.map { it.id })
        assertEquals(listOf("5h", "周"), glm.columns.map { it.title })
        assertEquals("2h13m", glm.columns[0].resetText)
        assertEquals("4d02h", glm.columns[1].resetText)

        val volcengine = MinimalUsageCardPresentation.content(
            providerId = ProviderId.Volcengine,
            metadata = emptyMap(),
            metrics = listOf(
                progress("fiveHour", "近 5 小时", 45, now.plusSeconds(3600)),
                progress("weekly", "周", 60, now.plusSeconds(2 * 86400)),
                progress("monthly", "月", 30, now.plusSeconds(18 * 86400)),
            ),
            now = now,
        ) as MinimalCardContent.Windows
        assertEquals(listOf("5h", "周", "月"), volcengine.columns.map { it.title })
        assertEquals(3, volcengine.columns.size)

        val stepFun = MinimalUsageCardPresentation.content(
            providerId = ProviderId.StepFun,
            metadata = mapOf(CredentialMetadataKey.UsageKind to "plan"),
            metrics = listOf(
                progress("plan-total", "本月额度", 38, now.plusSeconds(12 * 86400)),
                progress("bonus-bonus", "加油包额度", 50, now.plusSeconds(18 * 86400)),
                UsageMetric(
                    id = "plan-status",
                    label = "订阅状态",
                    value = BigDecimal.ONE,
                    unit = UsageMetricUnit.Boolean_,
                    presentation = UsageMetricPresentation.Status,
                    semantic = UsageMetricSemantic.Status,
                    healthState = UsageMetricHealthState.Normal,
                ),
            ),
            now = now,
        ) as MinimalCardContent.Windows
        assertEquals(listOf("plan-total", "bonus-bonus"), stepFun.columns.map { it.id })
        assertEquals(listOf("月", "加油"), stepFun.columns.map { it.title })

        val commandCode = MinimalUsageCardPresentation.content(
            providerId = ProviderId.CommandCode,
            metadata = emptyMap(),
            metrics = listOf(
                progress("credit-progress", "月", 50, now.plusSeconds(20 * 86400)),
                progress("five-hour", "5 小时", 25, now.plusSeconds(2 * 3600)),
                progress("weekly", "周", 40, now.plusSeconds(5 * 86400)),
            ),
            now = now,
        ) as MinimalCardContent.Windows
        assertEquals(listOf("five-hour", "weekly", "credit-progress"), commandCode.columns.map { it.id })
        assertEquals(listOf("5h", "周", "月"), commandCode.columns.map { it.title })
        assertEquals("2h", commandCode.columns[0].resetText)

        val monthlyOnly = MinimalUsageCardPresentation.content(
            providerId = ProviderId.CommandCode,
            metadata = emptyMap(),
            metrics = listOf(progress("credit-progress", "月", 50, now.plusSeconds(20 * 86400))),
            now = now,
        ) as MinimalCardContent.Windows
        assertEquals(listOf("credit-progress"), monthlyOnly.columns.map { it.id })
        assertEquals(listOf("月"), monthlyOnly.columns.map { it.title })
    }

    @Test
    fun `progress columns expose percent readout and hide reset when not applicable`() {
        val glm = MinimalUsageCardPresentation.content(
            providerId = ProviderId.Glm,
            metadata = emptyMap(),
            metrics = listOf(
                progress("five-hour", "5 小时用量", 68, now.plusSeconds(2 * 3600)),
            ),
            now = now,
        ) as MinimalCardContent.Windows
        val column = glm.columns.single()
        assertNull(column.valueText)
        assertEquals("68%", column.percentText)
        assertEquals("2h", column.resetText)
        assertFalse(column.resetText!!.contains("剩"))
        // 合并朗读：周期全称 + 已用百分比 + 口语化剩余时间。
        assertEquals(
            "5 小时，已用 68%，2 小时后重置",
            MinimalUsageCardPresentation.columnAccessibilityLabel(column),
        )

        // Xiaomi 套餐（showsResetTime=false）：即使带 windowEnd 也不显示倒计时。
        val xiaomiPlan = MinimalUsageCardPresentation.content(
            providerId = ProviderId.Xiaomi,
            metadata = mapOf(CredentialMetadataKey.UsageKind to "plan"),
            metrics = listOf(
                UsageMetric(
                    id = "plan-total",
                    label = "套餐总量",
                    used = BigDecimal("38"),
                    limit = BigDecimal("100"),
                    remaining = BigDecimal("62"),
                    unit = UsageMetricUnit.Token,
                    windowEnd = now.plusSeconds(12 * 86400),
                    presentation = UsageMetricPresentation.Progress,
                    semantic = UsageMetricSemantic.UsedQuota,
                    healthState = UsageMetricHealthState.Normal,
                ),
            ),
            now = now,
        ) as MinimalCardContent.Windows
        assertEquals(listOf("月"), xiaomiPlan.columns.map { it.title })
        assertNull(xiaomiPlan.columns.single().resetText)
        // 单列无重置时间时顶行仅左簇（图标 + 百分比），合并朗读也不含重置片段。
        assertEquals(
            "月，已用 38%",
            MinimalUsageCardPresentation.columnAccessibilityLabel(xiaomiPlan.columns.single()),
        )
        assertFalse(
            UsageCardCompactSpec.showsResetTime(
                ProviderId.Xiaomi,
                mapOf(CredentialMetadataKey.UsageKind to "plan"),
            ),
        )
        assertTrue(
            UsageCardCompactSpec.showsResetTime(
                ProviderId.Xiaomi,
                mapOf(CredentialMetadataKey.UsageKind to "api"),
            ),
        )

        // 缺少 windowEnd 时不显示倒计时。
        val noWindowEnd = MinimalUsageCardPresentation.content(
            providerId = ProviderId.Glm,
            metadata = emptyMap(),
            metrics = listOf(progress("five-hour", "5 小时用量", 10, windowEnd = null)),
            now = now,
        ) as MinimalCardContent.Windows
        assertNull(noWindowEnd.columns.single().resetText)
        // 数值列不带百分比读数。
        val valueColumn = MinimalUsageCardPresentation.content(
            providerId = ProviderId.NewAPI,
            metadata = emptyMap(),
            metrics = listOf(tokenValue("today-token", "今日 Token", "1234567")),
            now = now,
        ) as MinimalCardContent.Windows
        assertNull(valueColumn.columns.single().percentText)
    }

    @Test
    fun `period mapping covers clock week calendar flame and custom short text`() {
        fun period(id: String, label: String) =
            MinimalUsageCardPresentation.period(progress(id, label, 10))

        // 5 小时 → 时钟
        listOf("five-hour", "fivehour").forEach { id ->
            val period = period(id, "5 小时用量")
            assertEquals(MinimalPeriodIcon.Clock, period.icon)
            assertEquals("5h", period.title)
            assertEquals("5 小时", period.fullName)
        }
        val byLabel = period("window-a", "近 5 小时")
        assertEquals(MinimalPeriodIcon.Clock, byLabel.icon)
        assertEquals("5h", byLabel.title)
        assertEquals("5 小时", byLabel.fullName)

        // 周 → 自绘「7」日历页
        val weekly = period("weekly", "每周用量")
        assertEquals(MinimalPeriodIcon.WeekCalendar, weekly.icon)
        assertEquals("周", weekly.title)
        assertEquals("周", weekly.fullName)
        val sevenDayToken = period("seven-day-token", "近 7 天 Token")
        assertEquals(MinimalPeriodIcon.WeekCalendar, sevenDayToken.icon)
        assertEquals("7d", sevenDayToken.title)
        assertEquals("7 天", sevenDayToken.fullName)

        // 月 → 日历
        listOf("monthly", "plan-total", "credit-progress").forEach { id ->
            val period = period(id, "月")
            assertEquals(MinimalPeriodIcon.Calendar, period.icon)
            assertEquals("月", period.title)
            assertEquals("月", period.fullName)
        }

        // 加油 → 火焰（id 含 bonus 或 label 含「加油」）
        listOf(
            progress("bonus-bonus", "加油包额度", 10),
            progress("window-b", "本月加油额度", 10),
        ).forEach { metric ->
            val period = MinimalUsageCardPresentation.period(metric)
            assertEquals(MinimalPeriodIcon.Flame, period.icon)
            assertEquals("加油", period.title)
            assertEquals("加油包", period.fullName)
        }

        // 自定义周期 → 短字回退（无图标）
        val thirtyDays = period("period-30", "30 天用量")
        assertEquals(MinimalPeriodIcon.Text, thirtyDays.icon)
        assertEquals("30天", thirtyDays.title)
        assertEquals("30 天", thirtyDays.fullName)
        val today = period("today-token", "今日 Token")
        assertEquals(MinimalPeriodIcon.Text, today.icon)
        assertEquals("今日", today.title)
        assertEquals("今日", today.fullName)
        val oneDay = period("one-day-token", "近 24 小时 Token")
        assertEquals(MinimalPeriodIcon.Text, oneDay.icon)
        assertEquals("24h", oneDay.title)
        assertEquals("24 小时", oneDay.fullName)
        val thirtyDayToken = period("thirty-day-token", "近 30 天 Token")
        assertEquals(MinimalPeriodIcon.Text, thirtyDayToken.icon)
        assertEquals("30d", thirtyDayToken.title)
        assertEquals("30 天", thirtyDayToken.fullName)

        // 7 天 / 每周 / 每月 的自定义写法归一到周 / 月图标。
        val sevenDayCustom = period("period-7", "7 天用量")
        assertEquals(MinimalPeriodIcon.WeekCalendar, sevenDayCustom.icon)
        assertEquals("周", sevenDayCustom.title)
        assertEquals("周", sevenDayCustom.fullName)
        val everyWeek = period("period-w", "每周用量")
        assertEquals(MinimalPeriodIcon.WeekCalendar, everyWeek.icon)
        val everyMonth = period("period-m", "每月用量")
        assertEquals(MinimalPeriodIcon.Calendar, everyMonth.icon)
        assertEquals("月", everyMonth.title)

        // 空 label 安全回退为 `—`。
        val blank = period("period-blank", "")
        assertEquals(MinimalPeriodIcon.Text, blank.icon)
        assertEquals("—", blank.title)

        // columnTitle 仍给短标题。
        assertEquals("5h", MinimalUsageCardPresentation.columnTitle(progress("five-hour", "5 小时", 1)))
    }

    @Test
    fun `display remaining text drops remaining prefix and normalizes units`() {
        val matrix = listOf(
            "剩 1h47m" to "1h47m",
            "剩 5d03h" to "5d03h",
            "剩 2d02h" to "2d02h",
            "剩 4h07m" to "4h07m",
            "剩 03h" to "3h",
            "剩 0d03h" to "3h",
            "剩 38m" to "38m",
            "剩 2d" to "2d",
            "剩 12d" to "12d",
            "剩 0m" to "0m",
            "已结束" to "已结束",
        )
        matrix.forEach { (input, expected) ->
            assertEquals(input, expected, MinimalUsageCardPresentation.displayRemainingText(input))
        }
        // 未知 / 负值 / 空输入安全回退为原字符串，不崩溃。
        listOf("", "剩", "剩 ", "剩 -5h", "剩 5x", "剩 h5", "剩 5h5h", "剩 5m3h", "未知").forEach { input ->
            assertEquals(input, MinimalUsageCardPresentation.displayRemainingText(input))
        }
        // 从截止时间直接产出展示文案；null 保持 null。
        assertEquals(
            "2h13m",
            MinimalUsageCardPresentation.displayRemainingText(now.plusSeconds((2 * 60 + 13) * 60), now),
        )
        assertEquals(
            "4d02h",
            MinimalUsageCardPresentation.displayRemainingText(now.plusSeconds((4 * 24 + 2) * 3600), now),
        )
        assertEquals("已结束", MinimalUsageCardPresentation.displayRemainingText(now.minusSeconds(60), now))
        assertNull(MinimalUsageCardPresentation.displayRemainingText(null, now))
    }

    @Test
    fun `spoken reset text reads display text in natural language`() {
        assertEquals("4 小时 7 分钟后重置", MinimalUsageCardPresentation.spokenResetText("4h07m"))
        assertEquals("5 天 3 小时后重置", MinimalUsageCardPresentation.spokenResetText("5d03h"))
        assertEquals("2 天后重置", MinimalUsageCardPresentation.spokenResetText("2d"))
        assertEquals("3 小时后重置", MinimalUsageCardPresentation.spokenResetText("3h"))
        assertEquals("38 分钟后重置", MinimalUsageCardPresentation.spokenResetText("38m"))
        assertEquals("0 分钟后重置", MinimalUsageCardPresentation.spokenResetText("0m"))
        assertEquals("已结束", MinimalUsageCardPresentation.spokenResetText("已结束"))
        assertEquals("未知", MinimalUsageCardPresentation.spokenResetText("未知"))
        assertNull(MinimalUsageCardPresentation.spokenResetText(null))
    }

    @Test
    fun `merged column label reads full period name percent and spoken reset`() {
        fun label(id: String, label: String, percent: Int, end: Instant?) =
            MinimalUsageCardPresentation.columnAccessibilityLabel(
                MinimalUsageCardPresentation.column(
                    metric = progress(id, label, percent, windowEnd = end),
                    showsResetTime = true,
                    now = now,
                ),
            )

        assertEquals(
            "5 小时，已用 22%，4 小时 7 分钟后重置",
            label("five-hour", "5 小时用量", 22, now.plusSeconds((4 * 60 + 7) * 60)),
        )
        assertEquals(
            "周，已用 78%，5 天 3 小时后重置",
            label("weekly", "每周用量", 78, now.plusSeconds((5 * 24 + 3) * 3600)),
        )
        assertEquals(
            "月，已用 34%，11 天后重置",
            label("monthly", "月", 34, now.plusSeconds(11 * 86400)),
        )
        assertEquals(
            "加油包，已用 70%，9 天后重置",
            label("bonus-bonus", "加油包额度", 70, now.plusSeconds(9 * 86400)),
        )
        assertEquals(
            "30 天，已用 34%，11 天后重置",
            label("period-30", "30 天用量", 34, now.plusSeconds(11 * 86400)),
        )
        assertEquals(
            "5 小时，已用 22%，已结束",
            label("five-hour", "5 小时用量", 22, now.minusSeconds(60)),
        )
        assertEquals(
            "5 小时，已用 22%",
            label("five-hour", "5 小时用量", 22, null),
        )
    }

    @Test
    fun `balance variant reuses composition policy for deepseek minimax and grsai points`() {
        val deepseek = MinimalUsageCardPresentation.content(
            providerId = ProviderId.DeepSeek,
            metadata = emptyMap(),
            metrics = listOf(
                balance("12.40"),
                value("grantedBalance", "赠金余额", "2.40"),
                value("toppedUpBalance", "充值余额", "10.00"),
            ),
            now = now,
        ) as MinimalCardContent.Balance
        assertEquals("¥12.40", deepseek.balance.amountText)
        assertEquals("¥12.40", deepseek.balance.exactAmountText)
        assertEquals("充值 ¥10.00 / 赠金 ¥2.40", deepseek.balance.compositionText)
        assertEquals(
            listOf("toppedUpBalance", "grantedBalance"),
            deepseek.balance.compositionParts.map { it.id },
        )

        val minimax = MinimalUsageCardPresentation.content(
            providerId = ProviderId.MiniMax,
            metadata = mapOf(CredentialMetadataKey.UsageKind to "api"),
            metrics = listOf(
                balance("12.40"),
                value("cashBalance", "现金余额", "100.00"),
                value("voucherBalance", "代金券", "28.40"),
            ),
            now = now,
        ) as MinimalCardContent.Balance
        assertEquals("¥12.40", minimax.balance.amountText)
        assertEquals("现金 ¥100.00 / 代金券 ¥28.40", minimax.balance.compositionText)

        // 积分类（Grsai）：主数值紧凑为 k/M/B，并保留可见「积分」单位。
        val grsai = MinimalUsageCardPresentation.content(
            providerId = ProviderId.Grsai,
            metadata = emptyMap(),
            metrics = listOf(
                balance("3800", currency = "积分"),
                value("key-remaining", "本 Key 剩余积分", "1200", currency = "积分"),
            ),
            now = now,
        ) as MinimalCardContent.Balance
        assertEquals("3.8k 积分", grsai.balance.amountText)
        assertEquals("3,800 积分", grsai.balance.exactAmountText)
        assertNull(grsai.balance.compositionText)

        val bigPoints = MinimalUsageCardPresentation.content(
            providerId = ProviderId.Grsai,
            metadata = emptyMap(),
            metrics = listOf(balance("30301762", currency = "积分")),
            now = now,
        ) as MinimalCardContent.Balance
        assertEquals("30.3M 积分", bigPoints.balance.amountText)
        assertEquals("30,301,762 积分", bigPoints.balance.exactAmountText)
    }

    @Test
    fun `aggregate provider drops row end balance and falls back to balance row`() {
        val aggregate = MinimalUsageCardPresentation.content(
            providerId = ProviderId.OpenDesign,
            metadata = emptyMap(),
            metrics = listOf(
                progress("five-hour", "5 小时用量", 2, now.plusSeconds((1 * 60 + 58) * 60)),
                progress("weekly", "每周用量", 7, now.plusSeconds((6 * 24 + 11) * 3600)),
                UsageMetric(
                    id = "balance",
                    label = "可用余额",
                    value = BigDecimal("1.20"),
                    unit = UsageMetricUnit.Currency,
                    presentation = UsageMetricPresentation.Balance,
                    semantic = UsageMetricSemantic.Balance,
                    currencyCode = "USD",
                    healthState = UsageMetricHealthState.Normal,
                ),
            ),
            now = now,
        ) as MinimalCardContent.Windows
        assertEquals(listOf("5h", "周"), aggregate.columns.map { it.title })
        assertEquals("1h58m", aggregate.columns[0].resetText)
        assertEquals("6d11h", aggregate.columns[1].resetText)
        // 主人确认：OpenDesign 等聚合型不再渲染行尾余额，总述也不再包含余额。
        val aggregateDescription = MinimalUsageCardPresentation.cardDescription(
            name = "OpenDesign 主账号",
            providerName = "OpenDesign",
            statusText = "正常",
            content = aggregate,
        )
        assertFalse(aggregateDescription.contains("余额"))
        assertFalse(aggregateDescription.contains("$1.20"))

        val fallback = MinimalUsageCardPresentation.content(
            providerId = ProviderId.OpenDesign,
            metadata = emptyMap(),
            metrics = listOf(
                UsageMetric(
                    id = "balance",
                    label = "可用余额",
                    value = BigDecimal("1.20"),
                    unit = UsageMetricUnit.Currency,
                    presentation = UsageMetricPresentation.Balance,
                    semantic = UsageMetricSemantic.Balance,
                    currencyCode = "USD",
                    healthState = UsageMetricHealthState.Normal,
                ),
            ),
            now = now,
        ) as MinimalCardContent.Balance
        assertEquals("$1.20", fallback.balance.amountText)
        assertNull(fallback.balance.compositionText)
    }

    @Test
    fun `token value columns use compact k M B with period titles`() {
        val newApi = MinimalUsageCardPresentation.content(
            providerId = ProviderId.NewAPI,
            metadata = emptyMap(),
            metrics = listOf(
                tokenValue("today-token", "今日 Token", "1234567"),
                tokenValue("one-day-token", "近 24 小时 Token", "2500"),
                tokenValue("seven-day-token", "近 7 天 Token", "12000000"),
                tokenValue("thirty-day-token", "近 30 天 Token", "999"),
            ),
            now = now,
        ) as MinimalCardContent.Windows
        assertEquals(listOf("今日", "24h", "7d", "30d"), newApi.columns.map { it.title })
        assertEquals(listOf("1.23M", "2.5K", "12M", "999"), newApi.columns.map { it.valueText })
    }

    @Test
    fun `countdown text covers hours days minutes and ended state`() {
        assertEquals("剩 2h13m", MinimalUsageCardPresentation.remainingText(now.plusSeconds((2 * 60 + 13) * 60), now))
        assertEquals("剩 4d02h", MinimalUsageCardPresentation.remainingText(now.plusSeconds((4 * 24 + 2) * 3600), now))
        assertEquals("剩 6d", MinimalUsageCardPresentation.remainingText(now.plusSeconds(6 * 86400), now))
        assertEquals("剩 1h", MinimalUsageCardPresentation.remainingText(now.plusSeconds(3600), now))
        assertEquals("剩 45m", MinimalUsageCardPresentation.remainingText(now.plusSeconds(45 * 60), now))
        assertEquals("剩 2h05m", MinimalUsageCardPresentation.remainingText(now.plusSeconds((2 * 60 + 5) * 60), now))
        assertEquals("已结束", MinimalUsageCardPresentation.remainingText(now.minusSeconds(60), now))
        assertNull(MinimalUsageCardPresentation.remainingText(null, now))
    }

    @Test
    fun `logo refresh description reads normal loading failed and disabled states`() {
        assertEquals(
            "刷新 主账号",
            MinimalUsageCardPresentation.logoRefreshDescription(
                name = "主账号",
                status = RefreshStatus.Ready,
                isEnabled = true,
            ),
        )
        assertEquals(
            "正在刷新 主账号",
            MinimalUsageCardPresentation.logoRefreshDescription(
                name = "主账号",
                status = RefreshStatus.Loading,
                isEnabled = true,
            ),
        )
        assertEquals(
            "刷新失败，点按重试 主账号",
            MinimalUsageCardPresentation.logoRefreshDescription(
                name = "主账号",
                status = RefreshStatus.Failed,
                isEnabled = true,
            ),
        )
        // error 残留但状态尚未切成 Failed 时仍按失败语义播报。
        assertEquals(
            "刷新失败，点按重试 主账号",
            MinimalUsageCardPresentation.logoRefreshDescription(
                name = "主账号",
                status = RefreshStatus.Ready,
                isEnabled = true,
                hasError = true,
            ),
        )
        assertEquals(
            "刷新 主账号，已停用",
            MinimalUsageCardPresentation.logoRefreshDescription(
                name = "主账号",
                status = RefreshStatus.Disabled,
                isEnabled = false,
            ),
        )
        assertEquals(
            "刷新 主账号，已停用",
            MinimalUsageCardPresentation.logoRefreshDescription(
                name = "主账号",
                status = RefreshStatus.Ready,
                isEnabled = false,
            ),
        )
    }

    @Test
    fun `missing metric values read dash and empty card description mentions no data`() {
        val missingProgress = UsageMetric(
            id = "five-hour",
            label = "5 小时用量",
            used = null,
            limit = BigDecimal(100),
            remaining = null,
            unit = UsageMetricUnit.Token,
            presentation = UsageMetricPresentation.Progress,
            semantic = UsageMetricSemantic.UsedQuota,
            healthState = UsageMetricHealthState.Normal,
        )
        val progressContent = MinimalUsageCardPresentation.content(
            providerId = ProviderId.Glm,
            metadata = emptyMap(),
            metrics = listOf(missingProgress),
            now = now,
        ) as MinimalCardContent.Windows
        assertEquals(
            "5 小时，暂无数据",
            MinimalUsageCardPresentation.columnAccessibilityLabel(progressContent.columns.single()),
        )
        assertEquals("—", progressContent.columns.single().percentText)
        assertNull(progressContent.columns.single().resetText)

        val missingValue = UsageMetric(
            id = "today-token",
            label = "今日 Token",
            value = null,
            unit = UsageMetricUnit.Token,
            presentation = UsageMetricPresentation.Value,
            semantic = UsageMetricSemantic.Value,
            healthState = UsageMetricHealthState.Normal,
        )
        val valueContent = MinimalUsageCardPresentation.content(
            providerId = ProviderId.NewAPI,
            metadata = emptyMap(),
            metrics = listOf(missingValue),
            now = now,
        ) as MinimalCardContent.Windows
        assertEquals("-", valueContent.columns.single().valueText)
        assertEquals("今日 暂无数据", MinimalUsageCardPresentation.columnAccessibilityLabel(valueContent.columns.single()))

        val empty = MinimalUsageCardPresentation.content(
            providerId = ProviderId.Glm,
            metadata = emptyMap(),
            metrics = emptyList(),
            now = now,
        )
        assertEquals(
            "空态账号，智谱 GLM，暂无用量数据，点 logo 刷新",
            MinimalUsageCardPresentation.cardDescription(
                name = "空态账号",
                providerName = "智谱 GLM",
                statusText = "暂无用量数据",
                content = empty,
            ),
        )
        // 若调用方仍传「正常」，空态总述也会补入「暂无用量数据」。
        assertEquals(
            "空态账号，智谱 GLM，正常，暂无用量数据，点 logo 刷新",
            MinimalUsageCardPresentation.cardDescription(
                name = "空态账号",
                providerName = "智谱 GLM",
                statusText = "正常",
                content = empty,
            ),
        )
    }

    @Test
    fun `card description reads alias provider status metrics percent balance and composition`() {
        val content = MinimalUsageCardPresentation.content(
            providerId = ProviderId.Glm,
            metadata = emptyMap(),
            metrics = listOf(
                progress("five-hour", "5 小时用量", 68, now.plusSeconds((2 * 60 + 13) * 60)),
                progress("weekly", "每周用量", 12, now.plusSeconds((4 * 24 + 2) * 3600)),
            ),
            now = now,
        )
        assertEquals(
            "主账号，智谱 GLM，正常，5 小时，已用 68%，2 小时 13 分钟后重置，周，已用 12%，4 天 2 小时后重置，点 logo 刷新",
            MinimalUsageCardPresentation.cardDescription(
                name = "主账号",
                providerName = "智谱 GLM",
                statusText = "正常",
                content = content,
            ),
        )

        val balanceContent = MinimalUsageCardPresentation.content(
            providerId = ProviderId.DeepSeek,
            metadata = emptyMap(),
            metrics = listOf(
                balance("12.40"),
                value("grantedBalance", "赠金余额", "2.40"),
                value("toppedUpBalance", "充值余额", "10.00"),
            ),
            now = now,
        )
        assertEquals(
            "DeepSeek，更新失败，余额 ¥12.40，构成 充值 ¥10.00，赠金 ¥2.40，点 logo 重试",
            MinimalUsageCardPresentation.cardDescription(
                name = "DeepSeek",
                providerName = "DeepSeek",
                statusText = "更新失败",
                content = balanceContent,
            ),
        )
    }

    @Test
    fun `card description logo hint follows disabled loading and retry states`() {
        val content = MinimalUsageCardPresentation.content(
            providerId = ProviderId.Glm,
            metadata = emptyMap(),
            metrics = listOf(
                progress("five-hour", "5 小时用量", 68, now.plusSeconds(3600)),
            ),
            now = now,
        )
        assertEquals(
            "停用账号，智谱 GLM，正常，5 小时，已用 68%，1 小时后重置，logo 已停用",
            MinimalUsageCardPresentation.cardDescription(
                name = "停用账号",
                providerName = "智谱 GLM",
                statusText = "正常",
                content = content,
                logoHint = "logo 已停用",
            ),
        )
        assertEquals(
            "加载账号，智谱 GLM，刷新中，5 小时，已用 68%，1 小时后重置，正在刷新，请稍候",
            MinimalUsageCardPresentation.cardDescription(
                name = "加载账号",
                providerName = "智谱 GLM",
                statusText = "刷新中",
                content = content,
                logoHint = "正在刷新，请稍候",
            ),
        )
        assertFalse(
            MinimalUsageCardPresentation.cardDescription(
                name = "加载账号",
                providerName = "智谱 GLM",
                statusText = "刷新中",
                content = content,
                logoHint = "正在刷新，请稍候",
            ).contains("点 logo 刷新"),
        )
    }
}
