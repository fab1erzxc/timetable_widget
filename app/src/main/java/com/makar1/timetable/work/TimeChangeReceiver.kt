package com.makar1.timetable.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.makar1.timetable.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Re-arms timers, publishes the cached/local widget immediately, then schedules network sync. */
class TimeChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val isMidnight = action == RefreshScheduler.ACTION_MIDNIGHT
        val isSystemTrigger = action in SYSTEM_ACTIONS
        if (!isMidnight && !isSystemTrigger) return

        val appContext = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    runCatching { RefreshScheduler.scheduleMidnight(appContext) }
                    if (isSystemTrigger) {
                        runCatching { RefreshScheduler.schedule(appContext) }
                    }
                    // Local widget update goes first so midnight/timezone changes apply offline.
                    runCatching { WidgetUpdater.publish(appContext) }
                    if (isSystemTrigger) {
                        runCatching { RefreshScheduler.refreshNow(appContext) }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private val SYSTEM_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED
        )
    }
}
