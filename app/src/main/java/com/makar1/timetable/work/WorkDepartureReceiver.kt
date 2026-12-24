package com.makar1.timetable.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.ScheduleNotificationPlanner
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.data.StudyScheduleRepository
import com.makar1.timetable.data.WorkDepartureSettings
import com.makar1.timetable.notifications.AndroidWorkDepartureNotifier
import com.makar1.timetable.util.TimeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.ZonedDateTime

/**
 * Fires when the scheduled work departure alarm triggers: posts the reminder notification
 * (if still enabled and the booking is still active and unrescheduled in the latest snapshot)
 * and immediately arms the next upcoming work departure alarm.
 */
class WorkDepartureReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != RefreshScheduler.ACTION_WORK_DEPARTURE) return
        val app = context.applicationContext
        val eventId = intent.getStringExtra(RefreshScheduler.EXTRA_EVENT_ID).orEmpty()
        val title = intent.getStringExtra(RefreshScheduler.EXTRA_TITLE).orEmpty()
        val client = intent.getStringExtra(RefreshScheduler.EXTRA_CLIENT)
        val start = intent.getStringExtra(RefreshScheduler.EXTRA_START).orEmpty()
        val leadMinutes = intent.getIntExtra(
            RefreshScheduler.EXTRA_LEAD_MINUTES,
            WorkDepartureSettings.DEFAULT_LEAD_MINUTES
        )

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    val prefs = AppPrefs(app)
                    val snapshot = runCatching { ScheduleRepository(app).snapshotForToday() }.getOrNull()
                    if (prefs.effectiveNotifyWorkDeparture && snapshot != null) {
                        val tzId = snapshot.timezone.ifBlank { StudyScheduleRepository(app).load().timezone }
                        val now = ZonedDateTime.now(TimeUtils.zone(tzId))
                        val active = ScheduleNotificationPlanner.resolveDueWorkDeparture(
                            snapshot = snapshot,
                            eventId = eventId,
                            expectedStart = start,
                            now = now,
                            lastNotifiedKey = prefs.lastWorkDepartureNotifiedKey
                        )
                        if (active != null) {
                            val key = active.startDateTime()
                                ?.let { ScheduleNotificationPlanner.workDepartureKey(active.id, it) }
                                ?: ScheduleNotificationPlanner.workDepartureKey(active.id, active.start)
                            prefs.lastWorkDepartureNotifiedKey = key
                            AndroidWorkDepartureNotifier(app).notify(
                                title = active.title.ifBlank { title },
                                client = active.client ?: client,
                                start = active.start,
                                leadMinutes = leadMinutes
                            )
                        }
                    }
                    RefreshScheduler.scheduleWorkDeparture(app, snapshot)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
