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
import ai.routin.mytoken.provider.opendesign.OpenDesignUsageProvider
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * OpenDesign 适配器测试，与 macOS OpenDesignUsageProviderTests 的 28 个用例同构：
 * 解析 / 窗口省略 / period 兜底 / 超额 / eligible=false / 汇率缺失 / 错误映射 /
 * 前缀校验 / workspaceId 三路径 / 请求头。
 */
class OpenDesignUsageProviderTest {

    private val fixedClock: Clock =
        Clock.fixed(Instant.parse("2026-12-16T08:09:10Z"), ZoneOffset.UTC)
    private val secret = CredentialSecret.ApiKey("vela_ctrl_test-key")
    private val expectedUnauthorizedMessage =
        "OpenDesign：Control Key 无效或已失效（在 OpenDesign 桌面客户端登出或重新登录会使旧 Key 失效）；请重新登录桌面客户端并从 ~/.amr/config.json 复制新的 vela_ctrl_ 开头 Control Key 更新凭证"

    private class PathRoutedTransport(
        private val baseURL: String = DEFAULT_BASE_URL,
        var current: () -> Pair<Int, String> = { 200 to """{"activeWorkspaceId":"ws-auto-1"}""" },
        var preflight: () -> Pair<Int, String>,
        var summary: () -> Pair<Int, String> =
            { 200 to """{"creditsPerUsd":10000,"membershipTier":"go","subscriptionStatus":"active"}""" },
    ) : HttpTransport {
        val requests = mutableListOf<ProviderHttpRequest>()
        val paths = mutableListOf<String>()

        override suspend fun execute(request: ProviderHttpRequest): ProviderHttpResponse {
            requests += request
            val path = request.url.removePrefix(baseURL)
            paths += path
            val (status, body) = when {
                path == OpenDesignUsageProvider.CURRENT_WORKSPACE_PATH -> current()
                path.endsWith("/billing/preflight") -> preflight()
                path == OpenDesignUsageProvider.BILLING_SUMMARY_PATH -> summary()
                else -> 404 to "{}"
            }
            return ProviderHttpResponse(status, body.toByteArray())
        }
    }

    private fun credential(
        metadata: Map<CredentialMetadataKey, String> = emptyMap(),
    ) = Credential(
        id = UUID.fromString("55555555-5555-4555-8555-555555555555"),
        providerId = ProviderId.OpenDesign,
        credentialKind = CredentialKind.ApiKey,
        name = "OpenDesign",
        metadata = metadata,
    )

    private fun provider(transport: PathRoutedTransport): OpenDesignUsageProvider =
        OpenDesignUsageProvider(transport = transport, clock = fixedClock)

    private val preflightBothWindows = """
        {
          "schemaVersion": 1,
          "workspaceId": "ws-auto-1",
          "workspaceMemberId": "wm-1",
          "balanceUsd": "0.6375",
          "funding": "wallet",
          "codingPlan": {
            "workspaceId": "ws-auto-1",
            "eligible": true,
            "tier": "go",
            "windows": [
              {
                "policyId": "p1",
                "durationSeconds": 18000,
                "resetMode": "anchored_recurring",
                "usedCredits": "5000",
                "limitCredits": "50000",
                "remainingCredits": "45000",
                "windowStart": "2026-12-16T00:00:00.000Z",
                "resetsAt": "2026-12-16T05:00:00.000Z"
              },
              {
                "policyId": "p2",
                "durationSeconds": 604800,
                "resetMode": "anchored_recurring",
                "usedCredits": "120000",
                "limitCredits": "2200000",
                "remainingCredits": "2080000",
                "windowStart": "2026-12-15T00:00:00.000Z",
                "resetsAt": "2026-12-22T00:00:00.000Z"
              }
            ]
          }
        }
    """.trimIndent()

    // ---- 解析 -----------------------------------------------------------------

    @Test
    fun dualWindowsParseUsdConversionStringDecimalsAndHeaders() = runTest {
        val transport = PathRoutedTransport(preflight = { 200 to preflightBothWindows })
        val snapshot = provider(transport).fetchUsage(credential(), secret).getOrThrow()

        assertEquals("OpenDesign Go", snapshot.planName)
        assertEquals(1, snapshot.status)
        assertEquals(null, snapshot.statusText)
        assertEquals(listOf("five-hour", "weekly", "balance"), snapshot.metrics.map { it.id })

        val fiveHour = snapshot.metrics[0]
        assertEquals("5 小时用量", fiveHour.label)
        assertEquals(0, fiveHour.used!!.compareTo(BigDecimal("0.5")))
        assertEquals(0, fiveHour.limit!!.compareTo(BigDecimal("5")))
        assertEquals(0, fiveHour.remaining!!.compareTo(BigDecimal("4.5")))
        assertEquals(UsageMetricUnit.Currency, fiveHour.unit)
        assertEquals("USD", fiveHour.currencyCode)
        assertEquals(UsageMetricPresentation.Progress, fiveHour.presentation)
        assertEquals(UsageMetricSemantic.UsedQuota, fiveHour.semantic)
        assertEquals(Instant.parse("2026-12-16T00:00:00.000Z"), fiveHour.windowStart)
        assertEquals(Instant.parse("2026-12-16T05:00:00.000Z"), fiveHour.windowEnd)
        assertEquals(UsageMetricHealthState.Normal, fiveHour.healthState)

        val weekly = snapshot.metrics[1]
        assertEquals("每周用量", weekly.label)
        assertEquals(0, weekly.used!!.compareTo(BigDecimal("12")))
        assertEquals(0, weekly.limit!!.compareTo(BigDecimal("220")))
        assertEquals(0, weekly.remaining!!.compareTo(BigDecimal("208")))
        assertEquals(Instant.parse("2026-12-22T00:00:00.000Z"), weekly.windowEnd)

        val balance = snapshot.metrics[2]
        assertEquals("可用余额", balance.label)
        assertEquals(0, balance.value!!.compareTo(BigDecimal("0.6375")))
        assertEquals("USD", balance.currencyCode)
        assertEquals(UsageMetricPresentation.Balance, balance.presentation)
        assertEquals(UsageMetricSemantic.Balance, balance.semantic)
        assertEquals(UsageMetricHealthState.Normal, balance.healthState)

        // 请求路径顺序：current → preflight → summary
        assertEquals(
            listOf(
                "/api/v1/workspaces/current",
                "/api/v1/workspaces/ws-auto-1/billing/preflight",
                "/api/v1/billing/summary",
            ),
            transport.paths,
        )
        // 请求头：Bearer 认证 + 浏览器式 Accept/User-Agent
        val request = transport.requests.first()
        assertEquals("Bearer vela_ctrl_test-key", request.headers["Authorization"])
        assertTrue(request.headers["User-Agent"]!!.contains("Mozilla/5.0"))
        assertTrue(request.headers["Accept"]!!.contains("application/json"))
    }

    @Test
    fun weeklyOnlyTierOmitsFiveHourWindow() = runTest {
        val preflight = """
            {"balanceUsd":"12","codingPlan":{"eligible":true,"tier":"plus","windows":[
              {"durationSeconds":604800,"usedCredits":"100","limitCredits":"2900000",
               "remainingCredits":"2899900","resetsAt":"2026-12-22T00:00:00Z"}
            ]}}
        """.trimIndent()
        val transport = PathRoutedTransport(
            preflight = { 200 to preflight },
            summary = { 200 to """{"creditsPerUsd":"10000","membershipTier":"plus"}""" },
        )
        val snapshot = provider(transport).fetchUsage(credential(), secret).getOrThrow()

        assertEquals("OpenDesign Go Plus", snapshot.planName)
        assertEquals(listOf("weekly", "balance"), snapshot.metrics.map { it.id })
        val weekly = snapshot.metrics[0]
        assertEquals(0, weekly.used!!.compareTo(BigDecimal("0.01")))
        assertEquals(0, weekly.limit!!.compareTo(BigDecimal("290")))
        assertEquals(0, weekly.remaining!!.compareTo(BigDecimal("289.99")))
    }

    @Test
    fun nonStandardDurationFallsBackToPeriodMetric() = runTest {
        val preflight = """
            {"balanceUsd":"1.5","codingPlan":{"eligible":true,"tier":"max","windows":[
              {"durationSeconds":2592000,"usedCredits":"500","limitCredits":"1000",
               "remainingCredits":"500","resetsAt":"2027-01-15T00:00:00.000Z"}
            ]}}
        """.trimIndent()
        val transport = PathRoutedTransport(
            preflight = { 200 to preflight },
            summary = { 200 to """{"creditsPerUsd":10000}""" },
        )
        val snapshot = provider(transport).fetchUsage(
            credential(mapOf(CredentialMetadataKey.WorkspaceID to "ws-manual")),
            secret,
        ).getOrThrow()

        assertEquals("OpenDesign Go Max", snapshot.planName)
        val period = snapshot.metrics.first { it.id == "period-2592000" }
        assertEquals("30 天用量", period.label)
        assertEquals(0, period.used!!.compareTo(BigDecimal("0.05")))
        assertEquals(0, period.limit!!.compareTo(BigDecimal("0.1")))
        assertEquals(0, period.remaining!!.compareTo(BigDecimal("0.05")))
        assertEquals(UsageMetricPresentation.Progress, period.presentation)
        assertEquals(Instant.parse("2027-01-15T00:00:00.000Z"), period.windowEnd)
        // 手填 workspaceId 覆盖自动解析：不请求 current
        assertEquals(
            listOf(
                "/api/v1/workspaces/ws-manual/billing/preflight",
                "/api/v1/billing/summary",
            ),
            transport.paths,
        )
    }

    @Test
    fun overQuotaShowsPercentAboveHundredAndCriticalHealth() = runTest {
        val preflight = """
            {"balanceUsd":"0","codingPlan":{"eligible":true,"tier":"go","windows":[
              {"durationSeconds":18000,"usedCredits":"60000","limitCredits":"50000",
               "remainingCredits":"0","resetsAt":"2026-12-16T05:00:00.000Z"}
            ]}}
        """.trimIndent()
        val transport = PathRoutedTransport(preflight = { 200 to preflight })
        val snapshot = provider(transport).fetchUsage(credential(), secret).getOrThrow()

        val fiveHour = snapshot.metrics.first { it.id == "five-hour" }
        assertEquals(0, fiveHour.used!!.compareTo(BigDecimal("6")))
        assertEquals(0, fiveHour.limit!!.compareTo(BigDecimal("5")))
        val percent = fiveHour.used!!.multiply(BigDecimal(100)).divide(fiveHour.limit!!, 6, java.math.RoundingMode.HALF_UP)
        assertEquals(0, percent.compareTo(BigDecimal("120.000000")))
        assertEquals(UsageMetricHealthState.Critical, fiveHour.healthState)
        // 存在有效窗口时零余额不再加入 balance 指标；Critical 由超额窗口决定。
        assertEquals(listOf("five-hour"), snapshot.metrics.map { it.id })
    }

    @Test
    fun zeroBalanceWithActiveWindowsOmitsBalanceMetricAndKeepsWindowHealth() = runTest {
        val preflight = """
            {"balanceUsd":"0","codingPlan":{"eligible":true,"tier":"go","windows":[
              {"durationSeconds":18000,"usedCredits":"5400","limitCredits":"10000",
               "remainingCredits":"4600","resetsAt":"2026-12-16T05:00:00.000Z"},
              {"durationSeconds":604800,"usedCredits":"2610","limitCredits":"3000",
               "remainingCredits":"390","resetsAt":"2026-12-22T00:00:00.000Z"}
            ]}}
        """.trimIndent()
        val transport = PathRoutedTransport(preflight = { 200 to preflight })
        val snapshot = provider(transport).fetchUsage(credential(), secret).getOrThrow()

        // 窗口正常 + 零余额：仅保留窗口指标，不再出现 Critical 的 balance 指标。
        assertEquals(listOf("five-hour", "weekly"), snapshot.metrics.map { it.id })
        val fiveHour = snapshot.metrics[0]
        val weekly = snapshot.metrics[1]
        assertEquals(UsageMetricHealthState.Normal, fiveHour.healthState)
        assertEquals(UsageMetricHealthState.Warning, weekly.healthState)
        assertEquals(1, snapshot.status)
        assertEquals(null, snapshot.statusText)
    }

    @Test
    fun zeroBalanceWithoutValidWindowsKeepsCriticalBalanceMetric() = runTest {
        // eligible=true 但窗口缺失/无法解析：没有任何有效窗口指标，维持原规则（balance Critical）。
        val preflight = """
            {"balanceUsd":"0","codingPlan":{"eligible":true,"tier":"go","windows":[
              {"durationSeconds":18000,"limitCredits":"0","usedCredits":"0"}
            ]}}
        """.trimIndent()
        val transport = PathRoutedTransport(preflight = { 200 to preflight })
        val snapshot = provider(transport).fetchUsage(credential(), secret).getOrThrow()

        assertEquals(listOf("balance"), snapshot.metrics.map { it.id })
        assertEquals(UsageMetricHealthState.Critical, snapshot.metrics[0].healthState)
    }

    @Test
    fun ineligiblePlanWithZeroBalanceKeepsCriticalBalanceMetric() = runTest {
        val preflight = """
            {"balanceUsd":"0","codingPlan":{"eligible":false,"tier":"go","windows":[
              {"durationSeconds":18000,"usedCredits":"0","limitCredits":"50000","remainingCredits":"50000"}
            ]}}
        """.trimIndent()
        val transport = PathRoutedTransport(preflight = { 200 to preflight })
        val snapshot = provider(transport).fetchUsage(credential(), secret).getOrThrow()

        assertEquals(0, snapshot.status)
        assertEquals(listOf("balance"), snapshot.metrics.map { it.id })
        assertEquals(UsageMetricHealthState.Critical, snapshot.metrics[0].healthState)
    }

    @Test
    fun ineligiblePlanReportsExplicitStatusInsteadOfZeroProgress() = runTest {
        val preflight = """
            {"balanceUsd":"3.25","codingPlan":{"eligible":false,"tier":"go","windows":[
              {"durationSeconds":18000,"usedCredits":"0","limitCredits":"50000","remainingCredits":"50000"}
            ]}}
        """.trimIndent()
        val transport = PathRoutedTransport(preflight = { 200 to preflight })
        val snapshot = provider(transport).fetchUsage(credential(), secret).getOrThrow()

        assertEquals(0, snapshot.status)
        assertEquals("Coding Plan 未开通或不可用", snapshot.statusText)
        assertEquals(listOf("balance"), snapshot.metrics.map { it.id })
        assertEquals("OpenDesign Go", snapshot.planName)
    }

    @Test
    fun balanceBelowWarningThresholdMarksWarning() = runTest {
        val transport = PathRoutedTransport(preflight = { 200 to preflightBothWindows })
        val snapshot = provider(transport).fetchUsage(
            credential(mapOf(CredentialMetadataKey.BalanceWarningThreshold to "5")),
            secret,
        ).getOrThrow()

        val balance = snapshot.metrics.first { it.id == "balance" }
        assertEquals(UsageMetricHealthState.Warning, balance.healthState)
    }

    @Test
    fun missingOrNonPositiveCreditsPerUsdFailsWithoutGuessingRate() = runTest {
        for (summaryBody in listOf("{}", """{"creditsPerUsd":0}""", """{"creditsPerUsd":"-5"}""")) {
            val transport = PathRoutedTransport(
                preflight = { 200 to preflightBothWindows },
                summary = { 200 to summaryBody },
            )
            val error = provider(transport).fetchUsage(credential(), secret).exceptionOrNull()
            assertIs<UsageProviderException.InvalidResponse>(
                error,
                "expected invalid response for $summaryBody, got $error",
            )
        }
    }

    @Test
    fun tierFallsBackToSummaryMembershipTier() = runTest {
        val preflight = """
            {"balanceUsd":"3.25","codingPlan":{"eligible":false,"windows":[]}}
        """.trimIndent()
        val transport = PathRoutedTransport(
            preflight = { 200 to preflight },
            summary = { 200 to """{"creditsPerUsd":10000,"membershipTier":"pro"}""" },
        )
        val snapshot = provider(transport).fetchUsage(credential(), secret).getOrThrow()
        assertEquals("OpenDesign Go Pro", snapshot.planName)
    }

    // ---- 错误映射 -------------------------------------------------------------

    @Test
    fun httpStatusErrorsMapToTypedFailures() = runTest {
        // 401/403 → unauthorized，携带 Control Key 失效指引文案
        for (status in listOf(401, 403)) {
            val transport = PathRoutedTransport(preflight = { status to "" })
            val error = provider(transport).fetchUsage(credential(), secret).exceptionOrNull()
            assertIs<UsageProviderException.Unauthorized>(error)
            assertEquals(expectedUnauthorizedMessage, error.message)
        }
        // 402 → providerMessage（额度/资金不足或模型不适用，非凭证问题）
        run {
            val transport = PathRoutedTransport(preflight = { 402 to """{"error":"payment required"}""" })
            val error = provider(transport).fetchUsage(credential(), secret).exceptionOrNull()
            assertIs<UsageProviderException.ProviderMessage>(error)
            assertTrue(error.message!!.contains("402"))
            assertTrue(error.message!!.contains("额度") || error.message!!.contains("资金"))
        }
        // 404 → providerMessage 引导检查 workspace id
        run {
            val transport = PathRoutedTransport(preflight = { 404 to "{}" })
            val error = provider(transport).fetchUsage(credential(), secret).exceptionOrNull()
            assertIs<UsageProviderException.ProviderMessage>(error)
            assertTrue(error.message!!.contains("Workspace ID"))
        }
        // 429 → rateLimited，503 → providerUnavailable
        for ((status, expected) in listOf(
            429 to UsageProviderException.RateLimited::class,
            503 to UsageProviderException.ProviderUnavailable::class,
        )) {
            val transport = PathRoutedTransport(preflight = { status to "" })
            val error = provider(transport).fetchUsage(credential(), secret).exceptionOrNull()
            assertTrue(
                expected.isInstance(error),
                "expected $expected for HTTP $status, got $error",
            )
        }
        // 畸形响应 → invalidResponse
        run {
            val transport = PathRoutedTransport(preflight = { 200 to "not-json" })
            val error = provider(transport).fetchUsage(credential(), secret).exceptionOrNull()
            assertIs<UsageProviderException.InvalidResponse>(error)
        }
    }

    // ---- 凭证校验 -------------------------------------------------------------

    @Test
    fun controlKeyPrefixAndCredentialKindValidation() = runTest {
        val cases = listOf(
            Triple(credential(), CredentialSecret.ApiKey(" "), ProviderId.OpenDesign),
            Triple(credential(), CredentialSecret.ApiKey("sk-not-a-control-key"), ProviderId.OpenDesign),
            Triple(
                credential().copy(credentialKind = CredentialKind.BearerApiKey),
                CredentialSecret.ApiKey("vela_ctrl_x"),
                ProviderId.OpenDesign,
            ),
            Triple(
                credential().copy(providerId = ProviderId.MiniMax),
                CredentialSecret.ApiKey("vela_ctrl_x"),
                ProviderId.MiniMax,
            ),
        )
        for ((cred, key, _) in cases) {
            val transport = PathRoutedTransport(preflight = { 200 to preflightBothWindows })
            val error = provider(transport).fetchUsage(cred, key).exceptionOrNull()
            assertIs<UsageProviderException.InvalidCredential>(error)
            // 校验失败不应发出任何网络请求
            assertTrue(transport.paths.isEmpty())
        }
    }

    @Test
    fun controlKeyPrefixIsCaseInsensitive() = runTest {
        val transport = PathRoutedTransport(preflight = { 200 to preflightBothWindows })
        val snapshot = provider(transport)
            .fetchUsage(credential(), CredentialSecret.ApiKey("VELA_CTRL_upper-key"))
            .getOrThrow()
        assertEquals("OpenDesign Go", snapshot.planName)
    }

    // ---- workspaceId 三路径 ---------------------------------------------------

    @Test
    fun autoResolvesCurrentWorkspaceWhenManualIdMissing() = runTest {
        val transport = PathRoutedTransport(preflight = { 200 to preflightBothWindows })
        provider(transport).fetchUsage(credential(), secret).getOrThrow()
        assertEquals(
            listOf(
                "/api/v1/workspaces/current",
                "/api/v1/workspaces/ws-auto-1/billing/preflight",
                "/api/v1/billing/summary",
            ),
            transport.paths,
        )
    }

    @Test
    fun manualWorkspaceIdSkipsCurrentLookup() = runTest {
        val transport = PathRoutedTransport(
            current = { 500 to "{}" },
            preflight = { 200 to preflightBothWindows },
        )
        provider(transport).fetchUsage(
            credential(mapOf(CredentialMetadataKey.WorkspaceID to "  ws-manual  ")),
            secret,
        ).getOrThrow()
        assertEquals(
            listOf(
                "/api/v1/workspaces/ws-manual/billing/preflight",
                "/api/v1/billing/summary",
            ),
            transport.paths,
        )
    }

    @Test
    fun resolutionFailureGuidesManualEntryOrKeepsTypedSemantics() = runTest {
        // 200 但缺字段 → providerMessage 引导手填
        run {
            val transport = PathRoutedTransport(
                current = { 200 to "{}" },
                preflight = { 200 to preflightBothWindows },
            )
            val error = provider(transport).fetchUsage(credential(), secret).exceptionOrNull()
            assertIs<UsageProviderException.ProviderMessage>(error)
            assertTrue(error.message!!.contains("Workspace ID"))
        }
        // 401/403 保持未授权语义并携带 Control Key 失效指引文案
        for (status in listOf(401, 403)) {
            val transport = PathRoutedTransport(
                current = { status to "{}" },
                preflight = { 200 to preflightBothWindows },
            )
            val error = provider(transport).fetchUsage(credential(), secret).exceptionOrNull()
            assertIs<UsageProviderException.Unauthorized>(error)
            assertEquals(expectedUnauthorizedMessage, error.message)
        }
        // 5xx → providerUnavailable
        run {
            val transport = PathRoutedTransport(
                current = { 503 to "{}" },
                preflight = { 200 to preflightBothWindows },
            )
            val error = provider(transport).fetchUsage(credential(), secret).exceptionOrNull()
            assertIs<UsageProviderException.ProviderUnavailable>(error)
        }
    }

    // ---- 文案映射 -------------------------------------------------------------

    @Test
    fun planNameAndPeriodLabelFollowTheSharedContract() {
        assertEquals("OpenDesign", OpenDesignUsageProvider.planName(null))
        assertEquals("OpenDesign", OpenDesignUsageProvider.planName("  "))
        assertEquals("OpenDesign Go", OpenDesignUsageProvider.planName("go"))
        assertEquals("OpenDesign Go Plus", OpenDesignUsageProvider.planName("go_plus"))
        assertEquals("OpenDesign Go Plus", OpenDesignUsageProvider.planName("PLUS"))
        assertEquals("OpenDesign Go Pro", OpenDesignUsageProvider.planName("pro"))
        assertEquals("OpenDesign Go Max", OpenDesignUsageProvider.planName("go-max"))
        assertEquals("OpenDesign enterprise", OpenDesignUsageProvider.planName("enterprise"))

        assertEquals("5 小时用量", OpenDesignUsageProvider.periodLabel(18000))
        assertEquals("7 天用量", OpenDesignUsageProvider.periodLabel(604800))
        assertEquals("1 天用量", OpenDesignUsageProvider.periodLabel(86400))
        assertEquals("2 小时用量", OpenDesignUsageProvider.periodLabel(7200))
        assertEquals("90 秒用量", OpenDesignUsageProvider.periodLabel(90))
    }

    @Test
    fun sharedCapabilityMatrixDeclaresSingleApiKeyWithoutVariants() {
        // 与 shared/provider-contracts/provider-capabilities.json 的 opendesign 条目对齐：
        // 单 apiKey 凭证、无 usageKind 变体、双窗口 + 余额。
        val contract = java.io.File(
            requireNotNull(System.getProperty("shared.contracts.dir")) {
                "shared.contracts.dir system property is required"
            },
            "provider-capabilities.json",
        ).readText()
        val entry = contract.lineSequence().firstOrNull { it.contains("\"providerId\": \"opendesign\"") }
        assertTrue(entry != null, "opendesign entry missing from shared contract")
        val body = entry!!
        assertTrue(body.contains(""""credentialKinds": ["apiKey"]"""))
        assertFalse(body.contains("variants"))
        assertTrue(body.contains(""""fiveHour": true"""))
        assertTrue(body.contains(""""weekly": true"""))
        assertTrue(body.contains(""""balance": true"""))
    }

    private companion object {
        const val DEFAULT_BASE_URL = "https://amr-api.open-design.ai"
    }
}
