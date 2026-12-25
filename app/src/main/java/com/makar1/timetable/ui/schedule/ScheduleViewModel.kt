package com.makar1.timetable.ui.schedule

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.makar1.timetable.EventFilter
import com.makar1.timetable.ScheduleProjection
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.AttendanceCacheStore
import com.makar1.timetable.data.AttendanceRisk
import com.makar1.timetable.data.CourseAttendance
import com.makar1.timetable.data.CourseGrades
import com.makar1.timetable.data.CourseMatcher
import com.makar1.timetable.data.EmptyExamSource
import com.makar1.timetable.data.ExamEntry
import com.makar1.timetable.data.ExamRepository
import com.makar1.timetable.data.ExamSource
import com.makar1.timetable.data.GradesCacheStore
import com.makar1.timetable.data.InMemoryAttendanceCacheStore
import com.makar1.timetable.data.InMemoryGradesCacheStore
import com.makar1.timetable.data.IncomeCalculator
import com.makar1.timetable.data.PrefsAttendanceCacheStore
import com.makar1.timetable.data.PrefsGradesCacheStore
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.SchedulePreferences
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.data.StudyException
import com.makar1.timetable.data.StudyLesson
import com.makar1.timetable.data.StudyScheduleRepository
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.projectSchedule
import com.makar1.timetable.util.EventFormat
import com.makar1.timetable.util.TimeUtils
import com.makar1.timetable.widget.WidgetMode
import com.makar1.timetable.widget.WidgetUpdater
import com.makar1.timetable.work.BackgroundSyncCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

fun interface WidgetPublisher {
    suspend fun publish()
}

sealed interface ScheduleUiEvent {
    data class RefreshError(val message: String) : ScheduleUiEvent
}

sealed interface EventDetailsUiState {
    val event: ScheduleEvent
    val dateLabel: String
    val timeRange: String

    data class Work(
        override val event: ScheduleEvent,
        override val dateLabel: String,
        override val timeRange: String,
        val services: String,
        val clientName: String?,
        val clientPhone: String?,
        val statusText: String?,
        val isCanceled: Boolean,
        val clientPriceText: String?,
        val masterShareText: String?,
        val masterSharePercent: Int,
        val fullComment: String?,
        val employeeName: String?
    ) : EventDetailsUiState

    data class Study(
        override val event: ScheduleEvent,
        override val dateLabel: String,
        override val timeRange: String,
        val courseCode: String?,
        val courseTitle: String,
        val teacher: String?,
        val room: String?,
        val attendance: CourseAttendance?,
        val attendanceSummaryText: String?,
        val attendanceRisk: AttendanceRisk?,
        val matchedGradeCourse: CourseGrades?,
        val dateIso: String = event.start.take(10),
        val isModified: Boolean = false,
        val isHoliday: Boolean = false
    ) : EventDetailsUiState

    data class Exam(
        override val event: ScheduleEvent,
        override val dateLabel: String,
        override val timeRange: String,
        val courseCode: String?,
        val courseTitle: String,
        val room: String?,
        val editableExam: ExamEntry?
    ) : EventDetailsUiState
}

data class ScheduleUiState(
    val mode: WidgetMode = WidgetMode.TODAY,
    val filter: EventFilter = EventFilter.ALL,
    val snapshot: WidgetSnapshot = WidgetSnapshot(),
    val projection: ScheduleProjection = projectSchedule(WidgetSnapshot(), WidgetMode.TODAY, EventFilter.ALL),
    val privacyModeEnabled: Boolean = false,
    val setupBannerText: String? = null,
    val isSemesterEnded: Boolean = false,
    val semesterEndDate: String? = null,
    val now: LocalDateTime? = null,
    val isRefreshing: Boolean = false,
    val selectedEventDetails: EventDetailsUiState? = null
)

/**
 * Holds UI state and schedule loading/filtering logic for the Schedule tab.
 */
class ScheduleViewModel(
    private val scheduleRepo: ScheduleRepository,
    private val settings: SchedulePreferences,
    private val attendanceCache: AttendanceCacheStore = InMemoryAttendanceCacheStore(),
    private val gradesCache: GradesCacheStore = InMemoryGradesCacheStore(),
    private val examSource: ExamSource = EmptyExamSource,
    private val widgetPublisher: WidgetPublisher = WidgetPublisher {},
    private val onSnapshotRefreshed: suspend (WidgetSnapshot) -> Unit = {},
    private val onLocalScheduleChanged: suspend (WidgetSnapshot) -> Unit = {},
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val coroutineScope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowProvider: (ZoneId) -> LocalDateTime = { zone -> LocalDateTime.now(zone) }
) : ViewModel() {

    private val scope: CoroutineScope
        get() = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(buildInitialState())
    val uiState: StateFlow<ScheduleUiState> = _uiState.asStateFlow()

    private val _events = Channel<ScheduleUiEvent>(Channel.BUFFERED)
    val events: Flow<ScheduleUiEvent> = _events.receiveAsFlow()

    private var refreshJob: Job? = null
    private var autoSyncJob: Job? = null
    private var refreshToken = 0L
    private var lastAttemptMillis = 0L

    fun selectMode(mode: WidgetMode) {
        _uiState.update { current ->
            if (current.mode == mode) return@update current
            val now = currentNow(current.snapshot)
            current.copy(
                mode = mode,
                projection = project(current.snapshot, mode, current.filter, now),
                now = now
            )
        }
    }

    fun selectFilter(filter: EventFilter) {
        _uiState.update { current ->
            if (current.filter == filter) return@update current
            val now = currentNow(current.snapshot)
            current.copy(
                filter = filter,
                projection = project(current.snapshot, current.mode, filter, now),
                now = now
            )
        }
    }

    fun tick() {
        _uiState.update { current ->
            val now = currentNow(current.snapshot)
            val todayIso = now.toLocalDate().toString()
            if (current.snapshot.date.isNotBlank() && current.snapshot.date != todayIso) {
                val snapshot = scheduleRepo.snapshotForToday()
                val semesterEnd = resolveSemesterEnd(snapshot)
                return@update current.copy(
                    snapshot = snapshot,
                    projection = project(snapshot, current.mode, current.filter, now),
                    setupBannerText = resolveSetupBannerText(),
                    isSemesterEnded = semesterEnd != null,
                    semesterEndDate = semesterEnd,
                    now = now
                )
            }
            current.copy(
                projection = project(current.snapshot, current.mode, current.filter, now),
                now = now
            )
        }
    }

    fun openEventDetails(event: ScheduleEvent) {
        val details = buildEventDetails(event)
        _uiState.update { it.copy(selectedEventDetails = details) }
    }

    fun closeEventDetails() {
        _uiState.update { current ->
            if (current.selectedEventDetails == null) current
            else current.copy(selectedEventDetails = null)
        }
    }

    fun togglePrivacyMode() {
        setPrivacyMode(!_uiState.value.privacyModeEnabled)
    }

    fun setPrivacyMode(enabled: Boolean) {
        settings.privacyModeEnabled = enabled
        _uiState.update { current ->
            if (current.privacyModeEnabled == enabled) return@update current
            val now = current.now ?: currentNow(current.snapshot)
            current.copy(
                privacyModeEnabled = enabled,
                projection = project(current.snapshot, current.mode, current.filter, now, enabled),
                selectedEventDetails = current.selectedEventDetails?.let {
                    buildEventDetails(it.event, privacyModeEnabled = enabled)
                }
            )
        }
    }

    fun isStudyEventModified(event: ScheduleEvent): Boolean {
        if (!event.isStudy || event.isExam) return false
        val dateIso = event.start.take(10)
        val start = TimeUtils.normalizeHhmm(EventFormat.hhmm(event.start)) ?: EventFormat.hhmm(event.start)
        val schedule = runCatching { scheduleRepo.studySchedule() }.getOrNull() ?: return false
        return schedule.exceptions.any {
            it.date == dateIso && !it.canceled &&
                (TimeUtils.normalizeHhmm(it.start) ?: it.start.trim().take(5)) == start
        }
    }

    fun isStudyHoliday(dateIso: String): Boolean {
        val schedule = runCatching { scheduleRepo.studySchedule() }.getOrNull() ?: return false
        return schedule.holidays.contains(dateIso)
    }

    fun cancelStudyEvent(event: ScheduleEvent) {
        if (!event.isStudy || event.isExam) return
        val date = TimeUtils.parseDate(event.start.take(10)) ?: return
        val lesson = lessonFromEvent(event, date.dayOfWeek.value)
        val snapshot = scheduleRepo.cancelLessonOnDate(date, lesson)
        applyLocalSnapshotMutation(snapshot)
    }

    fun overrideStudyEvent(
        event: ScheduleEvent,
        newStart: String,
        newEnd: String,
        newRoom: String
    ): Boolean {
        if (!event.isStudy || event.isExam) return false
        val date = TimeUtils.parseDate(event.start.take(10)) ?: return false
        val normalizedStart = TimeUtils.normalizeHhmm(newStart) ?: return false
        val normalizedEnd = TimeUtils.normalizeHhmm(newEnd) ?: return false
        val startTime = runCatching { LocalTime.parse(normalizedStart) }.getOrNull() ?: return false
        val endTime = runCatching { LocalTime.parse(normalizedEnd) }.getOrNull() ?: return false
        if (!endTime.isAfter(startTime)) return false

        val lesson = lessonFromEvent(event, date.dayOfWeek.value)
        val snapshot = scheduleRepo.overrideLessonOnDate(
            date = date,
            originalLesson = lesson,
            newStart = normalizedStart,
            newEnd = normalizedEnd,
            newRoom = newRoom.trim()
        )
        applyLocalSnapshotMutation(snapshot)
        return true
    }

    fun toggleStudyHoliday(dateIso: String) {
        val date = TimeUtils.parseDate(dateIso) ?: return
        val snapshot = scheduleRepo.toggleHoliday(date)
        applyLocalSnapshotMutation(snapshot)
    }

    fun restoreStudyEvent(event: ScheduleEvent) {
        if (!event.isStudy || event.isExam) return
        val date = TimeUtils.parseDate(event.start.take(10)) ?: return
        val lesson = lessonFromEvent(event, date.dayOfWeek.value)
        val snapshot = scheduleRepo.clearExceptionOnDate(date, lesson)
        applyLocalSnapshotMutation(snapshot)
    }

    fun restoreCanceledException(exception: StudyException) {
        val date = TimeUtils.parseDate(exception.date) ?: return
        val lesson = StudyLesson(
            weekday = date.dayOfWeek.value,
            start = exception.start,
            end = exception.end,
            title = exception.title,
            room = exception.room,
            teacher = exception.teacher
        )
        val snapshot = scheduleRepo.clearExceptionOnDate(date, lesson)
        applyLocalSnapshotMutation(snapshot)
    }

    private fun lessonFromEvent(event: ScheduleEvent, weekday: Int): StudyLesson = StudyLesson(
        weekday = weekday,
        start = EventFormat.hhmm(event.start),
        end = EventFormat.hhmm(event.end),
        title = event.title,
        room = event.location.orEmpty(),
        teacher = event.subtitle.orEmpty()
    )

    private fun applyLocalSnapshotMutation(snapshot: WidgetSnapshot) {
        val now = currentNow(snapshot)
        val banner = resolveSetupBannerText()
        val semesterEnd = resolveSemesterEnd(snapshot)
        _uiState.update { current ->
            current.copy(
                snapshot = snapshot,
                projection = project(snapshot, current.mode, current.filter, now),
                setupBannerText = banner,
                isSemesterEnded = semesterEnd != null,
                semesterEndDate = semesterEnd,
                now = now,
                selectedEventDetails = null
            )
        }
        scope.launch {
            runCatching { widgetPublisher.publish() }
            runCatching { onLocalScheduleChanged(snapshot) }
        }
    }

    fun reload(publishWidget: Boolean = false) {
        val snapshot = scheduleRepo.snapshotForToday()
        val now = currentNow(snapshot)
        val banner = resolveSetupBannerText()
        val semesterEnd = resolveSemesterEnd(snapshot)
        val privacyMode = settings.privacyModeEnabled
        _uiState.update { current ->
            current.copy(
                snapshot = snapshot,
                projection = project(snapshot, current.mode, current.filter, now, privacyMode),
                privacyModeEnabled = privacyMode,
                setupBannerText = banner,
                isSemesterEnded = semesterEnd != null,
                semesterEndDate = semesterEnd,
                now = now,
                selectedEventDetails = current.selectedEventDetails?.let {
                    buildEventDetails(it.event, privacyModeEnabled = privacyMode)
                }
            )
        }
        if (publishWidget) {
            scope.launch { runCatching { widgetPublisher.publish() } }
        }
    }

    fun autoSyncIfStale(): Boolean {
        val state = _uiState.value
        val now = clockMillis()
        val effectiveLastAttempt = maxOf(lastAttemptMillis, state.snapshot.updatedAt)
        val shouldSync = shouldAutoSync(
            isLoggedIn = scheduleRepo.isLoggedIn(),
            isBusy = state.isRefreshing || refreshJob?.isActive == true || autoSyncJob?.isActive == true,
            nowMillis = now,
            lastSuccessfulSyncMillis = state.snapshot.effectiveLastSync,
            lastAttemptMillis = effectiveLastAttempt
        )
        if (!shouldSync) return false

        lastAttemptMillis = now
        val token = refreshToken
        autoSyncJob = scope.launch {
            try {
                val snapshot = withContext(ioDispatcher) {
                    scheduleRepo.refresh().also { fresh ->
                        try {
                            onSnapshotRefreshed(fresh)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Non-fatal notification hook; silent auto-sync still succeeds.
                        }
                    }
                }
                if (token != refreshToken) return@launch
                if (snapshot.sonlineOk) {
                    val nowLocal = currentNow(snapshot)
                    val banner = resolveSetupBannerText()
                    val semesterEnd = resolveSemesterEnd(snapshot)
                    _uiState.update { current ->
                        current.copy(
                            snapshot = snapshot,
                            projection = project(snapshot, current.mode, current.filter, nowLocal),
                            setupBannerText = banner,
                            isSemesterEnded = semesterEnd != null,
                            semesterEndDate = semesterEnd,
                            now = nowLocal
                        )
                    }
                    runCatching { widgetPublisher.publish() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Silent auto-sync swallows offline/transient errors; cooldown prevents retry loops.
            }
        }
        return true
    }

    fun refresh() {
        val token = ++refreshToken
        lastAttemptMillis = clockMillis()
        refreshJob?.cancel()
        autoSyncJob?.cancel()
        _uiState.update { it.copy(isRefreshing = true) }
        refreshJob = scope.launch {
            try {
                val snapshot = withContext(ioDispatcher) {
                    scheduleRepo.refresh().also { fresh ->
                        try {
                            onSnapshotRefreshed(fresh)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Non-fatal notification hook; schedule refresh still succeeds.
                        }
                    }
                }
                if (token != refreshToken) return@launch
                val now = currentNow(snapshot)
                val banner = resolveSetupBannerText()
                val semesterEnd = resolveSemesterEnd(snapshot)
                _uiState.update { current ->
                    current.copy(
                        snapshot = snapshot,
                        projection = project(snapshot, current.mode, current.filter, now),
                        setupBannerText = banner,
                        isSemesterEnded = semesterEnd != null,
                        semesterEndDate = semesterEnd,
                        now = now,
                        isRefreshing = false
                    )
                }
                runCatching { widgetPublisher.publish() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token != refreshToken) return@launch
                _uiState.update { current -> current.copy(isRefreshing = false) }
                _events.trySend(ScheduleUiEvent.RefreshError(e.message ?: "Ошибка обновления"))
            }
        }
    }

    private fun buildInitialState(): ScheduleUiState {
        val mode = WidgetMode.from(settings.widgetMode)
        val filter = EventFilter.ALL
        val snapshot = scheduleRepo.snapshotForToday()
        val now = currentNow(snapshot)
        val semesterEnd = resolveSemesterEnd(snapshot)
        val privacyMode = settings.privacyModeEnabled
        return ScheduleUiState(
            mode = mode,
            filter = filter,
            snapshot = snapshot,
            projection = project(snapshot, mode, filter, now, privacyMode),
            privacyModeEnabled = privacyMode,
            setupBannerText = resolveSetupBannerText(),
            isSemesterEnded = semesterEnd != null,
            semesterEndDate = semesterEnd,
            now = now
        )
    }

    private fun currentNow(snapshot: WidgetSnapshot): LocalDateTime =
        nowProvider(TimeUtils.zone(snapshot.timezone))

    private fun project(
        snapshot: WidgetSnapshot,
        mode: WidgetMode,
        filter: EventFilter,
        now: LocalDateTime,
        privacyModeEnabled: Boolean = settings.privacyModeEnabled
    ): ScheduleProjection = projectSchedule(
        snapshot = snapshot,
        mode = mode,
        filter = filter,
        masterSharePercent = settings.masterSharePercent,
        currencySymbol = scheduleRepo.currencySymbol(),
        attendanceByCourse = loadAttendanceByCourse(),
        now = now,
        privacyModeEnabled = privacyModeEnabled,
        studySchedule = runCatching { scheduleRepo.studySchedule() }.getOrNull()
    )

    private fun loadAttendanceByCourse(): Map<String, CourseAttendance> =
        CourseMatcher.indexAttendance(attendanceCache.load()?.items.orEmpty())

    private fun buildEventDetails(
        event: ScheduleEvent,
        privacyModeEnabled: Boolean = settings.privacyModeEnabled
    ): EventDetailsUiState {
        val dateLabel = EventFormat.dayLabelFull(event.start.take(10))
        val timeRange = EventFormat.timeRange(event)
        return when {
            event.isExam -> buildExamDetails(event, dateLabel, timeRange)
            event.isStudy -> buildStudyDetails(event, dateLabel, timeRange)
            else -> buildWorkDetails(event, dateLabel, timeRange, privacyModeEnabled)
        }
    }

    private fun buildExamDetails(
        event: ScheduleEvent,
        dateLabel: String,
        timeRange: String
    ): EventDetailsUiState.Exam {
        val matchedEntry = examSource.load().firstOrNull { it.id == event.id }
        val editableExam = matchedEntry?.takeIf {
            it.source.isBlank() || it.source.equals(ExamEntry.SOURCE_MANUAL, ignoreCase = true)
        }
        val courseCode = matchedEntry?.courseCode?.trim()?.takeIf { it.isNotBlank() }
            ?: CourseMatcher.extractNormalizedCode(event.title)
        return EventDetailsUiState.Exam(
            event = event,
            dateLabel = dateLabel,
            timeRange = timeRange,
            courseCode = courseCode,
            courseTitle = EventFormat.displayTitle(event),
            room = event.location?.trim()?.takeIf { it.isNotBlank() },
            editableExam = editableExam
        )
    }

    private fun buildStudyDetails(
        event: ScheduleEvent,
        dateLabel: String,
        timeRange: String
    ): EventDetailsUiState.Study {
        val attendance = CourseMatcher.matchAttendance(event, attendanceCache.load()?.items.orEmpty())
        val matchedGradeCourse = CourseMatcher.matchGradeCourse(event, gradesCache.load()?.courses.orEmpty())
        val courseCode = CourseMatcher.extractNormalizedCode(event.title)
        val rawTitle = EventFormat.displayTitle(event)
        val courseTitle = if (courseCode != null && rawTitle.equals(courseCode, ignoreCase = true)) {
            matchedGradeCourse?.title?.trim()?.takeIf { it.isNotBlank() }
                ?: attendance?.courseTitle?.trim()?.takeIf { it.isNotBlank() }
                ?: rawTitle
        } else {
            rawTitle
        }
        val dateIso = event.start.take(10)
        return EventDetailsUiState.Study(
            event = event,
            dateLabel = dateLabel,
            timeRange = timeRange,
            courseCode = courseCode,
            courseTitle = courseTitle,
            teacher = event.subtitle?.trim()?.takeIf { it.isNotBlank() },
            room = event.location?.trim()?.takeIf { it.isNotBlank() },
            attendance = attendance,
            attendanceSummaryText = attendance?.formatSummary(),
            attendanceRisk = attendance?.riskLevel(),
            matchedGradeCourse = matchedGradeCourse,
            dateIso = dateIso,
            isModified = isStudyEventModified(event),
            isHoliday = isStudyHoliday(dateIso)
        )
    }

    private fun buildWorkDetails(
        event: ScheduleEvent,
        dateLabel: String,
        timeRange: String,
        privacyModeEnabled: Boolean
    ): EventDetailsUiState.Work {
        val sharePercent = IncomeCalculator.clampSharePercent(settings.masterSharePercent)
        val currency = scheduleRepo.currencySymbol().trim()
            .ifBlank { IncomeCalculator.DEFAULT_CURRENCY_SYMBOL }
        val clientCents = IncomeCalculator.parsePositiveCents(event.price)
        val clientPriceText = clientCents?.let {
            IncomeCalculator.formatMoney(it, currency, masked = privacyModeEnabled)
        }
        val masterShareText = if (!event.isCanceled && clientCents != null) {
            IncomeCalculator.formatMoney(
                IncomeCalculator.masterShareCents(clientCents, sharePercent),
                currency,
                masked = privacyModeEnabled
            )
        } else {
            null
        }
        val employeeName = event.location?.trim()?.takeIf { it.isNotBlank() }
        val fullComment = event.fullComment?.trim()?.takeIf { it.isNotBlank() }
            ?: event.subtitle?.trim()?.takeIf { it.isNotBlank() && it != employeeName }
        val statusText = event.statusText?.trim()?.takeIf { it.isNotBlank() }
            ?: if (event.isCanceled) "Отменена" else null

        return EventDetailsUiState.Work(
            event = event,
            dateLabel = dateLabel,
            timeRange = timeRange,
            services = event.title.trim().ifBlank { "Запись" },
            clientName = event.client?.trim()?.takeIf { it.isNotBlank() },
            clientPhone = event.clientPhone?.trim()?.takeIf { it.isNotBlank() },
            statusText = statusText,
            isCanceled = event.isCanceled,
            clientPriceText = clientPriceText,
            masterShareText = masterShareText,
            masterSharePercent = sharePercent,
            fullComment = fullComment,
            employeeName = employeeName
        )
    }

    private fun resolveSemesterEnd(snapshot: WidgetSnapshot): String? {
        val schedule = runCatching { scheduleRepo.studySchedule() }.getOrNull() ?: return null
        if (schedule.lessons.isEmpty()) return null
        val semesterEnd = TimeUtils.parseDate(schedule.semesterEnd) ?: return null
        val today = TimeUtils.parseDate(snapshot.date) ?: return null
        return if (today.isAfter(semesterEnd)) schedule.semesterEnd else null
    }

    private fun resolveSetupBannerText(): String? {
        val missingSonline = !scheduleRepo.isLoggedIn()
        val missingFinal = settings.finalLastSync == 0L
        return when {
            missingSonline && missingFinal -> "Подключите Sonline Pro и Final University в настройках →"
            missingSonline -> "Подключите аккаунт Sonline Pro, чтобы видеть рабочие записи →"
            else -> null
        }
    }

    companion object {
        const val AUTO_SYNC_COOLDOWN_MS: Long = 15L * 60L * 1000L

        internal fun shouldAutoSync(
            isLoggedIn: Boolean,
            isBusy: Boolean,
            nowMillis: Long,
            lastSuccessfulSyncMillis: Long,
            lastAttemptMillis: Long,
            cooldownMillis: Long = AUTO_SYNC_COOLDOWN_MS
        ): Boolean {
            if (!isLoggedIn || isBusy) return false
            if (lastSuccessfulSyncMillis > 0L && nowMillis - lastSuccessfulSyncMillis < cooldownMillis) {
                return false
            }
            if (lastAttemptMillis > 0L && nowMillis - lastAttemptMillis < cooldownMillis) {
                return false
            }
            return true
        }

        fun factory(context: Context): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val app = context.applicationContext
                StudyScheduleRepository(app).ensureSeeded()
                val prefs = AppPrefs(app)
                val coordinator = BackgroundSyncCoordinator.from(app)
                return ScheduleViewModel(
                    scheduleRepo = ScheduleRepository(app),
                    settings = prefs,
                    attendanceCache = PrefsAttendanceCacheStore(prefs),
                    gradesCache = PrefsGradesCacheStore(prefs),
                    examSource = ExamRepository(app),
                    widgetPublisher = WidgetPublisher { WidgetUpdater.publish(app) },
                    onSnapshotRefreshed = { snapshot ->
                        coordinator.onManualSnapshotRefreshed(snapshot)
                    },
                    onLocalScheduleChanged = { snapshot ->
                        coordinator.onLocalScheduleEdited(snapshot)
                    }
                ) as T
            }
        }
    }
}
