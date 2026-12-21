package ai.routin.mytoken.provider.opendesign

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.model.UsageMetricUnit
import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.domain.usage.UsageProvider
import ai.routin.mytoken.domain.usage.UsageProviderException
import ai.routin.mytoken.provider.health.UsageMetricHealthEvaluator
import ai.routin.mytoken.provider.http.HttpTransport
import ai.routin.mytoken.provider.http.ProviderHttpRequest
import ai.routin.mytoken.provider.json.ProviderJson
import ai.routin.mytoken.provider.json.arrayOrNull
import ai.routin.mytoken.provider.json.asObjectOrNull
import ai.routin.mytoken.provider.json.boolOrNull
import ai.routin.mytoken.provider.json.decimalOrNull
import ai.routin.mytoken.provider.json.objOrNull
import ai.routin.mytoken.provider.json.stringOrNull
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.net.URLEncoder
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * OpenDesign（Coding Plan）适配器，与 macOS / Go 语义一致：
 *
 * 单凭证：Control Key（`vela_ctrl_` 前缀，Bearer 认证），一次拉取聚合：
 * 1. `GET /api/v1/workspaces/current`（仅当 metadata 未手填 `workspaceId` 时）解析当前工作区；
 * 2. `GET /api/v1/workspaces/{id}/billing/preflight` → Coding Plan 双窗口 + 钱包余额；
 * 3. `GET /api/v1/billing/summary` → `creditsPerUsd`（缺失或 <= 0 直接报错，不猜汇率）。
 */
class OpenDesignUsageProvider(
    private val transport: HttpTransport,
    private val clock: Clock = Clock.systemUTC(),
    private val baseURL: String = "https://amr-api.open-design.ai",
) : UsageProvider {

    override val providerId: ProviderId = ProviderId.OpenDesign

    override suspend fun fetchUsage(
        credential: Credential,
        secret: CredentialSecret,
    ): Result<UsageSnapshot> {
        if (credential.providerId != ProviderId.OpenDesign ||
            credential.credentialKind != CredentialKind.ApiKey
        ) {
            return Result.failure(UsageProviderException.InvalidCredential())
        }
        val controlKey = (secret as? CredentialSecret.ApiKey)?.key?.trim().orEmpty()
        if (controlKey.isEmpty() || !controlKey.startsWith(CONTROL_KEY_PREFIX, ignoreCase = true)) {
            return Result.failure(UsageProviderException.InvalidCredential())
        }

        return runCatching {
            val workspaceID = resolveWorkspaceID(credential, controlKey)
            val preflight = fetchPreflight(workspaceID, controlKey)
            val summary = fetchSummary(controlKey)
            val creditsPerUsd = summary.decimalOrNull("creditsPerUsd")
            if (creditsPerUsd == null || creditsPerUsd.signum() <= 0) {
                // 换算比例缺失时直接报错，不猜测汇率。
                throw UsageProviderException.InvalidResponse()
            }
            buildSnapshot(credential, preflight, summary, creditsPerUsd)
        }.recoverCatching { error ->
            if (error is UsageProviderException || error is CancellationException) throw error
            throw UsageProviderException.InvalidResponse()
        }
    }

    // MARK: - Workspace 解析

    private suspend fun resolveWorkspaceID(
        credential: Credential,
        controlKey: String,
    ): String {
        val manual = credential.metadata[CredentialMetadataKey.WorkspaceID]?.trim().orEmpty()
        if (manual.isNotEmpty()) return manual

        val (status, body) = request(CURRENT_WORKSPACE_PATH, controlKey)
        if (status !in 200..299) {
            throw when (status) {
                401, 403 -> UsageProviderException.Unauthorized(UNAUTHORIZED_MESSAGE)
                429 -> UsageProviderException.RateLimited()
                in 500..599 -> UsageProviderException.ProviderUnavailable()
                else -> UsageProviderException.ProviderMessage(MANUAL_WORKSPACE_HINT)
            }
        }
        val payload = runCatching { ProviderJson.parse(body).asObjectOrNull() }.getOrNull()
            ?: throw UsageProviderException.ProviderMessage(MANUAL_WORKSPACE_HINT)
        val resolved = listOf("activeWorkspaceId", "workspaceId", "id")
            .firstNotNullOfOrNull { key ->
                payload.stringOrNull(key)?.trim()?.takeIf { it.isNotEmpty() }
            }
        return resolved ?: throw UsageProviderException.ProviderMessage(MANUAL_WORKSPACE_HINT)
    }

    // MARK: - Preflight / Billing Summary

    private suspend fun fetchPreflight(
        workspaceID: String,
        controlKey: String,
    ): JsonObject {
        val path = "/api/v1/workspaces/${encodePathSegment(workspaceID)}/billing/preflight"
        val (status, body) = request(path, controlKey)
        if (status !in 200..299) throw httpError(status)
        return runCatching { ProviderJson.parse(body).asObjectOrNull() }.getOrNull()
            ?: throw UsageProviderException.InvalidResponse()
    }

    private suspend fun fetchSummary(controlKey: String): JsonObject {
        val (status, body) = request(BILLING_SUMMARY_PATH, controlKey)
        if (status !in 200..299) throw httpError(status)
        return runCatching { ProviderJson.parse(body).asObjectOrNull() }.getOrNull()
            ?: throw UsageProviderException.InvalidResponse()
    }

    // MARK: - 指标映射

    private fun buildSnapshot(
        credential: Credential,
        preflight: JsonObject,
        summary: JsonObject,
        creditsPerUsd: BigDecimal,
    ): UsageSnapshot {
        val codingPlan = preflight.objOrNull("codingPlan")
        val eligible = codingPlan?.boolOrNull("eligible") ?: false
        val tier = codingPlan?.stringOrNull("tier")?.trim().orEmpty()
            .ifEmpty { summary.stringOrNull("membershipTier")?.trim().orEmpty() }

        val windowMetrics = buildList {
            if (eligible) {
                val seenIds = mutableSetOf<String>()
                codingPlan?.arrayOrNull("windows")?.forEach { element ->
                    val window = element.asObjectOrNull() ?: return@forEach
                    val metric = windowMetric(window, creditsPerUsd) ?: return@forEach
                    if (seenIds.add(metric.id)) add(metric)
                }
            }
        }
        val balance = preflight.decimalOrNull("balanceUsd")
        val metrics = buildList {
            addAll(windowMetrics)
            // 存在有效窗口时额度由 Coding Plan 窗口承接，钱包余额为 0 属正常，不再加入余额指标；
            // 余额为正或没有任何有效窗口（未开通/窗口缺失）时保持原有余额指标与健康度规则。
            if (balance != null && (windowMetrics.isEmpty() || balance.signum() > 0)) {
                val warningThreshold = credential
                    .metadata[CredentialMetadataKey.BalanceWarningThreshold]
                    ?.trim()
                    ?.toBigDecimalOrNull()
                add(
                    UsageMetric(
                        id = "balance",
                        label = "可用余额",
                        value = balance,
                        unit = UsageMetricUnit.Currency,
                        presentation = UsageMetricPresentation.Balance,
                        semantic = UsageMetricSemantic.Balance,
                        currencyCode = "USD",
                        healthState = UsageMetricHealthEvaluator.balanceState(
                            balance = balance,
                            warningThreshold = warningThreshold,
                            isAvailable = true,
                        ),
                    ),
                )
            }
        }

        return UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = clock.instant(),
            planName = planName(tier),
            status = if (eligible) 1 else 0,
            statusText = if (eligible) null else INELIGIBLE_STATUS_TEXT,
            metrics = metrics,
        )
    }

    private fun windowMetric(
        window: JsonObject,
        creditsPerUsd: BigDecimal,
    ): UsageMetric? {
        val duration = window.decimalOrNull("durationSeconds")
            ?.takeIf { it.signum() > 0 }
            ?.toLong()
            ?: return null
        val limit = window.decimalOrNull("limitCredits")
            ?.takeIf { it.signum() > 0 }
            ?: return null

        val usedCredits = window.decimalOrNull("usedCredits")
        val remainingCredits = window.decimalOrNull("remainingCredits")
        val used: BigDecimal
        val remaining: BigDecimal
        if (usedCredits != null) {
            used = usedCredits
            remaining = remainingCredits ?: (limit - used).max(BigDecimal.ZERO)
        } else if (remainingCredits != null) {
            remaining = remainingCredits
            used = limit - remaining
        } else {
            return null
        }

        val usedUsd = used.divide(creditsPerUsd, MATH_CONTEXT)
        val limitUsd = limit.divide(creditsPerUsd, MATH_CONTEXT)
        val remainingUsd = remaining.divide(creditsPerUsd, MATH_CONTEXT)
        val usedPercent = used.multiply(HUNDRED)
            .divide(limit, PERCENT_SCALE, RoundingMode.HALF_UP)
            .toDouble()

        val id: String
        val label: String
        when (duration) {
            18000L -> {
                id = "five-hour"
                label = "5 小时用量"
            }
            604800L -> {
                id = "weekly"
                label = "每周用量"
            }
            else -> {
                id = "period-$duration"
                label = periodLabel(duration)
            }
        }

        return UsageMetric(
            id = id,
            label = label,
            used = usedUsd,
            limit = limitUsd,
            remaining = remainingUsd,
            unit = UsageMetricUnit.Currency,
            windowStart = timeField(window, "windowStart"),
            windowEnd = timeField(window, "resetsAt"),
            presentation = UsageMetricPresentation.Progress,
            semantic = UsageMetricSemantic.UsedQuota,
            currencyCode = "USD",
            healthState = UsageMetricHealthEvaluator.fromPercent(usedPercent),
        )
    }

    // MARK: - 时间解析

    private fun timeField(value: JsonObject, key: String): Instant? {
        val primitive = value[key] as? JsonPrimitive ?: return null
        val raw = primitive.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (primitive.isString) {
            parseIsoTime(raw)?.let { return it }
        }
        val numeric = raw.toDoubleOrNull() ?: return null
        // 毫秒时间戳（13 位）与秒时间戳（10 位）按量级区分。
        val seconds = if (numeric > 1_000_000_000_000.0) numeric / 1000.0 else numeric
        return Instant.ofEpochMilli((seconds * 1000.0).roundToLong())
    }

    private fun parseIsoTime(raw: String): Instant? =
        runCatching { Instant.parse(raw) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(raw).toInstant() }.getOrNull()

    // MARK: - 错误映射

    private fun httpError(statusCode: Int): UsageProviderException = when (statusCode) {
        401, 403 -> UsageProviderException.Unauthorized(UNAUTHORIZED_MESSAGE)
        // 上游拒绝：额度/资金不足或模型不适用，不是凭证失效。
        402 -> UsageProviderException.ProviderMessage(
            "OpenDesign：额度或资金不足，或当前模型不适用（HTTP 402），这不是凭证失效",
        )
        404 -> UsageProviderException.ProviderMessage(
            "OpenDesign：工作区不存在或无权访问，请检查凭证中的 Workspace ID",
        )
        429 -> UsageProviderException.RateLimited()
        in 500..599 -> UsageProviderException.ProviderUnavailable()
        else -> UsageProviderException.InvalidResponse()
    }

    // MARK: - Networking

    private suspend fun request(path: String, controlKey: String): Pair<Int, String> {
        val response = try {
            transport.execute(
                ProviderHttpRequest(
                    method = "GET",
                    url = baseURL.trimEnd('/') + path,
                    headers = mapOf(
                        "Authorization" to "Bearer $controlKey",
                        "Accept" to ACCEPT_HEADER,
                        "User-Agent" to USER_AGENT,
                    ),
                ),
            )
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            throw error as? UsageProviderException ?: UsageProviderException.Transport()
        }
        return response.statusCode to response.body.decodeToString()
    }

    private fun encodePathSegment(segment: String): String =
        URLEncoder.encode(segment, Charsets.UTF_8.name()).replace("+", "%20")

    companion object {
        const val CURRENT_WORKSPACE_PATH = "/api/v1/workspaces/current"
        const val BILLING_SUMMARY_PATH = "/api/v1/billing/summary"
        const val CONTROL_KEY_PREFIX = "vela_ctrl_"
        const val ACCEPT_HEADER = "application/json, text/plain, */*"
        const val USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val MANUAL_WORKSPACE_HINT =
            "OpenDesign：无法自动识别工作区，请在凭证设置中手动填写 Workspace ID"
        const val UNAUTHORIZED_MESSAGE =
            "OpenDesign：Control Key 无效或已失效（在 OpenDesign 桌面客户端登出或重新登录会使旧 Key 失效）；请重新登录桌面客户端并从 ~/.amr/config.json 复制新的 vela_ctrl_ 开头 Control Key 更新凭证"
        const val INELIGIBLE_STATUS_TEXT = "Coding Plan 未开通或不可用"

        private val MATH_CONTEXT = MathContext(34, RoundingMode.HALF_UP)
        private val HUNDRED = BigDecimal("100")
        private const val PERCENT_SCALE = 12

        internal fun periodLabel(durationSeconds: Long): String = when {
            durationSeconds % 86400L == 0L -> "${durationSeconds / 86400} 天用量"
            durationSeconds % 3600L == 0L -> "${durationSeconds / 3600} 小时用量"
            else -> "$durationSeconds 秒用量"
        }

        internal fun planName(tier: String?): String {
            val raw = tier?.trim().orEmpty()
            if (raw.isEmpty()) return "OpenDesign"
            return when (raw.lowercase()) {
                "go" -> "OpenDesign Go"
                "plus", "go_plus", "go-plus", "go plus" -> "OpenDesign Go Plus"
                "pro", "go_pro", "go-pro", "go pro" -> "OpenDesign Go Pro"
                "max", "go_max", "go-max", "go max" -> "OpenDesign Go Max"
                else -> "OpenDesign $raw"
            }
        }
    }
}
