package ai.routin.mytoken.widget

import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.core.diagnostics.AppLogLevel
import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject

/**
 * 单一快照仓库：所有组件渲染只读这一个文件，不读 Room/DataStore 异步状态。
 *
 * - 原子写：临时文件 → fsync → rename 覆盖；
 * - 保留上一份好副本 `.bak`，主文件损坏/缺失时回退；
 * - `revision` 每次写入 +1，便于测试与诊断；
 * - 不保存任何密钥、Cookie、Token 或用户登录信息。
 */
class WidgetSnapshotStore(
    context: Context,
    directory: File = File(context.applicationContext.filesDir, "widget"),
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private val directory: File = directory
    private val snapshotFile = File(directory, SNAPSHOT_FILE)
    private val backupFile = File(directory, BACKUP_FILE)
    private val tempFile = File(directory, "$SNAPSHOT_FILE.tmp")

    fun read(): WidgetSnapshot = synchronized(lock) { readLocked() }

    fun update(transform: (WidgetSnapshot) -> WidgetSnapshot): WidgetSnapshot = synchronized(lock) {
        val current = readLocked()
        val next = transform(current).copy(
            schemaVersion = WidgetSnapshot.SCHEMA_VERSION,
            revision = current.revision + 1,
            generatedAtEpochMs = clock(),
        )
        writeLocked(next)
        next
    }

    fun markRefreshing(refreshing: Boolean) {
        update { snapshot ->
            snapshot.copy(
                refreshStartedAtEpochMs = if (refreshing) clock() else null,
            )
        }
    }

    fun isRefreshing(nowMs: Long = clock()): Boolean = read().isRefreshing(nowMs)

    /** 失败落盘：保留上次数据，只记录最近一次失败结果（不写错误详情/凭证信息）。 */
    fun markAttemptFailure(
        credentialId: String,
        result: WidgetAttemptResult,
        atMs: Long = clock(),
    ) {
        update { snapshot ->
            snapshot.copy(
                credentials = snapshot.credentials.map { credential ->
                    if (credential.id == credentialId) {
                        credential.copy(
                            lastAttemptResult = result,
                            lastAttemptAtEpochMs = atMs,
                            isStale = credential.isStale || credential.hasData,
                        )
                    } else {
                        credential
                    }
                },
            )
        }
    }

    fun clear() = synchronized(lock) {
        tempFile.delete()
        snapshotFile.delete()
        backupFile.delete()
    }

    private fun readLocked(): WidgetSnapshot {
        if (snapshotFile.exists()) {
            runCatching { decode(snapshotFile.readText()) }.getOrNull()?.let { return it }
            AppLog.log(AppLogLevel.Warning, "widget_snapshot_corrupt", "fallback=backup")
        }
        if (backupFile.exists()) {
            runCatching { decode(backupFile.readText()) }.getOrNull()?.let { return it }
            AppLog.log(AppLogLevel.Warning, "widget_snapshot_backup_corrupt", "fallback=empty")
        }
        return WidgetSnapshot.EMPTY
    }

    private fun writeLocked(snapshot: WidgetSnapshot): Boolean {
        val encoded = encode(snapshot).toString()
        return try {
            directory.mkdirs()
            FileOutputStream(tempFile).use { out ->
                out.write(encoded.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (snapshotFile.exists()) {
                runCatching {
                    Files.copy(
                        snapshotFile.toPath(),
                        backupFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                    )
                }
            }
            try {
                Files.move(
                    tempFile.toPath(),
                    snapshotFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: Exception) {
                Files.move(
                    tempFile.toPath(),
                    snapshotFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            true
        } catch (failure: Throwable) {
            AppLog.logThrowable("widget_snapshot_write_failed", failure)
            runCatching { tempFile.delete() }
            false
        }
    }

    internal companion object {
        const val SNAPSHOT_FILE = "widget-snapshot.json"
        const val BACKUP_FILE = "widget-snapshot.bak.json"

        fun encode(snapshot: WidgetSnapshot): JSONObject = JSONObject()
            .put("schemaVersion", snapshot.schemaVersion)
            .put("revision", snapshot.revision)
            .put("generatedAtEpochMs", snapshot.generatedAtEpochMs)
            .put("themeFamily", snapshot.themeFamily)
            .put("refreshStartedAtEpochMs", snapshot.refreshStartedAtEpochMs ?: JSONObject.NULL)
            .put(
                "credentials",
                JSONArray(snapshot.credentials.map(::encodeCredential)),
            )

        fun decode(raw: String): WidgetSnapshot {
            val json = JSONObject(raw)
            require(json.optInt("schemaVersion", 0) == WidgetSnapshot.SCHEMA_VERSION) {
                "unsupported snapshot schema"
            }
            val credentialsJson = json.optJSONArray("credentials") ?: JSONArray()
            val credentials = (0 until credentialsJson.length()).mapNotNull { index ->
                credentialsJson.optJSONObject(index)?.let(::decodeCredential)
            }
            return WidgetSnapshot(
                schemaVersion = WidgetSnapshot.SCHEMA_VERSION,
                revision = json.optLong("revision", 0L),
                generatedAtEpochMs = json.optLong("generatedAtEpochMs", 0L),
                themeFamily = json.optString("themeFamily", "AMBER"),
                refreshStartedAtEpochMs = json.optionalLong("refreshStartedAtEpochMs"),
                credentials = credentials,
            )
        }

        private fun encodeCredential(credential: WidgetSnapshotCredential): JSONObject =
            JSONObject()
                .put("id", credential.id)
                .put("providerId", credential.providerId)
                .put("providerName", credential.providerName)
                .put("name", credential.name)
                .put("planName", credential.planName)
                .put("isEnabled", credential.isEnabled)
                .put("sortOrder", credential.sortOrder)
                .put("fetchedAtEpochMs", credential.fetchedAtEpochMs ?: JSONObject.NULL)
                .put("isStale", credential.isStale)
                .put("lastAttemptResult", credential.lastAttemptResult?.name ?: JSONObject.NULL)
                .put("lastAttemptAtEpochMs", credential.lastAttemptAtEpochMs ?: JSONObject.NULL)
                .put("contentKind", credential.contentKind.name)
                .put(
                    "metrics",
                    JSONArray(credential.metrics.map { metric ->
                        JSONObject()
                            .put("id", metric.id)
                            .put("label", metric.label)
                            .put("fullName", metric.fullName)
                            .put("period", metric.period.name)
                            .put("percent", metric.percent ?: JSONObject.NULL)
                            .put("severity", metric.severity.name)
                            .put("resetAtEpochMs", metric.resetAtEpochMs ?: JSONObject.NULL)
                    }),
                )
                .put("balance", credential.balance?.let(::encodeBalance) ?: JSONObject.NULL)
                .put(
                    "values",
                    JSONArray(credential.values.map { value ->
                        JSONObject()
                            .put("label", value.label)
                            .put("value", value.value)
                    }),
                )

        private fun encodeBalance(balance: WidgetBalanceData): JSONObject = JSONObject()
            .put("amountPrefix", balance.amountPrefix)
            .put("amountCore", balance.amountCore)
            .put("amountUnit", balance.amountUnit)
            .put("display", balance.display)
            .put("compact", balance.compact)
            .put(
                "composition",
                JSONArray(balance.composition.map { part ->
                    JSONObject()
                        .put("label", part.label)
                        .put("value", part.value)
                }),
            )

        private fun decodeCredential(json: JSONObject): WidgetSnapshotCredential? {
            val id = json.optString("id").takeIf { it.isNotBlank() } ?: return null
            val metricsJson = json.optJSONArray("metrics") ?: JSONArray()
            val metrics = (0 until metricsJson.length()).mapNotNull { index ->
                val item = metricsJson.optJSONObject(index) ?: return@mapNotNull null
                WidgetMetricData(
                    id = item.optString("id"),
                    label = item.optString("label"),
                    fullName = item.optString("fullName"),
                    period = enumOrDefault(item.optString("period"), WidgetPeriodKind.Clock),
                    percent = item.optionalInt("percent"),
                    severity = enumOrDefault(item.optString("severity"), WidgetMetricSeverity.Normal),
                    resetAtEpochMs = item.optionalLong("resetAtEpochMs"),
                )
            }
            val valuesJson = json.optJSONArray("values") ?: JSONArray()
            val values = (0 until valuesJson.length()).mapNotNull { index ->
                val item = valuesJson.optJSONObject(index) ?: return@mapNotNull null
                WidgetValueData(
                    label = item.optString("label"),
                    value = item.optString("value"),
                )
            }
            return WidgetSnapshotCredential(
                id = id,
                providerId = json.optString("providerId"),
                providerName = json.optString("providerName"),
                name = json.optString("name"),
                planName = json.optString("planName"),
                isEnabled = json.optBoolean("isEnabled", true),
                sortOrder = json.optInt("sortOrder", 0),
                fetchedAtEpochMs = json.optionalLong("fetchedAtEpochMs"),
                isStale = json.optBoolean("isStale", false),
                lastAttemptResult = json.optString("lastAttemptResult")
                    .takeIf { it.isNotBlank() && it != "null" }
                    ?.let { raw -> enumOrNull<WidgetAttemptResult>(raw) },
                lastAttemptAtEpochMs = json.optionalLong("lastAttemptAtEpochMs"),
                contentKind = enumOrDefault(
                    json.optString("contentKind"),
                    WidgetCredentialContentKind.Windows,
                ),
                metrics = metrics,
                balance = json.optJSONObject("balance")?.let(::decodeBalance),
                values = values,
            )
        }

        private fun decodeBalance(json: JSONObject): WidgetBalanceData {
            val compositionJson = json.optJSONArray("composition") ?: JSONArray()
            val composition = (0 until compositionJson.length()).mapNotNull { index ->
                val item = compositionJson.optJSONObject(index) ?: return@mapNotNull null
                WidgetCompositionPart(
                    label = item.optString("label"),
                    value = item.optString("value"),
                )
            }
            return WidgetBalanceData(
                amountPrefix = json.optString("amountPrefix"),
                amountCore = json.optString("amountCore"),
                amountUnit = json.optString("amountUnit"),
                display = json.optString("display"),
                compact = json.optString("compact"),
                composition = composition,
            )
        }

        private fun JSONObject.optionalLong(key: String): Long? =
            if (!has(key) || isNull(key)) null else optLong(key)

        private fun JSONObject.optionalInt(key: String): Int? =
            if (!has(key) || isNull(key)) null else optInt(key)

        private inline fun <reified T : Enum<T>> enumOrDefault(raw: String, default: T): T =
            enumOrNull<T>(raw) ?: default

        private inline fun <reified T : Enum<T>> enumOrNull(raw: String): T? =
            enumValues<T>().firstOrNull { it.name == raw }
    }
}
