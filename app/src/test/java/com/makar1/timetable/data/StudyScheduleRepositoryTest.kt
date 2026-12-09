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
}
