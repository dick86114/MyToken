package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import java.util.UUID

/** 同步方向：默认从服务器拉取，推送方向把本机凭证写入服务端。 */
enum class ServerSyncDirection(val title: String) {
    PULL("从服务器拉取"),
    PUSH("推送到服务器"),
}

/** 同步方式，规则与文案对齐 macOS `ServerSyncMode`；推送方向使用 push* 文案。 */
enum class ServerSyncMode(
    val wireValue: String,
    val title: String,
    val subtitle: String,
    val pushTitle: String,
    val pushSubtitle: String,
) {
    MERGE(
        wireValue = "merge",
        title = "增量合并",
        subtitle = "按凭证 ID 更新或新增，保留本地独有凭证",
        pushTitle = "增量合并",
        pushSubtitle = "按凭证 ID 新增或更新服务端凭证，保留服务端独有凭证",
    ),
    OVERWRITE(
        wireValue = "overwrite",
        title = "覆盖本地",
        subtitle = "以服务端凭证集合整体替换本地，删除本地独有凭证",
        pushTitle = "覆盖服务端",
        pushSubtitle = "以本机凭证集合整体替换服务端，删除服务端独有凭证",
    ),
}

/** 服务端单条凭证计划动作。跳过动作不会写入本地，原因文本不包含任何密钥。 */
sealed interface ServerSyncAction {
    val title: String
    val appliesToLocalStore: Boolean

    data object Add : ServerSyncAction {
        override val title: String = "新增"
        override val appliesToLocalStore: Boolean = true
    }

    data object Update : ServerSyncAction {
        override val title: String = "更新"
        override val appliesToLocalStore: Boolean = true
    }

    data class SkipConflict(
        val localName: String,
        val localProviderId: ProviderId,
    ) : ServerSyncAction {
        override val title: String = "冲突跳过"
        override val appliesToLocalStore: Boolean = false
    }

    data class SkipDuplicate(
        val existingName: String,
    ) : ServerSyncAction {
        override val title: String = "重复跳过"
        override val appliesToLocalStore: Boolean = false
    }
}

/**
 * 服务端导出的一条凭证（已校验并转换）。
 *
 * `secret` 是原始密钥字符串：`bearerAPIKey` / `apiKey` 为对应密钥；
 * `accessKeyPair` 为 secretAccessKey，accessKeyID 保存在 [accessKeyId]。
 * `toString` 刻意隐去密钥，避免进入日志或计划描述文本。
 */
data class ServerSyncCredential(
    val id: UUID,
    val name: String,
    val providerId: ProviderId,
    val credentialKind: CredentialKind,
    val secret: String,
    val sortOrder: Int = 0,
    val isEnabled: Boolean = true,
    val metadata: Map<CredentialMetadataKey, String> = emptyMap(),
    val accessKeyId: String? = null,
) {
    fun toCredential(nameOverride: String = name, sortOrderOverride: Int = sortOrder): Credential =
        Credential(
            id = id,
            providerId = providerId,
            credentialKind = credentialKind,
            name = nameOverride,
            isEnabled = isEnabled,
            sortOrder = sortOrderOverride,
            metadata = metadata,
        )

    fun toSecret(): CredentialSecret? = when (credentialKind) {
        CredentialKind.BearerApiKey ->
            secret.takeIf { it.isNotBlank() }?.let { CredentialSecret.BearerToken(it) }
        CredentialKind.ApiKey ->
            secret.takeIf { it.isNotBlank() }?.let { CredentialSecret.ApiKey(it) }
        CredentialKind.AccessKeyPair -> {
            val keyId = accessKeyId?.takeIf { it.isNotBlank() }
            if (keyId != null && secret.isNotBlank()) {
                CredentialSecret.AccessKeyPair(accessKeyID = keyId, secretAccessKey = secret)
            } else {
                null
            }
        }
    }

    override fun toString(): String =
        "ServerSyncCredential(id=$id, name=$name, providerId=${providerId.rawValue}, " +
            "credentialKind=${credentialKind.rawValue}, sortOrder=$sortOrder, " +
            "isEnabled=$isEnabled, secret=<redacted>)"
}

data class ServerSyncBackup(
    val schemaVersion: Int,
    val credentials: List<ServerSyncCredential>,
)

data class ServerSyncPlanItem(
    val serverCredential: ServerSyncCredential,
    val action: ServerSyncAction,
) {
    val id: UUID get() = serverCredential.id

    /** 跳过原因文本；新增/更新为 null。不含任何密钥或服务端响应内容。 */
    val reason: String?
        get() = when (val current = action) {
            is ServerSyncAction.SkipConflict ->
                "本地同 ID 凭证属于${ServerSyncProviderNames.displayName(current.localProviderId)}「${current.localName}」，不会覆盖"
            is ServerSyncAction.SkipDuplicate ->
                "本地已有同供应商同密钥的「${current.existingName}」"
            is ServerSyncAction.Add, is ServerSyncAction.Update -> null
        }

    val skipReason: String? get() = reason
}

data class ServerSyncFinalCounts(
    val added: Int,
    val updated: Int,
    val skippedConflict: Int,
    val skippedDuplicate: Int,
    val localOnly: Int,
    val removed: Int,
    val resultingTotal: Int,
)

data class ServerSyncPlan(
    val mode: ServerSyncMode,
    val items: List<ServerSyncPlanItem>,
    /** 本地有而服务端没有的凭证；增量合并保留，覆盖本地删除。保持本地顺序。 */
    val localOnly: List<Credential>,
    /** 应用计划后的最终凭证 ID 顺序。 */
    val finalOrder: List<UUID>,
    val finalCounts: ServerSyncFinalCounts,
)

data class ServerSyncApplyResult(
    val added: Int,
    val updated: Int,
    val skipped: Int,
    val removed: Int,
) {
    val summaryText: String
        get() = "服务器同步完成：新增 $added，更新 $updated，跳过 $skipped，删除 $removed。"
}

enum class ServerSyncProgress(val message: String) {
    CheckingServer("正在连接服务端…"),
    SigningIn("正在登录服务端…"),
    DownloadingCredentials("正在拉取服务端凭证…"),
    PreparingPush("正在生成推送预览…"),
}

/**
 * 用户可读的服务器同步错误。所有文案都是固定中文描述，不携带服务端响应体、
 * 管理员密码、会话 Cookie 或凭证密钥；也不挂接可能含敏感内容的底层异常 cause。
 */
sealed class ServerSyncFailure(val userMessage: String) : Exception(userMessage) {
    data object InvalidAddress : ServerSyncFailure(
        "服务端地址无效，请输入以 http:// 或 https:// 开头的地址"
    )

    data object Unreachable : ServerSyncFailure(
        "无法连接服务端，请检查地址、端口和网络连接"
    )

    data object Timeout : ServerSyncFailure(
        "连接服务端超时，请检查网络后重试"
    )

    data object InvalidPassword : ServerSyncFailure(
        "管理员密码错误，请重新输入"
    )

    data object UsernameRequired : ServerSyncFailure(
        "服务端已启用多账号，请填写用户名"
    )

    data object AccountDisabled : ServerSyncFailure(
        "该账号已被禁用，请联系实例管理员"
    )

    data class Locked(val retryAfterSeconds: Int?) : ServerSyncFailure(
        lockedMessage(retryAfterSeconds)
    )

    data object SetupRequired : ServerSyncFailure(
        "服务端尚未初始化管理员密码，请先打开服务端网页完成初始化"
    )

    data object SessionExpired : ServerSyncFailure(
        "登录会话已失效或没有权限，请重新连接"
    )

    data object UnsupportedServer : ServerSyncFailure(
        "服务端版本不支持凭证同步，请先升级 MyToken Docker 服务端"
    )

    data object InvalidResponse : ServerSyncFailure(
        "服务端返回的数据无效，请确认地址指向 MyToken 服务端并已升级到最新版本"
    )

    data class ServerError(val statusCode: Int) : ServerSyncFailure(
        "服务端返回错误（HTTP $statusCode），请稍后重试"
    )

    data object ResponseTooLarge : ServerSyncFailure(
        "服务端返回的数据超过大小限制，已中止同步"
    )

    data object BackupTooLarge : ServerSyncFailure(
        "推送的凭证数据超过服务端 10 MB 大小限制，请减少凭证数量后重试"
    )

    data object PushRejected : ServerSyncFailure(
        "服务端拒绝了推送的凭证数据；若凭证配置有效仍被拒绝，可能是服务端版本不支持该供应商或新字段，请先升级 MyToken Docker 服务端"
    )

    data object LocalCredentialUnavailable : ServerSyncFailure(
        "读取本机凭证密钥失败，请重新保存凭证后再试"
    )

    companion object {
        internal fun lockedMessage(retryAfterSeconds: Int?): String {
            if (retryAfterSeconds != null && retryAfterSeconds > 0) {
                return "登录尝试过多，已暂时锁定，请在${durationText(retryAfterSeconds)}后重试"
            }
            return "登录尝试过多，已暂时锁定，请稍后重试"
        }

        private fun durationText(seconds: Int): String {
            if (seconds >= 60) {
                val minutes = (seconds + 59) / 60
                return "约 $minutes 分钟"
            }
            return "约 $seconds 秒"
        }
    }
}

/** 供应商显示名，与设置/凭证页保持同一份中文口径。 */
object ServerSyncProviderNames {
    /** 服务端预览返回的是 providerId 原始字符串；未知供应商回退显示原值。 */
    fun displayName(rawValue: String): String =
        ProviderId.fromRawValue(rawValue)?.let(::displayName) ?: rawValue

    fun displayName(providerId: ProviderId): String = when (providerId) {
        ProviderId.Routin -> "Routin"
        ProviderId.DeepSeek -> "DeepSeek"
        ProviderId.Glm -> "智谱 GLM"
        ProviderId.Volcengine -> "火山方舟"
        ProviderId.NewAPI -> "New API"
        ProviderId.CommandCode -> "Command Code"
        ProviderId.Xiaomi -> "小米 MiMo"
        ProviderId.OpenCode -> "OpenCode"
        ProviderId.StepFun -> "阶跃星辰"
        ProviderId.MiniMax -> "MiniMax"
        ProviderId.OpenDesign -> "OpenDesign"
        ProviderId.Grsai -> "Grsai"
    }
}

/** 覆盖本地确认与警告文案，与 macOS `ServerSyncModel` 保持一致。 */
object ServerSyncCopy {
    fun overwriteWarningMessage(plan: ServerSyncPlan?): String {
        val current = plan ?: return ""
        if (current.items.isEmpty()) {
            if (current.localOnly.isEmpty()) {
                return "服务端没有凭证，本地也没有凭证，覆盖后本地凭证列表保持为空。"
            }
            return "服务端没有凭证，覆盖后将删除本地全部 ${current.localOnly.size} 条凭证，本地凭证列表会变为空。此操作无法撤销。"
        }
        if (current.localOnly.isEmpty()) {
            return "将以服务端的 ${current.items.size} 条凭证整体替换本地凭证，本地没有独有的凭证会被删除。此操作无法撤销。"
        }
        return "将删除本机独有的 ${current.localOnly.size} 条凭证，并以服务端的 ${current.items.size} 条凭证整体替换本地。此操作无法撤销。"
    }

    fun overwriteConfirmationMessage(plan: ServerSyncPlan?): String {
        val current = plan ?: return ""
        if (current.items.isEmpty()) {
            if (current.localOnly.isEmpty()) {
                return "服务端没有凭证，本地凭证列表将保持为空。"
            }
            return "服务端没有凭证，将删除本地全部 ${current.localOnly.size} 条凭证。此操作无法撤销。"
        }
        return "将删除本地独有的 ${current.localOnly.size} 条凭证，并导入服务端 ${current.items.size} 条凭证。此操作无法撤销。"
    }
}
