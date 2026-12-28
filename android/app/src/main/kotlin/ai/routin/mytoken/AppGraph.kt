package ai.routin.mytoken

import ai.routin.mytoken.analytics.AndroidUsageAnalyticsDeviceInfo
import ai.routin.mytoken.analytics.AppPreferencesUsageAnalyticsStore
import ai.routin.mytoken.analytics.HttpUrlConnectionUsageAnalyticsTransport
import ai.routin.mytoken.analytics.UsageAnalyticsReporter
import ai.routin.mytoken.core.security.AndroidKeystoreSecretStore
import ai.routin.mytoken.data.alerts.DataStoreAlertStateStore
import ai.routin.mytoken.data.alerts.DataStoreCredentialAlertThresholdStore
import ai.routin.mytoken.data.local.MyTokenDatabase
import ai.routin.mytoken.data.preferences.AppPreferencesRepository
import ai.routin.mytoken.data.preferences.UpdateChangelogPromptPolicy
import ai.routin.mytoken.data.repository.CredentialRepositoryImpl
import ai.routin.mytoken.domain.usage.RefreshCredentialsUseCase
import ai.routin.mytoken.feature.credentials.CredentialDeletionUseCase
import ai.routin.mytoken.feature.credentials.DataStoreCredentialOrderStore
import ai.routin.mytoken.feature.settings.AppPreferencesNotificationSettingsStore
import ai.routin.mytoken.feature.settings.AppPreferencesRefreshSettingsStore
import ai.routin.mytoken.feature.settings.AppPreferencesUpdateChangelogPromptStore
import ai.routin.mytoken.feature.settings.AppPreferencesUpdateSettingsStore
import ai.routin.mytoken.feature.settings.AppPreferencesUsageAnalyticsPromptStore
import ai.routin.mytoken.feature.settings.AssetUpdateChangelogRepository
import ai.routin.mytoken.feature.settings.DataStoreDisplaySettingsStore
import ai.routin.mytoken.feature.settings.UpdateChangelogPromptStore
import ai.routin.mytoken.feature.settings.UpdateChangelogRepository
import ai.routin.mytoken.feature.settings.UsageAnalyticsPromptStore
import ai.routin.mytoken.feature.serversync.DataStoreServerSyncSettingsStore
import ai.routin.mytoken.feature.serversync.ServerSyncClient
import ai.routin.mytoken.feature.serversync.ServerSyncRepositoryImpl
import ai.routin.mytoken.feature.serversync.ServerSyncSettingsStore
import ai.routin.mytoken.feature.transfer.TransferClient
import ai.routin.mytoken.feature.transfer.TransferRepositoryImpl
import ai.routin.mytoken.provider.defaultUsageProviders
import ai.routin.mytoken.security.KeystoreGitHubTokenStore
import ai.routin.mytoken.update.GitHubAppUpdateController
import android.content.Context
import androidx.room.Room
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 当前安装版本：版本名/版本号与是否全新安装（时间戳未知或差值 ≤10 秒视为全新安装）。 */
data class AppVersionInfo(
    val versionName: String,
    val versionCode: Long,
    val isFreshInstall: Boolean,
)

/**
 * Hand-rolled app graph (a full DI framework is out of scope for Task 9; Task 11 may
 * revisit the wiring when the navigation layer is rebuilt).
 */
class AppGraph(
    context: Context,
    private val preferencesRepository: AppPreferencesRepository =
        AppPreferencesRepository(context.applicationContext),
    private val usageAnalyticsPromptStoreOverride: UsageAnalyticsPromptStore? = null,
    private val updateChangelogPromptStoreOverride: UpdateChangelogPromptStore? = null,
    private val updateChangelogRepositoryOverride: UpdateChangelogRepository? = null,
    private val appVersionInfoProvider: (() -> AppVersionInfo)? = null,
) {

    private val appContext = context.applicationContext

    /** 打开应用刷新每次进程只触发一次，配置变化重建 Activity 保持静默。 */
    internal val openAppRefreshGate = OpenAppRefreshGate()

    /** 匿名使用统计上报独立于主流程，全部在 IO 协程静默执行。 */
    private val usageAnalyticsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val usageAnalyticsLaunchRequested = AtomicBoolean(false)

    val database: MyTokenDatabase by lazy {
        Room.databaseBuilder(appContext, MyTokenDatabase::class.java, MyTokenDatabase.NAME)
            .addMigrations(MyTokenDatabase.MIGRATION_1_2, MyTokenDatabase.MIGRATION_2_3)
            .build()
    }

    val credentialRepository: CredentialRepositoryImpl by lazy {
        CredentialRepositoryImpl(database, AndroidKeystoreSecretStore(appContext))
    }

    val providers: Map<ai.routin.mytoken.domain.model.ProviderId, ai.routin.mytoken.domain.usage.UsageProvider> by lazy {
        defaultUsageProviders()
    }

    /**
     * Live source of the user's health thresholds (global + per-credential overrides).
     * [MyTokenApplication] keeps it in sync with the settings DataStore flows.
     */
    val healthThresholdSource: AppUsageHealthThresholdSource = AppUsageHealthThresholdSource()

    val refreshUseCase: RefreshCredentialsUseCase by lazy {
        RefreshCredentialsUseCase(
            repository = credentialRepository,
            providers = providers,
            healthThresholdSource = healthThresholdSource,
        )
    }

    val credentialOrderStore: DataStoreCredentialOrderStore by lazy {
        DataStoreCredentialOrderStore(appContext)
    }

    /** 单凭证删除入口：仓库删除成功后再清理排序/阈值覆盖等附属状态。 */
    val credentialDeletionUseCase: CredentialDeletionUseCase by lazy {
        CredentialDeletionUseCase(
            repository = credentialRepository,
            orderStore = credentialOrderStore,
            alertThresholdStore = credentialAlertThresholdStore,
        )
    }

    val displaySettingsStore: DataStoreDisplaySettingsStore by lazy {
        DataStoreDisplaySettingsStore(appContext)
    }

    /** 匿名使用统计引导弹窗状态与决定记录；复用设置 DataStore。 */
    val usageAnalyticsPromptStore: UsageAnalyticsPromptStore by lazy {
        usageAnalyticsPromptStoreOverride
            ?: AppPreferencesUsageAnalyticsPromptStore(preferencesRepository)
    }

    /** 更新后更新日志弹窗的原子领取与基线落盘；复用设置 DataStore。 */
    val updateChangelogPromptStore: UpdateChangelogPromptStore by lazy {
        updateChangelogPromptStoreOverride
            ?: AppPreferencesUpdateChangelogPromptStore(preferencesRepository)
    }

    /** 当前版本离线内置更新日志（assets/android_changelog.json）。 */
    val updateChangelogRepository: UpdateChangelogRepository by lazy {
        updateChangelogRepositoryOverride
            ?: AssetUpdateChangelogRepository(appContext)
    }

    /** 读取一次 PackageInfo：版本名/版本号与全新安装判定；读取失败时版本号 0 按全新安装处理。 */
    val appVersionInfo: AppVersionInfo
        get() = appVersionInfoProvider?.invoke() ?: readAppVersionInfo()

    private fun readAppVersionInfo(): AppVersionInfo {
        val info = runCatching {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        }.getOrNull()
        val freshInstall = info == null ||
            UpdateChangelogPromptPolicy.isFreshInstall(info.firstInstallTime, info.lastUpdateTime)
        return AppVersionInfo(
            versionName = info?.versionName ?: "0.1.0",
            versionCode = info?.longVersionCode ?: 0L,
            isFreshInstall = freshInstall,
        )
    }

    val launcherIconController: LauncherIconController by lazy {
        LauncherIconController(appContext)
    }

    val refreshSettingsStore: AppPreferencesRefreshSettingsStore by lazy {
        AppPreferencesRefreshSettingsStore(preferencesRepository)
    }

    val updateSettingsStore: AppPreferencesUpdateSettingsStore by lazy {
        AppPreferencesUpdateSettingsStore(preferencesRepository)
    }

    val gitHubTokenStore: KeystoreGitHubTokenStore by lazy {
        KeystoreGitHubTokenStore(
            AndroidKeystoreSecretStore(appContext, keyAliasPrefix = "mytoken.githubToken.")
        )
    }

    val notificationSettingsStore: AppPreferencesNotificationSettingsStore by lazy {
        AppPreferencesNotificationSettingsStore(preferencesRepository)
    }

    val alertStateStore: DataStoreAlertStateStore by lazy {
        DataStoreAlertStateStore(appContext)
    }

    val credentialAlertThresholdStore: DataStoreCredentialAlertThresholdStore by lazy {
        DataStoreCredentialAlertThresholdStore(appContext)
    }

    val usageAlertDispatcher: UsageAlertDispatcher by lazy {
        UsageAlertDispatcher(
            context = appContext,
            repository = credentialRepository,
            states = refreshUseCase.states,
            alertStateStore = alertStateStore,
            notificationSettingsStore = notificationSettingsStore,
            credentialAlertThresholdStore = credentialAlertThresholdStore,
        )
    }

    val transferRepository: TransferRepositoryImpl by lazy {
        TransferRepositoryImpl(TransferClient(), credentialRepository)
    }

    val serverSyncSettingsStore: ServerSyncSettingsStore by lazy {
        DataStoreServerSyncSettingsStore(
            context = appContext,
            // 复用 Keystore AES-GCM 加密存储；独立 alias 前缀避免与凭证密钥混淆。
            secretStore = AndroidKeystoreSecretStore(
                context = appContext,
                keyAliasPrefix = "mytoken.serverSync.password.",
            ),
        )
    }

    val serverSyncRepository: ServerSyncRepositoryImpl by lazy {
        ServerSyncRepositoryImpl(
            fetcher = ServerSyncClient(),
            credentialRepository = credentialRepository,
            credentialOrderProvider = { credentialOrderStore.order.first() },
            deleteCredential = { id -> credentialDeletionUseCase.delete(id) },
        )
    }

    val appUpdateController: GitHubAppUpdateController by lazy {
        val packageInfo = runCatching {
            appContext.packageManager
                .getPackageInfo(appContext.packageName, 0)
        }.getOrNull()
        val versionName = packageInfo?.versionName ?: "0.1.0"
        // latest.json 用 versionCode 判断新旧；取不到时传 0，控制器退回版本名比较。
        val versionCode = packageInfo?.longVersionCode ?: 0L

        GitHubAppUpdateController(
            context = appContext,
            currentVersionName = versionName,
            currentVersionCode = versionCode,
            cacheStore = ai.routin.mytoken.feature.settings.AppPreferencesReleaseNotesCacheStore(
                preferencesRepository
            ),
            gitHubTokenProvider = { gitHubTokenStore.readToken() },
        )
    }

    /**
     * 匿名使用统计上报器：默认关闭，仅在用户主动开启开关后发送匿名心跳。
     * 复用设置 DataStore 持久化开关、installId、上次尝试时间与版本。
     */
    val usageAnalyticsReporter: UsageAnalyticsReporter by lazy {
        val packageInfo = runCatching {
            appContext.packageManager
                .getPackageInfo(appContext.packageName, 0)
        }.getOrNull()
        UsageAnalyticsReporter(
            transport = HttpUrlConnectionUsageAnalyticsTransport(),
            store = AppPreferencesUsageAnalyticsStore(preferencesRepository),
            deviceInfo = AndroidUsageAnalyticsDeviceInfo(),
            appVersion = packageInfo?.versionName ?: "0.1.0",
            versionCode = packageInfo?.longVersionCode ?: 0L,
        )
    }

    /** 应用启动后非阻塞尝试上报一次；每次进程只触发一次，失败静默。 */
    fun startUsageAnalyticsOnLaunch() {
        if (!usageAnalyticsLaunchRequested.compareAndSet(false, true)) return
        usageAnalyticsScope.launch {
            try {
                usageAnalyticsReporter.reportOnLaunch()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // 匿名统计失败必须静默，不影响启动、更新检查或任何页面。
            }
        }
    }

    /** 用户在设置中打开开关时立即尝试上报一次（同一次运行不重复）。 */
    fun triggerUsageAnalyticsOnEnable() {
        usageAnalyticsScope.launch {
            try {
                usageAnalyticsReporter.reportOnEnable()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // 同启动路径：所有异常静默，策略细节由 reporter 记录脱敏日志。
            }
        }
    }
}
