package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.core.diagnostics.AppLogLevel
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
 * - 每个进程/ViewModelStoreOwner 只判定一次（主界面可见后由宿主调用 [onHostReady]）；
 * - 展示前先在存储中领取并落盘 `promptShown`，旋转/重建后（ViewModel 存活）不会重复 claim，
 *   重启后领不到资格也不会再弹；
 * - 同意只发出引导请求，不自动开启统计开关；拒绝/关闭记录 declined；
 * - 宿主完成指引后调用 [onGuideFinished] 清空一次性的 guideRequest，避免后续配置重建重放。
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
        launchSafely("claim") {
            if (store.claimPrompt()) {
                _state.update { it.copy(visible = true) }
            }
        }
    }

    /** 「愿意，去开启」：关闭弹窗并请求宿主导航到设置页打开更新设置弹窗；不打开开关。 */
    fun accept() {
        if (!_state.value.visible) return
        _state.update { it.copy(visible = false, guideRequestId = it.guideRequestId + 1) }
        launchSafely("accepted") { store.markPromptAccepted() }
    }

    /** 「暂不开启」或关闭弹窗：仅关闭并记录拒绝，不导航、不改开关。 */
    fun decline() {
        if (!_state.value.visible) return
        _state.update { it.copy(visible = false) }
        launchSafely("declined") { store.markPromptDeclined() }
    }

    /** 指引已被用户结束（拨动开关/取消/保存/关闭/返回）；只清一次性路由请求，不再持久化决定。 */
    fun onGuideFinished() {
        if (_state.value.guideRequestId == 0) return
        _state.update { it.copy(guideRequestId = 0) }
    }

    private fun launchSafely(stage: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // 持久化失败不应阻塞弹窗交互；promptShown 已在领取时写入，不会重复打扰。
                // 只记录阶段与异常类型，不含安装 ID 或其他敏感值。
                AppLog.log(
                    AppLogLevel.Warning,
                    "usage_analytics_prompt_persist_failed",
                    "stage=$stage,error=${failure.javaClass.simpleName}",
                )
            }
        }
    }
}
