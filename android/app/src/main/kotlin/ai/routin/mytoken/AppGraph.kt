package ai.routin.mytoken

import ai.routin.mytoken.core.security.AndroidKeystoreSecretStore
import ai.routin.mytoken.data.alerts.DataStoreAlertStateStore
import ai.routin.mytoken.data.alerts.DataStoreCredentialAlertThresholdStore
import ai.routin.mytoken.data.local.MyTokenDatabase
import ai.routin.mytoken.data.preferences.AppPreferencesRepository
import ai.routin.mytoken.data.repository.CredentialRepositoryImpl
import ai.routin.mytoken.domain.usage.RefreshCredentialsUseCase
import ai.routin.mytoken.feature.credentials.CredentialDeletionUseCase
import ai.routin.mytoken.feature.credentials.DataStoreCredentialOrderStore
import ai.routin.mytoken.feature.settings.AppPreferencesNotificationSettingsStore
import ai.routin.mytoken.feature.settings.AppPreferencesRefreshSettingsStore
import ai.routin.mytoken.feature.settings.AppPreferencesUpdateSettingsStore
import ai.routin.mytoken.feature.settings.DataStoreDisplaySettingsStore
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
import kotlinx.coroutines.flow.first

/**
 * Hand-rolled app graph (a full DI framework is out of scope for Task 9; Task 11 may
 * revisit the wiring when the navigation layer is rebuilt).
 */
class AppGraph(context: Context) {

    private val appContext = context.applicationContext

    /** 打开应用刷新每次进程只触发一次，配置变化重建 Activity 保持静默。 */
    internal val openAppRefreshGate = OpenAppRefreshGate()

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

    val launcherIconController: LauncherIconController by lazy {
        LauncherIconController(appContext)
    }

    val refreshSettingsStore: AppPreferencesRefreshSettingsStore by lazy {
        AppPreferencesRefreshSettingsStore(AppPreferencesRepository(appContext))
    }

    val updateSettingsStore: AppPreferencesUpdateSettingsStore by lazy {
        AppPreferencesUpdateSettingsStore(AppPreferencesRepository(appContext))
    }

    val gitHubTokenStore: KeystoreGitHubTokenStore by lazy {
        KeystoreGitHubTokenStore(
            AndroidKeystoreSecretStore(appContext, keyAliasPrefix = "mytoken.githubToken.")
        )
    }

    val notificationSettingsStore: AppPreferencesNotificationSettingsStore by lazy {
        AppPreferencesNotificationSettingsStore(AppPreferencesRepository(appContext))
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
                AppPreferencesRepository(appContext)
            ),
            mirrorBaseProvider = {
                AppPreferencesRepository(appContext)
                    .updatePreferences
                    .first()
                    .updateMirrorBase
                    .takeIf { it.isNotBlank() }
            },
            gitHubTokenProvider = { gitHubTokenStore.readToken() },
        )
    }
}
