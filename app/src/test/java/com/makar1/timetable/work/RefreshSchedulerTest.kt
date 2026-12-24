package com.makar1.timetable.work

import com.makar1.timetable.data.DayEvents
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.SettingsPreferences
import com.makar1.timetable.data.WidgetSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class RefreshSchedulerTest {

    private class TestPrefs(
        override var notificationsEnabled: Boolean = true,
        override var notifyWorkBookingChanges: Boolean = true,
        override var notifyWorkDeparture: Boolean = true,
        override var workDepartureLeadMinutes: Int = 20,
        override var notifyEveningPreview: Boolean = true,
        override var notifyGrades: Boolean = true,
        override var notifyAttendanceRisk: Boolean = true,
        override var notifyExamReminders: Boolean = true,
        override var examReminderLeadMinutes: Int = 60,
        override var eveningSleepMinutes: Int = 480,
        override var eveningMorningPrepMinutes: Int = 60,
        override var eveningWindDownMinutes: Int = 120,
        override var eveningCutoffMinutes: Int = 22 * 60,
        override var widgetMode: String = "TODAY",
        override var finalLastSync: Long = 0L,
        override var masterSharePercent: Int = 40,
        override var intervalMinutes: Long = 30L,
        override var showClientsInWidget: Boolean = true,
        override var finalStudent: String = "",
        override var semesterStart: String = "",
        override var semesterEnd: String = "",
        override val userName: String = "",
        override val userLogin: String = ""
    ) : SettingsPreferences

    @Test
    fun `nextMidnightMillis targets next calendar day shortly after midnight`() {
        val zone = ZoneId.of("Europe/Bucharest")
        val evening = ZonedDateTime.of(2026, 12, 4, 23, 59, 50, 0, zone)
        val expected = ZonedDateTime.of(2026, 12, 5, 0, 0, 1, 0, zone)

        assertEquals(expected.toInstant().toEpochMilli(), RefreshScheduler.nextMidnightMillis(evening))
    }

    @Test
    fun `nextMidnightMillis advances a full day when called right after midnight`() {
        val zone = ZoneId.of("Europe/Bucharest")
        val justAfterMidnight = ZonedDateTime.of(2026, 12, 5, 0, 0, 1, 0, zone)
        val expected = ZonedDateTime.of(2026, 12, 6, 0, 0, 1, 0, zone)

        assertEquals(
            expected.toInstant().toEpochMilli(),
            RefreshScheduler.nextMidnightMillis(justAfterMidnight)
        )
    }

    @Test
    fun `nextMidnightMillis respects timezone offset across DST change`() {
        val zone = ZoneId.of("Europe/Bucharest")
        val beforeDst = ZonedDateTime.of(2026, 3, 28, 22, 0, 0, 0, zone)
        val trigger = Instant.ofEpochMilli(RefreshScheduler.nextMidnightMillis(beforeDst)).atZone(zone)

        assertEquals(2026, trigger.year)
        assertEquals(3, trigger.monthValue)
        assertEquals(29, trigger.dayOfMonth)
        assertEquals(0, trigger.hour)
        assertEquals(0, trigger.minute)
    }

    @Test
    fun `planAllAlarms cancels notification alarms when master toggle is off while preserving midnight`() {
        val zone = ZoneId.of("Europe/Bucharest")
        val now = ZonedDateTime.of(2026, 12, 18, 12, 0, 0, 0, zone)
        val todayEvent = ScheduleEvent(
            id = "w1",
            kind = ScheduleEvent.KIND_WORK,
            title = "Стрижка",
            start = "2026-12-18T14:00:00",
            end = "2026-12-18T15:00:00"
        )
        val tomorrowEvent = ScheduleEvent(
            id = "s1",
            kind = ScheduleEvent.KIND_STUDY,
            title = "MATH101",
            start = "2026-12-19T09:00:00",
            end = "2026-12-19T10:30:00"
        )
        val examEvent = ScheduleEvent(
            id = "exam-1",
            kind = ScheduleEvent.KIND_STUDY,
            title = "CS201 Algorithms",
            start = "2026-12-18T15:00",
            end = "2026-12-18T17:00",
            location = "CR120",
            isExam = true
        )
        val snapshot = WidgetSnapshot(
            date = "2026-12-18",
            timezone = "Europe/Bucharest",
            sonlineOk = true,
            events = listOf(todayEvent, examEvent),
            tomorrow = listOf(tomorrowEvent),
            week = listOf(
                DayEvents(date = "2026-12-18", events = listOf(todayEvent, examEvent)),
                DayEvents(date = "2026-12-19", events = listOf(tomorrowEvent))
            )
        )
        val expectedMidnight = RefreshScheduler.nextMidnightMillis(now)

        // Master OFF: notification alarms are cancelled (null), midnight alarm stays armed.
        val masterOffPrefs = TestPrefs(
            notificationsEnabled = false,
            notifyWorkDeparture = true,
            notifyEveningPreview = true,
            notifyExamReminders = true
        )
        val offPlan = RefreshScheduler.planAllAlarms(snapshot, masterOffPrefs, now)
        assertEquals(expectedMidnight, offPlan.midnightTriggerAtMillis)
        assertNull(offPlan.workDeparture)
        assertNull(offPlan.eveningPreview)
        assertNull(offPlan.examReminder)

        // Master ON with all channels ON: all alarms planned.
        val masterOnPrefs = TestPrefs(
            notificationsEnabled = true,
            notifyWorkDeparture = true,
            notifyEveningPreview = true,
            notifyExamReminders = true,
            examReminderLeadMinutes = 45
        )
        val onPlan = RefreshScheduler.planAllAlarms(snapshot, masterOnPrefs, now)
        assertEquals(expectedMidnight, onPlan.midnightTriggerAtMillis)
        assertNotNull(onPlan.workDeparture)
        assertNotNull(onPlan.eveningPreview)
        assertEquals("exam-1", onPlan.examReminder?.eventId)
        assertEquals(45, onPlan.examReminder?.leadMinutes)

        // Already notified exam key is skipped.
        val dedupPlan = RefreshScheduler.planAllAlarms(
            snapshot = snapshot,
            prefs = masterOnPrefs,
            now = now,
            notifiedExamReminderKeys = setOf("exam-1|2026-12-18|15:00")
        )
        assertNull(dedupPlan.examReminder)

        // Master ON with evening preview and exam reminders OFF: work departure stays armed.
        val partialPrefs = TestPrefs(
            notificationsEnabled = true,
            notifyWorkDeparture = true,
            notifyEveningPreview = false,
            notifyExamReminders = false
        )
        val partialPlan = RefreshScheduler.planAllAlarms(snapshot, partialPrefs, now)
        assertEquals(expectedMidnight, partialPlan.midnightTriggerAtMillis)
        assertNotNull(partialPlan.workDeparture)
        assertNull(partialPlan.eveningPreview)
        assertNull(partialPlan.examReminder)
    }
}
