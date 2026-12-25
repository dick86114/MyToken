package ai.routin.mytoken.core.currency

import java.io.File
import java.math.BigDecimal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun JsonObject.contractValue(key: String): JsonElement =
    this[key] ?: error("missing contract key: $key")

private fun JsonElement.contractValue(key: String): JsonElement =
    this.jsonObject.contractValue(key)

class CurrencyFormattingContractTest {
    private val canon = Json.parseToJsonElement(
        File(
            requireNotNull(System.getProperty("currency.contracts.dir")),
            "currency-format-v1.json",
        ).readText(),
    ).jsonObject

    @Test
    fun symbolsMatchSharedCanon() {
        val symbols = canon.contractValue("symbols").jsonObject
        for ((code, symbol) in symbols) {
            assertEquals(
                "currencySymbolFor($code)",
                symbol.jsonPrimitive.content,
                CurrencyFormatting.currencySymbolFor(code),
            )
        }
        val unsymbolized = canon.contractValue("knownCurrencies").contractValue("unsymbolizedCodes").jsonArray
        for (code in unsymbolized) {
            val raw = code.jsonPrimitive.content
            assertNull(raw, CurrencyFormatting.currencySymbolFor(raw))
            assertFalse(raw, CurrencyFormatting.isUnknownCurrencyCode(raw))
        }
    }

    @Test
    fun knownAndUnknownVectorsMatchSharedCanon() {
        val vectors = canon.contractValue("currencyVectors").jsonArray
        for (vector in vectors) {
            val obj = vector.jsonObject
            val rawInput = obj["input"]
            val input = if (rawInput == null || rawInput is JsonNull) null else rawInput.jsonPrimitive.content
            val unknown = obj.contractValue("unknown").jsonPrimitive.boolean
            val kind = obj.contractValue("kind").jsonPrimitive.content
            val symbol = obj["symbol"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull
            assertEquals("unknown($input)", unknown, CurrencyFormatting.isUnknownCurrencyCode(input ?: ""))
            when (kind) {
                "known-symbol" -> {
                    assertEquals("symbol($input)", symbol, CurrencyFormatting.currencySymbolFor(input))
                    val formatted = CurrencyFormatting.formatCurrency(BigDecimal("100"), input)
                    assertTrue("$input -> $formatted", formatted.startsWith(symbol!!))
                }
                "known-code-prefix" -> {
                    val normalized = obj.contractValue("normalized").jsonPrimitive.content
                    assertNull("symbol($input)", CurrencyFormatting.currencySymbolFor(input))
                    assertEquals(
                        "prefix($input)",
                        "${normalized} 100.00",
                        CurrencyFormatting.formatCurrency(BigDecimal("100"), input),
                    )
                }
                "empty-legacy" -> {
                    assertFalse(
                        "empty should not compact",
                        CurrencyFormatting.formatCurrency(BigDecimal("100"), input).contains("k"),
                    )
                }
            }
        }
    }

    @Test
    fun compactExamplesMatchSharedCanon() {
        val examples = canon.contractValue("unknownCurrency").contractValue("examples").jsonObject
        for ((input, expected) in examples) {
            assertEquals(
                "compact($input)",
                expected.jsonPrimitive.content,
                CurrencyFormatting.formatCurrency(BigDecimal(input), "积分"),
            )
        }
    }

    @Test
    fun unitDeduplicationCasesMatchSharedCanon() {
        val cases = canon.contractValue("unitDeduplication").contractValue("cases").jsonArray
        for (item in cases) {
            val obj = item.jsonObject
            val context = obj.contractValue("context").jsonPrimitive.content
            val code = obj.contractValue("code").jsonPrimitive.content
            val includes = obj.contractValue("includesUnit").jsonPrimitive.boolean
            assertEquals(
                "$context / $code",
                includes,
                CurrencyFormatting.contextIncludesUnit(context, code),
            )
        }
    }
}
