package ai.routin.mytoken

import ai.routin.mytoken.core.notifications.NotificationChannels
import ai.routin.mytoken.core.refresh.LegacyRefreshCleanup
import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.core.diagnostics.AppLogLevel
import ai.routin.mytoken.diagnostics.CrashLogWriter
import ai.routin.mytoken.widget.WidgetConfigStore
import ai.routin.mytoken.widget.WidgetPresence
import ai.routin.mytoken.widget.WidgetRefreshScheduler
import ai.routin.mytoken.widget.WidgetSnapshotWriter
import ai.routin.mytoken.widget.WidgetUpdateDispatcher
import ai.routin.mytoken.widget.syncWidgetsOnCredentialChanges
import ai.routin.mytoken.widget.syncWidgetsOnUsageChanges
import android.app.Application
import android.content.res.Configuration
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
        lastNightMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        lastFontScale = resources.configuration.fontScale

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
        // 启动时按真实存在的组件同步自动刷新周期任务，并预热单一快照仓库。
        appScope.launch {
            runCatching { WidgetRefreshScheduler.sync(this@MyTokenApplication) }
            runCatching { WidgetSnapshotWriter.syncFromGraph(this@MyTokenApplication) }
            if (WidgetPresence.hasAnyWidgets(this@MyTokenApplication)) {
                runCatching { WidgetUpdateDispatcher.updateAll(this@MyTokenApplication) }
            }
        }
        // 应用内切换主题家族后：刷新快照里的家族字段并重绘全部组件。
        appScope.launch {
            graph.displaySettingsStore.settings
                .map { it.themeFamily }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    if (WidgetPresence.hasAnyWidgets(this@MyTokenApplication)) {
                        runCatching { WidgetSnapshotWriter.syncFromGraph(this@MyTokenApplication) }
                        runCatching { WidgetUpdateDispatcher.updateAll(this@MyTokenApplication) }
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
        // 主应用刷新完成后写入快照并直接重绘组件（应用内刷新联动）。
        appScope.syncWidgetsOnUsageChanges(
            states = graph.refreshUseCase.states,
            redrawAll = {
                WidgetSnapshotWriter.syncFromGraph(this@MyTokenApplication)
                if (WidgetPresence.hasAnyWidgets(this@MyTokenApplication)) {
                    WidgetUpdateDispatcher.updateAll(this@MyTokenApplication)
                }
            },
        )
        // 凭证删除/启停/改名后清理失效的组件配置，同步快照并立即重绘（含删除最后一条的场景）。
        val widgetConfigStore = WidgetConfigStore(this)
        appScope.syncWidgetsOnCredentialChanges(
            credentials = graph.credentialRepository.observeCredentials(),
            pruneConfig = { existingIds -> widgetConfigStore.pruneMissingCredentials(existingIds) },
            redrawAll = {
                WidgetSnapshotWriter.syncFromGraph(this@MyTokenApplication)
                if (WidgetPresence.hasAnyWidgets(this@MyTokenApplication)) {
                    WidgetUpdateDispatcher.updateAll(this@MyTokenApplication)
                }
            },
        )
    }

    private var lastNightMode: Int = -1
    private var lastFontScale: Float = -1f

    /** 系统夜间模式或字体缩放切换时实时重绘（FollowApp 外观 = SYSTEM 语义）。 */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val nightMode = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val fontScale = newConfig.fontScale
        val changed = nightMode != lastNightMode || fontScale != lastFontScale
        if (!changed) return
        lastNightMode = nightMode
        lastFontScale = fontScale
        if (!WidgetPresence.hasAnyWidgets(this)) return
        appScope.launch {
            runCatching { WidgetUpdateDispatcher.updateAll(this@MyTokenApplication) }
        }
    }
}
