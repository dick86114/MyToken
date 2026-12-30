package ai.routin.mytoken.widget

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetRefreshOrchestratorTest {

    private fun credential(
        provider: ai.routin.mytoken.domain.model.ProviderId = ai.routin.mytoken.domain.model.ProviderId.Glm,
        name: String = "GLM Coding Max",
    ) = WidgetTestFixtures.credential(provider, name)

    private fun buildOrchestrator(
        store: WidgetSnapshotStore,
        credentials: List<ai.routin.mytoken.domain.model.Credential>,
        refresh: suspend (ai.routin.mytoken.domain.model.Credential) -> ai.routin.mytoken.domain.usage.RefreshStatus,
        errorOf: (UUID) -> Throwable? = { null },
        syncSnapshot: suspend () -> Unit = {},
        redraw: suspend () -> Unit = {},
        maxAttempts: Int = 2,
        timeoutMs: Long = 5_000L,
        retryDelayMs: Long = 1L,
        logs: MutableList<String> = mutableListOf(),
    ) = WidgetRefreshOrchestrator(
        snapshotStore = store,
        loadCredentials = { credentials },
        refreshCredential = refresh,
        errorOf = errorOf,
        syncSnapshot = syncSnapshot,
        redraw = redraw,
        clock = { WidgetTestFixtures.NOW },
        timeoutMs = timeoutMs,
        maxAttempts = maxAttempts,
        retryDelayMs = retryDelayMs,
        logger = { event, details -> logs += "$event:$details" },
    )

    private fun tempStore(): WidgetSnapshotStore {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dir = File(context.cacheDir, "orchestrator-${System.nanoTime()}")
        dir.mkdirs()
        return WidgetSnapshotStore(context, directory = dir, clock = { WidgetTestFixtures.NOW })
    }

    @Test
    fun `successful refresh marks refreshing during run clears it and redraws`() = runTest {
        val store = tempStore()
        val first = credential()
        val calls = mutableListOf<String>()
        val orchestrator = buildOrchestrator(
            store = store,
            credentials = listOf(first),
            refresh = {
                calls += "refresh:${it.name}"
                assertTrue(store.isRefreshing(WidgetTestFixtures.NOW))
                ai.routin.mytoken.domain.usage.RefreshStatus.Ready
            },
            syncSnapshot = { calls += "sync" },
            redraw = { calls += "redraw" },
        )

        val result = orchestrator.refresh(
            trigger = WidgetRefreshSource.Manual,
            target = WidgetRefreshTarget(credentialIds = setOf(first.id)),
        )

        assertEquals(WidgetRefreshResult(1, 0, 0), result)
        assertFalse(store.isRefreshing(WidgetTestFixtures.NOW))
        assertEquals(listOf("refresh:GLM Coding Max", "sync", "redraw"), calls)
    }

    @Test
    fun `failure writes failure result in finally and keeps previous data`() = runTest {
        val store = tempStore()
        val first = credential()
        store.update { WidgetTestFixtures.snapshot(listOf(WidgetTestFixtures.windowsCredential())) }
        val orchestrator = buildOrchestrator(
            store = store,
            credentials = listOf(first),
            refresh = { ai.routin.mytoken.domain.usage.RefreshStatus.Failed },
            errorOf = { ai.routin.mytoken.domain.model.AppError.Network("timeout") },
        )

        val result = orchestrator.refresh(
            trigger = WidgetRefreshSource.Manual,
            target = WidgetRefreshTarget(credentialIds = setOf(first.id)),
        )

        assertEquals(0, result.refreshedCount)
        assertEquals(1, result.failedCount)
        val saved = store.read().credentials.single { it.id == first.id.toString() }
        assertEquals(WidgetAttemptResult.Network, saved.lastAttemptResult)
        assertTrue(saved.hasData)
    }

    @Test
    fun `auth failure is not retried and recorded`() = runTest {
        val store = tempStore()
        val first = credential()
        var attempts = 0
        val orchestrator = buildOrchestrator(
            store = store,
            credentials = listOf(first),
            refresh = {
                attempts++
                ai.routin.mytoken.domain.usage.RefreshStatus.Failed
            },
            errorOf = { ai.routin.mytoken.domain.model.AppError.Authentication("expired") },
            maxAttempts = 3,
        )

        val result = orchestrator.refresh(
            trigger = WidgetRefreshSource.Manual,
            target = WidgetRefreshTarget(credentialIds = setOf(first.id)),
        )

        assertEquals(1, attempts)
        assertEquals(1, result.authFailedCount)
    }

    @Test
    fun `transient failure retries up to max attempts then succeeds`() = runTest {
        val store = tempStore()
        val first = credential()
        var attempts = 0
        val orchestrator = buildOrchestrator(
            store = store,
            credentials = listOf(first),
            refresh = {
                attempts++
                if (attempts < 2) {
                    ai.routin.mytoken.domain.usage.RefreshStatus.Failed
                } else {
                    ai.routin.mytoken.domain.usage.RefreshStatus.Ready
                }
            },
            maxAttempts = 2,
        )

        val result = orchestrator.refresh(
            trigger = WidgetRefreshSource.Manual,
            target = WidgetRefreshTarget(credentialIds = setOf(first.id)),
        )

        assertEquals(2, attempts)
        assertEquals(1, result.refreshedCount)
    }

    @Test
    fun `timeout is treated as failure and finally still clears refreshing`() = runTest {
        val store = tempStore()
        val first = credential()
        val orchestrator = buildOrchestrator(
            store = store,
            credentials = listOf(first),
            refresh = {
                kotlinx.coroutines.delay(1_000L)
                ai.routin.mytoken.domain.usage.RefreshStatus.Ready
            },
            timeoutMs = 50L,
            maxAttempts = 1,
        )

        val result = orchestrator.refresh(
            trigger = WidgetRefreshSource.Manual,
            target = WidgetRefreshTarget(credentialIds = setOf(first.id)),
        )

        assertEquals(0, result.refreshedCount)
        assertEquals(1, result.failedCount)
        assertFalse(store.isRefreshing(WidgetTestFixtures.NOW))
    }

    @Test
    fun `all enabled overview target refreshes every enabled credential once`() = runTest {
        val store = tempStore()
        val first = credential(name = "A")
        val second = credential(name = "B")
        val disabled = credential(name = "C").copy(isEnabled = false)
        val seen = mutableListOf<UUID>()
        val orchestrator = buildOrchestrator(
            store = store,
            credentials = listOf(first, second, disabled),
            refresh = { c ->
                seen += c.id
                ai.routin.mytoken.domain.usage.RefreshStatus.Ready
            },
        )

        val result = orchestrator.refresh(
            trigger = WidgetRefreshSource.Periodic,
            target = WidgetRefreshTarget(includeAllEnabled = true),
        )

        assertEquals(setOf(first.id, second.id), seen.toSet())
        assertEquals(2, result.refreshedCount)
    }

    @Test
    fun `concurrent same credential is deduplicated`() = runTest {
        val store = tempStore()
        val first = credential()
        var calls = 0
        val orchestrator = buildOrchestrator(
            store = store,
            credentials = listOf(first),
            refresh = {
                calls++
                kotlinx.coroutines.delay(20L)
                ai.routin.mytoken.domain.usage.RefreshStatus.Ready
            },
        )
        val target = WidgetRefreshTarget(credentialIds = setOf(first.id))
        val one = backgroundScope.async { orchestrator.refresh(WidgetRefreshSource.Manual, target) }
        val two = backgroundScope.async { orchestrator.refresh(WidgetRefreshSource.Manual, target) }
        one.await()
        two.await()

        assertEquals(1, calls)
    }

    @Test
    fun `target resolver unions credential and overview selections`() {
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        val configs = listOf(
            WidgetConfig(kind = WidgetKind.Credential, credentialId = first),
            WidgetConfig(
                kind = WidgetKind.Overview,
                overviewSource = WidgetOverviewSource.Manual,
                overviewCredentialIds = listOf(first, second),
            ),
        )
        val target = WidgetRefreshTargetResolver.fromConfigs(configs)

        assertEquals(setOf(first, second), target.credentialIds)
        assertFalse(target.includeAllEnabled)
        val all = WidgetRefreshTargetResolver.fromConfigs(
            listOf(WidgetConfig(kind = WidgetKind.Overview, overviewSource = WidgetOverviewSource.AllEnabled)),
        )
        assertTrue(all.includeAllEnabled)
    }
}
