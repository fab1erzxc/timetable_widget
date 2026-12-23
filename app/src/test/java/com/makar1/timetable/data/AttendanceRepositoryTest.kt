package com.makar1.timetable.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AttendanceRepositoryTest {

    @Test
    fun `sync skips missing credentials, caches fetched snapshot with timestamp, and preserves cache on error`() = runBlocking {
        var fetchCalls = 0
        var errorToThrow: Exception? = null
        var response = FinalAttendanceSnapshot(
            items = listOf(
                CourseAttendance("CMPE321", "MICROPROCESSORS", 21, AttendanceStatus.PRESENT, "2026", "Fall"),
                CourseAttendance("PHYS122", "PHYSICS-II", 37, AttendanceStatus.ABSENT, "2026", "Fall")
            ),
            source = AttendanceSource.BASIC_AUTH
        )
        val client = FinalAttendanceClient { _, _ ->
            fetchCalls++
            errorToThrow?.let { throw it }
            response
        }
        val creds = InMemoryFinalCredentialsStore()
        val cache = InMemoryAttendanceCacheStore()
        var now = 1_700_000_000_000L
        val repo = AttendanceRepository(
            attendanceClient = client,
            credentialsStore = creds,
            cacheStore = cache,
            clockMillis = { now }
        )

        // No credentials -> no network call
        assertNull(repo.sync())
        assertNull(repo.syncSilently())
        assertEquals(0, fetchCalls)

        // With credentials -> fetches, stamps updatedAt, caches
        creds.finalStudent = "2503070080"
        creds.finalPassword = "secret"
        val loaded = repo.sync()
        assertNotNull(loaded)
        assertEquals(1, fetchCalls)
        assertEquals(1_700_000_000_000L, loaded!!.updatedAt)
        assertEquals(2, loaded.items.size)
        assertEquals(loaded, cache.load())

        // AUTH_REQUIRED during sync throws but preserves cached snapshot
        now = 1_700_000_500_000L
        errorToThrow = FinalAttendanceParser.authRequiredException("Access Denied", 200)
        var caughtAuth: ApiException? = null
        try {
            repo.sync()
        } catch (e: ApiException) {
            caughtAuth = e
        }
        assertNotNull(caughtAuth)
        assertEquals(FinalAttendanceParser.CODE_AUTH_REQUIRED, caughtAuth!!.code)
        assertEquals(1_700_000_000_000L, cache.load()?.updatedAt)
        assertEquals(2, cache.load()?.items?.size)

        // Network failure during syncSilently returns null and preserves cached snapshot
        errorToThrow = IOException("timeout")
        assertNull(repo.syncSilently())
        assertEquals(1_700_000_000_000L, cache.load()?.updatedAt)

        // Clear local data wipes attendance cache
        repo.clearLocalData()
        assertNull(cache.load())
    }

    @Test
    fun `attendance cache stays completely independent of grades sync success or failure`() = runBlocking {
        val creds = InMemoryFinalCredentialsStore("2503070080", "secret")
        val gradesCache = InMemoryGradesCacheStore()
        val gradesBaseline = InMemoryGradesBaselineStore()
        val attendanceCache = InMemoryAttendanceCacheStore(
            FinalAttendanceSnapshot(
                items = listOf(CourseAttendance("PHYS122", "PHYSICS-II", 37, AttendanceStatus.ABSENT)),
                updatedAt = 1_700_000_111_000L
            )
        )

        var gradesShouldFail = false
        val gradesRepo = GradesRepository(
            gradesClient = { _, _ ->
                if (gradesShouldFail) throw ApiException("net", "down", 503)
                FinalGradesSnapshot(
                    studentName = "ALI VELI",
                    courses = listOf(CourseGrades(1L, "PHYS122", "PHYSICS-II"))
                )
            },
            credentialsStore = creds,
            cacheStore = gradesCache,
            baselineStore = gradesBaseline,
            notifier = GradeNotifier {},
            clockMillis = { 1_700_000_222_000L }
        )

        // Grades sync succeeds -> attendance cache untouched
        assertNotNull(gradesRepo.sync())
        assertEquals(1_700_000_111_000L, attendanceCache.load()?.updatedAt)
        assertEquals(1, attendanceCache.load()?.items?.size)

        // Grades sync fails -> attendance cache untouched
        gradesShouldFail = true
        assertNull(gradesRepo.syncSilently())
        assertEquals(1_700_000_111_000L, attendanceCache.load()?.updatedAt)
        assertTrue(attendanceCache.load()!!.items.single().courseCode == "PHYS122")
    }

    @Test
    fun `sync drops response without resurrecting cache when credentials are cleared or student changes in-flight`() = runBlocking {
        val creds = InMemoryFinalCredentialsStore("2503070080", "secret")
        val cache = InMemoryAttendanceCacheStore()

        // Case 1: credentials cleared while fetchAttendance is in-flight
        val logoutRepo = AttendanceRepository(
            attendanceClient = FinalAttendanceClient { _, _ ->
                creds.clearFinal()
                cache.clear()
                FinalAttendanceSnapshot(
                    items = listOf(CourseAttendance("PHYS122", "PHYSICS-II", 37, AttendanceStatus.ABSENT)),
                    updatedAt = 1_700_000_100_000L
                )
            },
            credentialsStore = creds,
            cacheStore = cache
        )
        assertNull(logoutRepo.sync())
        assertNull(cache.load())

        // Case 2: student changed while fetchAttendance is in-flight
        creds.finalStudent = "2503070080"
        creds.finalPassword = "secret"
        val switchRepo = AttendanceRepository(
            attendanceClient = FinalAttendanceClient { _, _ ->
                creds.finalStudent = "2503079999"
                creds.finalPassword = "other"
                cache.clear()
                FinalAttendanceSnapshot(
                    items = listOf(CourseAttendance("PHYS122", "PHYSICS-II", 37, AttendanceStatus.ABSENT)),
                    updatedAt = 1_700_000_200_000L
                )
            },
            credentialsStore = creds,
            cacheStore = cache
        )
        assertNull(switchRepo.sync())
        assertNull(cache.load())
    }

    @Test
    fun `sync preserves existing non-empty cache when incoming snapshot is empty`() = runBlocking {
        val existing = FinalAttendanceSnapshot(
            items = listOf(CourseAttendance("PHYS122", "PHYSICS-II", 37, AttendanceStatus.ABSENT)),
            updatedAt = 1_700_000_100_000L
        )
        val creds = InMemoryFinalCredentialsStore("2503070080", "secret")
        val cache = InMemoryAttendanceCacheStore(existing)
        val repo = AttendanceRepository(
            attendanceClient = FinalAttendanceClient { _, _ ->
                FinalAttendanceSnapshot(items = emptyList(), updatedAt = 1_700_000_200_000L)
            },
            credentialsStore = creds,
            cacheStore = cache,
            clockMillis = { 1_700_000_200_000L }
        )

        val result = repo.sync()
        assertEquals(existing, result)
        assertEquals(existing, cache.load())
    }
}
