package ai.routin.mytoken.widget

import ai.routin.mytoken.domain.model.Credential
import ai.routin.mytoken.domain.model.ProviderId
import ai.routin.mytoken.domain.usage.CredentialUsageState
import ai.routin.mytoken.domain.usage.RefreshStatus
import ai.routin.mytoken.core.ui.MyTokenThemeFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetSnapshotWriterTest {

    private val now = WidgetTestFixtures.NOW

    @Test
    fun `ready live state marks success and fresh data`() {
        val credential = WidgetTestFixtures.credential(ProviderId.Glm)
        val state = CredentialUsageState(
            status = RefreshStatus.Ready,
            snapshot = WidgetTestFixtures.snapshot(credential, listOf(WidgetTestFixtures.progress("five-hour", "5 小时用量", 22))),
            isStale = false,
        )

        val built = WidgetSnapshotWriter.buildSnapshot(
            existing = WidgetSnapshot.EMPTY,
            credentials = listOf(credential),
            states = mapOf(credential.id to state),
            cachedSnapshots = emptyMap(),
            themeFamily = MyTokenThemeFamily.AMBER,
            nowMs = now,
        ).credentials.single()

        assertEquals(WidgetAttemptResult.Success, built.lastAttemptResult)
        assertEquals(false, built.isStale)
        assertTrue(built.hasData)
        assertEquals(listOf(22), built.metrics.map { it.percent })
    }

    @Test
    fun `cold process cached snapshot is stale`() {
        val credential = WidgetTestFixtures.credential(ProviderId.Glm)
        val built = WidgetSnapshotWriter.buildSnapshot(
            existing = WidgetSnapshot.EMPTY,
            credentials = listOf(credential),
            states = emptyMap(),
            cachedSnapshots = mapOf(
                credential.id to WidgetTestFixtures.snapshot(
                    credential,
                    listOf(WidgetTestFixtures.progress("five-hour", "5 小时用量", 20)),
                ),
            ),
            themeFamily = MyTokenThemeFamily.AMBER,
            nowMs = now,
        ).credentials.single()

        assertEquals(true, built.isStale)
        assertTrue(built.hasData)
    }

    @Test
    fun `failed network state keeps previous snapshot and records failure result`() {
        val credential = WidgetTestFixtures.credential(ProviderId.Glm)
        val previous = WidgetTestFixtures.windowsCredential()
        val state = CredentialUsageState(
            status = RefreshStatus.Failed,
            snapshot = WidgetTestFixtures.snapshot(credential, listOf(WidgetTestFixtures.progress("five-hour", "5 小时用量", 22))),
            isStale = true,
            error = ai.routin.mytoken.domain.model.AppError.Network("timeout"),
        )

        val built = WidgetSnapshotWriter.buildSnapshot(
            existing = WidgetTestFixtures.snapshot(listOf(previous)),
            credentials = listOf(credential),
            states = mapOf(credential.id to state),
            cachedSnapshots = emptyMap(),
            themeFamily = MyTokenThemeFamily.AMBER,
            nowMs = now,
        ).credentials.single()

        assertEquals(WidgetAttemptResult.Network, built.lastAttemptResult)
        assertTrue(built.hasData)
        assertEquals(listOf(22), built.metrics.map { it.percent })
    }

    @Test
    fun `auth failure maps to auth attempt result`() {
        val credential = WidgetTestFixtures.credential(ProviderId.Glm)
        val state = CredentialUsageState(
            status = RefreshStatus.Failed,
            snapshot = null,
            isStale = false,
            error = ai.routin.mytoken.domain.model.AppError.Authentication("unauthorized"),
        )
        val built = WidgetSnapshotWriter.buildSnapshot(
            existing = WidgetSnapshot.EMPTY,
            credentials = listOf(credential),
            states = mapOf(credential.id to state),
            cachedSnapshots = emptyMap(),
            themeFamily = MyTokenThemeFamily.AMBER,
            nowMs = now,
        ).credentials.single()

        assertEquals(WidgetAttemptResult.Auth, built.lastAttemptResult)
    }

    @Test
    fun `theme family name and existing refresh flag are preserved`() {
        val credential = WidgetTestFixtures.credential(ProviderId.Glm)
        val existing = WidgetTestFixtures.snapshot(emptyList()).copy(
            themeFamily = "IRIS",
            refreshStartedAtEpochMs = now - 1000,
        )
        val built = WidgetSnapshotWriter.buildSnapshot(
            existing = existing,
            credentials = listOf(credential),
            states = emptyMap(),
            cachedSnapshots = emptyMap(),
            themeFamily = MyTokenThemeFamily.IRIS,
            nowMs = now,
        )
        assertEquals("IRIS", built.themeFamily)
        assertEquals(now - 1000, built.refreshStartedAtEpochMs)
    }

    @Test
    fun `deleted credential disappears and disabled state preserved`() {
        val first = WidgetTestFixtures.credential(ProviderId.Glm, "A")
        val second = WidgetTestFixtures.credential(ProviderId.Volcengine, "B").copy(isEnabled = false)
        val existing = WidgetTestFixtures.snapshot(listOf(WidgetTestFixtures.windowsCredential()))
        val built = WidgetSnapshotWriter.buildSnapshot(
            existing = existing,
            credentials = listOf(first, second),
            states = emptyMap(),
            cachedSnapshots = emptyMap(),
            themeFamily = MyTokenThemeFamily.AMBER,
            nowMs = now,
        )
        assertEquals(listOf(first.id.toString(), second.id.toString()), built.credentials.map { it.id })
        assertEquals(false, built.credentials[1].isEnabled)
    }
}
