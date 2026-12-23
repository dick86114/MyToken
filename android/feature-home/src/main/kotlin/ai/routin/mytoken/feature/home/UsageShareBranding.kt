package ai.routin.mytoken.feature.home

import ai.routin.mytoken.domain.model.CredentialMetadataConstraints
import ai.routin.mytoken.domain.model.ProviderId

internal data class ProviderShareBranding(
    val logoRes: Int,
    val websiteUrl: String,
    val websiteDisplay: String,
) {
    companion object {
        fun make(
            providerId: ProviderId,
            websiteUrl: String?,
        ): ProviderShareBranding? {
            val value = websiteUrl?.trim().orEmpty()
            if (value.isEmpty()) return null
            // 超长地址不适合二维码容量：回退到 MyToken 默认站点，避免分享图生成失败。
            if (!CredentialMetadataConstraints.isWebsiteURLWithinLimits(value)) return null

            return ProviderShareBranding(
                logoRes = ProviderCatalog.logoRes(providerId),
                websiteUrl = value,
                websiteDisplay = value.removeSuffix("/"),
            )
        }
    }
}
