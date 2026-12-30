package ai.routin.mytoken.widget

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.feature.home.ProviderCatalog
import java.util.UUID

data class ProviderCredentialGroup(
    val providerId: ProviderId,
    val providerName: String,
    val credentials: List<Credential>,
)

data class WidgetConfigurationUiState(
    val selectedCredentialId: UUID?,
    val selectedOverviewSource: WidgetOverviewSource,
    val selectableCredentials: List<Credential>,
    val credentialGroups: List<ProviderCredentialGroup>,
    val overviewCredentials: List<Credential>,
    val themeMode: WidgetThemeMode,
    val autoRefreshInterval: WidgetAutoRefreshInterval,
    val previewTier: WidgetTier,
)

fun groupCredentialsByProvider(credentials: List<Credential>): List<ProviderCredentialGroup> =
    credentials
        .sortedBy(Credential::sortOrder)
        .groupBy { it.providerId }
        .map { (providerId, list) ->
            ProviderCredentialGroup(
                providerId = providerId,
                providerName = ProviderCatalog.displayName(providerId),
                credentials = list,
            )
        }

fun resolveConfigurationUiState(
    config: WidgetConfig,
    credentials: List<Credential>,
    previewTier: WidgetTier = WidgetSizePolicy.defaultTier(config.kind),
): WidgetConfigurationUiState {
    val enabledCredentials = credentials.filter(Credential::isEnabled)
    val selectableCredentials = enabledCredentials.sortedBy(Credential::sortOrder)
    val overviewCredentials = when (config.overviewSource) {
        WidgetOverviewSource.AllEnabled -> selectableCredentials
        WidgetOverviewSource.Manual -> {
            val byId = credentials.associateBy(Credential::id)
            config.limitedOverviewCredentialIds
                .mapNotNull(byId::get)
                .filter(Credential::isEnabled)
        }
    }
    return WidgetConfigurationUiState(
        selectedCredentialId = config.credentialId,
        selectedOverviewSource = config.overviewSource,
        selectableCredentials = selectableCredentials,
        credentialGroups = groupCredentialsByProvider(selectableCredentials),
        overviewCredentials = overviewCredentials,
        themeMode = config.themeMode,
        autoRefreshInterval = config.autoRefreshInterval,
        previewTier = previewTier,
    )
}
