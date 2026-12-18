package com.makar1.timetable.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class WorkBookingDiffDetectorTest {

    private val today = LocalDate.of(2026, 12, 18)
    private val now = LocalDateTime.of(2026, 12, 18, 12, 0)

    private fun workEvent(
        orderId: String,
        date: LocalDate = today,
        startHm: String = "14:00",
        endHm: String = "15:00",
        title: String = "Стрижка",
        client: String? = "Саша",
        statusCode: Int? = 10,
        statusText: String? = "Ожидается",
        withSourceOrderId: Boolean = true
    ): ScheduleEvent = ScheduleEvent(
        id = "work-$orderId-$date-$startHm",
        kind = ScheduleEvent.KIND_WORK,
        title = title,
        client = client,
        start = "${date}T$startHm",
        end = "${date}T$endHm",
        statusCode = statusCode,
        statusText = statusText,
        sourceOrderId = if (withSourceOrderId) orderId else null
    )

    private fun snapshotOf(
        anchor: LocalDate = today,
        eventsByOffset: Map<Long, List<ScheduleEvent>> = emptyMap()
    ): WidgetSnapshot {
        val week = (0L..6L).map { offset ->
            val date = anchor.plusDays(offset)
            DayEvents(date = date.toString(), events = eventsByOffset[offset].orEmpty())
        }
        return WidgetSnapshot(
            date = anchor.toString(),
            events = week[0].events,
            tomorrow = week[1].events,
            week = week,
            sonlineOk = true
        )
    }

    @Test
    fun `detects added upcoming non-canceled booking across 7-day window and ignores study or already-canceled`() {
        val day5 = today.plusDays(5)
        val prevSnapshot = snapshotOf(
            eventsByOffset = mapOf(
                0L to listOf(workEvent(orderId = "101", startHm = "14:00", endHm = "15:00"))
            )
        )
        val previous = WorkBookingDiffDetector.extractUpcomingEntries(prevSnapshot, now)

        val currentSnapshot = snapshotOf(
            eventsByOffset = mapOf(
                0L to listOf(
                    workEvent(orderId = "101", startHm = "14:00", endHm = "15:00"),
                    ScheduleEvent(
                        id = "study-1",
                        kind = ScheduleEvent.KIND_STUDY,
                        title = "CS101",
                        start = "${today}T16:00",
                        end = "${today}T17:30"
                    ),
                    workEvent(
                        orderId = "102",
                        startHm = "17:00",
                        endHm = "18:00",
                        statusCode = ScheduleEvent.STATUS_CANCELED_CLIENT
                    )
                ),
                5L to listOf(
                    workEvent(
                        orderId = "103",
                        date = day5,
                        startHm = "11:00",
                        endHm = "12:00",
                        title = "Окрашивание",
                        client = "Аня"
                    )
                )
            )
        )

        val changes = WorkBookingDiffDetector.diff(previous, currentSnapshot, now)

        assertEquals(1, changes.size)
        val added = changes.single() as WorkBookingChange.Added
        assertEquals("103", added.booking.orderId)
        assertEquals("Окрашивание", added.booking.title)
        assertEquals("Аня", added.booking.client)
        assertEquals("${day5}T11:00", added.booking.start)
    }

    @Test
    fun `detects reschedule by stable orderId even when date and time both change`() {
        val tomorrow = today.plusDays(1)
        val prevSnapshot = snapshotOf(
            eventsByOffset = mapOf(
                0L to listOf(workEvent(orderId = "201", date = today, startHm = "15:00", endHm = "16:00"))
            )
        )
        val previous = WorkBookingDiffDetector.extractUpcomingEntries(prevSnapshot, now)

        val currentSnapshot = snapshotOf(
            eventsByOffset = mapOf(
                1L to listOf(workEvent(orderId = "201", date = tomorrow, startHm = "10:30", endHm = "11:30"))
            )
        )

        val changes = WorkBookingDiffDetector.diff(previous, currentSnapshot, now)

        assertEquals(1, changes.size)
        val rescheduled = changes.single() as WorkBookingChange.Rescheduled
        assertEquals("201", rescheduled.current.orderId)
        assertEquals("${today}T15:00", rescheduled.previous.start)
        assertEquals("${tomorrow}T10:30", rescheduled.current.start)
        assertEquals("${tomorrow}T11:30", rescheduled.current.end)
    }

    @Test
    fun `detects cancellation for both status 25 and 30 and does not repeat once already canceled`() {
        val prevSnapshot = snapshotOf(
            eventsByOffset = mapOf(
                0L to listOf(
                    workEvent(orderId = "301", startHm = "14:00", endHm = "15:00"),
                    workEvent(orderId = "302", startHm = "16:00", endHm = "17:00")
                )
            )
        )
        val previous = WorkBookingDiffDetector.extractUpcomingEntries(prevSnapshot, now)

        val canceledSnapshot = snapshotOf(
            eventsByOffset = mapOf(
                0L to listOf(
                    workEvent(
                        orderId = "301",
                        startHm = "14:00",
                        endHm = "15:00",
                        statusCode = ScheduleEvent.STATUS_CANCELED_CLIENT
                    ),
                    workEvent(
                        orderId = "302",
                        startHm = "16:00",
                        endHm = "17:00",
                        statusCode = ScheduleEvent.STATUS_CANCELED_SALON
                    )
                )
            )
        )

        val changes = WorkBookingDiffDetector.diff(previous, canceledSnapshot, now)
        assertEquals(2, changes.size)
        assertTrue(changes.all { it is WorkBookingChange.Canceled })
        assertEquals(listOf("301", "302"), changes.map { (it as WorkBookingChange.Canceled).booking.orderId })

        // Subsequent sync with the same canceled bookings emits nothing.
        val nextBaseline = WorkBookingDiffDetector.extractUpcomingEntries(canceledSnapshot, now)
        assertTrue(WorkBookingDiffDetector.diff(nextBaseline, canceledSnapshot, now).isEmpty())
    }

    @Test
    fun `detects disappearance of upcoming booking within 7-day window as canceled`() {
        val day2 = today.plusDays(2)
        val prevSnapshot = snapshotOf(
            eventsByOffset = mapOf(
                2L to listOf(workEvent(orderId = "401", date = day2, startHm = "13:00", endHm = "14:00"))
            )
        )
        val previous = WorkBookingDiffDetector.extractUpcomingEntries(prevSnapshot, now)

        val currentSnapshot = snapshotOf(eventsByOffset = emptyMap())

        val changes = WorkBookingDiffDetector.diff(previous, currentSnapshot, now)
        assertEquals(1, changes.size)
        val canceled = changes.single() as WorkBookingChange.Canceled
        assertEquals("401", canceled.booking.orderId)
    }

    @Test
    fun `ignores past bookings and non-schedule status changes`() {
        val prevSnapshot = snapshotOf(
            eventsByOffset = mapOf(
                0L to listOf(
                    workEvent(orderId = "501", startHm = "10:00", endHm = "11:00", statusCode = 10),
                    workEvent(orderId = "502", startHm = "14:00", endHm = "15:00", statusCode = 10, statusText = "Ожидается")
                )
            )
        )
        // Baseline captured at 09:00 so 10:00 was upcoming then.
        val previous = WorkBookingDiffDetector.extractUpcomingEntries(
            prevSnapshot,
            LocalDateTime.of(2026, 12, 18, 9, 0)
        )

        // Now it's 12:00: 10:00 booking disappeared/canceled (past -> ignore), 14:00 changed status to 15 (arrived -> ignore),
        // and a new past booking 11:00 appeared (past -> ignore).
        val currentSnapshot = snapshotOf(
            eventsByOffset = mapOf(
                0L to listOf(
                    workEvent(orderId = "503", startHm = "11:00", endHm = "11:30", statusCode = 10),
                    workEvent(orderId = "502", startHm = "14:00", endHm = "15:00", statusCode = 15, statusText = "Пришёл")
                )
            )
        )

        val changes = WorkBookingDiffDetector.diff(previous, currentSnapshot, now)
        assertTrue(changes.isEmpty())
    }

    @Test
    fun `falls back to extracting orderId from legacy work id when sourceOrderId is null`() {
        val prevSnapshot = snapshotOf(
            eventsByOffset = mapOf(
                0L to listOf(
                    workEvent(
                        orderId = "601",
                        startHm = "14:00",
                        endHm = "15:00",
                        withSourceOrderId = false
                    )
                )
            )
        )
        val previous = WorkBookingDiffDetector.extractUpcomingEntries(prevSnapshot, now)

        val currentSnapshot = snapshotOf(
            eventsByOffset = mapOf(
                0L to listOf(
                    workEvent(
                        orderId = "601",
                        startHm = "16:00",
                        endHm = "17:00",
                        withSourceOrderId = true
                    )
                )
            )
        )

        val changes = WorkBookingDiffDetector.diff(previous, currentSnapshot, now)
        assertEquals(1, changes.size)
        val rescheduled = changes.single() as WorkBookingChange.Rescheduled
        assertEquals("601", rescheduled.current.orderId)
    }
}
