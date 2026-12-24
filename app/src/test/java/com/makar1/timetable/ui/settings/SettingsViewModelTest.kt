package com.makar1.timetable.ui.settings

import com.makar1.timetable.data.AttendanceStatus
import com.makar1.timetable.data.CourseAttendance
import com.makar1.timetable.data.ExamEntry
import com.makar1.timetable.data.ExamRepository
import com.makar1.timetable.data.FinalAttendanceSnapshot
import com.makar1.timetable.data.FinalGradesSnapshot
import com.makar1.timetable.data.FinalSchedule
import com.makar1.timetable.data.FinalStudent
import com.makar1.timetable.data.FinalSyncResult
import com.makar1.timetable.data.GradesBaseline
import com.makar1.timetable.data.InMemoryAttendanceCacheStore
import com.makar1.timetable.data.InMemoryExamFileStorage
import com.makar1.timetable.data.InMemoryFinalCredentialsStore
import com.makar1.timetable.data.InMemoryGradesBaselineStore
import com.makar1.timetable.data.InMemoryGradesCacheStore
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.data.SettingsPreferences
import com.makar1.timetable.data.SnapshotStore
import com.makar1.timetable.data.SonlineLoginResult
import com.makar1.timetable.data.SonlinePlace
import com.makar1.timetable.data.SonlineUser
import com.makar1.timetable.data.StudyLesson
import com.makar1.timetable.data.StudySchedule
import com.makar1.timetable.data.StudySource
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.data.WorkFetchResult
import com.makar1.timetable.data.WorkSource
import com.makar1.timetable.ui.schedule.WidgetPublisher
import com.makar1.timetable.widget.WidgetMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SettingsViewModelTest {

    private class FakeStudySource(var schedule: StudySchedule = StudySchedule()) : StudySource {
        var syncHandler: suspend (String, String, LocalDate, LocalDate) -> FinalSyncResult =
            { _, _, _, _ -> FinalSyncResult.Empty }
        var saveHandler: (String) -> StudySchedule = { schedule }
        var resetCalls = 0

        override fun ensureSeeded() {}
        override fun rawJson(): String = """{"lessons":[]}"""
        override fun load(): StudySchedule = schedule
        override fun save(text: String): StudySchedule = saveHandler(text).also { schedule = it }
        override fun save(schedule: StudySchedule): StudySchedule {
            this.schedule = schedule
            return schedule
        }
        override fun resetToSample() {
            resetCalls++
        }
        override suspend fun syncFromFinal(
            student: String,
            password: String,
            semesterStart: LocalDate,
            semesterEnd: LocalDate
        ): FinalSyncResult = syncHandler(student, password, semesterStart, semesterEnd)
    }

    private class FakeWorkSource(var loggedIn: Boolean = false) : WorkSource {
        var storedPlaces: List<SonlinePlace> = emptyList()
        var placeId: Long = 0L
        var loginHandler: suspend (String, String) -> SonlineLoginResult = { login, _ ->
            loggedIn = true
            SonlineLoginResult(SonlineUser(1L, login, "Мастер", "tok", 42L, true), false)
        }
        var loadPlacesHandler: suspend () -> List<SonlinePlace> = { storedPlaces }

        override suspend fun login(login: String, password: String): SonlineLoginResult =
            loginHandler(login, password)

        override fun logout() {
            loggedIn = false
            storedPlaces = emptyList()
            placeId = 0L
        }

        override fun isLoggedIn(): Boolean = loggedIn
        override fun currentLogin(): String = "master"
        override fun places(): List<SonlinePlace> = storedPlaces
        override suspend fun loadPlaces(): List<SonlinePlace> = loadPlacesHandler().also { storedPlaces = it }
        override fun selectPlace(id: Long, title: String) {
            placeId = id
        }
        override fun currentPlaceId(): Long = placeId
        override suspend fun fetchRange(from: LocalDate, to: LocalDate): WorkFetchResult =
            WorkFetchResult.Success(emptyMap())
    }

    private class InMemorySnapshotStore : SnapshotStore {
        override var snapshotJson: String = ""
    }

    private class FakeSettingsPreferences(
        override var widgetMode: String = "TODAY",
        override var finalLastSync: Long = 0L,
        override var intervalMinutes: Long = 30L,
        override var showClientsInWidget: Boolean = true,
        override var notificationsEnabled: Boolean = true,
        override var notifyWorkBookingChanges: Boolean = true,
        override var notifyWorkDeparture: Boolean = true,
        override var workDepartureLeadMinutes: Int = 20,
        override var notifyEveningPreview: Boolean = true,
        override var notifyGrades: Boolean = true,
        override var notifyAttendanceRisk: Boolean = true,
        override var notifyExamReminders: Boolean = true,
        override var examReminderLeadMinutes: Int = 60,
        override var eveningSleepMinutes: Int = 480,
        override var eveningMorningPrepMinutes: Int = 60,
        override var eveningWindDownMinutes: Int = 120,
        override var eveningCutoffMinutes: Int = 22 * 60,
        override var finalStudent: String = "",
        override var semesterStart: String = "",
        override var semesterEnd: String = "",
        override var userName: String = "",
        override var userLogin: String = "",
        override var masterSharePercent: Int = 40
    ) : SettingsPreferences

    private class FakeScheduler : RefreshSchedulerClient {
        val scheduledIntervals = mutableListOf<Long>()
        var midnightCalls = 0
        var workDepartureCalls = 0
        var eveningPreviewCalls = 0
        var examReminderCalls = 0
        override fun scheduleInterval(minutes: Long) {
            scheduledIntervals += minutes
        }
        override fun scheduleMidnight() {
            midnightCalls++
        }
        override fun scheduleWorkDeparture() {
            workDepartureCalls++
        }
        override fun scheduleEveningPreview() {
            eveningPreviewCalls++
        }
        override fun scheduleExamReminder() {
            examReminderCalls++
        }
    }

    private fun testScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Test
    fun `widget settings update preferences, scheduler, widget publisher and emit toast`() = runBlocking {
        val today = LocalDate.of(2026, 12, 10)
        val study = FakeStudySource(
            StudySchedule(
                semesterStart = "2026-09-14",
                semesterEnd = "2027-02-07",
                lessons = listOf(StudyLesson(1, "09:00", "10:30", "CS101"))
            )
        )
        val work = FakeWorkSource(loggedIn = false)
        val prefs = FakeSettingsPreferences(widgetMode = "TWO_DAYS", intervalMinutes = 30L, showClientsInWidget = true)
        val scheduler = FakeScheduler()
        var publishCalls = 0
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = ScheduleRepository(study, work, InMemorySnapshotStore()) { today },
            studySource = study,
            settings = prefs,
            refreshScheduler = scheduler,
            widgetPublisher = WidgetPublisher { publishCalls++ },
            todayProvider = { today },
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        val initial = vm.uiState.value
        assertEquals(WidgetMode.TODAY, initial.widgetMode)
        assertEquals(30L, initial.intervalMinutes)
        assertTrue(initial.showClientsInWidget)
        assertEquals("2026-09-21", initial.semesterStart) // today.minusWeeks(11) -> Monday
        assertEquals("2027-02-14", initial.semesterEnd)   // today.plusWeeks(9) -> Sunday
        assertEquals("2026-09-14 → 2027-02-07 · занятий: 1 · пример", initial.studyInfo)

        vm.selectWidgetMode(WidgetMode.WEEK)
        assertEquals("WEEK", prefs.widgetMode)
        assertEquals(WidgetMode.WEEK, vm.uiState.value.widgetMode)
        assertEquals(1, publishCalls)

        vm.selectInterval(60L)
        assertEquals(60L, prefs.intervalMinutes)
        assertEquals(listOf(60L), scheduler.scheduledIntervals)
        assertTrue(events.contains(SettingsUiEvent.ShowToast("Автообновление: каждые 60 мин")))

        vm.setShowClientsInWidget(false)
        assertFalse(prefs.showClientsInWidget)
        assertFalse(vm.uiState.value.showClientsInWidget)
        assertEquals(2, publishCalls)

        collector.cancel()
    }

    @Test
    fun `Sonline login validates blanks, shows busy state, updates account and requests refresh`() = runBlocking {
        val today = LocalDate.of(2026, 12, 10)
        val study = FakeStudySource()
        val gate = CompletableDeferred<SonlineLoginResult>()
        val work = FakeWorkSource(loggedIn = false)
        val prefs = FakeSettingsPreferences()
        work.loginHandler = { login, _ ->
            val res = gate.await()
            work.loggedIn = true
            prefs.userName = res.user.name
            prefs.userLogin = res.user.login
            work.storedPlaces = listOf(SonlinePlace(10L, "Салон А", "ул. Первая"))
            work.placeId = 10L
            res
        }
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = ScheduleRepository(study, work, InMemorySnapshotStore()) { today },
            studySource = study,
            settings = prefs,
            refreshScheduler = FakeScheduler(),
            todayProvider = { today },
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        vm.login(" ", "secret")
        assertTrue(events.contains(SettingsUiEvent.ShowToast("Введите логин и пароль Sonline")))
        assertFalse(vm.uiState.value.isLoggingIn)

        vm.startEditingAccount()
        assertTrue(vm.uiState.value.editingAccount)
        vm.cancelEditingAccount()
        assertFalse(vm.uiState.value.editingAccount)
        assertTrue(events.contains(SettingsUiEvent.ClearSonlinePassword))

        vm.login("master", "secret")
        assertTrue(vm.uiState.value.isLoggingIn)

        gate.complete(SonlineLoginResult(SonlineUser(1L, "master", "Иван", "tok", 42L, true), false))

        val state = vm.uiState.value
        assertFalse(state.isLoggingIn)
        assertFalse(state.editingAccount)
        assertTrue(state.isLoggedIn)
        assertEquals("Иван", state.accountName)
        assertEquals(1, state.places.size)
        assertEquals(10L, state.selectedPlaceId)
        assertTrue(events.contains(SettingsUiEvent.ScheduleNeedsRefresh))

        collector.cancel()
    }

    @Test
    fun `Sonline login failure sets sync error and emits LoginFailed`() = runBlocking {
        val today = LocalDate.of(2026, 12, 10)
        val work = FakeWorkSource(loggedIn = false).apply {
            loginHandler = { _, _ -> throw IllegalStateException("неверный пароль") }
        }
        val study = FakeStudySource()
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = ScheduleRepository(study, work, InMemorySnapshotStore()) { today },
            studySource = study,
            settings = FakeSettingsPreferences(),
            refreshScheduler = FakeScheduler(),
            todayProvider = { today },
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        vm.login("master", "wrong")

        assertFalse(vm.uiState.value.isLoggingIn)
        assertFalse(vm.uiState.value.isLoggedIn)
        assertEquals("Ошибка входа: неверный пароль", vm.uiState.value.sonlineSyncStatus)
        assertTrue(events.contains(SettingsUiEvent.LoginFailed))
        assertTrue(events.contains(SettingsUiEvent.ShowToast("Не удалось войти: неверный пароль")))

        collector.cancel()
    }

    @Test
    fun `selectPlace switches salon while logout clears session`() = runBlocking {
        val today = LocalDate.of(2026, 12, 10)
        val place1 = SonlinePlace(10L, "Салон 1")
        val place2 = SonlinePlace(20L, "Салон 2")
        val work = FakeWorkSource(loggedIn = true).apply {
            storedPlaces = listOf(place1, place2)
            placeId = 10L
        }
        val prefs = FakeSettingsPreferences(userName = "Иван")
        val study = FakeStudySource()
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = ScheduleRepository(study, work, InMemorySnapshotStore()) { today },
            studySource = study,
            settings = prefs,
            refreshScheduler = FakeScheduler(),
            todayProvider = { today },
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        vm.selectPlace(place1)
        assertEquals(0, events.count { it == SettingsUiEvent.ScheduleNeedsRefresh })

        vm.selectPlace(place2)
        assertEquals(20L, work.placeId)
        assertEquals(20L, vm.uiState.value.selectedPlaceId)
        assertEquals(1, events.count { it == SettingsUiEvent.ScheduleNeedsRefresh })

        vm.logout()
        assertFalse(vm.uiState.value.isLoggedIn)
        assertTrue(vm.uiState.value.places.isEmpty())
        assertEquals(2, events.count { it == SettingsUiEvent.ScheduleNeedsRefresh })
        assertTrue(events.contains(SettingsUiEvent.ClearSonlinePassword))

        collector.cancel()
    }

    @Test
    fun `Final sync validates inputs, handles loading, Empty, Imported and error states`() = runBlocking {
        val today = LocalDate.of(2026, 12, 10)
        val study = FakeStudySource()
        val prefs = FakeSettingsPreferences()
        val scheduler = FakeScheduler()
        val gate = CompletableDeferred<FinalSyncResult>()
        study.syncHandler = { _, _, _, _ -> gate.await() }
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = ScheduleRepository(study, FakeWorkSource(), InMemorySnapshotStore()) { today },
            studySource = study,
            settings = prefs,
            refreshScheduler = scheduler,
            todayProvider = { today },
            clockMillis = { 1_700_000_000_000L },
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        vm.syncFinalSchedule("", "pass", "2026-09-14", "2027-02-07")
        assertTrue(events.contains(SettingsUiEvent.ShowToast("Введите логин и пароль СИС")))

        vm.syncFinalSchedule("ali.veli", "pass", "2027-02-07", "2026-09-14")
        assertTrue(events.contains(SettingsUiEvent.ShowToast("Проверьте даты семестра")))

        vm.updateSemesterStart(LocalDate.of(2026, 9, 14))
        vm.updateSemesterEnd(LocalDate.of(2027, 2, 7))
        assertEquals("2026-09-14", vm.uiState.value.semesterStart)
        assertEquals("2027-02-07", vm.uiState.value.semesterEnd)

        vm.syncFinalSchedule("ali.veli", "pass", "2026-09-14", "2027-02-07")
        assertTrue(vm.uiState.value.isFinalSyncing)
        assertEquals("Вход в СИС и загрузка расписания…", vm.uiState.value.finalStatus)

        val importedSchedule = StudySchedule(
            semesterStart = "2026-09-14",
            semesterEnd = "2027-02-07",
            lessons = listOf(
                StudyLesson(1, "09:00", "10:30", "CS101"),
                StudyLesson(2, "11:00", "12:30", "MATH101")
            )
        )
        study.schedule = importedSchedule
        gate.complete(
            FinalSyncResult.Imported(
                student = FinalStudent(no = "1", name = "Ali Veli", department = "CS", className = "1"),
                schedule = importedSchedule
            )
        )

        val state = vm.uiState.value
        assertFalse(state.isFinalSyncing)
        assertEquals("ali.veli", state.finalStudent)
        assertEquals("2026-09-14", prefs.semesterStart)
        assertEquals("2027-02-07", prefs.semesterEnd)
        assertEquals(1_700_000_000_000L, prefs.finalLastSync)
        assertEquals(1, scheduler.midnightCalls)
        assertEquals("Загружено: 2 занятий · Ali Veli · CS", state.finalStatus)
        assertTrue(state.studyInfo.contains("занятий: 2"))
        assertTrue(events.contains(SettingsUiEvent.ClearFinalPassword))
        assertTrue(events.contains(SettingsUiEvent.ScheduleNeedsRefresh))

        // Empty result keeps previous saved schedule & informs user
        study.syncHandler = { _, _, _, _ -> FinalSyncResult.Empty }
        vm.syncFinalSchedule("ali.veli", "pass", "2026-09-14", "2027-02-07")
        assertEquals("СИС вернул пустое расписание (каникулы?). Старое сохранено.", vm.uiState.value.finalStatus)

        // Error result restores button & emits toast
        study.syncHandler = { _, _, _, _ -> throw IllegalStateException("нет связи с СИС") }
        vm.syncFinalSchedule("ali.veli", "pass", "2026-09-14", "2027-02-07")
        assertFalse(vm.uiState.value.isFinalSyncing)
        assertEquals("Ошибка: нет связи с СИС", vm.uiState.value.finalStatus)
        assertTrue(events.contains(SettingsUiEvent.ShowToast("Не удалось загрузить: нет связи с СИС")))

        collector.cancel()
    }

    @Test
    fun `study JSON import, export and reset clear finalLastSync, sync semester dates, and schedule refresh`() = runBlocking {
        val today = LocalDate.of(2026, 12, 10)
        val study = FakeStudySource().apply {
            saveHandler = { text ->
                if (text.contains("bad")) error("битый JSON")
                StudySchedule(
                    semesterStart = "2026-09-01",
                    semesterEnd = "2026-12-30",
                    lessons = listOf(StudyLesson(1, "09:00", "10:30", "Algo"))
                )
            }
        }
        val prefs = FakeSettingsPreferences(
            finalLastSync = 1_700_000_000_000L,
            semesterStart = "2025-09-14",
            semesterEnd = "2026-01-31"
        )
        val scheduler = FakeScheduler()
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = ScheduleRepository(study, FakeWorkSource(), InMemorySnapshotStore()) { today },
            studySource = study,
            settings = prefs,
            refreshScheduler = scheduler,
            todayProvider = { today },
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        vm.importStudyJson("bad")
        assertTrue(events.contains(SettingsUiEvent.ShowToast("Ошибка импорта: битый JSON")))
        assertEquals(1_700_000_000_000L, prefs.finalLastSync)

        vm.importStudyJson("""{"lessons":[]}""")
        assertEquals(1, scheduler.midnightCalls)
        assertEquals(0L, prefs.finalLastSync)
        assertEquals("2026-09-01", prefs.semesterStart)
        assertEquals("2026-12-30", prefs.semesterEnd)
        assertEquals("2026-09-01", vm.uiState.value.semesterStart)
        assertEquals("2026-12-30", vm.uiState.value.semesterEnd)
        assertEquals("Расписание ещё не загружалось (показывается пример)", vm.uiState.value.finalStatus)
        assertEquals("2026-09-01 → 2026-12-30 · занятий: 1 · пример", vm.uiState.value.studyInfo)
        assertTrue(events.contains(SettingsUiEvent.ShowToast("Импортировано занятий: 1")))
        assertEquals(1, events.count { it == SettingsUiEvent.ScheduleNeedsRefresh })

        assertEquals("""{"lessons":[]}""", vm.exportStudyJson())

        prefs.finalLastSync = 1_700_000_500_000L
        prefs.semesterStart = "2026-09-01"
        prefs.semesterEnd = "2026-12-30"
        study.schedule = StudySchedule(semesterStart = "", semesterEnd = "")
        vm.resetStudyToSample()
        assertEquals(1, study.resetCalls)
        assertEquals(2, scheduler.midnightCalls)
        assertEquals(0L, prefs.finalLastSync)
        assertEquals("", prefs.semesterStart)
        assertEquals("", prefs.semesterEnd)
        assertEquals("", vm.uiState.value.semesterStart)
        assertEquals("", vm.uiState.value.semesterEnd)
        assertEquals("Расписание ещё не загружалось (показывается пример)", vm.uiState.value.finalStatus)
        assertEquals(2, events.count { it == SettingsUiEvent.ScheduleNeedsRefresh })
        assertTrue(events.contains(SettingsUiEvent.ShowToast("Расписание учёбы сброшено к примеру")))

        collector.cancel()
    }

    @Test
    fun `onResume reloads settings without duplicating in-flight loadPlaces and syncs snapshot status`() = runBlocking {
        val today = LocalDate.of(2026, 12, 10)
        val placesGate = CompletableDeferred<List<SonlinePlace>>()
        var loadPlacesCalls = 0
        val work = FakeWorkSource(loggedIn = true).apply {
            loadPlacesHandler = {
                loadPlacesCalls++
                placesGate.await()
            }
        }
        val prefs = FakeSettingsPreferences(widgetMode = "TODAY", userName = "Мастер")
        val study = FakeStudySource()
        val vm = SettingsViewModel(
            scheduleRepo = ScheduleRepository(study, work, InMemorySnapshotStore()) { today },
            studySource = study,
            settings = prefs,
            refreshScheduler = FakeScheduler(),
            todayProvider = { today },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        prefs.widgetMode = "WEEK"
        vm.onResume()
        assertEquals(WidgetMode.WEEK, vm.uiState.value.widgetMode)
        assertEquals(1, loadPlacesCalls)

        placesGate.complete(listOf(SonlinePlace(10L, "Салон А")))
        assertEquals("Салонов: 1", vm.uiState.value.sonlineSyncStatus)
        assertEquals(1, vm.uiState.value.places.size)

        vm.syncSnapshotStatus(WidgetSnapshot(sonlineOk = false, message = "Sonline: нет сети"))
        assertEquals("Sonline: нет сети", vm.uiState.value.sonlineSyncStatus)

        vm.onRefreshFailed("таймаут")
        assertEquals("Ошибка обновления: таймаут", vm.uiState.value.sonlineSyncStatus)
    }

    @Test
    fun `Final SIS credentials save via saveFinalCredentials or sync and clear via logoutFinal`() = runBlocking {
        val today = LocalDate.of(2026, 12, 10)
        val study = FakeStudySource()
        val prefs = FakeSettingsPreferences()
        val finalCreds = InMemoryFinalCredentialsStore()
        var receivedSyncPassword: String? = null
        study.syncHandler = { _, password, _, _ ->
            receivedSyncPassword = password
            FinalSyncResult.Empty
        }
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = ScheduleRepository(study, FakeWorkSource(), InMemorySnapshotStore()) { today },
            studySource = study,
            settings = prefs,
            refreshScheduler = FakeScheduler(),
            finalCredentials = finalCreds,
            todayProvider = { today },
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        assertFalse(vm.uiState.value.hasFinalCredentials)

        vm.saveFinalCredentials("", "secret")
        assertFalse(vm.uiState.value.hasFinalCredentials)
        assertTrue(events.contains(SettingsUiEvent.ShowToast("Введите логин и пароль СИС")))

        vm.saveFinalCredentials("2503070080", "secret123")
        assertTrue(vm.uiState.value.hasFinalCredentials)
        assertEquals("2503070080", vm.uiState.value.finalStudent)
        assertEquals("2503070080", finalCreds.finalStudent)
        assertEquals("secret123", finalCreds.finalPassword)
        assertTrue(events.contains(SettingsUiEvent.ClearFinalPassword))
        assertTrue(events.contains(SettingsUiEvent.FinalCredentialsChanged))

        // Sync with blank password reuses saved encrypted password
        vm.syncFinalSchedule("2503070080", "", "2026-09-14", "2027-02-07")
        assertEquals("secret123", receivedSyncPassword)

        vm.logoutFinal()
        assertFalse(vm.uiState.value.hasFinalCredentials)
        assertEquals("", vm.uiState.value.finalStudent)
        assertEquals("", finalCreds.finalStudent)
        assertEquals("", finalCreds.finalPassword)
        assertEquals(2, events.count { it == SettingsUiEvent.ClearFinalPassword })
        assertEquals(2, events.count { it == SettingsUiEvent.FinalCredentialsChanged })

        collector.cancel()
    }

    @Test
    fun `updateMasterSharePercent validates, persists, and emits MasterShareChanged`() = runBlocking {
        val today = LocalDate.of(2026, 12, 10)
        val prefs = FakeSettingsPreferences()
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = ScheduleRepository(FakeStudySource(), FakeWorkSource(), InMemorySnapshotStore()) { today },
            studySource = FakeStudySource(),
            settings = prefs,
            refreshScheduler = FakeScheduler(),
            todayProvider = { today },
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        assertEquals(40, vm.uiState.value.masterSharePercent)

        vm.updateMasterSharePercent("abc")
        assertEquals(40, vm.uiState.value.masterSharePercent)
        assertTrue(events.contains(SettingsUiEvent.ShowToast("Укажите процент от 1 до 100")))

        vm.updateMasterSharePercent("55")
        assertEquals(55, vm.uiState.value.masterSharePercent)
        assertEquals(55, prefs.masterSharePercent)
        assertTrue(events.contains(SettingsUiEvent.MasterShareChanged))

        // Out-of-range values are rejected without overwriting saved percent
        vm.updateMasterSharePercent("0")
        vm.updateMasterSharePercent("150")
        assertEquals(55, vm.uiState.value.masterSharePercent)
        assertEquals(55, prefs.masterSharePercent)
        assertEquals(3, events.count { it == SettingsUiEvent.ShowToast("Укажите процент от 1 до 100") })

        // onResume syncs persisted share percent
        prefs.masterSharePercent = 45
        vm.onResume()
        assertEquals(45, vm.uiState.value.masterSharePercent)

        collector.cancel()
    }

    @Test
    fun `manual exam add, delete, and JSON import update state and survive study reset`() = runBlocking {
        val today = LocalDate.of(2026, 12, 10)
        val study = FakeStudySource()
        val examRepo = ExamRepository(InMemoryExamFileStorage())
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = ScheduleRepository(study, FakeWorkSource(), InMemorySnapshotStore(), examRepo) { today },
            studySource = study,
            settings = FakeSettingsPreferences(),
            refreshScheduler = FakeScheduler(),
            examStore = examRepo,
            todayProvider = { today },
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        assertTrue(vm.uiState.value.exams.isEmpty())

        // Invalid input returns false and emits error toast without saving
        assertFalse(vm.addExam(ExamDraft("bad-date", "09:00", "11:00", "CS101", "Algo", "CR120")))
        assertTrue(vm.uiState.value.exams.isEmpty())

        // Valid add updates state and emits ExamsChanged
        assertTrue(vm.addExam(ExamDraft("2027-01-18", "9:30", "11:30", "CS101", "Algorithms", "CR120")))
        assertEquals(1, vm.uiState.value.exams.size)
        assertEquals("09:30", vm.uiState.value.exams[0].start)
        assertEquals(1, events.count { it == SettingsUiEvent.ExamsChanged })

        // Import JSON merges without deleting existing manual exam
        vm.importExamsJson("""[{"date":"2027-01-20","start":"14:00","end":"16:00","title":"Physics"}]""")
        assertEquals(2, vm.uiState.value.exams.size)
        assertEquals(2, events.count { it == SettingsUiEvent.ExamsChanged })
        assertTrue(events.contains(SettingsUiEvent.ShowToast("Импортировано экзаменов: 1")))

        // Study reset/import never erases exams
        vm.resetStudyToSample()
        vm.importStudyJson("""{"lessons":[]}""")
        assertEquals(2, vm.uiState.value.exams.size)

        // Delete removes only the selected exam
        val firstId = vm.uiState.value.exams[0].id
        vm.deleteExam(firstId)
        assertEquals(1, vm.uiState.value.exams.size)
        assertEquals("Physics", vm.uiState.value.exams[0].title)
        assertEquals(3, events.count { it == SettingsUiEvent.ExamsChanged })

        collector.cancel()
    }

    @Test
    fun `toggling notifyWorkBookingChanges persists setting and requests permission when enabled`() = runBlocking {
        val prefs = FakeSettingsPreferences(notifyWorkBookingChanges = true)
        val repo = ScheduleRepository(FakeStudySource(), FakeWorkSource(), InMemorySnapshotStore()) { LocalDate.of(2026, 12, 18) }
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = repo,
            studySource = FakeStudySource(),
            settings = prefs,
            refreshScheduler = FakeScheduler(),
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        assertTrue(vm.uiState.value.notifyWorkBookingChanges)

        vm.setNotifyWorkBookingChanges(false)
        assertFalse(prefs.notifyWorkBookingChanges)
        assertFalse(vm.uiState.value.notifyWorkBookingChanges)
        assertTrue(events.isEmpty())

        vm.setNotifyWorkBookingChanges(true)
        assertTrue(prefs.notifyWorkBookingChanges)
        assertTrue(vm.uiState.value.notifyWorkBookingChanges)
        assertEquals(listOf(SettingsUiEvent.RequestNotificationPermission), events)

        collector.cancel()
    }

    @Test
    fun `work departure toggle, lead minutes validation, and exact alarm refresh re-arm alarms`() = runBlocking {
        val prefs = FakeSettingsPreferences(notifyWorkDeparture = true, workDepartureLeadMinutes = 20)
        val scheduler = FakeScheduler()
        var exactGranted = false
        val repo = ScheduleRepository(FakeStudySource(), FakeWorkSource(), InMemorySnapshotStore()) { LocalDate.of(2026, 12, 18) }
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = repo,
            studySource = FakeStudySource(),
            settings = prefs,
            refreshScheduler = scheduler,
            canScheduleExactAlarms = { exactGranted },
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        assertTrue(vm.uiState.value.notifyWorkDeparture)
        assertEquals(20, vm.uiState.value.workDepartureLeadMinutes)
        assertFalse(vm.uiState.value.canScheduleExactAlarms)

        // Invalid lead minutes rejected without re-arming.
        vm.updateWorkDepartureLeadMinutes("3")
        vm.updateWorkDepartureLeadMinutes("120")
        vm.updateWorkDepartureLeadMinutes("abc")
        assertEquals(20, prefs.workDepartureLeadMinutes)
        assertEquals(0, scheduler.workDepartureCalls)

        // Valid lead minutes saved and re-arms alarm.
        vm.updateWorkDepartureLeadMinutes("25")
        assertEquals(25, prefs.workDepartureLeadMinutes)
        assertEquals(25, vm.uiState.value.workDepartureLeadMinutes)
        assertEquals(1, scheduler.workDepartureCalls)

        // Turning off re-arms (cancels) without permission prompt; turning on re-arms and prompts.
        vm.setNotifyWorkDeparture(false)
        assertFalse(prefs.notifyWorkDeparture)
        assertEquals(2, scheduler.workDepartureCalls)
        assertFalse(events.contains(SettingsUiEvent.RequestNotificationPermission))

        vm.setNotifyWorkDeparture(true)
        assertTrue(prefs.notifyWorkDeparture)
        assertEquals(3, scheduler.workDepartureCalls)
        assertTrue(events.contains(SettingsUiEvent.RequestNotificationPermission))

        // Granting exact alarm permission and resuming updates state and re-arms alarm.
        exactGranted = true
        vm.onResume()
        assertTrue(vm.uiState.value.canScheduleExactAlarms)
        assertEquals(4, scheduler.workDepartureCalls)
        assertEquals(1, scheduler.eveningPreviewCalls)

        collector.cancel()
    }

    @Test
    fun `evening preview toggle and parameters validate, persist, and reschedule alarm`() = runBlocking {
        val prefs = FakeSettingsPreferences()
        val scheduler = FakeScheduler()
        val repo = ScheduleRepository(FakeStudySource(), FakeWorkSource(), InMemorySnapshotStore()) { LocalDate.of(2026, 12, 18) }
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = repo,
            studySource = FakeStudySource(),
            settings = prefs,
            refreshScheduler = scheduler,
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        assertTrue(vm.uiState.value.notifyEveningPreview)
        assertEquals(480, vm.uiState.value.eveningSleepMinutes)
        assertEquals(60, vm.uiState.value.eveningMorningPrepMinutes)
        assertEquals(120, vm.uiState.value.eveningWindDownMinutes)
        assertEquals(22 * 60, vm.uiState.value.eveningCutoffMinutes)

        // Invalid inputs rejected without saving or rescheduling.
        vm.updateEveningPreviewSettings("2", "60", "2", "22:00")
        vm.updateEveningPreviewSettings("8", "300", "2", "22:00")
        vm.updateEveningPreviewSettings("8", "60", "5", "22:00")
        vm.updateEveningPreviewSettings("8", "60", "2", "17:30")
        assertEquals(480, prefs.eveningSleepMinutes)
        assertEquals(0, scheduler.eveningPreviewCalls)

        // Valid custom values saved (supporting comma decimals) and reschedule alarm.
        vm.updateEveningPreviewSettings("7,5", "45", "1.5", "22:30")
        assertEquals(450, prefs.eveningSleepMinutes)
        assertEquals(45, prefs.eveningMorningPrepMinutes)
        assertEquals(90, prefs.eveningWindDownMinutes)
        assertEquals(22 * 60 + 30, prefs.eveningCutoffMinutes)
        assertEquals(450, vm.uiState.value.eveningSleepMinutes)
        assertEquals(1, scheduler.eveningPreviewCalls)

        // Toggle off cancels/reschedules without permission prompt; toggle on prompts.
        vm.setNotifyEveningPreview(false)
        assertFalse(prefs.notifyEveningPreview)
        assertEquals(2, scheduler.eveningPreviewCalls)
        assertFalse(events.contains(SettingsUiEvent.RequestNotificationPermission))

        vm.setNotifyEveningPreview(true)
        assertTrue(prefs.notifyEveningPreview)
        assertEquals(3, scheduler.eveningPreviewCalls)
        assertTrue(events.contains(SettingsUiEvent.RequestNotificationPermission))

        collector.cancel()
    }

    @Test
    fun `logoutFinal clears both grades cache and attendance cache`() = runBlocking {
        val today = LocalDate.of(2026, 12, 10)
        val finalCreds = InMemoryFinalCredentialsStore("2503070080", "secret123")
        val gradesCache = InMemoryGradesCacheStore(
            FinalGradesSnapshot(studentName = "ALI VELI", gano = "3.70", updatedAt = 1000L)
        )
        val gradesBaseline = InMemoryGradesBaselineStore(
            GradesBaseline("2503070080", FinalGradesSnapshot(studentName = "ALI VELI"))
        )
        val attendanceCache = InMemoryAttendanceCacheStore(
            FinalAttendanceSnapshot(
                items = listOf(CourseAttendance("PHYS122", "PHYSICS-II", 37, AttendanceStatus.ABSENT)),
                updatedAt = 2000L
            )
        )
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = ScheduleRepository(FakeStudySource(), FakeWorkSource(), InMemorySnapshotStore()) { today },
            studySource = FakeStudySource(),
            settings = FakeSettingsPreferences(),
            refreshScheduler = FakeScheduler(),
            finalCredentials = finalCreds,
            gradesCacheStore = gradesCache,
            gradesBaselineStore = gradesBaseline,
            attendanceCacheStore = attendanceCache,
            todayProvider = { today },
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        vm.logoutFinal()

        assertFalse(finalCreds.hasCredentials())
        assertNull(gradesCache.load())
        assertNull(gradesBaseline.load())
        assertNull(attendanceCache.load())
    }

    @Test
    fun `master notification toggle preserves child toggles, reschedules alarms, and gates permission prompts`() = runBlocking {
        val prefs = FakeSettingsPreferences(
            notificationsEnabled = true,
            notifyWorkBookingChanges = true,
            notifyWorkDeparture = true,
            notifyEveningPreview = false,
            notifyGrades = true
        )
        val scheduler = FakeScheduler()
        val repo = ScheduleRepository(FakeStudySource(), FakeWorkSource(), InMemorySnapshotStore()) { LocalDate.of(2026, 12, 18) }
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = repo,
            studySource = FakeStudySource(),
            settings = prefs,
            refreshScheduler = scheduler,
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        val initial = vm.uiState.value
        assertTrue(initial.notificationsEnabled)
        assertTrue(initial.effectiveNotifyWorkBookingChanges)
        assertTrue(initial.effectiveNotifyWorkDeparture)
        assertFalse(initial.effectiveNotifyEveningPreview)
        assertTrue(initial.effectiveNotifyGrades)

        // Turning master OFF disables all effective channels, preserves child toggles, cancels notification alarms.
        vm.setNotificationsEnabled(false)
        val muted = vm.uiState.value
        assertFalse(prefs.notificationsEnabled)
        assertFalse(muted.notificationsEnabled)
        assertTrue(prefs.notifyWorkBookingChanges)
        assertTrue(prefs.notifyWorkDeparture)
        assertFalse(prefs.notifyEveningPreview)
        assertTrue(prefs.notifyGrades)
        assertTrue(muted.notifyWorkBookingChanges)
        assertTrue(muted.notifyWorkDeparture)
        assertFalse(muted.notifyEveningPreview)
        assertTrue(muted.notifyGrades)
        assertFalse(muted.effectiveNotifyWorkBookingChanges)
        assertFalse(muted.effectiveNotifyWorkDeparture)
        assertFalse(muted.effectiveNotifyEveningPreview)
        assertFalse(muted.effectiveNotifyGrades)
        assertEquals(1, scheduler.workDepartureCalls)
        assertEquals(1, scheduler.eveningPreviewCalls)
        assertEquals(0, scheduler.midnightCalls)
        assertTrue(events.isEmpty())

        // Toggling a child while master is OFF must not request notification permission.
        vm.setNotifyGrades(false)
        vm.setNotifyGrades(true)
        assertTrue(events.isEmpty())

        // Turning master back ON restores preserved child states, re-arms alarms, and requests permission.
        vm.setNotificationsEnabled(true)
        val restored = vm.uiState.value
        assertTrue(prefs.notificationsEnabled)
        assertTrue(restored.notificationsEnabled)
        assertTrue(restored.effectiveNotifyWorkBookingChanges)
        assertTrue(restored.effectiveNotifyWorkDeparture)
        assertFalse(restored.effectiveNotifyEveningPreview)
        assertTrue(restored.effectiveNotifyGrades)
        assertEquals(2, scheduler.workDepartureCalls)
        assertEquals(2, scheduler.eveningPreviewCalls)
        assertEquals(listOf(SettingsUiEvent.RequestNotificationPermission), events)

        collector.cancel()
    }

    @Test
    fun `grades notification toggle persists independently without affecting other channels`() = runBlocking {
        val prefs = FakeSettingsPreferences(notificationsEnabled = true, notifyGrades = true)
        val repo = ScheduleRepository(FakeStudySource(), FakeWorkSource(), InMemorySnapshotStore()) { LocalDate.of(2026, 12, 18) }
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = repo,
            studySource = FakeStudySource(),
            settings = prefs,
            refreshScheduler = FakeScheduler(),
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        assertTrue(vm.uiState.value.notifyGrades)
        assertTrue(vm.uiState.value.effectiveNotifyGrades)

        vm.setNotifyGrades(false)
        assertFalse(prefs.notifyGrades)
        assertFalse(vm.uiState.value.notifyGrades)
        assertFalse(vm.uiState.value.effectiveNotifyGrades)
        assertTrue(vm.uiState.value.effectiveNotifyWorkBookingChanges)
        assertTrue(vm.uiState.value.effectiveNotifyWorkDeparture)
        assertTrue(vm.uiState.value.effectiveNotifyEveningPreview)
        assertTrue(events.isEmpty())

        vm.setNotifyGrades(true)
        assertTrue(prefs.notifyGrades)
        assertTrue(vm.uiState.value.notifyGrades)
        assertTrue(vm.uiState.value.effectiveNotifyGrades)
        assertEquals(listOf(SettingsUiEvent.RequestNotificationPermission), events)

        collector.cancel()
    }

    @Test
    fun `exam reminder toggle and lead minutes validate, persist, respect master toggle, and reschedule`() = runBlocking {
        val prefs = FakeSettingsPreferences(notifyExamReminders = true, examReminderLeadMinutes = 60)
        val scheduler = FakeScheduler()
        var exactGranted = false
        val repo = ScheduleRepository(FakeStudySource(), FakeWorkSource(), InMemorySnapshotStore()) { LocalDate.of(2026, 12, 18) }
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = repo,
            studySource = FakeStudySource(),
            settings = prefs,
            refreshScheduler = scheduler,
            canScheduleExactAlarms = { exactGranted },
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        assertTrue(vm.uiState.value.notifyExamReminders)
        assertTrue(vm.uiState.value.effectiveNotifyExamReminders)
        assertEquals(60, vm.uiState.value.examReminderLeadMinutes)

        // Invalid lead times rejected without saving or rescheduling.
        vm.updateExamReminderLeadMinutes("10")
        vm.updateExamReminderLeadMinutes("200")
        vm.updateExamReminderLeadMinutes("abc")
        assertEquals(60, prefs.examReminderLeadMinutes)
        assertEquals(0, scheduler.examReminderCalls)

        // Valid lead time persisted and reschedules exam reminder alarm.
        vm.updateExamReminderLeadMinutes("90")
        assertEquals(90, prefs.examReminderLeadMinutes)
        assertEquals(90, vm.uiState.value.examReminderLeadMinutes)
        assertEquals(1, scheduler.examReminderCalls)

        // Toggling off cancels/reschedules without permission prompt; toggling on prompts.
        vm.setNotifyExamReminders(false)
        assertFalse(prefs.notifyExamReminders)
        assertFalse(vm.uiState.value.effectiveNotifyExamReminders)
        assertEquals(2, scheduler.examReminderCalls)
        assertFalse(events.contains(SettingsUiEvent.RequestNotificationPermission))

        vm.setNotifyExamReminders(true)
        assertTrue(prefs.notifyExamReminders)
        assertTrue(vm.uiState.value.effectiveNotifyExamReminders)
        assertEquals(3, scheduler.examReminderCalls)
        assertTrue(events.contains(SettingsUiEvent.RequestNotificationPermission))

        // Master OFF silences effective exam reminders while preserving toggle and rescheduling.
        vm.setNotificationsEnabled(false)
        assertTrue(prefs.notifyExamReminders)
        assertFalse(vm.uiState.value.effectiveNotifyExamReminders)
        assertEquals(4, scheduler.examReminderCalls)

        // Granting exact alarm permission and resuming re-arms exam reminder alarm.
        exactGranted = true
        vm.onResume()
        assertEquals(5, scheduler.examReminderCalls)

        collector.cancel()
    }

    @Test
    fun `updateExam edits exam in place preserving id, reschedules alarms, and emits ExamsChanged`() = runBlocking {
        val prefs = FakeSettingsPreferences()
        val scheduler = FakeScheduler()
        val examStore = ExamRepository(InMemoryExamFileStorage())
        val repo = ScheduleRepository(FakeStudySource(), FakeWorkSource(), InMemorySnapshotStore()) { LocalDate.of(2026, 12, 18) }
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = repo,
            studySource = FakeStudySource(),
            settings = prefs,
            refreshScheduler = scheduler,
            examStore = examStore,
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        val added = vm.addExam(
            ExamDraft(
                date = "2027-01-20",
                start = "14:00",
                end = "16:00",
                courseCode = "CS201",
                title = "Algorithms",
                room = "CR120"
            )
        )
        assertTrue(added)
        val originalId = vm.uiState.value.exams.single().id
        assertEquals(1, scheduler.examReminderCalls)

        // Invalid edit rejected without mutating exam or rescheduling.
        val invalidEdit = vm.updateExam(
            originalId,
            ExamDraft(
                date = "bad-date",
                start = "15:00",
                end = "17:00",
                courseCode = "CS201",
                title = "Algorithms",
                room = "B105"
            )
        )
        assertFalse(invalidEdit)
        assertEquals("2027-01-20", vm.uiState.value.exams.single().date)
        assertEquals(1, scheduler.examReminderCalls)

        // Valid edit updates in place with same id and reschedules alarms.
        events.clear()
        val edited = vm.updateExam(
            originalId,
            ExamDraft(
                date = "2027-01-22",
                start = "10:30",
                end = "12:30",
                courseCode = "CS201",
                title = "Algorithms Final",
                room = "A301"
            )
        )
        assertTrue(edited)
        val updatedExam = vm.uiState.value.exams.single()
        assertEquals(originalId, updatedExam.id)
        assertEquals("2027-01-22", updatedExam.date)
        assertEquals("10:30", updatedExam.start)
        assertEquals("12:30", updatedExam.end)
        assertEquals("Algorithms Final", updatedExam.title)
        assertEquals("A301", updatedExam.room)
        assertEquals(2, scheduler.examReminderCalls)
        assertTrue(events.contains(SettingsUiEvent.ExamsChanged))

        // Delete cancels/reschedules exam reminder alarm.
        vm.deleteExam(originalId)
        assertTrue(vm.uiState.value.exams.isEmpty())
        assertEquals(3, scheduler.examReminderCalls)

        collector.cancel()
    }

    @Test
    fun `attendance risk notification toggle persists independently, is governed by master toggle, and logout clears attendance baseline`() = runBlocking {
        val prefs = FakeSettingsPreferences(notificationsEnabled = true, notifyAttendanceRisk = true)
        val finalCreds = InMemoryFinalCredentialsStore("2503070080", "secret")
        val attendanceBaseline = com.makar1.timetable.data.InMemoryAttendanceBaselineStore(
            com.makar1.timetable.data.AttendanceBaseline(
                studentLogin = "2503070080",
                snapshot = com.makar1.timetable.data.FinalAttendanceSnapshot(updatedAt = 123L)
            )
        )
        val repo = ScheduleRepository(FakeStudySource(), FakeWorkSource(), InMemorySnapshotStore()) { LocalDate.of(2026, 12, 18) }
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = repo,
            studySource = FakeStudySource(),
            settings = prefs,
            refreshScheduler = FakeScheduler(),
            finalCredentials = finalCreds,
            attendanceBaselineStore = attendanceBaseline,
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<SettingsUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }

        assertTrue(vm.uiState.value.notifyAttendanceRisk)
        assertTrue(vm.uiState.value.effectiveNotifyAttendanceRisk)

        vm.setNotifyAttendanceRisk(false)
        assertFalse(prefs.notifyAttendanceRisk)
        assertFalse(vm.uiState.value.notifyAttendanceRisk)
        assertFalse(vm.uiState.value.effectiveNotifyAttendanceRisk)
        assertTrue(vm.uiState.value.effectiveNotifyGrades)
        assertTrue(events.isEmpty())

        vm.setNotifyAttendanceRisk(true)
        assertTrue(prefs.notifyAttendanceRisk)
        assertTrue(vm.uiState.value.notifyAttendanceRisk)
        assertTrue(vm.uiState.value.effectiveNotifyAttendanceRisk)
        assertEquals(listOf(SettingsUiEvent.RequestNotificationPermission), events)

        // Master OFF overrides effective state while preserving child value
        vm.setNotificationsEnabled(false)
        assertTrue(vm.uiState.value.notifyAttendanceRisk)
        assertFalse(vm.uiState.value.effectiveNotifyAttendanceRisk)

        // Final logout clears attendance baseline too
        vm.logoutFinal()
        assertNull(attendanceBaseline.load())

        collector.cancel()
    }

    @Test
    fun `updateEveningPreviewSettings publishes widget on valid save and skips publish on invalid input`() = runBlocking {
        val prefs = FakeSettingsPreferences()
        val scheduler = FakeScheduler()
        var publishCalls = 0
        val repo = ScheduleRepository(FakeStudySource(), FakeWorkSource(), InMemorySnapshotStore()) { LocalDate.of(2026, 12, 18) }
        val scope = testScope()
        val vm = SettingsViewModel(
            scheduleRepo = repo,
            studySource = FakeStudySource(),
            settings = prefs,
            refreshScheduler = scheduler,
            widgetPublisher = WidgetPublisher { publishCalls++ },
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        // Invalid sleep settings must not publish widget.
        vm.updateEveningPreviewSettings("2", "60", "2", "22:00")
        assertEquals(0, publishCalls)

        // Valid sleep settings save, reschedule evening preview, and immediately publish widget.
        vm.updateEveningPreviewSettings("7.5", "45", "1.5", "22:30")
        assertEquals(1, scheduler.eveningPreviewCalls)
        assertEquals(1, publishCalls)
    }
}
