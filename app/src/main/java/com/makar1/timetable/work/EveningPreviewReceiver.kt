package com.makar1.timetable.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.ScheduleNotificationPlanner
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.data.StudyScheduleRepository
import com.makar1.timetable.notifications.AndroidEveningPreviewNotifier
import com.makar1.timetable.util.TimeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * Fires when the scheduled floating evening preview alarm triggers: recomputes tomorrow's
 * preview against the latest snapshot (staying silent if tomorrow became empty or the toggle
 * was disabled), posts the notification, and refreshes the alarm state.
 */
class EveningPreviewReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != RefreshScheduler.ACTION_EVENING_PREVIEW) return
        val app = context.applicationContext
        val targetDateRaw = intent.getStringExtra(RefreshScheduler.EXTRA_TARGET_DATE)

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    val prefs = AppPrefs(app)
                    val snapshot = runCatching { ScheduleRepository(app).snapshotForToday() }.getOrNull()
                    if (prefs.effectiveNotifyEveningPreview && snapshot != null) {
                        val tzId = snapshot.timezone.ifBlank { StudyScheduleRepository(app).load().timezone }
                        val zone = TimeUtils.zone(tzId)
                        val expectedTargetDate = targetDateRaw
                            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                        val preview = ScheduleNotificationPlanner.resolveDueEveningSleepPreview(
                            snapshot = snapshot,
                            settings = prefs.eveningPreviewSettings(),
                            expectedTargetDate = expectedTargetDate,
                            now = ZonedDateTime.now(zone),
                            lastNotifiedDate = prefs.lastEveningPreviewNotifiedDate
                        )
                        if (preview != null) {
                            prefs.lastEveningPreviewNotifiedDate = preview.targetDate.toString()
                            AndroidEveningPreviewNotifier(app).notify(preview)
                        }
                    }
                    RefreshScheduler.scheduleEveningPreview(app, snapshot)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
