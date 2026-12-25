package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.ProviderId
import org.junit.Assert.assertEquals
import org.junit.Test

class OpenCodeUsageLayoutTest {
    @Test
    fun displayNameUsesOpenCodeBrand() {
        assertEquals("OpenCode", ProviderCatalog.displayName(ProviderId.OpenCode))
    }
}
