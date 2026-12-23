package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.AppError
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialMetadataConstraints
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.repository.CredentialRepository
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

interface ServerSyncRepository {
    suspend fun fetchBackup(
        address: ServerSyncAddress,
        password: String,
        username: String = "",
        onProgress: (ServerSyncProgress) -> Unit = {},
    ): Result<ServerSyncBackup>

    /** 读取本地凭证与密钥后调用 [ServerSyncPlanner]，不写入任何内容。 */
    suspend fun buildPlan(
        serverCredentials: List<ServerSyncCredential>,
        mode: ServerSyncMode,
    ): Result<ServerSyncPlan>

    /** 应用计划到凭证仓储；只写凭证与密钥，失败时回滚已完成的写入。 */
    suspend fun apply(plan: ServerSyncPlan): Result<ServerSyncApplyResult>

    /**
     * 读取本机凭证（当前渲染顺序：用户排序优先，其余按仓储顺序）与密钥，
     * 供推送编码与重复预检；不写入任何内容。
     */
    suspend fun loadLocalCredentialsForPush(): Result<List<ServerSyncLocalCredential>>

    /** 登录、拉取服务端导出包、剔除重复项并生成上传文档与 dryRun 预览。 */
    suspend fun preparePush(
        address: ServerSyncAddress,
        password: String,
        localCredentials: List<ServerSyncLocalCredential>,
        username: String = "",
        onProgress: (ServerSyncProgress) -> Unit = {},
    ): Result<ServerSyncPushPreparation>

    /** 把与 dryRun 相同的上传文档按指定模式应用到服务端。 */
    suspend fun applyPush(
        preparation: ServerSyncPushPreparation,
        mode: ServerSyncMode,
    ): Result<ServerSyncImportPreview>
}

/**
 * 应用服务器同步计划：只通过 [CredentialRepository] 写入凭证与密钥
 * （密钥经 Keystore-backed SecretStore 落盘），不触碰任何设置/偏好。
 *
 * 事务补偿模式与 `TransferRepositoryImpl` 一致：
 * 1. 先全量校验计划与读取本地原始凭证/密钥（此阶段失败不写入任何东西）；
 * 2. 逐条 save/delete，并记录新增 ID 与更新/删除前的原始凭证+密钥；
 * 3. 任一步失败按逆序恢复，尽力回滚已完成的写入。
 */
class ServerSyncRepositoryImpl(
    private val fetcher: ServerSyncBackupFetcher,
    private val credentialRepository: CredentialRepository,
    /** 当前渲染顺序的凭证 ID 列表（如首页/凭证页持久化排序）；缺失项按仓储顺序补齐。 */
    private val credentialOrderProvider: suspend () -> List<String> = { emptyList() },
    private val pusher: ServerSyncBackupPusher? = null,
    /**
     * 本地凭证删除入口；生产接入统一的 CredentialDeletionUseCase，使排序/阈值覆盖等
     * 附属状态与本地删除保持一致。默认仅删除仓库记录（供独立单元测试使用）。
     */
    private val deleteCredential: suspend (UUID) -> Unit = { credentialRepository.delete(it) },
) : ServerSyncRepository {

    override suspend fun fetchBackup(
        address: ServerSyncAddress,
        password: String,
        username: String,
        onProgress: (ServerSyncProgress) -> Unit,
    ): Result<ServerSyncBackup> = fetcher.fetchBackup(address, password, username, onProgress)

    override suspend fun loadLocalCredentialsForPush(): Result<List<ServerSyncLocalCredential>> = try {
        val local = credentialRepository.observeCredentials().first()
        val orderIds = runCatching { credentialOrderProvider() }.getOrElse { emptyList() }
        val ordered = orderCredentials(local, orderIds)
        val credentials = ordered.map { credential ->
            val secret = try {
                credentialRepository.readSecret(credential.id)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                null
            }
            ServerSyncLocalCredential(credential = credential, secret = secret)
        }
        Result.success(credentials)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (cause: Throwable) {
        Result.failure(AppError.Storage("failed to read local credentials", cause))
    }

    override suspend fun preparePush(
        address: ServerSyncAddress,
        password: String,
        localCredentials: List<ServerSyncLocalCredential>,
        username: String,
        onProgress: (ServerSyncProgress) -> Unit,
    ): Result<ServerSyncPushPreparation> {
        val target = pusherOrNull()
            ?: return Result.failure(AppError.Storage("server push is not configured"))
        return target.preparePush(address, password, localCredentials, username, onProgress)
    }

    override suspend fun applyPush(
        preparation: ServerSyncPushPreparation,
        mode: ServerSyncMode,
    ): Result<ServerSyncImportPreview> {
        val target = pusherOrNull()
            ?: return Result.failure(AppError.Storage("server push is not configured"))
        return target.applyPush(preparation, mode)
    }

    private fun pusherOrNull(): ServerSyncBackupPusher? =
        pusher ?: fetcher as? ServerSyncBackupPusher

    /** 与首页/凭证页同一套排序规则：已保存顺序优先，其余保持仓储顺序。 */
    private fun orderCredentials(
        credentials: List<Credential>,
        orderIds: List<String>,
    ): List<Credential> {
        if (orderIds.isEmpty()) return credentials
        val byId = credentials.associateBy { it.id.toString() }
        val ordered = orderIds.asSequence().distinct().mapNotNull(byId::get).toList()
        val orderedIds = ordered.mapTo(HashSet()) { it.id.toString() }
        val remainder = credentials.filter { it.id.toString() !in orderedIds }
        return ordered + remainder
    }

    override suspend fun buildPlan(
        serverCredentials: List<ServerSyncCredential>,
        mode: ServerSyncMode,
    ): Result<ServerSyncPlan> = try {
        val local = credentialRepository.observeCredentials().first()
        val secrets = HashMap<UUID, CredentialSecret?>()
        for (credential in local) {
            secrets[credential.id] = readSecretOrNull(credential.id)
        }
        Result.success(
            ServerSyncPlanner.makePlan(local, serverCredentials, mode) { id -> secrets[id] }
        )
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (cause: Throwable) {
        Result.failure(AppError.Storage("failed to read local credentials", cause))
    }

    override suspend fun apply(plan: ServerSyncPlan): Result<ServerSyncApplyResult> = try {
        Result.success(applyInternal(plan))
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (cause: Throwable) {
        Result.failure(cause)
    }

    private suspend fun applyInternal(plan: ServerSyncPlan): ServerSyncApplyResult {
        val existing = try {
            credentialRepository.observeCredentials().first()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (cause: Throwable) {
            throw AppError.Storage("failed to read existing credentials", cause)
        }
        val existingById = existing.associateBy { it.id }

        val appliedItems = when (plan.mode) {
            ServerSyncMode.MERGE -> plan.items.filter { it.action.appliesToLocalStore }
            ServerSyncMode.OVERWRITE -> {
                if (plan.items.any { !it.action.appliesToLocalStore }) throw invalidPlan()
                plan.items
            }
        }

        // 先全量校验：任何一项不合法都在写入前失败。
        val seenIds = HashSet<UUID>()
        val prepared = ArrayList<PreparedSave>(appliedItems.size)
        for (item in appliedItems) {
            val server = item.serverCredential
            if (!seenIds.add(server.id)) throw invalidPlan()
            val name = server.name.trim()
            if (name.isEmpty()) throw invalidPlan()
            val secret = server.toSecret() ?: throw invalidPlan()
            if (secret.kind != server.credentialKind) throw invalidPlan()
            server.metadata[CredentialMetadataKey.WebsiteURL]?.let { websiteURL ->
                if (!CredentialMetadataConstraints.isWebsiteURLWithinLimits(websiteURL)) {
                    throw invalidPlan()
                }
            }

            val existingLocal = existingById[server.id]
            when (plan.mode) {
                ServerSyncMode.MERGE -> when (item.action) {
                    is ServerSyncAction.Update -> {
                        if (existingLocal == null) throw invalidPlan()
                        // 同 UUID 异供应商属于冲突，合并路径绝不覆盖。
                        if (existingLocal.providerId != server.providerId) throw invalidPlan()
                    }
                    is ServerSyncAction.Add -> {
                        if (existingLocal != null) throw invalidPlan()
                    }
                    else -> throw invalidPlan()
                }
                ServerSyncMode.OVERWRITE -> {
                    if (item.action !is ServerSyncAction.Add && item.action !is ServerSyncAction.Update) {
                        throw invalidPlan()
                    }
                }
            }
            prepared.add(
                PreparedSave(
                    serverCredential = server,
                    normalizedName = name,
                    secret = secret,
                    existingLocal = existingLocal,
                    action = item.action,
                )
            )
        }

        val planItemIds = plan.items.mapTo(HashSet()) { it.serverCredential.id }
        val localOnlyIds = HashSet<UUID>()
        for (localCredential in plan.localOnly) {
            if (!localOnlyIds.add(localCredential.id) || localCredential.id in planItemIds) {
                throw invalidPlan()
            }
        }

        val saves = ArrayList<PreparedSaveTarget>(prepared.size)
        var nextAppendSortOrder = (existing.maxOfOrNull { it.sortOrder } ?: -1) + 1
        prepared.forEachIndexed { index, item ->
            val sortOrder = when {
                plan.mode == ServerSyncMode.OVERWRITE -> index
                item.action is ServerSyncAction.Add -> nextAppendSortOrder++
                else -> item.existingLocal!!.sortOrder
            }
            val target = item.serverCredential.toCredential(
                nameOverride = item.normalizedName,
                sortOrderOverride = sortOrder,
            )
            val originalSecret = item.existingLocal?.let { readOriginalSecret(it.id) }
            saves.add(
                PreparedSaveTarget(
                    target = target,
                    secret = item.secret,
                    original = item.existingLocal,
                    originalSecret = originalSecret,
                )
            )
        }

        val deletions = if (plan.mode == ServerSyncMode.OVERWRITE) {
            plan.localOnly.map { localCredential ->
                val current = existingById[localCredential.id] ?: localCredential
                val originalSecret = existingById[localCredential.id]?.let { readOriginalSecret(it.id) }
                PreparedDelete(original = current, originalSecret = originalSecret)
            }
        } else {
            emptyList()
        }

        val rollbackOps = ArrayList<RollbackOp>(saves.size + deletions.size)
        try {
            for (save in saves) {
                if (save.original != null) {
                    rollbackOps.add(RollbackOp.Restore(save.original, save.originalSecret))
                } else {
                    rollbackOps.add(RollbackOp.DeleteNew(save.target.id))
                }
                credentialRepository.save(save.target, save.secret)
            }
            for (deletion in deletions) {
                rollbackOps.add(RollbackOp.Restore(deletion.original, deletion.originalSecret))
                deleteCredential(deletion.original.id)
            }
        } catch (cause: Throwable) {
            withContext(NonCancellable) { rollback(rollbackOps) }
            if (cause is CancellationException) throw cause
            if (cause is AppError) throw cause
            throw AppError.Storage("server sync apply failed; changes were rolled back", cause)
        }

        val addedCount = appliedItems.count { it.action is ServerSyncAction.Add }
        val updatedCount = appliedItems.count { it.action is ServerSyncAction.Update }
        val skippedCount = if (plan.mode == ServerSyncMode.MERGE) {
            plan.items.count {
                it.action is ServerSyncAction.SkipConflict || it.action is ServerSyncAction.SkipDuplicate
            }
        } else {
            0
        }
        val removedCount = if (plan.mode == ServerSyncMode.OVERWRITE) plan.localOnly.size else 0
        return ServerSyncApplyResult(
            added = addedCount,
            updated = updatedCount,
            skipped = skippedCount,
            removed = removedCount,
        )
    }

    private suspend fun readSecretOrNull(id: UUID): CredentialSecret? = try {
        credentialRepository.readSecret(id)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Throwable) {
        null
    }

    private suspend fun readOriginalSecret(id: UUID): CredentialSecret? = try {
        credentialRepository.readSecret(id)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (cause: Throwable) {
        throw AppError.Storage("failed to read existing credential secret", cause)
    }

    /** 尽力补偿：逆序删除新增项、恢复被覆盖或被删除的原始凭证与密钥。 */
    private suspend fun rollback(ops: List<RollbackOp>) {
        for (op in ops.asReversed()) {
            runCatching {
                when (op) {
                    is RollbackOp.DeleteNew -> credentialRepository.delete(op.id)
                    is RollbackOp.Restore ->
                        if (op.secret != null) {
                            credentialRepository.save(op.credential, op.secret)
                        } else {
                            credentialRepository.delete(op.credential.id)
                        }
                }
            }.onFailure { failure ->
                // 非致命：只记录失败类型，避免任何凭证材料进入日志。
                println("MyToken: server sync rollback failed (${failure.javaClass.simpleName})")
            }
        }
    }

    private fun invalidPlan(): AppError = AppError.Storage("invalid server sync plan")

    private data class PreparedSave(
        val serverCredential: ServerSyncCredential,
        val normalizedName: String,
        val secret: CredentialSecret,
        val existingLocal: Credential?,
        val action: ServerSyncAction,
    )

    private data class PreparedSaveTarget(
        val target: Credential,
        val secret: CredentialSecret,
        val original: Credential?,
        val originalSecret: CredentialSecret?,
    )

    private data class PreparedDelete(
        val original: Credential,
        val originalSecret: CredentialSecret?,
    )

    private sealed interface RollbackOp {
        data class DeleteNew(val id: UUID) : RollbackOp
        data class Restore(val credential: Credential, val secret: CredentialSecret?) : RollbackOp
    }
}
