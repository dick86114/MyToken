package ai.routin.mytoken.feature.serversync

import ai.routin.mytoken.domain.model.AppError
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialSecret
import ai.routin.mytoken.domain.model.UsageSnapshot
import ai.routin.mytoken.domain.repository.CredentialRepository
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * In-memory [CredentialRepository] with one-shot failure injection for
 * server-sync repository tests. Rollback calls after the injected failure succeed.
 */
class FakeServerSyncCredentialRepository : CredentialRepository {
    val credentials = LinkedHashMap<UUID, Credential>()
    val secrets = LinkedHashMap<UUID, CredentialSecret>()
    val snapshots = LinkedHashMap<UUID, UsageSnapshot>()
    val saveAttemptIds = mutableListOf<UUID>()
    val savedIds = mutableListOf<UUID>()
    val deleteAttemptIds = mutableListOf<UUID>()
    val deletedIds = mutableListOf<UUID>()

    /** 0-based call index on which save/delete throws once. */
    var failSaveOnCall: Int? = null
    var failDeleteOnCall: Int? = null
    private var saveCallCount = 0
    private var deleteCallCount = 0

    private val flow = MutableStateFlow<List<Credential>>(emptyList())

    fun seed(credential: Credential, secret: CredentialSecret) {
        credentials[credential.id] = credential
        secrets[credential.id] = secret
        refresh()
    }

    private fun refresh() {
        flow.value = credentials.values.toList()
    }

    fun clearTransientFailures() {
        failSaveOnCall = null
        failDeleteOnCall = null
    }

    override fun observeCredentials(): Flow<List<Credential>> = flow

    override suspend fun save(credential: Credential, secret: CredentialSecret) {
        val callIndex = saveCallCount++
        saveAttemptIds.add(credential.id)
        if (failSaveOnCall == callIndex) {
            throw AppError.Storage("injected save failure")
        }
        if (secret.kind != credential.credentialKind) {
            throw AppError.Storage("kind mismatch")
        }
        credentials[credential.id] = credential
        secrets[credential.id] = secret
        savedIds.add(credential.id)
        refresh()
    }

    override suspend fun delete(id: UUID) {
        val callIndex = deleteCallCount++
        deleteAttemptIds.add(id)
        if (failDeleteOnCall == callIndex) {
            throw AppError.Storage("injected delete failure")
        }
        credentials.remove(id)
        secrets.remove(id)
        snapshots.remove(id)
        deletedIds.add(id)
        refresh()
    }

    override suspend fun readSecret(id: UUID): CredentialSecret? = secrets[id]

    override suspend fun cacheSnapshot(snapshot: UsageSnapshot) {
        snapshots[snapshot.credentialId] = snapshot
    }

    override suspend fun cachedSnapshot(id: UUID): UsageSnapshot? = snapshots[id]
}
