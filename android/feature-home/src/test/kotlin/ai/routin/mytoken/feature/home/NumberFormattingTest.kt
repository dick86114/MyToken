package ai.routin.mytoken.feature.home

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class NumberFormattingTest {
    @Test
    fun decimalValuesRoundToAtMostTwoFractionDigits() {
        assertEquals("12.35", formatDecimal(BigDecimal("12.345")))
        assertEquals("12.34", formatDecimal(BigDecimal("12.344")))
        assertEquals("7", formatDecimal(BigDecimal("7")))
    }

    @Test
    fun compactValuesKeepAtMostTwoFractionDigits() {
        assertEquals("4.57K", formatCompact(BigDecimal("4567")))
        assertEquals("0.13", formatCompact(BigDecimal("0.1342")))
        assertEquals("120K", formatCompact(BigDecimal("120000")))
    }

    @Test
    fun percentValuesRoundToInteger() {
        assertEquals("0%", formatPercent(0.1342))
        assertEquals("68%", formatPercent(67.555))
        assertEquals("21%", formatPercent(21.34))
        assertEquals("42%", formatPercent(42.0))
    }

    @Test
    fun balanceAmountSplitsCurrencyMarkFromNumber() {
        assertEquals(BalanceAmountParts("¥", "12.36", ""), splitBalanceAmount("¥12.36"))
        assertEquals(BalanceAmountParts("$", "0.00", ""), splitBalanceAmount("$0.00"))
        assertEquals(BalanceAmountParts("€", "7.20", ""), splitBalanceAmount("€7.20"))
        assertEquals(BalanceAmountParts("", "9,000.00", "USD"), splitBalanceAmount("9,000.00 USD"))
        assertEquals(BalanceAmountParts("", "9,000.00", ""), splitBalanceAmount("9,000.00"))
        assertEquals(BalanceAmountParts("", "30.3M", ""), splitBalanceAmount("30.3M"))
        assertEquals(BalanceAmountParts("", "-1.5k", ""), splitBalanceAmount("-1.5k"))
        assertEquals(BalanceAmountParts("", "-", ""), splitBalanceAmount("-"))
    }

    @Test
    fun currencyCodesUseLeadingSymbols() {
        assertEquals("¥12.36", formatCurrency(BigDecimal("12.36"), "CNY"))
        assertEquals("$0.00", formatCurrency(BigDecimal("0"), "USD"))
        assertEquals("€7.20", formatCurrency(BigDecimal("7.2"), "EUR"))
        assertEquals("¥0.00", formatCurrency(BigDecimal("0.004"), "CNY"))
    }

    @Test
    fun unknownCurrencyUsesCompactNumbersWithoutUnit() {
        val cases = listOf(
            "0" to "0",
            "0.5" to "0.5",
            "128.50" to "128.5",
            "999" to "999",
            "999.99" to "1k",
            "1000" to "1k",
            "1234" to "1.2k",
            "12345" to "12.3k",
            "123456" to "123.5k",
            "999950" to "1M",
            "1000000" to "1M",
            "30301762" to "30.3M",
            "100000000" to "100M",
            "1250000000" to "1.3B",
            "-1500" to "-1.5k",
        )
        cases.forEach { (raw, expected) ->
            assertEquals(
                "formatCurrency($raw, \"积分\")",
                expected,
                formatCurrency(BigDecimal(raw), "积分"),
            )
        }
        // 进位边界与负数、零值覆盖。
        assertEquals("1M", formatCurrency(BigDecimal("999950.00"), "积分"))
        assertEquals("1B", formatCurrency(BigDecimal("999999999"), "积分"))
        assertEquals("1k", formatCurrency(BigDecimal("999.95"), "积分"))
        assertEquals("-1.3B", formatCurrency(BigDecimal("-1250000000"), "积分"))
        assertEquals("-0.5", formatCurrency(BigDecimal("-0.5"), "积分"))
        assertEquals("0", formatCurrency(BigDecimal("0.004"), "积分"))
        assertEquals("-", formatCurrency(null, "积分"))
        // 无符号币种分支同样走紧凑数字。
        assertEquals("30.3M", formatCurrency(BigDecimal("30301762"), null))
    }

    @Test
    fun exactCurrencyKeepsPrecisionAndUnit() {
        assertEquals("30,301,762 积分", formatCurrencyExact(BigDecimal("30301762.00"), "积分"))
        assertEquals("3,800 积分", formatCurrencyExact(BigDecimal("3800"), "积分"))
        assertEquals("1,234,567.89 积分", formatCurrencyExact(BigDecimal("1234567.89"), "积分"))
        assertEquals("0.5 积分", formatCurrencyExact(BigDecimal("0.50"), "积分"))
        assertEquals("0 积分", formatCurrencyExact(BigDecimal("0.00"), "积分"))
        assertEquals("-1,500 积分", formatCurrencyExact(BigDecimal("-1500"), "积分"))
        assertEquals("12", formatCurrencyExact(BigDecimal("12.00"), null))
        assertEquals("¥12.36", formatCurrencyExact(BigDecimal("12.36"), "CNY"))
        assertEquals("-", formatCurrencyExact(null, "积分"))
    }
}
