package ai.routin.mytoken.widget

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.model.UsageMetricUnit
import ai.routin.mytoken.domain.model.UsageSnapshot
import java.io.File
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

private fun JsonObject.contractValue(key: String): JsonElement =
    this[key] ?: error("missing contract key: $key")

private fun JsonElement.contractValue(key: String): JsonElement =
    this.jsonObject.contractValue(key)

class WidgetPresentationBuilderTest {

    @Test
    fun `credential widgets always render focus rings in window order`() {
        val credential = credential(ProviderId.CommandCode)
        val snapshot = UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = Instant.parse("2026-01-01T00:00:00Z"),
            metrics = listOf(
                progress("weekly", "周额度", 43),
                progress("five-hour", "五小时窗口", 86),
                progress("credit-progress", "购买额度", 48),
                value("request-count", "请求数", "210"),
                value("purchased-remaining", "剩余购买额度", "52"),
                value("free-remaining", "免费额度", "18"),
            ),
        )

        val compact = WidgetPresentationBuilder.makeCredentialPresentation(
            credential, snapshot, WidgetSizeKind.Compact,
        )
        val standard = WidgetPresentationBuilder.makeCredentialPresentation(
            credential, snapshot, WidgetSizeKind.Standard,
        )
        val expanded = WidgetPresentationBuilder.makeCredentialPresentation(
            credential, snapshot, WidgetSizeKind.Expanded,
        )

        // 单凭证固定聚焦环，与尺寸无关。
        assertEquals(WidgetDisplayStyle.FocusRing, compact.style)
        assertEquals(WidgetDisplayStyle.FocusRing, standard.style)
        assertEquals(WidgetDisplayStyle.FocusRing, expanded.style)
        // 只保留带进度的用量指标，按 5 小时 / 周 / 月 顺序，最多三个。
        val expectedIds = listOf("five-hour", "weekly", "credit-progress")
        assertEquals(expectedIds, compact.credential?.orderedMetrics?.map { it.id })
        assertEquals(expectedIds, standard.credential?.orderedMetrics?.map { it.id })
        assertEquals(expectedIds, expanded.credential?.orderedMetrics?.map { it.id })
    }

    @Test
    fun `severity follows the normalized health state not raw percent`() {
        fun severity(
            percent: Int,
            state: UsageMetricHealthState,
        ): WidgetMetricSeverity {
            val credential = credential(ProviderId.Routin)
            val snapshot = UsageSnapshot(
                credentialId = credential.id,
                fetchedAt = Instant.parse("2026-01-01T00:00:00Z"),
                metrics = listOf(
                    progress("fiveHour", "5 小时", percent).copy(healthState = state),
                ),
            )
            return WidgetPresentationBuilder
                .makeCredentialPresentation(credential, snapshot, WidgetSizeKind.Standard)
                .credential
                ?.primary
                ?.severity
                ?: error("missing primary metric")
        }

        // 84% is Normal under a custom 85/95 threshold even though the shared
        // contract would call it Warning; the widget must trust the state.
        assertEquals(
            WidgetMetricSeverity.Normal,
            severity(84, UsageMetricHealthState.Normal),
        )
        assertEquals(
            WidgetMetricSeverity.Warning,
            severity(85, UsageMetricHealthState.Warning),
        )
        assertEquals(
            WidgetMetricSeverity.Critical,
            severity(95, UsageMetricHealthState.Critical),
        )
        assertEquals(
            WidgetMetricSeverity.Unavailable,
            severity(95, UsageMetricHealthState.Unavailable),
        )
    }

    @Test
    fun `value only credentials fall back to their ranked metrics`() {
        val credential = credential(ProviderId.Xiaomi)
        val snapshot = UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = Instant.parse("2026-01-01T00:00:00Z"),
            metrics = listOf(
                value("history", "历史消耗", "3323413"),
                value("cache-miss", "未命中缓存", "1200000"),
            ),
        )

        val presentation = WidgetPresentationBuilder.makeCredentialPresentation(
            credential, snapshot, WidgetSizeKind.Standard,
        )

        assertEquals(
            listOf("history", "cache-miss"),
            presentation.credential?.orderedMetrics?.map { it.id },
        )
        assertEquals(listOf(null, null), presentation.credential?.orderedMetrics?.map { it.progressPercent })
    }

    @Test
    fun `single credential keeps every window metric but trims extra values`() {
        val credential = credential(ProviderId.CommandCode)
        val snapshot = UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = Instant.parse("2026-01-01T00:00:00Z"),
            metrics = listOf(
                progress("monthly", "每月用量", 31),
                progress("weekly", "每周用量", 42),
                progress("five-hour", "5 小时用量", 20),
                value("request-count", "请求数", "210"),
                value("free-remaining", "免费额度", "18"),
            ),
        )

        val presentation = WidgetPresentationBuilder.makeCredentialPresentation(
            credential, snapshot, WidgetSizeKind.Compact,
        )

        assertEquals(
            listOf("five-hour", "weekly", "monthly"),
            presentation.credential?.orderedMetrics?.map { it.id },
        )
    }

    @Test
    fun `focus ring metrics expose reset clock for the caption line`() {
        val credential = credential(ProviderId.Glm)
        val resetAt = Instant.parse("2026-01-01T06:00:00Z")
        val snapshot = UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = Instant.parse("2026-01-01T00:00:00Z"),
            metrics = listOf(
                progress("five-hour", "5 小时用量", 20).copy(windowEnd = resetAt),
                progress("weekly", "每周用量", 42).copy(windowEnd = resetAt),
            ),
        )

        val presentation = WidgetPresentationBuilder.makeCredentialPresentation(
            credential, snapshot, WidgetSizeKind.Standard,
        )
        val expectedClock = DateTimeFormatter.ofPattern("HH:mm")
            .format(resetAt.atZone(ZoneId.systemDefault()))

        assertEquals(2, presentation.credential?.orderedMetrics?.size)
        presentation.credential?.orderedMetrics?.forEach { metric ->
            assertEquals("重置 $expectedClock", metric.resetText)
            assertEquals(expectedClock, metric.resetClockText)
        }
    }

    @Test
    fun `overview widgets always render signal tiles`() {
        val credential = credential(ProviderId.CommandCode)
        val snapshot = UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = Instant.parse("2026-01-01T00:00:00Z"),
            metrics = listOf(
                progress("monthly", "每月用量", 31),
                progress("weekly", "每周用量", 42),
                progress("five-hour", "5 小时用量", 20),
                value("request-count", "请求数", "210"),
            ),
        )

        val presentation = WidgetPresentationBuilder.makeOverviewPresentation(
            entries = listOf(credential to snapshot),
            size = WidgetSizeKind.Standard,
        )

        assertEquals(WidgetDisplayStyle.SignalTiles, presentation.style)
        assertEquals(
            listOf("five-hour", "weekly", "monthly"),
            presentation.credential?.orderedMetrics?.map { it.id },
        )
    }

    @Test
    fun `xiaomi value text preserves full grouped numbers`() {
        val credential = credential(ProviderId.Xiaomi)
        val snapshot = UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = Instant.parse("2026-01-01T00:00:00Z"),
            metrics = listOf(
                value("history", "历史消耗", "3323413"),
                value("cache-miss", "未命中缓存", "1200000"),
            ),
        )

        val presentation = WidgetPresentationBuilder.makeCredentialPresentation(
            credential, snapshot, WidgetSizeKind.Expanded,
        )

        assertEquals("3,323,413", presentation.credential?.primary?.valueText)
        assertEquals(
            "1,200,000",
            presentation.credential?.secondary?.firstOrNull { it.id == "cache-miss" }?.valueText,
        )
    }

    @Test
    fun `glm follows main card progress order and omits amounts`() {
        val credential = credential(ProviderId.Glm)
        val resetAt = Instant.parse("2026-01-01T06:00:00Z")
        val snapshot = UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = Instant.parse("2026-01-01T00:00:00Z"),
            metrics = listOf(
                requestMetric("model-calls", "模型调用量", "12"),
                requestMetric("zcode-mcp", "MCP 调用量", "3"),
                progress("monthly", "每月用量", 31).copy(windowEnd = resetAt),
                progress("weekly", "每周用量", 42).copy(windowEnd = resetAt),
                progress("five-hour", "5 小时用量", 20).copy(windowEnd = resetAt),
            ),
        )

        val presentation = WidgetPresentationBuilder.makeCredentialPresentation(
            credential,
            snapshot,
            WidgetSizeKind.Standard,
        )

        assertEquals(
            listOf("five-hour", "weekly", "monthly"),
            presentation.credential?.orderedMetrics?.map { it.id },
        )
        assertEquals("5h", presentation.credential?.primary?.label)
        assertEquals("", presentation.credential?.primary?.detailText)
        assertEquals(
            "重置 " + DateTimeFormatter.ofPattern("HH:mm")
                .format(resetAt.atZone(ZoneId.systemDefault())),
            presentation.credential?.primary?.resetText,
        )
    }

    @Test
    fun `balance providers only keep the balance metric`() {
        val credential = credential(ProviderId.DeepSeek)
        val snapshot = UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = Instant.parse("2026-01-01T00:00:00Z"),
            metrics = listOf(
                value("grantedBalance", "赠金余额", "4"),
                value("toppedUpBalance", "充值余额", "6"),
                balance("balance", "账户余额", "10"),
            ),
        )

        val presentation = WidgetPresentationBuilder.makeCredentialPresentation(
            credential,
            snapshot,
            WidgetSizeKind.Standard,
        )

        assertEquals(listOf("balance"), presentation.credential?.orderedMetrics?.map { it.id })
        assertEquals(true, presentation.credential?.isBalanceOnly)
        assertEquals("¥10.00", presentation.credential?.primary?.valueText)
    }

    @Test
    fun `grsai balance widget uses compact integral without unit and hides key remaining`() {
        val credential = credential(ProviderId.Grsai)
        val snapshot = UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = Instant.parse("2026-12-22T08:00:00Z"),
            metrics = listOf(
                UsageMetric(
                    id = "balance",
                    label = "剩余积分",
                    value = BigDecimal("3800"),
                    unit = UsageMetricUnit.Currency,
                    presentation = UsageMetricPresentation.Balance,
                    semantic = UsageMetricSemantic.Balance,
                    currencyCode = "积分",
                    healthState = UsageMetricHealthState.Normal,
                ),
                UsageMetric(
                    id = "key-remaining",
                    label = "本 Key 剩余积分",
                    value = BigDecimal("1200"),
                    unit = UsageMetricUnit.Currency,
                    presentation = UsageMetricPresentation.Value,
                    semantic = UsageMetricSemantic.Value,
                    currencyCode = "积分",
                    healthState = UsageMetricHealthState.Normal,
                ),
            ),
        )

        val presentation = WidgetPresentationBuilder.makeCredentialPresentation(
            credential,
            snapshot,
            WidgetSizeKind.Standard,
        )

        assertEquals(listOf("balance"), presentation.credential?.orderedMetrics?.map { it.id })
        assertEquals(true, presentation.credential?.isBalanceOnly)
        assertEquals("3.8k", presentation.credential?.primary?.valueText)
        assertEquals("剩余积分", presentation.credential?.primary?.label)
    }

    @Test
    fun `widget keeps known unitless and empty currencies in legacy format`() {
        val credential = credential(ProviderId.Grsai)
        fun balanceText(raw: String, currency: String?): String {
            val snapshot = UsageSnapshot(
                credentialId = credential.id,
                fetchedAt = Instant.parse("2026-12-22T08:00:00Z"),
                metrics = listOf(
                    UsageMetric(
                        id = "balance",
                        label = "余额",
                        value = BigDecimal(raw),
                        unit = UsageMetricUnit.Currency,
                        presentation = UsageMetricPresentation.Balance,
                        semantic = UsageMetricSemantic.Balance,
                        currencyCode = currency,
                        healthState = UsageMetricHealthState.Normal,
                    ),
                ),
            )
            return WidgetPresentationBuilder.makeCredentialPresentation(
                credential,
                snapshot,
                WidgetSizeKind.Standard,
            ).credential?.primary?.valueText ?: error("missing primary metric")
        }

        assertEquals("单位 3800.00", balanceText("3800", "单位"))
        assertEquals("¥3800.00", balanceText("3800", "￥"))
        assertEquals("¥3800.00", balanceText("3800", "人民币"))
        assertEquals("¥3800.00", balanceText("3800", "元"))
        assertEquals("$3800.00", balanceText("3800", "US$"))
        assertEquals("£3800.00", balanceText("3800", "GBP"))
        assertEquals("JP¥3800.00", balanceText("3800", "JPY"))
        assertEquals("HK$3800.00", balanceText("3800", "hkd"))
        assertEquals("AUD 3800.00", balanceText("3800", "aud"))
        assertEquals("3800.00", balanceText("3800", null))
        assertEquals("3.8k", balanceText("3800", "积分"))
    }

    @Test
    fun `widget currency formatting matches shared contract`() {
        val canon = Json.parseToJsonElement(
            File(
                File(requireNotNull(System.getProperty("widget.contracts.dir"))),
                "../currency-contracts/currency-format-v1.json",
            ).readText(),
        ).jsonObject
        val credential = credential(ProviderId.Grsai)
        fun balanceText(raw: String, currency: String?): String {
            val snapshot = UsageSnapshot(
                credentialId = credential.id,
                fetchedAt = Instant.parse("2026-12-22T08:00:00Z"),
                metrics = listOf(
                    UsageMetric(
                        id = "balance",
                        label = "余额",
                        value = BigDecimal(raw),
                        unit = UsageMetricUnit.Currency,
                        presentation = UsageMetricPresentation.Balance,
                        semantic = UsageMetricSemantic.Balance,
                        currencyCode = currency,
                        healthState = UsageMetricHealthState.Normal,
                    ),
                ),
            )
            return WidgetPresentationBuilder.makeCredentialPresentation(
                credential,
                snapshot,
                WidgetSizeKind.Standard,
            ).credential?.primary?.valueText ?: error("missing primary metric")
        }

        val symbols = canon.contractValue("symbols").jsonObject
        for ((code, symbol) in symbols) {
            assertEquals(
                "widget symbol($code)",
                symbol.jsonPrimitive.content + "100.00",
                balanceText("100", code),
            )
        }
        for (code in canon.contractValue("knownCurrencies").contractValue("unsymbolizedCodes").jsonArray) {
            val raw = code.jsonPrimitive.content
            assertEquals("widget prefix($raw)", "$raw 100.00", balanceText("100", raw))
        }
        assertEquals("AUD 100.00", balanceText("100", "aud"))
        assertEquals("100.00", balanceText("100", null))
        assertEquals("100.00", balanceText("100", ""))
        assertEquals("¥100.00", balanceText("100", "￥"))
        assertEquals("$100.00", balanceText("100", "us$"))

        val examples = canon.contractValue("unknownCurrency").contractValue("examples").jsonObject
        for ((input, expected) in examples) {
            assertEquals(
                "widget compact($input)",
                expected.jsonPrimitive.content,
                balanceText(input, "积分"),
            )
        }
    }

    @Test
    fun `grsai balance widget uses the same compact boundary rules as home cards`() {
        val credential = credential(ProviderId.Grsai)
        val cases = listOf(
            "0" to "0",
            "0.5" to "0.5",
            "128.50" to "128.5",
            "999" to "999",
            "999.94" to "999.94",
            "999.95" to "1k",
            "999.99" to "1k",
            "1000" to "1k",
            "1234" to "1.2k",
            "12345" to "12.3k",
            "123456" to "123.5k",
            "999949" to "999.9k",
            "999950" to "1M",
            "1000000" to "1M",
            "30301762" to "30.3M",
            "100000000" to "100M",
            "1250000000" to "1.3B",
            "999949000000" to "999.9B",
            "999950000000" to "1T",
            "1000000000000" to "1T",
            "1500000000000" to "1.5T",
            "-0.001" to "0",
            "-0.004" to "0",
            "-0.005" to "-0.01",
            "-1500" to "-1.5k",
            "-999.95" to "-1k",
            "-999950000000" to "-1T",
        )
        cases.forEach { (raw, expected) ->
            val snapshot = UsageSnapshot(
                credentialId = credential.id,
                fetchedAt = Instant.parse("2026-12-22T08:00:00Z"),
                metrics = listOf(
                    UsageMetric(
                        id = "balance",
                        label = "剩余积分",
                        value = BigDecimal(raw),
                        unit = UsageMetricUnit.Currency,
                        presentation = UsageMetricPresentation.Balance,
                        semantic = UsageMetricSemantic.Balance,
                        currencyCode = "积分",
                        healthState = UsageMetricHealthState.Normal,
                    ),
                ),
            )
            val presentation = WidgetPresentationBuilder.makeCredentialPresentation(
                credential,
                snapshot,
                WidgetSizeKind.Standard,
            )
            assertEquals(
                "widget currency($raw)",
                expected,
                presentation.credential?.primary?.valueText,
            )
        }
    }

    @Test
    fun `credential presentation exposes updated at and single credential total`() {
        val credential = credential(ProviderId.Routin)
        val fetchedAt = Instant.parse("2026-12-22T08:05:00Z")
        val snapshot = UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = fetchedAt,
            metrics = listOf(progress("five-hour", "5 小时用量", 20)),
        )

        val presentation = WidgetPresentationBuilder.makeCredentialPresentation(
            credential,
            snapshot,
            WidgetSizeKind.Standard,
        )

        val expectedClock = DateTimeFormatter.ofPattern("HH:mm")
            .format(fetchedAt.atZone(ZoneId.systemDefault()))
        assertEquals("更新于 $expectedClock", presentation.updatedAtText)
        assertEquals(1, presentation.totalCredentialCount)
        assertEquals(0, presentation.overflowCount)
    }

    @Test
    fun `overview caps visible entries by size and reports overflow`() {
        val fetchedAt = Instant.parse("2026-12-22T08:09:00Z")
        val credentials = (0 until 6).map { index ->
            credential(ProviderId.Routin).copy(name = "凭证 $index", sortOrder = index)
        }
        val snapshots = credentials.map { credential ->
            credential to UsageSnapshot(
                credentialId = credential.id,
                fetchedAt = fetchedAt,
                metrics = listOf(
                    if (credential.sortOrder == 5) {
                        progress("five-hour", "5 小时用量", 98).copy(
                            healthState = UsageMetricHealthState.Unavailable,
                        )
                    } else {
                        progress("five-hour", "5 小时用量", 20)
                    },
                ),
            )
        }

        val compact = WidgetPresentationBuilder.makeOverviewPresentation(snapshots, WidgetSizeKind.Compact)
        val wide = WidgetPresentationBuilder.makeOverviewPresentation(snapshots, WidgetSizeKind.Wide)
        val standard = WidgetPresentationBuilder.makeOverviewPresentation(snapshots, WidgetSizeKind.Standard)
        val expanded = WidgetPresentationBuilder.makeOverviewPresentation(snapshots, WidgetSizeKind.Expanded)

        assertEquals(1, compact.credentials.size)
        assertEquals(5, compact.overflowCount)
        assertEquals(2, wide.credentials.size)
        assertEquals(4, wide.overflowCount)
        assertEquals(2, standard.credentials.size)
        assertEquals(4, standard.overflowCount)
        assertEquals(4, expanded.credentials.size)
        assertEquals(2, expanded.overflowCount)
        assertEquals(6, expanded.totalCredentialCount)
        // 风险优先：不可用凭证排在配置顺序最前面。
        assertEquals(credentials[5].id, compact.credential?.id)
        assertEquals(credentials[5].id, expanded.credentials.first().id)
        val expectedClock = DateTimeFormatter.ofPattern("HH:mm")
            .format(fetchedAt.atZone(ZoneId.systemDefault()))
        assertEquals("更新于 $expectedClock", compact.updatedAtText)
    }

    @Test
    fun `overview excludes disabled credentials from total and visible entries`() {
        val enabled = credential(ProviderId.Routin)
        val disabled = credential(ProviderId.DeepSeek).copy(isEnabled = false)

        val presentation = WidgetPresentationBuilder.makeOverviewPresentation(
            entries = listOf(
                disabled to UsageSnapshot(
                    credentialId = disabled.id,
                    fetchedAt = Instant.parse("2026-12-22T08:00:00Z"),
                    metrics = listOf(progress("five-hour", "5 小时用量", 10)),
                ),
                enabled to null,
            ),
            size = WidgetSizeKind.Expanded,
        )

        assertEquals(listOf(enabled.id), presentation.credentials.map { it.id })
        assertEquals(1, presentation.totalCredentialCount)
        assertEquals(0, presentation.overflowCount)
    }

    private fun credential(providerId: ProviderId) = Credential(
        id = UUID.randomUUID(),
        providerId = providerId,
        credentialKind = CredentialKind.ApiKey,
        name = "测试凭证",
    )

    private fun progress(id: String, label: String, percent: Int) = UsageMetric(
        id = id,
        label = label,
        used = percent.toBigDecimal(),
        limit = 100.toBigDecimal(),
        remaining = (100 - percent).toBigDecimal(),
        unit = UsageMetricUnit.Token,
        presentation = UsageMetricPresentation.Progress,
        semantic = UsageMetricSemantic.UsedQuota,
        healthState = UsageMetricHealthState.Normal,
    )

    private fun value(id: String, label: String, raw: String) = UsageMetric(
        id = id,
        label = label,
        value = raw.toBigDecimal(),
        unit = UsageMetricUnit.Token,
        presentation = UsageMetricPresentation.Value,
        semantic = UsageMetricSemantic.Value,
        healthState = UsageMetricHealthState.Normal,
    )

    private fun requestMetric(id: String, label: String, raw: String) = UsageMetric(
        id = id,
        label = label,
        value = raw.toBigDecimal(),
        unit = UsageMetricUnit.Request,
        presentation = UsageMetricPresentation.Value,
        semantic = UsageMetricSemantic.Value,
        healthState = UsageMetricHealthState.Normal,
    )

    private fun balance(id: String, label: String, raw: String) = UsageMetric(
        id = id,
        label = label,
        value = raw.toBigDecimal(),
        unit = UsageMetricUnit.Currency,
        presentation = UsageMetricPresentation.Balance,
        semantic = UsageMetricSemantic.Balance,
        currencyCode = "CNY",
        healthState = UsageMetricHealthState.Normal,
    )
}
