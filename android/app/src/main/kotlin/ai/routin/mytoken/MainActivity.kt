package ai.routin.mytoken

import android.Manifest
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import ai.routin.mytoken.core.ui.MyTokenDecoration
import ai.routin.mytoken.core.ui.MyTokenTheme
import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import ai.routin.mytoken.feature.settings.AppThemeMode
import ai.routin.mytoken.feature.settings.DisplaySettings
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.app.NotificationManagerCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.util.UUID

/** 单 Activity Compose 宿主：首页承载双侧工具抽屉，并连接真实仓库与供应商。 */
class MainActivity : ComponentActivity() {

    private val pendingCredentialId = mutableStateOf<UUID?>(null)
    private val debugForceUpdate = mutableStateOf(false)
    private val debugSuppressUpdate = mutableStateOf(false)
    /** 仅 debug 包使用：强制展示/隐藏更新后更新日志弹窗，便于截图与真机验收。 */
    private val debugForceChangelog = mutableStateOf(false)
    private val debugSuppressChangelog = mutableStateOf(false)
    /** 仅 debug 包使用：截图/验收时通过 adb extra 临时覆盖外观与主题配色。 */
    private val debugThemeMode = mutableStateOf<AppThemeMode?>(null)
    private val debugThemeFamily = mutableStateOf<MyTokenThemeFamily?>(null)
    private val debugDecoration = mutableStateOf<MyTokenDecoration?>(null)

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* silent: status is visible in Settings */ }

    /** Recomputed on every ON_RESUME so returning from system settings updates the
     *  Settings page without recreating the activity. */
    private val notificationPermissionGranted: MutableState<Boolean> = mutableStateOf(true)

    private val permissionRefreshObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_RESUME) {
            notificationPermissionGranted.value =
                NotificationManagerCompat.from(this).areNotificationsEnabled()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        lifecycle.addObserver(permissionRefreshObserver)
        notificationPermissionGranted.value =
            NotificationManagerCompat.from(this).areNotificationsEnabled()
        val graph = (application as MyTokenApplication).graph
        graph.appUpdateController.checkForUpdatesOnLaunch()
        pendingCredentialId.value = parseCredentialId(intent)
        debugForceUpdate.value = readDebugForceUpdate(intent)
        debugSuppressUpdate.value = readDebugSuppressUpdate(intent)
        debugForceChangelog.value = readDebugForceChangelog(intent)
        debugSuppressChangelog.value = readDebugSuppressChangelog(intent)
        debugThemeMode.value = readDebugThemeMode(intent)
        debugThemeFamily.value = readDebugThemeFamily(intent)
        debugDecoration.value = readDebugDecoration(intent)
        val versionInfo = graph.appVersionInfo
        val appVersion = versionInfo.versionName
        setContent {
            val displaySettings by graph.displaySettingsStore.settings
                .collectAsState(initial = DisplaySettings())
            val themeMode = debugThemeMode.value ?: displaySettings.themeMode
            val themeFamily = debugThemeFamily.value ?: displaySettings.themeFamily
            val decoration = debugDecoration.value ?: displaySettings.decoration
            val darkTheme = when (themeMode) {
                AppThemeMode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK -> true
            }
            val view = LocalView.current
            SideEffect {
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
                WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !darkTheme
            }
            MyTokenTheme(
                darkTheme = darkTheme,
                themeFamily = themeFamily,
                decoration = decoration,
            ) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    MyTokenApp(
                        graph = graph,
                        appVersion = appVersion,
                        versionInfo = versionInfo,
                        openCredentialId = pendingCredentialId.value,
                        onOpenCredentialConsumed = { pendingCredentialId.value = null },
                        notificationPermissionGranted = notificationPermissionGranted.value,
                        debugForceUpdate = debugForceUpdate.value,
                        debugSuppressUpdate = debugSuppressUpdate.value,
                        debugForceChangelog = debugForceChangelog.value,
                        debugSuppressChangelog = debugSuppressChangelog.value,
                        onRequestNotificationPermission = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingCredentialId.value = parseCredentialId(intent)
        debugForceUpdate.value = readDebugForceUpdate(intent)
        debugSuppressUpdate.value = readDebugSuppressUpdate(intent)
        debugForceChangelog.value = readDebugForceChangelog(intent)
        debugSuppressChangelog.value = readDebugSuppressChangelog(intent)
        debugThemeMode.value = readDebugThemeMode(intent)
        debugThemeFamily.value = readDebugThemeFamily(intent)
        debugDecoration.value = readDebugDecoration(intent)
    }

    /** 只有 debuggable 包接受该 extra，release 包即使被传入也不会显示假更新。 */
    private fun readDebugForceUpdate(intent: Intent?): Boolean {
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return debuggable && intent?.getBooleanExtra(EXTRA_DEBUG_FORCE_UPDATE, false) == true
    }

    private fun readDebugSuppressUpdate(intent: Intent?): Boolean {
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return debuggable && intent?.getBooleanExtra(EXTRA_DEBUG_SUPPRESS_UPDATE, false) == true
    }

    /** 只有 debuggable 包接受该 extra，release 包即使被传入也不会展示强制更新日志弹窗。 */
    private fun readDebugForceChangelog(intent: Intent?): Boolean {
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return debuggable && intent?.getBooleanExtra(EXTRA_DEBUG_FORCE_CHANGELOG, false) == true
    }

    private fun readDebugSuppressChangelog(intent: Intent?): Boolean {
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return debuggable && intent?.getBooleanExtra(EXTRA_DEBUG_SUPPRESS_CHANGELOG, false) == true
    }

    private fun readDebugThemeMode(intent: Intent?): AppThemeMode? {
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return null
        return when (intent?.getStringExtra(EXTRA_DEBUG_THEME_MODE)) {
            "light" -> AppThemeMode.LIGHT
            "dark" -> AppThemeMode.DARK
            "system" -> AppThemeMode.SYSTEM
            else -> null
        }
    }

    private fun readDebugThemeFamily(intent: Intent?): MyTokenThemeFamily? {
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return null
        val raw = intent?.getStringExtra(EXTRA_DEBUG_THEME_FAMILY)
        return MyTokenThemeFamily.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
    }

    private fun readDebugDecoration(intent: Intent?): MyTokenDecoration? {
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return null
        val raw = intent?.getStringExtra(EXTRA_DEBUG_DECORATION) ?: return null
        return MyTokenDecoration.entries.firstOrNull { it.storageValue == raw }
    }

    companion object {
        const val ACTION_OPEN_CREDENTIAL = "ai.routin.mytoken.action.OPEN_CREDENTIAL"
        const val EXTRA_CREDENTIAL_ID = "credentialId"

        /**
         * 安全解析 `credentialId` extra：通知/组件/旧版启动器可能传入畸形值，
         * 解析失败一律忽略，绝不让异常逃逸到 onCreate/onNewIntent。
         */
        internal fun parseCredentialId(intent: Intent?): UUID? = runCatching {
            intent?.getStringExtra(EXTRA_CREDENTIAL_ID)
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?.let(UUID::fromString)
        }.getOrNull()
        const val EXTRA_DEBUG_FORCE_UPDATE = "debugForceUpdate"
        const val EXTRA_DEBUG_SUPPRESS_UPDATE = "debugSuppressUpdate"
        const val EXTRA_DEBUG_FORCE_CHANGELOG = "debugForceChangelog"
        const val EXTRA_DEBUG_SUPPRESS_CHANGELOG = "debugSuppressChangelog"
        const val EXTRA_DEBUG_THEME_MODE = "debugThemeMode"
        const val EXTRA_DEBUG_THEME_FAMILY = "debugThemeFamily"
        const val EXTRA_DEBUG_DECORATION = "debugDecoration"
    }
}
