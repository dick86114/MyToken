package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerSyncPlannerTest {

    @Test
    fun `merge updates same uuid same provider and adds new in local order`() {
        val updateId = UUID.randomUUID()
        val localOnlyId = UUID.randomUUID()
        val addId = UUID.randomUUID()
        val local = listOf(
            ServerSyncFixtures.localCredential(
                id = updateId,
                name = "本地主力",
                sortOrder = 0,
                providerId = ProviderId.DeepSeek,
            ),
            ServerSyncFixtures.localCredential(
                id = localOnlyId,
                name = "本地独有",
                sortOrder = 1,
                providerId = ProviderId.Glm,
            ),
        )
        val server = listOf(
            ServerSyncFixtures.credential(
                id = updateId,
                name = "服务端主力",
                secret = "server-secret-a",
                sortOrder = 0,
                isEnabled = false,
                providerId = ProviderId.DeepSeek,
            ),
            ServerSyncFixtures.credential(
                id = addId,
                name = "服务端设计",
                secret = "server-secret-c",
                sortOrder = 1,
                providerId = ProviderId.OpenDesign,
                credentialKind = ai.routin.mytoken.domain.model.CredentialKind.BearerApiKey,
                metadata = mapOf(ai.routin.mytoken.domain.model.CredentialMetadataKey.WorkspaceID to "ws-1"),
            ),
        )

        val plan = ServerSyncPlanner.makePlan(
            local = local,
            serverCredentials = server,
            mode = ServerSyncMode.MERGE,
            localSecretReader = { id ->
                if (id == updateId) CredentialSecret.ApiKey("local-secret-a") else CredentialSecret.ApiKey("local-secret-b")
            },
        )

        assertEquals(ServerSyncMode.MERGE, plan.mode)
        assertEquals(listOf(updateId, addId), plan.items.map { it.id })
        assertEquals(
            listOf(ServerSyncAction.Update, ServerSyncAction.Add),
            plan.items.map { it.action },
        )
        assertEquals("服务端主力", plan.items[0].serverCredential.name)
        assertFalse(plan.items[0].serverCredential.isEnabled)
        assertEquals("ws-1", plan.items[1].serverCredential.metadata[ai.routin.mytoken.domain.model.CredentialMetadataKey.WorkspaceID])
        assertEquals(listOf(localOnlyId), plan.localOnly.map { it.id })
        assertEquals(listOf(updateId, localOnlyId, addId), plan.finalOrder)
        assertEquals(
            ServerSyncFinalCounts(
                added = 1,
                updated = 1,
                skippedConflict = 0,
                skippedDuplicate = 0,
                localOnly = 1,
                removed = 0,
                resultingTotal = 3,
            ),
            plan.finalCounts,
        )
        assertNull(plan.items[0].reason)
        assertNull(plan.items[0].skipReason)
    }

    @Test
    fun `merge orders server items by sortOrder stable and appends added at end`() {
        val firstLocalId = UUID.randomUUID()
        val updatedId = UUID.randomUUID()
        val localOnlyId = UUID.randomUUID()
        val serverFirstId = UUID.randomUUID()
        val serverSecondId = UUID.randomUUID()
        val local = listOf(
            ServerSyncFixtures.localCredential(id = firstLocalId, name = "本地一", sortOrder = 0),
            ServerSyncFixtures.localCredential(id = updatedId, name = "本地二", sortOrder = 1),
            ServerSyncFixtures.localCredential(id = localOnlyId, name = "本地三", sortOrder = 2),
        )
        // Passed out of order to verify stable sortOrder ordering.
        val server = listOf(
            ServerSyncFixtures.credential(id = serverSecondId, name = "服务端新增二", secret = "s2", sortOrder = 2),
            ServerSyncFixtures.credential(
                id = updatedId,
                name = "服务端更新",
                secret = "s3",
                sortOrder = 0,
                providerId = ProviderId.DeepSeek,
            ),
            ServerSyncFixtures.credential(id = serverFirstId, name = "服务端新增一", secret = "s1", sortOrder = 1),
        )

        val plan = ServerSyncPlanner.makePlan(local, server, ServerSyncMode.MERGE)

        assertEquals(listOf(updatedId, serverFirstId, serverSecondId), plan.items.map { it.id })
        assertEquals(
            listOf(ServerSyncAction.Update, ServerSyncAction.Add, ServerSyncAction.Add),
            plan.items.map { it.action },
        )
        assertEquals(
            listOf(firstLocalId, updatedId, localOnlyId, serverFirstId, serverSecondId),
            plan.finalOrder,
        )
        assertEquals(listOf(firstLocalId, localOnlyId), plan.localOnly.map { it.id })
        assertEquals(2, plan.finalCounts.localOnly)
        assertEquals(2, plan.finalCounts.added)
        assertEquals(1, plan.finalCounts.updated)
        assertEquals(5, plan.finalCounts.resultingTotal)
    }

    @Test
    fun `merge skips same uuid different provider with local name and provider reason`() {
        val id = UUID.randomUUID()
        val local = listOf(
            ServerSyncFixtures.localCredential(
                id = id,
                name = "本地 DeepSeek",
                sortOrder = 0,
                isEnabled = true,
                providerId = ProviderId.DeepSeek,
            )
        )
        val server = listOf(
            ServerSyncFixtures.credential(
                id = id,
                name = "服务端 GLM",
                secret = "shared-secret",
                sortOrder = 0,
                isEnabled = false,
                providerId = ProviderId.Glm,
            )
        )
        val plan = ServerSyncPlanner.makePlan(
            local = local,
            serverCredentials = server,
            mode = ServerSyncMode.MERGE,
            localSecretReader = { CredentialSecret.ApiKey("shared-secret") },
        )

        assertEquals(1, plan.items.size)
        assertEquals(
            ServerSyncAction.SkipConflict(localName = "本地 DeepSeek", localProviderId = ProviderId.DeepSeek),
            plan.items.single().action,
        )
        val reason = plan.items.single().skipReason
        assertTrue(reason!!.contains("DeepSeek"))
        assertTrue(reason.contains("本地 DeepSeek"))
        assertTrue(reason.contains("不会覆盖"))
        assertFalse(reason.contains("shared-secret"))
        assertEquals(listOf(id), plan.finalOrder)
        assertTrue(plan.localOnly.isEmpty())
        assertEquals(
            ServerSyncFinalCounts(
                added = 0,
                updated = 0,
                skippedConflict = 1,
                skippedDuplicate = 0,
                localOnly = 0,
                removed = 0,
                resultingTotal = 1,
            ),
            plan.finalCounts,
        )
    }

    @Test
    fun `merge skips duplicate same provider same secret different uuid`() {
        val localId = UUID.randomUUID()
        val duplicateServerId = UUID.randomUUID()
        val distinctServerId = UUID.randomUUID()
        val local = listOf(
            ServerSyncFixtures.localCredential(
                id = localId,
                name = "本地 GLM",
                sortOrder = 0,
                providerId = ProviderId.Glm,
            )
        )
        val server = listOf(
            ServerSyncFixtures.credential(
                id = duplicateServerId,
                name = "服务端重复",
                secret = "glm-same-secret",
                sortOrder = 0,
                providerId = ProviderId.Glm,
            ),
            ServerSyncFixtures.credential(
                id = distinctServerId,
                name = "服务端新账号",
                secret = "glm-other-secret",
                sortOrder = 1,
                providerId = ProviderId.Glm,
            ),
        )
        val plan = ServerSyncPlanner.makePlan(
            local = local,
            serverCredentials = server,
            mode = ServerSyncMode.MERGE,
            localSecretReader = { if (it == localId) CredentialSecret.ApiKey("glm-same-secret") else null },
        )

        assertEquals(listOf(duplicateServerId, distinctServerId), plan.items.map { it.id })
        assertEquals(
            listOf(
                ServerSyncAction.SkipDuplicate(existingName = "本地 GLM"),
                ServerSyncAction.Add,
            ),
            plan.items.map { it.action },
        )
        val reason = plan.items.first().skipReason
        assertTrue(reason!!.contains("本地已有同供应商同密钥的「本地 GLM」"))
        assertFalse(reason.contains("glm-same-secret"))
        assertEquals(listOf(localId, distinctServerId), plan.finalOrder)
        assertEquals(listOf(localId), plan.localOnly.map { it.id })
        assertEquals(1, plan.finalCounts.added)
        assertEquals(0, plan.finalCounts.updated)
        assertEquals(1, plan.finalCounts.skippedDuplicate)
        assertEquals(0, plan.finalCounts.skippedConflict)
        assertEquals(2, plan.finalCounts.resultingTotal)
    }

    @Test
    fun `merge treats missing or different local secret as add`() {
        val localId = UUID.randomUUID()
        val withSecretServer = ServerSyncFixtures.credential(
            name = "服务端一",
            secret = "secret-1",
            sortOrder = 0,
            providerId = ProviderId.Glm,
        )
        val withoutSecretServer = ServerSyncFixtures.credential(
            name = "服务端二",
            secret = "secret-2",
            sortOrder = 1,
            providerId = ProviderId.CommandCode,
            credentialKind = ai.routin.mytoken.domain.model.CredentialKind.BearerApiKey,
        )
        val local = listOf(
            ServerSyncFixtures.localCredential(
                id = localId,
                name = "本地 GLM",
                sortOrder = 0,
                providerId = ProviderId.Glm,
            ),
            ServerSyncFixtures.localCredential(
                name = "本地 CommandCode",
                sortOrder = 1,
                providerId = ProviderId.CommandCode,
                credentialKind = ai.routin.mytoken.domain.model.CredentialKind.BearerApiKey,
            ),
        )
        val plan = ServerSyncPlanner.makePlan(
            local = local,
            serverCredentials = listOf(withSecretServer, withoutSecretServer),
            mode = ServerSyncMode.MERGE,
            localSecretReader = { id ->
                if (id == localId) CredentialSecret.ApiKey("secret-different") else null
            },
        )
        assertEquals(
            listOf(ServerSyncAction.Add, ServerSyncAction.Add),
            plan.items.map { it.action },
        )
        assertEquals(2, plan.finalCounts.added)
        assertEquals(0, plan.finalCounts.skippedDuplicate)
        assertEquals(local.map { it.id } + plan.items.map { it.id }, plan.finalOrder)
    }

    @Test
    fun `merge keeps all local only credentials in local order`() {
        val localOnlyFirstId = UUID.randomUUID()
        val updatedId = UUID.randomUUID()
        val localOnlySecondId = UUID.randomUUID()
        val conflictId = UUID.randomUUID()
        val local = listOf(
            ServerSyncFixtures.localCredential(id = localOnlyFirstId, name = "仅本地一", sortOrder = 0),
            ServerSyncFixtures.localCredential(id = updatedId, name = "可更新", sortOrder = 1),
            ServerSyncFixtures.localCredential(id = localOnlySecondId, name = "仅本地二", sortOrder = 2),
            ServerSyncFixtures.localCredential(
                id = conflictId,
                name = "冲突本地",
                sortOrder = 3,
                providerId = ProviderId.DeepSeek,
            ),
        )
        val server = listOf(
            ServerSyncFixtures.credential(id = updatedId, name = "更新", secret = "secret-2-new", sortOrder = 0),
            ServerSyncFixtures.credential(
                id = conflictId,
                name = "冲突服务端",
                secret = "secret-4",
                sortOrder = 1,
                providerId = ProviderId.Glm,
            ),
        )
        val plan = ServerSyncPlanner.makePlan(local, server, ServerSyncMode.MERGE)

        assertEquals(listOf(localOnlyFirstId, localOnlySecondId), plan.localOnly.map { it.id })
        assertEquals(
            listOf(
                ServerSyncAction.Update,
                ServerSyncAction.SkipConflict(localName = "冲突本地", localProviderId = ProviderId.DeepSeek),
            ),
            plan.items.map { it.action },
        )
        assertEquals(local.map { it.id }, plan.finalOrder)
        assertEquals(2, plan.finalCounts.localOnly)
        assertEquals(4, plan.finalCounts.resultingTotal)
        assertEquals(1, plan.finalCounts.skippedConflict)
    }

    @Test
    fun `overwrite replaces all in server order and lists local only for removal`() {
        val removedFirstId = UUID.randomUUID()
        val keptSameProviderId = UUID.randomUUID()
        val replacedProviderId = UUID.randomUUID()
        val removedSecondId = UUID.randomUUID()
        val newServerId = UUID.randomUUID()
        val serverFirstId = UUID.randomUUID()
        val local = listOf(
            ServerSyncFixtures.localCredential(id = removedFirstId, name = "将删除一", sortOrder = 0),
            ServerSyncFixtures.localCredential(id = keptSameProviderId, name = "本地同供应商", sortOrder = 1, providerId = ProviderId.Glm),
            ServerSyncFixtures.localCredential(id = replacedProviderId, name = "本地异供应商", sortOrder = 2),
            ServerSyncFixtures.localCredential(id = removedSecondId, name = "将删除二", sortOrder = 3, providerId = ProviderId.MiniMax),
        )
        val server = listOf(
            ServerSyncFixtures.credential(
                id = newServerId,
                name = "服务端新增",
                secret = "server-secret-4",
                sortOrder = 3,
                providerId = ProviderId.CommandCode,
                credentialKind = ai.routin.mytoken.domain.model.CredentialKind.BearerApiKey,
            ),
            ServerSyncFixtures.credential(
                id = keptSameProviderId,
                name = "服务端 GLM",
                secret = "server-secret-2",
                sortOrder = 1,
                providerId = ProviderId.Glm,
            ),
            ServerSyncFixtures.credential(
                id = replacedProviderId,
                name = "服务端设计",
                secret = "server-secret-3",
                sortOrder = 2,
                providerId = ProviderId.OpenDesign,
                credentialKind = ai.routin.mytoken.domain.model.CredentialKind.BearerApiKey,
            ),
            ServerSyncFixtures.credential(
                id = serverFirstId,
                name = "服务端首条",
                secret = "server-secret-1",
                sortOrder = 0,
            ),
        )

        val plan = ServerSyncPlanner.makePlan(
            local = local,
            serverCredentials = server,
            mode = ServerSyncMode.OVERWRITE,
            localSecretReader = { CredentialSecret.ApiKey("secret") },
        )

        assertEquals(ServerSyncMode.OVERWRITE, plan.mode)
        assertEquals(listOf(0, 1, 2, 3), plan.items.map { it.serverCredential.sortOrder })
        assertEquals(
            listOf(serverFirstId, keptSameProviderId, replacedProviderId, newServerId),
            plan.items.map { it.id },
        )
        assertEquals(
            listOf(
                ServerSyncAction.Add,
                ServerSyncAction.Update,
                ServerSyncAction.Update,
                ServerSyncAction.Add,
            ),
            plan.items.map { it.action },
        )
        assertEquals(listOf(removedFirstId, removedSecondId), plan.localOnly.map { it.id })
        assertEquals(plan.items.map { it.id }, plan.finalOrder)
        assertEquals(
            ServerSyncFinalCounts(
                added = 2,
                updated = 2,
                skippedConflict = 0,
                skippedDuplicate = 0,
                localOnly = 2,
                removed = 2,
                resultingTotal = 4,
            ),
            plan.finalCounts,
        )
    }

    @Test
    fun `empty server keeps local in merge and removes all in overwrite`() {
        val firstId = UUID.randomUUID()
        val secondId = UUID.randomUUID()
        val local = listOf(
            ServerSyncFixtures.localCredential(id = firstId, name = "本地一", sortOrder = 0),
            ServerSyncFixtures.localCredential(id = secondId, name = "本地二", sortOrder = 1),
        )

        val mergePlan = ServerSyncPlanner.makePlan(local, emptyList(), ServerSyncMode.MERGE)
        assertEquals(ServerSyncMode.MERGE, mergePlan.mode)
        assertTrue(mergePlan.items.isEmpty())
        assertEquals(listOf(firstId, secondId), mergePlan.localOnly.map { it.id })
        assertEquals(listOf(firstId, secondId), mergePlan.finalOrder)
        assertEquals(
            ServerSyncFinalCounts(0, 0, 0, 0, 2, 0, 2),
            mergePlan.finalCounts,
        )

        val overwritePlan = ServerSyncPlanner.makePlan(local, emptyList(), ServerSyncMode.OVERWRITE)
        assertEquals(ServerSyncMode.OVERWRITE, overwritePlan.mode)
        assertTrue(overwritePlan.items.isEmpty())
        assertEquals(listOf(firstId, secondId), overwritePlan.localOnly.map { it.id })
        assertTrue(overwritePlan.finalOrder.isEmpty())
        assertEquals(
            ServerSyncFinalCounts(0, 0, 0, 0, 2, 2, 0),
            overwritePlan.finalCounts,
        )

        val emptyOverwrite = ServerSyncPlanner.makePlan(emptyList(), emptyList(), ServerSyncMode.OVERWRITE)
        assertTrue(emptyOverwrite.items.isEmpty())
        assertTrue(emptyOverwrite.localOnly.isEmpty())
        assertTrue(emptyOverwrite.finalOrder.isEmpty())
        assertEquals(0, emptyOverwrite.finalCounts.resultingTotal)
        assertEquals(0, emptyOverwrite.finalCounts.removed)
    }

    @Test
    fun `plan reason and toString never include secrets`() {
        val sharedId = UUID.randomUUID()
        val localSecret = "local-secret-xyz"
        val serverSecret = "server-secret-should-not-appear"
        val local = listOf(
            ServerSyncFixtures.localCredential(
                id = sharedId,
                name = "同名",
                sortOrder = 0,
                providerId = ProviderId.DeepSeek,
            )
        )
        val server = listOf(
            ServerSyncFixtures.credential(
                id = sharedId,
                name = "服务端",
                secret = serverSecret,
                sortOrder = 0,
                providerId = ProviderId.Glm,
            )
        )
        val plan = ServerSyncPlanner.makePlan(
            local = local,
            serverCredentials = server,
            mode = ServerSyncMode.MERGE,
            localSecretReader = { CredentialSecret.ApiKey(localSecret) },
        )
        val actionText = plan.items.joinToString(" ") { item ->
            "${item.action.title} ${item.action} ${item.reason} ${item.serverCredential}"
        }
        assertFalse(actionText.contains(serverSecret))
        assertFalse(actionText.contains(localSecret))
        assertTrue(actionText.contains("同名"))
        assertFalse(plan.toString().contains(serverSecret))
        assertFalse(plan.toString().contains(localSecret))
    }

    @Test
    fun `access key pair duplicate comparison uses secretAccessKey`() {
        val localId = UUID.randomUUID()
        val serverId = UUID.randomUUID()
        val local = listOf(
            ServerSyncFixtures.localCredential(
                id = localId,
                name = "本地火山",
                sortOrder = 0,
                providerId = ProviderId.Volcengine,
                credentialKind = ai.routin.mytoken.domain.model.CredentialKind.AccessKeyPair,
            )
        )
        val server = listOf(
            ServerSyncFixtures.credential(
                id = serverId,
                name = "服务端火山",
                secret = "sk-same",
                sortOrder = 0,
                providerId = ProviderId.Volcengine,
                credentialKind = ai.routin.mytoken.domain.model.CredentialKind.AccessKeyPair,
                accessKeyId = "AK-1",
            )
        )
        val plan = ServerSyncPlanner.makePlan(
            local = local,
            serverCredentials = server,
            mode = ServerSyncMode.MERGE,
            localSecretReader = { CredentialSecret.AccessKeyPair("AK-1", "sk-same") },
        )
        assertEquals(
            ServerSyncAction.SkipDuplicate(existingName = "本地火山"),
            plan.items.single().action,
        )
    }
}
