package com.makar1.timetable.util

import com.makar1.timetable.data.DayEvents
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.WidgetSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun `formats countdown and progress for ongoing and upcoming events`() {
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
        assertNull(EventFormat.eventProgress(event, LocalDateTime.parse("2026-12-03T09:52")))

        assertEquals(
            "идёт · ещё 30 мин",
            EventFormat.countdown(event, LocalDateTime.parse("2026-12-03T11:10"))
        )
        val midProgress = EventFormat.eventProgress(event, LocalDateTime.parse("2026-12-03T10:55"))!!
        assertTrue(midProgress in 0.45f..0.55f)

        assertEquals(
            "прошло",
            EventFormat.countdown(event, LocalDateTime.parse("2026-12-03T11:45"))
        )
        assertNull(EventFormat.eventProgress(event, LocalDateTime.parse("2026-12-03T11:45")))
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

    @Test
    fun `prioritizes upcoming events and keeps at most one recent past when space allows`() {
        val now = LocalDateTime.parse("2026-12-03T11:00")
        val events = listOf(
            ScheduleEvent("p1", ScheduleEvent.KIND_STUDY, "Early", start = "2026-12-03T08:30", end = "2026-12-03T09:30"),
            ScheduleEvent("p2", ScheduleEvent.KIND_STUDY, "Recent", start = "2026-12-03T09:40", end = "2026-12-03T10:50"),
            ScheduleEvent("u1", ScheduleEvent.KIND_STUDY, "Next", start = "2026-12-03T12:00", end = "2026-12-03T13:30"),
            ScheduleEvent("u2", ScheduleEvent.KIND_WORK, "Work", start = "2026-12-03T17:00", end = "2026-12-03T18:00")
        )

        val roomy = EventFormat.pickVisibleWithRecentPast(events, now, maxSlots = 4)
        assertEquals(listOf("p2", "u1", "u2"), roomy.map { it.id })

        val tight = EventFormat.pickVisibleWithRecentPast(events, now, maxSlots = 2)
        assertEquals(listOf("u1", "u2"), tight.map { it.id })
    }

    @Test
    fun `maps day events into 30 half-hour timeline bar slots`() {
        val events = listOf(
            ScheduleEvent("1", ScheduleEvent.KIND_STUDY, "Class", start = "2026-12-03T08:30", end = "2026-12-03T10:00"),
            ScheduleEvent("2", ScheduleEvent.KIND_WORK, "Shift", start = "2026-12-03T17:00", end = "2026-12-03T18:00"),
            ScheduleEvent("3", ScheduleEvent.KIND_WORK, "Canceled", start = "2026-12-03T20:00", end = "2026-12-03T21:00", statusCode = 25)
        )
        val slots = EventFormat.buildTimelineSlots(events)
        assertEquals(30, slots.size)
        assertEquals(EventFormat.TimelineSlot.FREE, slots[0])   // 08:00-08:30
        assertEquals(EventFormat.TimelineSlot.STUDY, slots[1])  // 08:30-09:00
        assertEquals(EventFormat.TimelineSlot.STUDY, slots[3])  // 09:30-10:00
        assertEquals(EventFormat.TimelineSlot.FREE, slots[4])   // 10:00-10:30
        assertEquals(EventFormat.TimelineSlot.WORK, slots[18])  // 17:00-17:30
        assertEquals(EventFormat.TimelineSlot.WORK, slots[19])  // 17:30-18:00
        assertEquals(EventFormat.TimelineSlot.FREE, slots[24])  // canceled 20:00 ignored
    }

    @Test
    fun `nearestEvent and isActiveUpcoming skip canceled and past events`() {
        val now = LocalDateTime.parse("2026-12-04T10:30")
        val canceledNow = ScheduleEvent(
            "c1", ScheduleEvent.KIND_WORK, "Canceled Shift",
            start = "2026-12-04T10:00", end = "2026-12-04T11:00", statusCode = 25
        )
        val canceledLater = ScheduleEvent(
            "c2", ScheduleEvent.KIND_WORK, "Canceled Too",
            start = "2026-12-04T12:00", end = "2026-12-04T13:00", statusCode = 30
        )
        val activeTomorrow = ScheduleEvent(
            "t1", ScheduleEvent.KIND_STUDY, "Next Class",
            start = "2026-12-05T08:30", end = "2026-12-05T10:00"
        )

        assertFalse(EventFormat.isActiveUpcoming(canceledNow, now))
        assertTrue(EventFormat.isActiveUpcoming(activeTomorrow, now))

        val withTomorrow = WidgetSnapshot(
            date = "2026-12-04",
            events = listOf(canceledNow),
            tomorrow = listOf(activeTomorrow),
            week = listOf(
                DayEvents("2026-12-04", listOf(canceledNow)),
                DayEvents("2026-12-05", listOf(activeTomorrow))
            )
        )
        assertEquals("t1", EventFormat.nearestEvent(withTomorrow, now)?.id)

        val onlyCanceledAndPast = WidgetSnapshot(
            date = "2026-12-04",
            events = listOf(
                ScheduleEvent("p1", ScheduleEvent.KIND_STUDY, "Past", start = "2026-12-04T08:30", end = "2026-12-04T09:30"),
                canceledLater
            )
        )
        assertNull(EventFormat.nearestEvent(onlyCanceledAndPast, now))
    }

    @Test
    fun `recentPast ignores canceled events`() {
        val now = LocalDateTime.parse("2026-12-04T12:00")
        val events = listOf(
            ScheduleEvent("p1", ScheduleEvent.KIND_STUDY, "Active Past", start = "2026-12-04T08:30", end = "2026-12-04T09:30"),
            ScheduleEvent("c1", ScheduleEvent.KIND_WORK, "Canceled Past", start = "2026-12-04T10:00", end = "2026-12-04T11:00", statusCode = 25)
        )

        assertEquals("p1", EventFormat.recentPast(events, now)?.id)
    }

    @Test
    fun `formats exam labels, counts, and widget slot badges distinctly from regular study`() {
        val exam = ScheduleEvent(
            id = "e1",
            kind = ScheduleEvent.KIND_STUDY,
            title = "ELEE426 EMBEDDED SYSTEMS",
            start = "2026-12-10T10:00",
            end = "2026-12-10T12:00",
            location = "CR120",
            isExam = true
        )
        val lesson = ScheduleEvent(
            id = "s1",
            kind = ScheduleEvent.KIND_STUDY,
            title = "CS101 INTRO",
            start = "2026-12-10T13:00",
            end = "2026-12-10T14:30",
            isExam = false
        )
        val work = ScheduleEvent(
            id = "w1",
            kind = ScheduleEvent.KIND_WORK,
            title = "Стрижка",
            start = "2026-12-10T17:00",
            end = "2026-12-10T18:00"
        )

        assertEquals("Экзамен", EventFormat.kindLabel(exam))
        assertEquals("Учёба", EventFormat.kindLabel(lesson))
        assertEquals("Работа", EventFormat.kindLabel(work))

        assertEquals("Экзамен", EventFormat.categoryLabel(exam, "2026-12-10"))
        assertEquals("Экзамен · Завтра", EventFormat.categoryLabel(exam, "2026-12-09"))
        assertEquals("Экзамен · 10 дек", EventFormat.categoryLabel(exam, "2026-12-07"))

        assertEquals("1 экзамен", EventFormat.countsLabel(listOf(exam)))
        assertEquals("2 экзамена", EventFormat.countsLabel(listOf(exam, exam.copy(id = "e2"))))
        assertEquals("1 экзамен · 1 запись", EventFormat.countsLabel(listOf(exam, work)))
        assertEquals("1 экзамен · 1 занятие", EventFormat.countsLabel(listOf(exam, lesson)))
        assertEquals(
            "2 занятия · 3 записи",
            EventFormat.countsLabel(
                listOf(
                    lesson,
                    lesson.copy(id = "s2"),
                    work,
                    work.copy(id = "w2"),
                    work.copy(id = "w3")
                )
            )
        )
        assertEquals(
            "5 занятий · 5 записей",
            EventFormat.countsLabel(
                (1..5).map { lesson.copy(id = "s$it") } + (1..5).map { work.copy(id = "w$it") }
            )
        )

        assertEquals("1 экз.", EventFormat.countsCompact(listOf(exam)))
        assertEquals("1э · 1с", EventFormat.countsCompact(listOf(exam, work)))
        assertEquals("1э · 1п · 1с", EventFormat.countsCompact(listOf(exam, lesson, work)))

        assertEquals("Экзамен · ELEE426", EventFormat.eventRowMetaLine(exam, showClient = true))
        assertEquals("CR120", EventFormat.eventRowRightLabel(exam, showClient = true, hasMetaLine = true))
        assertEquals("Экзамен · CR120", EventFormat.eventRowRightLabel(exam, showClient = true, hasMetaLine = false))
        assertEquals("Экзамен · прошло", EventFormat.eventRowRightLabel(exam, showClient = true, hasMetaLine = true, past = true))
        assertEquals("10:00 · Экзамен", EventFormat.compactTimeHeader(exam))
        assertEquals("Экз. · Embedded Systems", EventFormat.compactRowTitle(exam))
    }

    @Test
    fun `formatDateTime formats epoch millis as dd MM HH mm in target zone`() {
        val zone = java.time.ZoneId.of("Europe/Bucharest")
        val epoch = LocalDateTime.of(2026, 12, 23, 21, 15).atZone(zone).toInstant().toEpochMilli()
        assertEquals("23.12 21:15", EventFormat.formatDateTime(epoch, zone))
    }
}
