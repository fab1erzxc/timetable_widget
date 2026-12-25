package com.makar1.timetable.ui.grades

import com.makar1.timetable.data.ApiException
import com.makar1.timetable.data.AttendanceRisk
import com.makar1.timetable.data.AttendanceStatus
import com.makar1.timetable.data.CourseAttendance
import com.makar1.timetable.data.CourseCalculationResult
import com.makar1.timetable.data.CourseCardGoalSummary
import com.makar1.timetable.data.CourseCardGoalTone
import com.makar1.timetable.data.CourseGrades
import com.makar1.timetable.data.FinalAttendanceClient
import com.makar1.timetable.data.FinalAttendanceParser
import com.makar1.timetable.data.FinalAttendanceSnapshot
import com.makar1.timetable.data.FinalGradesClient
import com.makar1.timetable.data.FinalGradesParser
import com.makar1.timetable.data.FinalGradesSnapshot
import com.makar1.timetable.data.GradeChange
import com.makar1.timetable.data.GradeItem
import com.makar1.timetable.data.GradeNotifier
import com.makar1.timetable.data.InMemoryAttendanceCacheStore
import com.makar1.timetable.data.InMemoryCourseWeightsStore
import com.makar1.timetable.data.InMemoryFinalCredentialsStore
import com.makar1.timetable.data.InMemoryGradesBaselineStore
import com.makar1.timetable.data.InMemoryGradesCacheStore
import com.makar1.timetable.data.InMemoryGradesPreferences
import com.makar1.timetable.data.TargetStatus
import com.makar1.timetable.data.WeightPreset
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GradesViewModelTest {

    private fun testScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Test
    fun `without credentials refresh does not call client and reload clears cached snapshot`() = runBlocking {
        var fetchCalls = 0
        val client = FinalGradesClient { _, _ ->
            fetchCalls++
            FinalGradesSnapshot()
        }
        val creds = InMemoryFinalCredentialsStore()
        val cache = InMemoryGradesCacheStore(
            FinalGradesSnapshot(studentName = "Old", gano = "3.50")
        )
        val vm = GradesViewModel(
            gradesClient = client,
            credentialsStore = creds,
            cacheStore = cache,
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        assertFalse(vm.uiState.value.hasCredentials)
        assertNull(vm.uiState.value.snapshot)

        vm.refresh()
        assertEquals(0, fetchCalls)
        assertFalse(vm.uiState.value.isLoading)
    }

    @Test
    fun `refresh loads grades, caches result, handles payment error and credential logout`() = runBlocking {
        val creds = InMemoryFinalCredentialsStore("2503070080", "pass123")
        val cache = InMemoryGradesCacheStore()
        val gate = CompletableDeferred<FinalGradesSnapshot>()
        val client = FinalGradesClient { _, _ -> gate.await() }

        val vm = GradesViewModel(
            gradesClient = client,
            credentialsStore = creds,
            cacheStore = cache,
            clockMillis = { 1_700_000_000_000L },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        assertTrue(vm.uiState.value.hasCredentials)
        assertEquals("2503070080", vm.uiState.value.studentLogin)

        vm.refreshIfNeeded()
        assertTrue(vm.uiState.value.isLoading)

        val loaded = FinalGradesSnapshot(
            studentName = "ALI VELI",
            gano = "3.77",
            semesterLabel = "2026-2027 · Güz",
            courses = listOf(
                CourseGrades(
                    id = 101L,
                    code = "AINE301",
                    title = "BASIC SEARCH METHODS",
                    items = listOf(GradeItem("Midterm", "77"), GradeItem("Final", null)),
                    letterGrade = "BA"
                )
            )
        )
        gate.complete(loaded)

        val ready = vm.uiState.value
        assertFalse(ready.isLoading)
        assertNull(ready.errorMessage)
        assertFalse(ready.isPaymentError)
        assertEquals("3.77", ready.snapshot?.gano)
        assertEquals(1_700_000_000_000L, ready.snapshot?.updatedAt)
        assertEquals("3.77", cache.load()?.gano)

        // Payment error surfaces user-friendly payment flag & message
        val debtVm = GradesViewModel(
            gradesClient = { _, _ ->
                throw ApiException("final-payment", FinalGradesParser.PAYMENT_REQUIRED_MESSAGE, 402)
            },
            credentialsStore = creds,
            cacheStore = cache,
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )
        debtVm.refresh()
        assertFalse(debtVm.uiState.value.isLoading)
        assertTrue(debtVm.uiState.value.isPaymentError)
        assertEquals(FinalGradesParser.PAYMENT_REQUIRED_MESSAGE, debtVm.uiState.value.errorMessage)

        // Switching student login without explicit logout clears old snapshot and cache
        creds.finalStudent = "2503070080"
        creds.finalPassword = "pass123"
        vm.reload()
        vm.refreshIfNeeded()
        assertEquals("3.77", vm.uiState.value.snapshot?.gano)

        creds.finalStudent = "2503079999"
        creds.finalPassword = "other"
        vm.reload()
        assertEquals("2503079999", vm.uiState.value.studentLogin)
        assertNull(vm.uiState.value.snapshot)
        assertNull(cache.load())

        // Clearing credentials resets state and cache
        creds.clearFinal()
        vm.reload()
        assertFalse(vm.uiState.value.hasCredentials)
        assertNull(vm.uiState.value.snapshot)
        assertNull(cache.load())
    }

    @Test
    fun `refresh and refreshSilently notify only after silent baseline, swallow silent errors, and clear baseline on logout`() = runBlocking {
        var shouldFail = false
        var current = FinalGradesSnapshot(
            studentName = "ALI VELI",
            gano = "3.70",
            courses = listOf(
                CourseGrades(
                    id = 101L,
                    code = "AINE301",
                    title = "BASIC SEARCH METHODS",
                    items = listOf(GradeItem("Midterm", "77"), GradeItem("Final", null))
                )
            )
        )
        val creds = InMemoryFinalCredentialsStore("2503070080", "pass123")
        val cache = InMemoryGradesCacheStore()
        val baseline = InMemoryGradesBaselineStore()
        val notified = mutableListOf<List<GradeChange>>()

        val vm = GradesViewModel(
            gradesClient = { _, _ ->
                if (shouldFail) throw ApiException("net", "network down", 503)
                current
            },
            credentialsStore = creds,
            cacheStore = cache,
            baselineStore = baseline,
            gradeNotifier = GradeNotifier { notified += it },
            clockMillis = { 1_700_000_000_000L },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        // First refresh records silent baseline
        vm.refresh()
        assertEquals(0, notified.size)
        assertEquals("2503070080", baseline.load()?.studentLogin)

        // Silent refresh with new score notifies and updates snapshot
        current = current.copy(
            courses = listOf(
                CourseGrades(
                    id = 101L,
                    code = "AINE301",
                    title = "BASIC SEARCH METHODS",
                    items = listOf(GradeItem("Midterm", "77"), GradeItem("Final", "88")),
                    letterGrade = "BA"
                )
            )
        )
        vm.refreshSilently()
        assertEquals(1, notified.size)
        assertEquals("BA", vm.uiState.value.snapshot?.courses?.single()?.letterGrade)
        assertNull(vm.uiState.value.errorMessage)

        // Silent refresh failure does not overwrite cached snapshot or surface an error
        shouldFail = true
        vm.refreshSilently()
        assertFalse(vm.uiState.value.isLoading)
        assertNull(vm.uiState.value.errorMessage)
        assertEquals("BA", vm.uiState.value.snapshot?.courses?.single()?.letterGrade)

        // Background worker updating cacheStore is adopted on reload()
        val workerSnapshot = current.copy(
            gano = "3.85",
            updatedAt = 1_700_000_500_000L
        )
        cache.save(workerSnapshot)
        vm.reload()
        assertEquals("3.85", vm.uiState.value.snapshot?.gano)

        // Logout clears baseline as well as cache
        creds.clearFinal()
        vm.reload()
        assertNull(cache.load())
        assertNull(baseline.load())
    }

    @Test
    fun `course calculator persists weights, handles ungraded placeholder zero, and recalculates on SIS sync`() = runBlocking {
        var snapshot = FinalGradesSnapshot(
            studentName = "ALI VELI",
            courses = listOf(
                CourseGrades(
                    id = 201L,
                    code = "PHYS122",
                    title = "PHYSICS-II",
                    items = listOf(
                        GradeItem("Midterm", "80"),
                        GradeItem("Activity", "0"),
                        GradeItem("Final", null)
                    )
                )
            )
        )
        val creds = InMemoryFinalCredentialsStore("2503070080", "pass123")
        val weightsStore = InMemoryCourseWeightsStore()

        val vm = GradesViewModel(
            gradesClient = { _, _ -> snapshot },
            credentialsStore = creds,
            weightsStore = weightsStore,
            clockMillis = { 1_700_000_000_000L },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        vm.refresh()
        val course = vm.uiState.value.snapshot!!.courses.single()

        // Open calculator, apply 30/20/50 preset, mark Activity 0 as ungraded, and set custom target 82
        vm.openCourseCalculator(course)
        vm.applyCalculatorPreset(WeightPreset.SPLIT_30_20_50)
        vm.setCalculatorUngraded(componentIndex = 1, treatAsUngraded = true)
        vm.updateCalculatorCustomTarget("82")

        val openCalc = vm.uiState.value.calculator!!
        assertEquals(listOf(30, 20, 50), openCalc.components.map { it.weightPercent })
        assertTrue(openCalc.components[1].treatAsUngraded)
        val inProgress = openCalc.result as CourseCalculationResult.InProgress
        assertEquals(70, inProgress.remainingWeightPercent)
        assertEquals(TargetStatus.ACHIEVABLE, inProgress.customTarget?.status)
        // (82 - 24) / 0.7 = 82.857 -> 82.9
        assertEquals(82.9, inProgress.customTarget!!.roundedRequiredAverage, 0.001)

        // Close and reopen in a fresh ViewModel instance sharing weightsStore -> persisted
        vm.closeCourseCalculator()
        assertNull(vm.uiState.value.calculator)

        val restartedVm = GradesViewModel(
            gradesClient = { _, _ -> snapshot },
            credentialsStore = creds,
            weightsStore = weightsStore,
            clockMillis = { 1_700_000_100_000L },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )
        restartedVm.openCourseCalculator(course)
        val restored = restartedVm.uiState.value.calculator!!
        assertEquals(listOf(30, 20, 50), restored.components.map { it.weightPercent })
        assertTrue(restored.components[1].treatAsUngraded)
        assertEquals("82", restored.customTargetInput)

        // Live SIS sync updates scores while keeping saved weights and ungraded flag
        snapshot = snapshot.copy(
            courses = listOf(
                course.copy(
                    items = listOf(
                        GradeItem("Midterm", "80"),
                        GradeItem("Activity", "90"),
                        GradeItem("Final", "85")
                    )
                )
            )
        )
        // Refresh without manually unchecking Activity: real non-zero SIS grade auto-clears ungraded flag
        restartedVm.refresh()

        val completedCalc = restartedVm.uiState.value.calculator!!
        val completed = completedCalc.result as CourseCalculationResult.Completed
        // 80*0.3 + 90*0.2 + 85*0.5 = 24 + 18 + 42.5 = 84.5 -> B+
        assertEquals(84.5, completed.finalScore, 0.001)
        assertEquals("B+", completed.letterGrade.letter)
    }

    @Test
    fun `merges attendance by normalized course code with calm risk levels, separate freshness, and no notifications`() = runBlocking {
        val creds = InMemoryFinalCredentialsStore("2503070080", "pass123")
        val gradesCache = InMemoryGradesCacheStore()
        val attendanceCache = InMemoryAttendanceCacheStore()
        val notified = mutableListOf<List<GradeChange>>()
        var now = 1_700_000_000_000L

        val courses = listOf(
            CourseGrades(1L, "PHYS122", "PHYSICS-II"),
            CourseGrades(2L, "CMPE 321", "MICROPROCESSORS"),
            CourseGrades(3L, "MATH225", "DIFF EQ"),
            CourseGrades(4L, "CS101", "UNMATCHED COURSE")
        )
        var attendanceResponse = FinalAttendanceSnapshot(
            items = listOf(
                CourseAttendance("PHYS122", "PHYSICS-II", 37, AttendanceStatus.ABSENT),
                CourseAttendance("cmpe321", "MICROPROCESSORS", 21, AttendanceStatus.PRESENT),
                CourseAttendance("MATH225", "DIFF EQ", 12, AttendanceStatus.PRESENT)
            ),
            updatedAt = 1_700_000_050_000L
        )

        val vm = GradesViewModel(
            gradesClient = { _, _ -> FinalGradesSnapshot(studentName = "ALI VELI", gano = "3.50", courses = courses) },
            credentialsStore = creds,
            cacheStore = gradesCache,
            attendanceClient = FinalAttendanceClient { _, _ -> attendanceResponse },
            attendanceCacheStore = attendanceCache,
            gradeNotifier = GradeNotifier { notified += it },
            clockMillis = { now },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        vm.refresh()
        val state = vm.uiState.value
        assertEquals(1_700_000_000_000L, state.snapshot?.updatedAt)
        assertEquals(1_700_000_050_000L, state.attendanceUpdatedAt)
        assertFalse(state.attendanceAuthRequired)

        val phys = state.attendanceFor(courses[0])!!
        assertEquals("Absence: 37% · Absent", phys.displayText)
        assertEquals(AttendanceRisk.ALERT, phys.risk)

        val cmpe = state.attendanceFor(courses[1])!!
        assertEquals("Absence: 21% · Present", cmpe.displayText)
        assertEquals(AttendanceRisk.WARNING, cmpe.risk)

        val math = state.attendanceFor(courses[2])!!
        assertEquals("Absence: 12% · Present", math.displayText)
        assertEquals(AttendanceRisk.NORMAL, math.risk)

        assertNull(state.attendanceFor(courses[3]))

        // Changing attendance on a subsequent refresh never triggers grade notifications
        now = 1_700_000_100_000L
        attendanceResponse = FinalAttendanceSnapshot(
            items = listOf(CourseAttendance("PHYS122", "PHYSICS-II", 45, AttendanceStatus.ABSENT)),
            updatedAt = 1_700_000_120_000L
        )
        vm.refresh()
        assertEquals(0, notified.size)
        assertEquals("Absence: 45% · Absent", vm.uiState.value.attendanceFor(courses[0])?.displayText)
        assertEquals(1_700_000_120_000L, vm.uiState.value.attendanceUpdatedAt)
    }

    @Test
    fun `attendance failure or AUTH_REQUIRED preserves cached attendance and never fails grades refresh, while logout clears both caches`() = runBlocking {
        val creds = InMemoryFinalCredentialsStore("2503070080", "pass123")
        val gradesCache = InMemoryGradesCacheStore()
        val attendanceCache = InMemoryAttendanceCacheStore()
        var now = 1_700_000_000_000L
        var gradesError: Exception? = null
        var attendanceError: Exception? = null
        var gano = "3.60"

        val physCourse = CourseGrades(1L, "PHYS122", "PHYSICS-II")
        val vm = GradesViewModel(
            gradesClient = { _, _ ->
                gradesError?.let { throw it }
                FinalGradesSnapshot(studentName = "ALI VELI", gano = gano, courses = listOf(physCourse))
            },
            credentialsStore = creds,
            cacheStore = gradesCache,
            attendanceClient = FinalAttendanceClient { _, _ ->
                attendanceError?.let { throw it }
                FinalAttendanceSnapshot(
                    items = listOf(CourseAttendance("PHYS122", "PHYSICS-II", 21, AttendanceStatus.PRESENT)),
                    updatedAt = now
                )
            },
            attendanceCacheStore = attendanceCache,
            clockMillis = { now },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        // Initial refresh succeeds for both
        vm.refresh()
        assertEquals("3.60", vm.uiState.value.snapshot?.gano)
        assertEquals(1_700_000_000_000L, vm.uiState.value.attendanceUpdatedAt)
        assertEquals("Absence: 21% · Present", vm.uiState.value.attendanceFor(physCourse)?.displayText)

        // Attendance AUTH_REQUIRED: grades still succeeds, cached attendance preserved, auth flag surfaced
        now = 1_700_000_200_000L
        gano = "3.75"
        attendanceError = FinalAttendanceParser.authRequiredException("Access Denied", 200)
        vm.refresh()
        assertNull(vm.uiState.value.errorMessage)
        assertEquals("3.75", vm.uiState.value.snapshot?.gano)
        assertEquals(1_700_000_200_000L, vm.uiState.value.snapshot?.updatedAt)
        assertEquals(1_700_000_000_000L, vm.uiState.value.attendanceUpdatedAt)
        assertEquals("Absence: 21% · Present", vm.uiState.value.attendanceFor(physCourse)?.displayText)
        assertTrue(vm.uiState.value.attendanceAuthRequired)

        // Attendance network error: grades still succeeds, cached attendance preserved
        now = 1_700_000_300_000L
        gano = "3.80"
        attendanceError = IOException("timeout")
        vm.refresh()
        assertNull(vm.uiState.value.errorMessage)
        assertEquals("3.80", vm.uiState.value.snapshot?.gano)
        assertEquals(1_700_000_000_000L, vm.uiState.value.attendanceUpdatedAt)
        assertEquals("Absence: 21% · Present", vm.uiState.value.attendanceFor(physCourse)?.displayText)

        // Grades error (payment required): cached attendance still preserved
        now = 1_700_000_400_000L
        gradesError = FinalGradesParser.paymentRequiredException()
        vm.refresh()
        assertTrue(vm.uiState.value.isPaymentError)
        assertEquals(1_700_000_000_000L, vm.uiState.value.attendanceUpdatedAt)
        assertEquals("Absence: 21% · Present", vm.uiState.value.attendanceFor(physCourse)?.displayText)

        // Background worker updating attendanceCacheStore is adopted on reload()
        attendanceCache.save(
            FinalAttendanceSnapshot(
                items = listOf(CourseAttendance("PHYS122", "PHYSICS-II", 35, AttendanceStatus.ABSENT)),
                updatedAt = 1_700_000_500_000L
            )
        )
        vm.reload()
        assertEquals(1_700_000_500_000L, vm.uiState.value.attendanceUpdatedAt)
        assertEquals("Absence: 35% · Absent", vm.uiState.value.attendanceFor(physCourse)?.displayText)

        // Clearing credentials clears BOTH grades cache and attendance cache
        creds.clearFinal()
        vm.reload()
        assertNull(gradesCache.load())
        assertNull(attendanceCache.load())
        assertNull(vm.uiState.value.attendanceUpdatedAt)
        assertTrue(vm.uiState.value.attendanceByCourse.isEmpty())
    }

    @Test
    fun `reload clears stale attendanceAuthRequired only when adopting strictly newer cached attendance`() = runBlocking {
        val creds = InMemoryFinalCredentialsStore("2503070080", "pass123")
        val gradesCache = InMemoryGradesCacheStore()
        val attendanceCache = InMemoryAttendanceCacheStore()
        val physCourse = CourseGrades(1L, "PHYS122", "PHYSICS-II")
        var attendanceError: Exception? = null
        var now = 1_700_000_000_000L

        val vm = GradesViewModel(
            gradesClient = { _, _ -> FinalGradesSnapshot(studentName = "ALI VELI", courses = listOf(physCourse)) },
            credentialsStore = creds,
            cacheStore = gradesCache,
            attendanceClient = FinalAttendanceClient { _, _ ->
                attendanceError?.let { throw it }
                FinalAttendanceSnapshot(
                    items = listOf(CourseAttendance("PHYS122", "PHYSICS-II", 21, AttendanceStatus.PRESENT)),
                    updatedAt = now
                )
            },
            attendanceCacheStore = attendanceCache,
            clockMillis = { now },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        vm.refresh()
        assertFalse(vm.uiState.value.attendanceAuthRequired)

        // Trigger AUTH_REQUIRED
        attendanceError = FinalAttendanceParser.authRequiredException("Access Denied", 200)
        vm.refresh()
        assertTrue(vm.uiState.value.attendanceAuthRequired)

        // reload() with same cached timestamp must NOT clear attendanceAuthRequired
        vm.reload()
        assertTrue(vm.uiState.value.attendanceAuthRequired)

        // Background sync saves strictly newer attendance -> reload() adopts it and clears attendanceAuthRequired
        attendanceCache.save(
            FinalAttendanceSnapshot(
                items = listOf(CourseAttendance("PHYS122", "PHYSICS-II", 25, AttendanceStatus.PRESENT)),
                updatedAt = 1_700_000_500_000L
            )
        )
        vm.reload()
        assertFalse(vm.uiState.value.attendanceAuthRequired)
        assertEquals(1_700_000_500_000L, vm.uiState.value.attendanceUpdatedAt)
        assertEquals("Absence: 25% · Present", vm.uiState.value.attendanceFor(physCourse)?.displayText)
    }

    @Test
    fun `refresh skips attendance network call when grades sync fails with non-payment error while preserving cached attendance`() = runBlocking {
        val creds = InMemoryFinalCredentialsStore("2503070080", "pass123")
        val physCourse = CourseGrades(1L, "PHYS122", "PHYSICS-II")
        val existingAttendance = FinalAttendanceSnapshot(
            items = listOf(CourseAttendance("PHYS122", "PHYSICS-II", 21, AttendanceStatus.PRESENT)),
            updatedAt = 1_700_000_000_000L
        )
        val attendanceCache = InMemoryAttendanceCacheStore(existingAttendance)
        var gradesError: Exception? = IOException("offline")
        var attendanceCalls = 0

        val vm = GradesViewModel(
            gradesClient = { _, _ ->
                gradesError?.let { throw it }
                FinalGradesSnapshot(studentName = "ALI VELI", courses = listOf(physCourse))
            },
            credentialsStore = creds,
            attendanceClient = FinalAttendanceClient { _, _ ->
                attendanceCalls++
                FinalAttendanceSnapshot(
                    items = listOf(CourseAttendance("PHYS122", "PHYSICS-II", 30, AttendanceStatus.ABSENT)),
                    updatedAt = 1_700_000_100_000L
                )
            },
            attendanceCacheStore = attendanceCache,
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        // Network error -> skips attendance fetch, keeps cached attendance
        vm.refresh()
        assertEquals(0, attendanceCalls)
        assertEquals("offline", vm.uiState.value.errorMessage)
        assertEquals(1_700_000_000_000L, vm.uiState.value.attendanceUpdatedAt)
        assertEquals("Absence: 21% · Present", vm.uiState.value.attendanceFor(physCourse)?.displayText)

        // Bad credentials (non-payment ApiException) -> skips attendance fetch, keeps cached attendance
        gradesError = ApiException("final-login", "Вход: неверный пароль", 400)
        vm.refresh()
        assertEquals(0, attendanceCalls)
        assertEquals(1_700_000_000_000L, vm.uiState.value.attendanceUpdatedAt)

        // Payment error -> still allows attendance refresh
        gradesError = FinalGradesParser.paymentRequiredException()
        vm.refresh()
        assertEquals(1, attendanceCalls)
        assertTrue(vm.uiState.value.isPaymentError)
        assertEquals(1_700_000_100_000L, vm.uiState.value.attendanceUpdatedAt)
    }

    @Test
    fun `refreshIfNeeded triggers one-shot silent attendance refresh for upgrading users with cached grades`() = runBlocking {
        val creds = InMemoryFinalCredentialsStore("2503070080", "pass123")
        val physCourse = CourseGrades(1L, "PHYS122", "PHYSICS-II")
        val cachedGrades = FinalGradesSnapshot(
            studentName = "ALI VELI",
            gano = "3.70",
            courses = listOf(physCourse),
            updatedAt = 1_700_000_000_000L
        )

        // 1. Success path: populates attendance without touching gradesClient
        var gradesCalls = 0
        var attendanceCalls = 0
        val vm = GradesViewModel(
            gradesClient = { _, _ ->
                gradesCalls++
                cachedGrades
            },
            credentialsStore = creds,
            cacheStore = InMemoryGradesCacheStore(cachedGrades),
            attendanceClient = FinalAttendanceClient { _, _ ->
                attendanceCalls++
                FinalAttendanceSnapshot(
                    items = listOf(CourseAttendance("PHYS122", "PHYSICS-II", 18, AttendanceStatus.PRESENT)),
                    updatedAt = 1_700_000_200_000L
                )
            },
            attendanceCacheStore = InMemoryAttendanceCacheStore(),
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        assertNull(vm.uiState.value.attendanceSnapshot)
        vm.refreshIfNeeded()
        assertEquals(0, gradesCalls)
        assertEquals(1, attendanceCalls)
        assertFalse(vm.uiState.value.isLoading)
        assertEquals(1_700_000_200_000L, vm.uiState.value.attendanceUpdatedAt)
        assertEquals("Absence: 18% · Present", vm.uiState.value.attendanceFor(physCourse)?.displayText)

        // Calling refreshIfNeeded again does not re-fetch
        vm.refreshIfNeeded()
        assertEquals(1, attendanceCalls)

        // 2. Failure path: one-shot does not spam network on repeated tab switches
        var failingCalls = 0
        val failingVm = GradesViewModel(
            gradesClient = { _, _ -> cachedGrades },
            credentialsStore = creds,
            cacheStore = InMemoryGradesCacheStore(cachedGrades),
            attendanceClient = FinalAttendanceClient { _, _ ->
                failingCalls++
                throw IOException("timeout")
            },
            attendanceCacheStore = InMemoryAttendanceCacheStore(),
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )
        failingVm.refreshIfNeeded()
        failingVm.refreshIfNeeded()
        assertEquals(1, failingCalls)
        assertNull(failingVm.uiState.value.errorMessage)
        assertNull(failingVm.uiState.value.attendanceSnapshot)
    }

    @Test
    fun `computes attendance risk counts, sorts by risk preserving SIS order within groups, and persists sort choice`() = runBlocking {
        val creds = InMemoryFinalCredentialsStore("2503070080", "pass123")
        val gradesCache = InMemoryGradesCacheStore()
        val attendanceCache = InMemoryAttendanceCacheStore()
        val prefs = InMemoryGradesPreferences()

        // SIS order: NORMAL1, NO_DATA1, WARNING1, ALERT1, NORMAL2, WARNING2, ALERT2, NO_DATA2
        val courses = listOf(
            CourseGrades(1L, "NORM1", "Normal 1"),
            CourseGrades(2L, "NONE1", "No Data 1"),
            CourseGrades(3L, "WARN1", "Warning 1"),
            CourseGrades(4L, "ALRT1", "Alert 1"),
            CourseGrades(5L, "NORM2", "Normal 2"),
            CourseGrades(6L, "WARN2", "Warning 2"),
            CourseGrades(7L, "ALRT2", "Alert 2"),
            CourseGrades(8L, "NONE2", "No Data 2")
        )
        var attendanceResponse = FinalAttendanceSnapshot(
            items = listOf(
                CourseAttendance("NORM1", "Normal 1", 10, AttendanceStatus.PRESENT),
                CourseAttendance("NORM2", "Normal 2", 5, AttendanceStatus.PRESENT)
            ),
            updatedAt = 1_700_000_000_000L
        )

        val vm = GradesViewModel(
            gradesClient = { _, _ -> FinalGradesSnapshot(studentName = "ALI VELI", courses = courses) },
            credentialsStore = creds,
            cacheStore = gradesCache,
            attendanceClient = FinalAttendanceClient { _, _ -> attendanceResponse },
            attendanceCacheStore = attendanceCache,
            gradesPreferences = prefs,
            clockMillis = { 1_700_000_000_000L },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        // All NORMAL -> no risk summary counts, SIS order preserved
        vm.refresh()
        assertEquals(0, vm.uiState.value.alertCount)
        assertEquals(0, vm.uiState.value.warningCount)
        assertFalse(vm.uiState.value.hasAttendanceRisks)
        assertFalse(vm.uiState.value.sortByRisk)
        assertEquals(courses.map { it.code }, vm.uiState.value.displayedCourses.map { it.code })

        // Mixed risks -> accurate counts, default still SIS order
        attendanceResponse = FinalAttendanceSnapshot(
            items = listOf(
                CourseAttendance("NORM1", "Normal 1", 10, AttendanceStatus.PRESENT),
                CourseAttendance("WARN1", "Warning 1", 22, AttendanceStatus.PRESENT),
                CourseAttendance("ALRT1", "Alert 1", 35, AttendanceStatus.ABSENT),
                CourseAttendance("NORM2", "Normal 2", 5, AttendanceStatus.PRESENT),
                CourseAttendance("WARN2", "Warning 2", 28, AttendanceStatus.PRESENT),
                CourseAttendance("ALRT2", "Alert 2", 31, AttendanceStatus.PRESENT)
            ),
            updatedAt = 1_700_000_100_000L
        )
        vm.refresh()
        assertEquals(2, vm.uiState.value.alertCount)
        assertEquals(2, vm.uiState.value.warningCount)
        assertTrue(vm.uiState.value.hasAttendanceRisks)
        assertEquals(courses.map { it.code }, vm.uiState.value.displayedCourses.map { it.code })

        // Enable "Сначала риск": ALERT -> WARNING -> NORMAL -> no data, preserving SIS order within each tier
        vm.setSortByRisk(true)
        assertTrue(vm.uiState.value.sortByRisk)
        assertTrue(prefs.gradesSortByRisk)
        assertEquals(
            listOf("ALRT1", "ALRT2", "WARN1", "WARN2", "NORM1", "NORM2", "NONE1", "NONE2"),
            vm.uiState.value.displayedCourses.map { it.code }
        )

        // Persisted across ViewModel restart
        val restartedVm = GradesViewModel(
            gradesClient = { _, _ -> FinalGradesSnapshot(studentName = "ALI VELI", courses = courses) },
            credentialsStore = creds,
            cacheStore = gradesCache,
            attendanceClient = FinalAttendanceClient { _, _ -> attendanceResponse },
            attendanceCacheStore = attendanceCache,
            gradesPreferences = prefs,
            clockMillis = { 1_700_000_200_000L },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )
        assertTrue(restartedVm.uiState.value.sortByRisk)
        assertEquals(
            listOf("ALRT1", "ALRT2", "WARN1", "WARN2", "NORM1", "NORM2", "NONE1", "NONE2"),
            restartedVm.uiState.value.displayedCourses.map { it.code }
        )

        // Disable "Сначала риск" -> returns to original SIS order and persists false
        restartedVm.setSortByRisk(false)
        assertFalse(restartedVm.uiState.value.sortByRisk)
        assertFalse(prefs.gradesSortByRisk)
        assertEquals(courses.map { it.code }, restartedVm.uiState.value.displayedCourses.map { it.code })
    }

    @Test
    fun `exposes card goal summary only for courses with explicitly saved weights and updates immediately from calculator and SIS sync`() = runBlocking {
        val creds = InMemoryFinalCredentialsStore("2503070080", "pass123")
        val gradesCache = InMemoryGradesCacheStore()
        val weightsStore = InMemoryCourseWeightsStore()

        val courseA = CourseGrades(
            id = 101L,
            code = "AINE301",
            title = "AI",
            items = listOf(GradeItem("Midterm", "99"), GradeItem("Final", null))
        )
        val courseB = CourseGrades(
            id = 102L,
            code = "CS102",
            title = "Algorithms",
            items = listOf(GradeItem("Midterm", "60"), GradeItem("Final", null))
        )
        var snapshot = FinalGradesSnapshot(studentName = "ALI VELI", courses = listOf(courseA, courseB))

        val vm = GradesViewModel(
            gradesClient = { _, _ -> snapshot },
            credentialsStore = creds,
            cacheStore = gradesCache,
            weightsStore = weightsStore,
            clockMillis = { 1_700_000_000_000L },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        vm.refresh()
        // Neither course has saved weights yet -> no auto-preset goal shown on cards
        assertNull(vm.uiState.value.goalFor(courseA))
        assertNull(vm.uiState.value.goalFor(courseB))

        // Opening and closing calculator without changes still does not save weights or show a goal
        vm.openCourseCalculator(courseA)
        vm.closeCourseCalculator()
        assertNull(vm.uiState.value.goalFor(courseA))

        // Applying preset in calculator persists weights and immediately updates the card goal
        vm.openCourseCalculator(courseA)
        vm.applyCalculatorPreset(WeightPreset.SPLIT_40_60)
        assertEquals(
            CourseCardGoalSummary("Для A нужно 84 на Final", CourseCardGoalTone.ACHIEVABLE),
            vm.uiState.value.goalFor(courseA)
        )
        assertNull(vm.uiState.value.goalFor(courseB))

        // Updating custom target immediately updates the card goal
        vm.updateCalculatorCustomTarget("85")
        // (85 - 39.6) / 0.6 = 75.666 -> 75.7
        assertEquals(
            CourseCardGoalSummary("Для цели 85 нужно 75.7 на Final", CourseCardGoalTone.ACHIEVABLE),
            vm.uiState.value.goalFor(courseA)
        )
        vm.closeCourseCalculator()

        // Persisted across restart
        val restartedVm = GradesViewModel(
            gradesClient = { _, _ -> snapshot },
            credentialsStore = creds,
            cacheStore = gradesCache,
            weightsStore = weightsStore,
            clockMillis = { 1_700_000_100_000L },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )
        assertEquals(
            CourseCardGoalSummary("Для цели 85 нужно 75.7 на Final", CourseCardGoalTone.ACHIEVABLE),
            restartedVm.uiState.value.goalFor(courseA)
        )

        // When SIS posts Final score, card goal transitions to Completed summary
        val completedCourseA = courseA.copy(
            items = listOf(GradeItem("Midterm", "99"), GradeItem("Final", "85"))
        )
        snapshot = snapshot.copy(courses = listOf(completedCourseA, courseB))
        restartedVm.refresh()
        // 99*0.4 + 85*0.6 = 39.6 + 51.0 = 90.6 (A)
        assertEquals(
            CourseCardGoalSummary("Итог: 90.6 (A)", CourseCardGoalTone.COMPLETED),
            restartedVm.uiState.value.goalFor(completedCourseA)
        )
    }

    @Test
    fun `autoSyncIfStale skips when logged out or fresh and silently syncs when stale`() = runBlocking {
        val cooldown = GradesViewModel.AUTO_SYNC_COOLDOWN_MS
        var now = 1_700_000_000_000L
        var gradesCalls = 0
        var attendanceCalls = 0

        // Logged-out user: always returns false without calling clients
        val loggedOutVm = GradesViewModel(
            gradesClient = { _, _ ->
                gradesCalls++
                FinalGradesSnapshot(studentName = "ALI VELI", gano = "3.80")
            },
            credentialsStore = InMemoryFinalCredentialsStore(),
            attendanceClient = FinalAttendanceClient { _, _ ->
                attendanceCalls++
                FinalAttendanceSnapshot(updatedAt = now)
            },
            clockMillis = { now },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )
        assertFalse(loggedOutVm.autoSyncIfStale())
        assertEquals(0, gradesCalls)
        assertEquals(0, attendanceCalls)

        // Fresh grades cache -> skip
        val creds = InMemoryFinalCredentialsStore("2503070080", "pass123")
        val freshGrades = FinalGradesSnapshot(
            studentName = "ALI VELI",
            gano = "3.50",
            updatedAt = now - (cooldown - 60_000L)
        )
        val staleAttendance = FinalAttendanceSnapshot(
            items = listOf(CourseAttendance("COMP101", "Intro", 10, AttendanceStatus.PRESENT)),
            updatedAt = now - (cooldown * 2)
        )
        val vm = GradesViewModel(
            gradesClient = { _, _ ->
                gradesCalls++
                FinalGradesSnapshot(studentName = "ALI VELI", gano = "3.88")
            },
            credentialsStore = creds,
            cacheStore = InMemoryGradesCacheStore(freshGrades),
            attendanceClient = FinalAttendanceClient { _, _ ->
                attendanceCalls++
                FinalAttendanceSnapshot(
                    items = listOf(CourseAttendance("COMP101", "Intro", 25, AttendanceStatus.PRESENT)),
                    updatedAt = now
                )
            },
            attendanceCacheStore = InMemoryAttendanceCacheStore(staleAttendance),
            clockMillis = { now },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        assertFalse(vm.autoSyncIfStale())
        assertEquals(0, gradesCalls)
        assertEquals(0, attendanceCalls)

        // Advance past cooldown -> stale, triggers silent sync for both grades and attendance
        now += 60_000L
        assertTrue(vm.autoSyncIfStale())
        assertEquals(1, gradesCalls)
        assertEquals(1, attendanceCalls)
        assertFalse(vm.uiState.value.isLoading)
        assertNull(vm.uiState.value.errorMessage)
        assertEquals("3.88", vm.uiState.value.snapshot?.gano)
        assertEquals(now, vm.uiState.value.attendanceUpdatedAt)

        // Immediately calling again inside cooldown -> skipped
        now += 60_000L
        assertFalse(vm.autoSyncIfStale())
        assertEquals(1, gradesCalls)
        assertEquals(1, attendanceCalls)
    }

    @Test
    fun `autoSyncIfStale enforces cooldown after failed silent attempt and retries after cooldown`() = runBlocking {
        val cooldown = GradesViewModel.AUTO_SYNC_COOLDOWN_MS
        var now = 1_700_000_000_000L
        var shouldFail = true
        var gradesCalls = 0
        val creds = InMemoryFinalCredentialsStore("2503070080", "pass123")
        val staleGrades = FinalGradesSnapshot(
            studentName = "ALI VELI",
            gano = "3.40",
            updatedAt = now - (cooldown * 2)
        )

        val vm = GradesViewModel(
            gradesClient = { _, _ ->
                gradesCalls++
                if (shouldFail) throw IOException("offline")
                FinalGradesSnapshot(studentName = "ALI VELI", gano = "3.90")
            },
            credentialsStore = creds,
            cacheStore = InMemoryGradesCacheStore(staleGrades),
            clockMillis = { now },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        // First stale attempt fails silently and starts cooldown
        assertTrue(vm.autoSyncIfStale())
        assertEquals(1, gradesCalls)
        assertNull(vm.uiState.value.errorMessage)
        assertEquals("3.40", vm.uiState.value.snapshot?.gano)

        // Within cooldown -> skipped even though snapshot is still stale
        now += cooldown - 1_000L
        assertFalse(vm.autoSyncIfStale())
        assertEquals(1, gradesCalls)

        // Once cooldown elapses -> retries and updates snapshot
        now += 1_000L
        shouldFail = false
        assertTrue(vm.autoSyncIfStale())
        assertEquals(2, gradesCalls)
        assertEquals("3.90", vm.uiState.value.snapshot?.gano)
    }
}
