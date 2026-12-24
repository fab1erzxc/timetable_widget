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

    @Test
    fun `first sync is silent, subsequent risk deterioration and Absent transition emit grouped notification, same-band growth and improvement stay silent`() = runBlocking {
        var response = FinalAttendanceSnapshot(
            items = listOf(
                CourseAttendance("CMPE321", "MICROPROCESSORS", 10, AttendanceStatus.PRESENT),
                CourseAttendance("MATH101", "CALCULUS", 22, AttendanceStatus.PRESENT),
                CourseAttendance("PHYS122", "PHYSICS-II", 30, AttendanceStatus.PRESENT),
                CourseAttendance("ENG101", "ENGLISH", 35, AttendanceStatus.ABSENT)
            )
        )
        val creds = InMemoryFinalCredentialsStore("2503070080", "secret")
        val cache = InMemoryAttendanceCacheStore()
        val baseline = InMemoryAttendanceBaselineStore()
        val notifications = mutableListOf<List<AttendanceRiskChange>>()
        val repo = AttendanceRepository(
            attendanceClient = FinalAttendanceClient { _, _ -> response },
            credentialsStore = creds,
            cacheStore = cache,
            baselineStore = baseline,
            notifier = AttendanceRiskNotifier { notifications += it },
            notificationsEnabled = { true },
            clockMillis = { 1_700_000_000_000L }
        )

        // First sync: silent baseline even though some courses are already WARNING/ALERT/ABSENT
        repo.sync()
        assertTrue(notifications.isEmpty())
        assertEquals("2503070080", baseline.load()?.studentLogin)

        // Same-band percentage growth (MATH101 22% -> 27% still WARNING; CMPE321 10% -> 18% still NORMAL;
        // ENG101 35% -> 39% still ABSENT) and improvement (PHYS122 30% -> 25% ALERT -> WARNING) -> silent
        response = FinalAttendanceSnapshot(
            items = listOf(
                CourseAttendance("CMPE321", "MICROPROCESSORS", 18, AttendanceStatus.PRESENT),
                CourseAttendance("MATH101", "CALCULUS", 27, AttendanceStatus.PRESENT),
                CourseAttendance("PHYS122", "PHYSICS-II", 25, AttendanceStatus.PRESENT),
                CourseAttendance("ENG101", "ENGLISH", 39, AttendanceStatus.ABSENT)
            )
        )
        repo.sync()
        assertTrue(notifications.isEmpty())

        // Deterioration across multiple courses in one sync -> grouped into a single notification:
        // CMPE321: NORMAL (18%) -> WARNING (21%)
        // MATH101: WARNING (27%) -> ALERT (30%)
        // PHYS122: WARNING (25%, PRESENT) -> ALERT (32%, ABSENT)
        response = FinalAttendanceSnapshot(
            items = listOf(
                CourseAttendance("cmpe 321", "MICROPROCESSORS", 21, AttendanceStatus.PRESENT),
                CourseAttendance("MATH101", "CALCULUS", 30, AttendanceStatus.PRESENT),
                CourseAttendance("PHYS122", "PHYSICS-II", 32, AttendanceStatus.ABSENT),
                CourseAttendance("ENG101", "ENGLISH", 39, AttendanceStatus.ABSENT)
            )
        )
        repo.sync()
        assertEquals(1, notifications.size)
        val batch = notifications.single()
        assertEquals(listOf("cmpe 321", "MATH101", "PHYS122"), batch.map { it.courseCode })
        assertEquals(AttendanceRisk.NORMAL, batch[0].previousRisk)
        assertEquals(AttendanceRisk.WARNING, batch[0].newRisk)
        assertEquals(AttendanceRisk.WARNING, batch[1].previousRisk)
        assertEquals(AttendanceRisk.ALERT, batch[1].newRisk)
        assertEquals(AttendanceStatus.ABSENT, batch[2].newStatus)

        // Formal transition PRESENT -> ABSENT while already in ALERT (MATH101 30% PRESENT -> 32% ABSENT) -> notifies
        response = FinalAttendanceSnapshot(
            items = listOf(
                CourseAttendance("CMPE321", "MICROPROCESSORS", 21, AttendanceStatus.PRESENT),
                CourseAttendance("MATH101", "CALCULUS", 32, AttendanceStatus.ABSENT),
                CourseAttendance("PHYS122", "PHYSICS-II", 32, AttendanceStatus.ABSENT),
                CourseAttendance("ENG101", "ENGLISH", 39, AttendanceStatus.ABSENT)
            )
        )
        repo.sync()
        assertEquals(2, notifications.size)
        val absentChange = notifications.last().single()
        assertEquals("MATH101", absentChange.courseCode)
        assertEquals(AttendanceStatus.PRESENT, absentChange.previousStatus)
        assertEquals(AttendanceStatus.ABSENT, absentChange.newStatus)
    }

    @Test
    fun `switching student establishes silent baseline and clearLocalData wipes baseline`() = runBlocking {
        var response = FinalAttendanceSnapshot(
            items = listOf(CourseAttendance("CS101", "INTRO", 10, AttendanceStatus.PRESENT))
        )
        val creds = InMemoryFinalCredentialsStore("2503070080", "secret")
        val cache = InMemoryAttendanceCacheStore()
        val baseline = InMemoryAttendanceBaselineStore()
        val notifications = mutableListOf<List<AttendanceRiskChange>>()
        val repo = AttendanceRepository(
            attendanceClient = FinalAttendanceClient { _, _ -> response },
            credentialsStore = creds,
            cacheStore = cache,
            baselineStore = baseline,
            notifier = AttendanceRiskNotifier { notifications += it }
        )

        repo.sync()
        assertTrue(notifications.isEmpty())

        // Switch student: new student already has ALERT/ABSENT -> silent baseline, no alert
        creds.finalStudent = "2503079999"
        response = FinalAttendanceSnapshot(
            items = listOf(CourseAttendance("CS101", "INTRO", 35, AttendanceStatus.ABSENT))
        )
        repo.sync()
        assertTrue(notifications.isEmpty())
        assertEquals("2503079999", baseline.load()?.studentLogin)

        // clearLocalData clears both cache and baseline
        repo.clearLocalData()
        assertNull(cache.load())
        assertNull(baseline.load())
    }

    @Test
    fun `disabled notifications suppress alert while silently updating baseline so re-enabling does not burst`() = runBlocking {
        var response = FinalAttendanceSnapshot(
            items = listOf(CourseAttendance("CS101", "INTRO", 10, AttendanceStatus.PRESENT))
        )
        var enabled = true
        val creds = InMemoryFinalCredentialsStore("2503070080", "secret")
        val cache = InMemoryAttendanceCacheStore()
        val baseline = InMemoryAttendanceBaselineStore()
        val notifications = mutableListOf<List<AttendanceRiskChange>>()
        val repo = AttendanceRepository(
            attendanceClient = FinalAttendanceClient { _, _ -> response },
            credentialsStore = creds,
            cacheStore = cache,
            baselineStore = baseline,
            notifier = AttendanceRiskNotifier { notifications += it },
            notificationsEnabled = { enabled }
        )

        // Initial baseline
        repo.sync()
        assertTrue(notifications.isEmpty())

        // Disable notifications and deteriorate to ALERT
        enabled = false
        response = FinalAttendanceSnapshot(
            items = listOf(CourseAttendance("CS101", "INTRO", 34, AttendanceStatus.ABSENT))
        )
        repo.syncSilently()
        assertTrue(notifications.isEmpty())
        assertEquals(34, baseline.load()?.snapshot?.items?.single()?.absenteeismPercent)

        // Re-enable notifications with same data -> no stale burst
        enabled = true
        repo.syncSilently()
        assertTrue(notifications.isEmpty())
    }
}
