package com.makar1.timetable.ui.grades

import com.makar1.timetable.data.ApiException
import com.makar1.timetable.data.CourseCalculationResult
import com.makar1.timetable.data.CourseGrades
import com.makar1.timetable.data.FinalGradesClient
import com.makar1.timetable.data.FinalGradesParser
import com.makar1.timetable.data.FinalGradesSnapshot
import com.makar1.timetable.data.GradeChange
import com.makar1.timetable.data.GradeItem
import com.makar1.timetable.data.GradeNotifier
import com.makar1.timetable.data.InMemoryCourseWeightsStore
import com.makar1.timetable.data.InMemoryFinalCredentialsStore
import com.makar1.timetable.data.InMemoryGradesBaselineStore
import com.makar1.timetable.data.InMemoryGradesCacheStore
import com.makar1.timetable.data.TargetStatus
import com.makar1.timetable.data.WeightPreset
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
        // Unmark Activity as ungraded once graded and refresh
        restartedVm.setCalculatorUngraded(componentIndex = 1, treatAsUngraded = false)
        restartedVm.refresh()

        val completedCalc = restartedVm.uiState.value.calculator!!
        val completed = completedCalc.result as CourseCalculationResult.Completed
        // 80*0.3 + 90*0.2 + 85*0.5 = 24 + 18 + 42.5 = 84.5 -> B+
        assertEquals(84.5, completed.finalScore, 0.001)
        assertEquals("B+", completed.letterGrade.letter)
    }
}
