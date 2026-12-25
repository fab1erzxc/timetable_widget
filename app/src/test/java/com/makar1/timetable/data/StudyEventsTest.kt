package com.makar1.timetable.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class StudyEventsTest {

    private val monday = LocalDate.of(2026, 12, 7)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun baseSchedule(exceptions: List<StudyException>): StudySchedule = StudySchedule(
        timezone = "Europe/Bucharest",
        semesterStart = "2026-09-14",
        semesterEnd = "2027-02-07",
        parityAnchor = "2026-09-14",
        lessons = listOf(
            StudyLesson(weekday = 1, start = "08:30", end = "10:00", title = "Math"),
            StudyLesson(weekday = 1, start = "10:10", end = "11:40", title = "Physics")
        ),
        exceptions = exceptions
    )

    @Test
    fun `cancels only matching regular lesson when exception specifies date and start`() {
        val schedule = baseSchedule(
            listOf(StudyException(date = monday.toString(), start = "08:30", canceled = true))
        )

        val events = studyEvents(monday, schedule)
        assertEquals(listOf("Physics"), events.map { it.title })
    }

    @Test
    fun `cancels all regular lessons on date when canceled exception has blank start`() {
        val schedule = baseSchedule(
            listOf(StudyException(date = monday.toString(), start = "", canceled = true))
        )

        val events = studyEvents(monday, schedule)
        assertTrue(events.isEmpty())
    }

    @Test
    fun `allows replacing a canceled regular lesson with an exception at the same time`() {
        val schedule = baseSchedule(
            listOf(
                StudyException(date = monday.toString(), start = "08:30", canceled = true),
                StudyException(
                    date = monday.toString(),
                    start = "08:30",
                    end = "10:00",
                    title = "Guest Lecture",
                    canceled = false
                )
            )
        )

        val events = studyEvents(monday, schedule)
        assertEquals(listOf("Guest Lecture", "Physics"), events.map { it.title })
    }

    @Test
    fun `matches canceled start even with single-digit hour and parses minimal exception JSON`() {
        val raw = """
            {
              "semesterStart": "2026-09-14",
              "semesterEnd": "2027-02-07",
              "lessons": [
                {"weekday": 1, "start": "08:30", "end": "10:00", "title": "Math"},
                {"weekday": 1, "start": "10:10", "end": "11:40", "title": "Physics"}
              ],
              "exceptions": [
                {"date": "2026-12-07", "start": "8:30", "canceled": true}
              ]
            }
        """.trimIndent()
        val parsed = json.decodeFromString<StudySchedule>(raw)

        val events = studyEvents(monday, parsed)
        assertEquals(listOf("Physics"), events.map { it.title })
    }

    @Test
    fun `holiday hides regular lessons and study exceptions while preserving exams on that date`() {
        val schedule = baseSchedule(
            listOf(
                StudyException(
                    date = monday.toString(),
                    start = "12:00",
                    end = "13:30",
                    title = "Extra Lab",
                    canceled = false
                )
            )
        ).copy(holidays = listOf(monday.toString()))
        val exam = ExamEntry(
            id = "exam-1",
            date = monday.toString(),
            start = "14:00",
            end = "16:00",
            courseCode = "CS101",
            title = "Final Exam",
            room = "Hall A"
        )

        val events = studyEvents(monday, schedule, listOf(exam))
        assertEquals(1, events.size)
        assertTrue(events[0].isExam)
        assertEquals("CS101 Final Exam", events[0].title)
    }

    @Test
    fun `same-slot room override replaces original room without duplicating lesson`() {
        val math = StudyLesson(weekday = 1, start = "08:30", end = "10:00", title = "Math", room = "A-101")
        val initial = baseSchedule(emptyList()).copy(
            lessons = listOf(math, StudyLesson(weekday = 1, start = "10:10", end = "11:40", title = "Physics", room = "B-102"))
        )

        val updated = StudyScheduleMutations.overrideLessonOnDate(
            schedule = initial,
            date = monday,
            originalLesson = math,
            newStart = "08:30",
            newEnd = "10:15",
            newRoom = "C-303"
        )
        val events = studyEvents(monday, updated)
        assertEquals(listOf("Math", "Physics"), events.map { it.title })
        assertEquals("2026-12-07T08:30", events[0].start)
        assertEquals("2026-12-07T10:15", events[0].end)
        assertEquals("C-303", events[0].location)
    }
}
