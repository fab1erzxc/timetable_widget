package com.makar1.timetable.work

import com.makar1.timetable.data.AttendanceRepository
import com.makar1.timetable.data.AttendanceRiskChange
import com.makar1.timetable.data.AttendanceRiskNotifier
import com.makar1.timetable.data.AttendanceStatus
import com.makar1.timetable.data.CourseAttendance
import com.makar1.timetable.data.CourseGrades
import com.makar1.timetable.data.DayEvents
import com.makar1.timetable.data.FinalAttendanceClient
import com.makar1.timetable.data.FinalAttendanceSnapshot
import com.makar1.timetable.data.FinalGradesClient
import com.makar1.timetable.data.FinalGradesSnapshot
import com.makar1.timetable.data.GradeChange
import com.makar1.timetable.data.GradeItem
import com.makar1.timetable.data.GradeNotifier
import com.makar1.timetable.data.GradesRepository
import com.makar1.timetable.data.InMemoryAttendanceBaselineStore
import com.makar1.timetable.data.InMemoryAttendanceCacheStore
import com.makar1.timetable.data.InMemoryFinalCredentialsStore
import com.makar1.timetable.data.InMemoryGradesBaselineStore
import com.makar1.timetable.data.InMemoryGradesCacheStore
import com.makar1.timetable.data.InMemoryWorkBaselineStore
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.SettingsPreferences
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.data.WorkAccountScope
import com.makar1.timetable.data.WorkBookingChange
import com.makar1.timetable.data.WorkBookingChangeTracker
import com.makar1.timetable.data.WorkBookingNotifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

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

    @Test
    fun `tablet mode silences all channels and cancels notification alarms while updating baselines silently`() = runBlocking {
        val prefs = object : SettingsPreferences {
            override var widgetMode: String = "TODAY"
            override var finalLastSync: Long = 0L
            override var masterSharePercent: Int = 40
            override var intervalMinutes: Long = 30L
            override var showClientsInWidget: Boolean = true
            override var notificationsEnabled: Boolean = true
            override var notifyWorkBookingChanges: Boolean = true
            override var notifyWorkDeparture: Boolean = true
            override var workDepartureLeadMinutes: Int = 20
            override var notifyEveningPreview: Boolean = true
            override var notifyGrades: Boolean = true
            override var notifyAttendanceRisk: Boolean = true
            override var notifyExamReminders: Boolean = true
            override var examReminderLeadMinutes: Int = 60
            override var eveningSleepMinutes: Int = 480
            override var eveningMorningPrepMinutes: Int = 60
            override var eveningWindDownMinutes: Int = 120
            override var eveningCutoffMinutes: Int = 22 * 60
            override var finalStudent: String = ""
            override var semesterStart: String = ""
            override var semesterEnd: String = ""
            override val userName: String = ""
            override val userLogin: String = ""
        }

        val zone = ZoneId.of("Europe/Bucharest")
        val now = ZonedDateTime.of(2026, 12, 18, 12, 0, 0, 0, zone)
        val scope = WorkAccountScope(placeId = 10L, staffId = 20L, userId = 30L)
        val booking1 = ScheduleEvent(
            id = "w1",
            kind = ScheduleEvent.KIND_WORK,
            title = "Стрижка",
            client = "Анна",
            start = "2026-12-18T14:00:00",
            end = "2026-12-18T15:00:00"
        )
        val booking2 = ScheduleEvent(
            id = "w2",
            kind = ScheduleEvent.KIND_WORK,
            title = "Окрашивание",
            client = "Мария",
            start = "2026-12-18T16:00:00",
            end = "2026-12-18T17:00:00"
        )
        val booking3 = ScheduleEvent(
            id = "w3",
            kind = ScheduleEvent.KIND_WORK,
            title = "Укладка",
            client = "Ольга",
            start = "2026-12-18T18:00:00",
            end = "2026-12-18T19:00:00"
        )
        val tomorrowLesson = ScheduleEvent(
            id = "s1",
            kind = ScheduleEvent.KIND_STUDY,
            title = "MATH101",
            start = "2026-12-19T09:00:00",
            end = "2026-12-19T10:30:00"
        )

        fun snapshotWith(todayWork: List<ScheduleEvent>) = WidgetSnapshot(
            date = "2026-12-18",
            timezone = "Europe/Bucharest",
            sonlineOk = true,
            events = todayWork,
            tomorrow = listOf(tomorrowLesson),
            week = listOf(
                DayEvents(date = "2026-12-18", events = todayWork),
                DayEvents(date = "2026-12-19", events = listOf(tomorrowLesson))
            )
        )

        var currentSnapshot = snapshotWith(listOf(booking1))
        var currentGrades = FinalGradesSnapshot(
            studentName = "STUDENT",
            courses = listOf(CourseGrades(1L, "CS101", "INTRO", items = listOf(GradeItem("Midterm", "70"))))
        )
        var currentAttendance = FinalAttendanceSnapshot(
            items = listOf(CourseAttendance("CS101", "INTRO", 10, AttendanceStatus.PRESENT))
        )

        val bookingNotifications = mutableListOf<List<WorkBookingChange>>()
        val gradeNotifications = mutableListOf<List<GradeChange>>()
        val attendanceNotifications = mutableListOf<List<AttendanceRiskChange>>()
        var lastAlarmPlan: RefreshScheduler.AlarmSchedulePlan? = null
        var widgetPublishes = 0

        val bookingBaseline = InMemoryWorkBaselineStore()
        val bookingTracker = WorkBookingChangeTracker(
            baselineStore = bookingBaseline,
            scopeProvider = { scope },
            notificationsEnabled = { prefs.effectiveNotifyWorkBookingChanges },
            notifier = WorkBookingNotifier { bookingNotifications += it },
            nowProvider = { LocalDateTime.of(2026, 12, 18, 12, 0) }
        )

        val finalCreds = InMemoryFinalCredentialsStore("2503070080", "pw")
        val gradesCache = InMemoryGradesCacheStore()
        val gradesBaseline = InMemoryGradesBaselineStore()
        val gradesRepo = GradesRepository(
            gradesClient = FinalGradesClient { _, _ -> currentGrades },
            credentialsStore = finalCreds,
            cacheStore = gradesCache,
            baselineStore = gradesBaseline,
            notifier = GradeNotifier { gradeNotifications += it },
            notificationsEnabled = { prefs.effectiveNotifyGrades },
            clockMillis = { 1_700_000_000_000L }
        )

        val attendanceCache = InMemoryAttendanceCacheStore()
        val attendanceBaseline = InMemoryAttendanceBaselineStore()
        val attendanceRepo = AttendanceRepository(
            attendanceClient = FinalAttendanceClient { _, _ -> currentAttendance },
            credentialsStore = finalCreds,
            cacheStore = attendanceCache,
            baselineStore = attendanceBaseline,
            notifier = AttendanceRiskNotifier { attendanceNotifications += it },
            notificationsEnabled = { prefs.effectiveNotifyAttendanceRisk },
            clockMillis = { 1_700_000_000_000L }
        )

        val coordinator = BackgroundSyncCoordinator(
            refreshSchedule = { currentSnapshot },
            publishWidget = { widgetPublishes++ },
            syncGradesSilently = { gradesRepo.syncSilently() },
            syncAttendanceSilently = { attendanceRepo.syncSilently() },
            rescheduleAlarms = { snap ->
                lastAlarmPlan = RefreshScheduler.planAllAlarms(snap, prefs, now)
            },
            onSnapshotRefreshed = { snap -> bookingTracker.processSnapshot(snap) }
        )

        // 1. Initial sync establishes baselines silently.
        coordinator.runBackgroundRefresh()
        assertEquals(0, bookingNotifications.size)
        assertEquals(0, gradeNotifications.size)
        assertEquals(0, attendanceNotifications.size)
        assertNotNull(lastAlarmPlan?.workDeparture)
        assertNotNull(lastAlarmPlan?.eveningPreview)

        // 2. Enable tablet mode (master toggle OFF) and receive new booking + new grade + attendance risk deterioration.
        prefs.notificationsEnabled = false
        currentSnapshot = snapshotWith(listOf(booking1, booking2))
        currentGrades = FinalGradesSnapshot(
            studentName = "STUDENT",
            courses = listOf(
                CourseGrades(1L, "CS101", "INTRO", items = listOf(GradeItem("Midterm", "70"), GradeItem("Final", "88")))
            )
        )
        currentAttendance = FinalAttendanceSnapshot(
            items = listOf(CourseAttendance("CS101", "INTRO", 24, AttendanceStatus.PRESENT))
        )
        coordinator.runBackgroundRefresh()

        assertEquals(2, widgetPublishes)
        assertEquals(0, bookingNotifications.size)
        assertEquals(0, gradeNotifications.size)
        assertEquals(0, attendanceNotifications.size)
        assertEquals(2, bookingBaseline.load()?.bookings?.size)
        assertEquals("88", gradesCache.load()?.courses?.single()?.items?.last()?.score)
        assertEquals("88", gradesBaseline.load()?.snapshot?.courses?.single()?.items?.last()?.score)
        assertEquals(24, attendanceCache.load()?.items?.single()?.absenteeismPercent)
        assertEquals(24, attendanceBaseline.load()?.snapshot?.items?.single()?.absenteeismPercent)
        assertEquals(RefreshScheduler.nextMidnightMillis(now), lastAlarmPlan?.midnightTriggerAtMillis)
        assertNull(lastAlarmPlan?.workDeparture)
        assertNull(lastAlarmPlan?.eveningPreview)

        // 3. Re-enable master toggle with same data -> no stale burst, alarms re-armed.
        prefs.notificationsEnabled = true
        coordinator.runBackgroundRefresh()
        assertEquals(0, bookingNotifications.size)
        assertEquals(0, gradeNotifications.size)
        assertEquals(0, attendanceNotifications.size)
        assertNotNull(lastAlarmPlan?.workDeparture)
        assertNotNull(lastAlarmPlan?.eveningPreview)

        // 4. Disable grades & attendance toggles -> work booking fires, grades & attendance stay silent & update baselines.
        prefs.notifyGrades = false
        prefs.notifyAttendanceRisk = false
        currentSnapshot = snapshotWith(listOf(booking1, booking2, booking3))
        currentGrades = FinalGradesSnapshot(
            studentName = "STUDENT",
            courses = listOf(
                CourseGrades(1L, "CS101", "INTRO", items = listOf(GradeItem("Midterm", "70"), GradeItem("Final", "95")))
            )
        )
        currentAttendance = FinalAttendanceSnapshot(
            items = listOf(CourseAttendance("CS101", "INTRO", 31, AttendanceStatus.PRESENT))
        )
        coordinator.runBackgroundRefresh()
        assertEquals(1, bookingNotifications.size)
        assertEquals(0, gradeNotifications.size)
        assertEquals(0, attendanceNotifications.size)
        assertEquals("95", gradesBaseline.load()?.snapshot?.courses?.single()?.items?.last()?.score)
        assertEquals(31, attendanceBaseline.load()?.snapshot?.items?.single()?.absenteeismPercent)
        assertNotNull(lastAlarmPlan?.workDeparture)
        assertNotNull(lastAlarmPlan?.eveningPreview)

        // 5. Re-enable attendance toggle and transition to ABSENT -> attendance risk push fires.
        prefs.notifyAttendanceRisk = true
        currentAttendance = FinalAttendanceSnapshot(
            items = listOf(CourseAttendance("CS101", "INTRO", 33, AttendanceStatus.ABSENT))
        )
        coordinator.runBackgroundRefresh()
        assertEquals(1, attendanceNotifications.size)
        assertEquals("CS101", attendanceNotifications.single().single().courseCode)
    }
}
