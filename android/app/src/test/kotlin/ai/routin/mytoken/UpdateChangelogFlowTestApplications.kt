package ai.routin.mytoken

import ai.routin.mytoken.data.preferences.AppPreferencesRepository
import ai.routin.mytoken.data.preferences.UpdateChangelogClaimResult
import ai.routin.mytoken.feature.settings.AppPreferencesUpdateChangelogPromptStore
import ai.routin.mytoken.feature.settings.AppPreferencesUsageAnalyticsPromptStore
import ai.routin.mytoken.feature.settings.UpdateChangelogCategory
import ai.routin.mytoken.feature.settings.UpdateChangelogContent
import ai.routin.mytoken.feature.settings.UpdateChangelogItem
import ai.routin.mytoken.feature.settings.UpdateChangelogPromptState
import ai.routin.mytoken.feature.settings.UpdateChangelogPromptStore
import ai.routin.mytoken.feature.settings.UpdateChangelogRepository
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking

/** 更新日志弹窗端到端流程测试用的计数 store 包装。 */
class CountingUpdateChangelogPromptStore(
    private val delegate: UpdateChangelogPromptStore,
) : UpdateChangelogPromptStore {
    val claimCalls = AtomicInteger(0)

    override val state: Flow<UpdateChangelogPromptState>
        get() = delegate.state

    override suspend fun claimPrompt(
        currentVersionCode: Long,
        currentVersionName: String,
        isFreshInstall: Boolean,
    ): UpdateChangelogClaimResult {
        claimCalls.incrementAndGet()
        return delegate.claimPrompt(currentVersionCode, currentVersionName, isFreshInstall)
    }
}

/** 流程测试固定返回离线更新日志内容，避免仓库内置 asset 随发版变化影响测试。 */
class StaticUpdateChangelogRepository(
    var content: UpdateChangelogContent? = defaultContent(),
) : UpdateChangelogRepository {
    val loadCalls = AtomicInteger(0)

    override suspend fun loadCurrentContent(
        versionCode: Long,
        versionName: String,
    ): UpdateChangelogContent? {
        loadCalls.incrementAndGet()
        return content
    }

    companion object {
        fun defaultContent(): UpdateChangelogContent = UpdateChangelogContent(
            versionName = "6.6.4",
            versionCode = 6604L,
            publishedAt = "2026-12-28T00:00:00Z",
            items = listOf(
                UpdateChangelogItem(
                    UpdateChangelogCategory.Added,
                    "每次更新后首次启动自动展示当前版本更新日志",
                ),
                UpdateChangelogItem(
                    UpdateChangelogCategory.Added,
                    "更新日志弹窗底部加入「赞赏」入口",
                ),
                UpdateChangelogItem(
                    UpdateChangelogCategory.Improved,
                    "更新日志随版本离线内置，无网络也可查看",
                ),
                UpdateChangelogItem(
                    UpdateChangelogCategory.Fixed,
                    "部分场景下打开设置页更新设置弹层后滚动位置异常",
                ),
            ),
        )
    }
}

abstract class ChangelogFlowTestApplicationBase : MyTokenApplication() {
    private val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    val testDataStore: DataStore<Preferences> by lazy {
        PreferenceDataStoreFactory.create(
            scope = storeScope,
            produceFile = {
                File(
                    cacheDir,
                    "changelog-flow-${javaClass.simpleName}-${System.nanoTime()}.preferences_pb",
                )
            },
        )
    }

    val testRepository: AppPreferencesRepository by lazy {
        AppPreferencesRepository(this, testDataStore)
    }

    val testUpdateChangelogStore: CountingUpdateChangelogPromptStore by lazy {
        CountingUpdateChangelogPromptStore(
            AppPreferencesUpdateChangelogPromptStore(testRepository)
        )
    }

    val testUsageAnalyticsStore: CountingUsageAnalyticsPromptStore by lazy {
        CountingUsageAnalyticsPromptStore(
            AppPreferencesUsageAnalyticsPromptStore(testRepository)
        )
    }

    val fakeUpdateChangelogRepository = StaticUpdateChangelogRepository()

    protected abstract val versionInfo: AppVersionInfo

    protected abstract suspend fun seedPreferences()

    override fun createGraph(): AppGraph = AppGraph(
        context = this,
        preferencesRepository = testRepository,
        usageAnalyticsPromptStoreOverride = testUsageAnalyticsStore,
        updateChangelogPromptStoreOverride = testUpdateChangelogStore,
        updateChangelogRepositoryOverride = fakeUpdateChangelogRepository,
        appVersionInfoProvider = { versionInfo },
    )

    override fun onCreate() {
        runBlocking { seedPreferences() }
        super.onCreate()
    }

    protected suspend fun seedLastLaunched(code: Long, name: String) {
        testDataStore.edit {
            it[longPreferencesKey("lastLaunchedVersionCode")] = code
            it[stringPreferencesKey("lastLaunchedVersionName")] = name
        }
    }
}

/** 老用户从 6.6.3 (6603) 升级到 6.6.4 (6604)：应弹出更新日志，上一版本为 6.6.3。 */
class UpgradeChangelogFlowTestApplication : ChangelogFlowTestApplicationBase() {
    override val versionInfo = AppVersionInfo("6.6.4", 6604L, isFreshInstall = false)

    override suspend fun seedPreferences() {
        seedLastLaunched(code = 6603L, name = "6.6.3")
    }
}

/** 全新安装 6.6.4：不弹更新日志，只静默写入基线；既有统计引导照常触发。 */
class FreshChangelogFlowTestApplication : ChangelogFlowTestApplicationBase() {
    override val versionInfo = AppVersionInfo("6.6.4", 6604L, isFreshInstall = true)

    override suspend fun seedPreferences() = Unit
}

/** 已处理过 6.6.4 后的同版本重启：不再弹更新日志。 */
class SameVersionChangelogFlowTestApplication : ChangelogFlowTestApplicationBase() {
    override val versionInfo = AppVersionInfo("6.6.4", 6604L, isFreshInstall = false)

    override suspend fun seedPreferences() {
        seedLastLaunched(code = 6604L, name = "6.6.4")
    }
}

/** 同版本重启且已处理匿名统计引导：用于验证 warm 状态 onNewIntent 的调试开关。 */
class WarmDebugChangelogFlowTestApplication : ChangelogFlowTestApplicationBase() {
    override val versionInfo = AppVersionInfo("6.6.4", 6604L, isFreshInstall = false)

    override suspend fun seedPreferences() {
        seedLastLaunched(code = 6604L, name = "6.6.4")
        testDataStore.edit {
            it[booleanPreferencesKey("usageAnalyticsPromptShown")] = true
            it[booleanPreferencesKey("usageAnalyticsPromptDeclined")] = true
        }
    }
}
