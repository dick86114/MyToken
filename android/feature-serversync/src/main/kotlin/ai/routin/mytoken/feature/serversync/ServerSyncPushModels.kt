package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 服务端 `POST /api/v1/backup/import` 预览/应用响应中的单条凭证（非敏感摘要）。 */
data class ServerSyncImportItem(
    val id: UUID,
    val name: String,
    val providerId: String,
    val credentialKind: String,
    val keySuffix: String,
    val sortOrder: Int,
    val enabled: Boolean,
)

/** 服务端预览中的冲突项：同 UUID 但供应商不同，增量合并时跳过。 */
data class ServerSyncImportConflict(
    val id: UUID,
    val name: String,
    val providerId: String,
    val credentialKind: String,
    val keySuffix: String,
    val sortOrder: Int,
    val enabled: Boolean,
    val reason: String,
)

/** 服务端 import dryRun/apply 响应。`settings` 摘要与未知字段忽略。 */
data class ServerSyncImportPreview(
    val dryRun: Boolean,
    val mode: String,
    val added: List<ServerSyncImportItem> = emptyList(),
    val updated: List<ServerSyncImportItem> = emptyList(),
    val conflicts: List<ServerSyncImportConflict> = emptyList(),
    val warnings: List<String> = emptyList(),
)

/** 本地待推送凭证：配置顺序即本地展示顺序，secret 在读取失败时为 null。 */
data class ServerSyncLocalCredential(
    val credential: Credential,
    val secret: CredentialSecret?,
) {
    override fun toString(): String =
        "ServerSyncLocalCredential(credential=$credential, secret=<redacted>)"
}

/** 服务端已存在凭证的非敏感摘要（不含明文密钥）。 */
data class ServerSyncSavedCredential(
    val id: UUID,
    val name: String,
    val providerId: String,
    val credentialKind: String,
    val keySuffix: String,
)

/** 客户端重复预检命中的本地凭证：服务端已有同供应商同密钥但 UUID 不同的凭证。 */
data class ServerSyncPushDuplicate(
    val localID: UUID,
    val name: String,
    val providerId: ProviderId,
    val keySuffix: String,
    val existingServerID: UUID,
    val existingServerName: String,
)

/**
 * 推送准备结果：只保留内存中的上传文档与登录会话，不写入磁盘。
 * `toString` 隐去上传文档内容与会话 Cookie，避免被日志打印泄露。
 */
class ServerSyncPushPreparation(
    val address: ServerSyncAddress,
    val serverCredentials: List<ServerSyncSavedCredential>,
    val duplicates: List<ServerSyncPushDuplicate>,
    val uploadCredentialIDs: List<UUID>,
    val serverPreview: ServerSyncImportPreview,
    val uploadDocumentData: ByteArray,
    val sessionCookie: String,
) {
    override fun toString(): String =
        "ServerSyncPushPreparation(address=$address, serverCredentials=${serverCredentials.size}, " +
            "duplicates=${duplicates.size}, uploadCredentialIDs=$uploadCredentialIDs, " +
            "serverPreview=${serverPreview.added.size} added, " +
            "uploadDocumentBytes=${uploadDocumentData.size}, sessionCookie=<redacted>)"
}

/** 推送预览行的动作；跳过项不会写入服务端。 */
sealed interface ServerSyncPushAction {
    val title: String

    data object Add : ServerSyncPushAction {
        override val title: String = "新增"
    }

    data object Update : ServerSyncPushAction {
        override val title: String = "更新"
    }

    data class SkipConflict(val reason: String) : ServerSyncPushAction {
        override val title: String = "冲突跳过"
    }

    data class SkipDuplicate(val existingServerName: String) : ServerSyncPushAction {
        override val title: String = "重复跳过"
    }
}

data class ServerSyncPushRow(
    val id: UUID,
    val name: String,
    val providerId: String,
    val keySuffix: String,
    val action: ServerSyncPushAction,
) {
    /** 跳过原因文本；新增/更新为 null。不含任何密钥或服务端响应体。 */
    val reason: String?
        get() = when (val current = action) {
            is ServerSyncPushAction.Add, is ServerSyncPushAction.Update -> null
            is ServerSyncPushAction.SkipConflict -> if (current.reason.isEmpty()) {
                "服务端已有同 ID 但供应商不同的凭证，增量合并时跳过"
            } else {
                "服务端已有同 ID 但供应商不同的凭证（${current.reason}），增量合并时跳过"
            }
            is ServerSyncPushAction.SkipDuplicate ->
                "服务端已有同密钥凭证「${current.existingServerName}」"
        }
}

data class ServerSyncPushCounts(
    val added: Int,
    val updated: Int,
    val skippedConflict: Int,
    val skippedDuplicate: Int,
    /** 服务端有而上传文档未包含的凭证数量（增量合并保留；覆盖会删除）。 */
    val serverOnly: Int,
    /** 覆盖模式下会被删除的服务端独有凭证数量；增量合并恒为 0。 */
    val removed: Int,
    /** 本次上传文档中的凭证数量（已剔除客户端重复项）。 */
    val uploadTotal: Int,
    /** 推送后服务端凭证总数。 */
    val resultingServerTotal: Int,
)

data class ServerSyncPushPlan(
    val mode: ServerSyncMode,
    val rows: List<ServerSyncPushRow>,
    /** 服务端有而上传文档未包含的凭证，保持服务端导出顺序。 */
    val serverOnly: List<ServerSyncSavedCredential>,
    val counts: ServerSyncPushCounts,
) {
    val canApply: Boolean get() = counts.uploadTotal > 0
}

data class ServerSyncPushApplyResult(
    val mode: ServerSyncMode,
    val added: Int,
    val updated: Int,
    val skippedConflict: Int,
    val skippedDuplicate: Int,
    val removed: Int,
    val warnings: List<String> = emptyList(),
) {
    val summaryText: String
        get() = when (mode) {
            ServerSyncMode.MERGE ->
                "推送到服务器完成：新增 $added，更新 $updated，冲突跳过 $skippedConflict，重复跳过 $skippedDuplicate。"
            ServerSyncMode.OVERWRITE ->
                "推送到服务器完成：新增 $added，更新 $updated，冲突跳过 $skippedConflict，重复跳过 $skippedDuplicate，删除服务端独有 $removed 条。"
        }
}

/** 纯规划层：与服务端预览、客户端重复预检合并为推送预览计划，不触碰网络与持久化。 */
object ServerSyncPushPlanner {
    fun makePlan(
        preparation: ServerSyncPushPreparation,
        mode: ServerSyncMode,
    ): ServerSyncPushPlan {
        val preview = preparation.serverPreview
        val rows = ArrayList<ServerSyncPushRow>(
            preview.added.size + preview.updated.size +
                preview.conflicts.size + preparation.duplicates.size,
        )
        preview.added.forEach { item ->
            rows.add(
                ServerSyncPushRow(
                    id = item.id,
                    name = item.name,
                    providerId = item.providerId,
                    keySuffix = item.keySuffix,
                    action = ServerSyncPushAction.Add,
                )
            )
        }
        preview.updated.forEach { item ->
            rows.add(
                ServerSyncPushRow(
                    id = item.id,
                    name = item.name,
                    providerId = item.providerId,
                    keySuffix = item.keySuffix,
                    action = ServerSyncPushAction.Update,
                )
            )
        }
        preview.conflicts.forEach { item ->
            rows.add(
                ServerSyncPushRow(
                    id = item.id,
                    name = item.name,
                    providerId = item.providerId,
                    keySuffix = item.keySuffix,
                    action = ServerSyncPushAction.SkipConflict(reason = item.reason),
                )
            )
        }
        preparation.duplicates.forEach { duplicate ->
            rows.add(
                ServerSyncPushRow(
                    id = duplicate.localID,
                    name = duplicate.name,
                    providerId = duplicate.providerId.rawValue,
                    keySuffix = duplicate.keySuffix,
                    action = ServerSyncPushAction.SkipDuplicate(
                        existingServerName = duplicate.existingServerName,
                    ),
                )
            )
        }

        val uploadIDs = preparation.uploadCredentialIDs.toHashSet()
        val serverOnly = preparation.serverCredentials.filter { it.id !in uploadIDs }
        val uploadTotal = preparation.uploadCredentialIDs.size
        val counts = ServerSyncPushCounts(
            added = preview.added.size,
            updated = preview.updated.size,
            skippedConflict = preview.conflicts.size,
            skippedDuplicate = preparation.duplicates.size,
            serverOnly = serverOnly.size,
            removed = if (mode == ServerSyncMode.OVERWRITE) serverOnly.size else 0,
            uploadTotal = uploadTotal,
            resultingServerTotal = if (mode == ServerSyncMode.MERGE) {
                preparation.serverCredentials.size + preview.added.size
            } else {
                uploadTotal
            },
        )
        return ServerSyncPushPlan(
            mode = mode,
            rows = rows,
            serverOnly = serverOnly,
            counts = counts,
        )
    }

    fun makeApplyResult(
        response: ServerSyncImportPreview,
        preparation: ServerSyncPushPreparation,
        mode: ServerSyncMode,
    ): ServerSyncPushApplyResult {
        val plan = makePlan(preparation, mode)
        return ServerSyncPushApplyResult(
            mode = mode,
            added = response.added.size,
            updated = response.updated.size,
            skippedConflict = response.conflicts.size,
            skippedDuplicate = preparation.duplicates.size,
            removed = if (mode == ServerSyncMode.OVERWRITE) plan.serverOnly.size else 0,
            warnings = response.warnings,
        )
    }
}

/** 覆盖服务端确认与警告文案，与 macOS `ServerSyncModel` 保持一致。 */
object ServerSyncPushCopy {
    fun overwriteWarningMessage(plan: ServerSyncPushPlan?): String {
        val current = plan ?: return ""
        if (current.counts.uploadTotal == 0) {
            return "本机没有可推送的凭证，无法覆盖服务端。"
        }
        if (current.serverOnly.isEmpty()) {
            return "将用本机的 ${current.counts.uploadTotal} 条凭证整体替换服务端凭证，服务端没有独有的凭证会被删除。此操作无法撤销。"
        }
        return "将删除服务端独有的 ${current.serverOnly.size} 条凭证，并以本机的 ${current.counts.uploadTotal} 条凭证整体替换服务端。此操作无法撤销。"
    }

    fun overwriteConfirmationMessage(plan: ServerSyncPushPlan?): String {
        val current = plan ?: return ""
        if (current.serverOnly.isEmpty()) {
            return "将用本机的 ${current.counts.uploadTotal} 条凭证整体替换服务端凭证。此操作无法撤销。"
        }
        return "将删除服务端独有的 ${current.serverOnly.size} 条凭证，并推送本机 ${current.counts.uploadTotal} 条凭证。此操作无法撤销。"
    }
}

/** 解码服务端 import 预览响应；字段缺失时按空列表处理，非法 UUID/JSON 映射为 invalidResponse。 */
object ServerSyncImportPreviewCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        isLenient = false
    }

    fun decode(data: ByteArray): ServerSyncImportPreview {
        val wire = try {
            json.decodeFromString(ImportPreviewWire.serializer(), String(data, Charsets.UTF_8))
        } catch (_: Exception) {
            throw ServerSyncFailure.InvalidResponse
        }
        val dryRun = wire.dryRun ?: throw ServerSyncFailure.InvalidResponse
        val mode = wire.mode ?: throw ServerSyncFailure.InvalidResponse
        return ServerSyncImportPreview(
            dryRun = dryRun,
            mode = mode,
            added = wire.added.orEmpty().map { it.toDomain() },
            updated = wire.updated.orEmpty().map { it.toDomain() },
            conflicts = wire.conflicts.orEmpty().map { it.toDomain() },
            warnings = wire.warnings.orEmpty(),
        )
    }

    private fun ImportItemWire.toDomain(): ServerSyncImportItem = ServerSyncImportItem(
        id = parseUuid(id),
        name = name,
        providerId = providerId,
        credentialKind = credentialKind,
        keySuffix = keySuffix,
        sortOrder = sortOrder,
        enabled = enabled,
    )

    private fun ImportConflictWire.toDomain(): ServerSyncImportConflict = ServerSyncImportConflict(
        id = parseUuid(id),
        name = name,
        providerId = providerId,
        credentialKind = credentialKind,
        keySuffix = keySuffix,
        sortOrder = sortOrder,
        enabled = enabled,
        reason = reason,
    )

    private fun parseUuid(raw: String): UUID {
        if (raw.length != 36) throw ServerSyncFailure.InvalidResponse
        val uuid = try {
            UUID.fromString(raw)
        } catch (_: Exception) {
            throw ServerSyncFailure.InvalidResponse
        }
        if (!uuid.toString().equals(raw, ignoreCase = true)) {
            throw ServerSyncFailure.InvalidResponse
        }
        return uuid
    }

    @Serializable
    private data class ImportPreviewWire(
        val dryRun: Boolean? = null,
        val mode: String? = null,
        val added: List<ImportItemWire>? = null,
        val updated: List<ImportItemWire>? = null,
        val conflicts: List<ImportConflictWire>? = null,
        val warnings: List<String>? = null,
    )

    @Serializable
    private data class ImportItemWire(
        val id: String,
        val name: String = "",
        @SerialName("providerId") val providerId: String = "",
        val credentialKind: String = "",
        val keySuffix: String = "",
        val sortOrder: Int = 0,
        val enabled: Boolean = true,
    )

    @Serializable
    private data class ImportConflictWire(
        val id: String,
        val name: String = "",
        @SerialName("providerId") val providerId: String = "",
        val credentialKind: String = "",
        val keySuffix: String = "",
        val sortOrder: Int = 0,
        val enabled: Boolean = true,
        val reason: String = "",
    )
}
