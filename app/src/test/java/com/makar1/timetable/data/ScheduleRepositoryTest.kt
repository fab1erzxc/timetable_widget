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
        override var lastMessage: String = ""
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
        assertEquals("", store.lastMessage)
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
        assertEquals("Sonline: нет сети", store.lastMessage)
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
}
