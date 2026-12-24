package com.makar1.timetable.work

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.EveningSleepPreview
import com.makar1.timetable.data.ExamReminder
import com.makar1.timetable.data.ScheduleNotificationPlanner
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.data.SettingsPreferences
import com.makar1.timetable.data.StudyScheduleRepository
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.data.WorkDepartureReminder
import com.makar1.timetable.util.TimeUtils
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

object RefreshScheduler {
    private const val PERIODIC_WORK = "timetable-refresh"
    private const val IMMEDIATE_WORK = "timetable-refresh-now"
    private const val MIDNIGHT_REQUEST_CODE = 1001
    private const val WORK_DEPARTURE_REQUEST_CODE = 1002
    private const val EVENING_PREVIEW_REQUEST_CODE = 1003
    private const val EXAM_REMINDER_REQUEST_CODE = 1004
    internal const val ACTION_MIDNIGHT = "com.makar1.timetable.action.MIDNIGHT_REFRESH"
    internal const val ACTION_WORK_DEPARTURE = "com.makar1.timetable.action.WORK_DEPARTURE_REMINDER"
    internal const val ACTION_EVENING_PREVIEW = "com.makar1.timetable.action.EVENING_PREVIEW"
    internal const val ACTION_EXAM_REMINDER = "com.makar1.timetable.action.EXAM_REMINDER"
    internal const val EXTRA_EVENT_ID = "extra_event_id"
    internal const val EXTRA_TITLE = "extra_title"
    internal const val EXTRA_CLIENT = "extra_client"
    internal const val EXTRA_ROOM = "extra_room"
    internal const val EXTRA_START = "extra_start"
    internal const val EXTRA_LEAD_MINUTES = "extra_lead_minutes"
    internal const val EXTRA_TARGET_DATE = "extra_target_date"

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

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.applicationContext.getSystemService(AlarmManager::class.java)
            ?: return false
        return alarmManager.canScheduleExactAlarms()
    }

    fun rescheduleAllAlarms(context: Context, snapshot: WidgetSnapshot? = null) {
        val app = context.applicationContext
        val effectiveSnapshot = snapshot ?: runCatching { ScheduleRepository(app).snapshotForToday() }.getOrNull()
        scheduleMidnight(app, effectiveSnapshot?.timezone)
        scheduleWorkDeparture(app, effectiveSnapshot)
        scheduleEveningPreview(app, effectiveSnapshot)
        scheduleExamReminder(app, effectiveSnapshot)
    }

    /**
     * Schedules a permission-free inexact alarm that fires in Doze just after 00:00 in the
     * study schedule's time zone so the widget rolls over to the new day even offline.
     */
    fun scheduleMidnight(context: Context, timezoneId: String? = null) {
        val app = context.applicationContext
        val tzId = timezoneId?.takeIf { it.isNotBlank() } ?: StudyScheduleRepository(app).load().timezone
        val zone = TimeUtils.zone(tzId)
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

    internal data class AlarmSchedulePlan(
        val midnightTriggerAtMillis: Long,
        val workDeparture: WorkDepartureReminder?,
        val eveningPreview: EveningSleepPreview?,
        val examReminder: ExamReminder? = null
    )

    internal fun planAllAlarms(
        snapshot: WidgetSnapshot?,
        prefs: SettingsPreferences,
        now: ZonedDateTime,
        lastWorkDepartureNotifiedKey: String = "",
        lastEveningPreviewNotifiedDate: String = "",
        notifiedExamReminderKeys: Set<String> = emptySet()
    ): AlarmSchedulePlan = AlarmSchedulePlan(
        midnightTriggerAtMillis = nextMidnightMillis(now),
        workDeparture = planWorkDeparture(snapshot, prefs, now, lastWorkDepartureNotifiedKey),
        eveningPreview = planEveningPreview(snapshot, prefs, now, lastEveningPreviewNotifiedDate),
        examReminder = planExamReminder(snapshot, prefs, now, notifiedExamReminderKeys)
    )

    internal fun planExamReminder(
        snapshot: WidgetSnapshot?,
        prefs: SettingsPreferences,
        now: ZonedDateTime,
        notifiedKeys: Set<String>
    ): ExamReminder? {
        if (snapshot == null || !prefs.effectiveNotifyExamReminders) return null
        return ScheduleNotificationPlanner.nextExamReminder(
            snapshot = snapshot,
            settings = prefs.examReminderSettings(),
            now = now,
            notifiedKeys = notifiedKeys
        )
    }

    internal fun planWorkDeparture(
        snapshot: WidgetSnapshot?,
        prefs: SettingsPreferences,
        now: ZonedDateTime,
        lastNotifiedKey: String
    ): WorkDepartureReminder? {
        if (snapshot == null || !prefs.effectiveNotifyWorkDeparture) return null
        return ScheduleNotificationPlanner.nextWorkDeparture(
            snapshot = snapshot,
            settings = prefs.workDepartureSettings(),
            now = now,
            lastNotifiedKey = lastNotifiedKey
        )
    }

    internal fun planEveningPreview(
        snapshot: WidgetSnapshot?,
        prefs: SettingsPreferences,
        now: ZonedDateTime,
        lastNotifiedDate: String
    ): EveningSleepPreview? {
        if (snapshot == null || !prefs.effectiveNotifyEveningPreview) return null
        return ScheduleNotificationPlanner.planEveningSleepPreview(
            snapshot = snapshot,
            settings = prefs.eveningPreviewSettings(),
            now = now,
            lastNotifiedDate = lastNotifiedDate
        )
    }

    /**
     * Arms (or cancels) the next upcoming work departure reminder alarm using
     * [ScheduleNotificationPlanner]. Uses exact alarms when permitted on Android 12+,
     * falling back gracefully to [AlarmManager.setAndAllowWhileIdle].
     */
    fun scheduleWorkDeparture(context: Context, snapshot: WidgetSnapshot? = null) {
        val app = context.applicationContext
        val alarmManager = app.getSystemService(AlarmManager::class.java) ?: return
        val prefs = AppPrefs(app)
        val baseIntent = Intent(app, WorkDepartureReceiver::class.java).setAction(ACTION_WORK_DEPARTURE)
        if (!prefs.effectiveNotifyWorkDeparture) {
            cancelAlarm(alarmManager, app, WORK_DEPARTURE_REQUEST_CODE, baseIntent)
            return
        }

        val effectiveSnapshot = snapshot ?: runCatching { ScheduleRepository(app).snapshotForToday() }.getOrNull()
        val tzId = effectiveSnapshot?.timezone?.ifBlank { StudyScheduleRepository(app).load().timezone }
            ?: StudyScheduleRepository(app).load().timezone
        val next = planWorkDeparture(
            snapshot = effectiveSnapshot,
            prefs = prefs,
            now = ZonedDateTime.now(TimeUtils.zone(tzId)),
            lastNotifiedKey = prefs.lastWorkDepartureNotifiedKey
        )
        if (next == null) {
            cancelAlarm(alarmManager, app, WORK_DEPARTURE_REQUEST_CODE, baseIntent)
            return
        }

        val alarmIntent = Intent(app, WorkDepartureReceiver::class.java)
            .setAction(ACTION_WORK_DEPARTURE)
            .putExtra(EXTRA_EVENT_ID, next.eventId)
            .putExtra(EXTRA_TITLE, next.title)
            .putExtra(EXTRA_CLIENT, next.client)
            .putExtra(EXTRA_START, next.eventStart.toString())
            .putExtra(EXTRA_LEAD_MINUTES, next.leadMinutes)

        val pi = PendingIntent.getBroadcast(
            app,
            WORK_DEPARTURE_REQUEST_CODE,
            alarmIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        scheduleWakeAlarm(alarmManager, next.triggerAtMillis, pi)
    }

    /**
     * Arms (or cancels) today's floating evening preview / bedtime alarm using
     * [ScheduleNotificationPlanner]. Stays silent when disabled or tomorrow has no active events.
     */
    fun scheduleEveningPreview(context: Context, snapshot: WidgetSnapshot? = null) {
        val app = context.applicationContext
        val alarmManager = app.getSystemService(AlarmManager::class.java) ?: return
        val prefs = AppPrefs(app)
        val baseIntent = Intent(app, EveningPreviewReceiver::class.java).setAction(ACTION_EVENING_PREVIEW)
        if (!prefs.effectiveNotifyEveningPreview) {
            cancelAlarm(alarmManager, app, EVENING_PREVIEW_REQUEST_CODE, baseIntent)
            return
        }

        val effectiveSnapshot = snapshot ?: runCatching { ScheduleRepository(app).snapshotForToday() }.getOrNull()
        val tzId = effectiveSnapshot?.timezone?.ifBlank { StudyScheduleRepository(app).load().timezone }
            ?: StudyScheduleRepository(app).load().timezone
        val preview = planEveningPreview(
            snapshot = effectiveSnapshot,
            prefs = prefs,
            now = ZonedDateTime.now(TimeUtils.zone(tzId)),
            lastNotifiedDate = prefs.lastEveningPreviewNotifiedDate
        )
        if (preview == null) {
            cancelAlarm(alarmManager, app, EVENING_PREVIEW_REQUEST_CODE, baseIntent)
            return
        }

        val alarmIntent = Intent(app, EveningPreviewReceiver::class.java)
            .setAction(ACTION_EVENING_PREVIEW)
            .putExtra(EXTRA_TARGET_DATE, preview.targetDate.toString())

        val pi = PendingIntent.getBroadcast(
            app,
            EVENING_PREVIEW_REQUEST_CODE,
            alarmIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        scheduleWakeAlarm(alarmManager, preview.triggerAtMillis, pi)
    }

    /**
     * Arms (or cancels) the next upcoming exam reminder alarm using
     * [ScheduleNotificationPlanner]. Uses exact alarms when permitted on Android 12+,
     * falling back gracefully to [AlarmManager.setAndAllowWhileIdle].
     */
    fun scheduleExamReminder(context: Context, snapshot: WidgetSnapshot? = null) {
        val app = context.applicationContext
        val alarmManager = app.getSystemService(AlarmManager::class.java) ?: return
        val prefs = AppPrefs(app)
        val baseIntent = Intent(app, ExamReminderReceiver::class.java).setAction(ACTION_EXAM_REMINDER)
        if (!prefs.effectiveNotifyExamReminders) {
            cancelAlarm(alarmManager, app, EXAM_REMINDER_REQUEST_CODE, baseIntent)
            return
        }

        val effectiveSnapshot = snapshot ?: runCatching { ScheduleRepository(app).snapshotForToday() }.getOrNull()
        val tzId = effectiveSnapshot?.timezone?.ifBlank { StudyScheduleRepository(app).load().timezone }
            ?: StudyScheduleRepository(app).load().timezone
        val next = planExamReminder(
            snapshot = effectiveSnapshot,
            prefs = prefs,
            now = ZonedDateTime.now(TimeUtils.zone(tzId)),
            notifiedKeys = prefs.notifiedExamReminderKeys
        )
        if (next == null) {
            cancelAlarm(alarmManager, app, EXAM_REMINDER_REQUEST_CODE, baseIntent)
            return
        }

        val alarmIntent = Intent(app, ExamReminderReceiver::class.java)
            .setAction(ACTION_EXAM_REMINDER)
            .putExtra(EXTRA_EVENT_ID, next.eventId)
            .putExtra(EXTRA_TITLE, next.title)
            .putExtra(EXTRA_ROOM, next.room)
            .putExtra(EXTRA_START, next.eventStart.toString())
            .putExtra(EXTRA_LEAD_MINUTES, next.leadMinutes)

        val pi = PendingIntent.getBroadcast(
            app,
            EXAM_REMINDER_REQUEST_CODE,
            alarmIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        scheduleWakeAlarm(alarmManager, next.triggerAtMillis, pi)
    }

    private fun scheduleWakeAlarm(alarmManager: AlarmManager, triggerAtMillis: Long, pi: PendingIntent) {
        val useExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        if (useExact) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
                return
            } catch (_: SecurityException) {
                // Permission revoked concurrently; fall back to inexact Doze-safe alarm.
            }
        }
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
    }

    private fun cancelAlarm(
        alarmManager: AlarmManager,
        context: Context,
        requestCode: Int,
        intent: Intent
    ) {
        val existing = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) ?: return
        alarmManager.cancel(existing)
        existing.cancel()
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
