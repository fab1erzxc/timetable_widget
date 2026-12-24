package com.makar1.timetable.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class ExamRepositoryTest {

    private class FakeStudyStorage(var text: String? = null) : StudyFileStorage {
        override fun readText(): String = text ?: error("missing")
        override fun writeText(content: String) { text = content }
        override fun seedFromAsset() { if (text == null) text = "{}" }
        override fun resetFromAsset() { text = """{"lessons":[]}""" }
    }

    @Test
    fun `adds, sorts, and deletes manual exams with time normalization and validation`() {
        val storage = InMemoryExamFileStorage()
        val repo = ExamRepository(storage)

        assertTrue(repo.load().isEmpty())

        val afterFirst = repo.add(
            ExamEntry(
                date = "2027-01-20",
                start = "14:00",
                end = "16:00",
                courseCode = "MATH201",
                title = "Linear Algebra",
                room = "B105"
            )
        )
        assertEquals(1, afterFirst.size)
        assertTrue(afterFirst[0].id.isNotBlank())
        assertEquals(ExamEntry.SOURCE_MANUAL, afterFirst[0].source)

        val afterSecond = repo.add(
            ExamEntry(
                date = "2027-01-18",
                start = "9:30",
                end = "",
                courseCode = "CS101",
                title = "Algorithms",
                room = "CR120"
            )
        )
        assertEquals(2, afterSecond.size)
        assertEquals(listOf("2027-01-18", "2027-01-20"), afterSecond.map { it.date })
        assertEquals("09:30", afterSecond[0].start)
        assertEquals("09:30", afterSecond[0].end)

        val afterDelete = repo.delete(afterSecond[0].id)
        assertEquals(1, afterDelete.size)
        assertEquals("Linear Algebra", afterDelete[0].title)
    }

    @Test
    fun `updates existing exam in place keeping id and source and re-sorting by new date and time`() {
        val repo = ExamRepository(InMemoryExamFileStorage())
        val initial = repo.add(
            ExamEntry(
                id = "exam-keep-id",
                date = "2027-01-20",
                start = "14:00",
                end = "16:00",
                courseCode = "MATH201",
                title = "Linear Algebra",
                room = "B105",
                source = ExamEntry.SOURCE_MANUAL
            )
        )
        repo.add(
            ExamEntry(
                id = "exam-other",
                date = "2027-01-19",
                start = "10:00",
                end = "12:00",
                courseCode = "CS101",
                title = "Algorithms",
                room = "CR120"
            )
        )

        val updated = repo.update(
            ExamEntry(
                id = initial[0].id,
                date = "2027-01-18",
                start = "9:15",
                end = "11:00",
                courseCode = "MATH201",
                title = "Linear Algebra Final",
                room = "A202"
            )
        )

        assertEquals(2, updated.size)
        assertEquals(listOf("exam-keep-id", "exam-other"), updated.map { it.id })
        val edited = updated[0]
        assertEquals("exam-keep-id", edited.id)
        assertEquals("2027-01-18", edited.date)
        assertEquals("09:15", edited.start)
        assertEquals("11:00", edited.end)
        assertEquals("Linear Algebra Final", edited.title)
        assertEquals("A202", edited.room)
        assertEquals(ExamEntry.SOURCE_MANUAL, edited.source)
    }

    @Test
    fun `update rejects unknown or blank id without modifying stored exams`() {
        val repo = ExamRepository(InMemoryExamFileStorage())
        repo.add(
            ExamEntry(
                id = "exam-1",
                date = "2027-01-20",
                start = "14:00",
                end = "16:00",
                title = "Linear Algebra"
            )
        )

        val missingId = runCatching {
            repo.update(ExamEntry(id = "exam-unknown", date = "2027-01-21", start = "10:00", title = "Other"))
        }
        val blankId = runCatching {
            repo.update(ExamEntry(id = "  ", date = "2027-01-21", start = "10:00", title = "Other"))
        }

        assertTrue(missingId.isFailure)
        assertTrue(blankId.isFailure)
        assertEquals(1, repo.load().size)
        assertEquals("exam-1", repo.load()[0].id)
    }

    @Test
    fun `rejects invalid exam date, time, range, or empty subject`() {
        val repo = ExamRepository(InMemoryExamFileStorage())

        val badDate = runCatching {
            repo.add(ExamEntry(date = "18-01-2027", start = "09:00", title = "Math"))
        }
        assertTrue(badDate.isFailure)

        val badStart = runCatching {
            repo.add(ExamEntry(date = "2027-01-18", start = "25:99", title = "Math"))
        }
        assertTrue(badStart.isFailure)

        val badRange = runCatching {
            repo.add(ExamEntry(date = "2027-01-18", start = "12:00", end = "10:00", title = "Math"))
        }
        assertTrue(badRange.isFailure)

        val emptyTitle = runCatching {
            repo.add(ExamEntry(date = "2027-01-18", start = "09:00", courseCode = "", title = ""))
        }
        assertTrue(emptyTitle.isFailure)
        assertTrue(repo.load().isEmpty())
    }

    @Test
    fun `imports JSON array or object without losing manual exams and deduplicates re-imports`() {
        val repo = ExamRepository(InMemoryExamFileStorage())
        repo.add(
            ExamEntry(
                id = "manual-1",
                date = "2027-01-17",
                start = "10:00",
                end = "11:30",
                courseCode = "PHYS101",
                title = "Physics",
                room = "Lab 2"
            )
        )

        val arrayJson = """
            [
              {
                "date": "2027-01-19",
                "start": "9:00",
                "end": "11:00",
                "courseCode": "CS101",
                "title": "Algorithms",
                "room": "CR120"
              }
            ]
        """.trimIndent()
        val firstImport = repo.importJson(arrayJson)
        assertEquals(1, firstImport.importedCount)
        assertEquals(2, firstImport.exams.size)
        assertEquals(ExamEntry.SOURCE_MANUAL, firstImport.exams[0].source)
        assertEquals(ExamEntry.SOURCE_IMPORT, firstImport.exams[1].source)

        val wrappedJson = """
            {
              "exams": [
                {
                  "date": "2027-01-19",
                  "start": "09:00",
                  "end": "11:00",
                  "courseCode": "CS101",
                  "title": "Algorithms",
                  "room": "CR125"
                },
                {
                  "date": "2027-01-21",
                  "start": "13:00",
                  "end": "15:00",
                  "title": "Ethics"
                }
              ]
            }
        """.trimIndent()
        val secondImport = repo.importJson(wrappedJson)
        assertEquals(2, secondImport.importedCount)
        assertEquals(3, secondImport.exams.size)
        assertEquals("Physics", secondImport.exams[0].title)
        assertEquals(ExamEntry.SOURCE_MANUAL, secondImport.exams[0].source)
        assertEquals("CR125", secondImport.exams[1].room)
        assertEquals(ExamEntry.SOURCE_IMPORT, secondImport.exams[1].source)
        assertEquals("Ethics", secondImport.exams[2].title)
        assertEquals(ExamEntry.SOURCE_IMPORT, secondImport.exams[2].source)
    }

    @Test
    fun `study schedule import, reset, and Final sync never erase stored exams`() = runBlocking {
        val studyStorage = FakeStudyStorage()
        val studyRepo = StudyScheduleRepository(studyStorage) { _, _ ->
            FinalSchedule(
                student = FinalStudent("1", "Student", "CS", "1"),
                slots = listOf(
                    FinalSlot(
                        title = "CS101 Section 1",
                        location = "A101",
                        notes = "Prof",
                        start = LocalDateTime.of(2026, 12, 7, 9, 0),
                        end = LocalDateTime.of(2026, 12, 7, 10, 30)
                    )
                ),
                courses = mapOf("CS101" to "Algorithms")
            )
        }
        val examRepo = ExamRepository(InMemoryExamFileStorage())
        examRepo.add(
            ExamEntry(
                date = "2027-01-18",
                start = "10:00",
                end = "12:00",
                courseCode = "CS101",
                title = "Algorithms",
                room = "CR120"
            )
        )

        studyRepo.save("""{"semesterStart":"2026-09-14","semesterEnd":"2027-02-07","lessons":[]}""")
        studyRepo.resetToSample()
        studyRepo.syncFromFinal("student", "pass", LocalDate.of(2026, 9, 14), LocalDate.of(2027, 2, 7))

        val remainingExams = examRepo.load()
        assertEquals(1, remainingExams.size)
        assertEquals("Algorithms", remainingExams[0].title)
    }
}
