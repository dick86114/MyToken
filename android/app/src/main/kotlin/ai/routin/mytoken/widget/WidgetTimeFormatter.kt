package ai.routin.mytoken.widget

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max

/** 组件时间文案：去「剩」倒计时、缓存 HH:mm 与周期短名映射。 */
object WidgetTimeFormatter {
    private val CLOCK_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    /**
     * 去「剩」倒计时（与 App 极简卡 P2 同口径）：`4h07m` / `5d03h` / `2d02h` / `38m` / `6d` / `已结束`。
     * `untilEpochMs == null` 返回 null（不展示倒计时）。
     */
    fun countdown(untilEpochMs: Long?, nowMs: Long): String? {
        if (untilEpochMs == null) return null
        if (untilEpochMs <= nowMs) return "已结束"
        val totalMinutes = max(1L, (untilEpochMs - nowMs) / 60_000L)
        val dayMinutes = 24 * 60
        val days = totalMinutes / dayMinutes
        val remainingMinutes = totalMinutes - days * dayMinutes
        val hours = remainingMinutes / 60
        val minutes = remainingMinutes - hours * 60
        return when {
            days > 0 -> if (hours > 0) "${days}d${twoDigit(hours.toInt())}h" else "${days}d"
            hours > 0 -> if (minutes > 0) "${hours}h${twoDigit(minutes.toInt())}m" else "${hours}h"
            else -> "${minutes}m"
        }
    }

    /** 缓存时间脚注：`缓存 12:40`；无采集时间时回落 `缓存`。 */
    fun cachedClock(fetchedAtEpochMs: Long?, zone: ZoneId = ZoneId.systemDefault()): String {
        if (fetchedAtEpochMs == null) return "缓存"
        val time = CLOCK_FORMAT.format(Instant.ofEpochMilli(fetchedAtEpochMs).atZone(zone))
        return "缓存 $time"
    }

    fun clock(fetchedAtEpochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        CLOCK_FORMAT.format(Instant.ofEpochMilli(fetchedAtEpochMs).atZone(zone))

    private fun twoDigit(value: Int): String = if (value < 10) "0$value" else "$value"
}

internal fun String.twoDigit(): String = if (length < 2) "0$this" else this

/** Locale-independent 大写短标签工具（避免默认 Locale 影响数字格式）。 */
internal fun formatInt(value: Int): String = String.format(Locale.US, "%d", value)
