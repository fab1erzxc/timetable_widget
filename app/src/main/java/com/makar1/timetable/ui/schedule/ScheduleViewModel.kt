package com.makar1.timetable.ui.schedule

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.makar1.timetable.EventFilter
import com.makar1.timetable.ScheduleProjection
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.AttendanceCacheStore
import com.makar1.timetable.data.CourseAttendance
import com.makar1.timetable.data.CourseMatcher
import com.makar1.timetable.data.InMemoryAttendanceCacheStore
import com.makar1.timetable.data.PrefsAttendanceCacheStore
import com.makar1.timetable.data.SchedulePreferences
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.data.StudyScheduleRepository
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.projectSchedule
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
import java.time.ZoneId

fun interface WidgetPublisher {
    suspend fun publish()
}

sealed interface ScheduleUiEvent {
    data class RefreshError(val message: String) : ScheduleUiEvent
}

data class ScheduleUiState(
    val mode: WidgetMode = WidgetMode.TODAY,
    val filter: EventFilter = EventFilter.ALL,
    val snapshot: WidgetSnapshot = WidgetSnapshot(),
    val projection: ScheduleProjection = projectSchedule(WidgetSnapshot(), WidgetMode.TODAY, EventFilter.ALL),
    val setupBannerText: String? = null,
    val isSemesterEnded: Boolean = false,
    val semesterEndDate: String? = null,
    val now: LocalDateTime? = null,
    val isRefreshing: Boolean = false
)

/**
 * Holds UI state and schedule loading/filtering logic for the Schedule tab.
 */
class ScheduleViewModel(
    private val scheduleRepo: ScheduleRepository,
    private val settings: SchedulePreferences,
    private val attendanceCache: AttendanceCacheStore = InMemoryAttendanceCacheStore(),
    private val widgetPublisher: WidgetPublisher = WidgetPublisher {},
    private val onSnapshotRefreshed: suspend (WidgetSnapshot) -> Unit = {},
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

    fun reload(publishWidget: Boolean = false) {
        val snapshot = scheduleRepo.snapshotForToday()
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
                now = now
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
        return ScheduleUiState(
            mode = mode,
            filter = filter,
            snapshot = snapshot,
            projection = project(snapshot, mode, filter, now),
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
        now: LocalDateTime
    ): ScheduleProjection = projectSchedule(
        snapshot = snapshot,
        mode = mode,
        filter = filter,
        masterSharePercent = settings.masterSharePercent,
        currencySymbol = scheduleRepo.currencySymbol(),
        attendanceByCourse = loadAttendanceByCourse(),
        now = now
    )

    private fun loadAttendanceByCourse(): Map<String, CourseAttendance> =
        CourseMatcher.indexAttendance(attendanceCache.load()?.items.orEmpty())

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
                    widgetPublisher = WidgetPublisher { WidgetUpdater.publish(app) },
                    onSnapshotRefreshed = { snapshot ->
                        coordinator.onManualSnapshotRefreshed(snapshot)
                    }
                ) as T
            }
        }
    }
}
