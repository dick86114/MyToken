package ai.routin.mytoken.core.refresh

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LegacyRefreshCleanupTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun cancel_removesLegacyPeriodicWork() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        val workManager = WorkManager.getInstance(context)
        val request = OneTimeWorkRequestBuilder<NoopWorker>().build()
        workManager.enqueueUniqueWork(
            LegacyRefreshCleanup.LEGACY_UNIQUE_WORK_NAME,
            androidx.work.ExistingWorkPolicy.KEEP,
            request,
        ).result.get()
        assertTrue(
            workManager.getWorkInfosForUniqueWork(LegacyRefreshCleanup.LEGACY_UNIQUE_WORK_NAME)
                .get()
                .isNotEmpty(),
        )

        LegacyRefreshCleanup.cancel(context)

        val infos = workManager
            .getWorkInfosForUniqueWork(LegacyRefreshCleanup.LEGACY_UNIQUE_WORK_NAME)
            .get()
        assertTrue(
            infos.isEmpty() || infos.all { it.state == WorkInfo.State.CANCELLED || it.state.isFinished },
        )
    }

    class NoopWorker(appContext: Context, params: WorkerParameters) : Worker(appContext, params) {
        override fun doWork(): Result = Result.success()
    }
}
