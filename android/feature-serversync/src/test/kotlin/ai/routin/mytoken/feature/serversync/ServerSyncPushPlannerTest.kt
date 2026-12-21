package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.ProviderId
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerSyncPushPlannerTest {
    private val updatedId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val conflictId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val duplicateLocalId = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val addedId = UUID.fromString("44444444-4444-4444-8444-444444444444")
    private val duplicateSourceId = UUID.fromString("55555555-5555-4555-8555-555555555555")
    private val serverOnlyId = UUID.fromString("66666666-6666-4666-8666-666666666666")

    private fun preparation(
        uploadCredentialIDs: List<UUID> = listOf(updatedId, conflictId, addedId),
        duplicates: List<ServerSyncPushDuplicate> = listOf(
            ServerSyncPushDuplicate(
                localID = duplicateLocalId,
                name = "本机重复",
                providerId = ProviderId.Glm,
                keySuffix = "cret",
                existingServerID = duplicateSourceId,
                existingServerName = "服务端已有",
            )
        ),
        conflicts: List<ServerSyncImportConflict> = listOf(
            ServerSyncImportConflict(
                id = conflictId,
                name = "本机冲突",
                providerId = "deepseek",
                credentialKind = "apiKey",
                keySuffix = "cret",
                sortOrder = 1,
                enabled = true,
                reason = "existing credential uses provider glm",
            )
        ),
        warnings: List<String> = listOf("ignored metadata keys"),
    ): ServerSyncPushPreparation = ServerSyncPushPreparation(
        address = ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
        serverCredentials = listOf(
            ServerSyncSavedCredential(updatedId, "服务端旧名", "deepseek", "apiKey", "cret"),
            ServerSyncSavedCredential(conflictId, "服务端冲突", "glm", "apiKey", "cret"),
            ServerSyncSavedCredential(duplicateSourceId, "服务端已有", "glm", "apiKey", "cret"),
            ServerSyncSavedCredential(serverOnlyId, "服务端独有", "deepseek", "apiKey", "cret"),
        ),
        duplicates = duplicates,
        uploadCredentialIDs = uploadCredentialIDs,
        serverPreview = ServerSyncImportPreview(
            dryRun = true,
            mode = "merge",
            added = listOf(
                ServerSyncImportItem(
                    id = addedId,
                    name = "本机新增",
                    providerId = "opencode",
                    credentialKind = "bearerAPIKey",
                    keySuffix = "cret",
                    sortOrder = 2,
                    enabled = true,
                )
            ),
            updated = listOf(
                ServerSyncImportItem(
                    id = updatedId,
                    name = "本机更新",
                    providerId = "deepseek",
                    credentialKind = "apiKey",
                    keySuffix = "cret",
                    sortOrder = 0,
                    enabled = true,
                )
            ),
            conflicts = conflicts,
            warnings = warnings,
        ),
        uploadDocumentData = "{}".toByteArray(),
        sessionCookie = ServerSyncFixtures.SESSION_TOKEN,
    )

    @Test
    fun `merge plan merges server preview and client duplicates with preserved server only list`() {
        val plan = ServerSyncPushPlanner.makePlan(preparation(), ServerSyncMode.MERGE)
        assertEquals(ServerSyncMode.MERGE, plan.mode)
        assertEquals(1, plan.counts.added)
        assertEquals(1, plan.counts.updated)
        assertEquals(1, plan.counts.skippedConflict)
        assertEquals(1, plan.counts.skippedDuplicate)
        assertEquals(2, plan.counts.serverOnly)
        assertEquals(0, plan.counts.removed)
        assertEquals(3, plan.counts.uploadTotal)
        assertEquals(5, plan.counts.resultingServerTotal)
        assertTrue(plan.canApply)
        assertEquals(listOf(duplicateSourceId, serverOnlyId), plan.serverOnly.map { it.id })
        assertEquals(listOf("服务端已有", "服务端独有"), plan.serverOnly.map { it.name })

        assertEquals(
            listOf("本机新增", "本机更新", "本机冲突", "本机重复"),
            plan.rows.map { it.name },
        )
        assertEquals(
            listOf("新增", "更新", "冲突跳过", "重复跳过"),
            plan.rows.map { it.action.title },
        )
        assertEquals("opencode", plan.rows[0].providerId)
        assertEquals("cret", plan.rows[0].keySuffix)
        assertNull(plan.rows[0].reason)
        assertNull(plan.rows[1].reason)
        assertEquals(
            "服务端已有同 ID 但供应商不同的凭证（existing credential uses provider glm），增量合并时跳过",
            plan.rows[2].reason,
        )
        assertEquals("服务端已有同密钥凭证「服务端已有」", plan.rows[3].reason)
        assertEquals("glm", plan.rows[3].providerId)
    }

    @Test
    fun `conflict without reason uses generic skip explanation`() {
        val plan = ServerSyncPushPlanner.makePlan(
            preparation(
                conflicts = listOf(
                    ServerSyncImportConflict(
                        id = conflictId,
                        name = "本机冲突",
                        providerId = "deepseek",
                        credentialKind = "apiKey",
                        keySuffix = "",
                        sortOrder = 1,
                        enabled = true,
                        reason = "",
                    )
                )
            ),
            ServerSyncMode.MERGE,
        )
        assertEquals(
            "服务端已有同 ID 但供应商不同的凭证，增量合并时跳过",
            plan.rows.first { it.id == conflictId }.reason,
        )
    }

    @Test
    fun `overwrite plan reports server only credentials as removed and replaces total`() {
        val plan = ServerSyncPushPlanner.makePlan(preparation(), ServerSyncMode.OVERWRITE)
        assertEquals(ServerSyncMode.OVERWRITE, plan.mode)
        assertEquals(2, plan.counts.serverOnly)
        assertEquals(2, plan.counts.removed)
        assertEquals(3, plan.counts.uploadTotal)
        assertEquals(3, plan.counts.resultingServerTotal)
        assertEquals(listOf(duplicateSourceId, serverOnlyId), plan.serverOnly.map { it.id })
        assertTrue(plan.canApply)
    }

    @Test
    fun `all duplicates plan cannot apply and only shows duplicate rows`() {
        val prep = ServerSyncPushPreparation(
            address = ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
            serverCredentials = listOf(
                ServerSyncSavedCredential(duplicateSourceId, "服务端已有", "glm", "apiKey", "cret")
            ),
            duplicates = listOf(
                ServerSyncPushDuplicate(
                    localID = duplicateLocalId,
                    name = "本机重复",
                    providerId = ProviderId.Glm,
                    keySuffix = "cret",
                    existingServerID = duplicateSourceId,
                    existingServerName = "服务端已有",
                )
            ),
            uploadCredentialIDs = emptyList(),
            serverPreview = ServerSyncImportPreview(dryRun = true, mode = "merge"),
            uploadDocumentData = ByteArray(0),
            sessionCookie = ServerSyncFixtures.SESSION_TOKEN,
        )
        val plan = ServerSyncPushPlanner.makePlan(prep, ServerSyncMode.MERGE)
        assertFalse(plan.canApply)
        assertEquals(1, plan.rows.size)
        assertEquals("重复跳过", plan.rows.single().action.title)
        assertEquals(1, plan.counts.skippedDuplicate)
        assertEquals(0, plan.counts.uploadTotal)
        assertEquals(listOf(duplicateSourceId), plan.serverOnly.map { it.id })
    }

    @Test
    fun `apply result summary includes server counts and overwrite removal`() {
        val prep = preparation()
        val response = ServerSyncImportPreview(
            dryRun = false,
            mode = "merge",
            added = listOf(
                ServerSyncImportItem(addedId, "本机新增", "opencode", "bearerAPIKey", "cret", 0, true)
            ),
            warnings = listOf("metadata warning"),
        )
        val mergeResult = ServerSyncPushPlanner.makeApplyResult(response, prep, ServerSyncMode.MERGE)
        assertEquals(ServerSyncMode.MERGE, mergeResult.mode)
        assertEquals(1, mergeResult.added)
        assertEquals(0, mergeResult.updated)
        assertEquals(0, mergeResult.skippedConflict)
        assertEquals(1, mergeResult.skippedDuplicate)
        assertEquals(0, mergeResult.removed)
        assertEquals(listOf("metadata warning"), mergeResult.warnings)
        assertEquals(
            "推送到服务器完成：新增 1，更新 0，冲突跳过 0，重复跳过 1。",
            mergeResult.summaryText,
        )

        val overwriteResult = ServerSyncPushPlanner.makeApplyResult(
            response.copy(mode = "overwrite"),
            prep,
            ServerSyncMode.OVERWRITE,
        )
        assertEquals(2, overwriteResult.removed)
        assertEquals(
            "推送到服务器完成：新增 1，更新 0，冲突跳过 0，重复跳过 1，删除服务端独有 2 条。",
            overwriteResult.summaryText,
        )
    }

    @Test
    fun `overwrite copy reflects upload total and server only counts`() {
        val plan = ServerSyncPushPlanner.makePlan(preparation(), ServerSyncMode.OVERWRITE)
        assertEquals(
            "将删除服务端独有的 2 条凭证，并以本机的 3 条凭证整体替换服务端。此操作无法撤销。",
            ServerSyncPushCopy.overwriteWarningMessage(plan),
        )
        assertEquals(
            "将删除服务端独有的 2 条凭证，并推送本机 3 条凭证。此操作无法撤销。",
            ServerSyncPushCopy.overwriteConfirmationMessage(plan),
        )

        val noServerOnly = ServerSyncPushPreparation(
            address = ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
            serverCredentials = emptyList(),
            duplicates = emptyList(),
            uploadCredentialIDs = listOf(addedId),
            serverPreview = ServerSyncImportPreview(dryRun = true, mode = "merge"),
            uploadDocumentData = ByteArray(0),
            sessionCookie = ServerSyncFixtures.SESSION_TOKEN,
        )
        val noServerOnlyPlan = ServerSyncPushPlanner.makePlan(noServerOnly, ServerSyncMode.OVERWRITE)
        assertEquals(
            "将用本机的 1 条凭证整体替换服务端凭证，服务端没有独有的凭证会被删除。此操作无法撤销。",
            ServerSyncPushCopy.overwriteWarningMessage(noServerOnlyPlan),
        )
        assertEquals(
            "将用本机的 1 条凭证整体替换服务端凭证。此操作无法撤销。",
            ServerSyncPushCopy.overwriteConfirmationMessage(noServerOnlyPlan),
        )

        val emptyUpload = ServerSyncPushPreparation(
            address = ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS),
            serverCredentials = emptyList(),
            duplicates = emptyList(),
            uploadCredentialIDs = emptyList(),
            serverPreview = ServerSyncImportPreview(dryRun = true, mode = "merge"),
            uploadDocumentData = ByteArray(0),
            sessionCookie = ServerSyncFixtures.SESSION_TOKEN,
        )
        val emptyPlan = ServerSyncPushPlanner.makePlan(emptyUpload, ServerSyncMode.OVERWRITE)
        assertEquals(
            "本机没有可推送的凭证，无法覆盖服务端。",
            ServerSyncPushCopy.overwriteWarningMessage(emptyPlan),
        )
        assertEquals("", ServerSyncPushCopy.overwriteWarningMessage(null))
        assertEquals("", ServerSyncPushCopy.overwriteConfirmationMessage(null))
    }
}
