package ai.routin.mytoken.provider.stepfun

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
import ai.routin.mytoken.provider.http.ProviderHttpResponse
import ai.routin.mytoken.provider.json.ProviderJson
import ai.routin.mytoken.provider.json.arrayOrNull
import ai.routin.mytoken.provider.json.asObjectOrNull
import ai.routin.mytoken.provider.json.boolOrNull
import ai.routin.mytoken.provider.json.decimalOrNull
import ai.routin.mytoken.provider.json.objOrNull
import ai.routin.mytoken.provider.json.stringOrNull
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/**
 * 阶跃星辰（StepFun）适配器，与 macOS StepFunUsageProvider 语义一致：
 * - `usageKind=api`：`/v1/accounts` 余额 + `/v1/models` 模型列表。
 * - `usageKind=plan`：`/step_plan/v1/usage` 套餐额度与加油包。
 * 两种计费方式使用同一个 Step API Key，由用户显式选择。
 */
class StepFunUsageProvider(
    private val transport: HttpTransport,
    private val clock: Clock = Clock.systemUTC(),
    private val baseURL: String = "https://api.stepfun.com",
) : UsageProvider {

    override val providerId: ProviderId = ProviderId.StepFun

    override suspend fun fetchUsage(
        credential: Credential,
        secret: CredentialSecret,
    ): Result<UsageSnapshot> {
        if (credential.providerId != ProviderId.StepFun ||
            credential.credentialKind != CredentialKind.ApiKey
        ) {
            return Result.failure(UsageProviderException.InvalidCredential())
        }
        val apiKey = (secret as? CredentialSecret.ApiKey)?.key?.trim().orEmpty()
        if (apiKey.isEmpty()) return Result.failure(UsageProviderException.InvalidCredential())

        val usageKind = credential.metadata[CredentialMetadataKey.UsageKind]?.trim()?.lowercase()
        return runCatching {
            when (usageKind) {
                null, "", "api" -> fetchAPIUsage(credential, apiKey)
                "plan" -> fetchPlanUsage(credential, apiKey)
                else -> throw UsageProviderException.ProviderMessage("阶跃星辰：查询方式必须为 API 按量或 Step Plan")
            }
        }.recoverCatching { error ->
            if (error is UsageProviderException || error is kotlinx.coroutines.CancellationException) {
                throw error
            }
            throw UsageProviderException.InvalidResponse()
        }
    }

    private suspend fun fetchAPIUsage(
        credential: Credential,
        apiKey: String,
    ): UsageSnapshot {
        val accountRoot = requestObject(url("/v1/accounts"), apiKey)
        if (accountRoot["balance"] == null) throw UsageProviderException.InvalidResponse()
        val accountType = accountRoot.stringOrNull("type").orEmpty()
        val isPostpaid = accountType.equals("postpaid", ignoreCase = true)
        val balance = accountRoot.decimalOrNull("balance") ?: BigDecimal.ZERO
        val toppedUp = accountRoot.decimalOrNull("total_cash_balance") ?: BigDecimal.ZERO
        val granted = accountRoot.decimalOrNull("total_voucher_balance") ?: BigDecimal.ZERO
        val isAvailable = isPostpaid || balance.signum() > 0
        val health = if (isPostpaid) {
            UsageMetricHealthState.Normal
        } else {
            UsageMetricHealthEvaluator.balanceState(
                balance = balance,
                warningThreshold = credential.metadata[CredentialMetadataKey.BalanceWarningThreshold]
                    ?.toBigDecimalOrNull(),
                isAvailable = isAvailable,
            )
        }
        val allowedModels = runCatching { readModelIds(requestObject(url("/v1/models"), apiKey)) }
            .getOrElse { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                emptyList()
            }

        return UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = clock.instant(),
            planName = "API 余额",
            usageKind = "api",
            statusText = if (isAvailable) null else "余额不足",
            billingMode = if (isPostpaid) "后付费" else "预付费",
            allowedModels = allowedModels,
            metrics = listOf(
                UsageMetric(
                    id = "balance",
                    label = "余额",
                    value = balance,
                    unit = UsageMetricUnit.Currency,
                    presentation = UsageMetricPresentation.Balance,
                    semantic = UsageMetricSemantic.Balance,
                    currencyCode = "CNY",
                    healthState = health,
                ),
                UsageMetric(
                    id = "toppedUpBalance",
                    label = "充值余额",
                    value = toppedUp,
                    unit = UsageMetricUnit.Currency,
                    presentation = UsageMetricPresentation.Value,
                    semantic = UsageMetricSemantic.Value,
                    currencyCode = "CNY",
                    healthState = health,
                ),
                UsageMetric(
                    id = "grantedBalance",
                    label = "赠金余额",
                    value = granted,
                    unit = UsageMetricUnit.Currency,
                    presentation = UsageMetricPresentation.Value,
                    semantic = UsageMetricSemantic.Value,
                    currencyCode = "CNY",
                    healthState = health,
                ),
                UsageMetric(
                    id = "availability",
                    label = "账户状态",
                    value = if (isAvailable) BigDecimal.ONE else BigDecimal.ZERO,
                    unit = UsageMetricUnit.Boolean_,
                    presentation = UsageMetricPresentation.Status,
                    semantic = UsageMetricSemantic.Status,
                    healthState = if (isAvailable) {
                        UsageMetricHealthState.Normal
                    } else {
                        UsageMetricHealthState.Unavailable
                    },
                ),
            ),
        )
    }

    private suspend fun fetchPlanUsage(
        credential: Credential,
        apiKey: String,
    ): UsageSnapshot {
        val root = requestObject(url("/step_plan/v1/usage"), apiKey)
        val plan = root.objOrNull("plan")
        val subscription = plan?.objOrNull("subscription")
        val state = plan?.stringOrNull("state")
        if (plan == null || subscription == null || !state.equals("known", ignoreCase = true)) {
            throw UsageProviderException.ProviderMessage(
                "阶跃星辰：当前 API Key 未订阅 Step Plan，请切换为按量计费",
            )
        }
        val quota = root.objOrNull("quota")
        val allowed = quota?.boolOrNull("allowed") ?: false
        val reason = quota?.stringOrNull("reason")?.takeIf { it.isNotBlank() }
        val buckets = quota?.arrayOrNull("credit_buckets")
            ?.mapNotNull { it.asObjectOrNull() }
            .orEmpty()
        val subscriptionEnd = instantFromMilliseconds(subscription, "expires_at_ms")

        val mainIndex = buckets.indexOfFirst {
            it.stringOrNull("type").equals("subscription", ignoreCase = true)
        }.takeIf { it >= 0 } ?: buckets.indices
            .filter { index ->
                val bucket = buckets[index]
                (bucket.decimalOrNull("total") ?: BigDecimal.ZERO).signum() > 0 ||
                    (bucket.decimalOrNull("remaining") ?: BigDecimal.ZERO).signum() > 0
            }
            .minByOrNull { instantFromMilliseconds(buckets[it], "expires_at_ms") ?: Instant.MAX }
        if (mainIndex == null) {
            throw UsageProviderException.ProviderMessage("阶跃星辰：Step Plan 暂无可读额度")
        }

        data class ProgressEntry(val metric: UsageMetric, val expiry: Instant?)

        val progress = buckets.mapIndexedNotNull { index, bucket ->
            val isMain = index == mainIndex
            val total = bucket.decimalOrNull("total") ?: BigDecimal.ZERO
            val remaining = bucket.decimalOrNull("remaining") ?: BigDecimal.ZERO
            if (!isMain && total.signum() <= 0 && remaining.signum() <= 0) return@mapIndexedNotNull null
            val expiry = instantFromMilliseconds(bucket, "expires_at_ms") ?: subscriptionEnd
            val used = (total - remaining).max(BigDecimal.ZERO)
            val percent = if (total.signum() > 0) {
                used.divide(total, MATH_CONTEXT).toDouble() * 100
            } else {
                null
            }
            val type = bucket.stringOrNull("type")
            val id = when {
                isMain -> "plan-total"
                type.isNullOrBlank() -> "bonus-unknown"
                else -> "bonus-$type"
            }
            ProgressEntry(
                metric = UsageMetric(
                    id = id,
                    label = if (isMain) "本月额度" else "加油包额度",
                    used = used,
                    limit = total,
                    remaining = remaining,
                    unit = UsageMetricUnit.Token,
                    windowEnd = expiry,
                    presentation = UsageMetricPresentation.Progress,
                    semantic = UsageMetricSemantic.UsedQuota,
                    healthState = percent?.let(UsageMetricHealthEvaluator::fromPercent)
                        ?: UsageMetricHealthState.Unknown,
                ),
                expiry = expiry,
            )
        }.sortedWith(compareBy(nullsLast()) { it.expiry })

        val metrics = progress.map { it.metric } + UsageMetric(
            id = "plan-status",
            label = "订阅状态",
            value = if (allowed) BigDecimal.ONE else BigDecimal.ZERO,
            unit = UsageMetricUnit.Boolean_,
            presentation = UsageMetricPresentation.Status,
            semantic = UsageMetricSemantic.Status,
            healthState = if (allowed) {
                UsageMetricHealthState.Normal
            } else {
                UsageMetricHealthState.Unavailable
            },
        )

        return UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = clock.instant(),
            planName = plan.stringOrNull("name")?.takeIf { it.isNotBlank() } ?: "Step Plan",
            subscriptionEndAt = subscriptionEnd,
            status = if (allowed) 1 else 0,
            statusText = if (allowed) null else reason ?: "不可用",
            billingMode = billingMode(plan.stringOrNull("name")),
            usageKind = "plan",
            allowedModels = emptyList(),
            metrics = metrics,
        )
    }

    private fun readModelIds(root: JsonObject): List<String> =
        root.arrayOrNull("data").orEmpty().mapNotNull { item ->
            item.asObjectOrNull()?.stringOrNull("id")?.takeIf(String::isNotBlank)
        }

    private suspend fun requestObject(target: String, apiKey: String): JsonObject {
        val response = try {
            transport.execute(
                ProviderHttpRequest(
                    method = "GET",
                    url = target,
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
        val body = response.body.decodeToString()
        if (response.statusCode !in 200..299) {
            throw when (response.statusCode) {
                401, 403 -> UsageProviderException.Unauthorized()
                402 -> UsageProviderException.ProviderMessage("阶跃星辰：账户余额不足，请充值")
                429 -> UsageProviderException.RateLimited()
                in 500..599 -> UsageProviderException.ProviderUnavailable()
                else -> UsageProviderException.InvalidResponse()
            }
        }
        return ProviderJson.parse(body).asObjectOrNull()
            ?: throw UsageProviderException.InvalidResponse()
    }

    private fun url(path: String): String = baseURL.trimEnd('/') + path

    private fun instantFromMilliseconds(objectValue: JsonObject, key: String): Instant? {
        val raw = objectValue.stringOrNull(key)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val milliseconds = raw.toDoubleOrNull() ?: return null
        if (milliseconds <= 0) return null
        return Instant.ofEpochMilli(milliseconds.toLong())
    }

    private fun billingMode(planName: String?): String? = when {
        planName == null -> null
        planName.contains("季付") -> "季付"
        planName.contains("年付") -> "年付"
        planName.contains("月付") -> "月付"
        else -> null
    }

    private companion object {
        val MATH_CONTEXT = java.math.MathContext(16)
    }
}
