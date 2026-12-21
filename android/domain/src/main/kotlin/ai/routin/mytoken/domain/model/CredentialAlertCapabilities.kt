package ai.routin.mytoken.domain.model

/**
 * Which alert settings the credential editor exposes for a provider/usage kind.
 * Shared by the editor and the credential detail screen so the two visibility
 * rules cannot drift apart.
 */
object CredentialAlertCapabilities {

    /** Per-credential percent thresholds only apply to credentials with percent metrics. */
    fun supportsPercentAlertThreshold(providerId: ProviderId, usageKind: String?): Boolean =
        when (providerId) {
            ProviderId.DeepSeek,
            ProviderId.Grsai -> false
            ProviderId.Xiaomi -> usageKind?.trim()?.lowercase() == "plan"
            ProviderId.StepFun -> usageKind?.trim()?.lowercase() == "plan"
            ProviderId.MiniMax -> usageKind?.trim()?.lowercase() != "api"
            else -> true
        }

    /** Absolute low-balance warnings are only meaningful for balance-bearing accounts. */
    fun supportsBalanceWarningThreshold(providerId: ProviderId, usageKind: String?): Boolean =
        when (providerId) {
            ProviderId.DeepSeek,
            ProviderId.NewAPI,
            ProviderId.OpenDesign,
            ProviderId.Grsai,
            -> true
            ProviderId.Xiaomi -> usageKind?.trim()?.lowercase() == "api"
            ProviderId.StepFun -> usageKind?.trim()?.lowercase() != "plan"
            ProviderId.MiniMax -> usageKind?.trim()?.lowercase() == "api"
            else -> false
        }
}
