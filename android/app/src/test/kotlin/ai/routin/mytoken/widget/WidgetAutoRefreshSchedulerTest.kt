package ai.routin.mytoken.widget

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.NetworkType
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetAutoRefreshSchedulerTest {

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
        assertNull(WidgetAutoRefreshScheduler.shortestInterval(emptyList()))
        assertNull(
            WidgetAutoRefreshScheduler.shortestInterval(
                listOf(
                    WidgetConfig(autoRefreshInterval = WidgetAutoRefreshInterval.Off),
                    WidgetConfig(autoRefreshInterval = WidgetAutoRefreshInterval.Off),
                )
            )
        )
        assertEquals(
            WidgetAutoRefreshInterval.Min30,
            WidgetAutoRefreshScheduler.shortestInterval(listOf(WidgetConfig())),
        )
        assertEquals(
            WidgetAutoRefreshInterval.Min15,
            WidgetAutoRefreshScheduler.shortestInterval(
                listOf(
                    WidgetConfig(autoRefreshInterval = WidgetAutoRefreshInterval.Off),
                    WidgetConfig(autoRefreshInterval = WidgetAutoRefreshInterval.Min60),
                    WidgetConfig(autoRefreshInterval = WidgetAutoRefreshInterval.Min15),
                    WidgetConfig(autoRefreshInterval = WidgetAutoRefreshInterval.Min30),
                )
            ),
        )
        assertEquals(
            WidgetAutoRefreshInterval.Min30,
            WidgetAutoRefreshScheduler.shortestInterval(
                listOf(
                    WidgetConfig(autoRefreshInterval = WidgetAutoRefreshInterval.Min60),
                    WidgetConfig(autoRefreshInterval = WidgetAutoRefreshInterval.Min30),
                )
            ),
        )
    }

    @Test
    fun `apply schedules shortest interval and cancels when all off or none`() {
        val gateway = FakeGateway()

        WidgetAutoRefreshScheduler.apply(gateway, WidgetAutoRefreshInterval.Min15)
        WidgetAutoRefreshScheduler.apply(gateway, WidgetAutoRefreshInterval.Min60)
        WidgetAutoRefreshScheduler.apply(gateway, WidgetAutoRefreshInterval.Off)
        WidgetAutoRefreshScheduler.apply(gateway, null)

        assertEquals(listOf("enqueue:15", "enqueue:60", "cancel", "cancel"), gateway.calls)
    }

    @Test
    fun `periodic request enforces work manager floor network constraint and automatic flag`() {
        val request = WidgetAutoRefreshScheduler.buildRequest(5)

        assertEquals(
            TimeUnit.MINUTES.toMillis(WidgetAutoRefreshScheduler.MIN_PERIODIC_INTERVAL_MINUTES),
            request.workSpec.intervalDuration,
        )
        assertEquals(NetworkType.CONNECTED, request.workSpec.constraints.requiredNetworkType)
        assertFalse(WidgetRefresher.isManualRefresh(request.workSpec.input))
        assertEquals(WidgetRefreshWorker::class.java.name, request.workSpec.workerClassName)

        val halfHour = WidgetAutoRefreshScheduler.buildRequest(30)
        assertEquals(TimeUnit.MINUTES.toMillis(30), halfHour.workSpec.intervalDuration)
    }

    @Test
    fun `sync reads every configured widget and cancels after removal`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = WidgetConfigStore(context)
        val gateway = FakeGateway()

        WidgetAutoRefreshScheduler.syncWithGateway(context, gateway)
        assertEquals(listOf("cancel"), gateway.calls)

        store.save(
            1,
            WidgetConfig(
                kind = WidgetKind.Credential,
                autoRefreshInterval = WidgetAutoRefreshInterval.Off,
            ),
        )
        store.save(
            2,
            WidgetConfig(
                kind = WidgetKind.Overview,
                autoRefreshInterval = WidgetAutoRefreshInterval.Min60,
            ),
        )
        WidgetAutoRefreshScheduler.syncWithGateway(context, gateway)
        assertEquals(listOf("cancel", "enqueue:60"), gateway.calls)

        store.save(
            2,
            WidgetConfig(
                kind = WidgetKind.Overview,
                autoRefreshInterval = WidgetAutoRefreshInterval.Min15,
            ),
        )
        WidgetAutoRefreshScheduler.syncWithGateway(context, gateway)
        assertEquals(listOf("cancel", "enqueue:60", "enqueue:15"), gateway.calls)

        store.remove(1)
        store.remove(2)
        WidgetAutoRefreshScheduler.syncWithGateway(context, gateway)
        assertEquals(listOf("cancel", "enqueue:60", "enqueue:15", "cancel"), gateway.calls)
    }
}
