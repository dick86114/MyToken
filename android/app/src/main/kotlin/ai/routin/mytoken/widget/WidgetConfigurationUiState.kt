package ai.routin.mytoken.widget

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageSnapshot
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
    val preview: WidgetPresentation?,
    val themeMode: WidgetThemeMode,
    val autoRefreshInterval: WidgetAutoRefreshInterval,
    val sizePreference: WidgetSizePreference,
    val previewSize: WidgetSizeKind,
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
    snapshots: Map<UUID, UsageSnapshot?>,
    size: WidgetSizeKind = WidgetSizeKind.Standard,
): WidgetConfigurationUiState {
    val enabledCredentials = credentials.filter(Credential::isEnabled)
    val previewSize = WidgetSizeResolver.resolve(config.sizePreference, size)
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
    val preview = when (config.kind) {
        WidgetKind.Credential -> config.credentialId
            ?.let { id -> credentials.firstOrNull { it.id == id } }
            ?.let { credential ->
                WidgetPresentationBuilder.makeCredentialPresentation(
                    credential = credential,
                    snapshot = snapshots[credential.id],
                    size = previewSize,
                )
            }
        WidgetKind.Overview -> WidgetPresentationBuilder.makeOverviewPresentation(
            entries = overviewCredentials.map { it to snapshots[it.id] },
            size = previewSize,
        )
    }
    return WidgetConfigurationUiState(
        selectedCredentialId = config.credentialId,
        selectedOverviewSource = config.overviewSource,
        selectableCredentials = selectableCredentials,
        credentialGroups = groupCredentialsByProvider(selectableCredentials),
        overviewCredentials = overviewCredentials,
        preview = preview,
        themeMode = config.themeMode,
        autoRefreshInterval = config.autoRefreshInterval,
        sizePreference = config.sizePreference,
        previewSize = previewSize,
    )
}
