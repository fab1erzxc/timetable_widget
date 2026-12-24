package com.makar1.timetable.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GradesRepositoryTest {

    @Test
    fun `first sync records baseline silently and subsequent diff notifies once per change`() = runBlocking {
        val initialSnapshot = FinalGradesSnapshot(
            studentName = "ALI VELI",
            gano = "3.50",
            courses = listOf(
                CourseGrades(
                    id = 101L,
                    code = "AINE301",
                    title = "BASIC SEARCH METHODS",
                    items = listOf(GradeItem("Midterm", "77"), GradeItem("Final", null)),
                    letterGrade = null
                )
            )
        )
        val updatedSnapshot = FinalGradesSnapshot(
            studentName = "ALI VELI",
            gano = "3.65",
            courses = listOf(
                CourseGrades(
                    id = 101L,
                    code = "AINE301",
                    title = "BASIC SEARCH METHODS",
                    items = listOf(GradeItem("Midterm", "77"), GradeItem("Final", "0")),
                    letterGrade = "CB"
                )
            )
        )

        var currentResponse = initialSnapshot
        val client = FinalGradesClient { _, _ -> currentResponse }
        val creds = InMemoryFinalCredentialsStore("2503070080", "pass123")
        val cache = InMemoryGradesCacheStore()
        val baseline = InMemoryGradesBaselineStore()
        val notifiedBatches = mutableListOf<List<GradeChange>>()
        val notifier = GradeNotifier { changes -> notifiedBatches += changes }

        val repo = GradesRepository(
            gradesClient = client,
            credentialsStore = creds,
            cacheStore = cache,
            baselineStore = baseline,
            notifier = notifier,
            clockMillis = { 1_700_000_000_000L }
        )

        // 1. First sync: silent baseline, no notifications
        val first = repo.sync()
        assertNotNull(first)
        assertEquals(0, notifiedBatches.size)
        assertEquals(1_700_000_000_000L, cache.load()?.updatedAt)
        assertEquals("2503070080", baseline.load()?.studentLogin)

        // 2. Second sync with identical grades: still no notifications
        repo.sync()
        assertEquals(0, notifiedBatches.size)

        // 3. Third sync with new score "0" and letter grade "CB": notifies once
        currentResponse = updatedSnapshot
        repo.sync()
        assertEquals(1, notifiedBatches.size)
        assertEquals(
            listOf(
                GradeChange(101L, "AINE301", "BASIC SEARCH METHODS", "Final", "0", null),
                GradeChange(101L, "AINE301", "BASIC SEARCH METHODS", GradeDiffDetector.LETTER_GRADE_LABEL, "CB", null)
            ),
            notifiedBatches.single()
        )

        // 4. Fourth sync with same updatedSnapshot: no duplicate notification
        repo.sync()
        assertEquals(1, notifiedBatches.size)
    }

    @Test
    fun `syncSilently ignores errors, skips missing credentials, and resets baseline when student changes`() = runBlocking {
        var shouldFail = false
        var response = FinalGradesSnapshot(
            studentName = "STUDENT ONE",
            courses = listOf(
                CourseGrades(1L, "CS101", "INTRO", items = listOf(GradeItem("Midterm", "80")))
            )
        )
        val client = FinalGradesClient { _, _ ->
            if (shouldFail) throw ApiException("net", "timeout", 503)
            response
        }
        val creds = InMemoryFinalCredentialsStore()
        val cache = InMemoryGradesCacheStore()
        val baseline = InMemoryGradesBaselineStore()
        val notifiedBatches = mutableListOf<List<GradeChange>>()
        val repo = GradesRepository(
            gradesClient = client,
            credentialsStore = creds,
            cacheStore = cache,
            baselineStore = baseline,
            notifier = GradeNotifier { notifiedBatches += it },
            clockMillis = { 1_700_000_000_000L }
        )

        // No credentials -> no-op
        assertNull(repo.syncSilently())
        assertNull(baseline.load())

        // Connect first student -> silent baseline
        creds.finalStudent = "1001"
        creds.finalPassword = "pw1"
        assertNotNull(repo.syncSilently())
        assertEquals(0, notifiedBatches.size)

        // Network failure during syncSilently -> returns null, keeps baseline & cache intact
        shouldFail = true
        assertNull(repo.syncSilently())
        assertEquals("STUDENT ONE", cache.load()?.studentName)
        assertEquals("1001", baseline.load()?.studentLogin)

        // Switch to a different student -> silent baseline again (no diff against old student)
        shouldFail = false
        creds.finalStudent = "1002"
        creds.finalPassword = "pw2"
        response = FinalGradesSnapshot(
            studentName = "STUDENT TWO",
            courses = listOf(
                CourseGrades(2L, "MATH101", "CALCULUS", items = listOf(GradeItem("Midterm", "95")))
            )
        )
        assertNotNull(repo.syncSilently())
        assertEquals(0, notifiedBatches.size)
        assertEquals("1002", baseline.load()?.studentLogin)
    }

    @Test
    fun `disabled notifications still update cache and baseline silently without stale burst on re-enable`() = runBlocking {
        val snap1 = FinalGradesSnapshot(
            studentName = "ALI VELI",
            gano = "3.50",
            courses = listOf(
                CourseGrades(101L, "AINE301", "SEARCH", items = listOf(GradeItem("Midterm", "70")))
            )
        )
        val snap2 = FinalGradesSnapshot(
            studentName = "ALI VELI",
            gano = "3.60",
            courses = listOf(
                CourseGrades(101L, "AINE301", "SEARCH", items = listOf(GradeItem("Midterm", "70"), GradeItem("Final", "85")))
            )
        )
        val snap3 = FinalGradesSnapshot(
            studentName = "ALI VELI",
            gano = "3.70",
            courses = listOf(
                CourseGrades(101L, "AINE301", "SEARCH", items = listOf(GradeItem("Midterm", "70"), GradeItem("Final", "90")))
            )
        )

        var current = snap1
        var notifyAllowed = true
        val cache = InMemoryGradesCacheStore()
        val baseline = InMemoryGradesBaselineStore()
        val notifiedBatches = mutableListOf<List<GradeChange>>()
        val repo = GradesRepository(
            gradesClient = FinalGradesClient { _, _ -> current },
            credentialsStore = InMemoryFinalCredentialsStore("2503070080", "pass123"),
            cacheStore = cache,
            baselineStore = baseline,
            notifier = GradeNotifier { notifiedBatches += it },
            notificationsEnabled = { notifyAllowed },
            clockMillis = { 1_700_000_000_000L }
        )

        // Initial baseline captured silently
        repo.sync()
        assertEquals(0, notifiedBatches.size)

        // Disable grade notifications (or master toggle) and sync new grade
        notifyAllowed = false
        current = snap2
        repo.sync()
        assertEquals(0, notifiedBatches.size)
        assertEquals("85", cache.load()?.courses?.single()?.items?.last()?.score)
        assertEquals("85", baseline.load()?.snapshot?.courses?.single()?.items?.last()?.score)

        // Re-enable notifications and sync same snapshot -> no stale burst
        notifyAllowed = true
        repo.sync()
        assertEquals(0, notifiedBatches.size)

        // New change after re-enable -> notifies only the new delta (85 -> 90)
        current = snap3
        repo.sync()
        assertEquals(1, notifiedBatches.size)
        assertEquals(
            listOf(GradeChange(101L, "AINE301", "SEARCH", "Final", "90", "85")),
            notifiedBatches.single()
        )
    }
}
