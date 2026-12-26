package ai.routin.mytoken

import ai.routin.mytoken.core.notifications.NotificationChannels
import ai.routin.mytoken.core.refresh.LegacyRefreshCleanup
import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.core.diagnostics.AppLogLevel
import ai.routin.mytoken.diagnostics.CrashLogWriter
import ai.routin.mytoken.widget.CredentialWidgetUpdater
import ai.routin.mytoken.widget.WidgetAutoRefreshScheduler
import ai.routin.mytoken.widget.WidgetConfigStore
import ai.routin.mytoken.widget.WidgetPresence
import ai.routin.mytoken.widget.syncWidgetsOnCredentialChanges
import ai.routin.mytoken.widget.syncWidgetsOnUsageChanges
import android.app.Application
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** 应用级依赖图；自动刷新已移除，仅清理旧版本遗留的周期任务。 */
open class MyTokenApplication : Application() {

    val graph: AppGraph by lazy { createGraph() }

    /** 默认依赖真实本地存储；单元测试可覆写为独立 DataStore 的应用子类。 */
    protected open fun createGraph(): AppGraph = AppGraph(this)

    /** 应用级作用域：配置组件后的重绘等收尾工作不绑定到 Activity 生命周期。 */
    internal val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()

        // 应用内日志：用户长按「关于」即可导出，交给开发者排查。
        AppLog.init(this)

        // 崩溃日志写到外部文件，方便无 adb 时定位；写前统一脱敏并限制大小。
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            AppLog.logThrowable("uncaught_exception", throwable)
            try {
                val dir = getExternalFilesDir(null) ?: filesDir
                CrashLogWriter.append(
                    directory = dir,
                    entry = CrashLogWriter.formatEntry(thread.name, throwable),
                )
            } catch (_: Exception) {}
            defaultHandler?.uncaughtException(thread, throwable)
        }

        NotificationChannels.ensureChannels(this)
        // 写日志是文件 IO，放到 IO 线程避免阻塞启动主线程。
        appScope.launch(Dispatchers.IO) {
            AppLog.log(
                AppLogLevel.Info,
                "app_started",
                "package=${packageName}",
            )
        }
        appScope.launch {
            runCatching { LegacyRefreshCleanup.cancel(this@MyTokenApplication) }
        }
        // 启动时按已保存组件配置同步自动刷新周期任务。
        appScope.launch {
            runCatching { WidgetAutoRefreshScheduler.sync(this@MyTokenApplication) }
        }
        // 应用内切换外观或主题家族后，桌面上的组件立即跟随重绘（无组件时跳过）。
        appScope.launch {
            graph.displaySettingsStore.settings
                .map { it.themeMode to it.themeFamily }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    if (WidgetPresence.hasAnyWidgets(this@MyTokenApplication)) {
                        runCatching {
                            CredentialWidgetUpdater.updateAll(this@MyTokenApplication)
                        }
                    }
                }
        }
        // 应用图标自愈：启动时以持久化设置为准，纠正可能不一致的 alias 状态。
        appScope.launch {
            runCatching {
                graph.launcherIconController.sync(
                    graph.displaySettingsStore.settings.first()
                )
            }
        }
        // 提醒阈值同时也是首页健康度阈值：设置变化后更新实时阈值源，并立即
        // 用现有快照重算状态（不触发网络刷新）。首页与组件会随 states 自动重绘。
        appScope.launch {
            observeUsageHealthThresholdChanges(
                settings = graph.notificationSettingsStore.settings,
                overrides = graph.credentialAlertThresholdStore.overrides,
            ) { thresholds ->
                graph.healthThresholdSource.update(thresholds)
                try {
                    graph.refreshUseCase.reapplyHealthThresholds()
                } catch (cause: CancellationException) {
                    throw cause
                } catch (_: Throwable) {
                    // 阈值重算失败不应影响应用其余部分；下次刷新会重新归一化。
                }
            }
        }
        // 主应用刷新完成后同步重绘组件；组件自身的手动刷新仍走 WorkManager。
        appScope.syncWidgetsOnUsageChanges(
            states = graph.refreshUseCase.states,
            redrawAll = { ai.routin.mytoken.widget.CredentialWidgetUpdater.updateAll(this@MyTokenApplication) },
        )
        // 凭证删除/启停/改名后清理失效的组件配置并立即重绘（含删除最后一条的场景）。
        val widgetConfigStore = WidgetConfigStore(this)
        appScope.syncWidgetsOnCredentialChanges(
            credentials = graph.credentialRepository.observeCredentials(),
            pruneConfig = { existingIds -> widgetConfigStore.pruneMissingCredentials(existingIds) },
            redrawAll = {
                if (WidgetPresence.hasAnyWidgets(this@MyTokenApplication)) {
                    CredentialWidgetUpdater.updateAll(this@MyTokenApplication)
                }
            },
        )
    }
}
