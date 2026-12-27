package ai.routin.mytoken.feature.home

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
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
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
        assertEquals("剩 2h13m", glm.columns[0].resetText)
        assertEquals("剩 4d02h", glm.columns[1].resetText)
        assertNull(glm.trailingBalance)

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
        assertEquals("剩 2h", commandCode.columns[0].resetText)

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
    fun `progress columns never expose percentage digits and hide reset when not applicable`() {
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
        assertEquals("剩 2h", column.resetText)
        assertFalse((column.title + (column.resetText ?: "")).contains("%"))
        assertTrue(
            MinimalUsageCardPresentation.columnAccessibilityLabel(column)
                .contains("68%"),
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
    fun `aggregate provider puts balance at row end and falls back to balance row`() {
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
        assertEquals("剩 1h58m", aggregate.columns[0].resetText)
        assertEquals("剩 6d11h", aggregate.columns[1].resetText)
        assertEquals("balance", aggregate.trailingBalance?.id)
        assertEquals("$1.20", aggregate.trailingBalance?.amountText)
        assertEquals("$1.20", aggregate.trailingBalance?.exactAmountText)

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
    fun `logo destination prefers website url then default console url`() {
        val id = UUID.randomUUID()
        fun credential(provider: ProviderId, website: String? = null) = Credential(
            id = id,
            providerId = provider,
            credentialKind = CredentialKind.ApiKey,
            name = "测试",
            metadata = if (website == null) {
                emptyMap()
            } else {
                mapOf(CredentialMetadataKey.WebsiteURL to website)
            },
        )

        val custom = credential(ProviderId.Glm, "https://custom.example.com/console")
        assertEquals("https://custom.example.com/console", MinimalUsageCardPresentation.logoDestination(custom))
        assertEquals(
            MinimalLogoAction.OpenUrl("https://custom.example.com/console"),
            MinimalUsageCardPresentation.logoAction(hasError = false, credential = custom),
        )
        // 官网空白时回退供应商默认控制台。
        val fallback = credential(ProviderId.Glm, "   ")
        assertEquals("https://open.bigmodel.cn", MinimalUsageCardPresentation.logoDestination(fallback))
        assertEquals(
            MinimalLogoAction.OpenUrl("https://open.bigmodel.cn"),
            MinimalUsageCardPresentation.logoAction(hasError = false, credential = fallback),
        )
        // New API 无默认地址且未填官网 → 不可点。
        val noDestination = credential(ProviderId.NewAPI)
        assertNull(MinimalUsageCardPresentation.logoDestination(noDestination))
        assertEquals(
            MinimalLogoAction.Disabled,
            MinimalUsageCardPresentation.logoAction(hasError = false, credential = noDestination),
        )
        // 失败态优先于官网跳转。
        assertEquals(
            MinimalLogoAction.FailureDetails,
            MinimalUsageCardPresentation.logoAction(hasError = true, credential = custom),
        )
    }

    @Test
    fun `logo destination rejects non-http or hostless website urls`() {
        val id = UUID.randomUUID()
        fun credential(provider: ProviderId, website: String) = Credential(
            id = id,
            providerId = provider,
            credentialKind = CredentialKind.ApiKey,
            name = "测试",
            metadata = mapOf(CredentialMetadataKey.WebsiteURL to website),
        )
        listOf(
            "javascript:alert(1)",
            "ftp://example.com/console",
            "https://",
            "not a url",
            "//example.com",
            "http://",
        ).forEach { bad ->
            val credential = credential(ProviderId.Glm, bad)
            assertNull("非法官网 $bad 应不可点", MinimalUsageCardPresentation.logoDestination(credential))
            assertEquals(
                "非法官网 $bad 应禁用 Logo 点击",
                MinimalLogoAction.Disabled,
                MinimalUsageCardPresentation.logoAction(hasError = false, credential = credential),
            )
        }
        // 合法 http / https 均接受，端口与路径保留。
        assertEquals(
            "https://example.com:8443/console",
            MinimalUsageCardPresentation.logoDestination(
                credential(ProviderId.Glm, "https://example.com:8443/console"),
            ),
        )
        assertEquals(
            "http://192.168.1.2:3000",
            MinimalUsageCardPresentation.logoDestination(
                credential(ProviderId.NewAPI, "http://192.168.1.2:3000"),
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
        assertEquals("5h 暂无数据", MinimalUsageCardPresentation.columnAccessibilityLabel(progressContent.columns.single()))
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
            "空态账号，智谱 GLM，暂无用量数据",
            MinimalUsageCardPresentation.cardDescription(
                name = "空态账号",
                providerName = "智谱 GLM",
                statusText = "暂无用量数据",
                content = empty,
            ),
        )
        // 若调用方仍传「正常」，空态总述也会补入「暂无用量数据」。
        assertEquals(
            "空态账号，智谱 GLM，正常，暂无用量数据",
            MinimalUsageCardPresentation.cardDescription(
                name = "空态账号",
                providerName = "智谱 GLM",
                statusText = "正常",
                content = empty,
            ),
        )
    }

    @Test
    fun `every provider default console url mirrors mac table`() {
        assertEquals("https://routin.ai/dashboard", ProviderCatalog.defaultConsoleUrl(ProviderId.Routin))
        assertEquals("https://platform.deepseek.com", ProviderCatalog.defaultConsoleUrl(ProviderId.DeepSeek))
        assertEquals("https://open.bigmodel.cn", ProviderCatalog.defaultConsoleUrl(ProviderId.Glm))
        assertEquals("https://console.volcengine.com/ark", ProviderCatalog.defaultConsoleUrl(ProviderId.Volcengine))
        assertNull(ProviderCatalog.defaultConsoleUrl(ProviderId.NewAPI))
        assertEquals("https://commandcode.ai", ProviderCatalog.defaultConsoleUrl(ProviderId.CommandCode))
        assertEquals("https://platform.xiaomimimo.com", ProviderCatalog.defaultConsoleUrl(ProviderId.Xiaomi))
        assertEquals("https://opencode.ai/console", ProviderCatalog.defaultConsoleUrl(ProviderId.OpenCode))
        assertEquals("https://platform.stepfun.com", ProviderCatalog.defaultConsoleUrl(ProviderId.StepFun))
        assertEquals("https://platform.minimax.cn", ProviderCatalog.defaultConsoleUrl(ProviderId.MiniMax))
        assertEquals("https://open-design.ai", ProviderCatalog.defaultConsoleUrl(ProviderId.OpenDesign))
        assertEquals("https://grsai.com", ProviderCatalog.defaultConsoleUrl(ProviderId.Grsai))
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
            "主账号，智谱 GLM，正常，5h 68%，剩 2h13m，周 12%，剩 4d02h",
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
            "DeepSeek，更新失败，余额 ¥12.40，构成 充值 ¥10.00，赠金 ¥2.40",
            MinimalUsageCardPresentation.cardDescription(
                name = "DeepSeek",
                providerName = "DeepSeek",
                statusText = "更新失败",
                content = balanceContent,
            ),
        )
    }
}
