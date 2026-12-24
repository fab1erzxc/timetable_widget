package com.makar1.timetable.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.ExamReminderSettings
import com.makar1.timetable.data.ScheduleNotificationPlanner
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.data.StudyScheduleRepository
import com.makar1.timetable.notifications.AndroidExamReminderNotifier
import com.makar1.timetable.util.TimeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.ZonedDateTime

/**
 * Fires when the scheduled exam reminder alarm triggers: posts a high-priority notification
 * (if still enabled and the exam is still active and unrescheduled in the latest snapshot)
 * and immediately arms the next upcoming exam reminder alarm.
 */
class ExamReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != RefreshScheduler.ACTION_EXAM_REMINDER) return
        val app = context.applicationContext
        val eventId = intent.getStringExtra(RefreshScheduler.EXTRA_EVENT_ID).orEmpty()
        val title = intent.getStringExtra(RefreshScheduler.EXTRA_TITLE).orEmpty()
        val room = intent.getStringExtra(RefreshScheduler.EXTRA_ROOM)
        val start = intent.getStringExtra(RefreshScheduler.EXTRA_START).orEmpty()
        val leadMinutes = intent.getIntExtra(
            RefreshScheduler.EXTRA_LEAD_MINUTES,
            ExamReminderSettings.DEFAULT_LEAD_MINUTES
        )

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    val prefs = AppPrefs(app)
                    val snapshot = runCatching { ScheduleRepository(app).snapshotForToday() }.getOrNull()
                    if (prefs.effectiveNotifyExamReminders && snapshot != null) {
                        val tzId = snapshot.timezone.ifBlank { StudyScheduleRepository(app).load().timezone }
                        val now = ZonedDateTime.now(TimeUtils.zone(tzId))
                        val active = ScheduleNotificationPlanner.resolveDueExamReminder(
                            snapshot = snapshot,
                            eventId = eventId,
                            expectedStart = start,
                            now = now,
                            notifiedKeys = prefs.notifiedExamReminderKeys
                        )
                        if (active != null) {
                            val key = active.startDateTime()
                                ?.let { ScheduleNotificationPlanner.examReminderKey(active.id, it) }
                                ?: ScheduleNotificationPlanner.examReminderKey(active.id, active.start)
                            prefs.recordNotifiedExamReminderKey(key, now.toLocalDate())
                            AndroidExamReminderNotifier(app).notify(
                                title = active.title.ifBlank { title },
                                room = active.location ?: room,
                                start = active.start,
                                leadMinutes = leadMinutes
                            )
                        }
                    }
                    RefreshScheduler.scheduleExamReminder(app, snapshot)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
