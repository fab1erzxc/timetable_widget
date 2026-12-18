package com.makar1.timetable.notifications

import com.makar1.timetable.data.WorkBookingChange
import com.makar1.timetable.data.WorkBookingEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidWorkBookingNotifierTest {

    private fun entry(
        orderId: String = "1",
        title: String = "Стрижка",
        client: String? = "Саша",
        start: String = "2026-12-18T14:00",
        end: String = "2026-12-18T15:00"
    ) = WorkBookingEntry(
        orderId = orderId,
        title = title,
        client = client,
        start = start,
        end = end
    )

    @Test
    fun `formatSingle formats added, canceled, and rescheduled bookings clearly`() {
        val added = AndroidWorkBookingNotifier.formatSingle(
            WorkBookingChange.Added(entry())
        )
        assertEquals("Новая запись", added.first)
        assertEquals("18.12, 14:00–15:00 · Стрижка (Саша)", added.second)

        val canceled = AndroidWorkBookingNotifier.formatSingle(
            WorkBookingChange.Canceled(entry(client = null))
        )
        assertEquals("Запись отменена", canceled.first)
        assertEquals("18.12, 14:00–15:00 · Стрижка", canceled.second)

        val sameDayShift = AndroidWorkBookingNotifier.formatSingle(
            WorkBookingChange.Rescheduled(
                previous = entry(start = "2026-12-18T14:00", end = "2026-12-18T15:00"),
                current = entry(start = "2026-12-18T16:00", end = "2026-12-18T17:00")
            )
        )
        assertEquals("Запись перенесена", sameDayShift.first)
        assertEquals("Стрижка (Саша): 18.12 14:00 → 16:00", sameDayShift.second)

        val differentDayShift = AndroidWorkBookingNotifier.formatSingle(
            WorkBookingChange.Rescheduled(
                previous = entry(start = "2026-12-18T14:00", end = "2026-12-18T15:00"),
                current = entry(start = "2026-12-19T10:30", end = "2026-12-19T11:30")
            )
        )
        assertEquals("Стрижка (Саша): 18.12 14:00 → 19.12 10:30", differentDayShift.second)
    }

    @Test
    fun `formatSingle and formatCompactLine show end-time change when start time is unchanged`() {
        val change = WorkBookingChange.Rescheduled(
            previous = entry(start = "2026-12-18T14:00", end = "2026-12-18T15:00"),
            current = entry(start = "2026-12-18T14:00", end = "2026-12-18T16:00")
        )

        val single = AndroidWorkBookingNotifier.formatSingle(change)
        assertEquals("Стрижка (Саша): 18.12 14:00–15:00 → 14:00–16:00", single.second)

        val compact = AndroidWorkBookingNotifier.formatCompactLine(change)
        assertEquals("↻ 18.12 14:00–15:00 → 14:00–16:00 · Стрижка (Саша)", compact)
    }

    @Test
    fun `formatCompactLine formats grouped summary lines with change markers`() {
        assertEquals(
            "+ 18.12 14:00 · Стрижка (Саша)",
            AndroidWorkBookingNotifier.formatCompactLine(WorkBookingChange.Added(entry()))
        )
        assertEquals(
            "× 18.12 14:00 · Стрижка (Саша)",
            AndroidWorkBookingNotifier.formatCompactLine(WorkBookingChange.Canceled(entry()))
        )
    }
}
