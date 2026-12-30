package ai.routin.mytoken.widget

/** 最近一次刷新尝试的结果（持久化到快照，不含错误详情/凭证材料）。 */
enum class WidgetAttemptResult {
    Success,
    Network,
    Auth,
    Other,
}

enum class WidgetMetricSeverity {
    Normal,
    Warning,
    Critical,
    Unavailable,
}

enum class WidgetPeriodKind {
    Clock,
    Week,
    Calendar,
    Flame,
    Text,
}

/** 渲染就绪的进度指标（已归一化，不含原始额度/密钥）。 */
data class WidgetMetricData(
    val id: String,
    /** 短标签：5h / 周 / 月 / 加油 / 30天。 */
    val label: String,
    /** 无障碍完整周期名：5 小时 / 周 / 月 / 加油包 / 30 天。 */
    val fullName: String,
    val period: WidgetPeriodKind,
    val percent: Int?,
    val severity: WidgetMetricSeverity,
    val resetAtEpochMs: Long?,
)

data class WidgetCompositionPart(
    val label: String,
    val value: String,
)

/** 余额/积分卡数据：主金额拆成前缀 + 数值 + 单位，另有紧凑形式供小尺寸使用。 */
data class WidgetBalanceData(
    val amountPrefix: String,
    val amountCore: String,
    val amountUnit: String,
    /** 完整展示文本，如 `¥12.40` / `3.8k 积分`。 */
    val display: String,
    /** 紧凑展示文本，如 `¥12.4k`。 */
    val compact: String,
    val composition: List<WidgetCompositionPart>,
)

data class WidgetValueData(
    val label: String,
    val value: String,
)

enum class WidgetCredentialContentKind {
    Windows,
    Balance,
    Values,
}

/** 单凭证在快照中的完整渲染数据。 */
data class WidgetSnapshotCredential(
    val id: String,
    val providerId: String,
    val providerName: String,
    val name: String,
    val planName: String,
    val isEnabled: Boolean,
    val sortOrder: Int,
    val fetchedAtEpochMs: Long?,
    val isStale: Boolean,
    val lastAttemptResult: WidgetAttemptResult?,
    val lastAttemptAtEpochMs: Long?,
    val contentKind: WidgetCredentialContentKind,
    val metrics: List<WidgetMetricData> = emptyList(),
    val balance: WidgetBalanceData? = null,
    val values: List<WidgetValueData> = emptyList(),
) {
    val hasData: Boolean
        get() = when (contentKind) {
            WidgetCredentialContentKind.Windows -> metrics.any { it.percent != null }
            WidgetCredentialContentKind.Balance -> balance != null
            WidgetCredentialContentKind.Values -> values.isNotEmpty()
        }

    val hasLoadedSnapshot: Boolean get() = fetchedAtEpochMs != null

    /** 风险排序分数：Unavailable > Critical > Warning > Normal；无数据排 Warning 之前。 */
    val riskScore: Int
        get() {
            if (!hasData) return 1
            val severities = when (contentKind) {
                WidgetCredentialContentKind.Windows -> metrics.map { it.severity }
                else -> emptyList()
            }
            return when {
                severities.any { it == WidgetMetricSeverity.Unavailable } -> 0
                severities.any { it == WidgetMetricSeverity.Critical } -> 2
                severities.any { it == WidgetMetricSeverity.Warning } -> 3
                else -> 4
            }
        }
}

/** 单一快照仓库的持久化模型（schemaVersion=1，不含任何凭证/密钥/登录信息）。 */
data class WidgetSnapshot(
    val schemaVersion: Int = SCHEMA_VERSION,
    val revision: Long = 0,
    val generatedAtEpochMs: Long = 0,
    val themeFamily: String = "AMBER",
    val refreshStartedAtEpochMs: Long? = null,
    val credentials: List<WidgetSnapshotCredential> = emptyList(),
) {
    fun credential(id: String?): WidgetSnapshotCredential? =
        if (id == null) null else credentials.firstOrNull { it.id == id }

    fun isRefreshing(nowMs: Long): Boolean {
        val startedAt = refreshStartedAtEpochMs ?: return false
        return nowMs - startedAt in 0..REFRESHING_STALE_MS
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val REFRESHING_STALE_MS = 2 * 60 * 1000L
        val EMPTY = WidgetSnapshot()
    }
}
