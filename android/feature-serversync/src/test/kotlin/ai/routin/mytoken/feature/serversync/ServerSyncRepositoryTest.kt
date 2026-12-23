package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.AppError
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerSyncRepositoryTest {

    private fun repository(
        store: FakeServerSyncCredentialRepository,
        deleteCredential: (suspend (UUID) -> Unit)? = null,
    ) = ServerSyncRepositoryImpl(
        fetcher = object : ServerSyncBackupFetcher {
            override suspend fun fetchBackup(
                address: ServerSyncAddress,
                password: String,
                username: String,
                onProgress: (ServerSyncProgress) -> Unit,
            ): Result<ServerSyncBackup> = Result.failure(ServerSyncFailure.Unreachable)
        },
        credentialRepository = store,
        deleteCredential = deleteCredential ?: { id -> store.delete(id) },
    )

    private fun localWithSecret(
        store: FakeServerSyncCredentialRepository,
        credential: ai.routin.mytoken.domain.model.Credential,
        secret: CredentialSecret,
    ) {
        store.seed(credential, secret)
    }

    @Test
    fun `merge plan updates and adds while preserving local order, conflicts and duplicates`() = runTest {
        val store = FakeServerSyncCredentialRepository()
        val updateId = UUID.randomUUID()
        val localOnlyId = UUID.randomUUID()
        val conflictId = UUID.randomUUID()
        val addedEnabledId = UUID.randomUUID()
        val addedDisabledId = UUID.randomUUID()
        val duplicateId = UUID.randomUUID()

        localWithSecret(
            store,
            ServerSyncFixtures.localCredential(
                id = updateId,
                name = "本地更新",
                sortOrder = 0,
                providerId = ProviderId.DeepSeek,
            ),
            CredentialSecret.ApiKey("local-updated-secret"),
        )
        localWithSecret(
            store,
            ServerSyncFixtures.localCredential(
                id = localOnlyId,
                name = "本地保留",
                sortOrder = 1,
                providerId = ProviderId.Glm,
            ),
            CredentialSecret.ApiKey("local-keep-secret"),
        )
        localWithSecret(
            store,
            ServerSyncFixtures.localCredential(
                id = conflictId,
                name = "本地冲突",
                sortOrder = 2,
                providerId = ProviderId.DeepSeek,
            ),
            CredentialSecret.ApiKey("local-conflict-secret"),
        )

        val server = listOf(
            ServerSyncFixtures.credential(
                id = updateId,
                name = "服务端更新",
                secret = "server-updated-secret",
                sortOrder = 0,
                isEnabled = true,
                providerId = ProviderId.DeepSeek,
                metadata = mapOf(CredentialMetadataKey.BaseURL to "https://api.deepseek.com"),
            ),
            ServerSyncFixtures.credential(
                id = addedEnabledId,
                name = "服务端新增启用",
                secret = "server-added-enabled",
                sortOrder = 1,
                isEnabled = true,
                providerId = ProviderId.Glm,
            ),
            ServerSyncFixtures.credential(
                id = addedDisabledId,
                name = "服务端新增停用",
                secret = "server-added-disabled",
                sortOrder = 2,
                isEnabled = false,
                providerId = ProviderId.CommandCode,
                credentialKind = CredentialKind.BearerApiKey,
            ),
            ServerSyncFixtures.credential(
                id = conflictId,
                name = "服务端冲突",
                secret = "server-conflict-secret",
                sortOrder = 3,
                providerId = ProviderId.Glm,
            ),
            ServerSyncFixtures.credential(
                id = duplicateId,
                name = "服务端重复",
                secret = "local-keep-secret",
                sortOrder = 4,
                providerId = ProviderId.Glm,
            ),
        )

        val repo = repository(store)
        val plan = repo.buildPlan(server, ServerSyncMode.MERGE).getOrThrow()
        assertEquals(2, plan.finalCounts.added)
        assertEquals(1, plan.finalCounts.updated)
        assertEquals(1, plan.finalCounts.skippedConflict)
        assertEquals(1, plan.finalCounts.skippedDuplicate)
        val result = repo.apply(plan).getOrThrow()

        assertEquals(ServerSyncApplyResult(added = 2, updated = 1, skipped = 2, removed = 0), result)
        assertEquals("服务器同步完成：新增 2，更新 1，跳过 2，删除 0。", result.summaryText)

        val ordered = store.credentials.values.sortedBy { it.sortOrder }
        assertEquals(
            listOf(updateId, localOnlyId, conflictId, addedEnabledId, addedDisabledId),
            ordered.map { it.id },
        )
        assertEquals(listOf(0, 1, 2, 3, 4), ordered.map { it.sortOrder })

        val updated = store.credentials.getValue(updateId)
        assertEquals("服务端更新", updated.name)
        assertEquals(0, updated.sortOrder)
        assertEquals("https://api.deepseek.com", updated.metadata[CredentialMetadataKey.BaseURL])
        assertEquals(CredentialSecret.ApiKey("server-updated-secret"), store.secrets[updateId])

        val localOnly = store.credentials.getValue(localOnlyId)
        assertEquals("本地保留", localOnly.name)
        assertEquals(CredentialSecret.ApiKey("local-keep-secret"), store.secrets[localOnlyId])

        val conflict = store.credentials.getValue(conflictId)
        assertEquals(ProviderId.DeepSeek, conflict.providerId)
        assertEquals("本地冲突", conflict.name)
        assertEquals(CredentialSecret.ApiKey("local-conflict-secret"), store.secrets[conflictId])

        val addedEnabled = store.credentials.getValue(addedEnabledId)
        assertEquals("服务端新增启用", addedEnabled.name)
        assertEquals(CredentialSecret.ApiKey("server-added-enabled"), store.secrets[addedEnabledId])
        val addedDisabled = store.credentials.getValue(addedDisabledId)
        assertEquals("服务端新增停用", addedDisabled.name)
        assertFalse(addedDisabled.isEnabled)
        assertEquals(CredentialSecret.BearerToken("server-added-disabled"), store.secrets[addedDisabledId])

        assertNull(store.credentials[duplicateId])
        assertNull(store.secrets[duplicateId])
        assertTrue(store.deleteAttemptIds.isEmpty())
    }

    @Test
    fun `overwrite replaces local credentials in server order and deletes local only`() = runTest {
        val store = FakeServerSyncCredentialRepository()
        val localOnlyId = UUID.randomUUID()
        val replacedId = UUID.randomUUID()
        val addedDisabledId = UUID.randomUUID()
        localWithSecret(
            store,
            ServerSyncFixtures.localCredential(
                id = localOnlyId,
                name = "仅本地",
                sortOrder = 0,
                providerId = ProviderId.DeepSeek,
            ),
            CredentialSecret.ApiKey("local-only-secret"),
        )
        localWithSecret(
            store,
            ServerSyncFixtures.localCredential(
                id = replacedId,
                name = "本地异供应商",
                sortOrder = 1,
                providerId = ProviderId.DeepSeek,
            ),
            CredentialSecret.ApiKey("local-replaced-secret"),
        )
        val server = listOf(
            ServerSyncFixtures.credential(
                id = replacedId,
                name = "服务端设计",
                secret = "vela_ctrl_replaced",
                sortOrder = 0,
                isEnabled = true,
                providerId = ProviderId.OpenDesign,
                credentialKind = CredentialKind.BearerApiKey,
                metadata = mapOf(CredentialMetadataKey.WorkspaceID to "ws-overwrite"),
            ),
            ServerSyncFixtures.credential(
                id = addedDisabledId,
                name = "服务端停用",
                secret = "server-added-disabled",
                sortOrder = 1,
                isEnabled = false,
                providerId = ProviderId.Glm,
            ),
        )

        val repo = repository(store)
        val plan = repo.buildPlan(server, ServerSyncMode.OVERWRITE).getOrThrow()
        val result = repo.apply(plan).getOrThrow()

        assertEquals(ServerSyncApplyResult(added = 1, updated = 1, skipped = 0, removed = 1), result)
        val ordered = store.credentials.values.sortedBy { it.sortOrder }
        assertEquals(listOf(replacedId, addedDisabledId), ordered.map { it.id })
        assertEquals(listOf(0, 1), ordered.map { it.sortOrder })
        assertNull(store.credentials[localOnlyId])
        assertNull(store.secrets[localOnlyId])
        assertEquals(listOf(localOnlyId), store.deletedIds)

        val replaced = store.credentials.getValue(replacedId)
        assertEquals(ProviderId.OpenDesign, replaced.providerId)
        assertEquals(CredentialKind.BearerApiKey, replaced.credentialKind)
        assertEquals("服务端设计", replaced.name)
        assertEquals("ws-overwrite", replaced.metadata[CredentialMetadataKey.WorkspaceID])
        assertEquals(CredentialSecret.BearerToken("vela_ctrl_replaced"), store.secrets[replacedId])
        val added = store.credentials.getValue(addedDisabledId)
        assertFalse(added.isEnabled)
        assertEquals(CredentialSecret.ApiKey("server-added-disabled"), store.secrets[addedDisabledId])
    }

    @Test
    fun `overwrite with empty server deletes all local credentials`() = runTest {
        val store = FakeServerSyncCredentialRepository()
        val firstId = UUID.randomUUID()
        val secondId = UUID.randomUUID()
        localWithSecret(
            store,
            ServerSyncFixtures.localCredential(id = firstId, name = "一", sortOrder = 0),
            CredentialSecret.ApiKey("secret-1"),
        )
        localWithSecret(
            store,
            ServerSyncFixtures.localCredential(id = secondId, name = "二", sortOrder = 1),
            CredentialSecret.ApiKey("secret-2"),
        )
        val repo = repository(store)
        val plan = repo.buildPlan(emptyList(), ServerSyncMode.OVERWRITE).getOrThrow()
        val result = repo.apply(plan).getOrThrow()

        assertEquals(ServerSyncApplyResult(added = 0, updated = 0, skipped = 0, removed = 2), result)
        assertTrue(store.credentials.isEmpty())
        assertTrue(store.secrets.isEmpty())
        assertEquals(setOf(firstId, secondId), store.deletedIds.toSet())
    }

    @Test
    fun `overwrite localOnly deletions reuse injected delete use case`() = runTest {
        val store = FakeServerSyncCredentialRepository()
        val localOnlyId = UUID.randomUUID()
        localWithSecret(
            store,
            ServerSyncFixtures.localCredential(id = localOnlyId, name = "仅本地", sortOrder = 0),
            CredentialSecret.ApiKey("local-only-secret"),
        )
        val deletions = mutableListOf<UUID>()
        val repo = repository(store) { id ->
            deletions += id
            store.delete(id)
        }
        val plan = repo.buildPlan(emptyList(), ServerSyncMode.OVERWRITE).getOrThrow()

        val result = repo.apply(plan).getOrThrow()

        assertEquals(ServerSyncApplyResult(added = 0, updated = 0, skipped = 0, removed = 1), result)
        assertEquals(listOf(localOnlyId), deletions)
        assertEquals(listOf(localOnlyId), store.deletedIds)
    }

    @Test
    fun `overlong websiteURL metadata is rejected before writing anything`() = runTest {
        val store = FakeServerSyncCredentialRepository()
        val overlong = "https://x.test/" + "a".repeat(3000)
        val server = listOf(
            ServerSyncFixtures.credential(
                id = UUID.randomUUID(),
                name = "超长网址",
                secret = "secret-value",
                sortOrder = 0,
                providerId = ProviderId.Routin,
                metadata = mapOf(CredentialMetadataKey.WebsiteURL to overlong),
            ),
        )
        val repo = repository(store)
        val plan = repo.buildPlan(server, ServerSyncMode.OVERWRITE).getOrThrow()

        val result = repo.apply(plan)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is AppError.Storage)
        assertTrue(store.saveAttemptIds.isEmpty())
        assertTrue(store.credentials.isEmpty())
    }

    @Test
    fun `merge plan with conflicting provider update fails before writing anything`() = runTest {
        val store = FakeServerSyncCredentialRepository()
        val existingId = UUID.randomUUID()
        val newId = UUID.randomUUID()
        localWithSecret(
            store,
            ServerSyncFixtures.localCredential(
                id = existingId,
                name = "本地",
                sortOrder = 0,
                providerId = ProviderId.DeepSeek,
            ),
            CredentialSecret.ApiKey("local-secret"),
        )
        val conflicting = ServerSyncFixtures.credential(
            id = existingId,
            name = "服务端 GLM",
            secret = "server-secret",
            sortOrder = 0,
            providerId = ProviderId.Glm,
        )
        val added = ServerSyncFixtures.credential(
            id = newId,
            name = "新增",
            secret = "new-secret",
            sortOrder = 1,
            providerId = ProviderId.Glm,
        )
        val plan = ServerSyncPlan(
            mode = ServerSyncMode.MERGE,
            items = listOf(
                ServerSyncPlanItem(conflicting, ServerSyncAction.Update),
                ServerSyncPlanItem(added, ServerSyncAction.Add),
            ),
            localOnly = emptyList(),
            finalOrder = listOf(existingId, newId),
            finalCounts = ServerSyncFinalCounts(1, 1, 0, 0, 0, 0, 2),
        )

        val result = repository(store).apply(plan)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is AppError.Storage)
        assertTrue(store.saveAttemptIds.isEmpty())
        assertTrue(store.deleteAttemptIds.isEmpty())
        assertEquals("本地", store.credentials.getValue(existingId).name)
        assertEquals(CredentialSecret.ApiKey("local-secret"), store.secrets.getValue(existingId))
        assertNull(store.credentials[newId])
    }

    @Test
    fun `validation rejects incomplete credential before writing anything`() = runTest {
        val store = FakeServerSyncCredentialRepository()
        val existingId = UUID.randomUUID()
        localWithSecret(
            store,
            ServerSyncFixtures.localCredential(id = existingId, name = "本地", sortOrder = 0),
            CredentialSecret.ApiKey("local-secret"),
        )
        val validAdd = ServerSyncFixtures.credential(
            id = UUID.randomUUID(),
            name = "合法",
            secret = "ok",
            sortOrder = 0,
            providerId = ProviderId.Glm,
        )
        val invalidAccessKey = ServerSyncFixtures.credential(
            id = UUID.randomUUID(),
            name = "缺 accessKeyID",
            secret = "secret",
            sortOrder = 1,
            providerId = ProviderId.Volcengine,
            credentialKind = CredentialKind.AccessKeyPair,
            accessKeyId = null,
        )
        val plan = ServerSyncPlan(
            mode = ServerSyncMode.MERGE,
            items = listOf(
                ServerSyncPlanItem(validAdd, ServerSyncAction.Add),
                ServerSyncPlanItem(invalidAccessKey, ServerSyncAction.Add),
            ),
            localOnly = emptyList(),
            finalOrder = listOf(validAdd.id, invalidAccessKey.id),
            finalCounts = ServerSyncFinalCounts(2, 0, 0, 0, 0, 0, 3),
        )

        val result = repository(store).apply(plan)

        assertTrue(result.isFailure)
        assertTrue(store.saveAttemptIds.isEmpty())
        assertEquals(setOf(existingId), store.credentials.keys)
    }

    @Test
    fun `failed merge save rolls back new credentials and restores updated originals`() = runTest {
        val store = FakeServerSyncCredentialRepository()
        val existingId = UUID.randomUUID()
        val newId = UUID.randomUUID()
        localWithSecret(
            store,
            ServerSyncFixtures.localCredential(
                id = existingId,
                name = "本地",
                sortOrder = 0,
                providerId = ProviderId.DeepSeek,
            ),
            CredentialSecret.ApiKey("local-secret"),
        )
        val server = listOf(
            ServerSyncFixtures.credential(
                id = existingId,
                name = "服务端更新",
                secret = "server-secret",
                sortOrder = 0,
                providerId = ProviderId.DeepSeek,
            ),
            ServerSyncFixtures.credential(
                id = newId,
                name = "服务端新增",
                secret = "new-secret",
                sortOrder = 1,
                providerId = ProviderId.Glm,
            ),
        )
        val repo = repository(store)
        val plan = repo.buildPlan(server, ServerSyncMode.MERGE).getOrThrow()
        // first save (update) succeeds, second save (add) fails once; rollback saves succeed.
        store.failSaveOnCall = 1

        val result = repo.apply(plan)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is AppError.Storage)
        val restored = store.credentials.getValue(existingId)
        assertEquals("本地", restored.name)
        assertEquals(CredentialSecret.ApiKey("local-secret"), store.secrets.getValue(existingId))
        assertNull(store.credentials[newId])
        assertNull(store.secrets[newId])
        assertTrue(store.deleteAttemptIds.contains(newId))
    }

    @Test
    fun `failed overwrite delete rolls back all saves and deletions`() = runTest {
        val store = FakeServerSyncCredentialRepository()
        val localOnlyId = UUID.randomUUID()
        val replacedId = UUID.randomUUID()
        val addedId = UUID.randomUUID()
        localWithSecret(
            store,
            ServerSyncFixtures.localCredential(
                id = localOnlyId,
                name = "仅本地",
                sortOrder = 0,
                providerId = ProviderId.DeepSeek,
            ),
            CredentialSecret.ApiKey("local-only-secret"),
        )
        localWithSecret(
            store,
            ServerSyncFixtures.localCredential(
                id = replacedId,
                name = "本地异供应商",
                sortOrder = 1,
                providerId = ProviderId.DeepSeek,
            ),
            CredentialSecret.ApiKey("local-replaced-secret"),
        )
        val server = listOf(
            ServerSyncFixtures.credential(
                id = replacedId,
                name = "服务端设计",
                secret = "server-replaced-secret",
                sortOrder = 0,
                providerId = ProviderId.OpenDesign,
                credentialKind = CredentialKind.BearerApiKey,
            ),
            ServerSyncFixtures.credential(
                id = addedId,
                name = "服务端新增",
                secret = "server-new-secret",
                sortOrder = 1,
                providerId = ProviderId.Glm,
            ),
        )
        val repo = repository(store)
        val plan = repo.buildPlan(server, ServerSyncMode.OVERWRITE).getOrThrow()
        store.failDeleteOnCall = 0

        val result = repo.apply(plan)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is AppError.Storage)
        assertEquals(setOf(localOnlyId, replacedId), store.credentials.keys)
        assertEquals(
            "本地异供应商",
            store.credentials.getValue(replacedId).name,
        )
        assertEquals(ProviderId.DeepSeek, store.credentials.getValue(replacedId).providerId)
        assertEquals(CredentialSecret.ApiKey("local-replaced-secret"), store.secrets[replacedId])
        assertEquals("仅本地", store.credentials.getValue(localOnlyId).name)
        assertEquals(CredentialSecret.ApiKey("local-only-secret"), store.secrets[localOnlyId])
        assertNull(store.credentials[addedId])
        assertNull(store.secrets[addedId])
    }

    @Test
    fun `fetchBackup delegates to injected fetcher and forwards progress`() = runTest {
        val store = FakeServerSyncCredentialRepository()
        val backup = ServerSyncBackup(
            schemaVersion = 1,
            credentials = listOf(ServerSyncFixtures.credential(name = "one")),
        )
        val progress = mutableListOf<ServerSyncProgress>()
        var captured: Triple<String, String, List<ServerSyncProgress>>? = null
        var capturedUsername: String? = null
        val repo = ServerSyncRepositoryImpl(
            fetcher = object : ServerSyncBackupFetcher {
                override suspend fun fetchBackup(
                    address: ServerSyncAddress,
                    password: String,
                    username: String,
                    onProgress: (ServerSyncProgress) -> Unit,
                ): Result<ServerSyncBackup> {
                    onProgress(ServerSyncProgress.CheckingServer)
                    capturedUsername = username
                    captured = Triple(address.canonicalString, password, progress.toList())
                    return Result.success(backup)
                }
            },
            credentialRepository = store,
        )
        val address = ServerSyncAddress.parse("HTTP://Example.com:80/")
        val result = repo.fetchBackup(address, "pw", "alice") { progress.add(it) }

        assertEquals(backup, result.getOrThrow())
        assertEquals("http://example.com", captured!!.first)
        assertEquals("pw", captured!!.second)
        assertEquals("alice", capturedUsername)
        assertEquals(listOf(ServerSyncProgress.CheckingServer), captured!!.third)
        assertNotNull(repo)
    }
}
