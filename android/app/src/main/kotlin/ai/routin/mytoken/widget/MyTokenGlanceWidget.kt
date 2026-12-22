package ai.routin.mytoken.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import ai.routin.mytoken.MyTokenApplication
import ai.routin.mytoken.core.ui.MyTokenWidgetTheme
import ai.routin.mytoken.feature.settings.DisplaySettings
import kotlinx.coroutines.flow.first

/** Shared Glance shell: reads the v2 config + app theme, maps widget size, then delegates rendering. */
abstract class MyTokenGlanceWidget : GlanceAppWidget() {
    abstract val widgetKind: WidgetKind

    override val sizeMode: SizeMode = SizeMode.Responsive(
        WidgetLayoutPolicy.responsiveSizeDps
            .map { (width, height) -> DpSize(width.dp, height.dp) }
            .toSet()
    )

    abstract suspend fun makePresentation(
        context: Context,
        config: WidgetConfig,
        size: WidgetSizeKind,
    ): WidgetPresentation

    @Composable
    abstract fun Content(
        context: Context,
        config: WidgetConfig,
        theme: MyTokenWidgetTheme,
        presentation: WidgetPresentation,
    )

    final override suspend fun provideGlance(context: Context, id: GlanceId) {
        val manager = GlanceAppWidgetManager(context)
        val appWidgetId = manager.getAppWidgetId(id)
        val config = WidgetConfigStore(context).load(appWidgetId, widgetKind)
        val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(appWidgetId)
        val widthDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        val heightDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
        val size = if (widthDp <= 0 || heightDp <= 0) {
            WidgetSizeKind.Standard
        } else {
            WidgetLayoutPolicy.kindFor(widthDp, heightDp)
        }
        // 每次渲染都读取最新设置：应用内切换主题或外观后，组件下次更新即生效。
        val graph = (context.applicationContext as MyTokenApplication).graph
        val displaySettings = runCatching {
            graph.displaySettingsStore.settings.first()
        }.getOrDefault(DisplaySettings())
        val theme = WidgetThemeResolver.resolve(
            appThemeMode = displaySettings.themeMode,
            widgetThemeMode = config.themeMode,
            themeFamily = displaySettings.themeFamily,
            systemDark = WidgetThemeResolver.isSystemDark(context),
        )
        val presentation = makePresentation(context, config, size)
        provideContent {
            Content(context, config, theme, presentation)
        }
    }
}
