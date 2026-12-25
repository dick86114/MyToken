package ai.routin.mytoken.core.currency

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 币种符号表、已知/未知币种判定与未知币种紧凑格式的唯一实现。
 * feature-home 首页/详情与 app 小组件共用；静态表 + 现有 BigDecimal 算法，不引入每调用 Map/List 分配。
 * 契约见 shared/currency-contracts/currency-format-v1.json。
 */
object CurrencyFormatting {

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

    fun isKnownCurrencyCode(currencyCode: String?): Boolean {
        val trimmed = currencyCode?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        val key = trimmed.uppercase()
        if (currencySymbols.containsKey(key) || key in unsymbolizedCurrencyCodes) return true
        return key.length == 3 && key.all { it in 'A'..'Z' }
    }

    /** 仅真正未知的单位（如 Grsai 的「积分」）走紧凑数字展示；已知币种与空币种保持原格式。 */
    fun isUnknownCurrencyCode(currencyCode: String?): Boolean {
        val code = currencyCode?.trim().orEmpty()
        return code.isNotEmpty() && !isKnownCurrencyCode(code)
    }

    fun currencySymbolFor(currencyCode: String?): String? {
        val key = currencyCode?.trim().orEmpty().uppercase()
        return currencySymbols[key]
    }

    fun formatCurrency(value: BigDecimal?, currencyCode: String?): String {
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
    fun formatCompactIntegral(value: BigDecimal?): String {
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
    fun formatCurrencyExact(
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

    /** 判断上下文是否已包含单位：trim + 大小写不敏感 + ASCII/单字符 CJK 词边界。 */
    fun contextIncludesUnit(context: String?, code: String?): Boolean {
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
}
