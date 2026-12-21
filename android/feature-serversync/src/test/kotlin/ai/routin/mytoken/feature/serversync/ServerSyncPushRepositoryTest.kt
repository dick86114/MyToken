package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.AppError
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.domain.repository.CredentialRepository
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerSyncPushRepositoryTest {

    private fun localCredential(
        id: UUID,
        name: String,
        sortOrder: Int,
    ): Credential = Credential(
        id = id,
        providerId = ProviderId.DeepSeek,
        credentialKind = CredentialKind.ApiKey,
        name = name,
        sortOrder = sortOrder,
    )

    @Test
    fun `loadLocalCredentialsForPush uses saved order first then repository order and reads secrets`() = runTest {
        val store = FakeServerSyncCredentialRepository()
        val first = localCredential(UUID.randomUUID(), "第一", sortOrder = 0)
        val second = localCredential(UUID.randomUUID(), "第二", sortOrder = 1)
        val third = localCredential(UUID.randomUUID(), "第三", sortOrder = 2)
        store.seed(first, CredentialSecret.ApiKey("secret-1"))
        store.seed(second, CredentialSecret.ApiKey("secret-2"))
        store.seed(third, CredentialSecret.ApiKey("secret-3"))
        // Simulate a missing secret for the second credential.
        store.secrets.remove(second.id)

        val repository = ServerSyncRepositoryImpl(
            fetcher = FakeBackend(),
            credentialRepository = store,
            credentialOrderProvider = {
                listOf(third.id.toString(), "unknown-id", first.id.toString())
            },
        )
        val loaded = repository.loadLocalCredentialsForPush().getOrThrow()

        assertEquals(listOf(third.id, first.id, second.id), loaded.map { it.credential.id })
        assertEquals(CredentialSecret.ApiKey("secret-3"), loaded[0].secret)
        assertEquals(CredentialSecret.ApiKey("secret-1"), loaded[1].secret)
        assertNull(loaded[2].secret)
    }

    @Test
    fun `loadLocalCredentialsForPush without saved order keeps repository order`() = runTest {
        val store = FakeServerSyncCredentialRepository()
        val first = localCredential(UUID.randomUUID(), "第一", sortOrder = 0)
        val second = localCredential(UUID.randomUUID(), "第二", sortOrder = 1)
        store.seed(first, CredentialSecret.ApiKey("secret-1"))
        store.seed(second, CredentialSecret.ApiKey("secret-2"))
        val repository = ServerSyncRepositoryImpl(
            fetcher = FakeBackend(),
            credentialRepository = store,
        )
        val loaded = repository.loadLocalCredentialsForPush().getOrThrow()
        assertEquals(listOf(first.id, second.id), loaded.map { it.credential.id })
    }

    @Test
    fun `loadLocalCredentialsForPush maps repository failure to storage error`() = runTest {
        val failing = object : CredentialRepository {
            override fun observeCredentials(): Flow<List<Credential>> = flow { error("disk offline") }
            override suspend fun save(credential: Credential, secret: CredentialSecret) = Unit
            override suspend fun delete(id: UUID) = Unit
            override suspend fun readSecret(id: UUID): CredentialSecret? = null
            override suspend fun cacheSnapshot(snapshot: UsageSnapshot) = Unit
            override suspend fun cachedSnapshot(id: UUID): UsageSnapshot? = null
        }
        val repository = ServerSyncRepositoryImpl(
            fetcher = FakeBackend(),
            credentialRepository = failing,
        )
        val result = repository.loadLocalCredentialsForPush()
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is AppError.Storage)
    }

    @Test
    fun `preparePush and applyPush delegate to combined fetcher pusher and forward progress`() = runTest {
        val store = FakeServerSyncCredentialRepository()
        val backend = FakeBackend()
        val repository = ServerSyncRepositoryImpl(
            fetcher = backend,
            credentialRepository = store,
        )
        val address = ServerSyncAddress.parse("HTTP://Example.com:80/")
        val local = ServerSyncLocalCredential(
            credential = localCredential(UUID.randomUUID(), "本机", sortOrder = 0),
            secret = CredentialSecret.ApiKey("sk-local"),
        )
        val progress = mutableListOf<ServerSyncProgress>()
        val preparation = repository.preparePush(address, "pw", listOf(local), "alice") { progress.add(it) }
            .getOrThrow()
        assertEquals("http://example.com", backend.prepareCalls.single().address.canonicalString)
        assertEquals("pw", backend.prepareCalls.single().password)
        assertEquals("alice", backend.prepareCalls.single().username)
        assertEquals(listOf(local.credential.id), backend.prepareCalls.single().credentialIds)
        assertEquals(listOf(ServerSyncProgress.PreparingPush), progress)
        assertEquals(preparation, backend.lastPreparation)

        val preview = repository.applyPush(preparation, ServerSyncMode.OVERWRITE).getOrThrow()
        assertEquals(preparation, backend.applyCalls.single().first)
        assertEquals(ServerSyncMode.OVERWRITE, backend.applyCalls.single().second)
        assertEquals("overwrite", preview.mode)
    }

    @Test
    fun `preparePush and applyPush use explicit pusher and fail when push is not configured`() = runTest {
        val store = FakeServerSyncCredentialRepository()
        val pusher = FakePusher()
        val repository = ServerSyncRepositoryImpl(
            fetcher = object : ServerSyncBackupFetcher {
                override suspend fun fetchBackup(
                    address: ServerSyncAddress,
                    password: String,
                    username: String,
                    onProgress: (ServerSyncProgress) -> Unit,
                ): Result<ServerSyncBackup> = Result.failure(ServerSyncFailure.Unreachable)
            },
            credentialRepository = store,
            pusher = pusher,
        )
        val address = ServerSyncAddress.parse(ServerSyncFixtures.ADDRESS)
        val preparation = repository.preparePush(address, "pw", emptyList()).getOrThrow()
        assertEquals(1, pusher.prepareCalls)
        assertEquals(preparation, pusher.lastPreparation)
        repository.applyPush(preparation, ServerSyncMode.MERGE).getOrThrow()
        assertEquals(1, pusher.applyCalls)

        val unconfigured = ServerSyncRepositoryImpl(
            fetcher = object : ServerSyncBackupFetcher {
                override suspend fun fetchBackup(
                    address: ServerSyncAddress,
                    password: String,
                    username: String,
                    onProgress: (ServerSyncProgress) -> Unit,
                ): Result<ServerSyncBackup> = Result.failure(ServerSyncFailure.Unreachable)
            },
            credentialRepository = store,
        )
        assertTrue(unconfigured.preparePush(address, "pw", emptyList()).isFailure)
        assertTrue(unconfigured.applyPush(preparation, ServerSyncMode.MERGE).isFailure)
    }

    private class FakeBackend : ServerSyncBackupFetcher, ServerSyncBackupPusher {
        val prepareCalls = mutableListOf<PrepareCall>()
        val applyCalls = mutableListOf<Pair<ServerSyncPushPreparation, ServerSyncMode>>()
        var lastPreparation: ServerSyncPushPreparation? = null

        override suspend fun fetchBackup(
            address: ServerSyncAddress,
            password: String,
            username: String,
            onProgress: (ServerSyncProgress) -> Unit,
        ): Result<ServerSyncBackup> = Result.success(ServerSyncBackup(1, emptyList()))

        override suspend fun preparePush(
            address: ServerSyncAddress,
            password: String,
            localCredentials: List<ServerSyncLocalCredential>,
            username: String,
            onProgress: (ServerSyncProgress) -> Unit,
        ): Result<ServerSyncPushPreparation> {
            prepareCalls.add(
                PrepareCall(address, password, localCredentials.map { it.credential.id }, username)
            )
            onProgress(ServerSyncProgress.PreparingPush)
            val preparation = ServerSyncPushPreparation(
                address = address,
                serverCredentials = emptyList(),
                duplicates = emptyList(),
                uploadCredentialIDs = localCredentials.map { it.credential.id },
                serverPreview = ServerSyncImportPreview(dryRun = true, mode = "merge"),
                uploadDocumentData = ByteArray(0),
                sessionCookie = ServerSyncFixtures.SESSION_TOKEN,
            )
            lastPreparation = preparation
            return Result.success(preparation)
        }

        override suspend fun applyPush(
            preparation: ServerSyncPushPreparation,
            mode: ServerSyncMode,
        ): Result<ServerSyncImportPreview> {
            applyCalls.add(preparation to mode)
            return Result.success(ServerSyncImportPreview(dryRun = false, mode = mode.wireValue))
        }
    }

    private class FakePusher : ServerSyncBackupPusher {
        var prepareCalls = 0
        var applyCalls = 0
        var lastPreparation: ServerSyncPushPreparation? = null

        override suspend fun preparePush(
            address: ServerSyncAddress,
            password: String,
            localCredentials: List<ServerSyncLocalCredential>,
            username: String,
            onProgress: (ServerSyncProgress) -> Unit,
        ): Result<ServerSyncPushPreparation> {
            prepareCalls += 1
            val preparation = ServerSyncPushPreparation(
                address = address,
                serverCredentials = emptyList(),
                duplicates = emptyList(),
                uploadCredentialIDs = localCredentials.map { it.credential.id },
                serverPreview = ServerSyncImportPreview(dryRun = true, mode = "merge"),
                uploadDocumentData = ByteArray(0),
                sessionCookie = ServerSyncFixtures.SESSION_TOKEN,
            )
            lastPreparation = preparation
            return Result.success(preparation)
        }

        override suspend fun applyPush(
            preparation: ServerSyncPushPreparation,
            mode: ServerSyncMode,
        ): Result<ServerSyncImportPreview> {
            applyCalls += 1
            return Result.success(ServerSyncImportPreview(dryRun = false, mode = mode.wireValue))
        }
    }

    private data class PrepareCall(
        val address: ServerSyncAddress,
        val password: String,
        val credentialIds: List<UUID>,
        val username: String = "",
    )
}
