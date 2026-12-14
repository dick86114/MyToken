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
import ai.routin.mytoken.provider.stepfun.StepFunUsageProvider
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class StepFunUsageProviderTest {

    private val fixedClock: Clock = Clock.fixed(Instant.parse("2026-12-14T08:09:10Z"), ZoneOffset.UTC)
    private val secret = CredentialSecret.ApiKey("sk-stepfun-test")

    private fun credential(usageKind: String) = Credential(
        id = UUID.fromString("33333333-3333-4333-8333-333333333333"),
        providerId = ProviderId.StepFun,
        credentialKind = CredentialKind.ApiKey,
        name = "阶跃星辰",
        metadata = mapOf(CredentialMetadataKey.UsageKind to usageKind),
    )

    private fun transport(
        accounts: String? = null,
        models: String? = null,
        plan: String? = null,
    ): Pair<HttpTransport, MutableList<ProviderHttpRequest>> {
        val requests = mutableListOf<ProviderHttpRequest>()
        val transport = HttpTransport { request ->
            requests += request
            val body = when {
                request.url.endsWith("/v1/accounts") -> accounts
                request.url.endsWith("/v1/models") -> models
                request.url.endsWith("/step_plan/v1/usage") -> plan
                else -> null
            }
            if (body == null) {
                ProviderHttpResponse(404, "{}".toByteArray())
            } else {
                ProviderHttpResponse(200, body.toByteArray())
            }
        }
        return transport to requests
    }

    private fun provider(transport: HttpTransport) =
        StepFunUsageProvider(transport = transport, clock = fixedClock)

    @Test
    fun apiUsageMapsBalanceMetricsAndModels() = runTest {
        val (transport, requests) = transport(
            accounts = """{"object":"account","type":"prepaid","balance":128.40,"total_cash_balance":100.00,"total_voucher_balance":28.40}""",
            models = """{"object":"list","data":[{"id":"step-5"},{"id":"step-3.7-flash"},{"id":""}]}""",
        )

        val snapshot = provider(transport).fetchUsage(credential("api"), secret).getOrThrow()

        assertEquals("API 余额", snapshot.planName)
        assertEquals("预付费", snapshot.billingMode)
        assertEquals(listOf("step-5", "step-3.7-flash"), snapshot.allowedModels)
        assertEquals(
            listOf("balance", "toppedUpBalance", "grantedBalance", "availability"),
            snapshot.metrics.map { it.id },
        )
        val balance = snapshot.metrics[0]
        assertEquals("余额", balance.label)
        assertEquals(0, balance.value!!.compareTo(BigDecimal("128.40")))
        assertEquals(UsageMetricUnit.Currency, balance.unit)
        assertEquals(UsageMetricPresentation.Balance, balance.presentation)
        assertEquals(UsageMetricSemantic.Balance, balance.semantic)
        assertEquals("CNY", balance.currencyCode)
        assertEquals(UsageMetricHealthState.Normal, balance.healthState)
        assertEquals(0, snapshot.metrics[1].value!!.compareTo(BigDecimal("100.00")))
        assertEquals("充值余额", snapshot.metrics[1].label)
        assertEquals(0, snapshot.metrics[2].value!!.compareTo(BigDecimal("28.40")))
        assertEquals("赠金余额", snapshot.metrics[2].label)
        val availability = snapshot.metrics[3]
        assertEquals(0, availability.value!!.compareTo(BigDecimal.ONE))
        assertEquals(UsageMetricSemantic.Status, availability.semantic)
        assertTrue(requests.all { it.headers["Authorization"] == "Bearer sk-stepfun-test" })
        assertEquals(listOf("https://api.stepfun.com/v1/accounts", "https://api.stepfun.com/v1/models"), requests.map { it.url })
    }

    @Test
    fun postpaidZeroBalanceStaysNormal() = runTest {
        val (transport, _) = transport(
            accounts = """{"object":"account","type":"postpaid","balance":0,"total_cash_balance":0,"total_voucher_balance":0}""",
            models = """{"object":"list","data":[]}""",
        )

        val snapshot = provider(transport).fetchUsage(credential("api"), secret).getOrThrow()

        assertEquals("后付费", snapshot.billingMode)
        assertEquals(UsageMetricHealthState.Normal, snapshot.metrics.first { it.id == "balance" }.healthState)
        assertEquals(0, snapshot.metrics.first { it.id == "availability" }.value!!.compareTo(BigDecimal.ONE))
    }

    @Test
    fun planMapsMonthlyQuotaAndSubscriptionEnd() = runTest {
        val (transport, requests) = transport(
            plan = """{"plan":{"state":"known","family":"token","name":"Token-Plus-月付-官方原价","subscription":{"id":"42","expires_at_ms":1769875200000}},"quota":{"state":"known","allowed":true,"reason":null,"windows":[],"credit_buckets":[{"type":"subscription","total":"1600000000","remaining":"983000000","used_percent":38.5625,"resets_at_ms":null,"expires_at_ms":1769875200000}]}}""",
        )

        val snapshot = provider(transport).fetchUsage(credential("plan"), secret).getOrThrow()

        assertEquals("Token-Plus-月付-官方原价", snapshot.planName)
        assertEquals("月付", snapshot.billingMode)
        assertEquals(1, snapshot.status)
        assertEquals(Instant.ofEpochSecond(1769875200), snapshot.subscriptionEndAt)
        assertEquals(listOf("https://api.stepfun.com/step_plan/v1/usage"), requests.map { it.url })
        val total = snapshot.metrics.first { it.id == "plan-total" }
        assertEquals("本月额度", total.label)
        assertEquals(0, total.limit!!.compareTo(BigDecimal("1600000000")))
        assertEquals(0, total.remaining!!.compareTo(BigDecimal("983000000")))
        assertEquals(0, total.used!!.compareTo(BigDecimal("617000000")))
        assertEquals(Instant.ofEpochSecond(1769875200), total.windowEnd)
        assertEquals(UsageMetricPresentation.Progress, total.presentation)
        assertEquals(UsageMetricSemantic.UsedQuota, total.semantic)
        assertEquals(UsageMetricHealthState.Normal, total.healthState)
        assertEquals(0, snapshot.metrics.first { it.id == "plan-status" }.value!!.compareTo(BigDecimal.ONE))
    }

    @Test
    fun planBonusBucketIsSeparateAndSortedByExpiry() = runTest {
        val (transport, _) = transport(
            plan = """{"plan":{"state":"known","name":"Token-Pro-季付","subscription":{"id":"7","expires_at_ms":1775000000000}},"quota":{"allowed":true,"reason":null,"windows":[],"credit_buckets":[{"type":"bonus","total":"1600000000","remaining":"900000000","used_percent":43.75,"resets_at_ms":null,"expires_at_ms":1767000000000},{"type":"subscription","total":"8000000000","remaining":"2960000000","used_percent":63,"resets_at_ms":null,"expires_at_ms":1769875200000}]}}""",
        )

        val snapshot = provider(transport).fetchUsage(credential("plan"), secret).getOrThrow()
        val progress = snapshot.metrics.filter { it.semantic == UsageMetricSemantic.UsedQuota }

        assertEquals(listOf("bonus-bonus", "plan-total"), progress.map { it.id })
        assertEquals("加油包额度", progress[0].label)
        assertEquals("季付", snapshot.billingMode)
    }

    @Test
    fun missingUsedPercentUsesTotalMinusRemaining() = runTest {
        val (transport, _) = transport(
            plan = """{"plan":{"state":"known","name":"Token-Max-年付","subscription":{"id":"9","expires_at_ms":1769875200000}},"quota":{"allowed":true,"credit_buckets":[{"type":"subscription","total":"20000000000","remaining":"15000000000"}]}}""",
        )

        val snapshot = provider(transport).fetchUsage(credential("plan"), secret).getOrThrow()
        val total = snapshot.metrics.first { it.id == "plan-total" }

        assertEquals(0, total.used!!.compareTo(BigDecimal("5000000000")))
        assertEquals("年付", snapshot.billingMode)
    }

    @Test
    fun unsubscribedPlanReturnsReadableMessage() = runTest {
        val (transport, _) = transport(
            plan = """{"plan":{"state":"none"},"quota":{"state":"unknown","allowed":false,"reason":"no_plan","windows":[],"credit_buckets":[]}}""",
        )

        val error = provider(transport).fetchUsage(credential("plan"), secret).exceptionOrNull()

        assertTrue(error is UsageProviderException.ProviderMessage)
        assertTrue(error.message!!.contains("未订阅 Step Plan"))
        assertTrue(error.message!!.contains("按量"))
    }

    @Test
    fun notAllowedKeepsSnapshotAndReason() = runTest {
        val (transport, _) = transport(
            plan = """{"plan":{"state":"known","name":"Token-Plus-月付","subscription":{"id":"1","expires_at_ms":1769875200000}},"quota":{"allowed":false,"reason":"credit_exhausted","windows":[],"credit_buckets":[{"type":"subscription","total":"1600000000","remaining":"0","used_percent":100,"resets_at_ms":null,"expires_at_ms":1769875200000}]}}""",
        )

        val snapshot = provider(transport).fetchUsage(credential("plan"), secret).getOrThrow()

        assertEquals("credit_exhausted", snapshot.statusText)
        assertEquals(0, snapshot.status)
        assertEquals(0, snapshot.metrics.first { it.id == "plan-status" }.value!!.compareTo(BigDecimal.ZERO))
        assertEquals(UsageMetricHealthState.Critical, snapshot.metrics.first { it.id == "plan-total" }.healthState)
    }

    @Test
    fun httpStatusMapping() = runTest {
        for (status in listOf(401, 403)) {
            val transport = HttpTransport { ProviderHttpResponse(status, ByteArray(0)) }
            val error = provider(transport).fetchUsage(credential("api"), secret).exceptionOrNull()
            assertTrue(error is UsageProviderException.Unauthorized, "status $status -> ${error?.javaClass}")
        }

        val paymentRequired = HttpTransport { ProviderHttpResponse(402, ByteArray(0)) }
        val paymentError = provider(paymentRequired).fetchUsage(credential("api"), secret).exceptionOrNull()
        assertTrue(paymentError is UsageProviderException.ProviderMessage)
        assertTrue(paymentError.message!!.contains("余额不足"))

        val rateLimited = HttpTransport { ProviderHttpResponse(429, ByteArray(0)) }
        assertTrue(
            provider(rateLimited).fetchUsage(credential("api"), secret).exceptionOrNull()
                is UsageProviderException.RateLimited,
        )

        val unavailable = HttpTransport { ProviderHttpResponse(503, ByteArray(0)) }
        assertTrue(
            provider(unavailable).fetchUsage(credential("api"), secret).exceptionOrNull()
                is UsageProviderException.ProviderUnavailable,
        )
    }

    @Test
    fun invalidCredentialKindIsRejected() = runTest {
        val provider = provider(HttpTransport { error("不应发起请求") })
        val result = provider.fetchUsage(
            credential("api").copy(credentialKind = CredentialKind.BearerApiKey),
            CredentialSecret.BearerToken("sk-stepfun-test"),
        )

        assertTrue(result.exceptionOrNull() is UsageProviderException.InvalidCredential)
    }
}
