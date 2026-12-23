package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.core.ui.MyTokenRadius
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.MyTokenType
import ai.routin.mytoken.core.ui.MyTokenVisualPolicy
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.math.RoundingMode
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.max

internal fun statusColor(metric: UsageMetric, percent: Double?, colors: StatusColors): Color =
    when (metric.healthState) {
        UsageMetricHealthState.Normal -> when (metric.presentation) {
            ai.routin.mytoken.domain.model.UsageMetricPresentation.Balance,
            ai.routin.mytoken.domain.model.UsageMetricPresentation.Status -> colors.positive
            else -> colors.brand
        }
        UsageMetricHealthState.Warning -> colors.warning
        UsageMetricHealthState.Critical, UsageMetricHealthState.Unavailable -> colors.critical
        UsageMetricHealthState.Stale, UsageMetricHealthState.Unknown -> if (percent == null) colors.neutral else colors.brand
    }

/** 与状态文案同源：显式健康状态优先，未知时按共享 80/95 阈值兜底。 */
internal fun progressColor(metric: UsageMetric, colors: StatusColors): Color = when (metricHealthTone(metric)) {
    UsageCardHealth.Critical -> colors.critical
    UsageCardHealth.Warning -> colors.warning
    else -> colors.brand
}

internal fun formatDecimal(value: BigDecimal?): String {
    if (value == null) return "-"
    val rounded = value.setScale(2, RoundingMode.HALF_UP)
    val stripped = rounded.stripTrailingZeros()
    return if (stripped.compareTo(BigDecimal.ZERO) == 0) "0" else stripped.toPlainString()
}

internal fun formatGrouped(value: BigDecimal?): String {
    if (value == null) return "-"
    val plain = formatDecimal(value)
    val negative = plain.startsWith("-")
    val body = if (negative) plain.substring(1) else plain
    val dot = body.indexOf('.')
    val integer = if (dot < 0) body else body.substring(0, dot)
    val fraction = if (dot < 0) "" else body.substring(dot)
    val grouped = integer.reversed().chunked(3).joinToString(",").reversed()
    return (if (negative) "-" else "") + grouped + fraction
}

internal fun formatCompact(value: BigDecimal?): String {
    if (value == null) return "-"
    val absolute = value.abs()
    return when {
        absolute >= BigDecimal("1000000000") ->
            formatDecimal(value.divide(BigDecimal("1000000000"), 8, RoundingMode.HALF_UP)) + "B"
        absolute >= BigDecimal("1000000") ->
            formatDecimal(value.divide(BigDecimal("1000000"), 8, RoundingMode.HALF_UP)) + "M"
        absolute >= BigDecimal("1000") ->
            formatDecimal(value.divide(BigDecimal("1000"), 8, RoundingMode.HALF_UP)) + "K"
        else -> formatDecimal(value)
    }
}

internal fun formatPercent(value: Double?): String {
    if (value == null || !value.isFinite()) return "-"
    // 与 macOS 端一致：卡片百分比统一四舍五入到整数。
    return BigDecimal.valueOf(value).setScale(0, RoundingMode.HALF_UP).toPlainString() + "%"
}

internal fun progressPercent(metric: UsageMetric): Double? {
    val used = metric.used ?: return null
    val limit = metric.limit ?: return null
    if (limit.compareTo(BigDecimal.ZERO) == 0) return null
    return used.toDouble() / limit.toDouble() * 100.0
}

private val shortResetFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val subscriptionFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
private val resetCardFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
private val resetCardCompactFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

internal fun formatResetTime(instant: Instant): String {
    val zone = ZoneId.systemDefault()
    val local = instant.atZone(zone)
    return if (local.toLocalDate() == LocalDate.now(zone)) timeFormatter.format(local) else shortResetFormatter.format(local)
}

internal fun formatRemainingDuration(end: Instant, now: Instant): String {
    if (!end.isAfter(now)) return "已结束"
    val totalMinutes = max(1L, Duration.between(now, end).toMinutes())
    val days = totalMinutes / (24 * 60)
    val hours = (totalMinutes % (24 * 60)) / 60
    val minutes = totalMinutes % 60
    val parts = buildList {
        if (days > 0) add("${days}天")
        if (hours > 0) add("${hours}小时")
        if (minutes > 0 || isEmpty()) add("${minutes}分钟")
    }
    return parts.joinToString(" ")
}

internal data class CommandCodeDetailLine(
    val text: String,
    val highlight: Boolean = false,
)

internal fun commandCodeProgressDetailLines(
    metric: UsageMetric,
    now: Instant,
): List<CommandCodeDetailLine> = buildList {
    add(CommandCodeDetailLine("已用 ${formatCurrency(metric.used, metric.currencyCode)} / ${formatCurrency(metric.limit, metric.currencyCode)}"))
    add(CommandCodeDetailLine("剩余 ${formatCurrency(metric.remaining, metric.currencyCode)}"))
    metric.windowEnd?.let { end ->
        add(CommandCodeDetailLine("重置 ${formatResetTime(end)}"))
        add(
            CommandCodeDetailLine(
                text = "剩余 ${formatRemainingDuration(end, now)}",
                highlight = end.isAfter(now) && Duration.between(now, end).toMinutes() < 60,
            )
        )
    }
}

@Composable
internal fun RemainingDurationText(end: Instant, colors: StatusColors, modifier: Modifier = Modifier) {
    val now = Instant.now()
    val highlight = end.isAfter(now) && Duration.between(now, end).toMinutes() < 60
    Text(
        text = "剩余 ${formatRemainingDuration(end, now)}",
        style = MyTokenType.caption,
        color = if (highlight) colors.positive else MyTokenThemeTokens.colors.muted,
        modifier = modifier,
    )
}

private val shortExpiryFormatter = DateTimeFormatter.ofPattern("MM-dd")

internal fun formatShortExpiry(instant: Instant): String =
    shortExpiryFormatter.format(instant.atZone(ZoneId.systemDefault()))

/** 简洁页脚的紧凑倒计时：2h40m / 3d2h / 45m。 */
internal fun formatCompactCountdown(end: Instant, now: Instant = Instant.now()): String {
    if (!end.isAfter(now)) return "已结束"
    val totalMinutes = max(1L, Duration.between(now, end).toMinutes())
    val days = totalMinutes / (24 * 60)
    val hours = (totalMinutes % (24 * 60)) / 60
    val minutes = totalMinutes % 60
    return when {
        days > 0 -> "${days}d${hours}h"
        hours > 0 -> "${hours}h${minutes}m"
        else -> "${minutes}m"
    }
}

internal fun formatSubscriptionTime(instant: Instant?): String {
    if (instant == null) return "-"
    return subscriptionFormatter.format(instant.atZone(ZoneId.systemDefault()))
}

internal fun formatResetCardExpiry(instant: Instant): String =
    resetCardFormatter.format(instant.atZone(ZoneId.systemDefault()))

/** 详情页日期 chip 的紧凑格式：MM-dd HH:mm。 */
internal fun formatResetCardCompact(instant: Instant): String =
    resetCardCompactFormatter.format(instant.atZone(ZoneId.systemDefault()))

internal fun formatCommandCodeAmount(value: BigDecimal?): String =
    value?.setScale(2, java.math.RoundingMode.HALF_UP)?.toPlainString() ?: "-"

// CURRENCY_CONTRACT_TABLE_BEGIN
/** 已知货币代码/别名到符号的映射；与 shared/currency-contracts/currency-format-v1.json 对齐。 */
private val currencySymbols: Map<String, String> = mapOf(
    "CNY" to "¥",
    "RMB" to "¥",
    "¥" to "¥",
    "￥" to "¥",
    "人民币" to "¥",
    "元" to "¥",
    "USD" to "$",
    "$" to "$",
    "US$" to "$",
    "EUR" to "€",
    "€" to "€",
    "GBP" to "£",
    "£" to "£",
    "JPY" to "JP¥",
    "HKD" to "HK$",
)
// CURRENCY_CONTRACT_TABLE_END

// CURRENCY_CONTRACT_UNSYMBOLIZED_BEGIN
private val unsymbolizedCurrencyCodes: Set<String> = setOf(
    "单位",
)
// CURRENCY_CONTRACT_UNSYMBOLIZED_END

private val compactUnits = listOf(
    BigDecimal("1000") to "k",
    BigDecimal("1000000") to "M",
    BigDecimal("1000000000") to "B",
    BigDecimal("1000000000000") to "T",
)
private val compactThousand = BigDecimal("1000")

internal fun isKnownCurrencyCode(currencyCode: String?): Boolean {
    val trimmed = currencyCode?.trim().orEmpty()
    if (trimmed.isEmpty()) return false
    val key = trimmed.uppercase()
    if (currencySymbols.containsKey(key) || key in unsymbolizedCurrencyCodes) return true
    return key.length == 3 && key.all { it in 'A'..'Z' }
}

/** 仅真正未知的单位（如 Grsai 的「积分」）走紧凑数字展示；已知币种与空币种保持原格式。 */
internal fun isUnknownCurrencyCode(currencyCode: String?): Boolean {
    val code = currencyCode?.trim().orEmpty()
    return code.isNotEmpty() && !isKnownCurrencyCode(code)
}

internal fun currencySymbolFor(currencyCode: String?): String? {
    val key = currencyCode?.trim().orEmpty().uppercase()
    return currencySymbols[key]
}

internal fun formatCurrency(value: BigDecimal?, currencyCode: String?): String {
    if (value == null) return "-"
    val amount = value.setScale(2, RoundingMode.HALF_UP).toPlainString()
    val code = currencyCode?.trim().orEmpty()
    if (code.isEmpty()) return amount
    if (isUnknownCurrencyCode(code)) return formatCompactIntegral(value)
    val key = code.uppercase()
    val symbol = currencySymbols[key]
    return if (symbol != null) "$symbol$amount" else "$key $amount"
}

/**
 * 紧凑数字（不带单位）：k=10³ / M=10⁶ / B=10⁹ / T=10¹²。
 * 尾数四舍五入保留 1 位小数并去掉末尾 .0；舍入后达到 1000 升一级；
 * < 1000 四舍五入保留最多 2 位小数，舍入（按 1 位小数）达到 1000 进位 1k；
 * 负数舍入后为 0 输出 "0"。
 */
internal fun formatCompactIntegral(value: BigDecimal?): String {
    if (value == null) return "-"
    if (value.signum() == 0) return "0"
    val negative = value.signum() < 0
    val abs = value.abs()
    val prefix = if (negative) "-" else ""
    val level = compactUnits.indexOfLast { abs >= it.first }
    if (level < 0) {
        if (abs.setScale(1, RoundingMode.HALF_UP) >= compactThousand) return "${prefix}1k"
        val rounded = abs.setScale(2, RoundingMode.HALF_UP)
        if (rounded.signum() == 0) return "0"
        return prefix + stripCompactDecimal(rounded)
    }
    var unitLevel = level
    while (unitLevel < compactUnits.lastIndex) {
        val mantissa = abs.divide(compactUnits[unitLevel].first, 1, RoundingMode.HALF_UP)
        if (mantissa < compactThousand) {
            return prefix + stripCompactDecimal(mantissa) + compactUnits[unitLevel].second
        }
        unitLevel++
    }
    val mantissa = abs.divide(compactUnits[unitLevel].first, 1, RoundingMode.HALF_UP)
    return prefix + stripCompactDecimal(mantissa) + compactUnits[unitLevel].second
}

private fun stripCompactDecimal(value: BigDecimal): String =
    if (value.signum() == 0) "0" else value.stripTrailingZeros().toPlainString()

/** 完整精确值 + 单位（如 `30,301,762 积分`），供无障碍朗读、提示与告警文案使用；context 已含单位时不重复追加。 */
internal fun formatCurrencyExact(
    value: BigDecimal?,
    currencyCode: String?,
    context: String? = null,
): String {
    if (value == null) return "-"
    if (!isUnknownCurrencyCode(currencyCode)) return formatCurrency(value, currencyCode)
    val number = formatExactNumber(value)
    val code = currencyCode?.trim().orEmpty()
    if (code.isEmpty() || (context != null && contextIncludesUnit(context, code))) return number
    return "$number $code"
}

/** 未知币种主数值紧凑显示；context 已含单位时不重复追加，已知币种沿用金额格式。 */
internal fun formatCurrencyWithUnit(
    value: BigDecimal?,
    currencyCode: String?,
    context: String? = null,
): String {
    if (value == null) return "-"
    val code = currencyCode?.trim().orEmpty()
    if (!isUnknownCurrencyCode(code)) return formatCurrency(value, code)
    val compact = formatCompactIntegral(value)
    if (context != null && contextIncludesUnit(context, code)) return compact
    return "$compact $code"
}

/** 判断上下文是否已包含单位：trim + 大小写不敏感 + ASCII/单字符 CJK 词边界。 */
internal fun contextIncludesUnit(context: String?, code: String?): Boolean {
    val trimmedContext = context?.trim().orEmpty()
    val trimmedCode = code?.trim().orEmpty()
    if (trimmedContext.isEmpty() || trimmedCode.isEmpty()) return false
    val lowerContext = trimmedContext.lowercase()
    val lowerCode = trimmedCode.lowercase()
    var searchStart = 0
    while (true) {
        val index = lowerContext.indexOf(lowerCode, searchStart)
        if (index < 0) return false
        val before = if (index > 0) lowerContext[index - 1] else null
        val afterIndex = index + lowerCode.length
        val after = if (afterIndex < lowerContext.length) lowerContext[afterIndex] else null
        if (boundariesAllowMatch(before, after, trimmedCode)) return true
        searchStart = index + 1
    }
}

private fun boundariesAllowMatch(before: Char?, after: Char?, code: String): Boolean {
    val hasAsciiAlphanumeric = code.any { it.isAsciiAlphanumeric() }
    if (hasAsciiAlphanumeric) {
        if (before?.isAsciiAlphanumeric() == true) return false
        if (after?.isAsciiAlphanumeric() == true) return false
        return true
    }
    if (code.length == 1 && code[0].isLetter()) {
        if (before?.isLetter() == true) return false
        if (after?.isLetter() == true) return false
        return true
    }
    return true
}

private fun Char.isAsciiAlphanumeric(): Boolean =
    this in 'A'..'Z' || this in 'a'..'z' || this in '0'..'9'

private fun formatExactNumber(value: BigDecimal?): String {
    if (value == null) return "-"
    if (value.signum() == 0) return "0"
    val plain = value.abs().stripTrailingZeros().toPlainString()
    val dot = plain.indexOf('.')
    val integer = if (dot < 0) plain else plain.substring(0, dot)
    val fraction = if (dot < 0) "" else plain.substring(dot)
    val grouped = integer.reversed().chunked(3).joinToString(",").reversed()
    return (if (value.signum() < 0) "-" else "") + grouped + fraction
}

/** 未知币种的主数值补上精确值无障碍描述；已知货币保持原样。 */
internal fun Modifier.currencyValueSemantics(
    value: BigDecimal?,
    currencyCode: String?,
    prefix: String = "",
    suffix: String = "",
): Modifier =
    if (isUnknownCurrencyCode(currencyCode)) {
        semantics { contentDescription = prefix + formatCurrencyExact(value, currencyCode) + suffix }
    } else {
        this
    }

/** OpenCode 卡片共用策略：固定三窗口顺序，并区分续费与到期时间。 */
internal object OpenCodeCardPolicy {
    private val metricOrder = listOf("fiveHour", "weekly", "monthly")

    fun orderedMetrics(metrics: List<UsageMetric>): List<UsageMetric> {
        val byID = metrics.associateBy(UsageMetric::id)
        return metricOrder.mapNotNull(byID::get)
    }

    fun lifecyclePrefix(billingMode: String?): String =
        if (billingMode == "取消续订") "到期" else "续费"
}


@Composable
internal fun UsageProgressBar(
    percent: Double?,
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = 4.dp,
) {
    val fraction = ((percent ?: 0.0).coerceIn(0.0, 100.0) / 100.0).toFloat()
    val track = MyTokenThemeTokens.colors.track
    Canvas(modifier = modifier.fillMaxWidth().height(height)) {
        val radius = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(color = track, cornerRadius = radius)
        if (fraction > 0f) {
            drawRoundRect(
                color = color,
                size = Size(size.width * fraction, size.height),
                cornerRadius = radius,
            )
        }
    }
}

@Composable
fun UsageMetricGrid(
    metrics: List<UsageMetric>,
    modifier: Modifier = Modifier,
    columns: Int = 2,
) {
    val colors = statusColors()
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        metrics.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                row.forEach { metric ->
                    MetricCell(metric, colors, Modifier.weight(1f))
                }
                repeat(columns - row.size) { Spacer(modifier = Modifier.weight(1f)) }
            }
        }
    }
}

internal enum class ResetCardsBadgeStyle {
    Compact,
    Detail,
}

@Composable
internal fun ResetCardsBadge(
    metric: UsageMetric,
    style: ResetCardsBadgeStyle,
    modifier: Modifier = Modifier,
) {
    val cards = metric.resetCards
    if (cards.isEmpty()) return
    var expanded by remember(metric.id, cards) { mutableStateOf(false) }
    val colors = MyTokenThemeTokens.colors
    val text = "${cards.size} 张重置卡"
    val detail = style == ResetCardsBadgeStyle.Detail
    val chipShape = RoundedCornerShape(5.dp)

    // 设计稿 chip：浅底 hairline + 叠卡图标。击区保持 24dp 行高，不撑开标签行。
    Box(
        modifier = modifier
            .height(24.dp)
            .clip(RoundedCornerShape(6.dp))
            .clickable { expanded = !expanded }
            .semantics { contentDescription = text },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .height(if (detail) 19.dp else 17.dp)
                .clip(chipShape)
                .background(colors.subtle)
                .border(1.dp, colors.line, chipShape)
                .testTag("reset_chip")
                .padding(horizontal = if (detail) 6.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (detail) 4.dp else 3.dp),
        ) {
            ResetCardsGlyph(
                color = colors.muted,
                modifier = Modifier.size(width = 9.dp, height = 8.dp),
            )
            Text(
                text = if (detail) "× ${cards.size}" else cards.size.toString(),
                style = MyTokenType.micro,
                fontWeight = FontWeight(650),
                color = colors.muted,
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(210.dp),
            shape = RoundedCornerShape(MyTokenRadius.inner),
            containerColor = resetCardsMenuContainer(),
            tonalElevation = 0.dp,
            shadowElevation = 12.dp,
            border = BorderStroke(1.dp, resetCardsMenuBorder()),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(all = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "重置卡到期时间",
                    style = MyTokenType.label,
                    color = colors.muted,
                )
                cards.forEachIndexed { index, card ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = (index + 1).toString(),
                            style = MyTokenType.micro.copy(fontFamily = FontFamily.Monospace),
                            color = colors.muted,
                            modifier = Modifier.width(14.dp),
                            textAlign = TextAlign.End,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = formatResetCardExpiry(card.expiresAt),
                            style = MyTokenType.micro.copy(fontFamily = FontFamily.Monospace),
                            color = colors.ink,
                        )
                    }
                }
            }
        }
    }
}

/** 小票据图标：票据轮廓 + 虚线撕口，用于重置卡数量。 */
@Composable
internal fun ResetCardsGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 1.dp.toPx()
        val w = size.width
        val h = size.height
        val inset = stroke / 2f
        drawRoundRect(
            color = color,
            topLeft = Offset(inset, h * 0.16f),
            size = Size(w - inset * 2f, h * 0.72f),
            cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
            style = Stroke(width = stroke),
        )
        drawLine(
            color = color,
            start = Offset(w * 0.36f, h * 0.24f),
            end = Offset(w * 0.36f, h * 0.80f),
            strokeWidth = stroke,
            pathEffect = PathEffect.dashPathEffect(
                floatArrayOf(w * 0.08f, w * 0.08f),
            ),
        )
    }
}

/** 菜单属于浮层：使用 overlay 底色 + hairline，由 Surface 统一投影。 */
@Composable
private fun resetCardsMenuContainer(): Color = MyTokenThemeTokens.colors.overlay

@Composable
private fun resetCardsMenuBorder(): Color = MyTokenThemeTokens.colors.line


@Composable
internal fun XiaomiAPIMetrics(metrics: List<UsageMetric>, modifier: Modifier = Modifier) {
    val byID = metrics.associateBy(UsageMetric::id)
    val accountOrder = listOf("account-balance", "total-consumption", "cash-balance", "gift-balance")
    val tokenOrder = listOf("total-tokens", "output-tokens", "cache-tokens", "input-tokens")

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 620.dp) 4 else 2
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            XiaomiMetricRows(accountOrder, byID, columns)
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = "Token",
                    style = MyTokenType.caption,
                    fontWeight = FontWeight.SemiBold,
                    color = MyTokenThemeTokens.colors.muted,
                )
                XiaomiMetricRows(tokenOrder, byID, columns)
            }
        }
    }
}

@Composable
private fun XiaomiMetricRows(
    order: List<String>,
    byID: Map<String, UsageMetric>,
    columns: Int,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        order.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { id ->
                    XiaomiMetricCell(byID[id], Modifier.weight(1f))
                }
                repeat(columns - row.size) { Spacer(modifier = Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun XiaomiMetricCell(metric: UsageMetric?, modifier: Modifier = Modifier) {
    val colors = statusColors()
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = metric?.label ?: "-",
            style = MyTokenType.caption,
            color = MyTokenThemeTokens.colors.muted,
        )
        Text(
            text = when {
                metric == null -> "-"
                metric.unit == ai.routin.mytoken.domain.model.UsageMetricUnit.Currency -> formatCurrency(metric.value, metric.currencyCode)
                else -> formatGrouped(metric.value)
            },
            modifier = if (metric?.unit == ai.routin.mytoken.domain.model.UsageMetricUnit.Currency) {
                Modifier.currencyValueSemantics(metric.value, metric.currencyCode)
            } else {
                Modifier
            },
            style = MyTokenType.numericValue,
            fontWeight = FontWeight.SemiBold,
            color = if (metric?.presentation == ai.routin.mytoken.domain.model.UsageMetricPresentation.Balance) {
                statusColor(metric, null, colors)
            } else {
                MyTokenThemeTokens.colors.ink
            },
        )
    }
}

@Composable
private fun MetricCell(metric: UsageMetric, colors: StatusColors, modifier: Modifier = Modifier) {
    when (metric.presentation) {
        ai.routin.mytoken.domain.model.UsageMetricPresentation.Progress -> ProgressCell(metric, colors, modifier)
        ai.routin.mytoken.domain.model.UsageMetricPresentation.Balance -> BalanceCell(metric, colors, modifier)
        ai.routin.mytoken.domain.model.UsageMetricPresentation.Status -> StatusCell(metric, colors, modifier)
        ai.routin.mytoken.domain.model.UsageMetricPresentation.Value -> ValueCell(metric, colors, modifier)
    }
}

@Composable
private fun ProgressCell(metric: UsageMetric, colors: StatusColors, modifier: Modifier = Modifier) {
    val percent = progressPercent(metric)
    val color = progressColor(metric, colors)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(metric.label, style = MyTokenType.label, color = MyTokenThemeTokens.colors.muted, modifier = Modifier.weight(1f))
            Text(formatPercent(percent), style = MyTokenType.numericValue, fontWeight = FontWeight.SemiBold, color = color)
        }
        UsageProgressBar(percent = percent, color = color)
        MetricText("已用 ${formatAmount(metric.used, metric)} / ${formatAmount(metric.limit, metric)}")
        metric.remaining?.let { MetricText("剩余 ${formatAmount(it, metric)}") }
        metric.windowEnd?.let {
            MetricText("重置 ${formatResetTime(it)}")
            RemainingDurationText(it, colors)
        }
    }
}

@Composable
private fun BalanceCell(metric: UsageMetric, colors: StatusColors, modifier: Modifier = Modifier) {
    val caption = when {
        // 多币种账户的指标 id 带币种后缀（如 balance-CNY），用前缀匹配保持同一套标题。
        metric.id == "balance" || metric.id.startsWith("balance-") -> "账户余额"
        metric.id == "grantedBalance" || metric.id.startsWith("grantedBalance-") -> "赠金余额"
        metric.id == "toppedUpBalance" || metric.id.startsWith("toppedUpBalance-") -> "充值余额"
        else -> metric.label
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            formatAmount(metric.value, metric),
            modifier = if (metric.unit == ai.routin.mytoken.domain.model.UsageMetricUnit.Currency) {
                Modifier.currencyValueSemantics(metric.value, metric.currencyCode)
            } else {
                Modifier
            },
            style = MyTokenType.numericValue,
            fontWeight = FontWeight.SemiBold,
            color = statusColor(metric, null, colors),
        )
        Text(caption, style = MyTokenType.caption, color = MyTokenThemeTokens.colors.muted)
    }
}

@Composable
private fun StatusCell(metric: UsageMetric, colors: StatusColors, modifier: Modifier = Modifier) {
    val available = metric.healthState != UsageMetricHealthState.Unavailable
    val caption = if (metric.id == "availability") "账户状态" else metric.label
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(if (available) "可用" else "不可用", style = MyTokenType.numericValue, fontWeight = FontWeight.SemiBold, color = statusColor(metric, null, colors))
        Text(caption, style = MyTokenType.caption, color = MyTokenThemeTokens.colors.muted)
    }
}

@Composable
private fun ValueCell(metric: UsageMetric, colors: StatusColors, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            formatAmount(metric.value, metric),
            modifier = if (metric.unit == ai.routin.mytoken.domain.model.UsageMetricUnit.Currency) {
                Modifier.currencyValueSemantics(metric.value, metric.currencyCode)
            } else {
                Modifier
            },
            style = MyTokenType.numericValue,
            fontWeight = FontWeight.SemiBold,
            color = MyTokenThemeTokens.colors.ink,
        )
        Text(metric.label, style = MyTokenType.caption, color = MyTokenThemeTokens.colors.muted)
    }
}

@Composable
internal fun GLMMetrics(metrics: List<UsageMetric>, modifier: Modifier = Modifier, columns: Int = 2) {
    val colors = statusColors()
    val progress = metrics.filter { it.presentation == ai.routin.mytoken.domain.model.UsageMetricPresentation.Progress }
    val calls = metrics.filter { it.id == "model-calls" || it.id == "zcode-mcp" }
    val activity = listOf(
        "activity-total-tokens",
        "activity-peak-tokens",
        "activity-usage-duration",
        "activity-current-streak",
        "activity-longest-streak"
    ).mapNotNull { id -> metrics.firstOrNull { it.id == id } }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        progress.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                row.forEach { metric ->
                    val percent = progressPercent(metric)
                    val color = progressColor(metric, colors)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(metric.label, style = MyTokenType.label, color = MyTokenThemeTokens.colors.muted, modifier = Modifier.weight(1f))
                            Text(formatPercent(percent), style = MyTokenType.numericValue, fontWeight = FontWeight.SemiBold, color = color)
                        }
                        UsageProgressBar(percent = percent, color = color)
                        metric.windowEnd?.let {
                            Text("重置 ${formatResetTime(it)}", style = MyTokenType.caption, color = MyTokenThemeTokens.colors.muted)
                            RemainingDurationText(it, colors)
                        }
                        if (metric.resetCards.isNotEmpty()) {
                            ResetCardsBadge(metric = metric, style = ResetCardsBadgeStyle.Detail)
                        }
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        calls.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                row.forEach { metric ->
                    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(metric.label, style = MyTokenType.label, color = MyTokenThemeTokens.colors.muted, modifier = Modifier.weight(1f))
                        Text("${formatCompact(metric.value)} 次", style = MyTokenType.numericValue, fontWeight = FontWeight.SemiBold)
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (activity.isNotEmpty()) {
            Text(
                text = "活跃度",
                style = MyTokenType.caption,
                color = MyTokenThemeTokens.colors.muted,
            )
            activity.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    row.forEach { metric ->
                        GLMActivityMetric(metric, Modifier.weight(1f))
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun GLMActivityMetric(metric: UsageMetric, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = glmActivityText(metric),
            style = MyTokenType.numericValue,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = metric.label,
            style = MyTokenType.caption,
            color = MyTokenThemeTokens.colors.muted,
        )
    }
}

private fun glmActivityText(metric: UsageMetric): String = when (metric.id) {
    "activity-total-tokens", "activity-peak-tokens" -> formatCompact(metric.value)
    "activity-usage-duration" -> formatUsageDuration(metric.value)
    "activity-current-streak", "activity-longest-streak" -> "${formatDecimal(metric.value)}天"
    else -> formatDecimal(metric.value)
}

internal fun formatUsageDuration(milliseconds: BigDecimal?): String {
    if (milliseconds == null) return "-"
    val totalMinutes = milliseconds.divide(BigDecimal(60_000), 0, RoundingMode.DOWN).toLong()
    val days = totalMinutes / (24 * 60)
    val hours = (totalMinutes % (24 * 60)) / 60
    val minutes = totalMinutes % 60
    val parts = buildList {
        if (days > 0) add("${days}天")
        if (hours > 0) add("${hours}小时")
        if (minutes > 0 || isEmpty()) add("${minutes}分钟")
    }
    return parts.joinToString("")
}

@Composable
internal fun VolcengineMetrics(metrics: List<UsageMetric>, modifier: Modifier = Modifier, columns: Int = 2) {
    val colors = statusColors()
    val rowItems = metrics.take(columns)
    val monthly = metrics.firstOrNull { it.id == "monthly" }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            rowItems.forEach { ProgressCell(it, colors, Modifier.weight(1f)) }
            repeat(columns - rowItems.size) { Spacer(Modifier.weight(1f)) }
        }
        monthly?.let {
            val percent = progressPercent(it)
            val color = progressColor(it, colors)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(it.label, style = MyTokenType.label, color = MyTokenThemeTokens.colors.muted, modifier = Modifier.weight(1f))
                    Text(formatPercent(percent), style = MyTokenType.numericValue, fontWeight = FontWeight.SemiBold, color = color)
                }
                UsageProgressBar(percent = percent, color = color)
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        MetricText("已用 ${formatAmount(it.used, it)} / ${formatAmount(it.limit, it)}")
                        it.windowEnd?.let { end -> MetricText("重置 ${formatResetTime(end)}") }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        it.remaining?.let { value -> MetricText("剩余 ${formatAmount(value, it)}") }
                        it.windowEnd?.let { end -> RemainingDurationText(end, colors) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NewAPIMetrics(metrics: List<UsageMetric>, modifier: Modifier = Modifier, columns: Int = 2) {
    val colors = statusColors()
    val quota = metrics.firstOrNull { it.id == "quota-progress" }
    val tokens = listOf("today-token", "one-day-token", "seven-day-token", "thirty-day-token").mapNotNull { id -> metrics.firstOrNull { it.id == id } }
    val activities = listOf(
        Triple("RPM", metrics.firstOrNull { it.id == "rpm" }, "近 60 秒请求"),
        Triple("TPM", metrics.firstOrNull { it.id == "tpm" }, "近 60 秒 Token"),
        Triple("账户累计请求", metrics.firstOrNull { it.id == "request-count" }, "当前用户全部 API 请求"),
    )
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        quota?.let {
            val percent = progressPercent(it)
            val color = progressColor(it, colors)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(it.label, style = MyTokenType.label, color = MyTokenThemeTokens.colors.muted, modifier = Modifier.weight(1f))
                    Text(formatPercent(percent), style = MyTokenType.numericValue, fontWeight = FontWeight.SemiBold, color = color)
                }
                UsageProgressBar(percent = percent, color = color)
                Row {
                    MetricText("已用 ${formatAmount(it.used, it)} / ${formatAmount(it.limit, it)}", Modifier.weight(1.2f))
                    it.remaining?.let { value -> MetricText("剩余 ${formatAmount(value, it)}", Modifier.weight(1f)) }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row {
                Text("Token 消耗", style = MyTokenType.label, color = MyTokenThemeTokens.colors.muted, modifier = Modifier.weight(1f))
                Text("单位 Token", style = MyTokenType.caption, color = MyTokenThemeTokens.colors.muted)
            }
            tokens.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    row.forEach { item -> TokenCell(item, metrics.firstOrNull { cost -> cost.id == "${item.id}-cost" }, Modifier.weight(1f)) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("请求活动", style = MyTokenType.label, color = MyTokenThemeTokens.colors.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                activities.forEach { (label, metric, detail) ->
                    Column(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(label, style = MyTokenType.caption, color = MyTokenThemeTokens.colors.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                        Text(formatCompact(metric?.value), style = MyTokenType.numericValue, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                        Text(detail, style = MyTokenType.caption, color = MyTokenThemeTokens.colors.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
private fun TokenCell(metric: UsageMetric, cost: UsageMetric?, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(metric.label, style = MyTokenType.caption, color = MyTokenThemeTokens.colors.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Text(formatGrouped(metric.value), style = MyTokenType.numericValue, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        Text("≈ ${formatCurrency(cost?.value, cost?.currencyCode)}", style = MyTokenType.caption, color = MyTokenThemeTokens.colors.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}

private fun formatAmount(value: BigDecimal?, metric: UsageMetric): String = when (metric.unit) {
    ai.routin.mytoken.domain.model.UsageMetricUnit.Currency -> formatCurrency(value, metric.currencyCode)
    else -> formatDecimal(value)
}

@Composable
private fun MetricText(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MyTokenType.caption, color = MyTokenThemeTokens.colors.muted, modifier = modifier)
}

@Composable
internal fun CommandCodeMetrics(
    metrics: List<UsageMetric>,
    modifier: Modifier = Modifier,
    columns: Int = 2,
    showsBalanceBreakdown: Boolean = true,
) {
    val byId = metrics.associateBy(UsageMetric::id)
    val colors = statusColors()
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            CommandCodeProgressMetric(byId["five-hour"], "5 小时", colors, Modifier.weight(1f))
            CommandCodeProgressMetric(byId["weekly"], "周", colors, Modifier.weight(1f))
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.Top,
        ) {
            CommandCodeMonthlyMetric(byId["credit-progress"], colors, Modifier.weight(1f))
            if (showsBalanceBreakdown) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    CommandCodeRequestMetric(byId["request-count"], Modifier.weight(1f))
                    CommandCodeValueMetric(byId["purchased-remaining"], "购买剩余", colors, Modifier.weight(1f))
                    CommandCodeValueMetric(byId["free-remaining"], "赠送剩余", colors, Modifier.weight(1f))
                }
            } else {
                CommandCodeRequestMetric(
                    metric = byId["request-count"],
                    modifier = Modifier.weight(1f),
                    horizontal = true,
                )
            }
        }
    }
}

@Composable
private fun CommandCodeProgressMetric(
    metric: UsageMetric?,
    fallbackLabel: String,
    colors: StatusColors,
    modifier: Modifier = Modifier,
) {
    if (metric == null) {
        CommandCodePlaceholder(fallbackLabel, modifier)
        return
    }
    val percent = progressPercent(metric)
    val color = progressColor(metric, colors)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(metric.label.ifEmpty { fallbackLabel }, style = MyTokenType.label, color = MyTokenThemeTokens.colors.muted, modifier = Modifier.weight(1f))
            Text(formatPercent(percent), style = MyTokenType.numericValue, fontWeight = FontWeight.SemiBold, color = color)
        }
        UsageProgressBar(percent = percent, color = color)
        commandCodeProgressDetailLines(metric, Instant.now()).forEach { line ->
            Text(
                text = line.text,
                style = MyTokenType.caption,
                color = if (line.highlight) colors.positive else MyTokenThemeTokens.colors.muted,
            )
        }
    }
}

@Composable
private fun CommandCodeMonthlyMetric(
    metric: UsageMetric?,
    colors: StatusColors,
    modifier: Modifier = Modifier,
) {
    if (metric == null) {
        CommandCodePlaceholder("月", modifier)
        return
    }
    val percent = progressPercent(metric)
    val color = progressColor(metric, colors)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(metric.label.ifEmpty { "月" }, style = MyTokenType.label, color = MyTokenThemeTokens.colors.muted, modifier = Modifier.weight(1f))
            Text(formatPercent(percent), style = MyTokenType.numericValue, fontWeight = FontWeight.SemiBold, color = color)
        }
        UsageProgressBar(percent = percent, color = color)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "已用 ${formatCurrency(metric.used, metric.currencyCode)}",
                style = MyTokenType.caption,
                color = MyTokenThemeTokens.colors.muted,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "剩余 ${formatCurrency(metric.remaining, metric.currencyCode)}",
                style = MyTokenType.caption,
                color = MyTokenThemeTokens.colors.muted,
            )
        }
        metric.windowEnd?.let { end ->
            Text(
                text = formatResetTime(end),
                style = MyTokenType.caption,
                color = MyTokenThemeTokens.colors.muted,
            )
        }
    }
}

@Composable
private fun CommandCodeRequestMetric(
    metric: UsageMetric?,
    modifier: Modifier = Modifier,
    horizontal: Boolean = false,
) {
    if (metric == null) {
        if (horizontal) {
            Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "累计请求",
                    style = MyTokenType.label,
                    color = MyTokenThemeTokens.colors.muted,
                    modifier = Modifier.weight(1f),
                )
                Text("-", style = MyTokenType.numericValue, fontWeight = FontWeight.SemiBold)
            }
        } else {
            CommandCodePlaceholder("累计请求", modifier)
        }
        return
    }
    if (horizontal) {
        Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = metric.label.ifEmpty { "累计请求" },
                style = MyTokenType.label,
                color = MyTokenThemeTokens.colors.muted,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${formatCompact(metric.value)} 次",
                style = MyTokenType.numericValue,
                fontWeight = FontWeight.SemiBold,
            )
        }
    } else {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = metric.label.ifEmpty { "累计请求" },
                style = MyTokenType.label,
                color = MyTokenThemeTokens.colors.muted,
            )
            Text(
                text = "${formatCompact(metric.value)} 次",
                style = MyTokenType.numericValue,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun CommandCodeValueMetric(
    metric: UsageMetric?,
    fallbackLabel: String,
    colors: StatusColors,
    modifier: Modifier = Modifier,
) {
    if (metric == null) {
        CommandCodePlaceholder(fallbackLabel, modifier)
        return
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(metric.label.ifEmpty { fallbackLabel }, style = MyTokenType.label, color = MyTokenThemeTokens.colors.muted)
        Text(
            text = formatCurrency(metric.value, metric.currencyCode),
            modifier = Modifier.currencyValueSemantics(metric.value, metric.currencyCode),
            style = MyTokenType.numericValue,
            fontWeight = FontWeight.SemiBold,
            color = statusColor(metric, null, colors),
        )
    }
}

@Composable
private fun CommandCodePlaceholder(label: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MyTokenType.label, color = MyTokenThemeTokens.colors.muted)
        Text("-", style = MyTokenType.numericValue, fontWeight = FontWeight.SemiBold)
    }
}
