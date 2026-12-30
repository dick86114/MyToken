package ai.routin.mytoken.widget

import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetPresentationBuilderTest {

    @Test
    fun `credential widgets render window metrics in priority order up to three`() {
        val credential = WidgetTestFixtures.credential(ProviderId.Glm)
        val content = WidgetPresentationBuilder.contentFromSnapshot(
            ProviderId.Glm,
            WidgetTestFixtures.snapshot(
                credential,
                listOf(
                    WidgetTestFixtures.progress("monthly", "每月用量", 31),
                    WidgetTestFixtures.progress("weekly", "每周用量", 54),
                    WidgetTestFixtures.progress("five-hour", "5 小时用量", 22),
                    WidgetTestFixtures.valueMetric("model-calls", "模型调用量", "12", ai.routin.mytoken.domain.model.UsageMetricUnit.Request),
                ),
            ),
        )

        assertEquals(WidgetCredentialContentKind.Windows, content.kind)
        assertEquals(listOf("5h", "周", "月"), content.metrics.map { it.label })
        assertEquals(listOf(22, 54, 31), content.metrics.map { it.percent })
        assertEquals(
            listOf(WidgetPeriodKind.Clock, WidgetPeriodKind.Week, WidgetPeriodKind.Calendar),
            content.metrics.map { it.period },
        )
    }

    @Test
    fun `canonical period order keeps risk colour but not position`() {
        val credential = WidgetTestFixtures.credential(ProviderId.Volcengine)
        val content = WidgetPresentationBuilder.contentFromSnapshot(
            ProviderId.Volcengine,
            WidgetTestFixtures.snapshot(
                credential,
                listOf(
                    WidgetTestFixtures.progress("fiveHour", "近 5 小时用量", 68, health = UsageMetricHealthState.Warning),
                    WidgetTestFixtures.progress("weekly", "近一周用量", 41),
                    WidgetTestFixtures.progress("monthly", "近一月用量", 96, health = UsageMetricHealthState.Critical),
                ),
            ),
        )

        // 规范周期顺序 5h → 周 → 月；月虽为 Critical 也只换告警色，不再挪到首位。
        assertEquals(listOf("5h", "周", "月"), content.metrics.map { it.label })
        assertEquals(WidgetMetricSeverity.Critical, content.metrics.last().severity)
        assertEquals(WidgetPeriodKind.Clock, content.metrics.first().period)
    }

    @Test
    fun `canonical order places fuel and custom periods after month without a clock metric`() {
        val credential = WidgetTestFixtures.credential(ProviderId.StepFun)
        val content = WidgetPresentationBuilder.contentFromSnapshot(
            ProviderId.StepFun,
            WidgetTestFixtures.snapshot(
                credential,
                listOf(
                    WidgetTestFixtures.progress("period-2592000", "30 天用量", 73),
                    WidgetTestFixtures.progress("bonus-bonus", "加油包额度", 12),
                    WidgetTestFixtures.progress("monthly", "每月用量", 31),
                    WidgetTestFixtures.progress("weekly", "每周用量", 54),
                ),
            ),
        )
        // 无 5h：周做主排，月、加油按规范顺序取前 2 个进次排；自定义（第 4 个）被 3 条上限裁掉。
        assertEquals(listOf("周", "月", "加油"), content.metrics.map { it.label })
        assertEquals(
            listOf(WidgetPeriodKind.Week, WidgetPeriodKind.Calendar, WidgetPeriodKind.Flame),
            content.metrics.map { it.period },
        )
    }

    @Test
    fun `severity follows normalized health state not raw percent`() {
        val credential = WidgetTestFixtures.credential(ProviderId.Routin)
        val content = WidgetPresentationBuilder.contentFromSnapshot(
            ProviderId.Routin,
            WidgetTestFixtures.snapshot(
                credential,
                listOf(
                    WidgetTestFixtures.progress("fiveHour", "5 小时", 84, health = UsageMetricHealthState.Normal),
                ),
            ),
        )
        assertEquals(WidgetMetricSeverity.Normal, content.metrics.single().severity)
        val critical = WidgetPresentationBuilder.contentFromSnapshot(
            ProviderId.Routin,
            WidgetTestFixtures.snapshot(
                credential,
                listOf(
                    WidgetTestFixtures.progress("fiveHour", "5 小时", 50, health = UsageMetricHealthState.Critical),
                ),
            ),
        )
        assertEquals(WidgetMetricSeverity.Critical, critical.metrics.single().severity)
    }

    @Test
    fun `balance credentials split amount and composition`() {
        val content = WidgetPresentationBuilder.contentFromSnapshot(
            ProviderId.DeepSeek,
            WidgetTestFixtures.snapshot(
                WidgetTestFixtures.credential(ProviderId.DeepSeek, "DeepSeek 充值"),
                listOf(
                    WidgetTestFixtures.balance("12.40"),
                    WidgetTestFixtures.valueMetric("grantedBalance", "赠金余额", "2.40"),
                    WidgetTestFixtures.valueMetric("toppedUpBalance", "充值余额", "10.00"),
                ),
            ),
        )

        assertEquals(WidgetCredentialContentKind.Balance, content.kind)
        val balance = content.balance!!
        assertEquals("¥", balance.amountPrefix)
        assertEquals("12.40", balance.amountCore)
        assertEquals("¥12.40", balance.display)
        assertEquals(listOf("充值" to "¥10.00", "赠金" to "¥2.40"), balance.composition.map { it.label to it.value })
    }

    @Test
    fun `points balance uses unknown unit compact core with unit suffix`() {
        val content = WidgetPresentationBuilder.contentFromSnapshot(
            ProviderId.Grsai,
            WidgetTestFixtures.snapshot(
                WidgetTestFixtures.credential(ProviderId.Grsai, "Grsai 设计"),
                listOf(
                    WidgetTestFixtures.balance("3800", currency = "积分", label = "剩余积分"),
                    WidgetTestFixtures.valueMetric("key-remaining", "本 Key 剩余积分", "1200", currency = "积分"),
                ),
            ),
        )

        val balance = content.balance!!
        assertEquals("", balance.amountPrefix)
        assertEquals("3.8k", balance.amountCore)
        assertEquals("积分", balance.amountUnit)
        assertEquals("3.8k 积分", balance.display)
        assertEquals(listOf("本 Key 剩余积分" to "1.2k 积分"), balance.composition.map { it.label to it.value })
    }

    @Test
    fun `large currency amount gets compact form for micro`() {
        val content = WidgetPresentationBuilder.contentFromSnapshot(
            ProviderId.DeepSeek,
            WidgetTestFixtures.snapshot(
                WidgetTestFixtures.credential(ProviderId.DeepSeek, "DeepSeek 企业预付"),
                listOf(
                    WidgetTestFixtures.balance("1234567.89"),
                    WidgetTestFixtures.valueMetric("toppedUpBalance", "充值余额", "1000000.00"),
                    WidgetTestFixtures.valueMetric("grantedBalance", "赠金余额", "234567.89"),
                ),
            ),
        )

        val balance = content.balance!!
        assertEquals("¥1,234,567.89", balance.display)
        assertEquals("¥1.23M", balance.compact)
    }

    @Test
    fun `new api exposes compact token value columns`() {
        val content = WidgetPresentationBuilder.contentFromSnapshot(
            ProviderId.NewAPI,
            WidgetTestFixtures.snapshot(
                WidgetTestFixtures.credential(ProviderId.NewAPI, "New API · 自建"),
                listOf(
                    WidgetTestFixtures.valueMetric(
                        "today-token", "今日 Token", "1200000",
                        ai.routin.mytoken.domain.model.UsageMetricUnit.Token,
                    ),
                    WidgetTestFixtures.valueMetric(
                        "one-day-token", "近 24 小时 Token", "5400000",
                        ai.routin.mytoken.domain.model.UsageMetricUnit.Token,
                    ),
                    WidgetTestFixtures.valueMetric(
                        "seven-day-token", "近 7 天 Token", "32000000",
                        ai.routin.mytoken.domain.model.UsageMetricUnit.Token,
                    ),
                    WidgetTestFixtures.valueMetric(
                        "thirty-day-token", "近 30 天 Token", "120000000",
                        ai.routin.mytoken.domain.model.UsageMetricUnit.Token,
                    ),
                ),
            ),
        )

        assertEquals(WidgetCredentialContentKind.Values, content.kind)
        assertEquals(listOf("今日", "24h", "7d", "30d"), content.values.map { it.label })
        assertEquals(listOf("1.2M", "5.4M", "32M", "120M"), content.values.map { it.value })
    }

    @Test
    fun `period mapping covers fuel and custom duration`() {
        val flame = WidgetPresentationBuilder.period(
            WidgetTestFixtures.progress("bonus-bonus", "加油包额度", 12)
        )
        assertEquals("加油", flame.short)
        assertEquals(WidgetPeriodKind.Flame, flame.kind)

        val custom = WidgetPresentationBuilder.period(
            WidgetTestFixtures.progress("period-2592000", "30 天用量", 73)
        )
        assertEquals("30天", custom.short)
        assertEquals(WidgetPeriodKind.Text, custom.kind)
    }

    @Test
    fun `countdown strips remaining prefix and handles ended windows`() {
        val now = WidgetTestFixtures.NOW
        assertEquals("2h13m", WidgetTimeFormatter.countdown(now + (2 * 60 + 13) * 60_000L, now))
        assertEquals("5d03h", WidgetTimeFormatter.countdown(now + (5 * 24 * 60 + 3 * 60) * 60_000L, now))
        assertEquals("6d", WidgetTimeFormatter.countdown(now + 6 * 24 * 3600_000L, now))
        assertEquals("38m", WidgetTimeFormatter.countdown(now + 38 * 60_000L, now))
        assertEquals("已结束", WidgetTimeFormatter.countdown(now - 1000L, now))
        assertEquals(null, WidgetTimeFormatter.countdown(null, now))
    }

    @Test
    fun `credential without snapshot has no data`() {
        val credential = WidgetPresentationBuilder.buildCredential(
            WidgetTestFixtures.credential(),
            snapshot = null,
        )
        assertFalse(credential.hasData)
        assertEquals(WidgetCredentialContentKind.Windows, credential.contentKind)
        assertNotNull(credential)
        assertTrue(credential.metrics.isEmpty())
    }
}
