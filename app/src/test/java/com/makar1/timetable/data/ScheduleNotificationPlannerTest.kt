package com.makar1.timetable.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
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
}
