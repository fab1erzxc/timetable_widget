package com.makar1.timetable.ui.grades

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.makar1.timetable.data.ApiException
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.AttendanceBaselineStore
import com.makar1.timetable.data.AttendanceCacheStore
import com.makar1.timetable.data.AttendanceRepository
import com.makar1.timetable.data.AttendanceRisk
import com.makar1.timetable.data.AttendanceRiskNotifier
import com.makar1.timetable.data.AttendanceStatus
import com.makar1.timetable.data.ComponentWeightConfig
import com.makar1.timetable.data.CourseCalculationResult
import com.makar1.timetable.data.CourseCardGoalSummary
import com.makar1.timetable.data.CourseGradeCalculator
import com.makar1.timetable.data.CourseGrades
import com.makar1.timetable.data.CourseWeightsConfig
import com.makar1.timetable.data.CourseWeightsStore
import com.makar1.timetable.data.FinalApi
import com.makar1.timetable.data.FinalAttendanceClient
import com.makar1.timetable.data.FinalAttendanceParser
import com.makar1.timetable.data.FinalAttendanceSnapshot
import com.makar1.timetable.data.FinalCredentialsStore
import com.makar1.timetable.data.FinalGradesClient
import com.makar1.timetable.data.FinalGradesParser
import com.makar1.timetable.data.FinalGradesSnapshot
import com.makar1.timetable.data.GradeComponentInput
import com.makar1.timetable.data.GradeNotifier
import com.makar1.timetable.data.GradesBaselineStore
import com.makar1.timetable.data.GradesCacheStore
import com.makar1.timetable.data.GradesPreferences
import com.makar1.timetable.data.GradesRepository
import com.makar1.timetable.data.InMemoryAttendanceBaselineStore
import com.makar1.timetable.data.InMemoryAttendanceCacheStore
import com.makar1.timetable.data.InMemoryCourseWeightsStore
import com.makar1.timetable.data.InMemoryGradesBaselineStore
import com.makar1.timetable.data.InMemoryGradesCacheStore
import com.makar1.timetable.data.InMemoryGradesPreferences
import com.makar1.timetable.data.PrefsAttendanceBaselineStore
import com.makar1.timetable.data.PrefsAttendanceCacheStore
import com.makar1.timetable.data.PrefsCourseWeightsStore
import com.makar1.timetable.data.PrefsFinalCredentialsStore
import com.makar1.timetable.data.PrefsGradesBaselineStore
import com.makar1.timetable.data.PrefsGradesCacheStore
import com.makar1.timetable.data.WeightPreset
import com.makar1.timetable.notifications.AndroidAttendanceNotifier
import com.makar1.timetable.notifications.AndroidGradeNotifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class CourseCalculatorUiState(
    val courseId: Long,
    val courseKey: String,
    val courseCode: String,
    val courseTitle: String,
    val components: List<GradeComponentInput>,
    val customTargetInput: String = "",
    val result: CourseCalculationResult
)

data class CourseAttendanceUi(
    val courseCode: String,
    val absenteeismPercent: Int,
    val status: AttendanceStatus,
    val risk: AttendanceRisk,
    val displayText: String
)

data class GradesUiState(
    val hasCredentials: Boolean = false,
    val studentLogin: String = "",
    val isLoading: Boolean = false,
    val snapshot: FinalGradesSnapshot? = null,
    val attendanceSnapshot: FinalAttendanceSnapshot? = null,
    val attendanceByCourse: Map<String, CourseAttendanceUi> = emptyMap(),
    val attendanceUpdatedAt: Long? = null,
    val attendanceAuthRequired: Boolean = false,
    val sortByRisk: Boolean = false,
    val alertCount: Int = 0,
    val warningCount: Int = 0,
    val displayedCourses: List<CourseGrades> = emptyList(),
    val cardGoalsByCourse: Map<String, CourseCardGoalSummary> = emptyMap(),
    val errorMessage: String? = null,
    val isPaymentError: Boolean = false,
    val calculator: CourseCalculatorUiState? = null
) {
    val hasAttendanceRisks: Boolean
        get() = alertCount > 0 || warningCount > 0

    fun attendanceFor(course: CourseGrades): CourseAttendanceUi? =
        attendanceByCourse[FinalAttendanceParser.normalizeCourseCode(course.code)]

    fun goalFor(course: CourseGrades): CourseCardGoalSummary? =
        cardGoalsByCourse[CourseWeightsStore.courseKey(course)]
}

/**
 * Holds UI state and loading/caching logic for the Final SIS Grades tab.
 */
class GradesViewModel(
    private val gradesClient: FinalGradesClient,
    private val credentialsStore: FinalCredentialsStore,
    private val cacheStore: GradesCacheStore = InMemoryGradesCacheStore(),
    private val baselineStore: GradesBaselineStore = InMemoryGradesBaselineStore(),
    private val gradeNotifier: GradeNotifier = GradeNotifier {},
    private val gradeNotificationsEnabled: () -> Boolean = { true },
    private val weightsStore: CourseWeightsStore = InMemoryCourseWeightsStore(),
    private val attendanceClient: FinalAttendanceClient? = null,
    private val attendanceCacheStore: AttendanceCacheStore = InMemoryAttendanceCacheStore(),
    private val attendanceBaselineStore: AttendanceBaselineStore = InMemoryAttendanceBaselineStore(),
    private val attendanceNotifier: AttendanceRiskNotifier = AttendanceRiskNotifier {},
    private val attendanceNotificationsEnabled: () -> Boolean = { true },
    private val gradesPreferences: GradesPreferences = InMemoryGradesPreferences(),
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val coroutineScope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private sealed interface AttendanceRefreshOutcome {
        data class Loaded(val snapshot: FinalAttendanceSnapshot) : AttendanceRefreshOutcome
        data object AuthRequired : AttendanceRefreshOutcome
        data object Failed : AttendanceRefreshOutcome
        data object Skipped : AttendanceRefreshOutcome
    }

    private val gradesRepository = GradesRepository(
        gradesClient = gradesClient,
        credentialsStore = credentialsStore,
        cacheStore = cacheStore,
        baselineStore = baselineStore,
        notifier = gradeNotifier,
        notificationsEnabled = gradeNotificationsEnabled,
        clockMillis = clockMillis
    )

    private val attendanceRepository: AttendanceRepository? = attendanceClient?.let { client ->
        AttendanceRepository(
            attendanceClient = client,
            credentialsStore = credentialsStore,
            cacheStore = attendanceCacheStore,
            baselineStore = attendanceBaselineStore,
            notifier = attendanceNotifier,
            notificationsEnabled = attendanceNotificationsEnabled,
            clockMillis = clockMillis
        )
    }

    private val scope: CoroutineScope
        get() = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(buildInitialState())
    val uiState: StateFlow<GradesUiState> = _uiState.asStateFlow()

    private var refreshJob: Job? = null
    private var silentJob: Job? = null
    private var refreshToken = 0L
    private var attendanceAutoRefreshAttempted = false
    private var lastAutoSyncAttemptMillis = 0L

    fun reload() {
        val hasCreds = credentialsStore.hasCredentials()
        val login = credentialsStore.finalStudent
        if (!hasCreds) {
            refreshToken++
            attendanceAutoRefreshAttempted = false
            lastAutoSyncAttemptMillis = 0L
            refreshJob?.cancel()
            silentJob?.cancel()
            gradesRepository.clearLocalData()
            attendanceCacheStore.clear()
            attendanceBaselineStore.clear()
            _uiState.value = GradesUiState(
                hasCredentials = false,
                studentLogin = login,
                sortByRisk = gradesPreferences.gradesSortByRisk
            )
            return
        }
        val current = _uiState.value
        val studentChanged = current.studentLogin.isNotBlank() && current.studentLogin != login
        if (studentChanged) {
            refreshToken++
            attendanceAutoRefreshAttempted = false
            lastAutoSyncAttemptMillis = 0L
            refreshJob?.cancel()
            silentJob?.cancel()
            gradesRepository.clearLocalData()
            attendanceCacheStore.clear()
            attendanceBaselineStore.clear()
            _uiState.value = GradesUiState(
                hasCredentials = true,
                studentLogin = login,
                sortByRisk = gradesPreferences.gradesSortByRisk
            )
            return
        }
        val cachedGrades = cacheStore.load()
        val cachedAttendance = attendanceCacheStore.load()
        _uiState.update { state ->
            val currentSnapshot = state.snapshot
            val adoptedGrades = when {
                cachedGrades == null -> currentSnapshot
                currentSnapshot == null -> cachedGrades
                cachedGrades.updatedAt >= currentSnapshot.updatedAt -> cachedGrades
                else -> currentSnapshot
            }
            val currentAttendance = state.attendanceSnapshot
            val hasNewerCachedAttendance = cachedAttendance != null && (
                currentAttendance == null || cachedAttendance.updatedAt > currentAttendance.updatedAt
            )
            val adoptedAttendance = when {
                cachedAttendance == null -> currentAttendance
                currentAttendance == null -> cachedAttendance
                cachedAttendance.updatedAt >= currentAttendance.updatedAt -> cachedAttendance
                else -> currentAttendance
            }
            enrichDerivedState(
                state.copy(
                    hasCredentials = true,
                    studentLogin = login,
                    snapshot = adoptedGrades,
                    attendanceSnapshot = adoptedAttendance,
                    attendanceByCourse = buildAttendanceMap(adoptedAttendance),
                    attendanceUpdatedAt = adoptedAttendance?.updatedAt?.takeIf { it > 0L },
                    attendanceAuthRequired = if (hasNewerCachedAttendance) false else state.attendanceAuthRequired,
                    sortByRisk = gradesPreferences.gradesSortByRisk,
                    calculator = syncOpenCalculator(state.calculator, adoptedGrades)
                )
            )
        }
    }

    fun refreshIfNeeded() {
        val state = _uiState.value
        if (state.hasCredentials && state.snapshot == null && !state.isLoading && state.errorMessage == null) {
            refresh()
        } else if (
            state.hasCredentials &&
            state.snapshot != null &&
            state.attendanceSnapshot == null &&
            !state.attendanceAuthRequired &&
            !state.isLoading &&
            !attendanceAutoRefreshAttempted &&
            attendanceRepository != null
        ) {
            attendanceAutoRefreshAttempted = true
            refreshAttendanceSilently()
        }
    }

    private fun refreshAttendanceSilently() {
        if (!credentialsStore.hasCredentials() || _uiState.value.isLoading) return
        val token = refreshToken
        silentJob?.cancel()
        silentJob = scope.launch {
            val outcome = fetchAttendanceSafely()
            if (token != refreshToken || !credentialsStore.hasCredentials()) return@launch
            when (outcome) {
                is AttendanceRefreshOutcome.Loaded -> {
                    _uiState.update { state ->
                        if (state.isLoading) {
                            state
                        } else {
                            enrichDerivedState(
                                state.copy(
                                    attendanceSnapshot = outcome.snapshot,
                                    attendanceByCourse = buildAttendanceMap(outcome.snapshot),
                                    attendanceUpdatedAt = outcome.snapshot.updatedAt.takeIf { it > 0L },
                                    attendanceAuthRequired = false
                                )
                            )
                        }
                    }
                }
                AttendanceRefreshOutcome.AuthRequired -> {
                    _uiState.update { state ->
                        if (state.isLoading) state else state.copy(attendanceAuthRequired = true)
                    }
                }
                AttendanceRefreshOutcome.Failed,
                AttendanceRefreshOutcome.Skipped -> Unit
            }
        }
    }

    fun autoSyncIfStale(): Boolean {
        if (!credentialsStore.hasCredentials()) return false
        val state = _uiState.value
        if (state.isLoading || refreshJob?.isActive == true || silentJob?.isActive == true) {
            return false
        }
        val now = clockMillis()
        val latestUpdatedAt = maxOf(
            state.snapshot?.updatedAt ?: 0L,
            state.attendanceSnapshot?.updatedAt ?: 0L
        )
        if (latestUpdatedAt > 0L && now - latestUpdatedAt < AUTO_SYNC_COOLDOWN_MS) {
            return false
        }
        if (lastAutoSyncAttemptMillis > 0L && now - lastAutoSyncAttemptMillis < AUTO_SYNC_COOLDOWN_MS) {
            return false
        }
        lastAutoSyncAttemptMillis = now
        refreshSilently()
        return true
    }

    fun refreshSilently() {
        if (!credentialsStore.hasCredentials() || _uiState.value.isLoading) return
        val token = refreshToken
        silentJob?.cancel()
        silentJob = scope.launch {
            val loadedGrades = withContext(ioDispatcher) { gradesRepository.syncSilently() }
            val loadedAttendance = withContext(ioDispatcher) { attendanceRepository?.syncSilently() }
            if ((loadedGrades != null || loadedAttendance != null) &&
                token == refreshToken &&
                credentialsStore.hasCredentials()
            ) {
                _uiState.update { state ->
                    if (state.isLoading) {
                        state
                    } else {
                        val nextGrades = loadedGrades ?: state.snapshot
                        val nextAttendance = loadedAttendance ?: state.attendanceSnapshot
                        enrichDerivedState(
                            state.copy(
                                snapshot = nextGrades,
                                attendanceSnapshot = nextAttendance,
                                attendanceByCourse = buildAttendanceMap(nextAttendance),
                                attendanceUpdatedAt = nextAttendance?.updatedAt?.takeIf { it > 0L },
                                attendanceAuthRequired = if (loadedAttendance != null) false else state.attendanceAuthRequired,
                                calculator = syncOpenCalculator(state.calculator, nextGrades)
                            )
                        )
                    }
                }
            }
        }
    }

    fun refresh() {
        val hasCreds = credentialsStore.hasCredentials()
        val student = credentialsStore.finalStudent
        if (!hasCreds) {
            _uiState.update {
                it.copy(
                    hasCredentials = false,
                    studentLogin = student,
                    isLoading = false,
                    errorMessage = null,
                    isPaymentError = false
                )
            }
            return
        }

        val token = ++refreshToken
        lastAutoSyncAttemptMillis = clockMillis()
        refreshJob?.cancel()
        silentJob?.cancel()
        _uiState.update {
            it.copy(
                hasCredentials = true,
                studentLogin = student,
                isLoading = true,
                errorMessage = null,
                isPaymentError = false
            )
        }

        refreshJob = scope.launch {
            var gradesSnapshot: FinalGradesSnapshot? = null
            var gradesError: String? = null
            var paymentError = false
            var gradesCredentialsMissing = false

            try {
                val stamped = withContext(ioDispatcher) { gradesRepository.sync() }
                if (stamped == null) {
                    gradesCredentialsMissing = true
                } else {
                    gradesSnapshot = stamped
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                paymentError = e.code == FinalGradesParser.CODE_PAYMENT_REQUIRED
                gradesError = e.message
            } catch (e: Exception) {
                gradesError = e.message ?: "Не удалось загрузить оценки"
            }

            if (token != refreshToken) return@launch
            if (gradesCredentialsMissing) {
                _uiState.update {
                    it.copy(
                        hasCredentials = false,
                        isLoading = false,
                        errorMessage = null,
                        isPaymentError = false
                    )
                }
                return@launch
            }

            val attendanceOutcome = if (gradesError != null && !paymentError) {
                AttendanceRefreshOutcome.Skipped
            } else {
                fetchAttendanceSafely()
            }
            if (token != refreshToken) return@launch

            _uiState.update { state ->
                val nextGrades = gradesSnapshot ?: state.snapshot
                val nextAttendance = when (attendanceOutcome) {
                    is AttendanceRefreshOutcome.Loaded -> attendanceOutcome.snapshot
                    AttendanceRefreshOutcome.AuthRequired,
                    AttendanceRefreshOutcome.Failed,
                    AttendanceRefreshOutcome.Skipped -> state.attendanceSnapshot
                }
                val nextAuthRequired = when (attendanceOutcome) {
                    is AttendanceRefreshOutcome.Loaded -> false
                    AttendanceRefreshOutcome.AuthRequired -> true
                    AttendanceRefreshOutcome.Failed,
                    AttendanceRefreshOutcome.Skipped -> state.attendanceAuthRequired
                }
                enrichDerivedState(
                    state.copy(
                        isLoading = false,
                        snapshot = nextGrades,
                        attendanceSnapshot = nextAttendance,
                        attendanceByCourse = buildAttendanceMap(nextAttendance),
                        attendanceUpdatedAt = nextAttendance?.updatedAt?.takeIf { it > 0L },
                        attendanceAuthRequired = nextAuthRequired,
                        errorMessage = gradesError,
                        isPaymentError = paymentError,
                        calculator = syncOpenCalculator(state.calculator, nextGrades)
                    )
                )
            }
        }
    }

    private suspend fun fetchAttendanceSafely(): AttendanceRefreshOutcome {
        val repo = attendanceRepository ?: return AttendanceRefreshOutcome.Skipped
        return try {
            val loaded = withContext(ioDispatcher) { repo.sync() }
            if (loaded != null) {
                AttendanceRefreshOutcome.Loaded(loaded)
            } else {
                AttendanceRefreshOutcome.Skipped
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            if (e.code == FinalAttendanceParser.CODE_AUTH_REQUIRED) {
                AttendanceRefreshOutcome.AuthRequired
            } else {
                AttendanceRefreshOutcome.Failed
            }
        } catch (_: Exception) {
            AttendanceRefreshOutcome.Failed
        }
    }

    fun setSortByRisk(enabled: Boolean) {
        gradesPreferences.gradesSortByRisk = enabled
        _uiState.update { state ->
            enrichDerivedState(state.copy(sortByRisk = enabled))
        }
    }

    fun openCourseCalculator(course: CourseGrades) {
        val state = buildCalculatorState(course)
        _uiState.update { it.copy(calculator = state) }
    }

    fun closeCourseCalculator() {
        _uiState.update { it.copy(calculator = null) }
    }

    fun applyCalculatorPreset(preset: WeightPreset) {
        updateOpenCalculator { current ->
            val updated = CourseGradeCalculator.applyPreset(current.components, preset)
            recalculateAndPersist(current, updated, current.customTargetInput)
        }
    }

    fun updateCalculatorWeight(componentIndex: Int, weightPercent: Int) {
        updateOpenCalculator { current ->
            if (componentIndex !in current.components.indices) return@updateOpenCalculator current
            val clamped = weightPercent.coerceIn(0, 100)
            val updated = current.components.mapIndexed { idx, item ->
                if (idx == componentIndex) item.copy(weightPercent = clamped) else item
            }
            recalculateAndPersist(current, updated, current.customTargetInput)
        }
    }

    fun setCalculatorUngraded(componentIndex: Int, treatAsUngraded: Boolean) {
        updateOpenCalculator { current ->
            if (componentIndex !in current.components.indices) return@updateOpenCalculator current
            val updated = current.components.mapIndexed { idx, item ->
                if (idx == componentIndex) item.copy(treatAsUngraded = treatAsUngraded) else item
            }
            recalculateAndPersist(current, updated, current.customTargetInput)
        }
    }

    fun updateCalculatorCustomTarget(rawInput: String) {
        updateOpenCalculator { current ->
            recalculateAndPersist(current, current.components, rawInput)
        }
    }

    private fun updateOpenCalculator(transform: (CourseCalculatorUiState) -> CourseCalculatorUiState) {
        _uiState.update { state ->
            val current = state.calculator ?: return@update state
            enrichDerivedState(state.copy(calculator = transform(current)))
        }
    }

    private fun buildCalculatorState(
        course: CourseGrades,
        customTargetInputOverride: String? = null
    ): CourseCalculatorUiState {
        val key = CourseWeightsStore.courseKey(course)
        val saved = weightsStore.load(key)
        val components = CourseGradeCalculator.buildInputs(course, saved)
        val customInput = customTargetInputOverride ?: formatCustomTargetInput(saved?.customTargetScore)
        val customScore = parseCustomTarget(customInput)
        return CourseCalculatorUiState(
            courseId = course.id,
            courseKey = key,
            courseCode = course.code.ifBlank { "Курс" },
            courseTitle = course.title.ifBlank { course.code },
            components = components,
            customTargetInput = customInput,
            result = CourseGradeCalculator.calculate(components, customScore)
        )
    }

    private fun recalculateAndPersist(
        current: CourseCalculatorUiState,
        components: List<GradeComponentInput>,
        customTargetInput: String
    ): CourseCalculatorUiState {
        val parsedCustom = parseCustomTarget(customTargetInput)
        weightsStore.save(
            current.courseKey,
            CourseWeightsConfig(
                components = components.map {
                    ComponentWeightConfig(
                        name = it.name,
                        weightPercent = it.weightPercent,
                        treatAsUngraded = it.treatAsUngraded
                    )
                },
                customTargetScore = parsedCustom
            )
        )
        return current.copy(
            components = components,
            customTargetInput = customTargetInput,
            result = CourseGradeCalculator.calculate(components, parsedCustom)
        )
    }

    private fun syncOpenCalculator(
        open: CourseCalculatorUiState?,
        snapshot: FinalGradesSnapshot?
    ): CourseCalculatorUiState? {
        if (open == null || snapshot == null) return open
        val freshCourse = snapshot.courses.firstOrNull {
            CourseWeightsStore.courseKey(it) == open.courseKey || it.id == open.courseId
        } ?: return open
        return buildCalculatorState(freshCourse, customTargetInputOverride = open.customTargetInput)
    }

    private fun parseCustomTarget(raw: String): Double? =
        CourseGradeCalculator.parseScore(raw)?.takeIf { it in 0.0..100.0 }

    private fun formatCustomTargetInput(score: Double?): String =
        score?.takeIf { it.isFinite() }?.let(CourseGradeCalculator::formatScore).orEmpty()

    private fun buildAttendanceMap(snapshot: FinalAttendanceSnapshot?): Map<String, CourseAttendanceUi> {
        val items = snapshot?.items.orEmpty()
        if (items.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, CourseAttendanceUi>(items.size)
        for (item in items) {
            val key = FinalAttendanceParser.normalizeCourseCode(item.courseCode)
            if (key.isEmpty()) continue
            result[key] = CourseAttendanceUi(
                courseCode = item.courseCode,
                absenteeismPercent = item.absenteeismPercent,
                status = item.status,
                risk = item.riskLevel(),
                displayText = item.formatSummary()
            )
        }
        return result
    }

    private fun buildInitialState(): GradesUiState {
        val hasCreds = credentialsStore.hasCredentials()
        val login = credentialsStore.finalStudent
        val cachedGrades = if (hasCreds) cacheStore.load() else null
        val cachedAttendance = if (hasCreds) attendanceCacheStore.load() else null
        return enrichDerivedState(
            GradesUiState(
                hasCredentials = hasCreds,
                studentLogin = login,
                snapshot = cachedGrades,
                attendanceSnapshot = cachedAttendance,
                attendanceByCourse = buildAttendanceMap(cachedAttendance),
                attendanceUpdatedAt = cachedAttendance?.updatedAt?.takeIf { it > 0L },
                sortByRisk = gradesPreferences.gradesSortByRisk
            )
        )
    }

    private fun enrichDerivedState(state: GradesUiState): GradesUiState {
        val courses = state.snapshot?.courses.orEmpty()
        var alerts = 0
        var warnings = 0
        val goals = LinkedHashMap<String, CourseCardGoalSummary>(courses.size)

        for (course in courses) {
            when (state.attendanceFor(course)?.risk) {
                AttendanceRisk.ALERT -> alerts++
                AttendanceRisk.WARNING -> warnings++
                AttendanceRisk.NORMAL, null -> Unit
            }
            val key = CourseWeightsStore.courseKey(course)
            val savedWeights = weightsStore.load(key)
            val goal = CourseGradeCalculator.cardGoalSummary(course, savedWeights)
            if (goal != null) {
                goals[key] = goal
            }
        }

        val displayed = if (state.sortByRisk) {
            courses.sortedBy { riskSortRank(state.attendanceFor(it)) }
        } else {
            courses
        }

        return state.copy(
            alertCount = alerts,
            warningCount = warnings,
            displayedCourses = displayed,
            cardGoalsByCourse = goals
        )
    }

    private fun riskSortRank(attendance: CourseAttendanceUi?): Int = when (attendance?.risk) {
        AttendanceRisk.ALERT -> 0
        AttendanceRisk.WARNING -> 1
        AttendanceRisk.NORMAL -> 2
        null -> 3
    }

    companion object {
        const val AUTO_SYNC_COOLDOWN_MS: Long = 15L * 60L * 1000L

        fun factory(context: Context): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val app = context.applicationContext
                val prefs = AppPrefs(app)
                val finalApi = FinalApi()
                return GradesViewModel(
                    gradesClient = finalApi,
                    credentialsStore = PrefsFinalCredentialsStore(app),
                    cacheStore = PrefsGradesCacheStore(prefs),
                    baselineStore = PrefsGradesBaselineStore(prefs),
                    gradeNotifier = AndroidGradeNotifier(app),
                    gradeNotificationsEnabled = { prefs.effectiveNotifyGrades },
                    weightsStore = PrefsCourseWeightsStore(prefs),
                    attendanceClient = finalApi,
                    attendanceCacheStore = PrefsAttendanceCacheStore(prefs),
                    attendanceBaselineStore = PrefsAttendanceBaselineStore(prefs),
                    attendanceNotifier = AndroidAttendanceNotifier(app),
                    attendanceNotificationsEnabled = { prefs.effectiveNotifyAttendanceRisk },
                    gradesPreferences = prefs
                ) as T
            }
        }
    }
}
