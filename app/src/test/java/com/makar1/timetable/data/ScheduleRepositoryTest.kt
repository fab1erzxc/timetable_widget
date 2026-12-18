package com.makar1.timetable.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ScheduleRepositoryTest {

    private class FakeStudySource(var schedule: StudySchedule) : StudySource {
        override fun ensureSeeded() {}
        override fun rawJson(): String = ""
        override fun load(): StudySchedule = schedule
        override fun save(text: String): StudySchedule = schedule
        override fun save(schedule: StudySchedule): StudySchedule {
            this.schedule = schedule
            return schedule
        }
        override fun resetToSample() {}
        override suspend fun syncFromFinal(
            student: String,
            password: String,
            semesterStart: LocalDate,
            semesterEnd: LocalDate
        ): FinalSyncResult = FinalSyncResult.Empty
    }

    private class FakeWorkSource : WorkSource {
        var placeId = 10L
        var loginResult = SonlineLoginResult(
            user = SonlineUser(1L, "master", "Master", "tok", 42L, true),
            accountChanged = false
        )
        var fetchResult: WorkFetchResult = WorkFetchResult.Success(emptyMap())

        override suspend fun login(login: String, password: String): SonlineLoginResult = loginResult
        override fun logout() {}
        override fun isLoggedIn(): Boolean = true
        override fun currentLogin(): String = "master"
        override fun places(): List<SonlinePlace> = emptyList()
        override suspend fun loadPlaces(): List<SonlinePlace> = emptyList()
        override fun selectPlace(id: Long, title: String) {
            placeId = id
        }
        override fun currentPlaceId(): Long = placeId
        override suspend fun fetchRange(from: LocalDate, to: LocalDate): WorkFetchResult = fetchResult
    }

    private class InMemorySnapshotStore : SnapshotStore {
        override var snapshotJson: String = ""
    }

    private class FakeExamSource(var exams: List<ExamEntry> = emptyList()) : ExamSource {
        override fun load(): List<ExamEntry> = exams
    }

    @Test
    fun `refresh combines study and work sources into 7-day snapshot and caches it`() = runBlocking {
        val today = LocalDate.of(2026, 12, 9) // Wednesday (weekday = 3)
        val study = FakeStudySource(
            StudySchedule(
                timezone = "Europe/Bucharest",
                semesterStart = "2026-09-14",
                semesterEnd = "2027-02-07",
                lessons = listOf(StudyLesson(weekday = 3, start = "09:00", end = "10:30", title = "CS101"))
            )
        )
        val work = FakeWorkSource().apply {
            fetchResult = WorkFetchResult.Success(
                mapOf(
                    today to listOf(
                        ScheduleEvent(
                            id = "w1",
                            kind = ScheduleEvent.KIND_WORK,
                            title = "Стрижка",
                            start = "${today}T14:00",
                            end = "${today}T15:00"
                        )
                    )
                )
            )
        }
        val store = InMemorySnapshotStore()
        val repo = ScheduleRepository(study, work, store) { today }

        val snapshot = repo.refresh()

        assertTrue(snapshot.sonlineOk)
        assertNull(snapshot.message)
        assertEquals(7, snapshot.week.size)
        assertEquals(listOf("CS101", "Стрижка"), snapshot.events.map { it.title })
        assertTrue(store.snapshotJson.isNotBlank())
        assertEquals(snapshot.events, repo.snapshot().events)
    }

    @Test
    fun `refresh keeps cached work events and stores error message when WorkSource fails`() = runBlocking {
        val today = LocalDate.of(2026, 12, 9)
        val study = FakeStudySource(
            StudySchedule(
                timezone = "Europe/Bucharest",
                semesterStart = "2026-09-14",
                semesterEnd = "2027-02-07",
                lessons = listOf(StudyLesson(weekday = 3, start = "09:00", end = "10:30", title = "CS101"))
            )
        )
        val work = FakeWorkSource().apply {
            fetchResult = WorkFetchResult.Success(
                mapOf(
                    today to listOf(
                        ScheduleEvent(
                            id = "w1",
                            kind = ScheduleEvent.KIND_WORK,
                            title = "Стрижка",
                            client = "Иван",
                            start = "${today}T14:00",
                            end = "${today}T15:00"
                        )
                    )
                )
            )
        }
        val store = InMemorySnapshotStore()
        val repo = ScheduleRepository(study, work, store) { today }

        repo.refresh()
        work.fetchResult = WorkFetchResult.Failure("Sonline: нет сети")
        val offlineSnapshot = repo.refresh()

        assertFalse(offlineSnapshot.sonlineOk)
        assertEquals("Sonline: нет сети", offlineSnapshot.message)
        assertEquals(listOf("CS101", "Стрижка"), offlineSnapshot.events.map { it.title })
        assertEquals("Иван", offlineSnapshot.events[1].client)
    }

    @Test
    fun `selectPlace clears cached snapshot only when switching to another salon`() = runBlocking {
        val today = LocalDate.of(2026, 12, 9)
        val study = FakeStudySource(StudySchedule())
        val work = FakeWorkSource().apply { placeId = 10L }
        val store = InMemorySnapshotStore()
        val repo = ScheduleRepository(study, work, store) { today }

        repo.refresh()
        assertTrue(store.snapshotJson.isNotBlank())

        repo.selectPlace(10L, "Same Salon")
        assertTrue(store.snapshotJson.isNotBlank())

        repo.selectPlace(20L, "Other Salon")
        assertEquals("", store.snapshotJson)
        assertEquals(20L, repo.currentPlaceId())
    }

    @Test
    fun `exam day hides regular lessons while keeping non-canceled exceptions, work, and other days lessons`() = runBlocking {
        val today = LocalDate.of(2026, 12, 9)       // Wednesday (weekday = 3)
        val tomorrow = today.plusDays(1)            // Thursday (weekday = 4)
        val afterSemester = today.plusDays(2)       // Friday (outside semesterEnd)
        val study = FakeStudySource(
            StudySchedule(
                timezone = "Europe/Bucharest",
                semesterStart = "2026-09-14",
                semesterEnd = tomorrow.toString(),
                lessons = listOf(
                    StudyLesson(weekday = 3, start = "09:00", end = "10:30", title = "CS101 INTRO"),
                    StudyLesson(weekday = 4, start = "11:00", end = "12:30", title = "MATH201")
                ),
                exceptions = listOf(
                    StudyException(
                        date = today.toString(),
                        start = "16:00",
                        end = "17:00",
                        title = "Consultation",
                        canceled = false
                    )
                )
            )
        )
        val work = FakeWorkSource().apply {
            fetchResult = WorkFetchResult.Success(
                mapOf(
                    today to listOf(
                        ScheduleEvent(
                            id = "w1",
                            kind = ScheduleEvent.KIND_WORK,
                            title = "Стрижка",
                            start = "${today}T14:00",
                            end = "${today}T15:00"
                        )
                    )
                )
            )
        }
        val exams = FakeExamSource(
            listOf(
                ExamEntry(
                    id = "ex1",
                    date = today.toString(),
                    start = "10:00",
                    end = "12:00",
                    courseCode = "ELEE426",
                    title = "Embedded Systems",
                    room = "CR120"
                ),
                ExamEntry(
                    id = "ex2",
                    date = afterSemester.toString(),
                    start = "09:30",
                    end = "11:30",
                    courseCode = "",
                    title = "Final Project Defense",
                    room = "Hall A"
                )
            )
        )
        val repo = ScheduleRepository(study, work, InMemorySnapshotStore(), exams) { today }

        val snapshot = repo.refresh()

        assertEquals(listOf("ELEE426 Embedded Systems", "Стрижка", "Consultation"), snapshot.events.map { it.title })
        val examEvent = snapshot.events[0]
        assertTrue(examEvent.isExam)
        assertTrue(examEvent.isStudy)
        assertEquals(ScheduleEvent.KIND_STUDY, examEvent.kind)
        assertEquals("CR120", examEvent.location)

        val workEvent = snapshot.events[1]
        assertFalse(workEvent.isExam)
        assertFalse(workEvent.isStudy)

        val exceptionEvent = snapshot.events[2]
        assertFalse(exceptionEvent.isExam)
        assertTrue(exceptionEvent.isStudy)

        // Tomorrow has no exam, so regular Thursday lesson remains visible
        assertEquals(listOf("MATH201"), snapshot.tomorrow.map { it.title })
        assertFalse(snapshot.tomorrow[0].isExam)

        // Exam after semesterEnd is still included in the 7-day week
        assertEquals(listOf("Final Project Defense"), snapshot.week[2].events.map { it.title })
        assertTrue(snapshot.week[2].events[0].isExam)

        // snapshotForToday() applies the exact same exam hiding rule
        val todaySnapshot = repo.snapshotForToday()
        assertEquals(listOf("ELEE426 Embedded Systems", "Стрижка", "Consultation"), todaySnapshot.events.map { it.title })
        assertEquals(listOf("MATH201"), todaySnapshot.tomorrow.map { it.title })
        assertEquals(listOf("Final Project Defense"), todaySnapshot.week[2].events.map { it.title })
    }

    @Test
    fun `refresh separates updatedAt and lastSuccessfulSync across success, failure, and snapshotForToday`() = runBlocking {
        val today = LocalDate.of(2026, 12, 9)
        val study = FakeStudySource(StudySchedule())
        val work = FakeWorkSource()
        val store = InMemorySnapshotStore()
        var nowMillis = 1_000_000L
        val repo = ScheduleRepository(
            studySource = study,
            workSource = work,
            snapshotStore = store,
            todayProvider = { today },
            clockMillis = { nowMillis }
        )

        val okSnapshot = repo.refresh()
        assertTrue(okSnapshot.sonlineOk)
        assertEquals(1_000_000L, okSnapshot.updatedAt)
        assertEquals(1_000_000L, okSnapshot.lastSuccessfulSync)

        nowMillis = 2_000_000L
        work.fetchResult = WorkFetchResult.Failure("Sonline: нет сети")
        val failedSnapshot = repo.refresh()
        assertFalse(failedSnapshot.sonlineOk)
        assertEquals(2_000_000L, failedSnapshot.updatedAt)
        assertEquals(1_000_000L, failedSnapshot.lastSuccessfulSync)

        val localSnapshot = repo.snapshotForToday()
        assertEquals(2_000_000L, localSnapshot.updatedAt)
        assertEquals(1_000_000L, localSnapshot.lastSuccessfulSync)
    }

    @Test
    fun `ScheduleEvent centralizes cancellation rules, time parsing, and ignores legacy color field`() {
        val canceledByClient = ScheduleEvent(
            id = "w1",
            kind = ScheduleEvent.KIND_WORK,
            title = "Стрижка",
            start = "2026-12-09T14:00",
            end = "2026-12-09T15:00",
            statusCode = ScheduleEvent.STATUS_CANCELED_CLIENT
        )
        val canceledBySalon = canceledByClient.copy(statusCode = ScheduleEvent.STATUS_CANCELED_SALON)
        val active = canceledByClient.copy(statusCode = 10)

        assertTrue(canceledByClient.isCanceled)
        assertTrue(canceledBySalon.isCanceled)
        assertFalse(active.isCanceled)
        assertEquals(java.time.LocalDateTime.of(2026, 12, 9, 14, 0), active.startDateTime())
        assertEquals(java.time.LocalDateTime.of(2026, 12, 9, 15, 0), active.endDateTime())

        val legacyJson = """{"date":"2026-12-09","updatedAt":5000,"sonlineOk":true,"events":[{"id":"w1","kind":"WORK","title":"Стрижка","start":"2026-12-09T14:00","end":"2026-12-09T15:00","color":14251782}]}"""
        val store = InMemorySnapshotStore().apply { snapshotJson = legacyJson }
        val repo = ScheduleRepository(FakeStudySource(StudySchedule()), FakeWorkSource(), store)
        val decoded = repo.snapshot()
        assertEquals(1, decoded.events.size)
        assertEquals(0L, decoded.lastSuccessfulSync)
        assertEquals(5000L, decoded.effectiveLastSync)
    }
}
