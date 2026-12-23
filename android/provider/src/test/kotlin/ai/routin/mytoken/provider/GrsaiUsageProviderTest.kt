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
import ai.routin.mytoken.provider.grsai.GrsaiUsageProvider
import ai.routin.mytoken.provider.http.HttpTransport
import ai.routin.mytoken.provider.http.ProviderHttpRequest
import ai.routin.mytoken.provider.http.ProviderHttpResponse
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class GrsaiUsageProviderTest {

    private val fixedClock: Clock = Clock.fixed(Instant.parse("2026-12-22T08:00:00Z"), ZoneOffset.UTC)
    private val transport = FakeHttpTransport()
    private val provider = GrsaiUsageProvider(transport = transport, clock = fixedClock)
    private val apiKey = "sk-grsai-fake-key"
    private val secret = CredentialSecret.ApiKey(apiKey)

    private fun credential(
        metadata: Map<CredentialMetadataKey, String> = emptyMap(),
    ) = Credential(
        id = UUID.fromString("22222222-2222-4222-8222-222222222222"),
        providerId = ProviderId.Grsai,
        credentialKind = CredentialKind.ApiKey,
        name = "Grsai 示例",
        metadata = metadata,
    )

    private fun ok(body: String) = ProviderHttpResponse(200, body.toByteArray())

    private fun credits(credits: String) =
        ok("""{"code":0,"data":{"credits":$credits},"msg":"success"}""")

    private fun keyCredits(
        type: String,
        credits: String = "0",
        expireTime: String = "0",
    ) = ok(
        """{"code":0,"data":{"createTime":1797860256,"credits":$credits,"expireTime":$expireTime,"type":$type},"msg":"success"}""",
    )

    private fun queueSuccess(
        accountCredits: String = "3800",
        keyType: String = "0",
        keyCredits: String = "0",
        expireTime: String = "0",
    ) {
        transport.responses += credits(accountCredits)
        transport.responses += keyCredits(keyType, keyCredits, expireTime)
    }

    @Test
    fun fetchUsage_sendsGetThenPostAndMapsType0AccountBalanceOnly() = runTest {
        queueSuccess()

        val snapshot = provider.fetchUsage(credential(), secret).getOrThrow()

        assertEquals(2, transport.requests.size)
        val creditsRequest = transport.requests[0]
        assertEquals("GET", creditsRequest.method)
        assertEquals(
            "https://api.grsai.com/client/common/getCredits?apikey=$apiKey",
            creditsRequest.url,
        )
        assertEquals("application/json", creditsRequest.headers["Accept"])
        assertNull(creditsRequest.body)
        assertEquals(15_000, creditsRequest.timeoutMillis)

        val keyRequest = transport.requests[1]
        assertEquals("POST", keyRequest.method)
        assertEquals("https://api.grsai.com/client/openapi/getAPIKeyCredits", keyRequest.url)
        assertEquals("application/json", keyRequest.headers["Accept"])
        assertEquals("application/json", keyRequest.headers["Content-Type"])
        assertEquals(
            """{"apiKey":"$apiKey"}""",
            keyRequest.body!!.decodeToString(),
        )
        assertEquals(15_000, keyRequest.timeoutMillis)

        assertEquals(credential().id, snapshot.credentialId)
        assertEquals(fixedClock.instant(), snapshot.fetchedAt)
        assertEquals("Grsai", snapshot.planName)
        assertTrue(snapshot.allowedModels.isEmpty())
        assertNull(snapshot.statusText)
        assertEquals(listOf("balance"), snapshot.metrics.map { it.id })

        val balance = snapshot.metrics.single()
        assertEquals("剩余积分", balance.label)
        assertEquals(0, balance.value!!.compareTo(BigDecimal("3800")))
        assertEquals(UsageMetricUnit.Currency, balance.unit)
        assertEquals(UsageMetricPresentation.Balance, balance.presentation)
        assertEquals(UsageMetricSemantic.Balance, balance.semantic)
        assertEquals("积分", balance.currencyCode)
        assertEquals(UsageMetricHealthState.Normal, balance.healthState)
    }

    @Test
    fun fetchUsage_type1KeyAddsKeyRemainingValueMetric() = runTest {
        queueSuccess(accountCredits = "50000", keyType = "1", keyCredits = "1200", expireTime = "1799999999")

        val snapshot = provider.fetchUsage(credential(), secret).getOrThrow()

        assertEquals(listOf("balance", "key-remaining"), snapshot.metrics.map { it.id })
        val balance = snapshot.metrics[0]
        assertEquals(0, balance.value!!.compareTo(BigDecimal("50000")))
        assertEquals(UsageMetricHealthState.Normal, balance.healthState)

        val keyRemaining = snapshot.metrics[1]
        assertEquals("本 Key 剩余积分", keyRemaining.label)
        assertEquals(0, keyRemaining.value!!.compareTo(BigDecimal("1200")))
        assertEquals(UsageMetricUnit.Currency, keyRemaining.unit)
        assertEquals(UsageMetricPresentation.Value, keyRemaining.presentation)
        assertEquals(UsageMetricSemantic.Value, keyRemaining.semantic)
        assertEquals("积分", keyRemaining.currencyCode)
        assertEquals(UsageMetricHealthState.Normal, keyRemaining.healthState)
    }

    @Test
    fun fetchUsage_zeroAccountBalanceMarksCritical() = runTest {
        queueSuccess(accountCredits = "0")

        val balance = provider.fetchUsage(credential(), secret).getOrThrow().metrics.single()

        assertEquals(UsageMetricHealthState.Critical, balance.healthState)
    }

    @Test
    fun fetchUsage_exhaustedLimitedKeyMarksKeyRemainingCritical() = runTest {
        queueSuccess(accountCredits = "50000", keyType = "1", keyCredits = "0")

        val metrics = provider.fetchUsage(credential(), secret).getOrThrow().metrics

        assertEquals(UsageMetricHealthState.Normal, metrics[0].healthState)
        assertEquals(UsageMetricHealthState.Critical, metrics[1].healthState)
    }

    @Test
    fun fetchUsage_appliesPerCredentialBalanceWarningThresholdToBothMetrics() = runTest {
        queueSuccess(accountCredits = "3800", keyType = "1", keyCredits = "1200")
        val withThreshold = credential(
            metadata = mapOf(CredentialMetadataKey.BalanceWarningThreshold to "5000"),
        )

        val metrics = provider.fetchUsage(withThreshold, secret).getOrThrow().metrics

        assertEquals(UsageMetricHealthState.Warning, metrics[0].healthState)
        assertEquals(UsageMetricHealthState.Warning, metrics[1].healthState)
    }

    @Test
    fun fetchUsage_balanceEqualToThresholdIsNotWarning() = runTest {
        queueSuccess(accountCredits = "5000", keyType = "1", keyCredits = "5000")
        val withThreshold = credential(
            metadata = mapOf(CredentialMetadataKey.BalanceWarningThreshold to "5000"),
        )

        val metrics = provider.fetchUsage(withThreshold, secret).getOrThrow().metrics

        assertEquals(UsageMetricHealthState.Normal, metrics[0].healthState)
        assertEquals(UsageMetricHealthState.Normal, metrics[1].healthState)
    }

    @Test
    fun fetchUsage_acceptsNumbersAndNumericStringsAndIgnoresUnknownFields() = runTest {
        transport.responses += ok(
            """{"code":"0","data":{"credits":"3800","extra":{"ignored":true}},"msg":"success","unknown":1}""",
        )
        transport.responses += ok(
            """{"code":"0","data":{"createTime":"1797860256","credits":"1200","expireTime":"1799999999","type":"1","other":"x"},"msg":"success"}""",
        )

        val metrics = provider.fetchUsage(credential(), secret).getOrThrow().metrics

        assertEquals(listOf("balance", "key-remaining"), metrics.map { it.id })
        assertEquals(0, metrics[0].value!!.compareTo(BigDecimal("3800")))
        assertEquals(0, metrics[1].value!!.compareTo(BigDecimal("1200")))
    }

    @Test
    fun fetchUsage_acceptsCommaGroupedStringCreditsLikeMacOS() = runTest {
        transport.responses += ok(
            """{"code":0,"data":{"credits":"1,234.56"},"msg":"success"}""",
        )
        transport.responses += ok(
            """{"code":0,"data":{"credits":"12,345","type":"1"},"msg":"success"}""",
        )

        val metrics = provider.fetchUsage(credential(), secret).getOrThrow().metrics

        assertEquals(listOf("balance", "key-remaining"), metrics.map { it.id })
        assertEquals(0, metrics[0].value!!.compareTo(BigDecimal("1234.56")))
        assertEquals(0, metrics[1].value!!.compareTo(BigDecimal("12345")))
    }

    @Test
    fun fetchUsage_doesNotEnforceKeyPrefixOrFormat() = runTest {
        queueSuccess()
        val nonPrefixed = CredentialSecret.ApiKey("custom-key-without-prefix")

        val snapshot = provider.fetchUsage(credential(), nonPrefixed).getOrThrow()

        assertEquals(listOf("balance"), snapshot.metrics.map { it.id })
        assertTrue(transport.requests.first().url.endsWith("apikey=custom-key-without-prefix"))
    }

    @Test
    fun fetchUsage_urlEncodesKeyInQueryAndKeepsRawKeyInJsonBody() = runTest {
        queueSuccess()
        val rawKey = "sk-a+b/c=d&e f"
        val encoded = "sk-a%2Bb%2Fc%3Dd%26e+f"

        provider.fetchUsage(credential(), CredentialSecret.ApiKey(rawKey)).getOrThrow()

        assertEquals(
            "https://api.grsai.com/client/common/getCredits?apikey=$encoded",
            transport.requests[0].url,
        )
        assertEquals(
            """{"apiKey":"$rawKey"}""",
            transport.requests[1].body!!.decodeToString(),
        )
    }

    @Test
    fun fetchUsage_invalidKeyBusinessErrorsMapToUnauthorized() = runTest {
        val messages = listOf("apikey not found", "apikey不存在", "APIKey NOT FOUND", "API Key not found")
        for (message in messages) {
            val t = FakeHttpTransport()
            t.responses += ok("""{"code":-1,"data":null,"msg":"$message"}""")
            val error = GrsaiUsageProvider(transport = t, clock = fixedClock)
                .fetchUsage(credential(), secret)
                .exceptionOrNull()

            assertTrue(error is UsageProviderException.Unauthorized, "msg=$message -> $error")
            assertTrue(error!!.message!!.contains("API Key 无效或已失效"))
            assertFalse(error.message!!.contains(apiKey))
            assertFalse(error.message!!.contains("sk-grsai"))
            assertEquals(1, t.requests.size)
        }
    }

    @Test
    fun fetchUsage_otherBusinessCodesMapToProviderMessage() = runTest {
        val t = FakeHttpTransport()
        t.responses += ok("""{"code":1001,"data":null,"msg":"余额查询失败，请稍后再试"}""")
        val error = GrsaiUsageProvider(transport = t, clock = fixedClock)
            .fetchUsage(credential(), secret)
            .exceptionOrNull()

        assertTrue(error is UsageProviderException.ProviderMessage)
        assertEquals("Grsai：余额查询失败，请稍后再试", error!!.message)
        assertEquals(1, t.requests.size)
    }

    @Test
    fun fetchUsage_providerMessageTruncatesAndRedactsKey() = runTest {
        val echo = "$apiKey " + "x".repeat(400)
        val t = FakeHttpTransport()
        t.responses += ok("""{"code":-2,"data":null,"msg":"$echo"}""")
        val error = GrsaiUsageProvider(transport = t, clock = fixedClock)
            .fetchUsage(credential(), secret)
            .exceptionOrNull()

        assertTrue(error is UsageProviderException.ProviderMessage)
        val message = error!!.message!!
        assertFalse(message.contains(apiKey))
        assertFalse(message.contains("sk-grsai"))
        assertTrue(message.length <= "Grsai：".length + 200)
        assertTrue(message.contains("***"))
    }

    @Test
    fun fetchUsage_negativeOneWithoutApiKeyMessageIsProviderMessage() = runTest {
        val t = FakeHttpTransport()
        t.responses += ok("""{"code":-1,"data":null,"msg":"系统繁忙"}""")
        val error = GrsaiUsageProvider(transport = t, clock = fixedClock)
            .fetchUsage(credential(), secret)
            .exceptionOrNull()

        assertTrue(error is UsageProviderException.ProviderMessage)
        assertEquals("Grsai：系统繁忙", error!!.message)
    }

    @Test
    fun fetchUsage_blankProviderMessageFallsBackToCode() = runTest {
        val t = FakeHttpTransport()
        t.responses += ok("""{"code":7,"data":null,"msg":""}""")
        val error = GrsaiUsageProvider(transport = t, clock = fixedClock)
            .fetchUsage(credential(), secret)
            .exceptionOrNull()

        assertTrue(error is UsageProviderException.ProviderMessage)
        assertEquals("Grsai：请求失败（code 7）", error!!.message)
    }

    @Test
    fun fetchUsage_missingOrNonNumericCreditsOrMissingDataFailsWithInvalidResponse() = runTest {
        val bodies = listOf(
            """{"code":0,"data":{},"msg":"success"}""",
            """{"code":0,"data":{"credits":"abc"},"msg":"success"}""",
            """{"code":0,"data":null,"msg":"success"}""",
            """{"code":0,"msg":"success"}""",
            """{"data":{"credits":3800}}""",
            """{"code":0,"data":{"credits":null},"msg":"success"}""",
        )
        for (body in bodies) {
            val t = FakeHttpTransport()
            t.responses += ok(body)
            val result = GrsaiUsageProvider(transport = t, clock = fixedClock)
                .fetchUsage(credential(), secret)
            assertTrue(
                result.exceptionOrNull() is UsageProviderException.InvalidResponse,
                "body=$body -> ${result.exceptionOrNull()}",
            )
        }
    }

    @Test
    fun fetchUsage_nonJsonOrNonObjectFailsWithInvalidResponse() = runTest {
        for (body in listOf("not json", "{ nope", "[]", "null")) {
            val t = FakeHttpTransport()
            t.responses += ok(body)
            val result = GrsaiUsageProvider(transport = t, clock = fixedClock)
                .fetchUsage(credential(), secret)
            assertTrue(
                result.exceptionOrNull() is UsageProviderException.InvalidResponse,
                "body=$body -> ${result.exceptionOrNull()}",
            )
        }
    }

    @Test
    fun fetchUsage_httpStatusMapping() = runTest {
        val cases = mapOf(
            401 to UsageProviderException.Unauthorized::class,
            403 to UsageProviderException.Unauthorized::class,
            429 to UsageProviderException.RateLimited::class,
            500 to UsageProviderException.ProviderUnavailable::class,
            503 to UsageProviderException.ProviderUnavailable::class,
            404 to UsageProviderException.InvalidResponse::class,
            400 to UsageProviderException.InvalidResponse::class,
        )
        for ((status, expected) in cases) {
            val t = FakeHttpTransport()
            t.responses += ProviderHttpResponse(status, "{}".toByteArray())
            val result = GrsaiUsageProvider(transport = t, clock = fixedClock)
                .fetchUsage(credential(), secret)
            assertTrue(
                expected.isInstance(result.exceptionOrNull()),
                "status=$status -> ${result.exceptionOrNull()}",
            )
            assertEquals(1, t.requests.size)
        }
    }

    @Test
    fun fetchUsage_httpErrorsNeverContainTheSecret() = runTest {
        for (status in listOf(401, 403, 429, 500, 404)) {
            val t = FakeHttpTransport()
            t.responses += ProviderHttpResponse(status, "{}".toByteArray())
            val error = GrsaiUsageProvider(transport = t, clock = fixedClock)
                .fetchUsage(credential(), secret)
                .exceptionOrNull()
            assertFalse(error!!.message.orEmpty().contains(apiKey))
        }
    }

    @Test
    fun fetchUsage_auxiliaryFailureDegradesToBalanceOnly() = runTest {
        val failures = listOf(
            ProviderHttpResponse(500, "{}".toByteArray()),
            ProviderHttpResponse(429, "{}".toByteArray()),
            ProviderHttpResponse(404, "{}".toByteArray()),
            ok("not json"),
            ok("""{"code":5001,"data":null,"msg":"辅助接口失败"}"""),
            ok("""{"code":0,"data":{"type":1},"msg":"success"}"""),
            ok("""{"code":0,"data":{"type":1,"credits":"abc"},"msg":"success"}"""),
        )
        for (auxResponse in failures) {
            val t = FakeHttpTransport()
            t.responses += credits("3800")
            t.responses += auxResponse
            val snapshot = GrsaiUsageProvider(transport = t, clock = fixedClock)
                .fetchUsage(credential(), secret)
                .getOrThrow()

            assertEquals(listOf("balance"), snapshot.metrics.map { it.id })
            assertEquals(0, snapshot.metrics.single().value!!.compareTo(BigDecimal("3800")))
            assertEquals(2, t.requests.size)
        }
    }

    @Test
    fun fetchUsage_auxiliaryInvalidKeyStillMapsToUnauthorized() = runTest {
        val auxResponses = listOf(
            ok("""{"code":-1,"data":null,"msg":"apikey不存在"}"""),
            ProviderHttpResponse(401, "{}".toByteArray()),
            ProviderHttpResponse(403, "{}".toByteArray()),
        )
        for (auxResponse in auxResponses) {
            val t = FakeHttpTransport()
            t.responses += credits("3800")
            t.responses += auxResponse
            val error = GrsaiUsageProvider(transport = t, clock = fixedClock)
                .fetchUsage(credential(), secret)
                .exceptionOrNull()

            assertTrue(error is UsageProviderException.Unauthorized, "aux=$auxResponse -> $error")
            assertFalse(error!!.message.orEmpty().contains(apiKey))
        }
    }

    @Test
    fun fetchUsage_auxiliaryTransportFailureDegradesToBalanceOnly() = runTest {
        val t = object : HttpTransport {
            var calls = 0
            override suspend fun execute(request: ProviderHttpRequest): ProviderHttpResponse {
                calls++
                if (calls == 2) throw RuntimeException("connection reset")
                return ok("""{"code":0,"data":{"credits":3800},"msg":"success"}""")
            }
        }

        val snapshot = GrsaiUsageProvider(transport = t, clock = fixedClock)
            .fetchUsage(credential(), secret)
            .getOrThrow()

        assertEquals(listOf("balance"), snapshot.metrics.map { it.id })
    }

    @Test
    fun fetchUsage_primaryTransportFailureMapsToTransport() = runTest {
        val t = object : HttpTransport {
            override suspend fun execute(request: ProviderHttpRequest): ProviderHttpResponse {
                throw RuntimeException("connection reset")
            }
        }

        val error = GrsaiUsageProvider(transport = t, clock = fixedClock)
            .fetchUsage(credential(), secret)
            .exceptionOrNull()

        assertTrue(error is UsageProviderException.Transport)
    }

    @Test
    fun fetchUsage_rejectsEmptySecretWrongProviderOrWrongKindWithoutNetworkCall() = runTest {
        val results = listOf(
            provider.fetchUsage(credential(), CredentialSecret.ApiKey("")),
            provider.fetchUsage(credential(), CredentialSecret.ApiKey("   ")),
            provider.fetchUsage(credential().copy(providerId = ProviderId.DeepSeek), secret),
            provider.fetchUsage(credential().copy(credentialKind = CredentialKind.BearerApiKey), secret),
            provider.fetchUsage(credential(), CredentialSecret.BearerToken("bearer-key")),
        )
        for (result in results) {
            assertTrue(
                result.exceptionOrNull() is UsageProviderException.InvalidCredential,
                "expected InvalidCredential but got ${result.exceptionOrNull()}",
            )
        }
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun fetchUsage_trimsWhitespaceAroundKey() = runTest {
        queueSuccess()

        provider.fetchUsage(credential(), CredentialSecret.ApiKey("  $apiKey  ")).getOrThrow()

        assertEquals(
            "https://api.grsai.com/client/common/getCredits?apikey=$apiKey",
            transport.requests[0].url,
        )
        assertEquals(
            """{"apiKey":"$apiKey"}""",
            transport.requests[1].body!!.decodeToString(),
        )
    }
}
