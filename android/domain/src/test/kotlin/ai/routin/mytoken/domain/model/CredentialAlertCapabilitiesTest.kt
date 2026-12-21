package ai.routin.mytoken.domain.model

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CredentialAlertCapabilitiesTest {

    @Test
    fun `deepseek hides percent thresholds but exposes balance warning`() {
        assertFalse(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.DeepSeek, "api")
        )
        assertTrue(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.DeepSeek, "api")
        )
    }

    @Test
    fun `grsai hides percent thresholds but exposes balance warning`() {
        assertFalse(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.Grsai, "api")
        )
        assertFalse(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.Grsai, null)
        )
        assertTrue(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.Grsai, "api")
        )
        assertTrue(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.Grsai, null)
        )
    }

    @Test
    fun `xiaomi visibility follows the usage kind`() {
        assertFalse(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.Xiaomi, "api")
        )
        assertTrue(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.Xiaomi, "api")
        )
        assertTrue(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.Xiaomi, "plan")
        )
        assertFalse(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.Xiaomi, "plan")
        )
    }

    @Test
    fun `xiaomi without usage kind exposes neither setting`() {
        assertFalse(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.Xiaomi, null)
        )
        assertFalse(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.Xiaomi, null)
        )
    }

    @Test
    fun `glm exposes percent thresholds but hides balance warnings`() {
        assertTrue(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.Glm, "api")
        )
        assertFalse(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.Glm, "api")
        )
    }

    @Test
    fun `newapi exposes both settings`() {
        assertTrue(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.NewAPI, "api")
        )
        assertTrue(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.NewAPI, "api")
        )
    }

    @Test
    fun `quota only providers expose percent thresholds and hide balance warnings`() {
        listOf(
            ProviderId.Routin,
            ProviderId.CommandCode,
            ProviderId.OpenCode,
            ProviderId.Volcengine,
        ).forEach { providerId ->
            assertTrue(
                CredentialAlertCapabilities.supportsPercentAlertThreshold(providerId, "api"),
                "$providerId should support percent thresholds",
            )
            assertFalse(
                CredentialAlertCapabilities.supportsBalanceWarningThreshold(providerId, "api"),
                "$providerId should not support balance warnings",
            )
        }
    }

    @Test
    fun `minimax plan exposes percent thresholds and api exposes balance warnings`() {
        assertTrue(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.MiniMax, "plan")
        )
        assertFalse(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.MiniMax, "plan")
        )
        assertFalse(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.MiniMax, "api")
        )
        assertTrue(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.MiniMax, "api")
        )
        // 缺省按套餐处理，与 provider / editor 的默认 usageKind 一致。
        assertTrue(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.MiniMax, null)
        )
        assertFalse(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.MiniMax, null)
        )
    }

    @Test
    fun `opendesign exposes percent thresholds and balance warnings regardless of usage kind`() {
        assertTrue(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.OpenDesign, null)
        )
        assertTrue(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.OpenDesign, null)
        )
        // OpenDesign 单凭证无 usageKind；即便历史数据带上也不改变可见性。
        assertTrue(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.OpenDesign, "api")
        )
        assertTrue(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.OpenDesign, "api")
        )
    }

    @Test
    fun `usage kind matching is trimmed and case insensitive`() {
        assertTrue(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.Xiaomi, " PLAN ")
        )
        assertTrue(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.Xiaomi, " API ")
        )
        assertTrue(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.StepFun, " PLAN ")
        )
        assertTrue(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.StepFun, " API ")
        )
        assertFalse(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.StepFun, "api")
        )
        assertFalse(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.StepFun, "plan")
        )
        assertTrue(
            CredentialAlertCapabilities.supportsPercentAlertThreshold(ProviderId.MiniMax, " PLAN ")
        )
        assertTrue(
            CredentialAlertCapabilities.supportsBalanceWarningThreshold(ProviderId.MiniMax, " API ")
        )
    }
}
