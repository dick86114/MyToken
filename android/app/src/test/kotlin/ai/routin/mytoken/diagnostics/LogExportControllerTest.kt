package ai.routin.mytoken.diagnostics

import ai.routin.mytoken.core.diagnostics.AppLog
import ai.routin.mytoken.core.diagnostics.AppLogStore
import ai.routin.mytoken.feature.settings.LogExportUiState
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LogExportControllerTest {

    private fun exporter(
        context: Context,
        ioDispatcher: CoroutineDispatcher,
        downloadsPublisher: (String, ByteArray) -> String? = { _, _ -> null },
    ) = LogExporter(
        context = context,
        logcatReader = { "" },
        downloadsPublisher = downloadsPublisher,
        ioDispatcher = ioDispatcher,
    )

    private fun installTempLog(context: Context): AppLogStore =
        AppLogStore(File(context.cacheDir, "log-test-${System.nanoTime()}")).also { AppLog.install(it) }

    @Test
    fun `导出成功后状态带上文件名位置与大小`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = LogExportController(
            context = context,
            scope = this,
            exporter = exporter(context, UnconfinedTestDispatcher(testScheduler)) { name, _ ->
                "下载/MyToken/$name"
            },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        controller.export()
        assertEquals(LogExportUiState.Working, controller.state.value)
        advanceUntilIdle()

        val state = controller.state.value
        assertTrue("导出应完成，实际为 $state", state is LogExportUiState.Done)
        state as LogExportUiState.Done
        assertTrue(state.fileName.startsWith("MyToken-logs-"))
        assertEquals("下载/MyToken/${state.fileName}", state.savedLocation)
        assertTrue(state.sizeBytes > 0)
    }

    @Test
    fun `导出失败时给出失败状态`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = LogExportController(
            context = context,
            scope = this,
            exporter = LogExporter(
                context = context,
                clock = { error("时钟不可用") },
                logcatReader = { "" },
                downloadsPublisher = { _, _ -> null },
                ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            ),
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        controller.export()
        advanceUntilIdle()

        assertTrue(controller.state.value is LogExportUiState.Failed)
    }

    @Test
    fun `导出完成后可以分享并回到空闲`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shared = mutableListOf<String>()
        val controller = LogExportController(
            context = context,
            scope = this,
            exporter = exporter(context, UnconfinedTestDispatcher(testScheduler)),
            shareLauncher = { intent -> shared += intent.type.orEmpty() },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        controller.export()
        advanceUntilIdle()
        controller.share()
        assertEquals(listOf("application/zip"), shared)

        controller.dismiss()
        assertEquals(LogExportUiState.Idle, controller.state.value)
    }

    @Test
    fun `导出中遇到取消异常时恢复原状态且不记录失败日志`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = installTempLog(context)
        val controller = LogExportController(
            context = context,
            scope = this,
            exporter = LogExporter(
                context = context,
                clock = { throw CancellationException("cancelled") },
                logcatReader = { "" },
                downloadsPublisher = { _, _ -> null },
                ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            ),
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        controller.export()
        advanceUntilIdle()

        assertEquals(LogExportUiState.Idle, controller.state.value)
        val logText = store.recentText()
        assertTrue("应记录开始日志", logText.contains("log_export_started"))
        assertFalse("取消不应记为失败日志", logText.contains("log_export_failed"))
    }

    @Test
    fun `作用域取消时进行中的导出状态恢复`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = installTempLog(context)
        val job = SupervisorJob()
        val controllerScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + job)
        val controller = LogExportController(
            context = context,
            scope = controllerScope,
            exporter = exporter(context, StandardTestDispatcher(testScheduler)),
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        controller.export()
        assertEquals(LogExportUiState.Working, controller.state.value)
        job.cancel()
        advanceUntilIdle()

        assertEquals(LogExportUiState.Idle, controller.state.value)
        assertFalse(store.recentText().contains("log_export_failed"))
    }

    @Test
    fun `没有导出结果时分享不触发`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var shareInvoked = false
        val controller = LogExportController(
            context = context,
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
            exporter = exporter(
                context,
                ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            ),
            shareLauncher = { shareInvoked = true },
        )

        controller.share()

        assertFalse(shareInvoked)
        assertEquals(LogExportUiState.Idle, controller.state.value)
    }
}
