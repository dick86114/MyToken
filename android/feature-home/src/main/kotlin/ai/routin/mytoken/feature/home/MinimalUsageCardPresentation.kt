package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.CredentialMetadataKey
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricUnit
import ai.routin.mytoken.domain.usage.RefreshStatus
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import kotlin.math.max

/** 极简卡一列：周期标签 + 倒计时（可选）+ 短横条或数值。 */
internal data class MinimalColumn(
    val id: String,
    val title: String,
    val metric: UsageMetric,
    val presentation: UsageMetricPresentation,
    /** 进度列不显示百分比数字，这里恒为 null；其余列显示紧凑值。 */
    val valueText: String?,
    val resetText: String?,
)

internal data class MinimalBalancePart(
    val id: String,
    val label: String,
    /** 视觉文案，如 `现金 ¥12.40`。 */
    val text: String,
    /** 无障碍完整值，未知单位保留千分位与单位。 */
    val exactText: String,
)

internal data class MinimalBalance(
    val id: String,
    val value: BigDecimal?,
    val currencyCode: String?,
    val amountText: String,
    val exactAmountText: String,
    val compositionParts: List<MinimalBalancePart>,
) {
    val compositionText: String?
        get() = compositionParts
            .takeIf { it.isNotEmpty() }
            ?.joinToString(" / ") { "${it.label} ${it.text}" }
}

internal sealed interface MinimalCardContent {
    data class Balance(val balance: MinimalBalance) : MinimalCardContent
    /** 周期指标列；聚合型（如 OpenDesign）的行尾余额已按确认口径移除。 */
    data class Windows(
        val columns: List<MinimalColumn>,
    ) : MinimalCardContent
}

/**
 * 极简卡片的纯展示规则（与 macOS `MinimalUsageCardPresentation` 同口径）：
 * 指标清单复用 [UsageCardCompactSpec]，余额构成复用 [CompactBalanceCompositionPolicy]，
 * 进度只交给条长与健康度颜色，界面不渲染百分比数字。
 */
internal object MinimalUsageCardPresentation {

    fun content(
        providerId: ProviderId,
        metadata: Map<CredentialMetadataKey, String>,
        metrics: List<UsageMetric>,
        now: Instant,
    ): MinimalCardContent {
        val ordered = UsageCardCompactSpec.orderedMetrics(providerId, metadata, metrics)
        val showsResetTime = UsageCardCompactSpec.showsResetTime(providerId, metadata)

        if (ordered.size == 1 && ordered[0].presentation == UsageMetricPresentation.Balance) {
            return MinimalCardContent.Balance(balanceModel(ordered[0], metrics))
        }
        if (ordered.isEmpty()) {
            val balance = metrics.firstOrNull {
                it.presentation == UsageMetricPresentation.Balance
            } ?: return MinimalCardContent.Windows(emptyList())
            return MinimalCardContent.Balance(balanceModel(balance, metrics))
        }

        val columns = ordered.map { metric ->
            val title = columnTitle(metric)
            MinimalColumn(
                id = metric.id,
                title = title,
                metric = metric,
                presentation = metric.presentation,
                valueText = if (metric.presentation == UsageMetricPresentation.Progress) {
                    null
                } else {
                    valueText(metric, title)
                },
                resetText = if (
                    metric.presentation == UsageMetricPresentation.Progress && showsResetTime
                ) {
                    remainingText(metric.windowEnd, now)
                } else {
                    null
                },
            )
        }
        // 聚合型（OpenDesign 等）的行尾余额不再渲染，只保留周期指标列。
        return MinimalCardContent.Windows(columns = columns)
    }

    /** 周期列标题：与 macOS 极简卡相同的短标签（5h / 周 / 月 / 加油 …）。 */
    fun columnTitle(metric: UsageMetric): String {
        val identifier = metric.id.lowercase()
        val label = metric.label
        if (identifier.startsWith("bonus-") || label.contains("加油")) return "加油"
        when (identifier) {
            "five-hour", "fivehour" -> return "5h"
            "weekly" -> return "周"
            "monthly", "plan-total", "credit-progress" -> return "月"
            "today-token" -> return "今日"
            "one-day-token" -> return "24h"
            "seven-day-token" -> return "7d"
            "thirty-day-token" -> return "30d"
        }
        return when (val compactLabel = compactPeriodLabel(metric)) {
            "5 小时", "5小时" -> "5h"
            "周" -> "周"
            "月" -> "月"
            else -> compactLabel
        }
    }

    /** 紧凑倒计时：剩 2h13m / 剩 4d02h / 剩 6d / 已结束。 */
    fun remainingText(until: Instant?, now: Instant): String? {
        if (until == null) return null
        if (!until.isAfter(now)) return "已结束"
        val totalMinutes = max(1L, Duration.between(now, until).toMinutes())
        val dayMinutes = 24 * 60
        val days = totalMinutes / dayMinutes
        val remainingMinutes = totalMinutes - days * dayMinutes
        val hours = remainingMinutes / 60
        val minutes = remainingMinutes - hours * 60
        return when {
            days > 0 -> if (hours > 0) "剩 ${days}d${twoDigit(hours)}h" else "剩 ${days}d"
            hours > 0 -> if (minutes > 0) "剩 ${hours}h${twoDigit(minutes)}m" else "剩 ${hours}h"
            else -> "剩 ${minutes}m"
        }
    }

    private fun twoDigit(value: Long): String = if (value < 10) "0$value" else "$value"

    /** 数值列文案；余额/币种沿用紧凑格式，未知单位（如「积分」）保留单位，空值统一读作「-」。 */
    fun valueText(metric: UsageMetric, context: String? = null): String = when (metric.presentation) {
        UsageMetricPresentation.Balance,
        -> if (metric.value == null) "-" else currencyTextWithUnit(metric.value, metric.currencyCode, context)

        UsageMetricPresentation.Progress -> ""
        UsageMetricPresentation.Status -> statusValueText(metric)
        UsageMetricPresentation.Value -> if (metric.value == null) {
            "-"
        } else {
            when (metric.unit) {
                UsageMetricUnit.Currency ->
                    currencyTextWithUnit(metric.value, metric.currencyCode, context)

                UsageMetricUnit.Token -> formatCompact(metric.value)
                UsageMetricUnit.Request -> "${formatCompact(metric.value)}次"
                UsageMetricUnit.Boolean_,
                UsageMetricUnit.Text,
                -> formatDecimal(metric.value)
            }
        }
    }

    /** 无障碍完整值：进度读百分比，未知单位保留精确千分位与单位，空值读作「-」。 */
    fun exactValueText(metric: UsageMetric, context: String? = null): String =
        when (metric.presentation) {
            UsageMetricPresentation.Progress -> formatPercent(progressPercent(metric))
            UsageMetricPresentation.Balance,
            UsageMetricPresentation.Value,
            -> if (metric.value == null) {
                "-"
            } else if (metric.unit == UsageMetricUnit.Currency) {
                formatCurrencyExact(metric.value, metric.currencyCode, context)
            } else {
                valueText(metric, context)
            }

            UsageMetricPresentation.Status -> statusValueText(metric)
        }

    private fun statusValueText(metric: UsageMetric): String =
        if (metric.healthState == UsageMetricHealthState.Unavailable) "不可用" else "可用"

    private fun balanceModel(metric: UsageMetric, metrics: List<UsageMetric>): MinimalBalance {
        val currency = metric.currencyCode
        val parts = CompactBalanceCompositionPolicy.segments(metrics).map { segment ->
            MinimalBalancePart(
                id = segment.id,
                label = segment.label,
                text = currencyTextWithUnit(segment.value, currency, context = segment.label),
                exactText = formatCurrencyExact(segment.value, currency, context = segment.label),
            )
        }
        return MinimalBalance(
            id = metric.id,
            value = metric.value,
            currencyCode = metric.currencyCode,
            amountText = currencyTextWithUnit(metric.value, metric.currencyCode),
            exactAmountText = formatCurrencyExact(metric.value, metric.currencyCode),
            compositionParts = parts,
        )
    }

    /**
     * 与 macOS `UsageFormatter.currencyTextWithUnit` 同口径：已知币种沿用既有符号格式；
     * 未知单位（如 Grsai「积分」）用 k/M/B 紧凑格式并补上可见单位，context 已含单位时不重复。
     */
    fun currencyTextWithUnit(
        value: BigDecimal?,
        currencyCode: String?,
        context: String? = null,
    ): String {
        if (value == null) return "-"
        if (!isUnknownCurrencyCode(currencyCode)) return formatCurrency(value, currencyCode)
        val compact = formatCurrency(value, currencyCode)
        val code = currencyCode?.trim().orEmpty()
        if (context != null && contextIncludesUnit(context, code)) return compact
        return if (code.isEmpty()) compact else "$compact $code"
    }

    /**
     * Logo 即刷新入口的无障碍语义：成功态为「刷新 <别名>」，刷新中 / 失败重试 / 停用
     * 状态直接写入描述，读屏用户无需依赖视觉环形进度或红点。
     */
    fun logoRefreshDescription(
        name: String,
        status: RefreshStatus,
        isEnabled: Boolean,
        hasError: Boolean = false,
    ): String = when {
        !isEnabled || status == RefreshStatus.Disabled -> "刷新 $name，已停用"
        status == RefreshStatus.Loading -> "正在刷新 $name"
        hasError || status == RefreshStatus.Failed -> "刷新失败，点按重试 $name"
        else -> "刷新 $name"
    }

    /** 单列 TalkBack 文案：周期 + 百分比/数值（进度百分比仅朗读，不视觉渲染）+ 倒计时。 */
    fun columnAccessibilityLabel(column: MinimalColumn): String {
        if (column.presentation == UsageMetricPresentation.Progress) {
            val percent = progressPercent(column.metric)
            val base = if (percent == null) {
                "${column.title} 暂无数据"
            } else {
                "${column.title} ${formatPercent(percent)}"
            }
            return if (column.resetText != null) "$base，${column.resetText}" else base
        }
        val value = exactValueText(column.metric, column.title)
        return when {
            value.isBlank() -> "${column.title} 暂无数据"
            value == "-" -> "${column.title} 暂无数据"
            else -> "${column.title} $value"
        }
    }

    /** TalkBack 卡片总述：别名（及供应商）、状态、各指标周期与百分比/数值、余额与构成。 */
    fun cardDescription(
        name: String,
        providerName: String,
        statusText: String,
        content: MinimalCardContent,
        logoHint: String? = null,
    ): String {
        val heading = if (providerName.isNotBlank() && providerName != name) {
            "$name，$providerName"
        } else {
            name
        }
        val parts = mutableListOf(heading, statusText)
        when (content) {
            is MinimalCardContent.Balance -> {
                val balance = content.balance
                parts += "余额 ${balance.exactAmountText}"
                if (balance.compositionParts.isNotEmpty()) {
                    parts += "构成 " + balance.compositionParts.joinToString("，") {
                        "${it.label} ${it.exactText}"
                    }
                }
            }

            is MinimalCardContent.Windows -> {
                if (content.columns.isEmpty()) {
                    // 空态也必须进入总述，避免只读出「正常」而让人误以为有数据。
                    if (parts.none { it == "暂无用量数据" }) parts += "暂无用量数据"
                } else {
                    content.columns.forEach { column ->
                        parts += columnAccessibilityLabel(column)
                    }
                }
            }
        }
        // logo 子节点仍会读出自身状态；总述按卡片状态给出对应提示，
        // 停用态 / 加载态不再无条件提示「点 logo 刷新」。
        val effectiveLogoHint = logoHint ?: when (statusText) {
            "刷新中" -> "正在刷新，请稍候"
            "已停用" -> "logo 已停用"
            "更新失败" -> "点 logo 重试"
            else -> "点 logo 刷新"
        }
        parts += effectiveLogoHint
        return parts.filter { it.isNotBlank() }.joinToString("，")
    }
}
