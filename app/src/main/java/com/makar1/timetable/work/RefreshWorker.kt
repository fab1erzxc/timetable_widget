package com.makar1.timetable.work

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.widget.TimetableWidget

class RefreshWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            ScheduleRepository(applicationContext).refresh()
            TimetableWidget().updateAll(applicationContext)
            Result.success()
        } catch (e: Exception) {
            // Still refresh the widget so it can render the cached/study-only state.
            runCatching { TimetableWidget().updateAll(applicationContext) }
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
