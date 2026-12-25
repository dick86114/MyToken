package ai.routin.mytoken.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals

class ProviderDisplayNamesTest {
    @Test
    fun `display names cover every provider id`() {
        val expected = mapOf(
            ProviderId.Routin to "Routin",
            ProviderId.DeepSeek to "DeepSeek",
            ProviderId.Glm to "智谱 GLM",
            ProviderId.Volcengine to "火山方舟",
            ProviderId.NewAPI to "New API",
            ProviderId.CommandCode to "Command Code",
            ProviderId.Xiaomi to "小米 MiMo",
            ProviderId.OpenCode to "OpenCode",
            ProviderId.StepFun to "阶跃星辰",
            ProviderId.MiniMax to "MiniMax",
            ProviderId.OpenDesign to "OpenDesign",
            ProviderId.Grsai to "Grsai",
        )

        assertEquals(
            expected,
            ProviderId.entries.associateWith(ProviderDisplayNames::displayName),
        )
    }
}
