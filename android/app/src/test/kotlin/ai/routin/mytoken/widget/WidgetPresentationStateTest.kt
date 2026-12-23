package ai.routin.mytoken.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetPresentationStateTest {

    @Test
    fun `widget states map to distinct copy and visual severity`() {
        val statuses = listOf(
            WidgetPresentationStatus.Ready,
            WidgetPresentationStatus.Loading,
            WidgetPresentationStatus.Stale,
            WidgetPresentationStatus.RefreshFailed,
            WidgetPresentationStatus.AuthenticationFailed,
            WidgetPresentationStatus.Disabled,
            WidgetPresentationStatus.MissingCredential,
            WidgetPresentationStatus.NoMetrics,
            WidgetPresentationStatus.FixedMetricUnavailable,
        )
        val copies = statuses.map(WidgetPresentationStateResolver::copy)

        assertEquals(statuses.size, copies.toSet().size)
        assertEquals("需要重新登录/更换凭证", WidgetPresentationStateResolver.copy(WidgetPresentationStatus.AuthenticationFailed))
        assertEquals("凭证不存在，请重新配置", WidgetPresentationStateResolver.copy(WidgetPresentationStatus.MissingCredential))
        assertEquals("该套餐暂无可用指标", WidgetPresentationStateResolver.copy(WidgetPresentationStatus.NoMetrics))
    }

    @Test
    fun `resolver prioritizes disabled auth failure and loading`() {
        assertEquals(
            WidgetPresentationStatus.Disabled,
            WidgetPresentationStateResolver.resolve(
                isEnabled = false,
                hasSnapshot = true,
                isStale = false,
                isRefreshing = false,
                failure = null,
                metricCount = 1,
                fixedMetricUnavailable = false,
            ),
        )
        assertEquals(
            WidgetPresentationStatus.AuthenticationFailed,
            WidgetPresentationStateResolver.resolve(
                isEnabled = true,
                hasSnapshot = true,
                isStale = false,
                isRefreshing = false,
                failure = WidgetFailureKind.Authentication,
                metricCount = 1,
                fixedMetricUnavailable = false,
            ),
        )
        assertEquals(
            WidgetPresentationStatus.Loading,
            WidgetPresentationStateResolver.resolve(
                isEnabled = true,
                hasSnapshot = false,
                isStale = false,
                isRefreshing = true,
                failure = null,
                metricCount = 0,
                fixedMetricUnavailable = false,
            ),
        )
    }

    @Test
    fun `stale data uses timestamp badge instead of high usage color`() {
        assertFalse(WidgetPresentationStateResolver.usesHighUsageColor(WidgetPresentationStatus.Stale))
    }

    @Test
    fun `footnote combines concise status with updated at clock`() {
        assertEquals(
            "更新于 08:05",
            WidgetPresentationStateResolver.footnote(
                WidgetPresentationStatus.Ready,
                "更新于 08:05",
            ),
        )
        assertEquals(
            "数据已更新",
            WidgetPresentationStateResolver.footnote(WidgetPresentationStatus.Ready, null),
        )
        assertEquals(
            "更新失败 · 更新于 08:05",
            WidgetPresentationStateResolver.footnote(
                WidgetPresentationStatus.RefreshFailed,
                "更新于 08:05",
            ),
        )
        assertEquals(
            "需重新登录 · 更新于 08:05",
            WidgetPresentationStateResolver.footnote(
                WidgetPresentationStatus.AuthenticationFailed,
                "更新于 08:05",
            ),
        )
    }

    @Test
    fun `error statuses are flagged for critical footnote color`() {
        assertFalse(WidgetPresentationStateResolver.isErrorStatus(WidgetPresentationStatus.Ready))
        assertFalse(WidgetPresentationStateResolver.isErrorStatus(WidgetPresentationStatus.Loading))
        assertFalse(WidgetPresentationStateResolver.isErrorStatus(WidgetPresentationStatus.Stale))
        assertTrue(WidgetPresentationStateResolver.isErrorStatus(WidgetPresentationStatus.RefreshFailed))
        assertTrue(WidgetPresentationStateResolver.isErrorStatus(WidgetPresentationStatus.AuthenticationFailed))
        assertTrue(WidgetPresentationStateResolver.isErrorStatus(WidgetPresentationStatus.MissingCredential))
    }

    @Test
    fun `cold widget with empty state marks cached snapshot stale and normalizes thresholds`() {
        val credentialId = java.util.UUID.fromString("12345678-0000-0000-0000-000000000000")
        val cached = ai.routin.mytoken.domain.model.UsageSnapshot(
            credentialId = credentialId,
            fetchedAt = java.time.Instant.parse("2026-09-07T12:00:00Z"),
            metrics = listOf(
                ai.routin.mytoken.domain.model.UsageMetric(
                    id = "fiveHour",
                    label = "5 小时",
                    used = java.math.BigDecimal("10"),
                    limit = java.math.BigDecimal("100"),
                    remaining = java.math.BigDecimal("90"),
                    unit = ai.routin.mytoken.domain.model.UsageMetricUnit.Request,
                    presentation = ai.routin.mytoken.domain.model.UsageMetricPresentation.Progress,
                    semantic = ai.routin.mytoken.domain.model.UsageMetricSemantic.UsedQuota,
                    healthState = ai.routin.mytoken.domain.model.UsageMetricHealthState.Critical,
                ),
            ),
        )
        var normalizeCalls = 0

        val cold = resolveWidgetUsageSnapshot(
            usageState = null,
            cachedSnapshot = cached,
            normalize = { snapshot ->
                normalizeCalls++
                ai.routin.mytoken.domain.usage.UsageHealthNormalizer.normalize(
                    snapshot,
                    ai.routin.mytoken.domain.model.UsageHealthThresholdConfig.DEFAULT,
                )
            },
        )

        assertEquals(1, normalizeCalls)
        assertTrue(cold.usedCacheFallback)
        assertTrue("缓存兜底必须视为 stale", cold.isStale)
        assertEquals(
            ai.routin.mytoken.domain.model.UsageMetricHealthState.Normal,
            cold.snapshot!!.metrics.single().healthState,
        )
        assertEquals(
            WidgetPresentationStatus.Stale,
            WidgetPresentationStateResolver.resolve(
                isEnabled = true,
                hasSnapshot = cold.snapshot != null,
                isStale = cold.isStale,
                isRefreshing = false,
                failure = null,
                metricCount = cold.snapshot!!.metrics.size,
                fixedMetricUnavailable = false,
            ),
        )
    }

    @Test
    fun `live widget state keeps its snapshot stale flag and does not normalize cache`() {
        val credentialId = java.util.UUID.fromString("12345678-0000-0000-0000-000000000000")
        val liveSnapshot = ai.routin.mytoken.domain.model.UsageSnapshot(
            credentialId = credentialId,
            fetchedAt = java.time.Instant.parse("2026-09-07T12:00:00Z"),
            metrics = emptyList(),
        )
        val live = resolveWidgetUsageSnapshot(
            usageState = ai.routin.mytoken.domain.usage.CredentialUsageState(
                status = ai.routin.mytoken.domain.usage.RefreshStatus.Ready,
                snapshot = liveSnapshot,
                isStale = false,
            ),
            cachedSnapshot = liveSnapshot,
            normalize = { error("live snapshot must not normalize cache") },
        )

        assertTrue(live.snapshot === liveSnapshot)
        assertFalse(live.isStale)
        assertFalse(live.usedCacheFallback)

        val missing = resolveWidgetUsageSnapshot(
            usageState = null,
            cachedSnapshot = null,
            normalize = { error("no cache to normalize") },
        )
        assertEquals(null, missing.snapshot)
        assertFalse(missing.isStale)
    }
}
