package ai.routin.mytoken.widget

import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.model.UsageMetricUnit
import java.io.File
import java.math.BigDecimal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.Assert.assertEquals
import org.junit.Test

private fun JsonObject.contractValue(key: String): JsonElement =
    this[key] ?: error("missing contract key: $key")

private fun JsonElement.contractValue(key: String): JsonElement =
    this.jsonObject.contractValue(key)

class WidgetMetricRankerTest {
    private val fixture = Json.parseToJsonElement(
        File(
            requireNotNull(System.getProperty("widget.contracts.dir")),
            "widget-cases.json",
        ).readText(),
    ).jsonObject

    @Test
    fun `ranker matches shared provider contracts`() {
        for (case in fixture.contractValue("cases").jsonArray.map { it.jsonObject }) {
            val credential = case.contractValue("credential").jsonObject
            val metrics = credential.contractValue("metrics").jsonArray.map { metric(it.jsonObject) }
            val selection = WidgetMetricRanker.rank(
                providerId = ProviderId.fromRawValue(case.contractValue("providerID").jsonPrimitive.content),
                metrics = metrics,
                fixedMetricId = case["fixedMetricID"]?.jsonPrimitive?.contentOrNull,
                capacity = case.contractValue("capacity").jsonPrimitive.int,
            )

            assertEquals(
                case.contractValue("expectedMetricIDs").jsonArray.map { it.jsonPrimitive.content },
                selection.orderedMetrics.map { it.id },
            )
            assertEquals(
                case.contractValue("expectedPrimaryMetricID").jsonPrimitive.content,
                selection.primary?.id,
            )
            assertEquals(
                case.contractValue("expectedFixedMetricUnavailable").jsonPrimitive.boolean,
                selection.fixedMetricUnavailable,
            )
        }
    }

    @Test
    fun `minimax ranks plan windows before balance metrics`() {
        val balance = UsageMetric(
            id = "balance",
            label = "可用余额",
            value = BigDecimal("128"),
            unit = UsageMetricUnit.Currency,
            presentation = UsageMetricPresentation.Balance,
            semantic = UsageMetricSemantic.Balance,
            currencyCode = "CNY",
            healthState = UsageMetricHealthState.Normal,
        )
        val fiveHour = progress("five-hour", 8)
        val weekly = progress("weekly", 42)

        val selection = WidgetMetricRanker.rank(
            providerId = ProviderId.MiniMax,
            metrics = listOf(balance, weekly, fiveHour),
            fixedMetricId = null,
            capacity = 3,
        )

        assertEquals("five-hour", selection.primary?.id)
        assertEquals(listOf("five-hour", "weekly", "balance"), selection.orderedMetrics.map { it.id })
    }

    @Test
    fun `opendesign ranks windows before balance metrics`() {
        val balance = UsageMetric(
            id = "balance",
            label = "可用余额",
            value = BigDecimal("0.64"),
            unit = UsageMetricUnit.Currency,
            presentation = UsageMetricPresentation.Balance,
            semantic = UsageMetricSemantic.Balance,
            currencyCode = "USD",
            healthState = UsageMetricHealthState.Normal,
        )
        val fiveHour = progress("five-hour", 10)
        val weekly = progress("weekly", 5)

        val selection = WidgetMetricRanker.rank(
            providerId = ProviderId.OpenDesign,
            metrics = listOf(balance, weekly, fiveHour),
            fixedMetricId = null,
            capacity = 3,
        )

        assertEquals("five-hour", selection.primary?.id)
        assertEquals(
            listOf("five-hour", "weekly", "balance"),
            selection.orderedMetrics.map { it.id },
        )
    }

    @Test
    fun `stepfun ranks plan-total then bonus before status and balance first in api mode`() {
        val planStatus = UsageMetric(
            id = "plan-status",
            label = "订阅状态",
            value = BigDecimal.ONE,
            unit = UsageMetricUnit.Boolean_,
            presentation = UsageMetricPresentation.Status,
            semantic = UsageMetricSemantic.Status,
            healthState = UsageMetricHealthState.Normal,
        )
        val selection = WidgetMetricRanker.rank(
            providerId = ProviderId.StepFun,
            metrics = listOf(planStatus, progress("bonus-bonus", 44), progress("plan-total", 63)),
            fixedMetricId = null,
            capacity = 3,
        )
        assertEquals("plan-total", selection.primary?.id)
        assertEquals(
            listOf("plan-total", "bonus-bonus", "plan-status"),
            selection.orderedMetrics.map { it.id },
        )

        val balance = UsageMetric(
            id = "balance",
            label = "余额",
            value = BigDecimal("128.40"),
            unit = UsageMetricUnit.Currency,
            presentation = UsageMetricPresentation.Balance,
            semantic = UsageMetricSemantic.Balance,
            currencyCode = "CNY",
            healthState = UsageMetricHealthState.Normal,
        )
        val apiSelection = WidgetMetricRanker.rank(
            providerId = ProviderId.StepFun,
            metrics = listOf(planStatus, balance, progress("grantedBalance", 1), progress("toppedUpBalance", 1)),
            fixedMetricId = null,
            capacity = 4,
        )
        assertEquals("balance", apiSelection.primary?.id)
    }

    @Test
    fun `grsai ranks account balance before key remaining`() {
        val balance = UsageMetric(
            id = "balance",
            label = "剩余积分",
            value = BigDecimal("3800"),
            unit = UsageMetricUnit.Currency,
            presentation = UsageMetricPresentation.Balance,
            semantic = UsageMetricSemantic.Balance,
            currencyCode = "积分",
            healthState = UsageMetricHealthState.Normal,
        )
        val keyRemaining = UsageMetric(
            id = "key-remaining",
            label = "本 Key 剩余积分",
            value = BigDecimal("1200"),
            unit = UsageMetricUnit.Currency,
            presentation = UsageMetricPresentation.Value,
            semantic = UsageMetricSemantic.Value,
            currencyCode = "积分",
            healthState = UsageMetricHealthState.Normal,
        )

        val selection = WidgetMetricRanker.rank(
            providerId = ProviderId.Grsai,
            metrics = listOf(keyRemaining, balance),
            fixedMetricId = null,
            capacity = 3,
        )

        assertEquals("balance", selection.primary?.id)
        assertEquals(listOf("balance", "key-remaining"), selection.orderedMetrics.map { it.id })
    }

    @Test
    fun `fixture covers every provider capability and stepfun orders plan status`() {
        val covered = fixture.contractValue("cases").jsonArray
            .map { it.jsonObject.contractValue("providerID").jsonPrimitive.content }
            .toSet()
        val capabilities = Json.parseToJsonElement(
            File(
                File(requireNotNull(System.getProperty("widget.contracts.dir"))),
                "../provider-contracts/provider-capabilities.json",
            ).readText(),
        ).jsonObject
        val expected = capabilities.contractValue("providers").jsonArray
            .map { it.jsonObject.contractValue("providerId").jsonPrimitive.content }
            .toSet()
        assertEquals(expected, covered)

        val status = UsageMetric(
            id = "plan-status",
            label = "订阅状态",
            value = BigDecimal.ONE,
            unit = UsageMetricUnit.Boolean_,
            presentation = UsageMetricPresentation.Status,
            semantic = UsageMetricSemantic.Status,
            healthState = UsageMetricHealthState.Normal,
        )
        val availability = UsageMetric(
            id = "availability",
            label = "账户状态",
            value = BigDecimal.ONE,
            unit = UsageMetricUnit.Boolean_,
            presentation = UsageMetricPresentation.Status,
            semantic = UsageMetricSemantic.Status,
            healthState = UsageMetricHealthState.Normal,
        )
        val selection = WidgetMetricRanker.rank(
            providerId = ProviderId.StepFun,
            metrics = listOf(
                progress("period-2592000", 50),
                status,
                availability,
                progress("bonus-bonus", 44),
                progress("plan-total", 63),
            ),
            fixedMetricId = null,
            capacity = 5,
        )
        assertEquals(
            listOf("plan-total", "bonus-bonus", "availability", "plan-status", "period-2592000"),
            selection.orderedMetrics.map { it.id },
        )
    }

    @Test
    fun `missing fixed metric is reported while real metrics remain`() {
        val selection = WidgetMetricRanker.rank(
            providerId = ProviderId.CommandCode,
            metrics = listOf(progress("five-hour", 86), progress("weekly", 43)),
            fixedMetricId = "not-present",
            capacity = 2,
        )

        assertEquals("five-hour", selection.primary?.id)
        assertEquals(true, selection.fixedMetricUnavailable)
        assertEquals(listOf("five-hour", "weekly"), selection.orderedMetrics.map { it.id })
    }

    private fun metric(json: JsonObject) = UsageMetric(
        id = json.contractValue("id").jsonPrimitive.content,
        label = json.contractValue("label").jsonPrimitive.content,
        used = json["used"]?.jsonPrimitive?.content?.toBigDecimalOrNull(),
        limit = json["limit"]?.jsonPrimitive?.content?.toBigDecimalOrNull(),
        remaining = json["remaining"]?.jsonPrimitive?.content?.toBigDecimalOrNull(),
        value = json["value"]?.jsonPrimitive?.content?.toBigDecimalOrNull(),
        unit = UsageMetricUnit.fromRawValue(json.contractValue("unit").jsonPrimitive.content)!!,
        presentation = UsageMetricPresentation.fromRawValue(
            json.contractValue("presentation").jsonPrimitive.content
        )!!,
        semantic = UsageMetricSemantic.fromRawValue(json.contractValue("semantic").jsonPrimitive.content)!!,
        currencyCode = json["currencyCode"]?.jsonPrimitive?.contentOrNull,
        healthState = UsageMetricHealthState.Normal,
    )

    private fun progress(id: String, percent: Int) = UsageMetric(
        id = id,
        label = id,
        used = percent.toBigDecimal(),
        limit = 100.toBigDecimal(),
        remaining = (100 - percent).toBigDecimal(),
        unit = UsageMetricUnit.Token,
        presentation = UsageMetricPresentation.Progress,
        semantic = UsageMetricSemantic.UsedQuota,
        healthState = UsageMetricHealthState.Normal,
    )
}
