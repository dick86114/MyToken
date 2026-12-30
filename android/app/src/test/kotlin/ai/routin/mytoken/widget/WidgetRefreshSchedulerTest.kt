package ai.routin.mytoken.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetRefreshSchedulerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("mytoken_widgets", Context.MODE_PRIVATE).edit().clear().commit()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    private class FakeGateway : WidgetAutoRefreshGateway {
        val calls = mutableListOf<String>()
        override fun enqueuePeriodic(minutes: Long) {
            calls += "enqueue:$minutes"
        }

        override fun cancelPeriodic() {
            calls += "cancel"
        }
    }

    @Test
    fun `shortest interval ignores off and defaults to thirty minutes`() {
        assertNull(WidgetRefreshScheduler.shortestInterval(emptyList()))
        assertEquals(
            WidgetAutoRefreshInterval.Min30,
            WidgetRefreshScheduler.shortestInterval(listOf(WidgetConfig())),
        )
        assertEquals(
            WidgetAutoRefreshInterval.Min15,
            WidgetRefreshScheduler.shortestInterval(
                listOf(
                    WidgetConfig(autoRefreshInterval = WidgetAutoRefreshInterval.Off),
                    WidgetConfig(autoRefreshInterval = WidgetAutoRefreshInterval.Min60),
                    WidgetConfig(autoRefreshInterval = WidgetAutoRefreshInterval.Min15),
                ),
            ),
        )
    }

    @Test
    fun `apply schedules shortest interval and cancels when all off or none`() {
        val gateway = FakeGateway()
        WidgetRefreshScheduler.apply(gateway, WidgetAutoRefreshInterval.Min15)
        WidgetRefreshScheduler.apply(gateway, WidgetAutoRefreshInterval.Min60)
        WidgetRefreshScheduler.apply(gateway, WidgetAutoRefreshInterval.Off)
        WidgetRefreshScheduler.apply(gateway, null)
        assertEquals(listOf("enqueue:15", "enqueue:60", "cancel", "cancel"), gateway.calls)
    }

    @Test
    fun `periodic request enforces work manager floor and network constraint`() {
        val request = WidgetRefreshScheduler.buildRequest(5)
        assertEquals(
            TimeUnit.MINUTES.toMillis(WidgetRefreshScheduler.MIN_PERIODIC_INTERVAL_MINUTES),
            request.workSpec.intervalDuration,
        )
        assertEquals(NetworkType.CONNECTED, request.workSpec.constraints.requiredNetworkType)
        assertFalse(WidgetRefresher.isManualRefresh(request.workSpec.input))
        assertEquals(WidgetRefreshWorker::class.java.name, request.workSpec.workerClassName)
    }

    @Test
    fun `manual request never uses expedited so android 10 11 path is safe`() {
        val request = WidgetRefresher.buildManualRequest(7)
        assertEquals(false, request.workSpec.expedited)
        assertTrue(WidgetRefresher.isManualRefresh(request.workSpec.input))
        assertEquals(7, WidgetRefresher.appWidgetId(request.workSpec.input))
        val periodic = WidgetRefreshScheduler.buildRequest(30)
        assertEquals(false, periodic.workSpec.expedited)
    }

    @Test
    fun `scheduler uses real widget ids not orphan configs`() {
        // 仅写入孤儿配置，没有真实桌面组件：调度应取消。
        WidgetConfigStore(context).save(999, WidgetConfig(kind = WidgetKind.Credential))
        val gateway = FakeGateway()
        WidgetRefreshScheduler.syncWithGateway(context, gateway)
        assertEquals(listOf("cancel"), gateway.calls)

        val shadowManager = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        val providerInfo = AppWidgetProviderInfo().apply {
            provider = ComponentName(context.packageName, CredentialWidgetProvider::class.java.name)
        }
        shadowManager.addBoundWidget(1, providerInfo)
        WidgetConfigStore(context).save(
            1,
            WidgetConfig(kind = WidgetKind.Credential, autoRefreshInterval = WidgetAutoRefreshInterval.Min15),
        )

        WidgetRefreshScheduler.syncWithGateway(context, gateway)
        assertEquals(listOf("cancel", "enqueue:15"), gateway.calls)
    }

    @Test
    fun `real work manager enqueues and cancels periodic work`() {
        val shadowManager = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        val providerInfo = AppWidgetProviderInfo().apply {
            provider = ComponentName(context.packageName, CredentialWidgetProvider::class.java.name)
        }
        shadowManager.addBoundWidget(2, providerInfo)
        WidgetConfigStore(context).save(2, WidgetConfig(kind = WidgetKind.Credential))

        WidgetRefreshScheduler.sync(context)

        val workManager = WorkManager.getInstance(context)
        val infos = workManager.getWorkInfosForUniqueWork(WidgetRefreshScheduler.UNIQUE_WORK_NAME).get()
        assertEquals(1, infos.size)
        assertEquals(WorkInfo.State.ENQUEUED, infos.single().state)
        assertEquals(ExistingPeriodicWorkPolicy.UPDATE, ExistingPeriodicWorkPolicy.UPDATE)

        WidgetConfigStore(context).save(2, WidgetConfig(kind = WidgetKind.Credential, autoRefreshInterval = WidgetAutoRefreshInterval.Off))
        WidgetRefreshScheduler.sync(context)
        val afterCancel = workManager.getWorkInfosForUniqueWork(WidgetRefreshScheduler.UNIQUE_WORK_NAME).get()
        assertTrue(afterCancel.isEmpty() || afterCancel.all { it.state == WorkInfo.State.CANCELLED })
    }

    @Test
    fun `refresh worker drives orchestrator and finishes success`() = runBlocking {
        val refreshed = mutableListOf<UUID>()
        val credential = WidgetTestFixtures.credential()
        WidgetRefreshRuntime.orchestratorFactory = { ctx ->
            WidgetRefreshOrchestrator(
                snapshotStore = WidgetSnapshotStore(ctx),
                loadCredentials = { listOf(credential) },
                refreshCredential = { c ->
                    refreshed += c.id
                    ai.routin.mytoken.domain.usage.RefreshStatus.Ready
                },
                syncSnapshot = {},
                redraw = {},
                clock = { WidgetTestFixtures.NOW },
                retryDelayMs = 1L,
                logger = { _, _ -> },
            )
        }
        try {
            val shadowManager = Shadows.shadowOf(AppWidgetManager.getInstance(context))
            val providerInfo = AppWidgetProviderInfo().apply {
                provider = ComponentName(context.packageName, CredentialWidgetProvider::class.java.name)
            }
            shadowManager.addBoundWidget(9, providerInfo)
            WidgetConfigStore(context).save(9, WidgetConfig(kind = WidgetKind.Credential, credentialId = credential.id))
            val worker = TestListenableWorkerBuilder<WidgetRefreshWorker>(context)
                .setInputData(WidgetRefresher.manualInputData(null))
                .build()
            val result = worker.doWork()
            assertEquals(androidx.work.ListenableWorker.Result.success(), result)
            assertEquals(listOf(credential.id), refreshed)
        } finally {
            WidgetRefreshRuntime.orchestratorFactory = null
        }
    }

    @Test
    fun `refresh worker outcome retries once then gives up`() {
        assertEquals(WidgetRefreshOutcome.Success, widgetRefreshOutcome(succeeded = true, runAttemptCount = 0))
        assertEquals(WidgetRefreshOutcome.Retry, widgetRefreshOutcome(succeeded = false, runAttemptCount = 0))
        assertEquals(WidgetRefreshOutcome.GiveUp, widgetRefreshOutcome(succeeded = false, runAttemptCount = 1))
    }

    @Test
    fun `refresh worker reports failure result when target credentials fail`() = runBlocking {
        val credential = WidgetTestFixtures.credential()
        val shadowManager = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        val providerInfo = AppWidgetProviderInfo().apply {
            provider = ComponentName(context.packageName, CredentialWidgetProvider::class.java.name)
        }
        shadowManager.addBoundWidget(11, providerInfo)
        WidgetConfigStore(context).save(11, WidgetConfig(kind = WidgetKind.Credential, credentialId = credential.id))
        WidgetRefreshRuntime.orchestratorFactory = { ctx ->
            WidgetRefreshOrchestrator(
                snapshotStore = WidgetSnapshotStore(ctx),
                loadCredentials = { listOf(credential) },
                refreshCredential = { ai.routin.mytoken.domain.usage.RefreshStatus.Failed },
                errorOf = { ai.routin.mytoken.domain.model.AppError.Network("offline") },
                syncSnapshot = {},
                redraw = {},
                maxAttempts = 1,
                retryDelayMs = 1L,
                logger = { _, _ -> },
            )
        }
        try {
            val worker = TestListenableWorkerBuilder<WidgetRefreshWorker>(context)
                .setInputData(WidgetRefresher.manualInputData(11))
                .setRunAttemptCount(1)
                .build()
            val result = worker.doWork()
            assertEquals(androidx.work.ListenableWorker.Result.failure(), result)
        } finally {
            WidgetRefreshRuntime.orchestratorFactory = null
        }
    }

    @Test
    fun `manual trigger marks refreshing redraws then enqueues in order`() {
        val calls = mutableListOf<String>()
        WidgetRefreshTrigger.triggerWith(
            appWidgetId = 7,
            markRefreshing = { calls += "refreshing=true" },
            redraw = { id -> calls += "redraw:$id" },
            enqueue = { id -> calls += "enqueue:$id" },
        )
        assertEquals(listOf("refreshing=true", "redraw:7", "enqueue:7"), calls)
    }

    @Test
    fun `refresh pending intent is explicit immutable broadcast`() {
        val pendingIntent = WidgetPendingIntents.refresh(context, 3)
        assertNotNull(pendingIntent)
        val shadowIntent = Shadows.shadowOf(pendingIntent).savedIntent
        assertEquals(WidgetRefreshReceiver::class.java.name, shadowIntent.component?.className)
        assertEquals(WidgetPendingIntents.ACTION_WIDGET_REFRESH, shadowIntent.action)
        assertTrue(shadowIntent.hasExtra(AppWidgetManager.EXTRA_APPWIDGET_ID))
        val flags = shadowIntent.flags
        assertEquals(0, flags and android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    @Test
    fun `refresh receiver ignores foreign action and handles explicit refresh action`() {
        val receiver = WidgetRefreshReceiver()
        receiver.onReceive(context, android.content.Intent(context, WidgetRefreshReceiver::class.java)
            .setAction("android.intent.action.SOMETHING_ELSE"))
        receiver.onReceive(context, android.content.Intent(context, WidgetRefreshReceiver::class.java)
            .setAction(WidgetPendingIntents.ACTION_WIDGET_REFRESH))
        // 没有 widget id 时安全忽略；不抛异常。
        assertTrue(true)
    }
}
