package com.makar1.timetable.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.makar1.timetable.data.GradesRepository
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.widget.WidgetUpdater
import kotlinx.coroutines.CancellationException

class RefreshWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            ScheduleRepository(applicationContext).refresh()
            WidgetUpdater.publish(applicationContext)
            GradesRepository(applicationContext).syncSilently()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Still refresh the widget so it can render the cached/study-only state.
            runCatching { WidgetUpdater.publish(applicationContext) }
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
