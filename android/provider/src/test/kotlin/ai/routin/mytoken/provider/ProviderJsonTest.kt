package ai.routin.mytoken.provider

import ai.routin.mytoken.provider.json.ProviderJson
import ai.routin.mytoken.provider.json.decimalOrNull
import ai.routin.mytoken.provider.json.asObjectOrNull
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ProviderJsonTest {

    private fun decimalOf(rawJson: String): BigDecimal? {
        val obj = ProviderJson.parse("""{"value":$rawJson}""").asObjectOrNull()!!
        return obj.decimalOrNull("value")
    }

    @Test
    fun `decimalOrNull keeps numbers numeric strings and rejects malformed commas`() {
        assertEquals(BigDecimal("1234.5"), decimalOf("\"1234.5\""))
        assertEquals(BigDecimal("1234.5"), decimalOf("\"1,234.5\""))
        assertEquals(BigDecimal("1234567"), decimalOf("\"1,234,567\""))
        assertEquals(BigDecimal("-1234.5"), decimalOf("\"-1,234.5\""))
        assertEquals(BigDecimal("1234.5"), decimalOf("1234.5"))
        assertNull(decimalOf("\"12,34\""))
        assertNull(decimalOf("\"1,23,456\""))
        assertNull(decimalOf("\"not-a-number\""))
        assertNull(decimalOf("true"))
    }
}
