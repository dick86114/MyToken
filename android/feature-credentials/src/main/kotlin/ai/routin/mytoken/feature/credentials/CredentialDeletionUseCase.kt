package ai.routin.mytoken.feature.credentials

import ai.routin.mytoken.core.alerts.CredentialAlertThresholdStore
import ai.routin.mytoken.domain.repository.CredentialRepository
import java.util.UUID
import kotlinx.coroutines.CancellationException

/**
 * 统一的凭证删除用例：先删除仓库中的凭证/密钥，成功后再清理附属状态
 * （排序/置顶、每凭证提醒阈值覆盖、以及可选的外部清理钩子）。
 *
 * 仓库删除失败会原样抛出且绝不清理附属状态，调用方据此回传并展示错误。
 * 附属清理属于非致命收尾，失败不影响已经成功的删除结果。
 */
class CredentialDeletionUseCase(
    private val repository: CredentialRepository,
    private val orderStore: CredentialOrderStore,
    private val alertThresholdStore: CredentialAlertThresholdStore,
    private val onDeleted: suspend (UUID) -> Unit = {},
) {
    suspend fun delete(id: UUID) {
        repository.delete(id)
        bestEffort { orderStore.pruneCredential(id) }
        bestEffort { alertThresholdStore.clearOverride(id) }
        bestEffort { onDeleted(id) }
    }

    private suspend fun bestEffort(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // Non-fatal: credential row is already gone; stale ancillary state is never shown.
        }
    }
}
