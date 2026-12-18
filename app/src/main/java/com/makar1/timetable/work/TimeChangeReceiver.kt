package com.makar1.timetable.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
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

        val coordinator = BackgroundSyncCoordinator.from(context.applicationContext)
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    coordinator.handleTimeChange(isSystemTrigger = isSystemTrigger)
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
