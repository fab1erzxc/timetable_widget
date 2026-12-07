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
}
