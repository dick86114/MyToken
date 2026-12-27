package ai.routin.mytoken.feature.home

import ai.routin.mytoken.core.ui.ProviderLogos
import ai.routin.mytoken.domain.model.ProviderDisplayNames
import ai.routin.mytoken.domain.model.ProviderId
import androidx.annotation.DrawableRes

/**
 * Provider display names and logo resources. 颜色只来自 MyTokenColors token，
 * 不再提供供应商主题色。
 *
 * 显示名唯一真源在 domain 的 [ProviderDisplayNames]，logo 资源与映射归 core-ui 的
 * [ProviderLogos]；本对象保留为薄委托，兼容现有调用点。
 */
object ProviderCatalog {
    fun displayName(providerId: ProviderId): String =
        ProviderDisplayNames.displayName(providerId)

    @DrawableRes
    fun logoRes(providerId: ProviderId): Int = ProviderLogos.logoRes(providerId)
}
