package com.makar1.timetable

import com.makar1.timetable.data.DayEvents
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.widget.WidgetMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleProjectionTest {

    private fun studyEvent(id: String, date: String, start: String = "09:00"): ScheduleEvent =
        ScheduleEvent(
            id = id,
            kind = ScheduleEvent.KIND_STUDY,
            title = "CS101 INTRO TO CS",
            start = "${date}T$start",
            end = "${date}T10:30"
        )

    private fun workEvent(
        id: String,
        date: String,
        start: String = "14:00",
        price: String? = null,
        statusCode: Int = 10
    ): ScheduleEvent =
        ScheduleEvent(
            id = id,
            kind = ScheduleEvent.KIND_WORK,
            title = "Стрижка мужская",
            start = "${date}T$start",
            end = "${date}T15:00",
            statusCode = statusCode,
            price = price
        )

    @Test
    fun `TODAY mode projects Today and Tomorrow sections with full labels`() {
        val snapshot = WidgetSnapshot(
            date = "2026-12-09",
            events = listOf(studyEvent("s1", "2026-12-09")),
            tomorrow = listOf(workEvent("w1", "2026-12-10"))
        )

        val projection = projectSchedule(snapshot, WidgetMode.TODAY, EventFilter.ALL)

        assertFalse(projection.isEmpty)
        assertEquals(2, projection.sections.size)
        assertEquals("Сегодня · Среда, 9 декабря", projection.sections[0].title)
        assertEquals("1 занятие", projection.sections[0].countText)
        assertEquals(listOf("s1"), projection.sections[0].events.map { it.id })

        assertEquals("Завтра · Четверг, 10 декабря", projection.sections[1].title)
        assertEquals("1 запись", projection.sections[1].countText)
        assertEquals(listOf("w1"), projection.sections[1].events.map { it.id })
    }

    @Test
    fun `TODAY mode derives tomorrow date when tomorrow has no events`() {
        val snapshot = WidgetSnapshot(
            date = "2026-12-09",
            events = listOf(studyEvent("s1", "2026-12-09")),
            tomorrow = emptyList()
        )

        val projection = projectSchedule(snapshot, WidgetMode.TODAY, EventFilter.ALL)

        assertFalse(projection.isEmpty)
        assertEquals(2, projection.sections.size)
        assertEquals("Завтра · Четверг, 10 декабря", projection.sections[1].title)
        assertEquals("Свободно", projection.sections[1].countText)
        assertTrue(projection.sections[1].events.isEmpty())
    }

    @Test
    fun `category filter applies consistently across Today and Tomorrow`() {
        val snapshot = WidgetSnapshot(
            date = "2026-12-09",
            events = listOf(studyEvent("s1", "2026-12-09"), workEvent("w1", "2026-12-09")),
            tomorrow = listOf(workEvent("w2", "2026-12-10"))
        )

        val studyOnly = projectSchedule(snapshot, WidgetMode.TODAY, EventFilter.STUDY)
        assertFalse(studyOnly.isEmpty)
        assertEquals(listOf("s1"), studyOnly.sections[0].events.map { it.id })
        assertEquals("1 занятие", studyOnly.sections[0].countText)
        assertTrue(studyOnly.sections[1].events.isEmpty())
        assertEquals("Свободно", studyOnly.sections[1].countText)

        val workOnly = projectSchedule(snapshot, WidgetMode.TODAY, EventFilter.WORK)
        assertFalse(workOnly.isEmpty)
        assertEquals(listOf("w1"), workOnly.sections[0].events.map { it.id })
        assertEquals(listOf("w2"), workOnly.sections[1].events.map { it.id })
    }

    @Test
    fun `TODAY mode reports empty state when neither day matches active filter`() {
        val snapshot = WidgetSnapshot(
            date = "2026-12-09",
            events = listOf(studyEvent("s1", "2026-12-09")),
            tomorrow = listOf(studyEvent("s2", "2026-12-10"))
        )

        val workOnly = projectSchedule(snapshot, WidgetMode.TODAY, EventFilter.WORK)

        assertTrue(workOnly.isEmpty)
        assertEquals("Событий не найдено", workOnly.emptyTitle)
        assertEquals("Свободно", workOnly.sections[0].countText)
        assertEquals("Свободно", workOnly.sections[1].countText)
    }

    @Test
    fun `WEEK mode projects all week days and filters by category`() {
        val snapshot = WidgetSnapshot(
            date = "2026-12-09",
            week = listOf(
                DayEvents("2026-12-09", listOf(studyEvent("s1", "2026-12-09"))),
                DayEvents("2026-12-10", listOf(workEvent("w1", "2026-12-10"))),
                DayEvents("2026-12-11", emptyList())
            )
        )

        val workOnly = projectSchedule(snapshot, WidgetMode.WEEK, EventFilter.WORK)

        assertFalse(workOnly.isEmpty)
        assertEquals(3, workOnly.sections.size)
        assertEquals("Сегодня · Среда, 9 декабря", workOnly.sections[0].title)
        assertEquals("Свободно", workOnly.sections[0].countText)
        assertEquals("Четверг, 10 декабря", workOnly.sections[1].title)
        assertEquals(listOf("w1"), workOnly.sections[1].events.map { it.id })
        assertEquals("Пятница, 11 декабря", workOnly.sections[2].title)
        assertEquals("Свободно", workOnly.sections[2].countText)
    }

    @Test
    fun `exam events appear in ALL and STUDY filters with exam counts and are excluded in WORK filter`() {
        val exam = ScheduleEvent(
            id = "e1",
            kind = ScheduleEvent.KIND_STUDY,
            title = "ELEE426 EMBEDDED SYSTEMS",
            start = "2026-12-09T10:00",
            end = "2026-12-09T12:00",
            location = "CR120",
            isExam = true
        )
        val work = workEvent("w1", "2026-12-09")
        val snapshot = WidgetSnapshot(
            date = "2026-12-09",
            events = listOf(exam, work),
            tomorrow = emptyList()
        )

        val all = projectSchedule(snapshot, WidgetMode.TODAY, EventFilter.ALL)
        assertEquals("1 экзамен · 1 запись", all.sections[0].countText)
        assertEquals(listOf("e1", "w1"), all.sections[0].events.map { it.id })

        val studyOnly = projectSchedule(snapshot, WidgetMode.TODAY, EventFilter.STUDY)
        assertEquals("1 экзамен", studyOnly.sections[0].countText)
        assertEquals(listOf("e1"), studyOnly.sections[0].events.map { it.id })

        val workOnly = projectSchedule(snapshot, WidgetMode.TODAY, EventFilter.WORK)
        assertEquals("1 запись", workOnly.sections[0].countText)
        assertEquals(listOf("w1"), workOnly.sections[0].events.map { it.id })
    }

    @Test
    fun `appends daily master income to day header for ALL and WORK filters and hides it for STUDY or zero income`() {
        val snapshot = WidgetSnapshot(
            date = "2026-12-24",
            events = listOf(
                studyEvent("s1", "2026-12-24", start = "09:00"),
                workEvent("w1", "2026-12-24", start = "12:00", price = "70"),
                workEvent("w2", "2026-12-24", start = "14:00", price = "50"),
                workEvent("w3", "2026-12-24", start = "16:00", price = "40", statusCode = 25)
            ),
            tomorrow = listOf(
                workEvent("w4", "2026-12-25", start = "12:00", price = null)
            )
        )

        val all = projectSchedule(
            snapshot = snapshot,
            mode = WidgetMode.TODAY,
            filter = EventFilter.ALL,
            masterSharePercent = 40,
            currencySymbol = "€"
        )
        assertEquals("1 занятие · 2 записи · +48 €", all.sections[0].countText)
        assertEquals("1 запись", all.sections[1].countText)

        val workOnly = projectSchedule(
            snapshot = snapshot,
            mode = WidgetMode.TODAY,
            filter = EventFilter.WORK,
            masterSharePercent = 40,
            currencySymbol = "€"
        )
        assertEquals("2 записи · +48 €", workOnly.sections[0].countText)

        val studyOnly = projectSchedule(
            snapshot = snapshot,
            mode = WidgetMode.TODAY,
            filter = EventFilter.STUDY,
            masterSharePercent = 40,
            currencySymbol = "€"
        )
        assertEquals("1 занятие", studyOnly.sections[0].countText)

        val customShare = projectSchedule(
            snapshot = snapshot,
            mode = WidgetMode.TODAY,
            filter = EventFilter.ALL,
            masterSharePercent = 50,
            currencySymbol = "$"
        )
        assertEquals("1 занятие · 2 записи · +60 $", customShare.sections[0].countText)
    }
}
