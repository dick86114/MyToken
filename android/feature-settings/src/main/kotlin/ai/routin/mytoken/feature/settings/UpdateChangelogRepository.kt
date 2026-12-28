package ai.routin.mytoken.feature.settings

import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.core.diagnostics.AppLogLevel
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 当前版本离线更新日志来源。 */
interface UpdateChangelogRepository {
    /**
     * 按当前版本读取离线内置更新日志；条目缺失、日志为空或读取/解析失败时返回 null
     * （调用方不展示空弹窗），不抛异常阻塞启动。
     */
    suspend fun loadCurrentContent(versionCode: Long, versionName: String): UpdateChangelogContent?
}

/**
 * 从 APK 内置 `assets/android_changelog.json` 读取更新日志，在 IO 线程执行；
 * 异常只记录脱敏阶段日志（不含用户数据），离线可用、不联网。
 */
class AssetUpdateChangelogRepository(
    context: Context,
    private val assetName: String = "android_changelog.json",
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : UpdateChangelogRepository {

    private val appContext = context.applicationContext

    override suspend fun loadCurrentContent(
        versionCode: Long,
        versionName: String,
    ): UpdateChangelogContent? = withContext(ioDispatcher) {
        try {
            val json = appContext.assets.open(assetName)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
            val document = UpdateChangelogParser.parseDocument(json)
            if (document == null) {
                AppLog.log(
                    AppLogLevel.Warning,
                    "update_changelog_asset_invalid",
                    "asset=$assetName",
                )
                return@withContext null
            }
            val entry = UpdateChangelogParser.findEntry(
                document = document,
                versionCode = versionCode,
                versionName = versionName,
            ) ?: return@withContext null
            UpdateChangelogParser.contentFor(entry)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            AppLog.log(
                AppLogLevel.Warning,
                "update_changelog_asset_read_failed",
                "asset=$assetName,error=${failure.javaClass.simpleName}",
            )
            null
        }
    }
}
