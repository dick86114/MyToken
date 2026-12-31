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

/**
 * 总览排序配置页纯逻辑：
 * - 手动列表显示顺序 = overviewOrder 中已展示的 id（按序、去重）在前，未列出的已展示凭证按当前顺序追加在后；
 * - 保存时补齐 order：含全部已展示凭证、已删除/取消勾选的 id 剔除、新增凭证追加到末尾；
 * - 上移/下移：越界为 no-op（首项上移、末项下移不变）。
 */
object OverviewSortUi {
    fun displayedOrder(displayedIds: List<UUID>, order: List<UUID>): List<UUID> {
        if (order.isEmpty()) return displayedIds
        val displayed = displayedIds.toSet()
        val listed = order.filter { it in displayed }.distinct()
        val listedSet = listed.toSet()
        return listed + displayedIds.filter { it !in listedSet }
    }

    fun normalizeOrder(displayedIds: List<UUID>, order: List<UUID>): List<UUID> = displayedOrder(displayedIds, order)

    fun move(displayedIds: List<UUID>, order: List<UUID>, id: UUID, delta: Int): List<UUID> {
        val current = displayedOrder(displayedIds, order).toMutableList()
        val index = current.indexOf(id)
        if (index < 0) return current
        val target = index + delta
        if (target !in current.indices) return current
        val moved = current.removeAt(index)
        current.add(target, moved)
        return current
    }
}
