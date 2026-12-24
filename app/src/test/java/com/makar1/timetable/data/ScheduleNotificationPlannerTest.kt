package com.makar1.timetable.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleNotificationPlannerTest {

    private val zone = ZoneId.of("Europe/Bucharest")
    private val today = LocalDate.of(2026, 12, 18)

    private fun work(
        id: String,
        date: LocalDate = today,
        startHm: String,
        endHm: String,
        title: String = "Стрижка",
        client: String? = "Саша",
        statusCode: Int? = 10
    ) = ScheduleEvent(
        id = id,
        kind = ScheduleEvent.KIND_WORK,
        title = title,
        client = client,
        start = "${date}T$startHm",
        end = "${date}T$endHm",
        statusCode = statusCode
    )

    private fun study(
        id: String,
        date: LocalDate = today,
        startHm: String,
        endHm: String,
        title: String = "CS101",
        isExam: Boolean = false
    ) = ScheduleEvent(
        id = id,
        kind = ScheduleEvent.KIND_STUDY,
        title = title,
        start = "${date}T$startHm",
        end = "${date}T$endHm",
        isExam = isExam
    )

    private fun snapshotOf(eventsByOffset: Map<Long, List<ScheduleEvent>>): WidgetSnapshot {
        val week = (0L..6L).map { offset ->
            val date = today.plusDays(offset)
            DayEvents(date = date.toString(), events = eventsByOffset[offset].orEmpty())
        }
        return WidgetSnapshot(
            date = today.toString(),
            events = week[0].events,
            tomorrow = week[1].events,
            week = week,
            sonlineOk = true,
            timezone = zone.id
        )
    }

    @Test
    fun `plans reminder before single upcoming work booking using configured lead minutes`() {
        val snapshot = snapshotOf(
            mapOf(0L to listOf(work("w1", startHm = "14:00", endHm = "15:00", title = "Маникюр", client = "Аня")))
        )
        val now = ZonedDateTime.of(2026, 12, 18, 12, 0, 0, 0, zone)

        val reminder = ScheduleNotificationPlanner.nextWorkDeparture(
            snapshot = snapshot,
            settings = WorkDepartureSettings(enabled = true, leadMinutes = 20),
            now = now
        )

        assertEquals("w1", reminder?.eventId)
        assertEquals("Маникюр", reminder?.title)
        assertEquals("Аня", reminder?.client)
        assertEquals(ZonedDateTime.of(2026, 12, 18, 13, 40, 0, 0, zone), reminder?.triggerAt)
        assertEquals(20, reminder?.leadMinutes)
    }

    @Test
    fun `skips back-to-back booking with gap under 60 minutes and triggers when gap is at least 60 minutes`() {
        val snapshot = snapshotOf(
            mapOf(
                0L to listOf(
                    work("w1", startHm = "10:00", endHm = "11:00"),
                    work("w2", startHm = "11:59", endHm = "12:30"), // 59 min gap -> skip
                    work("w3", startHm = "13:30", endHm = "14:30")  // 60 min gap from w2 -> trigger!
                )
            )
        )
        val now = ZonedDateTime.of(2026, 12, 18, 8, 0, 0, 0, zone)

        val reminders = ScheduleNotificationPlanner.planWorkDepartures(
            snapshot = snapshot,
            settings = WorkDepartureSettings(enabled = true, leadMinutes = 20),
            now = now
        )

        assertEquals(listOf("w1", "w3"), reminders.map { it.eventId })
        assertEquals(ZonedDateTime.of(2026, 12, 18, 9, 40, 0, 0, zone), reminders[0].triggerAt)
        assertEquals(ZonedDateTime.of(2026, 12, 18, 13, 10, 0, 0, zone), reminders[1].triggerAt)
    }

    @Test
    fun `triggers again when a lesson or exam sits between two work bookings even if gap is under 60 minutes`() {
        val snapshot = snapshotOf(
            mapOf(
                0L to listOf(
                    work("w1", startHm = "10:00", endHm = "10:30"),
                    study("s1", startHm = "10:35", endHm = "11:15", title = "CS101"),
                    work("w2", startHm = "11:20", endHm = "12:00"), // 50 min gap, but lesson in between -> trigger
                    study("e1", startHm = "12:10", endHm = "12:40", title = "Algorithms", isExam = true),
                    work("w3", startHm = "12:50", endHm = "13:30")  // 50 min gap, but exam in between -> trigger
                )
            )
        )
        val now = ZonedDateTime.of(2026, 12, 18, 8, 0, 0, 0, zone)

        val reminders = ScheduleNotificationPlanner.planWorkDepartures(
            snapshot = snapshot,
            settings = WorkDepartureSettings(enabled = true, leadMinutes = 15),
            now = now
        )

        assertEquals(listOf("w1", "w2", "w3"), reminders.map { it.eventId })
    }

    @Test
    fun `ignores canceled bookings and does not let them reset break calculation`() {
        val snapshot = snapshotOf(
            mapOf(
                0L to listOf(
                    work(
                        "w-canceled-first",
                        startHm = "09:00",
                        endHm = "10:00",
                        statusCode = ScheduleEvent.STATUS_CANCELED_CLIENT
                    ),
                    work("w1", startHm = "10:15", endHm = "11:00"),
                    work(
                        "w-canceled-middle",
                        startHm = "11:20",
                        endHm = "11:50",
                        statusCode = ScheduleEvent.STATUS_CANCELED_SALON
                    ),
                    // Gap from w1 (11:00) to w2 (12:05) is 65 min (>= 60), whereas from canceled middle it's only 15 min.
                    work("w2", startHm = "12:05", endHm = "13:00")
                )
            )
        )
        val now = ZonedDateTime.of(2026, 12, 18, 8, 0, 0, 0, zone)

        val reminders = ScheduleNotificationPlanner.planWorkDepartures(
            snapshot = snapshot,
            settings = WorkDepartureSettings(enabled = true, leadMinutes = 20),
            now = now
        )

        assertEquals(listOf("w1", "w2"), reminders.map { it.eventId })
    }

    @Test
    fun `skips past triggers and rolls over to next day across midnight`() {
        val tomorrow = today.plusDays(1)
        val snapshot = snapshotOf(
            mapOf(
                0L to listOf(work("w-today", date = today, startHm = "14:00", endHm = "15:00")),
                1L to listOf(work("w-tomorrow", date = tomorrow, startHm = "09:00", endHm = "10:00"))
            )
        )
        // 13:45 is after 13:40 trigger for today's 14:00 booking -> should pick tomorrow's 08:40 trigger.
        val now = ZonedDateTime.of(2026, 12, 18, 13, 45, 0, 0, zone)

        val next = ScheduleNotificationPlanner.nextWorkDeparture(
            snapshot = snapshot,
            settings = WorkDepartureSettings(enabled = true, leadMinutes = 20),
            now = now
        )

        assertEquals("w-tomorrow", next?.eventId)
        assertEquals(ZonedDateTime.of(2026, 12, 19, 8, 40, 0, 0, zone), next?.triggerAt)
    }

    @Test
    fun `returns no reminders when disabled`() {
        val snapshot = snapshotOf(
            mapOf(0L to listOf(work("w1", startHm = "14:00", endHm = "15:00")))
        )
        val now = ZonedDateTime.of(2026, 12, 18, 12, 0, 0, 0, zone)

        val reminders = ScheduleNotificationPlanner.planWorkDepartures(
            snapshot = snapshot,
            settings = WorkDepartureSettings(enabled = false, leadMinutes = 20),
            now = now
        )

        assertTrue(reminders.isEmpty())
        assertNull(
            ScheduleNotificationPlanner.nextWorkDeparture(
                snapshot,
                WorkDepartureSettings(enabled = false, leadMinutes = 20),
                now
            )
        )
    }

    @Test
    fun `findActiveBooking rejects canceled, rescheduled, or missing bookings and supports legacy events fallback`() {
        val active = work("w1", startHm = "14:00", endHm = "15:00")
        val canceled = work("w2", startHm = "16:00", endHm = "17:00", statusCode = ScheduleEvent.STATUS_CANCELED_CLIENT)
        val snapshot = snapshotOf(mapOf(0L to listOf(active, canceled)))

        assertEquals(active, ScheduleNotificationPlanner.findActiveBooking(snapshot, "w1", "${today}T14:00"))
        assertNull(ScheduleNotificationPlanner.findActiveBooking(snapshot, "w1", "${today}T15:00")) // rescheduled
        assertNull(ScheduleNotificationPlanner.findActiveBooking(snapshot, "w2", "${today}T16:00")) // canceled
        assertNull(ScheduleNotificationPlanner.findActiveBooking(snapshot, "w-missing", "${today}T14:00")) // removed

        val legacySnapshot = WidgetSnapshot(
            date = today.toString(),
            events = listOf(active, canceled),
            week = emptyList()
        )
        assertEquals(active, ScheduleNotificationPlanner.findActiveBooking(legacySnapshot, "w1", "${today}T14:00"))
        assertNull(ScheduleNotificationPlanner.findActiveBooking(legacySnapshot, "w2", "${today}T16:00"))
    }

    @Test
    fun `plans floating evening preview with bedtime for early tomorrow start 08-30`() {
        val tomorrow = today.plusDays(1)
        val snapshot = snapshotOf(
            mapOf(
                1L to listOf(
                    study("s1", date = tomorrow, startHm = "08:30", endHm = "10:00", title = "CS101"),
                    work("w1", date = tomorrow, startHm = "15:00", endHm = "16:00")
                )
            )
        )
        val now = ZonedDateTime.of(2026, 12, 18, 12, 0, 0, 0, zone)

        val preview = ScheduleNotificationPlanner.planEveningSleepPreview(
            snapshot = snapshot,
            settings = EveningPreviewSettings(),
            now = now
        )

        assertEquals(tomorrow, preview?.targetDate)
        assertEquals(ZonedDateTime.of(2026, 12, 18, 21, 30, 0, 0, zone), preview?.triggerAt)
        assertEquals(LocalTime.of(23, 30), preview?.bedtime)
        assertEquals(true, preview?.includeSleepAdvice)
        assertEquals(2, preview?.eventCount)
        assertEquals("s1", preview?.firstEvent?.id)
    }

    @Test
    fun `stays silent when tomorrow has no events`() {
        val dayAfterTomorrow = today.plusDays(2)
        val snapshot = snapshotOf(
            mapOf(
                0L to listOf(work("w-today", date = today, startHm = "10:00", endHm = "11:00")),
                2L to listOf(study("s-later", date = dayAfterTomorrow, startHm = "08:30", endHm = "10:00"))
            )
        )
        val now = ZonedDateTime.of(2026, 12, 18, 12, 0, 0, 0, zone)

        val preview = ScheduleNotificationPlanner.planEveningSleepPreview(
            snapshot = snapshot,
            settings = EveningPreviewSettings(),
            now = now
        )

        assertNull(preview)
    }

    @Test
    fun `caps late tomorrow start 14-00 at 22-00 cutoff without bedtime advice`() {
        val tomorrow = today.plusDays(1)
        val snapshot = snapshotOf(
            mapOf(
                1L to listOf(work("w1", date = tomorrow, startHm = "14:00", endHm = "15:00"))
            )
        )
        val now = ZonedDateTime.of(2026, 12, 18, 12, 0, 0, 0, zone)

        val preview = ScheduleNotificationPlanner.planEveningSleepPreview(
            snapshot = snapshot,
            settings = EveningPreviewSettings(),
            now = now
        )

        assertEquals(tomorrow, preview?.targetDate)
        assertEquals(ZonedDateTime.of(2026, 12, 18, 22, 0, 0, 0, zone), preview?.triggerAt)
        assertNull(preview?.bedtime)
        assertEquals(false, preview?.includeSleepAdvice)
        assertEquals(1, preview?.eventCount)
    }

    @Test
    fun `includes bedtime when floating trigger lands exactly on cutoff and drops it one minute past`() {
        val tomorrow = today.plusDays(1)
        val now = ZonedDateTime.of(2026, 12, 18, 12, 0, 0, 0, zone)

        // 09:00 - 1h prep - 8h sleep = 00:00 bedtime; - 2h windDown = 22:00 == cutoff -> include bedtime!
        val exactCutoff = ScheduleNotificationPlanner.planEveningSleepPreview(
            snapshot = snapshotOf(mapOf(1L to listOf(study("s-exact", date = tomorrow, startHm = "09:00", endHm = "10:30")))),
            settings = EveningPreviewSettings(),
            now = now
        )
        assertEquals(ZonedDateTime.of(2026, 12, 18, 22, 0, 0, 0, zone), exactCutoff?.triggerAt)
        assertEquals(LocalTime.of(0, 0), exactCutoff?.bedtime)
        assertEquals(true, exactCutoff?.includeSleepAdvice)

        // 09:01 -> floating trigger 22:01 > 22:00 -> capped at 22:00 without bedtime advice.
        val pastCutoff = ScheduleNotificationPlanner.planEveningSleepPreview(
            snapshot = snapshotOf(mapOf(1L to listOf(study("s-late", date = tomorrow, startHm = "09:01", endHm = "10:30")))),
            settings = EveningPreviewSettings(),
            now = now
        )
        assertEquals(ZonedDateTime.of(2026, 12, 18, 22, 0, 0, 0, zone), pastCutoff?.triggerAt)
        assertNull(pastCutoff?.bedtime)
        assertEquals(false, pastCutoff?.includeSleepAdvice)
    }

    @Test
    fun `ignores canceled bookings when computing tomorrow evening preview`() {
        val tomorrow = today.plusDays(1)
        val now = ZonedDateTime.of(2026, 12, 18, 12, 0, 0, 0, zone)

        // Only canceled bookings tomorrow -> silence.
        val allCanceled = ScheduleNotificationPlanner.planEveningSleepPreview(
            snapshot = snapshotOf(
                mapOf(
                    1L to listOf(
                        work("w-c1", date = tomorrow, startHm = "08:00", endHm = "09:00", statusCode = ScheduleEvent.STATUS_CANCELED_CLIENT),
                        work("w-c2", date = tomorrow, startHm = "10:00", endHm = "11:00", statusCode = ScheduleEvent.STATUS_CANCELED_SALON)
                    )
                )
            ),
            settings = EveningPreviewSettings(),
            now = now
        )
        assertNull(allCanceled)

        // Early canceled booking does not pull bedtime earlier; active 14:00 booking triggers cutoff-only preview.
        val canceledEarly = ScheduleNotificationPlanner.planEveningSleepPreview(
            snapshot = snapshotOf(
                mapOf(
                    1L to listOf(
                        work("w-c1", date = tomorrow, startHm = "08:00", endHm = "09:00", statusCode = ScheduleEvent.STATUS_CANCELED_CLIENT),
                        work("w-ok", date = tomorrow, startHm = "14:00", endHm = "15:00")
                    )
                )
            ),
            settings = EveningPreviewSettings(),
            now = now
        )
        assertEquals(ZonedDateTime.of(2026, 12, 18, 22, 0, 0, 0, zone), canceledEarly?.triggerAt)
        assertNull(canceledEarly?.bedtime)
        assertEquals(1, canceledEarly?.eventCount)
        assertEquals("w-ok", canceledEarly?.firstEvent?.id)
    }

    @Test
    fun `applies custom evening sleep settings and skips past or disabled triggers`() {
        val tomorrow = today.plusDays(1)
        val snapshot = snapshotOf(
            mapOf(1L to listOf(study("s1", date = tomorrow, startHm = "09:30", endHm = "11:00")))
        )
        val customSettings = EveningPreviewSettings(
            enabled = true,
            sleepMinutes = 7 * 60 + 30,      // 7.5 h
            morningPrepMinutes = 45,          // 45 min
            windDownMinutes = 90,             // 1.5 h
            cutoffMinutesOfDay = 23 * 60      // 23:00
        )
        // 09:30 - 45m = 08:45; - 7h30m = 01:15 bedtime; - 1h30m = 23:45 > 23:00 cutoff -> 23:00 without bedtime.
        val now = ZonedDateTime.of(2026, 12, 18, 12, 0, 0, 0, zone)
        val lateWithCustom = ScheduleNotificationPlanner.planEveningSleepPreview(snapshot, customSettings, now)
        assertEquals(ZonedDateTime.of(2026, 12, 18, 23, 0, 0, 0, zone), lateWithCustom?.triggerAt)
        assertNull(lateWithCustom?.bedtime)

        // With 8:00 start: 08:00 - 45m = 07:15; - 7h30m = 23:45 bedtime; - 1h30m = 22:15 <= 23:00 -> 22:15 with bedtime 23:45.
        val earlySnapshot = snapshotOf(
            mapOf(1L to listOf(study("s2", date = tomorrow, startHm = "08:00", endHm = "09:30")))
        )
        val earlyWithCustom = ScheduleNotificationPlanner.planEveningSleepPreview(earlySnapshot, customSettings, now)
        assertEquals(ZonedDateTime.of(2026, 12, 18, 22, 15, 0, 0, zone), earlyWithCustom?.triggerAt)
        assertEquals(LocalTime.of(23, 45), earlyWithCustom?.bedtime)

        // Disabled returns null.
        assertNull(
            ScheduleNotificationPlanner.planEveningSleepPreview(
                earlySnapshot,
                customSettings.copy(enabled = false),
                now
            )
        )

        // Trigger already in the past returns null.
        val afterTrigger = ZonedDateTime.of(2026, 12, 18, 22, 16, 0, 0, zone)
        assertNull(ScheduleNotificationPlanner.planEveningSleepPreview(earlySnapshot, customSettings, afterTrigger))
    }

    @Test
    fun `resolveDueEveningSleepPreview rejects past-midnight, too-early, and already-notified alarms`() {
        val tomorrow = today.plusDays(1)
        val snapshot = snapshotOf(
            mapOf(1L to listOf(study("s1", date = tomorrow, startHm = "08:30", endHm = "10:00")))
        )
        val settings = EveningPreviewSettings()

        // Due right at 21:30 -> allowed.
        val dueNow = ZonedDateTime.of(2026, 12, 18, 21, 30, 0, 0, zone)
        assertEquals(
            tomorrow,
            ScheduleNotificationPlanner.resolveDueEveningSleepPreview(snapshot, settings, tomorrow, dueNow)?.targetDate
        )

        // Already notified for tomorrow -> suppressed (no duplicate), and planner won't re-arm.
        assertNull(
            ScheduleNotificationPlanner.resolveDueEveningSleepPreview(
                snapshot, settings, tomorrow, dueNow, lastNotifiedDate = tomorrow.toString()
            )
        )
        assertNull(
            ScheduleNotificationPlanner.planEveningSleepPreview(
                snapshot, settings, ZonedDateTime.of(2026, 12, 18, 21, 29, 0, 0, zone), lastNotifiedDate = tomorrow.toString()
            )
        )

        // Stale alarm delayed past midnight into tomorrow morning -> rejected.
        val nextMorning = ZonedDateTime.of(2026, 12, 19, 0, 5, 0, 0, zone)
        assertNull(
            ScheduleNotificationPlanner.resolveDueEveningSleepPreview(snapshot, settings, tomorrow, nextMorning)
        )

        // Alarm waking up too early (e.g. schedule pushed trigger from 21:00 to 21:30) -> rejected.
        val tooEarly = ZonedDateTime.of(2026, 12, 18, 21, 0, 0, 0, zone)
        assertNull(
            ScheduleNotificationPlanner.resolveDueEveningSleepPreview(snapshot, settings, tomorrow, tooEarly)
        )
    }

    @Test
    fun `formatHours preserves quarter-hour values without rounding drift`() {
        assertEquals("8", EveningPreviewSettings.formatHours(480))
        assertEquals("7.5", EveningPreviewSettings.formatHours(450))
        assertEquals("7.25", EveningPreviewSettings.formatHours(435))
        assertEquals(
            435,
            EveningPreviewSettings.parseHoursToMinutes(
                EveningPreviewSettings.formatHours(435),
                EveningPreviewSettings.MIN_SLEEP_MINUTES,
                EveningPreviewSettings.MAX_SLEEP_MINUTES
            )
        )
    }

    @Test
    fun `overlapping shorter work booking does not shrink previous end time for break detection`() {
        val snapshot = snapshotOf(
            mapOf(
                0L to listOf(
                    work("w1", date = today, startHm = "14:00", endHm = "17:00"),
                    work("w2", date = today, startHm = "14:30", endHm = "15:00"),
                    work("w3", date = today, startHm = "17:30", endHm = "18:30")
                )
            )
        )
        val now = ZonedDateTime.of(2026, 12, 18, 12, 0, 0, 0, zone)
        val reminders = ScheduleNotificationPlanner.planWorkDepartures(snapshot, WorkDepartureSettings(), now)

        // w3 starts 30 min after w1 ends (17:00), so no second departure reminder should fire.
        assertEquals(listOf("w1"), reminders.map { it.eventId })
    }

    @Test
    fun `resolveDueWorkDeparture rejects past-start and already-notified alarms and nextWorkDeparture skips notified key`() {
        val snapshot = snapshotOf(
            mapOf(
                0L to listOf(
                    work("w1", date = today, startHm = "14:00", endHm = "15:00"),
                    work("w2", date = today, startHm = "17:00", endHm = "18:00")
                )
            )
        )
        val settings = WorkDepartureSettings(enabled = true, leadMinutes = 20)
        val dueNow = ZonedDateTime.of(2026, 12, 18, 13, 40, 0, 0, zone)
        val expectedStart = "2026-12-18T14:00"
        val key = ScheduleNotificationPlanner.workDepartureKey("w1", expectedStart)

        // Before start and not yet notified -> allowed (even when expectedStart has :00 seconds).
        assertEquals(
            "w1",
            ScheduleNotificationPlanner.resolveDueWorkDeparture(snapshot, "w1", "2026-12-18T14:00:00", dueNow)?.id
        )

        // Already notified -> rejected, and nextWorkDeparture advances to w2 instead of re-arming w1.
        assertNull(
            ScheduleNotificationPlanner.resolveDueWorkDeparture(snapshot, "w1", expectedStart, dueNow, lastNotifiedKey = key)
        )
        val slightlyEarly = ZonedDateTime.of(2026, 12, 18, 13, 39, 30, 0, zone)
        assertEquals(
            "w2",
            ScheduleNotificationPlanner.nextWorkDeparture(snapshot, settings, slightlyEarly, lastNotifiedKey = key)?.eventId
        )

        // Delayed past booking start (Doze) -> rejected.
        val afterStart = ZonedDateTime.of(2026, 12, 18, 14, 5, 0, 0, zone)
        assertNull(
            ScheduleNotificationPlanner.resolveDueWorkDeparture(snapshot, "w1", expectedStart, afterStart)
        )
    }

    @Test
    fun `resolveWidgetEveningBedtime returns bedtime after today finishes even when evening notifications are disabled`() {
        val tomorrow = today.plusDays(1)
        val snapshot = snapshotOf(
            mapOf(
                0L to listOf(work("w-today", date = today, startHm = "16:00", endHm = "17:00")),
                1L to listOf(study("s-tomorrow", date = tomorrow, startHm = "08:30", endHm = "10:00"))
            )
        )
        val now = ZonedDateTime.of(2026, 12, 18, 19, 30, 0, 0, zone)

        val bedtime = ScheduleNotificationPlanner.resolveWidgetEveningBedtime(
            snapshot = snapshot,
            settings = EveningPreviewSettings(enabled = false),
            now = now
        )

        assertEquals(LocalTime.of(23, 30), bedtime)
    }

    @Test
    fun `resolveWidgetEveningBedtime hides while today still has active upcoming or ongoing events and ignores canceled today events`() {
        val tomorrow = today.plusDays(1)
        val snapshotWithUpcoming = snapshotOf(
            mapOf(
                0L to listOf(work("w-today", date = today, startHm = "18:00", endHm = "19:00")),
                1L to listOf(study("s-tomorrow", date = tomorrow, startHm = "08:30", endHm = "10:00"))
            )
        )
        val settings = EveningPreviewSettings(enabled = false)

        // Before today's event starts -> hidden
        assertNull(
            ScheduleNotificationPlanner.resolveWidgetEveningBedtime(
                snapshotWithUpcoming,
                settings,
                ZonedDateTime.of(2026, 12, 18, 17, 30, 0, 0, zone)
            )
        )
        // While today's event is ongoing -> hidden
        assertNull(
            ScheduleNotificationPlanner.resolveWidgetEveningBedtime(
                snapshotWithUpcoming,
                settings,
                ZonedDateTime.of(2026, 12, 18, 18, 30, 0, 0, zone)
            )
        )
        // Right when today's event ends -> visible
        assertEquals(
            LocalTime.of(23, 30),
            ScheduleNotificationPlanner.resolveWidgetEveningBedtime(
                snapshotWithUpcoming,
                settings,
                ZonedDateTime.of(2026, 12, 18, 19, 0, 0, 0, zone)
            )
        )

        // Remaining today event is canceled -> treated as finished, bedtime visible
        val snapshotWithCanceledToday = snapshotOf(
            mapOf(
                0L to listOf(
                    work(
                        "w-canceled",
                        date = today,
                        startHm = "20:00",
                        endHm = "21:00",
                        statusCode = ScheduleEvent.STATUS_CANCELED_CLIENT
                    )
                ),
                1L to listOf(study("s-tomorrow", date = tomorrow, startHm = "08:30", endHm = "10:00"))
            )
        )
        assertEquals(
            LocalTime.of(23, 30),
            ScheduleNotificationPlanner.resolveWidgetEveningBedtime(
                snapshotWithCanceledToday,
                settings,
                ZonedDateTime.of(2026, 12, 18, 19, 0, 0, 0, zone)
            )
        )
    }

    @Test
    fun `resolveWidgetEveningBedtime hides when tomorrow is empty, past cutoff, or bedtime has already passed`() {
        val tomorrow = today.plusDays(1)
        val dayAfterTomorrow = today.plusDays(2)
        val settings = EveningPreviewSettings(enabled = false)
        val evening = ZonedDateTime.of(2026, 12, 18, 20, 0, 0, 0, zone)

        // Tomorrow empty (even if day after tomorrow has an early event) -> hidden
        val emptyTomorrow = snapshotOf(
            mapOf(2L to listOf(study("s-later", date = dayAfterTomorrow, startHm = "08:00", endHm = "09:30")))
        )
        assertNull(ScheduleNotificationPlanner.resolveWidgetEveningBedtime(emptyTomorrow, settings, evening))

        // Tomorrow only canceled -> hidden
        val canceledTomorrow = snapshotOf(
            mapOf(
                1L to listOf(
                    work("w-c", date = tomorrow, startHm = "08:00", endHm = "09:00", statusCode = ScheduleEvent.STATUS_CANCELED_SALON)
                )
            )
        )
        assertNull(ScheduleNotificationPlanner.resolveWidgetEveningBedtime(canceledTomorrow, settings, evening))

        // 09:00 start -> floating trigger 22:00 == cutoff, bedtime 00:00 -> visible at 22:30
        val exactCutoff = snapshotOf(
            mapOf(1L to listOf(study("s-exact", date = tomorrow, startHm = "09:00", endHm = "10:30")))
        )
        assertEquals(
            LocalTime.of(0, 0),
            ScheduleNotificationPlanner.resolveWidgetEveningBedtime(
                exactCutoff,
                settings,
                ZonedDateTime.of(2026, 12, 18, 22, 30, 0, 0, zone)
            )
        )

        // 09:01 start -> floating trigger 22:01 > cutoff -> hidden
        val pastCutoff = snapshotOf(
            mapOf(1L to listOf(study("s-late", date = tomorrow, startHm = "09:01", endHm = "10:30")))
        )
        assertNull(ScheduleNotificationPlanner.resolveWidgetEveningBedtime(pastCutoff, settings, evening))

        // 08:30 start -> bedtime 23:30: still visible at 23:30, hidden at 23:31
        val earlyTomorrow = snapshotOf(
            mapOf(1L to listOf(study("s-early", date = tomorrow, startHm = "08:30", endHm = "10:00")))
        )
        assertEquals(
            LocalTime.of(23, 30),
            ScheduleNotificationPlanner.resolveWidgetEveningBedtime(
                earlyTomorrow,
                settings,
                ZonedDateTime.of(2026, 12, 18, 23, 30, 0, 0, zone)
            )
        )
        assertNull(
            ScheduleNotificationPlanner.resolveWidgetEveningBedtime(
                earlyTomorrow,
                settings,
                ZonedDateTime.of(2026, 12, 18, 23, 31, 0, 0, zone)
            )
        )
    }

    @Test
    fun `resolveWidgetEveningBedtime applies custom sleep settings and supports legacy snapshot layout`() {
        val tomorrow = today.plusDays(1)
        val customSettings = EveningPreviewSettings(
            enabled = false,
            sleepMinutes = 7 * 60 + 30,
            morningPrepMinutes = 45,
            windDownMinutes = 90,
            cutoffMinutesOfDay = 23 * 60
        )
        val legacySnapshot = WidgetSnapshot(
            date = today.toString(),
            events = listOf(work("w-done", date = today, startHm = "12:00", endHm = "13:00")),
            tomorrow = listOf(study("s-early", date = tomorrow, startHm = "08:00", endHm = "09:30")),
            week = emptyList()
        )
        // 08:00 - 45m = 07:15; - 7h30m = 23:45 bedtime; - 1h30m = 22:15 <= 23:00 cutoff -> 23:45
        val now = ZonedDateTime.of(2026, 12, 18, 21, 0, 0, 0, zone)

        assertEquals(
            LocalTime.of(23, 45),
            ScheduleNotificationPlanner.resolveWidgetEveningBedtime(legacySnapshot, customSettings, now)
        )
    }

    @Test
    fun `plans exam reminders only for upcoming active exams with configured lead time and room`() {
        val tomorrow = today.plusDays(1)
        val snapshot = snapshotOf(
            mapOf(
                0L to listOf(
                    study("lesson-1", date = today, startHm = "10:00", endHm = "11:30", title = "CS101", isExam = false),
                    work("work-1", date = today, startHm = "11:00", endHm = "12:00"),
                    ScheduleEvent(
                        id = "exam-past",
                        kind = ScheduleEvent.KIND_STUDY,
                        title = "MATH101 Calculus",
                        start = "${today}T12:30",
                        end = "${today}T14:00",
                        location = "B101",
                        isExam = true
                    ),
                    ScheduleEvent(
                        id = "exam-canceled",
                        kind = ScheduleEvent.KIND_STUDY,
                        title = "PHYS101",
                        start = "${today}T15:00",
                        end = "${today}T16:30",
                        location = "Lab 1",
                        statusCode = ScheduleEvent.STATUS_CANCELED_CLIENT,
                        isExam = true
                    ),
                    ScheduleEvent(
                        id = "exam-1",
                        kind = ScheduleEvent.KIND_STUDY,
                        title = "CS201 Algorithms",
                        start = "${today}T14:00",
                        end = "${today}T16:00",
                        location = "CR120",
                        isExam = true
                    )
                ),
                1L to listOf(
                    ScheduleEvent(
                        id = "exam-2",
                        kind = ScheduleEvent.KIND_STUDY,
                        title = "ENG102",
                        start = "${tomorrow}T09:30",
                        end = "${tomorrow}T11:00",
                        location = null,
                        isExam = true
                    )
                )
            )
        )
        val now = ZonedDateTime.of(2026, 12, 18, 12, 0, 0, 0, zone)

        val reminders = ScheduleNotificationPlanner.planExamReminders(
            snapshot = snapshot,
            settings = ExamReminderSettings(enabled = true, leadMinutes = 60),
            now = now
        )

        assertEquals(listOf("exam-1", "exam-2"), reminders.map { it.eventId })
        assertEquals("CS201 Algorithms", reminders[0].title)
        assertEquals("CR120", reminders[0].room)
        assertEquals(ZonedDateTime.of(2026, 12, 18, 13, 0, 0, 0, zone), reminders[0].triggerAt)
        assertEquals(60, reminders[0].leadMinutes)
        assertEquals("exam-1|2026-12-18|14:00", reminders[0].dedupKey)
        assertEquals(ZonedDateTime.of(2026, 12, 19, 8, 30, 0, 0, zone), reminders[1].triggerAt)
        assertEquals("exam-2|2026-12-19|09:30", reminders[1].dedupKey)

        // Disabled returns empty and clamps leadMinutes into 15..180.
        assertTrue(
            ScheduleNotificationPlanner.planExamReminders(
                snapshot = snapshot,
                settings = ExamReminderSettings(enabled = false, leadMinutes = 60),
                now = now
            ).isEmpty()
        )
        assertEquals(15, ExamReminderSettings.clampLeadMinutes(5))
        assertEquals(180, ExamReminderSettings.clampLeadMinutes(300))
    }

    @Test
    fun `exam reminder deduplicates by examId-date-start and re-arms when exam is rescheduled`() {
        val examOriginal = ScheduleEvent(
            id = "exam-1",
            kind = ScheduleEvent.KIND_STUDY,
            title = "CS201 Algorithms",
            start = "${today}T14:00",
            end = "${today}T16:00",
            location = "CR120",
            isExam = true
        )
        val examSecond = ScheduleEvent(
            id = "exam-2",
            kind = ScheduleEvent.KIND_STUDY,
            title = "MATH201",
            start = "${today}T17:00",
            end = "${today}T19:00",
            location = "B204",
            isExam = true
        )
        val now = ZonedDateTime.of(2026, 12, 18, 12, 0, 0, 0, zone)
        val settings = ExamReminderSettings(enabled = true, leadMinutes = 60)

        val originalSnapshot = snapshotOf(mapOf(0L to listOf(examOriginal, examSecond)))
        val alreadyNotified = setOf("exam-1|2026-12-18|14:00")

        // Original exam-1 already notified -> nextExamReminder skips it and picks exam-2.
        val nextAfterFirst = ScheduleNotificationPlanner.nextExamReminder(
            snapshot = originalSnapshot,
            settings = settings,
            now = now,
            notifiedKeys = alreadyNotified
        )
        assertEquals("exam-2", nextAfterFirst?.eventId)

        // Rescheduling exam-1 from 14:00 to 15:30 produces a new dedup key and re-arms it.
        val rescheduledExam = examOriginal.copy(start = "${today}T15:30", end = "${today}T17:30")
        val rescheduledSnapshot = snapshotOf(mapOf(0L to listOf(rescheduledExam, examSecond)))
        val nextAfterReschedule = ScheduleNotificationPlanner.nextExamReminder(
            snapshot = rescheduledSnapshot,
            settings = settings,
            now = now,
            notifiedKeys = alreadyNotified
        )
        assertEquals("exam-1", nextAfterReschedule?.eventId)
        assertEquals("exam-1|2026-12-18|15:30", nextAfterReschedule?.dedupKey)
        assertEquals(ZonedDateTime.of(2026, 12, 18, 14, 30, 0, 0, zone), nextAfterReschedule?.triggerAt)
    }

    @Test
    fun `resolveDueExamReminder validates active, unrescheduled, not-yet-started, and unnotified exam`() {
        val activeExam = ScheduleEvent(
            id = "exam-1",
            kind = ScheduleEvent.KIND_STUDY,
            title = "CS201 Algorithms",
            start = "${today}T14:00",
            end = "${today}T16:00",
            location = "CR120",
            isExam = true
        )
        val snapshot = snapshotOf(mapOf(0L to listOf(activeExam)))
        val beforeStart = ZonedDateTime.of(2026, 12, 18, 13, 0, 0, 0, zone)
        val atStart = ZonedDateTime.of(2026, 12, 18, 14, 0, 0, 0, zone)

        assertEquals(
            activeExam,
            ScheduleNotificationPlanner.resolveDueExamReminder(
                snapshot = snapshot,
                eventId = "exam-1",
                expectedStart = "${today}T14:00",
                now = beforeStart,
                notifiedKeys = emptySet()
            )
        )
        // Already notified -> null
        assertNull(
            ScheduleNotificationPlanner.resolveDueExamReminder(
                snapshot = snapshot,
                eventId = "exam-1",
                expectedStart = "${today}T14:00",
                now = beforeStart,
                notifiedKeys = setOf("exam-1|2026-12-18|14:00")
            )
        )
        // Rescheduled -> null
        assertNull(
            ScheduleNotificationPlanner.resolveDueExamReminder(
                snapshot = snapshot,
                eventId = "exam-1",
                expectedStart = "${today}T15:00",
                now = beforeStart,
                notifiedKeys = emptySet()
            )
        )
        // Already started -> null
        assertNull(
            ScheduleNotificationPlanner.resolveDueExamReminder(
                snapshot = snapshot,
                eventId = "exam-1",
                expectedStart = "${today}T14:00",
                now = atStart,
                notifiedKeys = emptySet()
            )
        )
        // Missing -> null
        assertNull(
            ScheduleNotificationPlanner.resolveDueExamReminder(
                snapshot = snapshot,
                eventId = "exam-deleted",
                expectedStart = "${today}T14:00",
                now = beforeStart,
                notifiedKeys = emptySet()
            )
        )
    }

    @Test
    fun `resolveDueExamReminders returns all simultaneous active exams due at now without dropping any`() {
        val examA = ScheduleEvent(
            id = "exam-a",
            kind = ScheduleEvent.KIND_STUDY,
            title = "CS201 Algorithms",
            start = "${today}T14:00",
            end = "${today}T16:00",
            location = "CR120",
            isExam = true
        )
        val examB = ScheduleEvent(
            id = "exam-b",
            kind = ScheduleEvent.KIND_STUDY,
            title = "MATH201 Linear Algebra",
            start = "${today}T14:00",
            end = "${today}T16:00",
            location = "B204",
            isExam = true
        )
        val canceledSimultaneous = ScheduleEvent(
            id = "exam-canceled",
            kind = ScheduleEvent.KIND_STUDY,
            title = "PHYS101",
            start = "${today}T14:00",
            end = "${today}T16:00",
            statusCode = ScheduleEvent.STATUS_CANCELED_CLIENT,
            isExam = true
        )
        val laterExam = ScheduleEvent(
            id = "exam-later",
            kind = ScheduleEvent.KIND_STUDY,
            title = "ENG102",
            start = "${today}T17:00",
            end = "${today}T19:00",
            location = "A101",
            isExam = true
        )
        val snapshot = snapshotOf(
            mapOf(0L to listOf(examB, canceledSimultaneous, examA, laterExam))
        )
        val settings = ExamReminderSettings(enabled = true, leadMinutes = 60)
        val triggerNow = ZonedDateTime.of(2026, 12, 18, 13, 0, 0, 0, zone)

        val due = ScheduleNotificationPlanner.resolveDueExamReminders(
            snapshot = snapshot,
            settings = settings,
            now = triggerNow,
            notifiedKeys = emptySet()
        )

        assertEquals(listOf("exam-a", "exam-b"), due.map { it.eventId })
        assertEquals(listOf("CR120", "B204"), due.map { it.room })
        assertEquals(listOf(60, 60), due.map { it.leadMinutes })

        // Recording exam-a as notified leaves only exam-b due; recording both leaves none due.
        val afterFirstNotified = ScheduleNotificationPlanner.resolveDueExamReminders(
            snapshot = snapshot,
            settings = settings,
            now = triggerNow,
            notifiedKeys = setOf(due[0].dedupKey)
        )
        assertEquals(listOf("exam-b"), afterFirstNotified.map { it.eventId })

        assertTrue(
            ScheduleNotificationPlanner.resolveDueExamReminders(
                snapshot = snapshot,
                settings = settings,
                now = triggerNow,
                notifiedKeys = due.map { it.dedupKey }.toSet()
            ).isEmpty()
        )

        // After exams have started (14:00) or when disabled -> empty.
        assertTrue(
            ScheduleNotificationPlanner.resolveDueExamReminders(
                snapshot = snapshot,
                settings = settings,
                now = ZonedDateTime.of(2026, 12, 18, 14, 0, 0, 0, zone),
                notifiedKeys = emptySet()
            ).isEmpty()
        )
        assertTrue(
            ScheduleNotificationPlanner.resolveDueExamReminders(
                snapshot = snapshot,
                settings = settings.copy(enabled = false),
                now = triggerNow,
                notifiedKeys = emptySet()
            ).isEmpty()
        )
    }
}
