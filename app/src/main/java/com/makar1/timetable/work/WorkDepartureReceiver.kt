package com.makar1.timetable.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.ScheduleNotificationPlanner
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.data.WorkDepartureSettings
import com.makar1.timetable.notifications.AndroidWorkDepartureNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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
                    if (prefs.notifyWorkDeparture && snapshot != null) {
                        val active = ScheduleNotificationPlanner.findActiveBooking(
                            snapshot = snapshot,
                            eventId = eventId,
                            expectedStart = start
                        )
                        if (active != null) {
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
