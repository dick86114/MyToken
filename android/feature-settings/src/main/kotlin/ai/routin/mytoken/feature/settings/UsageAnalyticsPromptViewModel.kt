package ai.routin.mytoken.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 引导弹窗状态：`visible` 控制展示；`guideRequestId` 递增表示需要打开设置并定位开关。 */
data class UsageAnalyticsPromptUiState(
    val visible: Boolean = false,
    val guideRequestId: Int = 0,
)

/**
 * 匿名使用统计引导弹窗状态机。
 * - 每个进程/页面生命周期只判定一次（主界面可见后由宿主调用 [onHostReady]）；
 * - 展示前先在存储中领取并落盘 `promptShown`，旋转/重建后不会再弹；
 * - 同意只发出引导请求，不自动开启统计开关；拒绝/关闭记录 declined。
 */
class UsageAnalyticsPromptViewModel(
    private val store: UsageAnalyticsPromptStore,
) : ViewModel() {

    private val _state = MutableStateFlow(UsageAnalyticsPromptUiState())
    val state: StateFlow<UsageAnalyticsPromptUiState> = _state

    private var hostReadyHandled = false

    fun onHostReady() {
        if (hostReadyHandled) return
        hostReadyHandled = true
        launchSafely {
            if (store.claimPrompt()) {
                _state.update { it.copy(visible = true) }
            }
        }
    }

    /** 「愿意，去开启」：关闭弹窗并请求宿主导航到设置页打开更新设置弹窗；不打开开关。 */
    fun accept() {
        if (!_state.value.visible) return
        _state.update { it.copy(visible = false, guideRequestId = it.guideRequestId + 1) }
        launchSafely { store.markPromptAccepted() }
    }

    /** 「暂不开启」或关闭弹窗：仅关闭并记录拒绝，不导航、不改开关。 */
    fun decline() {
        if (!_state.value.visible) return
        _state.update { it.copy(visible = false) }
        launchSafely { store.markPromptDeclined() }
    }

    private fun launchSafely(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // 持久化失败不应阻塞弹窗交互；promptShown 已在领取时写入，不会重复打扰。
            }
        }
    }
}
