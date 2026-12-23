package ai.routin.mytoken.provider.grsai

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
import ai.routin.mytoken.provider.http.ProviderHttpResponse
import ai.routin.mytoken.provider.json.ProviderJson
import ai.routin.mytoken.provider.json.asObjectOrNull
import ai.routin.mytoken.provider.json.decimalOrNull
import ai.routin.mytoken.provider.json.intOrNull
import ai.routin.mytoken.provider.json.objOrNull
import ai.routin.mytoken.provider.json.stringOrNull
import java.math.BigDecimal
import java.net.URLEncoder
import java.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Grsai（积分余额型）适配器，按纯余额模板（DeepSeek 形态）接入：
 * - 主接口 `GET /client/common/getCredits?apikey=<urlencode(key)>` 返回账户剩余积分；
 * - 辅接口 `POST /client/openapi/getAPIKeyCredits` 返回 Key 类型与限额 Key 的剩余积分，
 *   仅当 `type == 1` 时输出「本 Key 剩余积分」指标。
 *
 * 业务错误走 HTTP 200 + `code != 0`：`code == -1` 且 msg 含 apikey 映射为凭证无效，
 * 其它非 0 code 映射为 ProviderMessage。错误文案永远不包含 API Key。
 */
class GrsaiUsageProvider(
    private val transport: HttpTransport,
    private val clock: Clock = Clock.systemUTC(),
    private val baseURL: String = DEFAULT_BASE_URL,
) : UsageProvider {

    override val providerId: ProviderId = ProviderId.Grsai

    override suspend fun fetchUsage(
        credential: Credential,
        secret: CredentialSecret,
    ): Result<UsageSnapshot> {
        if (credential.providerId != ProviderId.Grsai ||
            credential.credentialKind != CredentialKind.ApiKey
        ) {
            return Result.failure(UsageProviderException.InvalidCredential())
        }
        val apiKey = (secret as? CredentialSecret.ApiKey)?.key?.trim().orEmpty()
        if (apiKey.isEmpty()) return Result.failure(UsageProviderException.InvalidCredential())

        return runCatching {
            val accountCredits = fetchAccountCredits(apiKey)
            val keyCredits = fetchKeyRemainingCredits(apiKey)
            buildSnapshot(credential, accountCredits, keyCredits)
        }.recoverCatching { error ->
            if (error is UsageProviderException || error is CancellationException) throw error
            throw UsageProviderException.InvalidResponse()
        }
    }

    private suspend fun fetchAccountCredits(apiKey: String): BigDecimal {
        val encodedKey = URLEncoder.encode(apiKey, Charsets.UTF_8.name())
        val response = try {
            transport.execute(
                ProviderHttpRequest(
                    method = "GET",
                    url = "$baseURL$ACCOUNT_CREDITS_PATH?apikey=$encodedKey",
                    headers = mapOf("Accept" to "application/json"),
                    timeoutMillis = REQUEST_TIMEOUT_MILLIS,
                )
            )
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            throw UsageProviderException.Transport()
        }
        if (response.statusCode !in 200..299) throw classifyStatus(response.statusCode)
        val root = parseObject(response) ?: throw UsageProviderException.InvalidResponse()
        val data = requireSuccessData(root, apiKey)
        return data.decimalOrNull("credits")
            ?: throw UsageProviderException.InvalidResponse()
    }

    /**
     * 辅助接口容错：无效 Key（Unauthorized）原样抛出；其余错误（网络、限流、5xx、
     * 解析失败或其它业务错误）降级为不输出 key-remaining，不丢主余额。
     */
    private suspend fun fetchKeyRemainingCredits(apiKey: String): BigDecimal? {
        val response = try {
            transport.execute(
                ProviderHttpRequest(
                    method = "POST",
                    url = "$baseURL$KEY_CREDITS_PATH",
                    headers = mapOf(
                        "Accept" to "application/json",
                        "Content-Type" to "application/json",
                    ),
                    body = buildJsonObject { put("apiKey", apiKey) }
                        .toString()
                        .toByteArray(Charsets.UTF_8),
                    timeoutMillis = REQUEST_TIMEOUT_MILLIS,
                )
            )
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            return null
        }
        return try {
            if (response.statusCode !in 200..299) {
                val failure = classifyStatus(response.statusCode)
                if (failure is UsageProviderException.Unauthorized) throw failure
                return null
            }
            val root = parseObject(response) ?: return null
            val code = root.intOrNull("code") ?: return null
            if (code != 0) {
                val failure = businessFailure(root, code, apiKey)
                if (failure is UsageProviderException.Unauthorized) throw failure
                return null
            }
            val data = root.objOrNull("data") ?: return null
            val type = data.intOrNull("type") ?: return null
            if (type != LIMITED_KEY_TYPE) return null
            data.decimalOrNull("credits")
        } catch (error: CancellationException) {
            throw error
        } catch (error: UsageProviderException.Unauthorized) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    private fun requireSuccessData(root: JsonObject, apiKey: String): JsonObject {
        val code = root.intOrNull("code") ?: throw UsageProviderException.InvalidResponse()
        if (code != 0) throw businessFailure(root, code, apiKey)
        return root.objOrNull("data") ?: throw UsageProviderException.InvalidResponse()
    }

    private fun parseObject(response: ProviderHttpResponse): JsonObject? =
        runCatching {
            ProviderJson.parse(response.body.decodeToString()).asObjectOrNull()
        }.getOrNull()

    private fun businessFailure(
        root: JsonObject,
        code: Int,
        apiKey: String,
    ): UsageProviderException {
        val rawMessage = root.stringOrNull("msg").orEmpty()
        val compact = rawMessage.filterNot(Char::isWhitespace)
        if (code == INVALID_KEY_CODE && compact.contains("apikey", ignoreCase = true)) {
            return UsageProviderException.Unauthorized(INVALID_KEY_MESSAGE)
        }
        val sanitized = sanitizeMessage(rawMessage, apiKey)
        val text = if (sanitized.isBlank()) {
            "Grsai：请求失败（code $code）"
        } else {
            "Grsai：$sanitized"
        }
        return UsageProviderException.ProviderMessage(text)
    }

    private fun sanitizeMessage(message: String, apiKey: String): String {
        var result = message
        if (apiKey.isNotEmpty()) {
            result = result.replace(apiKey, REDACTED, ignoreCase = true)
            val encoded = URLEncoder.encode(apiKey, Charsets.UTF_8.name())
            if (encoded != apiKey) {
                result = result.replace(encoded, REDACTED, ignoreCase = true)
            }
        }
        return result.trim().take(MAX_MESSAGE_LENGTH)
    }

    private fun classifyStatus(statusCode: Int): UsageProviderException = when (statusCode) {
        401, 403 -> UsageProviderException.Unauthorized(INVALID_KEY_MESSAGE)
        429 -> UsageProviderException.RateLimited()
        in 500..599 -> UsageProviderException.ProviderUnavailable()
        else -> UsageProviderException.InvalidResponse()
    }

    private fun buildSnapshot(
        credential: Credential,
        accountCredits: BigDecimal,
        keyRemainingCredits: BigDecimal?,
    ): UsageSnapshot {
        val warningThreshold = credential.metadata[CredentialMetadataKey.BalanceWarningThreshold]
            ?.toBigDecimalOrNull()
        val metrics = buildList {
            add(
                UsageMetric(
                    id = "balance",
                    label = "剩余积分",
                    value = accountCredits,
                    unit = UsageMetricUnit.Currency,
                    presentation = UsageMetricPresentation.Balance,
                    semantic = UsageMetricSemantic.Balance,
                    currencyCode = CURRENCY_CODE,
                    healthState = UsageMetricHealthEvaluator.balanceState(
                        balance = accountCredits,
                        warningThreshold = warningThreshold,
                        isAvailable = true,
                    ),
                )
            )
            if (keyRemainingCredits != null) {
                add(
                    UsageMetric(
                        id = "key-remaining",
                        label = "本 Key 剩余积分",
                        value = keyRemainingCredits,
                        unit = UsageMetricUnit.Currency,
                        presentation = UsageMetricPresentation.Value,
                        semantic = UsageMetricSemantic.Value,
                        currencyCode = CURRENCY_CODE,
                        healthState = UsageMetricHealthEvaluator.balanceState(
                            balance = keyRemainingCredits,
                            warningThreshold = warningThreshold,
                            isAvailable = true,
                        ),
                    )
                )
            }
        }
        return UsageSnapshot(
            credentialId = credential.id,
            fetchedAt = clock.instant(),
            planName = "Grsai",
            allowedModels = emptyList(),
            metrics = metrics,
        )
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.grsai.com"
        const val ACCOUNT_CREDITS_PATH = "/client/common/getCredits"
        const val KEY_CREDITS_PATH = "/client/openapi/getAPIKeyCredits"
        const val CURRENCY_CODE = "积分"
        const val INVALID_KEY_MESSAGE = "Grsai：API Key 无效或已失效"
        const val REQUEST_TIMEOUT_MILLIS = 15_000

        private const val INVALID_KEY_CODE = -1
        private const val LIMITED_KEY_TYPE = 1
        private const val MAX_MESSAGE_LENGTH = 200
        private const val REDACTED = "***"
    }
}
