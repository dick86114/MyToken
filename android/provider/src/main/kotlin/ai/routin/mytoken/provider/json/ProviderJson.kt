package ai.routin.mytoken.provider.json

import java.math.BigDecimal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** Shared JSON parsing helpers for provider adapters (responses may mix numbers and strings). */
object ProviderJson {
    val default: Json = Json { ignoreUnknownKeys = true }

    fun parse(text: String): JsonElement = default.parseToJsonElement(text)
}

fun JsonElement.asObjectOrNull(): JsonObject? = this as? JsonObject

fun JsonElement.asArrayOrNull(): JsonArray? = this as? JsonArray

fun JsonObject.objOrNull(key: String): JsonObject? {
    val value = this[key] ?: return null
    return value as? JsonObject
}

fun JsonObject.arrayOrNull(key: String): JsonArray? {
    val value = this[key] ?: return null
    return value as? JsonArray
}

fun JsonObject.stringOrNull(key: String): String? {
    val value = this[key] as? JsonPrimitive ?: return null
    return if (value.isString) value.contentOrNull else value.contentOrNull
}

fun JsonObject.intOrNull(key: String): Int? {
    val value = this[key] as? JsonPrimitive ?: return null
    return value.contentOrNull?.trim()?.toIntOrNull()
}

fun JsonObject.longOrNull(key: String): Long? {
    val value = this[key] as? JsonPrimitive ?: return null
    return value.contentOrNull?.trim()?.toLongOrNull()
}

fun JsonObject.boolOrNull(key: String): Boolean? {
    val value = this[key] as? JsonPrimitive ?: return null
    return value.booleanOrNull
}

/** Accepts JSON numbers and numeric strings, mirroring the macOS Decimal decoding behavior. */
fun JsonObject.decimalOrNull(key: String): BigDecimal? {
    val value = this[key] as? JsonPrimitive ?: return null
    return value.contentOrNull?.trim()?.let(::parseFlexibleDecimal)
}

/** 仅在符合千分位分组格式时移除逗号（对齐 macOS GrsaiFlexibleDecimal），避免宽松解析非数字文本。 */
internal fun parseFlexibleDecimal(raw: String): BigDecimal? {
    val cleaned = if (COMMA_GROUPED_NUMBER.matches(raw)) raw.replace(",", "") else raw
    return runCatching { BigDecimal(cleaned) }.getOrNull()
}

private val COMMA_GROUPED_NUMBER = Regex(
    """^[+-]?\d{1,3}(?:,\d{3})+(?:\.\d+)?(?:[eE][+-]?\d+)?$"""
)
