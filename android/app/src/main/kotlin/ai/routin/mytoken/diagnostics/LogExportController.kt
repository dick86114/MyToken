package ai.routin.mytoken.diagnostics

import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.core.diagnostics.AppLogLevel
import ai.routin.mytoken.feature.settings.LogExportUiState
import android.content.Context
import android.content.ClipData
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 驱动「关于」长按导出日志：打包、提示结果、并按需分享。 */
class LogExportController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val exporter: LogExporter = LogExporter(context),
    private val shareLauncher: (Intent) -> Unit = { intent ->
        context.startActivity(
            Intent.createChooser(intent, "分享 MyToken 日志")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    },
    /** 日志落盘与打包都在 IO 线程执行，避免阻塞调用方（通常是主线程）。 */
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _state = MutableStateFlow<LogExportUiState>(LogExportUiState.Idle)
    val state: StateFlow<LogExportUiState> = _state.asStateFlow()

    private var lastResult: LogExportResult? = null

    fun export() {
        if (_state.value is LogExportUiState.Working) return
        val previousState = _state.value
        _state.value = LogExportUiState.Working
        val job = scope.launch {
            val outcome = try {
                withContext(ioDispatcher) {
                    AppLog.log(AppLogLevel.Info, "log_export_started", null)
                    runCatching { exporter.export() }
                        .onSuccess { result ->
                            AppLog.log(
                                AppLogLevel.Info,
                                "log_export_succeeded",
                                "file=${result.fileName} entries=${result.includedEntries.size} location=${result.savedLocation}",
                            )
                        }
                        .onFailure { error ->
                            // 取消（如离开页面/作用域销毁）不是导出失败：继续传播，不记为失败日志。
                            if (error is CancellationException) throw error
                            AppLog.logThrowable("log_export_failed", error)
                        }
                }
            } catch (cancelled: CancellationException) {
                _state.value = previousState
                throw cancelled
            }
            outcome.fold(
                onSuccess = { result ->
                    lastResult = result
                    _state.value = LogExportUiState.Done(
                        fileName = result.fileName,
                        savedLocation = result.savedLocation,
                        sizeBytes = result.sizeBytes,
                    )
                },
                onFailure = { error ->
                    _state.value = LogExportUiState.Failed(error.message ?: "导出日志失败")
                },
            )
        }
        // 协程若在启动前/挂起期间被取消，try/catch 可能来不及执行；完成回调兜底恢复原状态。
        job.invokeOnCompletion { cause ->
            if (cause is CancellationException && _state.value is LogExportUiState.Working) {
                _state.value = previousState
            }
        }
    }

    fun share() {
        val result = lastResult ?: return
        runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.update.fileprovider",
                result.shareFile,
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "MyToken 诊断日志 ${result.fileName}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                // 分享面板与目标应用都通过 clipData 取授权，否则对方读不到这个文件。
                clipData = ClipData.newUri(context.contentResolver, result.fileName, uri)
            }
            shareLauncher(intent)
        }.onFailure { error ->
            _state.value = LogExportUiState.Failed("分享失败：${error.message ?: "无法打开分享面板"}")
        }
    }

    fun dismiss() {
        _state.value = LogExportUiState.Idle
    }
}
