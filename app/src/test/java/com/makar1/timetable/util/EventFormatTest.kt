package com.makar1.timetable.util

import com.makar1.timetable.data.ScheduleEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class EventFormatTest {

    @Test
    fun `formats uppercase Final course titles while keeping code`() {
        val (title1, code1) = EventFormat.splitStudyTitle("ELEE426 EMBEDDED SYSTEMS")
        assertEquals("Embedded Systems", title1)
        assertEquals("ELEE426", code1)

        val (title2, code2) = EventFormat.splitStudyTitle("PHYS122 PHYSICS-II")
        assertEquals("Physics-II", title2)
        assertEquals("PHYS122", code2)

        val (title3, code3) = EventFormat.splitStudyTitle("Математический анализ")
        assertEquals("Математический анализ", title3)
        assertNull(code3)
    }

    @Test
    fun `formats countdown for ongoing and upcoming events`() {
        val event = ScheduleEvent(
            id = "1",
            kind = ScheduleEvent.KIND_STUDY,
            title = "ELEE426 EMBEDDED SYSTEMS",
            start = "2026-12-03T10:10",
            end = "2026-12-03T11:40",
            location = "CR120"
        )

        assertEquals(
            "через 18 мин",
            EventFormat.countdown(event, LocalDateTime.parse("2026-12-03T09:52"))
        )
        assertEquals(
            "идёт · ещё 30 мин",
            EventFormat.countdown(event, LocalDateTime.parse("2026-12-03T11:10"))
        )
        assertEquals(
            "прошло",
            EventFormat.countdown(event, LocalDateTime.parse("2026-12-03T11:45"))
        )
    }

    @Test
    fun `computes day span ignoring canceled events when active exist`() {
        val events = listOf(
            ScheduleEvent("1", ScheduleEvent.KIND_STUDY, "Math", start = "2026-12-03T08:30", end = "2026-12-03T10:00"),
            ScheduleEvent("2", ScheduleEvent.KIND_WORK, "Haircut", start = "2026-12-03T17:00", end = "2026-12-03T18:00"),
            ScheduleEvent("3", ScheduleEvent.KIND_WORK, "Late", start = "2026-12-03T19:00", end = "2026-12-03T20:00", statusCode = 25)
        )
        assertEquals("08:30 – 18:00", EventFormat.daySpan(events))
        assertEquals("1п · 1с", EventFormat.countsCompact(events))
    }
}
