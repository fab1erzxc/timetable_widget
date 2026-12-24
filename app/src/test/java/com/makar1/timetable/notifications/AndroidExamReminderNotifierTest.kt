package com.makar1.timetable.notifications

import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidExamReminderNotifierTest {

    @Test
    fun `formatNotification renders lead time, start time, course title, and room`() {
        val (title, body) = AndroidExamReminderNotifier.formatNotification(
            title = "CS201 Algorithms",
            room = "CR120",
            start = "2026-12-18T14:00",
            leadMinutes = 60
        )

        assertEquals("Скоро экзамен", title)
        assertEquals("Через 60 мин (14:00) · CS201 Algorithms · Ауд. CR120", body)
    }

    @Test
    fun `formatNotification omits blank room and avoids duplicating room prefix`() {
        val (_, withoutRoom) = AndroidExamReminderNotifier.formatNotification(
            title = "MATH201",
            room = "  ",
            start = "2026-12-18T09:30",
            leadMinutes = 30
        )
        assertEquals("Через 30 мин (09:30) · MATH201", withoutRoom)

        val (_, prefixedRoom) = AndroidExamReminderNotifier.formatNotification(
            title = "PHYS101",
            room = "Ауд. B105",
            start = "2026-12-18T11:00",
            leadMinutes = 45
        )
        assertEquals("Через 45 мин (11:00) · PHYS101 · Ауд. B105", prefixedRoom)
    }
}
