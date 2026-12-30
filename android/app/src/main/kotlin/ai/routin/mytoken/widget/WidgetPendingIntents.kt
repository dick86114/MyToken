package ai.routin.mytoken.widget

import ai.routin.mytoken.MainActivity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * 组件所有点击入口都走显式 Intent + `FLAG_IMMUTABLE`：
 * - 刷新：显式广播到本应用的 [WidgetRefreshReceiver]；
 * - 打开凭证/应用：显式 [MainActivity]；
 * - 未配置：显式打开配置 Activity（`APPWIDGET_CONFIGURE`）。
 */
object WidgetPendingIntents {
    const val ACTION_WIDGET_REFRESH = "ai.routin.mytoken.action.WIDGET_REFRESH"
    const val EXTRA_APPWIDGET_ID = AppWidgetManager.EXTRA_APPWIDGET_ID

    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    fun refresh(context: Context, appWidgetId: Int): PendingIntent {
        val intent = Intent(context, WidgetRefreshReceiver::class.java)
            .setAction(ACTION_WIDGET_REFRESH)
            .putExtra(EXTRA_APPWIDGET_ID, appWidgetId)
            .setData(Uri.parse("mytoken://widget/refresh/$appWidgetId"))
        return PendingIntent.getBroadcast(context, appWidgetId, intent, FLAGS)
    }

    fun openCredential(context: Context, credentialId: String?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(MainActivity.ACTION_OPEN_CREDENTIAL)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (credentialId != null) {
            intent.putExtra(MainActivity.EXTRA_CREDENTIAL_ID, credentialId)
            intent.data = Uri.parse("mytoken://credential/$credentialId")
        } else {
            intent.data = Uri.parse("mytoken://open")
        }
        return PendingIntent.getActivity(
            context,
            (credentialId ?: "open").hashCode(),
            intent,
            FLAGS,
        )
    }

    fun configure(context: Context, appWidgetId: Int): PendingIntent {
        val intent = Intent(context, CredentialWidgetConfigActivity::class.java)
            .setAction(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            .setData(Uri.parse("mytoken://widget/config/$appWidgetId"))
        return PendingIntent.getActivity(context, appWidgetId, intent, FLAGS)
    }
}
