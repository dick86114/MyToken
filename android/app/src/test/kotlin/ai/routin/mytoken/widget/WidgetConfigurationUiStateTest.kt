package ai.routin.mytoken.widget

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.CredentialKind
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.model.UsageMetric
import ai.routin.mytoken.domain.model.UsageMetricHealthState
import ai.routin.mytoken.domain.model.UsageMetricPresentation
import ai.routin.mytoken.domain.model.UsageMetricSemantic
import ai.routin.mytoken.domain.model.UsageMetricUnit
import ai.routin.mytoken.domain.model.UsageSnapshot
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetConfigurationUiStateTest {

    @Test
    fun `overview configuration defaults to all enabled and signal tiles`() {
        val enabled = credential("11111111-1111-4111-8111-111111111111", sortOrder = 1)
        val disabled = credential("22222222-2222-4222-8222-222222222222", enabled = false)

        val state = resolveConfigurationUiState(
            config = WidgetConfig(kind = WidgetKind.Overview),
            credentials = listOf(disabled, enabled),
            snapshots = emptyMap(),
        )

        assertEquals(WidgetOverviewSource.AllEnabled, state.selectedOverviewSource)
        assertEquals(listOf(enabled.id), state.overviewCredentials.map { it.id })
        assertEquals(WidgetDisplayStyle.SignalTiles, state.preview?.style)
    }

    @Test
    fun `manual selection preserves order and caps at eight`() {
        val credentials = (0 until 10).map { index ->
            credential("000000%02d-1111-4111-8111-111111111111".format(index), sortOrder = index)
        }
        val selected = listOf(9, 1, 7, 0, 3, 2, 6, 4, 5, 8).map { credentials[it].id }

        val state = resolveConfigurationUiState(
            config = WidgetConfig(
                kind = WidgetKind.Overview,
                overviewSource = WidgetOverviewSource.Manual,
                overviewCredentialIds = selected,
            ),
            credentials = credentials,
            snapshots = emptyMap(),
        )

        assertEquals(selected.take(8), state.overviewCredentials.map { it.id })
    }

    @Test
    fun `configuration state exposes theme auto refresh and provider groups`() {
        val routinA = credential("11111111-1111-4111-8111-111111111111", providerId = ProviderId.Routin, sortOrder = 1)
        val deepseek = credential("22222222-2222-4222-8222-222222222222", providerId = ProviderId.DeepSeek, sortOrder = 0)
        val routinB = credential("33333333-3333-4333-8333-333333333333", providerId = ProviderId.Routin, sortOrder = 2)
        val disabled = credential("44444444-4444-4444-8444-444444444444", providerId = ProviderId.DeepSeek, sortOrder = 3, enabled = false)

        val defaults = resolveConfigurationUiState(
            config = WidgetConfig(kind = WidgetKind.Credential, credentialId = routinA.id),
            credentials = listOf(routinB, disabled, routinA, deepseek),
            snapshots = emptyMap(),
        )

        assertEquals(WidgetThemeMode.FollowApp, defaults.themeMode)
        assertEquals(WidgetAutoRefreshInterval.Min30, defaults.autoRefreshInterval)
        assertEquals(WidgetSizePreference.Auto, defaults.sizePreference)
        assertEquals(WidgetSizeKind.Standard, defaults.previewSize)
        assertEquals(listOf("DeepSeek", "Routin"), defaults.credentialGroups.map { it.providerName })
        assertEquals(listOf(deepseek.id), defaults.credentialGroups[0].credentials.map { it.id })
        assertEquals(listOf(routinA.id, routinB.id), defaults.credentialGroups[1].credentials.map { it.id })
        assertEquals(listOf(deepseek.id, routinA.id, routinB.id), defaults.selectableCredentials.map { it.id })

        val configured = resolveConfigurationUiState(
            config = WidgetConfig(
                kind = WidgetKind.Overview,
                themeMode = WidgetThemeMode.Dark,
                autoRefreshInterval = WidgetAutoRefreshInterval.Min15,
            ),
            credentials = listOf(routinA),
            snapshots = emptyMap(),
        )
        assertEquals(WidgetThemeMode.Dark, configured.themeMode)
        assertEquals(WidgetAutoRefreshInterval.Min15, configured.autoRefreshInterval)
    }

    @Test
    fun `credential configuration preview always uses focus rings`() {
        val credential = credential("44444444-4444-4444-8444-444444444444")
        val state = resolveConfigurationUiState(
            config = WidgetConfig(
                kind = WidgetKind.Credential,
                credentialId = credential.id,
                style = WidgetDisplayStyle.ScanBand,
                primaryMetricId = "five-hour",
            ),
            credentials = listOf(credential),
            snapshots = mapOf(credential.id to snapshot(credential.id, UsageMetricHealthState.Normal, 61)),
        )

        // 旧配置里保存的风格与主指标都不再生效。
        assertEquals(WidgetDisplayStyle.FocusRing, state.preview?.style)
        assertEquals(listOf("five-hour"), state.preview?.credential?.orderedMetrics?.map { it.id })
    }

    @Test
    fun `auto size preference previews at the desktop size`() {
        val credential = credential("11111111-1111-4111-8111-111111111111")
        val state = resolveConfigurationUiState(
            config = WidgetConfig(
                kind = WidgetKind.Credential,
                credentialId = credential.id,
                sizePreference = WidgetSizePreference.Auto,
            ),
            credentials = listOf(credential),
            snapshots = mapOf(
                credential.id to snapshot(credential.id, UsageMetricHealthState.Normal, 61),
            ),
            size = WidgetSizeKind.Wide,
        )

        assertEquals(WidgetSizePreference.Auto, state.sizePreference)
        assertEquals(WidgetSizeKind.Wide, state.previewSize)
        assertEquals(WidgetSizeKind.Wide, state.preview?.size)
    }

    @Test
    fun `stored size preference is clamped by actual desktop size for preview`() {
        val credential = credential("11111111-1111-4111-8111-111111111111")
        for (preference in listOf(
            WidgetSizePreference.Compact,
            WidgetSizePreference.Wide,
            WidgetSizePreference.Standard,
            WidgetSizePreference.Expanded,
        )) {
            val compactDesktop = resolveConfigurationUiState(
                config = WidgetConfig(
                    kind = WidgetKind.Credential,
                    credentialId = credential.id,
                    sizePreference = preference,
                ),
                credentials = listOf(credential),
                snapshots = mapOf(
                    credential.id to snapshot(credential.id, UsageMetricHealthState.Normal, 61),
                ),
                size = WidgetSizeKind.Compact,
            )
            // 保存的偏好不变，但实际桌面只有 Compact 时预览必须降级，避免内容被裁剪。
            assertEquals(preference, compactDesktop.sizePreference)
            assertEquals(WidgetSizeKind.Compact, compactDesktop.previewSize)
            assertEquals(WidgetSizeKind.Compact, compactDesktop.preview?.size)

            val wideDesktop = resolveConfigurationUiState(
                config = WidgetConfig(
                    kind = WidgetKind.Credential,
                    credentialId = credential.id,
                    sizePreference = preference,
                ),
                credentials = listOf(credential),
                snapshots = mapOf(
                    credential.id to snapshot(credential.id, UsageMetricHealthState.Normal, 61),
                ),
                size = WidgetSizeKind.Wide,
            )
            val expectedWide = if (preference == WidgetSizePreference.Compact) {
                WidgetSizeKind.Compact
            } else {
                WidgetSizeKind.Wide
            }
            assertEquals(expectedWide, wideDesktop.previewSize)
            assertEquals(expectedWide, wideDesktop.preview?.size)
        }
    }

    @Test
    fun `overview preview follows explicit size preference when desktop is large enough`() {
        val first = credential("11111111-1111-4111-8111-111111111111")
        val second = credential("22222222-2222-4222-8222-222222222222")
        val expandedDesktop = resolveConfigurationUiState(
            config = WidgetConfig(
                kind = WidgetKind.Overview,
                sizePreference = WidgetSizePreference.Expanded,
            ),
            credentials = listOf(first, second),
            snapshots = emptyMap(),
            size = WidgetSizeKind.Expanded,
        )
        assertEquals(WidgetSizePreference.Expanded, expandedDesktop.sizePreference)
        assertEquals(WidgetSizeKind.Expanded, expandedDesktop.previewSize)
        assertEquals(WidgetSizeKind.Expanded, expandedDesktop.preview?.size)

        val compactDesktop = resolveConfigurationUiState(
            config = WidgetConfig(
                kind = WidgetKind.Overview,
                sizePreference = WidgetSizePreference.Expanded,
            ),
            credentials = listOf(first, second),
            snapshots = emptyMap(),
            size = WidgetSizeKind.Compact,
        )
        assertEquals(WidgetSizePreference.Expanded, compactDesktop.sizePreference)
        assertEquals(WidgetSizeKind.Compact, compactDesktop.previewSize)
        assertEquals(WidgetSizeKind.Compact, compactDesktop.preview?.size)
    }

    @Test
    fun `overview renderer receives risk sorted presentations`() {
        val unavailable = credential("11111111-1111-4111-8111-111111111111")
        val critical = credential("22222222-2222-4222-8222-222222222222")
        val normal = credential("33333333-3333-4333-8333-333333333333")

        val state = resolveConfigurationUiState(
            config = WidgetConfig(kind = WidgetKind.Overview),
            credentials = listOf(normal, critical, unavailable),
            snapshots = mapOf(
                unavailable.id to snapshot(unavailable.id, UsageMetricHealthState.Unavailable, 10),
                critical.id to snapshot(critical.id, UsageMetricHealthState.Critical, 96),
                normal.id to snapshot(normal.id, UsageMetricHealthState.Normal, 25),
            ),
            size = WidgetSizeKind.Expanded,
        )

        assertEquals(
            listOf(unavailable.id, critical.id, normal.id),
            state.preview?.credentials?.map { it.id },
        )
    }

    private fun credential(
        rawId: String,
        enabled: Boolean = true,
        sortOrder: Int = 0,
        providerId: ProviderId = ProviderId.Routin,
    ) = Credential(
        id = UUID.fromString(rawId),
        providerId = providerId,
        credentialKind = CredentialKind.BearerApiKey,
        name = "凭证 $sortOrder",
        isEnabled = enabled,
        sortOrder = sortOrder,
    )

    private fun snapshot(
        id: UUID,
        health: UsageMetricHealthState,
        percent: Int,
    ) = UsageSnapshot(
        credentialId = id,
        fetchedAt = Instant.parse("2026-01-01T00:00:00Z"),
        metrics = listOf(
            UsageMetric(
                id = "five-hour",
                label = "五小时",
                used = percent.toBigDecimal(),
                limit = 100.toBigDecimal(),
                remaining = (100 - percent).toBigDecimal(),
                unit = UsageMetricUnit.Token,
                presentation = UsageMetricPresentation.Progress,
                semantic = UsageMetricSemantic.UsedQuota,
                healthState = health,
            ),
        ),
    )
}
