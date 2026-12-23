package ai.routin.mytoken.feature.credentials

import ai.routin.mytoken.domain.model.CredentialAlertCapabilities
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataConstraints
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import java.net.URI

/** Validation failure with a user-visible Chinese message (aligned with the macOS editor). */
class CredentialValidationException(message: String) : Exception(message)

/** Validated editor input: only the Android metadata allowlist keys are emitted. */
data class ValidatedCredentialInput(
    val credentialKind: CredentialKind,
    val name: String,
    val secret: CredentialSecret,
    val metadata: Map<CredentialMetadataKey, String>,
)

/**
 * Port of the macOS CredentialEditorValidation (RoutinUsage/Views/CredentialEditorView.swift)
 * to the Android credential kinds:
 * - Routin: bearerAPIKey with the plan- prefix rules from [CredentialKeyPolicy].
 * - DeepSeek / GLM / Grsai: raw apiKey (Grsai 不校验 Key 前缀，积分余额型)。
 * - Volcengine: accessKeyPair with a default region of cn-beijing.
 * - NewAPI: bearerAPIKey plus baseURL + userID metadata.
 * - DeepSeek / NewAPI / Xiaomi(api): optional balanceWarningThreshold metadata,
 *   matching the macOS editor and the transfer schema v1 allowlist.
 */
object CredentialEditorValidation {

    data class FormFields(
        val name: String,
        val apiKey: String = "",
        val accessKeyID: String = "",
        val secretAccessKey: String = "",
        val region: String = "",
        val newAPIBaseURL: String = "",
        val newAPIUserID: String = "",
        val xiaomiUsageKind: String = "api",
        val websiteURL: String = "",
        val balanceWarningThreshold: String = "",
        val workspaceId: String = "",
    )

    fun validate(providerId: ProviderId, fields: FormFields): ValidatedCredentialInput {
        val normalizedName = fields.name.trim()
        if (normalizedName.isEmpty()) {
            throw CredentialValidationException("请输入 Key 名称")
        }
        val websiteMetadata = websiteMetadata(fields.websiteURL)
        val balanceMetadata = balanceWarningMetadata(
            providerId = providerId,
            usageKind = fields.xiaomiUsageKind,
            rawValue = fields.balanceWarningThreshold,
        )

        return when (providerId) {
            ProviderId.Routin -> {
                val secret = fields.apiKey
                if (secret.isEmpty()) throw CredentialValidationException("请输入 plan Key")
                if (!CredentialKeyPolicy.hasValidPrefix(secret)) {
                    throw CredentialValidationException("Key 必须以 plan- 开头")
                }
                if (!CredentialKeyPolicy.isSafeDisplayName(normalizedName)) {
                    throw CredentialValidationException("显示名称不能是 plan Key")
                }
                if (!CredentialKeyPolicy.hasSufficientSecretPayload(secret)) {
                    throw CredentialValidationException("plan Key 内容至少需要 4 位")
                }
                ValidatedCredentialInput(
                    credentialKind = CredentialKind.BearerApiKey,
                    name = normalizedName,
                    secret = CredentialSecret.BearerToken(secret),
                    metadata = mapOf(CredentialMetadataKey.PlanType to "agent") + websiteMetadata,
                )
            }
            ProviderId.DeepSeek, ProviderId.Glm, ProviderId.Grsai -> {
                val secret = fields.apiKey.trim()
                if (secret.isEmpty()) throw CredentialValidationException("请输入 API Key")
                ValidatedCredentialInput(
                    credentialKind = CredentialKind.ApiKey,
                    name = normalizedName,
                    secret = CredentialSecret.ApiKey(secret),
                    metadata = websiteMetadata + balanceMetadata,
                )
            }
            ProviderId.Volcengine -> {
                val accessKey = fields.accessKeyID.trim()
                val secret = fields.secretAccessKey.trim()
                if (accessKey.isEmpty()) throw CredentialValidationException("请输入 Access Key ID")
                if (secret.isEmpty()) throw CredentialValidationException("请输入 Secret Access Key")
                val region = fields.region.trim().ifEmpty { "cn-beijing" }
                ValidatedCredentialInput(
                    credentialKind = CredentialKind.AccessKeyPair,
                    name = normalizedName,
                    secret = CredentialSecret.AccessKeyPair(accessKey, secret),
                    metadata = mapOf(
                        CredentialMetadataKey.Region to region,
                        CredentialMetadataKey.PlanType to "agent",
                    ) + websiteMetadata,
                )
            }
            ProviderId.NewAPI -> {
                val secret = fields.apiKey.trim()
                if (secret.isEmpty()) throw CredentialValidationException("请输入 API Key")
                val userID = fields.newAPIUserID.trim()
                val parsedUserID = userID.toLongOrNull()
                if (parsedUserID == null || parsedUserID <= 0) {
                    throw CredentialValidationException("请输入有效的用户 ID")
                }
                val normalizedURL = normalizeNewAPIBaseURL(fields.newAPIBaseURL)
                ValidatedCredentialInput(
                    credentialKind = CredentialKind.BearerApiKey,
                    name = normalizedName,
                    secret = CredentialSecret.BearerToken(secret),
                    metadata = mapOf(
                        CredentialMetadataKey.BaseURL to normalizedURL,
                        CredentialMetadataKey.UserID to userID,
                    ) + websiteMetadata + balanceMetadata,
                )
            }
            ProviderId.CommandCode -> {
                val secret = fields.apiKey.trim()
                if (secret.isEmpty()) throw CredentialValidationException("请输入 API Key")
                ValidatedCredentialInput(
                    credentialKind = CredentialKind.BearerApiKey,
                    name = normalizedName,
                    secret = CredentialSecret.BearerToken(secret),
                    metadata = websiteMetadata,
                )
            }
            ProviderId.OpenCode -> {
                val secret = fields.apiKey.trim()
                if (secret.isEmpty()) throw CredentialValidationException("请输入 Console API Key")
                ValidatedCredentialInput(
                    credentialKind = CredentialKind.BearerApiKey,
                    name = normalizedName,
                    secret = CredentialSecret.BearerToken(secret),
                    metadata = websiteMetadata,
                )
            }
            ProviderId.OpenDesign -> {
                val secret = fields.apiKey.trim()
                if (secret.isEmpty()) throw CredentialValidationException("请输入 Control Key")
                if (!secret.startsWith("vela_ctrl_", ignoreCase = true)) {
                    throw CredentialValidationException("Control Key 必须以 vela_ctrl_ 开头")
                }
                val workspaceId = fields.workspaceId.trim()
                val workspaceMetadata = if (workspaceId.isEmpty()) {
                    emptyMap()
                } else {
                    mapOf(CredentialMetadataKey.WorkspaceID to workspaceId)
                }
                ValidatedCredentialInput(
                    credentialKind = CredentialKind.ApiKey,
                    name = normalizedName,
                    secret = CredentialSecret.ApiKey(secret),
                    metadata = workspaceMetadata + websiteMetadata + balanceMetadata,
                )
            }
            ProviderId.MiniMax -> {
                val secret = fields.apiKey.trim()
                val usageKind = fields.xiaomiUsageKind.trim().lowercase()
                if (secret.isEmpty()) {
                    throw CredentialValidationException(
                        if (usageKind == "api") "请输入 Admin Key" else "请输入订阅 Key",
                    )
                }
                if (usageKind !in setOf("api", "plan")) {
                    throw CredentialValidationException("请选择有效的计费方式")
                }
                // 官方未公布可识别的前缀，不做事前硬校验；Key 类型错误由接口错误提示纠正。
                ValidatedCredentialInput(
                    credentialKind = CredentialKind.ApiKey,
                    name = normalizedName,
                    secret = CredentialSecret.ApiKey(secret),
                    metadata = mapOf(CredentialMetadataKey.UsageKind to usageKind) +
                        websiteMetadata + balanceMetadata,
                )
            }
            ProviderId.StepFun -> {
                val secret = fields.apiKey.trim()
                if (secret.isEmpty()) throw CredentialValidationException("请输入 API Key")
                val usageKind = fields.xiaomiUsageKind.trim().lowercase()
                if (usageKind !in setOf("api", "plan")) {
                    throw CredentialValidationException("请选择有效的查询方式")
                }
                ValidatedCredentialInput(
                    credentialKind = CredentialKind.ApiKey,
                    name = normalizedName,
                    secret = CredentialSecret.ApiKey(secret),
                    metadata = mapOf(CredentialMetadataKey.UsageKind to usageKind) +
                        websiteMetadata + balanceMetadata,
                )
            }
            ProviderId.Xiaomi -> {
                val secret = fields.apiKey.trim()
                if (secret.isEmpty()) throw CredentialValidationException("请输入 API Key")
                val usageKind = fields.xiaomiUsageKind.trim().lowercase()
                if (usageKind !in setOf("api", "plan")) {
                    throw CredentialValidationException("请选择有效的查询方式")
                }
                when {
                    usageKind == "api" && !secret.startsWith("sk-", ignoreCase = true) ->
                        throw CredentialValidationException("API 按量请输入 sk- 开头的普通 API Key")
                    usageKind == "plan" && !secret.startsWith("tp-", ignoreCase = true) ->
                        throw CredentialValidationException("Token Plan 请输入 tp- 开头的专用 API Key")
                }
                ValidatedCredentialInput(
                    credentialKind = CredentialKind.BearerApiKey,
                    name = normalizedName,
                    secret = CredentialSecret.BearerToken(secret),
                    metadata = mapOf(CredentialMetadataKey.UsageKind to usageKind) +
                        websiteMetadata + balanceMetadata,
                )
            }
        }
    }

    /** 与详情页共用 [CredentialAlertCapabilities]，避免两处可见性规则漂移。 */
    internal fun supportsBalanceWarningThreshold(providerId: ProviderId, usageKind: String): Boolean =
        CredentialAlertCapabilities.supportsBalanceWarningThreshold(providerId, usageKind)

    /**
     * 每凭证提醒阈值仅对会产生百分比指标（usedQuota / remainingQuota）的凭证显示。
     * 纯余额凭证（DeepSeek，以及小米的 API 按量模式）没有百分比指标，因此隐藏。
     */
    internal fun supportsPercentAlertThreshold(providerId: ProviderId, usageKind: String): Boolean =
        CredentialAlertCapabilities.supportsPercentAlertThreshold(providerId, usageKind)

    private fun balanceWarningMetadata(
        providerId: ProviderId,
        usageKind: String,
        rawValue: String,
    ): Map<CredentialMetadataKey, String> {
        val trimmed = rawValue.trim()
        if (trimmed.isEmpty() || !supportsBalanceWarningThreshold(providerId, usageKind)) {
            return emptyMap()
        }
        val amount = trimmed.toBigDecimalOrNull()
            ?: throw CredentialValidationException("请输入有效的低余额预警值")
        // Slider position 0 means "no reminder", so zero/negative values remove the metadata.
        if (amount <= java.math.BigDecimal.ZERO) return emptyMap()
        return mapOf(CredentialMetadataKey.BalanceWarningThreshold to trimmed)
    }

    /**
     * 输入是否为可解析的明文 `http://` 地址（用于编辑页「连接未加密」警告与保存前确认）。
     * 与 [normalizeNewAPIBaseURL] 保持同一判定：仅 http/https 且 host 非空才算有效，
     * 解析失败或其它 scheme 返回 false。
     */
    internal fun isPlainHttpBaseURL(raw: String): Boolean {
        val uri = try {
            URI(raw.trim())
        } catch (_: Exception) {
            return false
        }
        return uri.scheme?.lowercase() == "http" && !uri.host.isNullOrBlank()
    }

    /** 仅接受 http/https（协议仅允许这两种）；明文 http 由编辑页警告并在保存前显式确认。 */
    private fun normalizeNewAPIBaseURL(raw: String): String {
        val trimmed = raw.trim()
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            throw CredentialValidationException("请输入有效的接口地址")
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https" || uri.host.isNullOrBlank()) {
            throw CredentialValidationException("请输入有效的接口地址")
        }
        var path = uri.rawPath ?: ""
        while (path.endsWith("/")) {
            path = path.dropLast(1)
        }
        if (path == "/api") {
            path = ""
        }
        val port = if (uri.port in 1..65535) ":${uri.port}" else ""
        return "$scheme://${uri.host}$port$path"
    }

    private fun websiteMetadata(rawValue: String): Map<CredentialMetadataKey, String> {
        val trimmed = rawValue.trim()
        if (trimmed.isEmpty()) return emptyMap()
        if (!CredentialMetadataConstraints.isWebsiteURLWithinLimits(trimmed)) {
            throw CredentialValidationException(
                "网址长度不能超过 ${CredentialMetadataConstraints.MAX_WEBSITE_URL_CHARS} 个字符",
            )
        }
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            throw CredentialValidationException("请输入有效的网址")
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https" || uri.host.isNullOrBlank()) {
            throw CredentialValidationException("请输入有效的网址")
        }
        return mapOf(CredentialMetadataKey.WebsiteURL to trimmed)
    }
}
