package ai.routin.mytoken.widget

import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.core.diagnostics.AppLogLevel

/**
 * 保存组件配置：同步落盘 → 立即标记刷新中并直接重绘 → 入队一次刷新 → 同步自动刷新调度。
 * 所有步骤都是尽力而为且同步返回，不阻塞配置页关闭返回桌面。
 */
internal class WidgetConfigurationSaveUseCase(
    private val save: (Int, WidgetConfig) -> Unit,
    private val markRefreshing: () -> Unit,
    private val redrawWidget: (Int) -> Unit,
    private val enqueueRefresh: (Int) -> Unit,
    private val syncAutoRefresh: () -> Unit,
    private val log: (WidgetConfig) -> Unit = {},
) {
    fun apply(appWidgetId: Int, config: WidgetConfig) {
        save(appWidgetId, config)
        log(config)
        runCatching { markRefreshing() }
        runCatching { redrawWidget(appWidgetId) }
        runCatching { enqueueRefresh(appWidgetId) }
        runCatching { syncAutoRefresh() }
    }
}

internal fun logWidgetConfigSaved(config: WidgetConfig) {
    AppLog.log(
        AppLogLevel.Info,
        "widget_config_saved",
        "kind=${config.kind.name} theme=${config.themeMode.name} " +
            "interval=${config.autoRefreshInterval.name} " +
            "overviewSource=${config.overviewSource.name} " +
            "overviewSortMode=${config.overviewSortMode.name} " +
            "overviewOrderCount=${config.overviewOrder.size}",
    )
}
