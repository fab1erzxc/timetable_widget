package com.makar1.timetable.work

import android.content.Context
import com.makar1.timetable.data.AttendanceRepository
import com.makar1.timetable.data.GradesRepository
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.data.WorkBookingChangeTracker
import com.makar1.timetable.widget.WidgetUpdater
import kotlinx.coroutines.CancellationException

sealed interface BackgroundRefreshOutcome {
    data class Success(val snapshot: WidgetSnapshot) : BackgroundRefreshOutcome
    data class Failed(val cause: Exception) : BackgroundRefreshOutcome
}

/**
 * Coordinates the background lifecycle across [RefreshWorker] and [TimeChangeReceiver]:
 * snapshot refresh, optional post-refresh hooks (e.g. booking diffs), widget publishing,
 * silent grade sync, and alarm re-arming.
 */
class BackgroundSyncCoordinator(
    private val refreshSchedule: suspend () -> WidgetSnapshot,
    private val loadLocalSnapshot: () -> WidgetSnapshot? = { null },
    private val publishWidget: suspend () -> Unit,
    private val syncGradesSilently: suspend () -> Unit = {},
    private val syncAttendanceSilently: suspend () -> Unit = {},
    private val rescheduleAlarms: (WidgetSnapshot?) -> Unit = {},
    private val schedulePeriodicRefresh: () -> Unit = {},
    private val enqueueImmediateRefresh: () -> Unit = {},
    private val onSnapshotRefreshed: suspend (WidgetSnapshot) -> Unit = {}
) {

    /**
     * Runs a full background sync cycle. Propagates [CancellationException] immediately;
     * non-cancellation errors in post-refresh hooks or silent grade sync never abort the cycle.
     */
    suspend fun runBackgroundRefresh(): BackgroundRefreshOutcome {
        val snapshot = try {
            refreshSchedule()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Still publish cached/study-only state and keep alarms armed when offline.
            runStepSafely { publishWidget() }
            runStepSafely { rescheduleAlarms(loadLocalSnapshot()) }
            return BackgroundRefreshOutcome.Failed(e)
        }

        runStepSafely { onSnapshotRefreshed(snapshot) }
        runStepSafely { publishWidget() }
        runStepSafely { rescheduleAlarms(snapshot) }
        runStepSafely { syncGradesSilently() }
        runStepSafely { syncAttendanceSilently() }
        return BackgroundRefreshOutcome.Success(snapshot)
    }

    /**
     * Runs post-refresh side effects (booking diff notifications + alarm re-arming)
     * after a manual schedule refresh in the UI.
     */
    suspend fun onManualSnapshotRefreshed(snapshot: WidgetSnapshot) {
        runStepSafely { onSnapshotRefreshed(snapshot) }
        runStepSafely { rescheduleAlarms(snapshot) }
    }

    /**
     * Re-arms alarms (including evening bedtime preview) after a local study schedule edit
     * (exception or holiday) without triggering a network request.
     */
    suspend fun onLocalScheduleEdited(snapshot: WidgetSnapshot) {
        runStepSafely { rescheduleAlarms(snapshot) }
    }

    /**
     * Handles midnight rollovers and system time/date/timezone/boot broadcasts.
     * Re-arms alarms and publishes the local widget offline before enqueuing network work.
     */
    suspend fun handleTimeChange(isSystemTrigger: Boolean) {
        runStepSafely { rescheduleAlarms(loadLocalSnapshot()) }
        if (isSystemTrigger) {
            runStepSafely { schedulePeriodicRefresh() }
        }
        runStepSafely { publishWidget() }
        if (isSystemTrigger) {
            runStepSafely { enqueueImmediateRefresh() }
        }
    }

    private suspend inline fun runStepSafely(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Non-fatal side effect; keep the background cycle moving.
        }
    }

    companion object {
        fun from(context: Context): BackgroundSyncCoordinator {
            val app = context.applicationContext
            val scheduleRepo = ScheduleRepository(app)
            val bookingTracker = WorkBookingChangeTracker.from(app)
            return BackgroundSyncCoordinator(
                refreshSchedule = { scheduleRepo.refresh() },
                loadLocalSnapshot = { runCatching { scheduleRepo.snapshotForToday() }.getOrNull() },
                publishWidget = { WidgetUpdater.publish(app) },
                syncGradesSilently = { GradesRepository(app).syncSilently() },
                syncAttendanceSilently = { AttendanceRepository(app).syncSilently() },
                rescheduleAlarms = { snapshot -> RefreshScheduler.rescheduleAllAlarms(app, snapshot) },
                schedulePeriodicRefresh = { RefreshScheduler.schedule(app) },
                enqueueImmediateRefresh = { RefreshScheduler.refreshNow(app) },
                onSnapshotRefreshed = { snapshot -> bookingTracker.processSnapshot(snapshot) }
            )
        }
    }
}
