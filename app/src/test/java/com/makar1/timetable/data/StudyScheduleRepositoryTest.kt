package com.makar1.timetable.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class StudyScheduleRepositoryTest {

    private class FakeStudyStorage(initial: String? = null) : StudyFileStorage {
        var text: String? = initial

        override fun readText(): String = text ?: error("missing")
        override fun writeText(content: String) {
            text = content
        }
        override fun seedFromAsset() {
            if (text == null) text = "{}"
        }
        override fun resetFromAsset() {
            text = "{}"
        }
    }

    private fun sampleSchedule(): FinalSchedule = FinalSchedule(
        student = FinalStudent(no = "2024001", name = "Test Student", department = "CS", className = "2"),
        slots = listOf(
            FinalSlot(
                title = "CS101 Section 1",
                location = "Main A-201",
                notes = "Prof. Ada",
                start = LocalDateTime.of(2026, 12, 7, 8, 30),
                end = LocalDateTime.of(2026, 12, 7, 9, 15)
            ),
            FinalSlot(
                title = "CS101 Section 1",
                location = "Main A-201",
                notes = "Prof. Ada",
                start = LocalDateTime.of(2026, 12, 7, 9, 20),
                end = LocalDateTime.of(2026, 12, 7, 10, 5)
            )
        ),
        courses = mapOf("CS101" to "INTRO TO CS")
    )

    @Test
    fun `syncFromFinal converts merged slots, saves schedule, and returns Imported`() = runBlocking {
        val storage = FakeStudyStorage()
        val repo = StudyScheduleRepository(storage) { _, _ -> sampleSchedule() }

        val result = repo.syncFromFinal(
            student = "test.student",
            password = "secret",
            semesterStart = LocalDate.of(2026, 9, 14),
            semesterEnd = LocalDate.of(2027, 2, 7)
        )

        assertTrue(result is FinalSyncResult.Imported)
        val imported = result as FinalSyncResult.Imported
        assertEquals("Test Student", imported.student.name)
        assertEquals(1, imported.schedule.lessons.size)
        assertEquals("08:30", imported.schedule.lessons[0].start)
        assertEquals("10:05", imported.schedule.lessons[0].end)
        assertEquals("CS101 INTRO TO CS", imported.schedule.lessons[0].title)
        assertEquals(imported.schedule, repo.load())
    }

    @Test
    fun `syncFromFinal preserves existing schedule when Final returns no slots`() = runBlocking {
        val storage = FakeStudyStorage()
        val initial = StudySchedule(
            semesterStart = "2026-09-14",
            semesterEnd = "2027-02-07",
            lessons = listOf(StudyLesson(weekday = 1, start = "09:00", end = "10:30", title = "Existing"))
        )
        val repo = StudyScheduleRepository(storage) { _, _ ->
            FinalSchedule(
                student = FinalStudent("1", "Test", "", ""),
                slots = emptyList(),
                courses = emptyMap()
            )
        }
        repo.save(initial)

        val result = repo.syncFromFinal(
            student = "test.student",
            password = "secret",
            semesterStart = LocalDate.of(2026, 9, 14),
            semesterEnd = LocalDate.of(2027, 2, 7)
        )

        assertEquals(FinalSyncResult.Empty, result)
        assertEquals(listOf("Existing"), repo.load().lessons.map { it.title })
    }

    @Test
    fun `syncFromFinal preserves in-range exceptions and holidays with deduplication and prunes expired dates`() = runBlocking {
        val storage = FakeStudyStorage()
        val initial = StudySchedule(
            semesterStart = "2026-02-01",
            semesterEnd = "2026-06-15",
            lessons = listOf(StudyLesson(weekday = 1, start = "09:00", end = "10:30", title = "Old")),
            exceptions = listOf(
                StudyException(date = "2026-09-13", start = "08:30", title = "Before start", canceled = true),
                StudyException(date = "2026-09-14", start = "08:30", title = "On start", canceled = true),
                StudyException(date = "2026-09-14", start = "8:30", title = "On start dup", canceled = true),
                StudyException(date = "2026-12-07", start = "08:30", end = "10:05", title = "CS101", canceled = true),
                StudyException(date = "2026-12-07", start = "11:00", end = "12:30", title = "CS101", room = "B-202", canceled = false),
                StudyException(date = "2027-02-07", start = "08:30", title = "On end", canceled = true),
                StudyException(date = "2027-02-08", start = "08:30", title = "After end", canceled = true),
                StudyException(date = "bad-date", start = "08:30", title = "Invalid", canceled = true)
            ),
            holidays = listOf(
                "2026-05-01",
                "2026-09-14",
                "2026-10-29",
                "2026-10-29",
                "2027-02-07",
                "2027-02-08",
                "not-a-date"
            )
        )
        val repo = StudyScheduleRepository(storage) { _, _ -> sampleSchedule() }
        repo.save(initial)

        val result = repo.syncFromFinal(
            student = "test.student",
            password = "secret",
            semesterStart = LocalDate.of(2026, 9, 14),
            semesterEnd = LocalDate.of(2027, 2, 7)
        )

        val imported = (result as FinalSyncResult.Imported).schedule
        assertEquals(
            listOf("2026-09-14", "2026-10-29", "2027-02-07"),
            imported.holidays
        )
        assertEquals(4, imported.exceptions.size)
        assertEquals(
            listOf(
                Triple("2026-09-14", "08:30", true),
                Triple("2026-12-07", "08:30", true),
                Triple("2026-12-07", "11:00", false),
                Triple("2027-02-07", "08:30", true)
            ),
            imported.exceptions.map { Triple(it.date, it.start, it.canceled) }
        )
        assertEquals(imported, repo.load())
    }

    @Test
    fun `cancelLessonOnDate adds canceled exception and clearExceptionOnDate restores it`() {
        val monday = LocalDate.of(2026, 12, 7)
        val math = StudyLesson(weekday = 1, start = "08:30", end = "10:00", title = "CS101 Math", room = "A-101", teacher = "Prof. Ada")
        val physics = StudyLesson(weekday = 1, start = "10:15", end = "11:45", title = "PHYS101 Physics", room = "B-201")
        val storage = FakeStudyStorage()
        val repo = StudyScheduleRepository(storage)
        repo.save(
            StudySchedule(
                semesterStart = "2026-09-14",
                semesterEnd = "2027-02-07",
                lessons = listOf(math, physics)
            )
        )

        val afterCancel = repo.cancelLessonOnDate(monday, math)
        assertEquals(1, afterCancel.exceptions.size)
        assertTrue(afterCancel.exceptions[0].canceled)
        assertEquals("2026-12-07", afterCancel.exceptions[0].date)
        assertEquals("08:30", afterCancel.exceptions[0].start)
        assertEquals(listOf("PHYS101 Physics"), studyEvents(monday, repo.load()).map { it.title })

        val afterRestore = repo.clearExceptionOnDate(monday, math)
        assertTrue(afterRestore.exceptions.isEmpty())
        assertEquals(listOf("CS101 Math", "PHYS101 Physics"), studyEvents(monday, repo.load()).map { it.title })
    }

    @Test
    fun `overrideLessonOnDate updates time and room, supports chained move, and clearExceptionOnDate restores original`() {
        val monday = LocalDate.of(2026, 12, 7)
        val math = StudyLesson(weekday = 1, start = "08:30", end = "10:00", title = "CS101 Math", room = "A-101", teacher = "Prof. Ada")
        val storage = FakeStudyStorage()
        val repo = StudyScheduleRepository(storage)
        repo.save(
            StudySchedule(
                semesterStart = "2026-09-14",
                semesterEnd = "2027-02-07",
                lessons = listOf(math)
            )
        )

        // Move to 11:00..12:30 in room C-305
        repo.overrideLessonOnDate(monday, math, newStart = "11:00", newEnd = "12:30", newRoom = "C-305")
        val movedEvents = studyEvents(monday, repo.load())
        assertEquals(1, movedEvents.size)
        assertEquals("2026-12-07T11:00", movedEvents[0].start)
        assertEquals("2026-12-07T12:30", movedEvents[0].end)
        assertEquals("C-305", movedEvents[0].location)
        assertEquals("Prof. Ada", movedEvents[0].subtitle)

        // Chained move from 11:00 to 13:00 in room D-404
        val movedLesson = math.copy(start = "11:00", end = "12:30", room = "C-305")
        repo.overrideLessonOnDate(monday, movedLesson, newStart = "13:00", newEnd = "14:30", newRoom = "D-404")
        val movedTwice = studyEvents(monday, repo.load())
        assertEquals(1, movedTwice.size)
        assertEquals("2026-12-07T13:00", movedTwice[0].start)
        assertEquals("D-404", movedTwice[0].location)

        // Restore using the moved lesson reference restores original 08:30 slot
        val movedTwiceLesson = math.copy(start = "13:00", end = "14:30", room = "D-404")
        val restored = repo.clearExceptionOnDate(monday, movedTwiceLesson)
        assertTrue(restored.exceptions.isEmpty())
        val restoredEvents = studyEvents(monday, repo.load())
        assertEquals(1, restoredEvents.size)
        assertEquals("2026-12-07T08:30", restoredEvents[0].start)
        assertEquals("A-101", restoredEvents[0].location)
    }

    @Test
    fun `toggleHoliday adds and removes date in holidays`() {
        val monday = LocalDate.of(2026, 12, 7)
        val math = StudyLesson(weekday = 1, start = "08:30", end = "10:00", title = "CS101 Math")
        val storage = FakeStudyStorage()
        val repo = StudyScheduleRepository(storage)
        repo.save(
            StudySchedule(
                semesterStart = "2026-09-14",
                semesterEnd = "2027-02-07",
                lessons = listOf(math)
            )
        )

        val withHoliday = repo.toggleHoliday(monday)
        assertEquals(listOf("2026-12-07"), withHoliday.holidays)
        assertTrue(studyEvents(monday, repo.load()).isEmpty())

        val withoutHoliday = repo.toggleHoliday(monday)
        assertTrue(withoutHoliday.holidays.isEmpty())
        assertEquals(listOf("CS101 Math"), studyEvents(monday, repo.load()).map { it.title })
    }

    @Test
    fun `same-day duplicate course titles keep morning lesson canceled when afternoon lesson is overridden and restored`() {
        val monday = LocalDate.of(2026, 12, 7)
        val morning = StudyLesson(weekday = 1, start = "09:00", end = "10:30", title = "COMP101", room = "A-101", teacher = "Prof. Ada")
        val afternoon = StudyLesson(weekday = 1, start = "14:00", end = "15:30", title = "COMP101", room = "A-101", teacher = "Prof. Ada")
        val storage = FakeStudyStorage()
        val repo = StudyScheduleRepository(storage)
        repo.save(
            StudySchedule(
                semesterStart = "2026-09-14",
                semesterEnd = "2027-02-07",
                lessons = listOf(morning, afternoon)
            )
        )

        // Cancel 09:00 and change room of 14:00 (same start slot)
        repo.cancelLessonOnDate(monday, morning)
        repo.overrideLessonOnDate(monday, afternoon, newStart = "14:00", newEnd = "15:30", newRoom = "B-202")

        val afterEditEvents = studyEvents(monday, repo.load())
        assertEquals(1, afterEditEvents.size)
        assertEquals("2026-12-07T14:00", afterEditEvents[0].start)
        assertEquals("B-202", afterEditEvents[0].location)

        // Restore 14:00 -> 14:00 returns to original room A-101, while 09:00 stays canceled
        val editedAfternoon = afternoon.copy(room = "B-202")
        val afterRestore = repo.clearExceptionOnDate(monday, editedAfternoon)
        assertEquals(1, afterRestore.exceptions.size)
        assertTrue(afterRestore.exceptions[0].canceled)
        assertEquals("09:00", afterRestore.exceptions[0].start)

        val restoredEvents = studyEvents(monday, afterRestore)
        assertEquals(1, restoredEvents.size)
        assertEquals("2026-12-07T14:00", restoredEvents[0].start)
        assertEquals("A-101", restoredEvents[0].location)
    }
}
