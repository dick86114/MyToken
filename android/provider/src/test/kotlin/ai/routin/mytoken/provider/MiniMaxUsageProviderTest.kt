package ai.routin.mytoken.provider

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.model.UsageMetricUnit
import ai.routin.mytoken.domain.usage.UsageProviderException
import ai.routin.mytoken.provider.http.HttpTransport
import ai.routin.mytoken.provider.http.ProviderHttpRequest
import ai.routin.mytoken.provider.http.ProviderHttpResponse
import ai.routin.mytoken.provider.minimax.MiniMaxUsageProvider
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class MiniMaxUsageProviderTest {

    private val fixedClock: Clock = Clock.fixed(Instant.parse("2026-12-14T08:09:10Z"), ZoneOffset.UTC)
    private val secret = CredentialSecret.ApiKey("minimax-test-key")

    private fun credential(
        usageKind: String?,
        metadata: Map<CredentialMetadataKey, String> = emptyMap(),
    ) = Credential(
        id = UUID.fromString("55555555-5555-4555-8555-555555555555"),
        providerId = ProviderId.MiniMax,
        credentialKind = CredentialKind.ApiKey,
        name = "MiniMax",
        metadata = if (usageKind == null) {
            metadata
        } else {
            metadata + (CredentialMetadataKey.UsageKind to usageKind)
        },
    )

    private fun provider(
        body: String? = null,
        statusCode: Int = 200,
        requests: MutableList<ProviderHttpRequest>? = null,
    ): MiniMaxUsageProvider = MiniMaxUsageProvider(
        transport = HttpTransport { request ->
            requests?.add(request)
            ProviderHttpResponse(statusCode, (body ?: "").toByteArray())
        },
        clock = fixedClock,
    )

    // ---- M Plan 套餐 ----------------------------------------------------------

    @Test
    fun planMapsPercentWindowsAndMillisecondResetTimes() = runTest {
        val requests = mutableListOf<ProviderHttpRequest>()
        val body = """
            {"model_remains":[{"model_name":"general",
              "current_interval_used_percent":"8%","current_interval_status":1,
              "end_time":1767196800000,"remains_time":3600000,
              "current_weekly_used_percent":"42.5%","current_weekly_status":1,
              "weekly_end_time":1767801600000,"weekly_remains_time":86400000}],
             "base_resp":{"status_code":0,"status_msg":"success"}}
        """.trimIndent()

        val snapshot = provider(body, requests = requests)
            .fetchUsage(credential("plan"), secret)
            .getOrThrow()

        assertEquals("M Plan", snapshot.planName)
        assertEquals("plan", snapshot.usageKind)
        assertEquals("https://api.minimax.cn/backend/account/token_plan/remains_percent", requests.single().url)
        assertEquals("Bearer minimax-test-key", requests.single().headers["Authorization"])
        assertEquals(listOf("five-hour", "weekly"), snapshot.metrics.map { it.id })

        val fiveHour = snapshot.metrics[0]
        assertEquals("5 小时用量", fiveHour.label)
        assertEquals(0, fiveHour.used!!.compareTo(BigDecimal("8")))
        assertEquals(0, fiveHour.limit!!.compareTo(BigDecimal("100")))
        assertEquals(0, fiveHour.remaining!!.compareTo(BigDecimal("92")))
        assertEquals(UsageMetricUnit.Token, fiveHour.unit)
        assertEquals(UsageMetricPresentation.Progress, fiveHour.presentation)
        assertEquals(UsageMetricSemantic.UsedQuota, fiveHour.semantic)
        assertEquals(Instant.ofEpochSecond(1_767_196_800), fiveHour.windowEnd)
        assertEquals(UsageMetricHealthState.Normal, fiveHour.healthState)

        val weekly = snapshot.metrics[1]
        assertEquals("每周用量", weekly.label)
        assertEquals(0, weekly.used!!.compareTo(BigDecimal("42.5")))
        assertEquals(0, weekly.remaining!!.compareTo(BigDecimal("57.5")))
        assertEquals(Instant.ofEpochSecond(1_767_801_600), weekly.windowEnd)
    }

    @Test
    fun planAcceptsNumericPercentAndFollowsSharedHealthThresholds() = runTest {
        val body = """
            {"model_remains":[{"model_name":"general",
              "current_interval_used_percent":96,"current_interval_status":2,
              "end_time":1767196800000,
              "current_weekly_used_percent":81,"current_weekly_status":1,
              "weekly_end_time":1767801600000}],
             "base_resp":{"status_code":0,"status_msg":"success"}}
        """.trimIndent()

        val snapshot = provider(body).fetchUsage(credential("plan"), secret).getOrThrow()

        assertEquals(0, snapshot.metrics[0].used!!.compareTo(BigDecimal("96")))
        assertEquals(UsageMetricHealthState.Critical, snapshot.metrics[0].healthState)
        assertEquals(UsageMetricHealthState.Warning, snapshot.metrics[1].healthState)
    }

    @Test
    fun planStatusThreeOmitsTheFiveHourWindow() = runTest {
        val body = """
            {"model_remains":[{"model_name":"general",
              "current_interval_used_percent":"0%","current_interval_status":3,"end_time":0,
              "current_weekly_used_percent":"12%","current_weekly_status":1,
              "weekly_end_time":1767801600000}],
             "base_resp":{"status_code":0,"status_msg":"success"}}
        """.trimIndent()

        val snapshot = provider(body).fetchUsage(credential("plan"), secret).getOrThrow()

        assertEquals(listOf("weekly"), snapshot.metrics.map { it.id })
        assertEquals(0, snapshot.metrics.single().used!!.compareTo(BigDecimal("12")))
    }

    @Test
    fun planDoesNotInventAbsoluteQuotaOrSubscriptionExpiry() = runTest {
        val body = """
            {"model_remains":[{"model_name":"general",
              "current_interval_used_percent":"8%","current_interval_status":1,"end_time":1767196800000,
              "current_weekly_used_percent":"8%","current_weekly_status":1,
              "weekly_end_time":1767801600000}],
             "base_resp":{"status_code":0,"status_msg":"success"}}
        """.trimIndent()

        val snapshot = provider(body).fetchUsage(credential("plan"), secret).getOrThrow()

        assertNull(snapshot.subscriptionStartAt)
        assertNull(snapshot.subscriptionEndAt)
        assertNull(snapshot.statusText)
        snapshot.metrics.forEach { metric ->
            assertEquals(0, metric.limit!!.compareTo(BigDecimal("100")))
            assertEquals(UsageMetricUnit.Token, metric.unit)
        }
    }

    @Test
    fun planBusinessErrorCodesMapToActionableErrors() = runTest {
        val unauthorized = provider(
            """{"model_remains":[],"base_resp":{"status_code":1016,"status_msg":"invalid api key"}}""",
        ).fetchUsage(credential("plan"), secret).exceptionOrNull()
        assertTrue(unauthorized is UsageProviderException.Unauthorized)

        val forbidden = provider(
            """{"model_remains":[],"base_resp":{"status_code":1003,"status_msg":"no permission"}}""",
        ).fetchUsage(credential("plan"), secret).exceptionOrNull()
        assertTrue(forbidden is UsageProviderException.ProviderMessage)
        assertTrue(forbidden.message!!.contains("订阅 Key"))
    }

    @Test
    fun missingPlanEntriesIsInvalidResponse() = runTest {
        val error = provider(
            """{"model_remains":[],"base_resp":{"status_code":0,"status_msg":"success"}}""",
        ).fetchUsage(credential("plan"), secret).exceptionOrNull()

        assertTrue(error is UsageProviderException.InvalidResponse)
    }

    // ---- 按量余额 -------------------------------------------------------------

    @Test
    fun balanceMapsAmountsCurrencyAndSecondTimestamp() = runTest {
        val requests = mutableListOf<ProviderHttpRequest>()
        val body = """
            {"available_amount":"128.40","cash_balance":"100.00","voucher_balance":"28.40",
             "overdraft_limit":"50.00","owed_amount":"0.00","currency":"CNY","balance_as_of":1767196800}
        """.trimIndent()

        val snapshot = provider(body, requests = requests)
            .fetchUsage(credential("api"), secret)
            .getOrThrow()

        assertEquals("按量余额", snapshot.planName)
        assertEquals("api", snapshot.usageKind)
        assertEquals("https://api.minimax.cn/v1/admin/balance", requests.single().url)
        assertEquals(
            listOf("balance", "cashBalance", "voucherBalance", "overdraftLimit", "availability"),
            snapshot.metrics.map { it.id },
        )
        val balance = snapshot.metrics[0]
        assertEquals("可用余额", balance.label)
        assertEquals(0, balance.value!!.compareTo(BigDecimal("128.40")))
        assertEquals("CNY", balance.currencyCode)
        assertEquals(UsageMetricPresentation.Balance, balance.presentation)
        assertEquals(UsageMetricSemantic.Balance, balance.semantic)
        assertEquals(UsageMetricHealthState.Normal, balance.healthState)
        assertNull(balance.windowEnd)
        assertEquals(0, snapshot.metrics[1].value!!.compareTo(BigDecimal("100.00")))
        assertEquals("现金余额", snapshot.metrics[1].label)
        assertEquals(0, snapshot.metrics[2].value!!.compareTo(BigDecimal("28.40")))
        assertEquals("代金券", snapshot.metrics[2].label)
        assertEquals(0, snapshot.metrics[3].value!!.compareTo(BigDecimal("50.00")))
        assertEquals(0, snapshot.metrics[4].value!!.compareTo(BigDecimal.ONE))
        assertEquals(1, snapshot.status)
    }

    @Test
    fun balanceDropsZeroOptionalAmountsButKeepsBalanceAndStatus() = runTest {
        val body = """
            {"available_amount":0,"cash_balance":0,"voucher_balance":0,
             "overdraft_limit":0,"owed_amount":0,"currency":"CNY"}
        """.trimIndent()

        val snapshot = provider(body).fetchUsage(credential("api"), secret).getOrThrow()

        assertEquals(listOf("balance", "availability"), snapshot.metrics.map { it.id })
        assertEquals(UsageMetricHealthState.Critical, snapshot.metrics[0].healthState)
    }

    @Test
    fun owedOrNegativeBalanceIsCriticalAndUnavailable() = runTest {
        val body = """
            {"available_amount":"-12.50","cash_balance":"0","voucher_balance":"0",
             "overdraft_limit":"0","owed_amount":"12.50","currency":"usd"}
        """.trimIndent()

        val snapshot = provider(body).fetchUsage(credential("api"), secret).getOrThrow()

        val balance = snapshot.metrics.first { it.id == "balance" }
        assertEquals(UsageMetricHealthState.Critical, balance.healthState)
        assertEquals("USD", balance.currencyCode)
        val availability = snapshot.metrics.first { it.id == "availability" }
        assertEquals(UsageMetricHealthState.Unavailable, availability.healthState)
        assertEquals(0, availability.value!!.compareTo(BigDecimal.ZERO))
        assertEquals("欠费或可用余额为负", snapshot.statusText)
        assertEquals(0, snapshot.status)
    }

    @Test
    fun balanceWarningThresholdMarksWarning() = runTest {
        val body = """{"available_amount":"12","currency":"CNY"}"""

        val snapshot = provider(body)
            .fetchUsage(
                credential("api", mapOf(CredentialMetadataKey.BalanceWarningThreshold to "20")),
                secret,
            )
            .getOrThrow()

        assertEquals(UsageMetricHealthState.Warning, snapshot.metrics.first { it.id == "balance" }.healthState)
    }

    // ---- 错误映射 -------------------------------------------------------------

    @Test
    fun balance401And403TokenTypeMismatchMapToActionableErrors() = runTest {
        val unauthorized = provider(statusCode = 401)
            .fetchUsage(credential("api"), secret).exceptionOrNull()
        assertTrue(unauthorized is UsageProviderException.Unauthorized)

        val mismatch = provider(
            """{"error":{"type":"invalid_request_error","code":"token_type_mismatch","message":"wrong token type"}}""",
            statusCode = 403,
        ).fetchUsage(credential("api"), secret).exceptionOrNull()
        assertTrue(mismatch is UsageProviderException.ProviderMessage)
        assertTrue(mismatch.message!!.contains("Admin Key"))
        assertTrue(mismatch.message!!.contains("订阅 Key"))

        val otherForbidden = provider(
            """{"error":{"code":"forbidden"}}""",
            statusCode = 403,
        ).fetchUsage(credential("api"), secret).exceptionOrNull()
        assertTrue(otherForbidden is UsageProviderException.Unauthorized)
    }

    @Test
    fun balance429And5xxAndMalformedMapToProviderErrors() = runTest {
        assertTrue(
            provider(statusCode = 429).fetchUsage(credential("api"), secret).exceptionOrNull()
                is UsageProviderException.RateLimited,
        )
        assertTrue(
            provider(statusCode = 503).fetchUsage(credential("api"), secret).exceptionOrNull()
                is UsageProviderException.ProviderUnavailable,
        )
        assertTrue(
            provider("not-json").fetchUsage(credential("api"), secret).exceptionOrNull()
                is UsageProviderException.InvalidResponse,
        )
        assertTrue(
            provider("""{"currency":"CNY"}""").fetchUsage(credential("api"), secret).exceptionOrNull()
                is UsageProviderException.InvalidResponse,
        )
    }

    @Test
    fun invalidUsageKindIsRejectedWithReadableMessage() = runTest {
        val error = provider("{}").fetchUsage(credential("weekly"), secret).exceptionOrNull()

        assertTrue(error is UsageProviderException.ProviderMessage)
        assertTrue(error.message!!.contains("M Plan"))
    }

    @Test
    fun emptySecretWrongKindOrWrongProviderIsRejected() = runTest {
        val provider = provider("{}")

        assertTrue(
            provider.fetchUsage(
                credential("plan"),
                CredentialSecret.ApiKey("   "),
            ).exceptionOrNull() is UsageProviderException.InvalidCredential,
        )
        assertTrue(
            provider.fetchUsage(
                credential("plan").copy(credentialKind = CredentialKind.BearerApiKey),
                CredentialSecret.BearerToken("key"),
            ).exceptionOrNull() is UsageProviderException.InvalidCredential,
        )
        assertTrue(
            provider.fetchUsage(
                credential("plan").copy(providerId = ProviderId.StepFun),
                secret,
            ).exceptionOrNull() is UsageProviderException.InvalidCredential,
        )
    }

    @Test
    fun missingUsageKindDefaultsToPlan() = runTest {
        val body = """
            {"model_remains":[{"model_name":"general",
              "current_interval_used_percent":"8%","current_interval_status":1,
              "current_weekly_used_percent":"8%","current_weekly_status":1}],
             "base_resp":{"status_code":0}}
        """.trimIndent()

        val snapshot = provider(body).fetchUsage(credential(null), secret).getOrThrow()

        assertEquals("plan", snapshot.usageKind)
        assertEquals(listOf("five-hour", "weekly"), snapshot.metrics.map { it.id })
    }
}
