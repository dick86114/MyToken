package ai.routin.mytoken.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetStateResolverTest {

    private val now = WidgetTestFixtures.NOW

    private fun snapshotWith(
        credential: WidgetSnapshotCredential,
        refreshing: Boolean = false,
    ) = WidgetTestFixtures.snapshot(
        credentials = listOf(credential),
        refreshStartedAt = if (refreshing) now - 1000L else null,
    )

    @Test
    fun `normal state has no foot text and idle refresh`() {
        val credential = WidgetTestFixtures.windowsCredential()
        val visual = WidgetStateResolver.credentialState(snapshotWith(credential), credential, now)

        assertEquals(WidgetDisplayState.Normal, visual.display)
        assertEquals(WidgetRefreshKind.Idle, visual.refreshKind)
        assertEquals(null, visual.footText)
        assertEquals(false, visual.dimValues)
    }

    @Test
    fun `refreshing keeps data and shows progress ring`() {
        val credential = WidgetTestFixtures.windowsCredential()
        val visual = WidgetStateResolver.credentialState(snapshotWith(credential, refreshing = true), credential, now)

        assertEquals(WidgetDisplayState.Refreshing, visual.display)
        assertEquals(WidgetRefreshKind.Progress, visual.refreshKind)
        assertEquals("正在刷新", visual.footText)
        assertEquals(false, visual.dimValues)
    }

    @Test
    fun `failed keeps data and shows badge dot without dimming`() {
        val credential = WidgetTestFixtures.windowsCredential().copy(
            lastAttemptResult = WidgetAttemptResult.Network,
        )
        val visual = WidgetStateResolver.credentialState(snapshotWith(credential), credential, now)

        assertEquals(WidgetDisplayState.Failed, visual.display)
        assertEquals(WidgetRefreshKind.Badge, visual.refreshKind)
        assertEquals("更新失败", visual.footText)
        assertEquals(false, visual.dimValues)
    }

    @Test
    fun `auth failure hides values and shows key`() {
        val credential = WidgetTestFixtures.windowsCredential().copy(
            lastAttemptResult = WidgetAttemptResult.Auth,
        )
        val visual = WidgetStateResolver.credentialState(snapshotWith(credential), credential, now)

        assertEquals(WidgetDisplayState.AuthFailed, visual.display)
        assertEquals(WidgetRefreshKind.Key, visual.refreshKind)
        assertEquals("需重新登录", visual.footText)
    }

    @Test
    fun `disabled dims values without warning color and shows off glyph`() {
        val credential = WidgetTestFixtures.windowsCredential().copy(isEnabled = false)
        val visual = WidgetStateResolver.credentialState(snapshotWith(credential), credential, now)

        assertEquals(WidgetDisplayState.Disabled, visual.display)
        assertEquals(WidgetRefreshKind.Off, visual.refreshKind)
        assertEquals(true, visual.dimValues)
        assertEquals("已停用", visual.footText)
    }

    @Test
    fun `stale dims values and shows cached clock foot`() {
        val credential = WidgetTestFixtures.windowsCredential().copy(isStale = true)
        val visual = WidgetStateResolver.credentialState(snapshotWith(credential), credential, now)

        assertEquals(WidgetDisplayState.Stale, visual.display)
        assertEquals(true, visual.dimValues)
        assertEquals(
            WidgetTimeFormatter.cachedClock(credential.fetchedAtEpochMs, java.time.ZoneId.systemDefault()),
            visual.footText,
        )
    }

    @Test
    fun `no data without snapshot and no metrics with snapshot`() {
        val noData = WidgetPresentationBuilder.buildCredential(
            WidgetTestFixtures.credential(),
            snapshot = null,
        )
        val visualNoData = WidgetStateResolver.credentialState(snapshotWith(noData), noData, now)
        assertEquals(WidgetDisplayState.NoData, visualNoData.display)
        assertEquals(WidgetRefreshKind.Idle, visualNoData.refreshKind)

        val noMetrics = WidgetPresentationBuilder.buildCredential(
            WidgetTestFixtures.credential(),
            snapshot = emptySnapshot(),
        )
        val visualNoMetrics = WidgetStateResolver.credentialState(snapshotWith(noMetrics), noMetrics, now)
        assertEquals(WidgetDisplayState.NoMetrics, visualNoMetrics.display)
    }

    @Test
    fun `failed without snapshot shows red dot but no data state`() {
        val credential = WidgetPresentationBuilder.buildCredential(
            WidgetTestFixtures.credential(),
            snapshot = null,
            lastAttemptResult = WidgetAttemptResult.Network,
        )
        val visual = WidgetStateResolver.credentialState(snapshotWith(credential), credential, now)
        assertEquals(WidgetDisplayState.NoData, visual.display)
        assertEquals(WidgetRefreshKind.Badge, visual.refreshKind)
    }

    @Test
    fun `unconfigured visual has no refresh`() {
        val visual = WidgetStateResolver.credentialState(snapshotWith(WidgetTestFixtures.windowsCredential()), null, now)
        assertEquals(WidgetDisplayState.Unconfigured, visual.display)
        assertEquals(WidgetRefreshKind.None, visual.refreshKind)
    }

    @Test
    fun `refreshing flag expires after stale window`() {
        val credential = WidgetTestFixtures.windowsCredential()
        val old = WidgetTestFixtures.snapshot(
            credentials = listOf(credential),
            refreshStartedAt = now - WidgetSnapshot.REFRESHING_STALE_MS - 1,
        )
        val visual = WidgetStateResolver.credentialState(old, credential, now)
        assertEquals(WidgetDisplayState.Normal, visual.display)
    }

    @Test
    fun `overview item states cover auth failed and disabled`() {
        val auth = WidgetTestFixtures.windowsCredential().copy(lastAttemptResult = WidgetAttemptResult.Auth)
        val disabled = WidgetTestFixtures.windowsCredential(name = "备用").copy(isEnabled = false)
        val normal = WidgetTestFixtures.windowsCredential(name = "主力")
        val snapshot = WidgetTestFixtures.snapshot(listOf(auth, disabled, normal))

        assertEquals(WidgetDisplayState.AuthFailed, WidgetStateResolver.overviewItemState(snapshot, auth, now))
        assertEquals(WidgetDisplayState.Disabled, WidgetStateResolver.overviewItemState(snapshot, disabled, now))
        assertEquals(WidgetDisplayState.Normal, WidgetStateResolver.overviewItemState(snapshot, normal, now))
        assertEquals(true, WidgetStateResolver.overviewItemDimmed(WidgetDisplayState.Disabled))
        assertEquals(false, WidgetStateResolver.overviewItemDimmed(WidgetDisplayState.Normal))
    }

    @Test
    fun `overview refresh kind priority is progress then key then badge then off`() {
        val normal = WidgetTestFixtures.windowsCredential(name = "A")
        val failed = WidgetTestFixtures.windowsCredential(name = "B").copy(lastAttemptResult = WidgetAttemptResult.Auth)
        val states = mapOf(normal.id to WidgetDisplayState.Normal, failed.id to WidgetDisplayState.AuthFailed)

        assertEquals(
            WidgetRefreshKind.Progress,
            WidgetStateResolver.overviewRefreshKind(listOf(normal, failed), states, refreshing = true, unconfigured = false),
        )
        assertEquals(
            WidgetRefreshKind.Key,
            WidgetStateResolver.overviewRefreshKind(listOf(normal, failed), states, refreshing = false, unconfigured = false),
        )
        assertEquals(
            WidgetRefreshKind.None,
            WidgetStateResolver.overviewRefreshKind(emptyList(), emptyMap(), refreshing = false, unconfigured = true),
        )
    }

    private fun emptySnapshot(): ai.routin.mytoken.domain.model.UsageSnapshot {
        val credential = WidgetTestFixtures.credential()
        return WidgetTestFixtures.snapshot(credential, emptyList())
    }
}
