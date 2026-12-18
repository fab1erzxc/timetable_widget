package com.makar1.timetable.notifications

import com.makar1.timetable.data.EveningSleepPreview
import com.makar1.timetable.data.ScheduleEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class AndroidEveningPreviewNotifierTest {

    private val zone = ZoneId.of("Europe/Bucharest")
    private val tomorrow = LocalDate.of(2026, 12, 19)

    @Test
    fun `formatNotification includes bedtime advice when bedtime is present`() {
        val first = ScheduleEvent(
            id = "s1",
            kind = ScheduleEvent.KIND_STUDY,
            title = "CS101",
            start = "2026-12-19T08:30",
            end = "2026-12-19T10:00"
        )
        val second = ScheduleEvent(
            id = "w1",
            kind = ScheduleEvent.KIND_WORK,
            title = "Стрижка",
            client = "Саша",
            start = "2026-12-19T15:00",
            end = "2026-12-19T16:00"
        )
        val preview = EveningSleepPreview(
            targetDate = tomorrow,
            triggerAt = ZonedDateTime.of(2026, 12, 18, 21, 30, 0, 0, zone),
            firstEvent = first,
            events = listOf(first, second),
            bedtime = LocalTime.of(23, 30)
        )

        val (title, body) = AndroidEveningPreviewNotifier.formatNotification(preview)

        assertEquals("Завтра · лечь до 23:30", title)
        assertEquals("Завтра 2 события, первое — CS101 в 08:30. Лечь до 23:30", body)

        val expanded = AndroidEveningPreviewNotifier.formatExpandedBody(preview, body)
        assertTrue(expanded.contains("08:30 · CS101"))
        assertTrue(expanded.contains("15:00 · Стрижка (Саша)"))
    }

    @Test
    fun `formatNotification omits sleep advice when bedtime is null (cutoff preview)`() {
        val work = ScheduleEvent(
            id = "w1",
            kind = ScheduleEvent.KIND_WORK,
            title = "Маникюр",
            client = "Аня",
            start = "2026-12-19T14:00",
            end = "2026-12-19T15:00"
        )
        val preview = EveningSleepPreview(
            targetDate = tomorrow,
            triggerAt = ZonedDateTime.of(2026, 12, 18, 22, 0, 0, 0, zone),
            firstEvent = work,
            events = listOf(work),
            bedtime = null
        )

        val (title, body) = AndroidEveningPreviewNotifier.formatNotification(preview)

        assertEquals("План на завтра", title)
        assertEquals("Завтра 1 событие, первое — Маникюр (Аня) в 14:00", body)
        assertFalse(title.contains("лечь", ignoreCase = true))
        assertFalse(body.contains("лечь", ignoreCase = true))
        assertFalse(body.contains("отбой", ignoreCase = true))
    }

    @Test
    fun `formatEventCount handles Russian pluralization`() {
        assertEquals("1 событие", AndroidEveningPreviewNotifier.formatEventCount(1))
        assertEquals("2 события", AndroidEveningPreviewNotifier.formatEventCount(2))
        assertEquals("5 событий", AndroidEveningPreviewNotifier.formatEventCount(5))
        assertEquals("11 событий", AndroidEveningPreviewNotifier.formatEventCount(11))
        assertEquals("21 событие", AndroidEveningPreviewNotifier.formatEventCount(21))
    }
}
