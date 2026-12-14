package ai.routin.mytoken.provider.minimax

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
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
import ai.routin.mytoken.provider.json.decimalOrNull
import ai.routin.mytoken.provider.json.intOrNull
import ai.routin.mytoken.provider.json.objOrNull
import ai.routin.mytoken.provider.json.stringOrNull
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/**
 * MiniMax 供应商适配器，与 macOS MiniMaxUsageProvider 语义一致。
 *
 * 两种计费方式使用两把不同的 Key，由凭证 metadata 的 `usageKind` 显式选择：
 * - `plan`（默认）：M Plan / Token Plan 套餐用量，需要订阅 Key；
 * - `api`：按量付费余额（Admin API，Beta），需要 Admin Key。
 *
 * 两种模式各自是一条独立凭证，用户可以同时添加，分别刷新。
 */
class MiniMaxUsageProvider(
    private val transport: HttpTransport,
    private val clock: Clock = Clock.systemUTC(),
    private val baseURL: String = "https://api.minimax.cn",
) : UsageProvider {

    override val providerId: ProviderId = ProviderId.MiniMax

    override suspend fun fetchUsage(
        credential: Credential,
        secret: CredentialSecret,
    ): Result<UsageSnapshot> {
        if (credential.providerId != ProviderId.MiniMax ||
            credential.credentialKind != CredentialKind.ApiKey
        ) {
            return Result.failure(UsageProviderException.InvalidCredential())
        }
        val apiKey = (secret as? CredentialSecret.ApiKey)?.key?.trim().orEmpty()
        if (apiKey.isEmpty()) return Result.failure(UsageProviderException.InvalidCredential())

        val usageKind = credential.metadata[CredentialMetadataKey.UsageKind]?.trim()?.lowercase()
        return runCatching {
            when (usageKind) {
                null, "", "plan" -> fetchPlanUsage(credential, apiKey)
                "api" -> fetchBalance(credential, apiKey)
                else -> throw UsageProviderException.ProviderMessage(
                    "MiniMax：查询方式必须为 M Plan 套餐或按量余额",
                )
            }
        }.recoverCatching { error ->
            if (error is UsageProviderException || error is kotlinx.coroutines.CancellationException) {
                throw error
            }
            throw UsageProviderException.InvalidResponse()
        }
    }

    // MARK: - M Plan 套餐

    private suspend fun fetchPlanUsage(
        credential: Credential,
        apiKey: String,
    ): UsageSnapshot {
        val (statusCode, body) = request(PLAN_PATH, apiKey)
        if (statusCode !in 200..299) throw httpError(statusCode, body, isAdminAPI = false)

        val root = ProviderJson.parse(body).asObjectOrNull()
            ?: throw UsageProviderException.InvalidResponse()

        // 套餐接口业务错误在 HTTP 200 的 base_resp 中，必须先判业务码。
        val baseStatus = root.objOrNull("base_resp")?.intOrNull("status_code") ?: 0
        when (baseStatus) {
            0 -> Unit
            1016 -> throw UsageProviderException.Unauthorized()
            1003 -> throw UsageProviderException.ProviderMessage(
                "MiniMax：该 Key 没有 M Plan 额度权限，请使用 M Plan / Token Plan 订阅 Key",
            )
            else -> {
                val message = root.objOrNull("base_resp")?.stringOrNull("status_msg")
                    ?.takeIf { it.isNotBlank() }
                if (message != null) {
                    throw UsageProviderException.ProviderMessage("MiniMax：$message")
                }
                throw UsageProviderException.InvalidResponse()
            }
        }

        val remains = root.arrayOrNull("model_remains")
            ?.mapNotNull { it.asObjectOrNull() }
            .orEmpty()
        val entry = remains.firstOrNull { it.stringOrNull("model_name") == "general" }
            ?: remains.firstOrNull()
            ?: throw UsageProviderException.InvalidResponse()

        val metrics = buildList {
            // status=3 表示该档位没有 5 小时限制（如 Scale），只保留周窗口。
            if (entry.intOrNull("current_interval_status") != 3) {
                val used = entry.percentOrNull("current_interval_used_percent")
                if (used != null) {
                    add(
                        percentMetric(
                            id = "five-hour",
                            label = "5 小时用量",
                            percentage = used,
                            windowEnd = instantFromMilliseconds(entry, "end_time"),
                        ),
                    )
                }
            }
            val weekly = entry.percentOrNull("current_weekly_used_percent")
            if (weekly != null) {
                add(
                    percentMetric(
                        id = "weekly",
                        label = "每周用量",
                        percentage = weekly,
                        windowEnd = instantFromMilliseconds(entry, "weekly_end_time"),
                    ),
                )
            }
        }
        if (metrics.isEmpty()) throw UsageProviderException.InvalidResponse()

        return UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = clock.instant(),
            planName = "M Plan",
            usageKind = "plan",
            metrics = metrics,
        )
    }

    // MARK: - 按量余额（Admin API）

    private suspend fun fetchBalance(
        credential: Credential,
        apiKey: String,
    ): UsageSnapshot {
        val (statusCode, body) = request(BALANCE_PATH, apiKey)
        if (statusCode !in 200..299) throw httpError(statusCode, body, isAdminAPI = true)

        val root = ProviderJson.parse(body).asObjectOrNull()
            ?: throw UsageProviderException.InvalidResponse()
        val available = root.decimalOrNull("available_amount")
            ?: throw UsageProviderException.InvalidResponse()

        val currency = (root.stringOrNull("currency") ?: "CNY").trim().uppercase()
        val owed = root.decimalOrNull("owed_amount") ?: BigDecimal.ZERO
        val isOwed = owed.signum() > 0 || available.signum() < 0
        val warningThreshold = credential.metadata[CredentialMetadataKey.BalanceWarningThreshold]
            ?.toBigDecimalOrNull()
        val balanceHealth = if (isOwed) {
            UsageMetricHealthState.Critical
        } else {
            UsageMetricHealthEvaluator.balanceState(
                balance = available,
                warningThreshold = warningThreshold,
                isAvailable = true,
            )
        }

        val metrics = buildList {
            add(
                UsageMetric(
                    id = "balance",
                    label = "可用余额",
                    value = available,
                    unit = UsageMetricUnit.Currency,
                    presentation = UsageMetricPresentation.Balance,
                    semantic = UsageMetricSemantic.Balance,
                    currencyCode = currency,
                    healthState = balanceHealth,
                ),
            )
            add(
                UsageMetric(
                    id = "cashBalance",
                    label = "现金余额",
                    value = root.decimalOrNull("cash_balance") ?: BigDecimal.ZERO,
                    unit = UsageMetricUnit.Currency,
                    presentation = UsageMetricPresentation.Value,
                    semantic = UsageMetricSemantic.Value,
                    currencyCode = currency,
                    healthState = balanceHealth,
                ),
            )
            add(
                UsageMetric(
                    id = "voucherBalance",
                    label = "代金券",
                    value = root.decimalOrNull("voucher_balance") ?: BigDecimal.ZERO,
                    unit = UsageMetricUnit.Currency,
                    presentation = UsageMetricPresentation.Value,
                    semantic = UsageMetricSemantic.Value,
                    currencyCode = currency,
                    healthState = balanceHealth,
                ),
            )
            add(
                UsageMetric(
                    id = "overdraftLimit",
                    label = "授信额度",
                    value = root.decimalOrNull("overdraft_limit") ?: BigDecimal.ZERO,
                    unit = UsageMetricUnit.Currency,
                    presentation = UsageMetricPresentation.Value,
                    semantic = UsageMetricSemantic.Value,
                    currencyCode = currency,
                    healthState = UsageMetricHealthState.Normal,
                ),
            )
            add(
                UsageMetric(
                    id = "owedAmount",
                    label = "欠费金额",
                    value = owed,
                    unit = UsageMetricUnit.Currency,
                    presentation = UsageMetricPresentation.Value,
                    semantic = UsageMetricSemantic.Value,
                    currencyCode = currency,
                    healthState = if (owed.signum() > 0) {
                        UsageMetricHealthState.Critical
                    } else {
                        UsageMetricHealthState.Normal
                    },
                ),
            )
            add(
                UsageMetric(
                    id = "availability",
                    label = "账户状态",
                    value = if (isOwed) BigDecimal.ZERO else BigDecimal.ONE,
                    unit = UsageMetricUnit.Boolean_,
                    presentation = UsageMetricPresentation.Status,
                    semantic = UsageMetricSemantic.Status,
                    healthState = if (isOwed) {
                        UsageMetricHealthState.Unavailable
                    } else {
                        UsageMetricHealthState.Normal
                    },
                ),
            )
        }.filterNot { metric ->
            // 零值的附加项不占版面，主余额与状态始终保留。
            metric.id in OPTIONAL_BALANCE_METRIC_IDS && (metric.value ?: BigDecimal.ZERO).signum() == 0
        }

        return UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = clock.instant(),
            planName = "按量余额",
            usageKind = "api",
            status = if (isOwed) 0 else 1,
            statusText = if (isOwed) "欠费或可用余额为负" else null,
            metrics = metrics,
        )
    }

    // MARK: - 指标与解析

    private fun percentMetric(
        id: String,
        label: String,
        percentage: BigDecimal,
        windowEnd: Instant?,
    ): UsageMetric = UsageMetric(
        id = id,
        label = label,
        used = percentage,
        limit = HUNDRED,
        remaining = (HUNDRED - percentage).max(BigDecimal.ZERO),
        unit = UsageMetricUnit.Token,
        windowEnd = windowEnd,
        presentation = UsageMetricPresentation.Progress,
        semantic = UsageMetricSemantic.UsedQuota,
        healthState = UsageMetricHealthEvaluator.fromPercent(percentage.toDouble()),
    )

    /** 套餐百分比可能是 `"8%"` 字符串，也可能是裸数字。 */
    private fun JsonObject.percentOrNull(key: String): BigDecimal? {
        decimalOrNull(key)?.let { return it }
        val raw = stringOrNull(key)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return raw.removeSuffix("%").trim().toBigDecimalOrNull()
    }

    private fun instantFromMilliseconds(value: JsonObject, key: String): Instant? {
        val raw = value.stringOrNull(key)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val milliseconds = raw.toDoubleOrNull() ?: return null
        if (milliseconds <= 0) return null
        return Instant.ofEpochMilli(milliseconds.toLong())
    }

    // MARK: - 错误映射

    private fun httpError(
        statusCode: Int,
        body: String,
        isAdminAPI: Boolean,
    ): UsageProviderException = when (statusCode) {
        401 -> UsageProviderException.Unauthorized()
        403 -> {
            val code = runCatching {
                ProviderJson.parse(body).asObjectOrNull()
                    ?.objOrNull("error")
                    ?.stringOrNull("code")
            }.getOrNull()
            if (isAdminAPI && code == "token_type_mismatch") {
                UsageProviderException.ProviderMessage(
                    "MiniMax：Key 类型不匹配，按量余额需要 Admin Key，M Plan 套餐需要订阅 Key",
                )
            } else {
                UsageProviderException.Unauthorized()
            }
        }
        429 -> UsageProviderException.RateLimited()
        in 500..599 -> UsageProviderException.ProviderUnavailable()
        else -> UsageProviderException.InvalidResponse()
    }

    // MARK: - Networking

    private suspend fun request(path: String, apiKey: String): Pair<Int, String> {
        val response = try {
            transport.execute(
                ProviderHttpRequest(
                    method = "GET",
                    url = baseURL.trimEnd('/') + path,
                    headers = mapOf(
                        "Authorization" to "Bearer $apiKey",
                        "Accept" to "application/json",
                    ),
                ),
            )
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            throw error as? UsageProviderException ?: UsageProviderException.Transport()
        }
        return response.statusCode to response.body.decodeToString()
    }

    private companion object {
        const val PLAN_PATH = "/backend/account/token_plan/remains_percent"
        const val BALANCE_PATH = "/v1/admin/balance"
        val HUNDRED = BigDecimal("100")
        val OPTIONAL_BALANCE_METRIC_IDS = setOf(
            "cashBalance",
            "voucherBalance",
            "overdraftLimit",
            "owedAmount",
        )
    }
}
