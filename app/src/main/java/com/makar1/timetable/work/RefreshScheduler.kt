package com.makar1.timetable.work

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.StudyScheduleRepository
import com.makar1.timetable.util.TimeUtils
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

object RefreshScheduler {
    private const val PERIODIC_WORK = "timetable-refresh"
    private const val IMMEDIATE_WORK = "timetable-refresh-now"
    private const val MIDNIGHT_REQUEST_CODE = 1001
    internal const val ACTION_MIDNIGHT = "com.makar1.timetable.action.MIDNIGHT_REFRESH"

    fun schedule(context: Context, minutes: Long = AppPrefs(context).intervalMinutes) {
        val interval = minutes.coerceIn(15L, 360L)
        val request = PeriodicWorkRequestBuilder<RefreshWorker>(interval, TimeUnit.MINUTES)
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    fun refreshNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<RefreshWorker>()
            .setConstraints(networkConstraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            IMMEDIATE_WORK,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    /**
     * Schedules a permission-free inexact alarm that fires in Doze just after 00:00 in the
     * study schedule's time zone so the widget rolls over to the new day even offline.
     */
    fun scheduleMidnight(context: Context) {
        val app = context.applicationContext
        val zone = TimeUtils.zone(StudyScheduleRepository(app).load().timezone)
        val triggerAt = nextMidnightMillis(ZonedDateTime.now(zone))
        val alarmManager = app.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(app, TimeChangeReceiver::class.java).setAction(ACTION_MIDNIGHT)
        val pi = PendingIntent.getBroadcast(
            app,
            MIDNIGHT_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
    }

    internal fun nextMidnightMillis(now: ZonedDateTime): Long =
        now.toLocalDate()
            .plusDays(1)
            .atStartOfDay(now.zone)
            .plusSeconds(1)
            .toInstant()
            .toEpochMilli()

    private fun networkConstraints(): Constraints =
        Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
}
