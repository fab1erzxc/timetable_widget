package com.makar1.timetable.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.AttendanceBaselineStore
import com.makar1.timetable.data.AttendanceCacheStore
import com.makar1.timetable.data.EveningPreviewSettings
import com.makar1.timetable.data.ExamEntry
import com.makar1.timetable.data.ExamReminderSettings
import com.makar1.timetable.data.ExamRepository
import com.makar1.timetable.data.ExamStore
import com.makar1.timetable.data.FinalCredentialsStore
import com.makar1.timetable.data.FinalSyncResult
import com.makar1.timetable.data.GradesBaselineStore
import com.makar1.timetable.data.GradesCacheStore
import com.makar1.timetable.data.InMemoryAttendanceBaselineStore
import com.makar1.timetable.data.InMemoryAttendanceCacheStore
import com.makar1.timetable.data.InMemoryExamFileStorage
import com.makar1.timetable.data.InMemoryFinalCredentialsStore
import com.makar1.timetable.data.InMemoryGradesBaselineStore
import com.makar1.timetable.data.InMemoryGradesCacheStore
import com.makar1.timetable.data.IncomeCalculator
import com.makar1.timetable.data.PrefsAttendanceBaselineStore
import com.makar1.timetable.data.PrefsAttendanceCacheStore
import com.makar1.timetable.data.PrefsFinalCredentialsStore
import com.makar1.timetable.data.PrefsGradesBaselineStore
import com.makar1.timetable.data.PrefsGradesCacheStore
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.data.SettingsPreferences
import com.makar1.timetable.data.SonlinePlace
import com.makar1.timetable.data.StudySchedule
import com.makar1.timetable.data.StudyScheduleRepository
import com.makar1.timetable.data.StudySource
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.data.WorkDepartureSettings
import com.makar1.timetable.ui.schedule.WidgetPublisher
import com.makar1.timetable.util.EventFormat
import com.makar1.timetable.widget.WidgetMode
import com.makar1.timetable.widget.WidgetUpdater
import com.makar1.timetable.work.RefreshScheduler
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
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

interface RefreshSchedulerClient {
    fun scheduleInterval(minutes: Long)
    fun scheduleMidnight()
    fun scheduleWorkDeparture() {}
    fun scheduleEveningPreview() {}
    fun scheduleExamReminder() {}
}

data class ExamDraft(
    val date: String,
    val start: String,
    val end: String,
    val courseCode: String,
    val title: String,
    val room: String
)

sealed interface SettingsUiEvent {
    data class ShowToast(val message: String) : SettingsUiEvent
    data object ClearSonlinePassword : SettingsUiEvent
    data object ClearFinalPassword : SettingsUiEvent
    data object FinalCredentialsChanged : SettingsUiEvent
    data object MasterShareChanged : SettingsUiEvent
    data object ExamsChanged : SettingsUiEvent
    data object ScheduleNeedsRefresh : SettingsUiEvent
    data object LoginFailed : SettingsUiEvent
    data object RequestNotificationPermission : SettingsUiEvent
}

data class SettingsUiState(
    val widgetMode: WidgetMode = WidgetMode.TODAY,
    val intervalMinutes: Long = 30L,
    val showClientsInWidget: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val notifyWorkBookingChanges: Boolean = true,
    val notifyWorkDeparture: Boolean = true,
    val workDepartureLeadMinutes: Int = WorkDepartureSettings.DEFAULT_LEAD_MINUTES,
    val notifyEveningPreview: Boolean = true,
    val notifyGrades: Boolean = true,
    val notifyAttendanceRisk: Boolean = true,
    val notifyExamReminders: Boolean = true,
    val examReminderLeadMinutes: Int = ExamReminderSettings.DEFAULT_LEAD_MINUTES,
    val eveningSleepMinutes: Int = EveningPreviewSettings.DEFAULT_SLEEP_MINUTES,
    val eveningMorningPrepMinutes: Int = EveningPreviewSettings.DEFAULT_MORNING_PREP_MINUTES,
    val eveningWindDownMinutes: Int = EveningPreviewSettings.DEFAULT_WIND_DOWN_MINUTES,
    val eveningCutoffMinutes: Int = EveningPreviewSettings.DEFAULT_CUTOFF_MINUTES,
    val canScheduleExactAlarms: Boolean = true,
    val masterSharePercent: Int = IncomeCalculator.DEFAULT_SHARE_PERCENT,
    val isLoggedIn: Boolean = false,
    val accountName: String = "",
    val accountLogin: String = "",
    val editingAccount: Boolean = false,
    val isLoggingIn: Boolean = false,
    val places: List<SonlinePlace> = emptyList(),
    val selectedPlaceId: Long = 0L,
    val sonlineSyncStatus: String = "",
    val finalStudent: String = "",
    val hasFinalCredentials: Boolean = false,
    val semesterStart: String = "",
    val semesterEnd: String = "",
    val isFinalSyncing: Boolean = false,
    val finalStatus: String = "",
    val studyInfo: String = "",
    val exams: List<ExamEntry> = emptyList()
) {
    val effectiveNotifyWorkBookingChanges: Boolean
        get() = notificationsEnabled && notifyWorkBookingChanges

    val effectiveNotifyWorkDeparture: Boolean
        get() = notificationsEnabled && notifyWorkDeparture

    val effectiveNotifyEveningPreview: Boolean
        get() = notificationsEnabled && notifyEveningPreview

    val effectiveNotifyGrades: Boolean
        get() = notificationsEnabled && notifyGrades

    val effectiveNotifyAttendanceRisk: Boolean
        get() = notificationsEnabled && notifyAttendanceRisk

    val effectiveNotifyExamReminders: Boolean
        get() = notificationsEnabled && notifyExamReminders
}

/**
 * Holds UI state and user actions for the Settings tab (widget options, Sonline auth/salons,
 * Final SIS sync, and study JSON import/export/reset).
 */
class SettingsViewModel(
    private val scheduleRepo: ScheduleRepository,
    private val studySource: StudySource,
    private val settings: SettingsPreferences,
    private val refreshScheduler: RefreshSchedulerClient,
    private val finalCredentials: FinalCredentialsStore = InMemoryFinalCredentialsStore(),
    private val gradesCacheStore: GradesCacheStore = InMemoryGradesCacheStore(),
    private val gradesBaselineStore: GradesBaselineStore = InMemoryGradesBaselineStore(),
    private val attendanceCacheStore: AttendanceCacheStore = InMemoryAttendanceCacheStore(),
    private val attendanceBaselineStore: AttendanceBaselineStore = InMemoryAttendanceBaselineStore(),
    private val examStore: ExamStore = ExamRepository(InMemoryExamFileStorage()),
    private val widgetPublisher: WidgetPublisher = WidgetPublisher {},
    private val canScheduleExactAlarms: () -> Boolean = { true },
    private val todayProvider: () -> LocalDate = { LocalDate.now() },
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val coroutineScope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val scope: CoroutineScope
        get() = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(buildInitialState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private val _events = Channel<SettingsUiEvent>(Channel.BUFFERED)
    val events: Flow<SettingsUiEvent> = _events.receiveAsFlow()

    private var placesLoadJob: Job? = null

    init {
        if (_uiState.value.isLoggedIn && _uiState.value.places.isEmpty()) {
            loadPlaces()
        }
    }

    fun selectWidgetMode(mode: WidgetMode) {
        if (settings.widgetMode != mode.name) {
            settings.widgetMode = mode.name
            _uiState.update { it.copy(widgetMode = mode) }
            scope.launch { runCatching { widgetPublisher.publish() } }
        }
    }

    fun selectInterval(minutes: Long) {
        if (settings.intervalMinutes != minutes) {
            settings.intervalMinutes = minutes
            _uiState.update { it.copy(intervalMinutes = minutes) }
            refreshScheduler.scheduleInterval(minutes)
            _events.trySend(SettingsUiEvent.ShowToast("Автообновление: каждые $minutes мин"))
        }
    }

    fun setShowClientsInWidget(checked: Boolean) {
        if (settings.showClientsInWidget != checked) {
            settings.showClientsInWidget = checked
            _uiState.update { it.copy(showClientsInWidget = checked) }
            scope.launch { runCatching { widgetPublisher.publish() } }
        }
    }

    fun setNotificationsEnabled(checked: Boolean) {
        if (settings.notificationsEnabled != checked) {
            settings.notificationsEnabled = checked
            _uiState.update {
                it.copy(
                    notificationsEnabled = checked,
                    canScheduleExactAlarms = canScheduleExactAlarms()
                )
            }
            refreshScheduler.scheduleWorkDeparture()
            refreshScheduler.scheduleEveningPreview()
            refreshScheduler.scheduleExamReminder()
            val hasActiveChannel = settings.notifyWorkBookingChanges ||
                settings.notifyWorkDeparture ||
                settings.notifyEveningPreview ||
                settings.notifyGrades ||
                settings.notifyAttendanceRisk ||
                settings.notifyExamReminders
            if (checked && hasActiveChannel) {
                _events.trySend(SettingsUiEvent.RequestNotificationPermission)
            }
        }
    }

    fun setNotifyExamReminders(checked: Boolean) {
        if (settings.notifyExamReminders != checked) {
            settings.notifyExamReminders = checked
            _uiState.update {
                it.copy(
                    notifyExamReminders = checked,
                    canScheduleExactAlarms = canScheduleExactAlarms()
                )
            }
            refreshScheduler.scheduleExamReminder()
            if (checked && settings.notificationsEnabled) {
                _events.trySend(SettingsUiEvent.RequestNotificationPermission)
            }
        }
    }

    fun updateExamReminderLeadMinutes(raw: String) {
        val parsed = raw.trim().toIntOrNull()
        val min = ExamReminderSettings.MIN_LEAD_MINUTES
        val max = ExamReminderSettings.MAX_LEAD_MINUTES
        if (parsed == null || parsed !in min..max) {
            _events.trySend(SettingsUiEvent.ShowToast("Укажите от $min до $max минут"))
            return
        }
        settings.examReminderLeadMinutes = parsed
        _uiState.update { it.copy(examReminderLeadMinutes = parsed) }
        refreshScheduler.scheduleExamReminder()
        _events.trySend(SettingsUiEvent.ShowToast("Напоминание за $parsed мин до экзамена"))
    }

    fun setNotifyGrades(checked: Boolean) {
        if (settings.notifyGrades != checked) {
            settings.notifyGrades = checked
            _uiState.update { it.copy(notifyGrades = checked) }
            if (checked && settings.notificationsEnabled) {
                _events.trySend(SettingsUiEvent.RequestNotificationPermission)
            }
        }
    }

    fun setNotifyAttendanceRisk(checked: Boolean) {
        if (settings.notifyAttendanceRisk != checked) {
            settings.notifyAttendanceRisk = checked
            _uiState.update { it.copy(notifyAttendanceRisk = checked) }
            if (checked && settings.notificationsEnabled) {
                _events.trySend(SettingsUiEvent.RequestNotificationPermission)
            }
        }
    }

    fun setNotifyWorkBookingChanges(checked: Boolean) {
        if (settings.notifyWorkBookingChanges != checked) {
            settings.notifyWorkBookingChanges = checked
            _uiState.update { it.copy(notifyWorkBookingChanges = checked) }
            if (checked && settings.notificationsEnabled) {
                _events.trySend(SettingsUiEvent.RequestNotificationPermission)
            }
        }
    }

    fun setNotifyWorkDeparture(checked: Boolean) {
        if (settings.notifyWorkDeparture != checked) {
            settings.notifyWorkDeparture = checked
            _uiState.update {
                it.copy(
                    notifyWorkDeparture = checked,
                    canScheduleExactAlarms = canScheduleExactAlarms()
                )
            }
            refreshScheduler.scheduleWorkDeparture()
            if (checked && settings.notificationsEnabled) {
                _events.trySend(SettingsUiEvent.RequestNotificationPermission)
            }
        }
    }

    fun updateWorkDepartureLeadMinutes(raw: String) {
        val parsed = raw.trim().toIntOrNull()
        val min = WorkDepartureSettings.MIN_LEAD_MINUTES
        val max = WorkDepartureSettings.MAX_LEAD_MINUTES
        if (parsed == null || parsed !in min..max) {
            _events.trySend(SettingsUiEvent.ShowToast("Укажите от $min до $max минут"))
            return
        }
        settings.workDepartureLeadMinutes = parsed
        _uiState.update { it.copy(workDepartureLeadMinutes = parsed) }
        refreshScheduler.scheduleWorkDeparture()
        _events.trySend(SettingsUiEvent.ShowToast("Напоминание за $parsed мин до записи"))
    }

    fun setNotifyEveningPreview(checked: Boolean) {
        if (settings.notifyEveningPreview != checked) {
            settings.notifyEveningPreview = checked
            _uiState.update {
                it.copy(
                    notifyEveningPreview = checked,
                    canScheduleExactAlarms = canScheduleExactAlarms()
                )
            }
            refreshScheduler.scheduleEveningPreview()
            if (checked && settings.notificationsEnabled) {
                _events.trySend(SettingsUiEvent.RequestNotificationPermission)
            }
        }
    }

    fun updateEveningPreviewSettings(
        sleepHoursRaw: String,
        morningPrepMinutesRaw: String,
        windDownHoursRaw: String,
        cutoffRaw: String
    ) {
        val sleepMinutes = EveningPreviewSettings.parseHoursToMinutes(
            raw = sleepHoursRaw,
            minMinutes = EveningPreviewSettings.MIN_SLEEP_MINUTES,
            maxMinutes = EveningPreviewSettings.MAX_SLEEP_MINUTES
        )
        if (sleepMinutes == null) {
            _events.trySend(SettingsUiEvent.ShowToast("Сон: укажите от 4 до 12 часов"))
            return
        }
        val morningPrepMinutes = morningPrepMinutesRaw.trim().toIntOrNull()?.takeIf {
            it in EveningPreviewSettings.MIN_MORNING_PREP_MINUTES..EveningPreviewSettings.MAX_MORNING_PREP_MINUTES
        }
        if (morningPrepMinutes == null) {
            _events.trySend(SettingsUiEvent.ShowToast("Утренние сборы: укажите от 0 до 240 минут"))
            return
        }
        val windDownMinutes = EveningPreviewSettings.parseHoursToMinutes(
            raw = windDownHoursRaw,
            minMinutes = EveningPreviewSettings.MIN_WIND_DOWN_MINUTES,
            maxMinutes = EveningPreviewSettings.MAX_WIND_DOWN_MINUTES
        )
        if (windDownMinutes == null) {
            _events.trySend(SettingsUiEvent.ShowToast("Запас до отбоя: укажите от 0 до 4 часов"))
            return
        }
        val cutoffMinutes = EveningPreviewSettings.parseCutoff(cutoffRaw)
        if (cutoffMinutes == null) {
            _events.trySend(SettingsUiEvent.ShowToast("Потолок вечера: формат ЧЧ:ММ (18:00–23:59)"))
            return
        }

        settings.eveningSleepMinutes = sleepMinutes
        settings.eveningMorningPrepMinutes = morningPrepMinutes
        settings.eveningWindDownMinutes = windDownMinutes
        settings.eveningCutoffMinutes = cutoffMinutes
        _uiState.update {
            it.copy(
                eveningSleepMinutes = sleepMinutes,
                eveningMorningPrepMinutes = morningPrepMinutes,
                eveningWindDownMinutes = windDownMinutes,
                eveningCutoffMinutes = cutoffMinutes
            )
        }
        refreshScheduler.scheduleEveningPreview()
        scope.launch { runCatching { widgetPublisher.publish() } }
        _events.trySend(SettingsUiEvent.ShowToast("Настройки вечернего уведомления сохранены"))
    }

    fun startEditingAccount() {
        _uiState.update { it.copy(editingAccount = true) }
    }

    fun cancelEditingAccount() {
        _uiState.update { it.copy(editingAccount = false) }
        _events.trySend(SettingsUiEvent.ClearSonlinePassword)
    }

    fun selectPlace(place: SonlinePlace) {
        if (place.id == scheduleRepo.currentPlaceId()) return
        scheduleRepo.selectPlace(place.id, place.title)
        _uiState.update { it.copy(selectedPlaceId = place.id) }
        _events.trySend(SettingsUiEvent.ScheduleNeedsRefresh)
    }

    fun login(login: String, password: String) {
        val trimmedLogin = login.trim()
        if (trimmedLogin.isBlank() || password.isBlank()) {
            _events.trySend(SettingsUiEvent.ShowToast("Введите логин и пароль Sonline"))
            return
        }

        _uiState.update { it.copy(isLoggingIn = true) }
        scope.launch {
            try {
                withContext(ioDispatcher) { scheduleRepo.login(trimmedLogin, password) }
                _uiState.update { current ->
                    applyAccountState(
                        current.copy(isLoggingIn = false, editingAccount = false)
                    )
                }
                _events.trySend(SettingsUiEvent.ClearSonlinePassword)
                _events.trySend(SettingsUiEvent.ScheduleNeedsRefresh)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { current ->
                    current.copy(
                        isLoggingIn = false,
                        sonlineSyncStatus = "Ошибка входа: ${e.message}"
                    )
                }
                _events.trySend(SettingsUiEvent.LoginFailed)
                _events.trySend(SettingsUiEvent.ShowToast("Не удалось войти: ${e.message}"))
            }
        }
    }

    fun logout() {
        scheduleRepo.logout()
        _uiState.update { current ->
            current.copy(
                isLoggedIn = false,
                editingAccount = false,
                accountName = "",
                accountLogin = "",
                places = emptyList(),
                selectedPlaceId = 0L
            )
        }
        _events.trySend(SettingsUiEvent.ClearSonlinePassword)
        _events.trySend(SettingsUiEvent.ScheduleNeedsRefresh)
    }

    fun onWidgetHelpClicked() {
        _events.trySend(SettingsUiEvent.ShowToast("Долгое нажатие на рабочем столе → Виджеты → «Расписание»"))
    }

    fun updateMasterSharePercent(raw: String) {
        val parsed = raw.trim().toIntOrNull()
        if (parsed == null || parsed !in IncomeCalculator.MIN_SHARE_PERCENT..IncomeCalculator.MAX_SHARE_PERCENT) {
            _events.trySend(SettingsUiEvent.ShowToast("Укажите процент от 1 до 100"))
            return
        }
        settings.masterSharePercent = parsed
        _uiState.update { it.copy(masterSharePercent = parsed) }
        _events.trySend(SettingsUiEvent.MasterShareChanged)
        _events.trySend(SettingsUiEvent.ShowToast("Доля мастера: $parsed%"))
    }

    fun updateSemesterStart(date: LocalDate) {
        _uiState.update { it.copy(semesterStart = date.toString()) }
    }

    fun updateSemesterEnd(date: LocalDate) {
        _uiState.update { it.copy(semesterEnd = date.toString()) }
    }

    fun saveFinalCredentials(student: String, password: String) {
        val trimmedStudent = student.trim()
        if (trimmedStudent.isBlank() || password.isBlank()) {
            _events.trySend(SettingsUiEvent.ShowToast("Введите логин и пароль СИС"))
            return
        }
        persistFinalCredentials(trimmedStudent, password)
        _uiState.update {
            it.copy(
                finalStudent = trimmedStudent,
                hasFinalCredentials = true,
                finalStatus = "Доступ к СИС сохранён ($trimmedStudent)"
            )
        }
        _events.trySend(SettingsUiEvent.ClearFinalPassword)
        _events.trySend(SettingsUiEvent.FinalCredentialsChanged)
        _events.trySend(SettingsUiEvent.ShowToast("Доступ Final СИС сохранён"))
    }

    fun logoutFinal() {
        finalCredentials.clearFinal()
        clearFinalAcademicCaches()
        _uiState.update {
            it.copy(
                finalStudent = "",
                hasFinalCredentials = false,
                finalStatus = buildFinalStatus()
            )
        }
        _events.trySend(SettingsUiEvent.ClearFinalPassword)
        _events.trySend(SettingsUiEvent.FinalCredentialsChanged)
        _events.trySend(SettingsUiEvent.ShowToast("Доступ Final СИС очищен"))
    }

    fun syncFinalSchedule(student: String, password: String, startRaw: String, endRaw: String) {
        val trimmedStudent = student.trim()
        val effectivePassword = password.ifBlank {
            if (trimmedStudent == finalCredentials.finalStudent) finalCredentials.finalPassword else ""
        }
        val start = runCatching { LocalDate.parse(startRaw.trim()) }.getOrNull()
        val end = runCatching { LocalDate.parse(endRaw.trim()) }.getOrNull()

        if (trimmedStudent.isBlank() || effectivePassword.isBlank()) {
            _events.trySend(SettingsUiEvent.ShowToast("Введите логин и пароль СИС"))
            return
        }
        if (start == null || end == null || end.isBefore(start)) {
            _events.trySend(SettingsUiEvent.ShowToast("Проверьте даты семестра"))
            return
        }

        _uiState.update {
            it.copy(
                isFinalSyncing = true,
                finalStatus = "Вход в СИС и загрузка расписания…"
            )
        }
        scope.launch {
            try {
                val result = withContext(ioDispatcher) {
                    studySource.syncFromFinal(trimmedStudent, effectivePassword, start, end)
                }
                val credentialsChanged = persistFinalCredentials(trimmedStudent, effectivePassword)
                when (result) {
                    FinalSyncResult.Empty -> {
                        _uiState.update {
                            it.copy(
                                isFinalSyncing = false,
                                finalStudent = trimmedStudent,
                                hasFinalCredentials = finalCredentials.hasCredentials(),
                                finalStatus = "СИС вернул пустое расписание (каникулы?). Старое сохранено."
                            )
                        }
                        if (password.isNotBlank()) _events.trySend(SettingsUiEvent.ClearFinalPassword)
                        if (credentialsChanged) _events.trySend(SettingsUiEvent.FinalCredentialsChanged)
                    }
                    is FinalSyncResult.Imported -> {
                        refreshScheduler.scheduleMidnight()
                        settings.semesterStart = start.toString()
                        settings.semesterEnd = end.toString()
                        settings.finalLastSync = clockMillis()
                        val status = buildString {
                            append("Загружено: ")
                            append(result.schedule.lessons.size)
                            append(" занятий · ")
                            append(result.student.name)
                            if (result.student.department.isNotBlank()) {
                                append(" · ")
                                append(result.student.department)
                            }
                        }
                        _uiState.update {
                            it.copy(
                                isFinalSyncing = false,
                                finalStudent = trimmedStudent,
                                hasFinalCredentials = finalCredentials.hasCredentials(),
                                semesterStart = start.toString(),
                                semesterEnd = end.toString(),
                                finalStatus = status,
                                studyInfo = buildStudyInfo()
                            )
                        }
                        _events.trySend(SettingsUiEvent.ClearFinalPassword)
                        if (credentialsChanged) _events.trySend(SettingsUiEvent.FinalCredentialsChanged)
                        _events.trySend(SettingsUiEvent.ScheduleNeedsRefresh)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isFinalSyncing = false,
                        finalStatus = "Ошибка: ${e.message}"
                    )
                }
                _events.trySend(SettingsUiEvent.ShowToast("Не удалось загрузить: ${e.message}"))
            }
        }
    }

    private fun persistFinalCredentials(student: String, password: String): Boolean {
        val previousStudent = finalCredentials.finalStudent
        val changed = previousStudent != student || finalCredentials.finalPassword != password
        if (previousStudent.isNotBlank() && previousStudent != student) {
            clearFinalAcademicCaches()
        }
        finalCredentials.finalStudent = student
        finalCredentials.finalPassword = password
        return changed
    }

    private fun clearFinalAcademicCaches() {
        gradesCacheStore.clear()
        gradesBaselineStore.clear()
        attendanceCacheStore.clear()
        attendanceBaselineStore.clear()
    }

    fun importStudyJson(jsonText: String) {
        runCatching {
            val parsed = studySource.save(jsonText)
            refreshScheduler.scheduleMidnight()
            syncMetadataAfterLocalStudyChange(parsed)
            _events.trySend(SettingsUiEvent.ScheduleNeedsRefresh)
            _events.trySend(SettingsUiEvent.ShowToast("Импортировано занятий: ${parsed.lessons.size}"))
        }.onFailure {
            _events.trySend(SettingsUiEvent.ShowToast("Ошибка импорта: ${it.message}"))
        }
    }

    fun exportStudyJson(): String = studySource.rawJson()

    fun resetStudyToSample() {
        studySource.resetToSample()
        val loaded = studySource.load()
        refreshScheduler.scheduleMidnight()
        syncMetadataAfterLocalStudyChange(loaded)
        _events.trySend(SettingsUiEvent.ScheduleNeedsRefresh)
        _events.trySend(SettingsUiEvent.ShowToast("Расписание учёбы сброшено к примеру"))
    }

    private fun syncMetadataAfterLocalStudyChange(schedule: StudySchedule) {
        settings.finalLastSync = 0L
        settings.semesterStart = schedule.semesterStart
        settings.semesterEnd = schedule.semesterEnd
        _uiState.update {
            it.copy(
                semesterStart = schedule.semesterStart,
                semesterEnd = schedule.semesterEnd,
                finalStatus = buildFinalStatus(),
                studyInfo = buildStudyInfo()
            )
        }
    }

    fun addExam(draft: ExamDraft): Boolean = runCatching {
        examStore.add(
            ExamEntry(
                date = draft.date,
                start = draft.start,
                end = draft.end,
                courseCode = draft.courseCode,
                title = draft.title,
                room = draft.room,
                source = ExamEntry.SOURCE_MANUAL
            )
        )
    }.fold(
        onSuccess = { updated ->
            refreshScheduler.scheduleMidnight()
            refreshScheduler.scheduleExamReminder()
            _uiState.update { it.copy(exams = updated) }
            _events.trySend(SettingsUiEvent.ExamsChanged)
            _events.trySend(SettingsUiEvent.ShowToast("Экзамен добавлен"))
            true
        },
        onFailure = { error ->
            _events.trySend(SettingsUiEvent.ShowToast(error.message ?: "Не удалось добавить экзамен"))
            false
        }
    )

    fun updateExam(id: String, draft: ExamDraft): Boolean = runCatching {
        val existingSource = _uiState.value.exams.firstOrNull { it.id == id }?.source
            ?: ExamEntry.SOURCE_MANUAL
        examStore.update(
            ExamEntry(
                id = id,
                date = draft.date,
                start = draft.start,
                end = draft.end,
                courseCode = draft.courseCode,
                title = draft.title,
                room = draft.room,
                source = existingSource
            )
        )
    }.fold(
        onSuccess = { updated ->
            refreshScheduler.scheduleMidnight()
            refreshScheduler.scheduleExamReminder()
            _uiState.update { it.copy(exams = updated) }
            _events.trySend(SettingsUiEvent.ExamsChanged)
            _events.trySend(SettingsUiEvent.ShowToast("Экзамен обновлён"))
            true
        },
        onFailure = { error ->
            _events.trySend(SettingsUiEvent.ShowToast(error.message ?: "Не удалось обновить экзамен"))
            false
        }
    )

    fun deleteExam(id: String) {
        val updated = examStore.delete(id)
        refreshScheduler.scheduleMidnight()
        refreshScheduler.scheduleExamReminder()
        _uiState.update { it.copy(exams = updated) }
        _events.trySend(SettingsUiEvent.ExamsChanged)
        _events.trySend(SettingsUiEvent.ShowToast("Экзамен удалён"))
    }

    fun importExamsJson(jsonText: String) {
        runCatching {
            val result = examStore.importJson(jsonText)
            refreshScheduler.scheduleMidnight()
            refreshScheduler.scheduleExamReminder()
            _uiState.update { it.copy(exams = result.exams) }
            _events.trySend(SettingsUiEvent.ExamsChanged)
            _events.trySend(SettingsUiEvent.ShowToast("Импортировано экзаменов: ${result.importedCount}"))
        }.onFailure { error ->
            _events.trySend(SettingsUiEvent.ShowToast("Ошибка импорта экзаменов: ${error.message}"))
        }
    }

    fun syncSnapshotStatus(snapshot: WidgetSnapshot) {
        val detail = when {
            snapshot.sonlineOk -> "Данные Sonline актуальны (${EventFormat.formatTime(snapshot.effectiveLastSync)})"
            !snapshot.message.isNullOrBlank() -> snapshot.message
            else -> ""
        }
        _uiState.update { current ->
            applyAccountState(current).copy(sonlineSyncStatus = detail)
        }
    }

    fun onRefreshFailed(message: String) {
        _uiState.update { it.copy(sonlineSyncStatus = "Ошибка обновления: $message") }
    }

    fun onResume() {
        val prevExact = _uiState.value.canScheduleExactAlarms
        val nowExact = canScheduleExactAlarms()
        _uiState.update { current ->
            val updated = applyAccountState(current)
            updated.copy(
                widgetMode = WidgetMode.from(settings.widgetMode),
                intervalMinutes = settings.intervalMinutes,
                showClientsInWidget = settings.showClientsInWidget,
                notificationsEnabled = settings.notificationsEnabled,
                notifyWorkBookingChanges = settings.notifyWorkBookingChanges,
                notifyWorkDeparture = settings.notifyWorkDeparture,
                workDepartureLeadMinutes = WorkDepartureSettings.clampLeadMinutes(settings.workDepartureLeadMinutes),
                notifyEveningPreview = settings.notifyEveningPreview,
                notifyGrades = settings.notifyGrades,
                notifyAttendanceRisk = settings.notifyAttendanceRisk,
                notifyExamReminders = settings.notifyExamReminders,
                examReminderLeadMinutes = ExamReminderSettings.clampLeadMinutes(settings.examReminderLeadMinutes),
                eveningSleepMinutes = EveningPreviewSettings.clampSleepMinutes(settings.eveningSleepMinutes),
                eveningMorningPrepMinutes = EveningPreviewSettings.clampMorningPrepMinutes(settings.eveningMorningPrepMinutes),
                eveningWindDownMinutes = EveningPreviewSettings.clampWindDownMinutes(settings.eveningWindDownMinutes),
                eveningCutoffMinutes = EveningPreviewSettings.clampCutoffMinutes(settings.eveningCutoffMinutes),
                canScheduleExactAlarms = nowExact,
                masterSharePercent = IncomeCalculator.clampSharePercent(settings.masterSharePercent),
                editingAccount = if (updated.isLoggedIn) current.editingAccount else false,
                finalStudent = finalCredentials.finalStudent,
                hasFinalCredentials = finalCredentials.hasCredentials(),
                studyInfo = buildStudyInfo(),
                exams = examStore.load()
            )
        }
        if (prevExact != nowExact) {
            refreshScheduler.scheduleWorkDeparture()
            refreshScheduler.scheduleEveningPreview()
            refreshScheduler.scheduleExamReminder()
        }
        val state = _uiState.value
        if (state.isLoggedIn && state.places.isEmpty()) {
            loadPlaces()
        }
    }

    private fun loadPlaces() {
        if (placesLoadJob?.isActive == true) return
        placesLoadJob = scope.launch {
            try {
                val loaded = withContext(ioDispatcher) { scheduleRepo.loadPlaces() }
                _uiState.update { current ->
                    current.copy(
                        places = loaded,
                        selectedPlaceId = scheduleRepo.currentPlaceId(),
                        sonlineSyncStatus = "Салонов: ${loaded.size}"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { current ->
                    current.copy(sonlineSyncStatus = "Не удалось загрузить салоны: ${e.message}")
                }
            }
        }
    }

    private fun applyAccountState(state: SettingsUiState): SettingsUiState {
        val loggedIn = scheduleRepo.isLoggedIn()
        return state.copy(
            isLoggedIn = loggedIn,
            accountName = if (loggedIn) settings.userName.ifBlank { settings.userLogin } else "",
            accountLogin = settings.userLogin,
            places = if (loggedIn) scheduleRepo.places() else emptyList(),
            selectedPlaceId = if (loggedIn) scheduleRepo.currentPlaceId() else 0L
        )
    }

    private fun buildInitialState(): SettingsUiState {
        val today = todayProvider()
        val defaultStart = today.minusWeeks(11)
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val defaultEnd = today.plusWeeks(9)
            .with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))

        val loggedIn = scheduleRepo.isLoggedIn()
        return SettingsUiState(
            widgetMode = WidgetMode.from(settings.widgetMode),
            intervalMinutes = settings.intervalMinutes,
            showClientsInWidget = settings.showClientsInWidget,
            notificationsEnabled = settings.notificationsEnabled,
            notifyWorkBookingChanges = settings.notifyWorkBookingChanges,
            notifyWorkDeparture = settings.notifyWorkDeparture,
            workDepartureLeadMinutes = WorkDepartureSettings.clampLeadMinutes(settings.workDepartureLeadMinutes),
            notifyEveningPreview = settings.notifyEveningPreview,
            notifyGrades = settings.notifyGrades,
            notifyAttendanceRisk = settings.notifyAttendanceRisk,
            notifyExamReminders = settings.notifyExamReminders,
            examReminderLeadMinutes = ExamReminderSettings.clampLeadMinutes(settings.examReminderLeadMinutes),
            eveningSleepMinutes = EveningPreviewSettings.clampSleepMinutes(settings.eveningSleepMinutes),
            eveningMorningPrepMinutes = EveningPreviewSettings.clampMorningPrepMinutes(settings.eveningMorningPrepMinutes),
            eveningWindDownMinutes = EveningPreviewSettings.clampWindDownMinutes(settings.eveningWindDownMinutes),
            eveningCutoffMinutes = EveningPreviewSettings.clampCutoffMinutes(settings.eveningCutoffMinutes),
            canScheduleExactAlarms = canScheduleExactAlarms(),
            masterSharePercent = IncomeCalculator.clampSharePercent(settings.masterSharePercent),
            isLoggedIn = loggedIn,
            accountName = if (loggedIn) settings.userName.ifBlank { settings.userLogin } else "",
            accountLogin = settings.userLogin,
            places = if (loggedIn) scheduleRepo.places() else emptyList(),
            selectedPlaceId = if (loggedIn) scheduleRepo.currentPlaceId() else 0L,
            finalStudent = finalCredentials.finalStudent,
            hasFinalCredentials = finalCredentials.hasCredentials(),
            semesterStart = settings.semesterStart.ifBlank { defaultStart.toString() },
            semesterEnd = settings.semesterEnd.ifBlank { defaultEnd.toString() },
            finalStatus = buildFinalStatus(),
            studyInfo = buildStudyInfo(),
            exams = examStore.load()
        )
    }

    private fun buildFinalStatus(): String =
        if (settings.finalLastSync > 0L) {
            "Последняя загрузка: ${formatSyncTime(settings.finalLastSync)}"
        } else {
            "Расписание ещё не загружалось (показывается пример)"
        }

    private fun buildStudyInfo(): String {
        val schedule = studySource.load()
        val semester = if (schedule.semesterStart.isBlank()) {
            "семестр не задан"
        } else {
            "${schedule.semesterStart} → ${schedule.semesterEnd}"
        }
        val source = if (settings.finalLastSync > 0L) {
            "Final · ${formatSyncTime(settings.finalLastSync)}"
        } else {
            "пример"
        }
        return "$semester · занятий: ${schedule.lessons.size} · $source"
    }

    private fun formatSyncTime(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("dd.MM HH:mm"))

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val app = context.applicationContext
                val prefs = AppPrefs(app)
                val studyRepo = StudyScheduleRepository(app).apply { ensureSeeded() }
                val scheduler = object : RefreshSchedulerClient {
                    override fun scheduleInterval(minutes: Long) = RefreshScheduler.schedule(app, minutes)
                    override fun scheduleMidnight() = RefreshScheduler.rescheduleAllAlarms(app)
                    override fun scheduleWorkDeparture() = RefreshScheduler.scheduleWorkDeparture(app)
                    override fun scheduleEveningPreview() = RefreshScheduler.scheduleEveningPreview(app)
                    override fun scheduleExamReminder() = RefreshScheduler.scheduleExamReminder(app)
                }
                return SettingsViewModel(
                    scheduleRepo = ScheduleRepository(app),
                    studySource = studyRepo,
                    settings = prefs,
                    refreshScheduler = scheduler,
                    finalCredentials = PrefsFinalCredentialsStore(app),
                    gradesCacheStore = PrefsGradesCacheStore(prefs),
                    gradesBaselineStore = PrefsGradesBaselineStore(prefs),
                    attendanceCacheStore = PrefsAttendanceCacheStore(prefs),
                    attendanceBaselineStore = PrefsAttendanceBaselineStore(prefs),
                    examStore = ExamRepository(app),
                    widgetPublisher = WidgetPublisher { WidgetUpdater.publish(app) },
                    canScheduleExactAlarms = { RefreshScheduler.canScheduleExactAlarms(app) }
                ) as T
            }
        }
    }
}
