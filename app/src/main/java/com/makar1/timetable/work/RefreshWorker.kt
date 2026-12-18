package com.makar1.timetable.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class RefreshWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result =
        when (BackgroundSyncCoordinator.from(applicationContext).runBackgroundRefresh()) {
            is BackgroundRefreshOutcome.Success -> Result.success()
            is BackgroundRefreshOutcome.Failed ->
                if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
}
