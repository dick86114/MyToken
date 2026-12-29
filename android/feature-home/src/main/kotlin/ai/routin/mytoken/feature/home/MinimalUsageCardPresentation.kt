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

/** P2 周期图标类型：5h=时钟、周=「7」日历页、月=日历、加油=火焰、自定义周期=短字。 */
internal enum class MinimalPeriodIcon {
    Clock,
    WeekCalendar,
    Calendar,
    Flame,

    /** 自定义周期无专属图标，左簇回退短字（如 `30天`）。 */
    Text,
}

/**
 * P2「图标前置·左簇」周期表达：图标 + 短标题 + 全称（TalkBack 合并朗读）。
 * 与 macOS `MinimalUsageCardPresentation.PeriodPresentation` 同口径。
 */
internal data class MinimalPeriod(
    val icon: MinimalPeriodIcon,
    /** 短标题 / 自定义短字回退（5h / 周 / 月 / 加油 / 30天）。 */
    val title: String,
    /** 周期全称，用于 TalkBack 合并 label。 */
    val fullName: String,
)

/** 极简卡一列：P2 左簇（周期图标 + 百分比）+ 倒计时（可选）+ 短横条或数值。 */
internal data class MinimalColumn(
    val id: String,
    val period: MinimalPeriod,
    val metric: UsageMetric,
    val presentation: UsageMetricPresentation,
    /** 进度列不显示紧凑值，这里恒为 null；其余列显示紧凑值。 */
    val valueText: String?,
    /** 进度列的百分比读数（如 `54%`）；无数据时为 `—`。数值列恒为 null。 */
    val percentText: String?,
    /** 去「剩」的极简展示倒计时（如 `4h07m` / `已结束`）；不适用时为 null。 */
    val resetText: String?,
) {
    val title: String get() = period.title
}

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
 * 进度由 P2 左簇（周期图标 + 百分比读数）、条长与健康度颜色共同表达。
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

        // 聚合型（OpenDesign 等）的行尾余额不再渲染，只保留周期指标列。
        return MinimalCardContent.Windows(
            columns = ordered.map { metric -> column(metric, showsResetTime, now) },
        )
    }

    /** 单列展示模型：P2 左簇（周期 + 百分比）+ 去「剩」倒计时 + 数值列紧凑值。 */
    fun column(metric: UsageMetric, showsResetTime: Boolean, now: Instant): MinimalColumn {
        val period = period(metric)
        val isProgress = metric.presentation == UsageMetricPresentation.Progress
        return MinimalColumn(
            id = metric.id,
            period = period,
            metric = metric,
            presentation = metric.presentation,
            valueText = if (isProgress) {
                null
            } else {
                valueText(metric, period.title)
            },
            percentText = if (isProgress) percentText(metric) else null,
            resetText = if (isProgress && showsResetTime) {
                displayRemainingText(until = metric.windowEnd, now = now)
            } else {
                null
            },
        )
    }

    /** 进度列百分比读数（整数四舍五入）；无数据时读作 `—`。 */
    fun percentText(metric: UsageMetric): String {
        val percent = progressPercent(metric) ?: return "—"
        return formatPercent(percent)
    }

    /**
     * P2 周期映射：5h 时钟、周自绘「7」日历页、月日历、加油火焰，自定义周期回退短字。
     * 与 macOS `MinimalUsageCardPresentation.period(for:)` 逐条对齐。
     */
    fun period(metric: UsageMetric): MinimalPeriod {
        val identifier = metric.id.lowercase()
        val label = metric.label
        if (identifier.contains("bonus") || label.contains("加油")) {
            return MinimalPeriod(MinimalPeriodIcon.Flame, "加油", "加油包")
        }
        when (identifier) {
            "five-hour", "fivehour" ->
                return MinimalPeriod(MinimalPeriodIcon.Clock, "5h", "5 小时")
            "weekly" ->
                return MinimalPeriod(MinimalPeriodIcon.WeekCalendar, "周", "周")
            "monthly", "plan-total", "credit-progress" ->
                return MinimalPeriod(MinimalPeriodIcon.Calendar, "月", "月")
            "today-token" ->
                return MinimalPeriod(MinimalPeriodIcon.Text, "今日", "今日")
            "one-day-token" ->
                return MinimalPeriod(MinimalPeriodIcon.Text, "24h", "24 小时")
            "seven-day-token" ->
                return MinimalPeriod(MinimalPeriodIcon.WeekCalendar, "7d", "7 天")
            "thirty-day-token" ->
                return MinimalPeriod(MinimalPeriodIcon.Text, "30d", "30 天")
        }
        return when (val compactLabel = compactPeriodLabel(metric)) {
            "5 小时", "5小时" -> MinimalPeriod(MinimalPeriodIcon.Clock, "5h", "5 小时")
            "周" -> MinimalPeriod(MinimalPeriodIcon.WeekCalendar, "周", "周")
            "月" -> MinimalPeriod(MinimalPeriodIcon.Calendar, "月", "月")
            else -> {
                val shortText = customPeriodShortText(compactLabel)
                if (shortText == "7d") {
                    MinimalPeriod(MinimalPeriodIcon.WeekCalendar, "7d", "7 天")
                } else if (shortText == "7天") {
                    MinimalPeriod(MinimalPeriodIcon.WeekCalendar, "周", "周")
                } else {
                    MinimalPeriod(
                        icon = MinimalPeriodIcon.Text,
                        title = shortText,
                        fullName = customPeriodFullName(metric.label, fallback = shortText),
                    )
                }
            }
        }
    }

    /** 周期列短标题：与 macOS 极简卡相同的短标签（5h / 周 / 月 / 加油 / 30天 …）。 */
    fun columnTitle(metric: UsageMetric): String = period(metric).title

    /** 自定义周期短字：去空白、去尾部「用量」，并归一 5小时 / 每周 / 每月。 */
    private fun customPeriodShortText(raw: String): String {
        var text = raw.replace(" ", "").replace("　", "").trim()
        if (text.endsWith("用量")) text = text.dropLast(2)
        return when (text) {
            "5小时" -> "5h"
            "每周" -> "周"
            "每月" -> "月"
            "" -> "—"
            else -> text
        }
    }

    /** 自定义周期全称（TalkBack）：去尾部「用量」、折叠空白，并归一 5 小时 / 周 / 月。 */
    private fun customPeriodFullName(rawLabel: String, fallback: String): String {
        var text = rawLabel.trim()
        if (text.endsWith("用量")) text = text.dropLast(2)
        val collapsed = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        if (collapsed.isEmpty()) return fallback
        return when (collapsed) {
            "5小时", "5 小时" -> "5 小时"
            "每周" -> "周"
            "每月" -> "月"
            else -> collapsed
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
            days > 0 -> if (hours > 0) "剩 ${days}d${twoDigit(hours.toInt())}h" else "剩 ${days}d"
            hours > 0 -> if (minutes > 0) "剩 ${hours}h${twoDigit(minutes.toInt())}m" else "剩 ${hours}h"
            else -> "剩 ${minutes}m"
        }
    }

    private fun twoDigit(value: Int): String = if (value < 10) "0$value" else "$value"

    /**
     * P2 时间展示变形（仅极简档）：去「剩」、0d 省略、单值去前导零、复合保留两位小单位。
     * 非「剩 …」文案（如「已结束」）与无法解析的未知 / 负值输入原样回退。
     */
    fun displayRemainingText(remainingText: String): String {
        val trimmed = remainingText.trim()
        if (!trimmed.startsWith("剩")) return remainingText
        val body = trimmed.drop(1).trimStart()
        val parts = parseDuration(body) ?: return remainingText
        val days = parts.first
        val hours = parts.second
        val minutes = parts.third
        return when {
            days > 0 -> if (hours > 0) "${days}d${twoDigit(hours)}h" else "${days}d"
            hours > 0 -> if (minutes > 0) "${hours}h${twoDigit(minutes)}m" else "${hours}h"
            else -> "${minutes}m"
        }
    }

    /** 从截止时间直接产出极简档展示文案（null 保持 null）。 */
    fun displayRemainingText(until: Instant?, now: Instant): String? {
        val legacy = remainingText(until, now) ?: return null
        return displayRemainingText(remainingText = legacy)
    }

    /** 将极简展示文案转成 TalkBack 口语化重置时间（`4h07m` → `4 小时 7 分钟后重置`）。 */
    fun spokenResetText(displayText: String?): String? {
        if (displayText == null) return null
        val trimmed = displayText.trim()
        if (trimmed == "已结束") return trimmed
        val parts = parseDuration(trimmed) ?: return trimmed
        val components = mutableListOf<String>()
        if (parts.first > 0) components += "${parts.first} 天"
        if (parts.second > 0) components += "${parts.second} 小时"
        if (parts.third > 0 || components.isEmpty()) components += "${parts.third} 分钟"
        return components.joinToString(" ") + "后重置"
    }

    /**
     * 解析 `d` / `h` / `m`（按此顺序、可省略前项）的时长；顺序错乱、重复单位、
     * 缺数字或含未知单位时返回 null（调用方安全回退为原字符串）。
     */
    private fun parseDuration(text: String): Triple<Int, Int, Int>? {
        var index = 0
        var days = 0
        var hours = 0
        var minutes = 0
        val seen = mutableSetOf<Char>()
        var lastOrder = -1
        while (index < text.length) {
            val numberStart = index
            while (index < text.length && text[index] in '0'..'9') index++
            if (index == numberStart || index >= text.length) return null
            val unit = text[index]
            val order = when (unit) {
                'd' -> 0
                'h' -> 1
                'm' -> 2
                else -> return null
            }
            val value = text.substring(numberStart, index).toIntOrNull() ?: return null
            if (order <= lastOrder || !seen.add(unit)) return null
            lastOrder = order
            index++
            when (unit) {
                'd' -> days = value
                'h' -> hours = value
                else -> minutes = value
            }
        }
        if (seen.isEmpty()) return null
        return Triple(days, hours, minutes)
    }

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

    /**
     * 单列 TalkBack 文案：进度列合并朗读「周期全称 + 已用百分比 + 口语化剩余时间」；
     * 装饰图标不单独朗读。数值列读周期短标题 + 精确值。
     */
    fun columnAccessibilityLabel(column: MinimalColumn): String {
        if (column.presentation == UsageMetricPresentation.Progress) {
            val parts = mutableListOf(column.period.fullName)
            val percentText = column.percentText
            if (percentText != null && percentText != "—") {
                parts += "已用 $percentText"
            } else {
                parts += "暂无数据"
            }
            spokenResetText(displayText = column.resetText)?.let { parts += it }
            return parts.joinToString("，")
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
