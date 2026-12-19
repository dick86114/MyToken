package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialSecret
import java.util.UUID

/**
 * 纯规划层：只基于本地凭证、本地密钥读取闭包和服务端导出凭证计算同步计划，
 * 不读写持久化，也不把任何密钥拼接进动作/原因描述文本。
 *
 * 规则与 macOS `ServerSyncPlanner` 一致：
 * - 本地与服务端都按 sortOrder 稳定排序（相同值保持传入相对顺序）；
 * - merge：同 UUID 同 provider 更新（保留本地排序位置）；同 UUID 异 provider 冲突跳过；
 *   本地不同 UUID 同 provider 且密钥相等（非空）重复跳过；本地独有保留；
 *   新增凭证按服务端服务端 sortOrder 追加到本地顺序末尾；
 * - overwrite：按服务端顺序全量替换，本地独有全部列入 [ServerSyncPlan.localOnly] 待删除。
 */
object ServerSyncPlanner {
    fun makePlan(
        local: List<Credential>,
        serverCredentials: List<ServerSyncCredential>,
        mode: ServerSyncMode,
        localSecretReader: (UUID) -> CredentialSecret? = { null },
    ): ServerSyncPlan {
        val orderedLocal = stableOrderedLocal(local)
        val orderedServer = stableOrderedServer(serverCredentials)

        val localById = LinkedHashMap<UUID, Credential>()
        for (credential in orderedLocal) {
            if (credential.id !in localById) {
                localById[credential.id] = credential
            }
        }
        val serverIds = orderedServer.mapTo(HashSet()) { it.id }
        val localOnly = orderedLocal.filter { it.id !in serverIds }

        val secretCache = HashMap<UUID, CredentialSecret?>()
        fun localSecret(id: UUID): CredentialSecret? =
            secretCache.getOrPut(id) { localSecretReader(id) }

        return when (mode) {
            ServerSyncMode.MERGE -> {
                val items = ArrayList<ServerSyncPlanItem>(orderedServer.size)
                val addedIds = ArrayList<UUID>()
                var added = 0
                var updated = 0
                var skippedConflict = 0
                var skippedDuplicate = 0

                for (credential in orderedServer) {
                    val action: ServerSyncAction
                    val existing = localById[credential.id]
                    if (existing != null) {
                        if (existing.providerId == credential.providerId) {
                            action = ServerSyncAction.Update
                            updated += 1
                        } else {
                            action = ServerSyncAction.SkipConflict(
                                localName = existing.name,
                                localProviderId = existing.providerId,
                            )
                            skippedConflict += 1
                        }
                    } else {
                        val duplicate = orderedLocal.firstOrNull { candidate ->
                            candidate.id != credential.id &&
                                candidate.providerId == credential.providerId &&
                                secretsMatch(localSecret(candidate.id), credential)
                        }
                        if (duplicate != null) {
                            action = ServerSyncAction.SkipDuplicate(existingName = duplicate.name)
                            skippedDuplicate += 1
                        } else {
                            action = ServerSyncAction.Add
                            added += 1
                            addedIds.add(credential.id)
                        }
                    }
                    items.add(ServerSyncPlanItem(serverCredential = credential, action = action))
                }

                val finalOrder = orderedLocal.map { it.id } + addedIds
                ServerSyncPlan(
                    mode = ServerSyncMode.MERGE,
                    items = items,
                    localOnly = localOnly,
                    finalOrder = finalOrder,
                    finalCounts = ServerSyncFinalCounts(
                        added = added,
                        updated = updated,
                        skippedConflict = skippedConflict,
                        skippedDuplicate = skippedDuplicate,
                        localOnly = localOnly.size,
                        removed = 0,
                        resultingTotal = finalOrder.size,
                    ),
                )
            }

            ServerSyncMode.OVERWRITE -> {
                val items = orderedServer.map { credential ->
                    val action: ServerSyncAction = if (credential.id in localById) {
                        ServerSyncAction.Update
                    } else {
                        ServerSyncAction.Add
                    }
                    ServerSyncPlanItem(serverCredential = credential, action = action)
                }
                val finalOrder = orderedServer.map { it.id }
                ServerSyncPlan(
                    mode = ServerSyncMode.OVERWRITE,
                    items = items,
                    localOnly = localOnly,
                    finalOrder = finalOrder,
                    finalCounts = ServerSyncFinalCounts(
                        added = items.count { it.action is ServerSyncAction.Add },
                        updated = items.count { it.action is ServerSyncAction.Update },
                        skippedConflict = 0,
                        skippedDuplicate = 0,
                        localOnly = localOnly.size,
                        removed = localOnly.size,
                        resultingTotal = finalOrder.size,
                    ),
                )
            }
        }
    }

    private fun stableOrderedLocal(local: List<Credential>): List<Credential> =
        local.withIndex()
            .sortedWith(compareBy({ it.value.sortOrder }, { it.index }))
            .map { it.value }

    private fun stableOrderedServer(
        serverCredentials: List<ServerSyncCredential>,
    ): List<ServerSyncCredential> =
        serverCredentials.withIndex()
            .sortedWith(compareBy({ it.value.sortOrder }, { it.index }))
            .map { it.value }

    /** 同 provider 且密钥相等（非空）视为重复；无法映射的服务端密钥不算重复。 */
    private fun secretsMatch(
        localSecret: CredentialSecret?,
        serverCredential: ServerSyncCredential,
    ): Boolean {
        if (localSecret == null) return false
        if (serverCredential.toSecret() == null) return false
        val localRaw = when (localSecret) {
            is CredentialSecret.BearerToken -> localSecret.token
            is CredentialSecret.ApiKey -> localSecret.key
            is CredentialSecret.AccessKeyPair -> localSecret.secretAccessKey
        }
        if (localRaw.isEmpty() || serverCredential.secret.isEmpty()) return false
        return localRaw == serverCredential.secret
    }
}
