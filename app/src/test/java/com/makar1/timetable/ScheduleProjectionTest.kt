package com.makar1.timetable

import com.makar1.timetable.data.AttendanceRisk
import com.makar1.timetable.data.AttendanceStatus
import com.makar1.timetable.data.CourseAttendance
import com.makar1.timetable.data.CourseGrades
import com.makar1.timetable.data.CourseMatcher
import com.makar1.timetable.data.DayEvents
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.StudyException
import com.makar1.timetable.data.StudyLesson
import com.makar1.timetable.data.StudySchedule
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.widget.WidgetMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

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

    @Test
    fun `attaches attendance risk badges only for WARNING and ALERT study lessons via normalized code or title fallback`() {
        val warningLesson = ScheduleEvent(
            id = "s-warn",
            kind = ScheduleEvent.KIND_STUDY,
            title = "COMP101 Intro to Programming",
            start = "2026-12-09T09:00",
            end = "2026-12-09T10:30"
        )
        val bareCodeAlertLesson = ScheduleEvent(
            id = "s-bare",
            kind = ScheduleEvent.KIND_STUDY,
            title = "elee 426",
            start = "2026-12-09T11:00",
            end = "2026-12-09T12:30"
        )
        val manualTitleFallbackLesson = ScheduleEvent(
            id = "s-manual",
            kind = ScheduleEvent.KIND_STUDY,
            title = "  Linear   Algebra ",
            start = "2026-12-09T13:00",
            end = "2026-12-09T14:30"
        )
        val normalLesson = ScheduleEvent(
            id = "s-normal",
            kind = ScheduleEvent.KIND_STUDY,
            title = "PHYS101 Physics",
            start = "2026-12-09T15:00",
            end = "2026-12-09T16:30"
        )
        val unmatchedLesson = ScheduleEvent(
            id = "s-none",
            kind = ScheduleEvent.KIND_STUDY,
            title = "HIST101 History",
            start = "2026-12-09T17:00",
            end = "2026-12-09T18:00"
        )
        val examForAlertCourse = ScheduleEvent(
            id = "e-alert",
            kind = ScheduleEvent.KIND_STUDY,
            title = "ELEE426 EMBEDDED SYSTEMS",
            start = "2026-12-10T10:00",
            end = "2026-12-10T12:00",
            isExam = true
        )
        val work = workEvent("w1", "2026-12-09", start = "18:30")

        val attendanceItems = listOf(
            CourseAttendance("COMP 101", "Intro to Programming", 24, AttendanceStatus.PRESENT),
            CourseAttendance("ELEE426", "Embedded Systems", 37, AttendanceStatus.ABSENT),
            CourseAttendance("MATH201", "Linear Algebra", 30, AttendanceStatus.PRESENT),
            CourseAttendance("PHYS101", "Physics", 12, AttendanceStatus.PRESENT)
        )
        val attendanceByCourse = CourseMatcher.indexAttendance(attendanceItems)

        val snapshot = WidgetSnapshot(
            date = "2026-12-09",
            events = listOf(
                warningLesson,
                bareCodeAlertLesson,
                manualTitleFallbackLesson,
                normalLesson,
                unmatchedLesson,
                work
            ),
            tomorrow = listOf(examForAlertCourse)
        )

        val projection = projectSchedule(
            snapshot = snapshot,
            mode = WidgetMode.TODAY,
            filter = EventFilter.ALL,
            attendanceByCourse = attendanceByCourse
        )

        val todaySection = projection.sections[0]
        assertEquals(
            AttendanceRiskBadge(AttendanceRisk.WARNING, "24%"),
            todaySection.attendanceBadgeFor(warningLesson)
        )
        assertEquals(
            AttendanceRiskBadge(AttendanceRisk.ALERT, "37% · Absent"),
            todaySection.attendanceBadgeFor(bareCodeAlertLesson)
        )
        assertEquals(
            AttendanceRiskBadge(AttendanceRisk.ALERT, "30%"),
            todaySection.attendanceBadgeFor(manualTitleFallbackLesson)
        )
        assertNull(todaySection.attendanceBadgeFor(normalLesson))
        assertNull(todaySection.attendanceBadgeFor(unmatchedLesson))
        assertNull(todaySection.attendanceBadgeFor(work))

        val tomorrowSection = projection.sections[1]
        assertNull(tomorrowSection.attendanceBadgeFor(examForAlertCourse))
    }

    @Test
    fun `CourseMatcher matches CourseGrades by normalized code including bare code and title fallback`() {
        val courses = listOf(
            CourseGrades(id = 1L, code = "COMP 101", title = "Intro to Programming"),
            CourseGrades(id = 2L, code = "MATH201", title = "Linear Algebra")
        )
        val bareCodeEvent = ScheduleEvent(
            id = "1",
            kind = ScheduleEvent.KIND_STUDY,
            title = "COMP101",
            start = "2026-12-09T09:00",
            end = "2026-12-09T10:30"
        )
        val titleOnlyEvent = ScheduleEvent(
            id = "2",
            kind = ScheduleEvent.KIND_STUDY,
            title = "linear   algebra",
            start = "2026-12-09T11:00",
            end = "2026-12-09T12:30"
        )
        val differentCodeSameTitle = ScheduleEvent(
            id = "3",
            kind = ScheduleEvent.KIND_STUDY,
            title = "MATH999 Linear Algebra",
            start = "2026-12-09T13:00",
            end = "2026-12-09T14:30"
        )

        assertEquals(1L, CourseMatcher.matchGradeCourse(bareCodeEvent, courses)?.id)
        assertEquals(2L, CourseMatcher.matchGradeCourse(titleOnlyEvent, courses)?.id)
        assertNull(CourseMatcher.matchGradeCourse(differentCodeSameTitle, courses))
    }

    @Test
    fun `eventProgressPercent returns 0 at start, 50 at midpoint, 100 near end, and null when inactive or canceled`() {
        val event = ScheduleEvent(
            id = "e1",
            kind = ScheduleEvent.KIND_STUDY,
            title = "CS101",
            start = "2026-12-09T09:00",
            end = "2026-12-09T10:00"
        )
        val canceled = event.copy(
            id = "e2",
            kind = ScheduleEvent.KIND_WORK,
            statusCode = ScheduleEvent.STATUS_CANCELED_CLIENT
        )

        assertNull(eventProgressPercent(event, LocalDateTime.of(2026, 12, 9, 8, 59, 59)))
        assertEquals(0, eventProgressPercent(event, LocalDateTime.of(2026, 12, 9, 9, 0, 0)))
        assertEquals(50, eventProgressPercent(event, LocalDateTime.of(2026, 12, 9, 9, 30, 0)))
        assertEquals(100, eventProgressPercent(event, LocalDateTime.of(2026, 12, 9, 9, 59, 50)))
        assertNull(eventProgressPercent(event, LocalDateTime.of(2026, 12, 9, 10, 0, 0)))
        assertNull(eventProgressPercent(event, LocalDateTime.of(2026, 12, 9, 10, 15, 0)))
        assertNull(eventProgressPercent(canceled, LocalDateTime.of(2026, 12, 9, 9, 30, 0)))
    }

    @Test
    fun `projectSchedule populates activeProgressByEventId and autoScrollTargetEventId for today`() {
        val morning = ScheduleEvent(
            id = "past",
            kind = ScheduleEvent.KIND_STUDY,
            title = "CS101",
            start = "2026-12-09T09:00",
            end = "2026-12-09T10:00"
        )
        val active = ScheduleEvent(
            id = "active",
            kind = ScheduleEvent.KIND_WORK,
            title = "Стрижка",
            start = "2026-12-09T11:00",
            end = "2026-12-09T12:00"
        )
        val upcoming = ScheduleEvent(
            id = "next",
            kind = ScheduleEvent.KIND_WORK,
            title = "Окрашивание",
            start = "2026-12-09T14:00",
            end = "2026-12-09T15:00"
        )
        val snapshot = WidgetSnapshot(
            date = "2026-12-09",
            events = listOf(morning, active, upcoming),
            tomorrow = listOf(workEvent("tom", "2026-12-10"))
        )

        val duringActive = projectSchedule(
            snapshot = snapshot,
            mode = WidgetMode.TODAY,
            filter = EventFilter.ALL,
            now = LocalDateTime.of(2026, 12, 9, 11, 30)
        )
        assertEquals(mapOf("active" to 50), duringActive.activeProgressByEventId)
        assertEquals("active", duringActive.autoScrollTargetEventId)

        val betweenEvents = projectSchedule(
            snapshot = snapshot,
            mode = WidgetMode.TODAY,
            filter = EventFilter.ALL,
            now = LocalDateTime.of(2026, 12, 9, 12, 30)
        )
        assertTrue(betweenEvents.activeProgressByEventId.isEmpty())
        assertEquals("next", betweenEvents.autoScrollTargetEventId)

        val afterAllToday = projectSchedule(
            snapshot = snapshot,
            mode = WidgetMode.TODAY,
            filter = EventFilter.ALL,
            now = LocalDateTime.of(2026, 12, 9, 16, 0)
        )
        assertTrue(afterAllToday.activeProgressByEventId.isEmpty())
        assertNull(afterAllToday.autoScrollTargetEventId)
    }

    @Test
    fun `privacyModeEnabled masks daily income in day header and work card prices while preserving currency symbol`() {
        val study = studyEvent("s1", "2026-12-24", start = "09:00")
        val pricedWork = workEvent("w1", "2026-12-24", start = "12:00", price = "70")
        val unpricedWork = workEvent("w2", "2026-12-25", start = "12:00", price = null)
        val snapshot = WidgetSnapshot(
            date = "2026-12-24",
            events = listOf(study, pricedWork),
            tomorrow = listOf(unpricedWork)
        )

        val visible = projectSchedule(
            snapshot = snapshot,
            mode = WidgetMode.TODAY,
            filter = EventFilter.ALL,
            masterSharePercent = 40,
            currencySymbol = "$",
            privacyModeEnabled = false
        )
        assertEquals("1 занятие · 1 запись · +28 $", visible.sections[0].countText)
        assertEquals("70", visible.workCardPriceText(pricedWork))
        assertNull(visible.workCardPriceText(unpricedWork))
        assertNull(visible.workCardPriceText(study))

        val masked = projectSchedule(
            snapshot = snapshot,
            mode = WidgetMode.TODAY,
            filter = EventFilter.ALL,
            masterSharePercent = 40,
            currencySymbol = "$",
            privacyModeEnabled = true
        )
        assertEquals("1 занятие · 1 запись · +••• $", masked.sections[0].countText)
        assertEquals("1 запись", masked.sections[1].countText)
        assertEquals("••• $", masked.workCardPriceText(pricedWork))
        assertNull(masked.workCardPriceText(unpricedWork))
        assertNull(masked.workCardPriceText(study))
    }

    @Test
    fun `same-slot room edit on afternoon lesson does not hide canceled morning lesson of same course`() {
        val monday = "2026-12-07"
        val morning = StudyLesson(weekday = 1, start = "09:00", end = "10:30", title = "COMP101", room = "A-101")
        val afternoon = StudyLesson(weekday = 1, start = "14:00", end = "15:30", title = "COMP101", room = "A-101")
        val schedule = StudySchedule(
            semesterStart = "2026-09-14",
            semesterEnd = "2027-02-07",
            lessons = listOf(morning, afternoon),
            exceptions = listOf(
                StudyException(date = monday, start = "09:00", end = "10:30", title = "COMP101", room = "A-101", canceled = true),
                StudyException(date = monday, start = "14:00", end = "15:30", title = "COMP101", room = "A-101", canceled = true),
                StudyException(date = monday, start = "14:00", end = "15:30", title = "COMP101", room = "B-202", canceled = false)
            )
        )
        val snapshot = WidgetSnapshot(
            date = monday,
            events = listOf(
                ScheduleEvent(
                    id = "s-afternoon",
                    kind = ScheduleEvent.KIND_STUDY,
                    title = "COMP101",
                    start = "${monday}T14:00",
                    end = "${monday}T15:30",
                    location = "B-202"
                )
            )
        )

        val projection = projectSchedule(
            snapshot = snapshot,
            mode = WidgetMode.TODAY,
            filter = EventFilter.ALL,
            studySchedule = schedule
        )

        val canceled = projection.sections[0].canceledStudyLessons
        assertEquals(1, canceled.size)
        assertEquals("09:00", canceled[0].start)
        assertEquals("COMP101", canceled[0].title)
    }

    @Test
    fun `time-moved lesson still hides its companion canceled exception in canceledStudyLessons`() {
        val monday = "2026-12-07"
        val morning = StudyLesson(weekday = 1, start = "09:00", end = "10:30", title = "COMP101", room = "A-101")
        val schedule = StudySchedule(
            semesterStart = "2026-09-14",
            semesterEnd = "2027-02-07",
            lessons = listOf(morning),
            exceptions = listOf(
                StudyException(date = monday, start = "09:00", end = "10:30", title = "COMP101", room = "A-101", canceled = true),
                StudyException(date = monday, start = "11:00", end = "12:30", title = "COMP101", room = "B-202", canceled = false)
            )
        )
        val snapshot = WidgetSnapshot(
            date = monday,
            events = listOf(
                ScheduleEvent(
                    id = "s-moved",
                    kind = ScheduleEvent.KIND_STUDY,
                    title = "COMP101",
                    start = "${monday}T11:00",
                    end = "${monday}T12:30",
                    location = "B-202"
                )
            )
        )

        val projection = projectSchedule(
            snapshot = snapshot,
            mode = WidgetMode.TODAY,
            filter = EventFilter.ALL,
            studySchedule = schedule
        )

        assertTrue(projection.sections[0].canceledStudyLessons.isEmpty())
    }
}
