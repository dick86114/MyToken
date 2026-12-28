package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.core.diagnostics.AppLogLevel
import ai.routin.mytoken.data.preferences.UpdateChangelogClaimResult
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 更新后更新日志弹窗状态：`visible` 控制展示，`donationVisible` 控制赞赏覆盖层。 */
data class UpdateChangelogUiState(
    val visible: Boolean = false,
    val donationVisible: Boolean = false,
    /** 首次判定是否已完成（成功、跳过或失败都算完成），用于放行串行的匿名统计引导。 */
    val decisionCompleted: Boolean = false,
    val currentVersionName: String = "",
    val previousVersionName: String? = null,
    val content: UpdateChangelogContent? = null,
)

/**
 * 更新后首次启动展示当前版本更新日志的状态机（与 `UsageAnalyticsPromptViewModel` 同构）。
 *
 * - 每个 ViewModel 只判定一次（宿主在主界面空闲后调用 [onHostReady]）；
 * - 展示前先由 store 在单次 DataStore edit 中领取并写入当前版本基线；
 * - 命中离线更新日志且存在可展示条目才设为 visible，缺条目/空日志/失败都不弹空窗；
 * - 旋转/重建时 ViewModel 存活不重放，进程重启后同版本领取返回 Skip；
 * - 与匿名统计引导串行互斥：由宿主用 `decisionCompleted && !visible` 门控。
 */
class UpdateChangelogPromptViewModel(
    private val store: UpdateChangelogPromptStore,
    private val repository: UpdateChangelogRepository,
    private val currentVersionCode: Long,
    private val currentVersionName: String,
    private val isFreshInstall: Boolean,
    /** 仅 debug 包：强制展示当前版本内置日志（不写基线），便于截图/验收。 */
    private val forceShow: Boolean = false,
    /** 仅 debug 包：完全跳过判定与弹窗。 */
    private val suppress: Boolean = false,
) : ViewModel() {

    private val _state = MutableStateFlow(
        UpdateChangelogUiState(currentVersionName = currentVersionName)
    )
    val state: StateFlow<UpdateChangelogUiState> = _state

    private var hostReadyHandled = false

    fun onHostReady() {
        if (hostReadyHandled) return
        hostReadyHandled = true
        if (suppress) {
            _state.update { it.copy(decisionCompleted = true) }
            return
        }
        viewModelScope.launch {
            var pending: PendingDisplay? = null
            var stage = "claim"
            try {
                if (forceShow) {
                    stage = "content"
                    val content = repository.loadCurrentContent(currentVersionCode, currentVersionName)
                    if (content != null && content.items.isNotEmpty()) {
                        pending = PendingDisplay(previousVersionName = null, content = content)
                    }
                } else {
                    val claim = store.claimPrompt(
                        currentVersionCode = currentVersionCode,
                        currentVersionName = currentVersionName,
                        isFreshInstall = isFreshInstall,
                    )
                    if (claim is UpdateChangelogClaimResult.Show) {
                        stage = "content"
                        val content = repository.loadCurrentContent(
                            currentVersionCode,
                            currentVersionName,
                        )
                        if (content != null && content.items.isNotEmpty()) {
                            pending = PendingDisplay(
                                previousVersionName = claim.previousVersionName,
                                content = content,
                            )
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // 只记录阶段与异常类型，不包含版本名外的任何敏感信息。
                val event = if (stage == "claim") {
                    "update_changelog_prompt_claim_failed"
                } else {
                    "update_changelog_prompt_content_failed"
                }
                AppLog.log(
                    AppLogLevel.Warning,
                    event,
                    "stage=$stage,error=${failure.javaClass.simpleName}",
                )
            } finally {
                val display = pending
                _state.update { current ->
                    current.copy(
                        decisionCompleted = true,
                        visible = display != null,
                        donationVisible = false,
                        previousVersionName = display?.previousVersionName,
                        content = display?.content,
                    )
                }
            }
        }
    }

    fun openDonation() {
        if (!_state.value.visible) return
        _state.update { it.copy(donationVisible = true) }
    }

    fun closeDonation() {
        if (!_state.value.visible) return
        _state.update { it.copy(donationVisible = false) }
    }

    /** 「知道了」/返回/点外部关闭更新日志弹窗；claim 时已落盘，不再额外写存储。 */
    fun dismiss() {
        if (!_state.value.visible) return
        _state.update { it.copy(visible = false, donationVisible = false) }
    }

    private data class PendingDisplay(
        val previousVersionName: String?,
        val content: UpdateChangelogContent,
    )
}
