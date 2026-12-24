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

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    val prefs = AppPrefs(app)
                    val snapshot = runCatching { ScheduleRepository(app).snapshotForToday() }.getOrNull()
                    if (prefs.effectiveNotifyExamReminders && snapshot != null) {
                        val tzId = snapshot.timezone.ifBlank { StudyScheduleRepository(app).load().timezone }
                        val now = ZonedDateTime.now(TimeUtils.zone(tzId))
                        val settings = ExamReminderSettings(
                            enabled = true,
                            leadMinutes = prefs.examReminderLeadMinutes
                        )
                        val dueReminders = ScheduleNotificationPlanner.resolveDueExamReminders(
                            snapshot = snapshot,
                            settings = settings,
                            now = now,
                            notifiedKeys = prefs.notifiedExamReminderKeys
                        )
                        if (dueReminders.isNotEmpty()) {
                            val notifier = AndroidExamReminderNotifier(app)
                            for (reminder in dueReminders) {
                                prefs.recordNotifiedExamReminderKey(reminder.dedupKey, now.toLocalDate())
                                notifier.notify(
                                    title = reminder.title,
                                    room = reminder.room,
                                    start = reminder.eventStart.toString(),
                                    leadMinutes = reminder.leadMinutes
                                )
                            }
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
