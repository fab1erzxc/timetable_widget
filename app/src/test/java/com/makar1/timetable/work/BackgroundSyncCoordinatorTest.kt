package com.makar1.timetable.work

import com.makar1.timetable.data.WidgetSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class BackgroundSyncCoordinatorTest {

    @Test
    fun `runBackgroundRefresh executes hook, widget publish, alarm reschedule, and grades sync in order`() = runBlocking {
        val log = mutableListOf<String>()
        val freshSnapshot = WidgetSnapshot(date = "2026-12-18", updatedAt = 1000L, sonlineOk = true)
        var hookSnapshot: WidgetSnapshot? = null
        var alarmSnapshot: WidgetSnapshot? = null

        val coordinator = BackgroundSyncCoordinator(
            refreshSchedule = {
                log += "refresh"
                freshSnapshot
            },
            publishWidget = { log += "publish" },
            syncGradesSilently = { log += "grades" },
            rescheduleAlarms = {
                alarmSnapshot = it
                log += "alarms"
            },
            onSnapshotRefreshed = {
                hookSnapshot = it
                log += "hook"
            }
        )

        val outcome = coordinator.runBackgroundRefresh()

        assertTrue(outcome is BackgroundRefreshOutcome.Success)
        assertEquals(freshSnapshot, (outcome as BackgroundRefreshOutcome.Success).snapshot)
        assertEquals(freshSnapshot, hookSnapshot)
        assertEquals(freshSnapshot, alarmSnapshot)
        assertEquals(listOf("refresh", "hook", "publish", "alarms", "grades"), log)
    }

    @Test
    fun `runBackgroundRefresh still publishes cached widget and re-arms alarms when refresh fails`() = runBlocking {
        val log = mutableListOf<String>()
        val cachedSnapshot = WidgetSnapshot(date = "2026-12-18", updatedAt = 500L, sonlineOk = false)
        var alarmSnapshot: WidgetSnapshot? = null
        val networkError = IOException("no route to host")

        val coordinator = BackgroundSyncCoordinator(
            refreshSchedule = {
                log += "refresh"
                throw networkError
            },
            loadLocalSnapshot = {
                log += "loadLocal"
                cachedSnapshot
            },
            publishWidget = { log += "publish" },
            syncGradesSilently = { log += "grades" },
            rescheduleAlarms = {
                alarmSnapshot = it
                log += "alarms"
            },
            onSnapshotRefreshed = { log += "hook" }
        )

        val outcome = coordinator.runBackgroundRefresh()

        assertTrue(outcome is BackgroundRefreshOutcome.Failed)
        assertEquals(networkError, (outcome as BackgroundRefreshOutcome.Failed).cause)
        assertEquals(cachedSnapshot, alarmSnapshot)
        assertEquals(listOf("refresh", "publish", "loadLocal", "alarms"), log)
    }

    @Test
    fun `silent grades error or post-refresh hook error does not fail background refresh cycle`() = runBlocking {
        val log = mutableListOf<String>()
        val freshSnapshot = WidgetSnapshot(date = "2026-12-18", updatedAt = 2000L, sonlineOk = true)

        val coordinator = BackgroundSyncCoordinator(
            refreshSchedule = {
                log += "refresh"
                freshSnapshot
            },
            publishWidget = { log += "publish" },
            syncGradesSilently = {
                log += "grades"
                throw IllegalStateException("Final SIS timeout")
            },
            rescheduleAlarms = { log += "alarms" },
            onSnapshotRefreshed = {
                log += "hook"
                throw RuntimeException("diff error")
            }
        )

        val outcome = coordinator.runBackgroundRefresh()

        assertTrue(outcome is BackgroundRefreshOutcome.Success)
        assertEquals(listOf("refresh", "hook", "publish", "alarms", "grades"), log)
    }

    @Test
    fun `CancellationException propagates immediately from refresh and from post-refresh steps`() = runBlocking {
        val log = mutableListOf<String>()
        val cancelOnRefresh = BackgroundSyncCoordinator(
            refreshSchedule = { throw CancellationException("worker stopped") },
            publishWidget = { log += "publish" },
            rescheduleAlarms = { log += "alarms" }
        )

        var caughtRefreshCancel = false
        try {
            cancelOnRefresh.runBackgroundRefresh()
        } catch (_: CancellationException) {
            caughtRefreshCancel = true
        }
        assertTrue(caughtRefreshCancel)
        assertTrue(log.isEmpty())

        val cancelOnGrades = BackgroundSyncCoordinator(
            refreshSchedule = { WidgetSnapshot(date = "2026-12-18") },
            publishWidget = { log += "publish" },
            syncGradesSilently = { throw CancellationException("grades canceled") }
        )

        var caughtGradesCancel = false
        try {
            cancelOnGrades.runBackgroundRefresh()
        } catch (_: CancellationException) {
            caughtGradesCancel = true
        }
        assertTrue(caughtGradesCancel)
        assertEquals(listOf("publish"), log)
    }

    @Test
    fun `handleTimeChange runs offline widget publish before network trigger on system events`() = runBlocking {
        val log = mutableListOf<String>()
        val localSnapshot = WidgetSnapshot(date = "2026-12-19")
        var alarmSnapshot: WidgetSnapshot? = null

        val coordinator = BackgroundSyncCoordinator(
            refreshSchedule = { error("not called by time change") },
            loadLocalSnapshot = {
                log += "loadLocal"
                localSnapshot
            },
            publishWidget = { log += "publish" },
            rescheduleAlarms = {
                alarmSnapshot = it
                log += "alarms"
            },
            schedulePeriodicRefresh = { log += "periodic" },
            enqueueImmediateRefresh = { log += "refreshNow" }
        )

        coordinator.handleTimeChange(isSystemTrigger = false)
        assertEquals(localSnapshot, alarmSnapshot)
        assertEquals(listOf("loadLocal", "alarms", "publish"), log)

        log.clear()
        coordinator.handleTimeChange(isSystemTrigger = true)
        assertEquals(listOf("loadLocal", "alarms", "periodic", "publish", "refreshNow"), log)
    }

    @Test
    fun `onManualSnapshotRefreshed runs post-refresh hook and reschedules alarms safely`() = runBlocking {
        val log = mutableListOf<String>()
        val snapshot = WidgetSnapshot(date = "2026-12-19", sonlineOk = true)
        var alarmSnapshot: WidgetSnapshot? = null

        val coordinator = BackgroundSyncCoordinator(
            refreshSchedule = { error("not called") },
            publishWidget = {},
            onSnapshotRefreshed = {
                log += "hook"
                throw RuntimeException("non-fatal")
            },
            rescheduleAlarms = {
                alarmSnapshot = it
                log += "alarms"
            }
        )

        coordinator.onManualSnapshotRefreshed(snapshot)

        assertEquals(snapshot, alarmSnapshot)
        assertEquals(listOf("hook", "alarms"), log)
    }

    @Test
    fun `runBackgroundRefresh runs silent attendance sync non-fatally after grades`() = runBlocking {
        val log = mutableListOf<String>()
        val freshSnapshot = WidgetSnapshot(date = "2026-12-18", updatedAt = 3000L, sonlineOk = true)

        val coordinator = BackgroundSyncCoordinator(
            refreshSchedule = {
                log += "refresh"
                freshSnapshot
            },
            publishWidget = { log += "publish" },
            syncGradesSilently = { log += "grades" },
            syncAttendanceSilently = {
                log += "attendance"
                throw IllegalStateException("std18 timeout")
            },
            rescheduleAlarms = { log += "alarms" }
        )

        val outcome = coordinator.runBackgroundRefresh()

        assertTrue(outcome is BackgroundRefreshOutcome.Success)
        assertEquals(listOf("refresh", "publish", "alarms", "grades", "attendance"), log)
    }
}
