package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.currency.CurrencyFormatting
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.core.ui.MyTokenRadius
import ai.routin.mytoken.core.ui.MyTokenThemeTokens
import ai.routin.mytoken.core.ui.MyTokenType
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.math.RoundingMode
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.max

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

internal fun formatResetCardExpiry(instant: Instant): String =
    resetCardFormatter.format(instant.atZone(ZoneId.systemDefault()))

/** 详情页日期 chip 的紧凑格式：MM-dd HH:mm。 */
internal fun formatResetCardCompact(instant: Instant): String =
    resetCardCompactFormatter.format(instant.atZone(ZoneId.systemDefault()))

internal fun isKnownCurrencyCode(currencyCode: String?): Boolean =
    CurrencyFormatting.isKnownCurrencyCode(currencyCode)

/** 仅真正未知的单位（如 Grsai 的「积分」）走紧凑数字展示；已知币种与空币种保持原格式。 */
internal fun isUnknownCurrencyCode(currencyCode: String?): Boolean =
    CurrencyFormatting.isUnknownCurrencyCode(currencyCode)

internal fun currencySymbolFor(currencyCode: String?): String? =
    CurrencyFormatting.currencySymbolFor(currencyCode)

internal fun formatCurrency(value: BigDecimal?, currencyCode: String?): String =
    CurrencyFormatting.formatCurrency(value, currencyCode)

internal fun formatCompactIntegral(value: BigDecimal?): String =
    CurrencyFormatting.formatCompactIntegral(value)

/** 完整精确值 + 单位（如 `30,301,762 积分`），供无障碍朗读、提示与告警文案使用；context 已含单位时不重复追加。 */
internal fun formatCurrencyExact(
    value: BigDecimal?,
    currencyCode: String?,
    context: String? = null,
): String = CurrencyFormatting.formatCurrencyExact(value, currencyCode, context)

/** 判断上下文是否已包含单位：trim + 大小写不敏感 + ASCII/单字符 CJK 词边界。 */
internal fun contextIncludesUnit(context: String?, code: String?): Boolean =
    CurrencyFormatting.contextIncludesUnit(context, code)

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
