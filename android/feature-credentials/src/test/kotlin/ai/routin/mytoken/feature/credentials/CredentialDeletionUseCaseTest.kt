package ai.routin.mytoken.feature.credentials

import ai.routin.mytoken.core.alerts.AlertThresholds
import ai.routin.mytoken.domain.model.AppError
import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.ProviderId
import java.util.UUID
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CredentialDeletionUseCaseTest {

    private val target = Credential(
        id = UUID.fromString("00000000-0000-0000-0000-000000000001"),
        providerId = ProviderId.Routin,
        credentialKind = CredentialKind.BearerApiKey,
        name = "A",
    )

    @Test
    fun `successful delete cleans order alert override and external hook`() = runTest {
        val repository = FakeCredentialRepository().apply { credentials.value = listOf(target) }
        val orderStore = FakeCredentialOrderStore().apply {
            orderState.value = listOf(target.id.toString(), "other")
            pinnedState.value = setOf(target.id.toString())
        }
        val thresholdStore = FakeCredentialAlertThresholdStore(
            mapOf(target.id to AlertThresholds(70, 90)),
        )
        val cleanedByHook = mutableListOf<UUID>()
        val useCase = CredentialDeletionUseCase(
            repository = repository,
            orderStore = orderStore,
            alertThresholdStore = thresholdStore,
            onDeleted = { id -> cleanedByHook += id },
        )

        useCase.delete(target.id)

        assertEquals(listOf(target.id), repository.deletedIds.value)
        assertEquals(listOf("other"), orderStore.orderState.value)
        assertTrue(orderStore.pinnedState.value.isEmpty())
        assertTrue(thresholdStore.state.value.isEmpty())
        assertEquals(listOf(target.id), cleanedByHook)
    }

    @Test
    fun `failed repository delete does not clean ancillary state`() = runTest {
        val repository = FakeCredentialRepository().apply {
            credentials.value = listOf(target)
            deleteError = AppError.Storage("corrupted secret")
        }
        val orderStore = FakeCredentialOrderStore().apply {
            orderState.value = listOf(target.id.toString())
            pinnedState.value = setOf(target.id.toString())
        }
        val thresholdStore = FakeCredentialAlertThresholdStore(
            mapOf(target.id to AlertThresholds(70, 90)),
        )
        var hookCalled = false
        val useCase = CredentialDeletionUseCase(
            repository = repository,
            orderStore = orderStore,
            alertThresholdStore = thresholdStore,
            onDeleted = { hookCalled = true },
        )

        val error = runCatching { useCase.delete(target.id) }.exceptionOrNull()

        assertTrue(error is AppError.Storage)
        assertEquals(listOf(target.id.toString()), orderStore.orderState.value)
        assertEquals(setOf(target.id.toString()), orderStore.pinnedState.value)
        assertTrue(thresholdStore.state.value.containsKey(target.id))
        assertTrue(!hookCalled)
    }
}
