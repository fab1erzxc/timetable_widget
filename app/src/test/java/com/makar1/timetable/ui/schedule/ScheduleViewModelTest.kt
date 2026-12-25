package com.makar1.timetable.ui.schedule

import com.makar1.timetable.AttendanceRiskBadge
import com.makar1.timetable.EventFilter
import com.makar1.timetable.data.AttendanceRisk
import com.makar1.timetable.data.AttendanceStatus
import com.makar1.timetable.data.CourseAttendance
import com.makar1.timetable.data.CourseGrades
import com.makar1.timetable.data.ExamEntry
import com.makar1.timetable.data.ExamSource
import com.makar1.timetable.data.FinalAttendanceSnapshot
import com.makar1.timetable.data.FinalGradesSnapshot
import com.makar1.timetable.data.FinalSyncResult
import com.makar1.timetable.data.InMemoryAttendanceCacheStore
import com.makar1.timetable.data.InMemoryGradesCacheStore
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.SchedulePreferences
import com.makar1.timetable.data.ScheduleRepository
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
import com.makar1.timetable.widget.WidgetMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class ScheduleViewModelTest {

    private class FakeStudySource(var schedule: StudySchedule = StudySchedule()) : StudySource {
        override fun ensureSeeded() {}
        override fun rawJson(): String = ""
        override fun load(): StudySchedule = schedule
        override fun save(text: String): StudySchedule = schedule
        override fun save(schedule: StudySchedule): StudySchedule {
            this.schedule = schedule
            return schedule
        }
        override fun resetToSample() {}
        override suspend fun syncFromFinal(
            student: String,
            password: String,
            semesterStart: LocalDate,
            semesterEnd: LocalDate
        ): FinalSyncResult = FinalSyncResult.Empty
    }

    private class FakeWorkSource(var loggedIn: Boolean = true) : WorkSource {
        var currency: String = "€"
        var fetchHandler: suspend (LocalDate, LocalDate) -> WorkFetchResult = { _, _ ->
            WorkFetchResult.Success(emptyMap())
        }

        override suspend fun login(login: String, password: String): SonlineLoginResult =
            SonlineLoginResult(SonlineUser(1L, login, "Master", "tok", 10L, true), false)

        override fun logout() {
            loggedIn = false
        }

        override fun isLoggedIn(): Boolean = loggedIn
        override fun currentLogin(): String = "master"
        override fun places(): List<SonlinePlace> = emptyList()
        override suspend fun loadPlaces(): List<SonlinePlace> = emptyList()
        override fun selectPlace(id: Long, title: String) {}
        override fun currentPlaceId(): Long = 10L
        override fun currencySymbol(): String = currency
        override suspend fun fetchRange(from: LocalDate, to: LocalDate): WorkFetchResult =
            fetchHandler(from, to)
    }

    private class InMemorySnapshotStore(initialSnapshot: WidgetSnapshot? = null) : SnapshotStore {
        private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        override var snapshotJson: String = initialSnapshot?.let {
            json.encodeToString(WidgetSnapshot.serializer(), it)
        }.orEmpty()
    }

    private class FakePreferences(
        override var widgetMode: String = "TODAY",
        override var finalLastSync: Long = 1L,
        override var masterSharePercent: Int = 40,
        override var privacyModeEnabled: Boolean = false
    ) : SchedulePreferences

    private fun testScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Test
    fun `initial state builds Today plus Tomorrow projection and falls back legacy TWO_DAYS mode`() {
        val today = LocalDate.of(2026, 12, 9) // Wednesday (weekday = 3)
        val tomorrow = today.plusDays(1)      // Thursday (weekday = 4)
        val study = FakeStudySource(
            StudySchedule(
                timezone = "Europe/Bucharest",
                semesterStart = "2026-09-14",
                semesterEnd = "2027-02-07",
                lessons = listOf(
                    StudyLesson(weekday = 3, start = "09:00", end = "10:30", title = "CS101"),
                    StudyLesson(weekday = 4, start = "11:00", end = "12:30", title = "MATH201")
                )
            )
        )
        val work = FakeWorkSource(loggedIn = true)
        val store = InMemorySnapshotStore(
            WidgetSnapshot(
                date = today.toString(),
                week = listOf(
                    com.makar1.timetable.data.DayEvents(
                        date = tomorrow.toString(),
                        events = listOf(
                            ScheduleEvent(
                                id = "w1",
                                kind = ScheduleEvent.KIND_WORK,
                                title = "Стрижка",
                                start = "${tomorrow}T14:00",
                                end = "${tomorrow}T15:00"
                            )
                        )
                    )
                )
            )
        )
        val repo = ScheduleRepository(study, work, store) { today }
        val prefs = FakePreferences(widgetMode = "TWO_DAYS", finalLastSync = 1000L)

        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = prefs,
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        val state = vm.uiState.value
        assertEquals(WidgetMode.TODAY, state.mode)
        assertFalse(state.isRefreshing)
        assertEquals(2, state.projection.sections.size)
        assertEquals("Сегодня · Среда, 9 декабря", state.projection.sections[0].title)
        assertEquals(listOf("CS101"), state.projection.sections[0].events.map { it.title })
        assertEquals("Завтра · Четверг, 10 декабря", state.projection.sections[1].title)
        assertEquals(listOf("MATH201", "Стрижка"), state.projection.sections[1].events.map { it.title })
    }

    @Test
    fun `selectMode switches between TODAY and WEEK projections`() {
        val today = LocalDate.of(2026, 12, 9) // Wednesday
        val study = FakeStudySource(
            StudySchedule(
                timezone = "Europe/Bucharest",
                semesterStart = "2026-09-14",
                semesterEnd = "2027-02-07",
                lessons = listOf(StudyLesson(weekday = 3, start = "09:00", end = "10:30", title = "CS101"))
            )
        )
        val repo = ScheduleRepository(study, FakeWorkSource(), InMemorySnapshotStore()) { today }
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(widgetMode = "TODAY", finalLastSync = 1L),
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        vm.selectMode(WidgetMode.WEEK)

        val weekState = vm.uiState.value
        assertEquals(WidgetMode.WEEK, weekState.mode)
        assertEquals(7, weekState.projection.sections.size)
        assertEquals("Сегодня · Среда, 9 декабря", weekState.projection.sections[0].title)
        assertEquals("Вторник, 15 декабря", weekState.projection.sections[6].title)

        vm.selectMode(WidgetMode.TODAY)

        val todayState = vm.uiState.value
        assertEquals(WidgetMode.TODAY, todayState.mode)
        assertEquals(2, todayState.projection.sections.size)
    }

    @Test
    fun `selectFilter filters events across ALL, STUDY and WORK and keeps filter on mode change`() {
        val today = LocalDate.of(2026, 12, 9) // Wednesday
        val tomorrow = today.plusDays(1)
        val study = FakeStudySource(
            StudySchedule(
                timezone = "Europe/Bucharest",
                semesterStart = "2026-09-14",
                semesterEnd = "2027-02-07",
                lessons = listOf(StudyLesson(weekday = 3, start = "09:00", end = "10:30", title = "CS101"))
            )
        )
        val store = InMemorySnapshotStore(
            WidgetSnapshot(
                date = today.toString(),
                week = listOf(
                    com.makar1.timetable.data.DayEvents(
                        date = today.toString(),
                        events = listOf(
                            ScheduleEvent(
                                id = "w1",
                                kind = ScheduleEvent.KIND_WORK,
                                title = "Стрижка",
                                start = "${today}T14:00",
                                end = "${today}T15:00"
                            )
                        )
                    ),
                    com.makar1.timetable.data.DayEvents(
                        date = tomorrow.toString(),
                        events = listOf(
                            ScheduleEvent(
                                id = "w2",
                                kind = ScheduleEvent.KIND_WORK,
                                title = "Окрашивание",
                                start = "${tomorrow}T12:00",
                                end = "${tomorrow}T13:30"
                            )
                        )
                    )
                )
            )
        )
        val repo = ScheduleRepository(study, FakeWorkSource(), store) { today }
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        vm.selectFilter(EventFilter.STUDY)
        assertEquals(EventFilter.STUDY, vm.uiState.value.filter)
        assertEquals(listOf("CS101"), vm.uiState.value.projection.sections[0].events.map { it.title })
        assertEquals(emptyList<String>(), vm.uiState.value.projection.sections[1].events.map { it.title })

        vm.selectFilter(EventFilter.WORK)
        assertEquals(listOf("Стрижка"), vm.uiState.value.projection.sections[0].events.map { it.title })
        assertEquals(listOf("Окрашивание"), vm.uiState.value.projection.sections[1].events.map { it.title })

        vm.selectMode(WidgetMode.WEEK)
        assertEquals(EventFilter.WORK, vm.uiState.value.filter)
        assertEquals(listOf("Стрижка"), vm.uiState.value.projection.sections[0].events.map { it.title })

        vm.selectFilter(EventFilter.ALL)
        assertEquals(listOf("CS101", "Стрижка"), vm.uiState.value.projection.sections[0].events.map { it.title })
    }

    @Test
    fun `setup banner reflects Sonline and Final connection state and updates on reload`() {
        val today = LocalDate.of(2026, 12, 9)
        val study = FakeStudySource()
        val work = FakeWorkSource(loggedIn = false)
        val prefs = FakePreferences(finalLastSync = 0L)
        val repo = ScheduleRepository(study, work, InMemorySnapshotStore()) { today }

        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = prefs,
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        assertEquals(
            "Подключите Sonline Pro и Final University в настройках →",
            vm.uiState.value.setupBannerText
        )

        prefs.finalLastSync = 123456L
        vm.reload()
        assertEquals(
            "Подключите аккаунт Sonline Pro, чтобы видеть рабочие записи →",
            vm.uiState.value.setupBannerText
        )

        work.loggedIn = true
        study.schedule = StudySchedule(
            timezone = "Europe/Bucharest",
            semesterStart = "2026-09-14",
            semesterEnd = "2027-02-07",
            lessons = listOf(StudyLesson(weekday = 3, start = "09:00", end = "10:30", title = "CS101"))
        )
        vm.reload()
        assertNull(vm.uiState.value.setupBannerText)
        assertEquals(listOf("CS101"), vm.uiState.value.projection.sections[0].events.map { it.title })
    }

    @Test
    fun `refresh transitions loading state and updates projection and widget publisher on success`() {
        val today = LocalDate.of(2026, 12, 9)
        val study = FakeStudySource()
        val gate = CompletableDeferred<WorkFetchResult>()
        val work = FakeWorkSource(loggedIn = true).apply {
            fetchHandler = { _, _ -> gate.await() }
        }
        val repo = ScheduleRepository(study, work, InMemorySnapshotStore()) { today }
        var publishCalls = 0
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            widgetPublisher = WidgetPublisher { publishCalls++ },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        assertFalse(vm.uiState.value.isRefreshing)
        vm.refresh()
        assertTrue(vm.uiState.value.isRefreshing)

        gate.complete(
            WorkFetchResult.Success(
                mapOf(
                    today to listOf(
                        ScheduleEvent(
                            id = "w1",
                            kind = ScheduleEvent.KIND_WORK,
                            title = "Маникюр",
                            start = "${today}T15:00",
                            end = "${today}T16:00"
                        )
                    )
                )
            )
        )

        val state = vm.uiState.value
        assertFalse(state.isRefreshing)
        assertTrue(state.snapshot.sonlineOk)
        assertEquals(listOf("Маникюр"), state.projection.sections[0].events.map { it.title })
        assertEquals(1, publishCalls)
    }

    @Test
    fun `manual refresh invokes onSnapshotRefreshed hook with refreshed snapshot`() {
        val today = LocalDate.of(2026, 12, 9)
        val work = FakeWorkSource(loggedIn = true).apply {
            fetchHandler = { _, _ ->
                WorkFetchResult.Success(
                    mapOf(
                        today to listOf(
                            ScheduleEvent(
                                id = "work-77-$today-15:00",
                                kind = ScheduleEvent.KIND_WORK,
                                title = "Стрижка",
                                start = "${today}T15:00",
                                end = "${today}T16:00",
                                sourceOrderId = "77"
                            )
                        )
                    )
                )
            }
        }
        val repo = ScheduleRepository(FakeStudySource(), work, InMemorySnapshotStore()) { today }
        var hookSnapshot: WidgetSnapshot? = null
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            onSnapshotRefreshed = { hookSnapshot = it },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        vm.refresh()

        assertFalse(vm.uiState.value.isRefreshing)
        assertEquals(vm.uiState.value.snapshot, hookSnapshot)
        assertTrue(hookSnapshot!!.sonlineOk)
    }

    @Test
    fun `concurrent refresh keeps isRefreshing true until latest refresh finishes`() {
        val today = LocalDate.of(2026, 12, 9)
        val firstGate = CompletableDeferred<WorkFetchResult>()
        val secondGate = CompletableDeferred<WorkFetchResult>()
        var call = 0
        val work = FakeWorkSource(loggedIn = true).apply {
            fetchHandler = { _, _ ->
                call++
                if (call == 1) firstGate.await() else secondGate.await()
            }
        }
        val repo = ScheduleRepository(FakeStudySource(), work, InMemorySnapshotStore()) { today }
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        vm.refresh()
        vm.refresh()
        assertTrue(vm.uiState.value.isRefreshing)

        firstGate.complete(WorkFetchResult.Success(emptyMap()))
        assertTrue(vm.uiState.value.isRefreshing)

        secondGate.complete(
            WorkFetchResult.Success(
                mapOf(
                    today to listOf(
                        ScheduleEvent(
                            id = "w2",
                            kind = ScheduleEvent.KIND_WORK,
                            title = "Актуальная запись",
                            start = "${today}T16:00",
                            end = "${today}T17:00"
                        )
                    )
                )
            )
        )
        assertFalse(vm.uiState.value.isRefreshing)
        assertEquals(listOf("Актуальная запись"), vm.uiState.value.projection.sections[0].events.map { it.title })
    }

    @Test
    fun `refresh preserves cached work and exposes snapshot error when WorkSource fails`() {
        val today = LocalDate.of(2026, 12, 9)
        val study = FakeStudySource()
        val work = FakeWorkSource(loggedIn = true).apply {
            fetchHandler = { _, _ ->
                WorkFetchResult.Success(
                    mapOf(
                        today to listOf(
                            ScheduleEvent(
                                id = "w1",
                                kind = ScheduleEvent.KIND_WORK,
                                title = "Стрижка",
                                start = "${today}T14:00",
                                end = "${today}T15:00"
                            )
                        )
                    )
                )
            }
        }
        val repo = ScheduleRepository(study, work, InMemorySnapshotStore()) { today }
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        vm.refresh()
        assertTrue(vm.uiState.value.snapshot.sonlineOk)

        work.fetchHandler = { _, _ -> WorkFetchResult.Failure("Sonline: нет сети") }
        vm.refresh()

        val state = vm.uiState.value
        assertFalse(state.isRefreshing)
        assertFalse(state.snapshot.sonlineOk)
        assertEquals("Sonline: нет сети", state.snapshot.message)
        assertEquals(listOf("Стрижка"), state.projection.sections[0].events.map { it.title })
    }

    @Test
    fun `refresh emits one-off RefreshError event and preserves previous projection when repository throws`() = runBlocking {
        val today = LocalDate.of(2026, 12, 9)
        val studySchedule = StudySchedule(
            timezone = "Europe/Bucharest",
            semesterStart = "2026-09-14",
            semesterEnd = "2027-02-07",
            lessons = listOf(StudyLesson(weekday = 3, start = "09:00", end = "10:30", title = "CS101"))
        )
        val study = object : StudySource by FakeStudySource(studySchedule) {
            var failOnLoad = false
            override fun load(): StudySchedule {
                if (failOnLoad) error("Файл повреждён")
                return studySchedule
            }
        }
        val repo = ScheduleRepository(study, FakeWorkSource(), InMemorySnapshotStore()) { today }
        val scope = testScope()
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )

        val events = mutableListOf<ScheduleUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) {
            vm.events.collect { events += it }
        }

        study.failOnLoad = true
        vm.refresh()

        val failed = vm.uiState.value
        assertFalse(failed.isRefreshing)
        assertEquals(listOf(ScheduleUiEvent.RefreshError("Файл повреждён")), events)
        assertEquals(listOf("CS101"), failed.projection.sections[0].events.map { it.title })

        vm.selectMode(WidgetMode.WEEK)
        assertEquals(1, events.size)

        study.failOnLoad = false
        vm.refresh()
        assertFalse(vm.uiState.value.isRefreshing)
        assertEquals(1, events.size)
        collector.cancel()
    }

    @Test
    fun `day header reflects masterSharePercent and currencySymbol and updates on reload`() {
        val today = LocalDate.of(2026, 12, 9)
        val work = FakeWorkSource(loggedIn = true).apply { currency = "$" }
        val store = InMemorySnapshotStore(
            WidgetSnapshot(
                date = today.toString(),
                week = listOf(
                    com.makar1.timetable.data.DayEvents(
                        date = today.toString(),
                        events = listOf(
                            ScheduleEvent(
                                id = "w1",
                                kind = ScheduleEvent.KIND_WORK,
                                title = "Стрижка",
                                start = "${today}T14:00",
                                end = "${today}T15:00",
                                price = "100"
                            )
                        )
                    )
                )
            )
        )
        val prefs = FakePreferences(masterSharePercent = 40)
        val repo = ScheduleRepository(FakeStudySource(), work, store) { today }
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = prefs,
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        assertEquals("1 запись · +40 $", vm.uiState.value.projection.sections[0].countText)

        prefs.masterSharePercent = 55
        vm.reload()
        assertEquals("1 запись · +55 $", vm.uiState.value.projection.sections[0].countText)
    }

    @Test
    fun `projection attaches attendance risk badges from AttendanceCacheStore and updates on reload`() {
        val today = LocalDate.of(2026, 12, 9) // Wednesday (weekday = 3)
        val study = FakeStudySource(
            StudySchedule(
                timezone = "Europe/Bucharest",
                semesterStart = "2026-09-14",
                semesterEnd = "2027-02-07",
                lessons = listOf(
                    StudyLesson(weekday = 3, start = "09:00", end = "10:30", title = "COMP101 Intro"),
                    StudyLesson(weekday = 3, start = "11:00", end = "12:30", title = "PHYS101 Physics")
                )
            )
        )
        val attendanceCache = InMemoryAttendanceCacheStore(
            FinalAttendanceSnapshot(
                items = listOf(
                    CourseAttendance("COMP101", "Intro", 24, AttendanceStatus.PRESENT),
                    CourseAttendance("PHYS101", "Physics", 10, AttendanceStatus.PRESENT)
                ),
                updatedAt = 1000L
            )
        )
        val repo = ScheduleRepository(study, FakeWorkSource(), InMemorySnapshotStore()) { today }
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            attendanceCache = attendanceCache,
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        val todaySection = vm.uiState.value.projection.sections[0]
        val compEvent = todaySection.events[0]
        val physEvent = todaySection.events[1]
        assertEquals(
            AttendanceRiskBadge(AttendanceRisk.WARNING, "24%"),
            todaySection.attendanceBadgeFor(compEvent)
        )
        assertNull(todaySection.attendanceBadgeFor(physEvent))

        attendanceCache.save(
            FinalAttendanceSnapshot(
                items = listOf(
                    CourseAttendance("COMP101", "Intro", 37, AttendanceStatus.ABSENT),
                    CourseAttendance("PHYS101", "Physics", 21, AttendanceStatus.PRESENT)
                ),
                updatedAt = 2000L
            )
        )
        vm.reload()

        val updatedSection = vm.uiState.value.projection.sections[0]
        assertEquals(
            AttendanceRiskBadge(AttendanceRisk.ALERT, "37% · Absent"),
            updatedSection.attendanceBadgeFor(updatedSection.events[0])
        )
        assertEquals(
            AttendanceRiskBadge(AttendanceRisk.WARNING, "21%"),
            updatedSection.attendanceBadgeFor(updatedSection.events[1])
        )

        vm.selectMode(WidgetMode.WEEK)
        assertEquals(
            AttendanceRiskBadge(AttendanceRisk.ALERT, "37% · Absent"),
            vm.uiState.value.projection.sections[0].attendanceBadgeFor(updatedSection.events[0])
        )
    }

    @Test
    fun `isSemesterEnded is true only when today is after semesterEnd and regular lessons exist`() {
        val semesterEnd = LocalDate.of(2026, 6, 15)
        var currentDay = semesterEnd
        val study = FakeStudySource(
            StudySchedule(
                timezone = "Europe/Bucharest",
                semesterStart = "2026-02-15",
                semesterEnd = "2026-06-15",
                lessons = listOf(StudyLesson(weekday = 1, start = "09:00", end = "10:30", title = "CS101"))
            )
        )
        val repo = ScheduleRepository(study, FakeWorkSource(), InMemorySnapshotStore()) { currentDay }
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        // On the exact last day of semester -> not ended yet
        assertFalse(vm.uiState.value.isSemesterEnded)
        assertNull(vm.uiState.value.semesterEndDate)

        // Next day (today > semesterEnd) -> ended!
        currentDay = semesterEnd.plusDays(1)
        vm.reload()
        assertTrue(vm.uiState.value.isSemesterEnded)
        assertEquals("2026-06-15", vm.uiState.value.semesterEndDate)

        // If regular lessons are empty -> banner stays hidden
        study.schedule = study.schedule.copy(lessons = emptyList())
        vm.reload()
        assertFalse(vm.uiState.value.isSemesterEnded)
        assertNull(vm.uiState.value.semesterEndDate)

        // If semesterEnd is blank -> banner stays hidden
        study.schedule = study.schedule.copy(
            lessons = listOf(StudyLesson(weekday = 1, start = "09:00", end = "10:30", title = "CS101")),
            semesterEnd = ""
        )
        vm.reload()
        assertFalse(vm.uiState.value.isSemesterEnded)
        assertNull(vm.uiState.value.semesterEndDate)
    }

    @Test
    fun `tick updates active event progress and autoScrollTargetEventId as time advances`() {
        val today = LocalDate.of(2026, 12, 9) // Wednesday
        var currentNow = LocalDateTime.of(2026, 12, 9, 9, 0)
        val study = FakeStudySource(
            StudySchedule(
                timezone = "Europe/Bucharest",
                semesterStart = "2026-09-14",
                semesterEnd = "2027-02-07",
                lessons = listOf(
                    StudyLesson(weekday = 3, start = "09:00", end = "10:00", title = "CS101"),
                    StudyLesson(weekday = 3, start = "11:00", end = "12:00", title = "MATH201")
                )
            )
        )
        val repo = ScheduleRepository(study, FakeWorkSource(), InMemorySnapshotStore()) { today }
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined,
            nowProvider = { currentNow }
        )

        val firstEventId = vm.uiState.value.projection.sections[0].events[0].id
        val secondEventId = vm.uiState.value.projection.sections[0].events[1].id

        assertEquals(mapOf(firstEventId to 0), vm.uiState.value.projection.activeProgressByEventId)
        assertEquals(firstEventId, vm.uiState.value.projection.autoScrollTargetEventId)

        currentNow = LocalDateTime.of(2026, 12, 9, 9, 30)
        vm.tick()
        assertEquals(mapOf(firstEventId to 50), vm.uiState.value.projection.activeProgressByEventId)
        assertEquals(currentNow, vm.uiState.value.now)

        currentNow = LocalDateTime.of(2026, 12, 9, 10, 15)
        vm.tick()
        assertTrue(vm.uiState.value.projection.activeProgressByEventId.isEmpty())
        assertEquals(secondEventId, vm.uiState.value.projection.autoScrollTargetEventId)
    }

    @Test
    fun `autoSyncIfStale skips network fetch when last successful sync is within cooldown`() {
        val today = LocalDate.of(2026, 12, 9)
        var nowMillis = 1_700_000_000_000L
        var fetchCalls = 0
        val work = FakeWorkSource(loggedIn = true).apply {
            fetchHandler = { _, _ ->
                fetchCalls++
                WorkFetchResult.Success(emptyMap())
            }
        }
        val fiveMinutesAgo = nowMillis - 5 * 60 * 1000L
        val store = InMemorySnapshotStore(
            WidgetSnapshot(
                date = today.toString(),
                updatedAt = fiveMinutesAgo,
                lastSuccessfulSync = fiveMinutesAgo,
                sonlineOk = true
            )
        )
        val repo = ScheduleRepository(
            studySource = FakeStudySource(),
            workSource = work,
            snapshotStore = store,
            clockMillis = { nowMillis },
            todayProvider = { today }
        )
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            clockMillis = { nowMillis },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        val triggered = vm.autoSyncIfStale()

        assertFalse(triggered)
        assertEquals(0, fetchCalls)
        assertFalse(vm.uiState.value.isRefreshing)
    }

    @Test
    fun `autoSyncIfStale silently refreshes stale cache past cooldown without setting isRefreshing`() {
        val today = LocalDate.of(2026, 12, 9)
        var nowMillis = 1_700_000_000_000L
        val gate = CompletableDeferred<WorkFetchResult>()
        var fetchCalls = 0
        val work = FakeWorkSource(loggedIn = true).apply {
            fetchHandler = { _, _ ->
                fetchCalls++
                gate.await()
            }
        }
        val twentyMinutesAgo = nowMillis - 20 * 60 * 1000L
        val store = InMemorySnapshotStore(
            WidgetSnapshot(
                date = today.toString(),
                updatedAt = twentyMinutesAgo,
                lastSuccessfulSync = twentyMinutesAgo,
                sonlineOk = true
            )
        )
        val repo = ScheduleRepository(
            studySource = FakeStudySource(),
            workSource = work,
            snapshotStore = store,
            clockMillis = { nowMillis },
            todayProvider = { today }
        )
        var publishCalls = 0
        var hookSnapshot: WidgetSnapshot? = null
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            widgetPublisher = WidgetPublisher { publishCalls++ },
            onSnapshotRefreshed = { hookSnapshot = it },
            clockMillis = { nowMillis },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        val triggered = vm.autoSyncIfStale()
        assertTrue(triggered)
        assertEquals(1, fetchCalls)
        assertFalse(vm.uiState.value.isRefreshing)
        // Second call while in flight must not start a duplicate fetch.
        assertFalse(vm.autoSyncIfStale())
        assertEquals(1, fetchCalls)

        gate.complete(
            WorkFetchResult.Success(
                mapOf(
                    today to listOf(
                        ScheduleEvent(
                            id = "w-auto",
                            kind = ScheduleEvent.KIND_WORK,
                            title = "Тихое обновление",
                            start = "${today}T16:00",
                            end = "${today}T17:00"
                        )
                    )
                )
            )
        )

        assertFalse(vm.uiState.value.isRefreshing)
        assertEquals(listOf("Тихое обновление"), vm.uiState.value.projection.sections[0].events.map { it.title })
        assertEquals(1, publishCalls)
        assertEquals(vm.uiState.value.snapshot, hookSnapshot)

        // Immediately after a successful auto-sync, cache is fresh within cooldown.
        nowMillis += 2 * 60 * 1000L
        assertFalse(vm.autoSyncIfStale())
        assertEquals(1, fetchCalls)
    }

    @Test
    fun `autoSyncIfStale pauses retries after offline failure until cooldown expires and emits no error event`() = runBlocking {
        val today = LocalDate.of(2026, 12, 9)
        var nowMillis = 1_700_000_000_000L
        var fetchCalls = 0
        val work = FakeWorkSource(loggedIn = true).apply {
            fetchHandler = { _, _ ->
                fetchCalls++
                WorkFetchResult.Failure("Sonline: нет сети")
            }
        }
        val thirtyMinutesAgo = nowMillis - 30 * 60 * 1000L
        val store = InMemorySnapshotStore(
            WidgetSnapshot(
                date = today.toString(),
                week = listOf(
                    com.makar1.timetable.data.DayEvents(
                        date = today.toString(),
                        events = listOf(
                            ScheduleEvent(
                                id = "w-cached",
                                kind = ScheduleEvent.KIND_WORK,
                                title = "Кэшированная запись",
                                start = "${today}T14:00",
                                end = "${today}T15:00"
                            )
                        )
                    )
                ),
                updatedAt = thirtyMinutesAgo,
                lastSuccessfulSync = thirtyMinutesAgo,
                sonlineOk = true
            )
        )
        val repo = ScheduleRepository(
            studySource = FakeStudySource(),
            workSource = work,
            snapshotStore = store,
            clockMillis = { nowMillis },
            todayProvider = { today }
        )
        val scope = testScope()
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            clockMillis = { nowMillis },
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )
        val events = mutableListOf<ScheduleUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) {
            vm.events.collect { events += it }
        }

        // First attempt runs and fails offline.
        assertTrue(vm.autoSyncIfStale())
        assertEquals(1, fetchCalls)
        assertTrue(events.isEmpty())
        assertTrue(vm.uiState.value.snapshot.sonlineOk)
        assertEquals(listOf("Кэшированная запись"), vm.uiState.value.projection.sections[0].events.map { it.title })

        // Repeated onResume within cooldown must NOT retry.
        nowMillis += 5 * 60 * 1000L
        assertFalse(vm.autoSyncIfStale())
        assertEquals(1, fetchCalls)

        // Once cooldown elapses, auto-sync retries and succeeds when network returns.
        work.fetchHandler = { _, _ ->
            fetchCalls++
            WorkFetchResult.Success(
                mapOf(
                    today to listOf(
                        ScheduleEvent(
                            id = "w-fresh",
                            kind = ScheduleEvent.KIND_WORK,
                            title = "Свежая запись",
                            start = "${today}T15:00",
                            end = "${today}T16:00"
                        )
                    )
                )
            )
        }
        nowMillis += ScheduleViewModel.AUTO_SYNC_COOLDOWN_MS
        assertTrue(vm.autoSyncIfStale())
        assertEquals(2, fetchCalls)
        assertEquals(listOf("Свежая запись"), vm.uiState.value.projection.sections[0].events.map { it.title })
        assertTrue(events.isEmpty())
        collector.cancel()
    }

    @Test
    fun `autoSyncIfStale swallows repository exception silently and respects cooldown before retrying`() = runBlocking {
        val today = LocalDate.of(2026, 12, 9)
        var nowMillis = 1_700_000_000_000L
        var loadCalls = 0
        val study = object : StudySource by FakeStudySource() {
            var failOnLoad = false
            override fun load(): StudySchedule {
                loadCalls++
                if (failOnLoad) error("IO error")
                return StudySchedule()
            }
        }
        val repo = ScheduleRepository(
            studySource = study,
            workSource = FakeWorkSource(loggedIn = true),
            snapshotStore = InMemorySnapshotStore(),
            clockMillis = { nowMillis },
            todayProvider = { today }
        )
        val scope = testScope()
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            clockMillis = { nowMillis },
            coroutineScope = scope,
            ioDispatcher = Dispatchers.Unconfined
        )
        val events = mutableListOf<ScheduleUiEvent>()
        val collector = scope.launch(Dispatchers.Unconfined) {
            vm.events.collect { events += it }
        }

        val initialLoads = loadCalls
        study.failOnLoad = true
        assertTrue(vm.autoSyncIfStale())
        assertEquals(initialLoads + 1, loadCalls)
        assertTrue(events.isEmpty())

        // Still inside cooldown: must not retry.
        nowMillis += ScheduleViewModel.AUTO_SYNC_COOLDOWN_MS - 1_000L
        assertFalse(vm.autoSyncIfStale())
        assertEquals(initialLoads + 1, loadCalls)

        // At cooldown boundary: retries.
        nowMillis += 1_000L
        study.failOnLoad = false
        assertTrue(vm.autoSyncIfStale())
        assertEquals(initialLoads + 2, loadCalls)
        assertTrue(events.isEmpty())
        collector.cancel()
    }

    @Test
    fun `autoSyncIfStale skips when logged out or manual refresh is in flight and manual refresh overrides cooldown`() {
        val today = LocalDate.of(2026, 12, 9)
        var nowMillis = 1_700_000_000_000L
        var fetchCalls = 0
        val gate = CompletableDeferred<WorkFetchResult>()
        val work = FakeWorkSource(loggedIn = false).apply {
            fetchHandler = { _, _ ->
                fetchCalls++
                gate.await()
            }
        }
        val repo = ScheduleRepository(
            studySource = FakeStudySource(),
            workSource = work,
            snapshotStore = InMemorySnapshotStore(),
            clockMillis = { nowMillis },
            todayProvider = { today }
        )
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            clockMillis = { nowMillis },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        // Logged out -> skip.
        assertFalse(vm.autoSyncIfStale())
        assertEquals(0, fetchCalls)

        // Logged in, manual refresh in flight -> autoSyncIfStale skips.
        work.loggedIn = true
        vm.refresh()
        assertEquals(1, fetchCalls)
        assertTrue(vm.uiState.value.isRefreshing)
        assertFalse(vm.autoSyncIfStale())
        assertEquals(1, fetchCalls)

        gate.complete(WorkFetchResult.Success(emptyMap()))
        assertFalse(vm.uiState.value.isRefreshing)

        // Even right after a successful sync (inside cooldown), manual refresh still runs.
        work.fetchHandler = { _, _ ->
            fetchCalls++
            WorkFetchResult.Success(emptyMap())
        }
        vm.refresh()
        assertEquals(2, fetchCalls)
    }

    @Test
    fun `autoSyncIfStale respects recent failed snapshot updatedAt across ViewModel recreation`() {
        val today = LocalDate.of(2026, 12, 9)
        var nowMillis = 1_700_000_000_000L
        var fetchCalls = 0
        val work = FakeWorkSource(loggedIn = true).apply {
            fetchHandler = { _, _ ->
                fetchCalls++
                WorkFetchResult.Success(emptyMap())
            }
        }
        val thirtyMinutesAgo = nowMillis - 30 * 60 * 1000L
        val threeMinutesAgo = nowMillis - 3 * 60 * 1000L
        // Simulates a process restart 3 minutes after a failed offline sync attempt.
        val store = InMemorySnapshotStore(
            WidgetSnapshot(
                date = today.toString(),
                updatedAt = threeMinutesAgo,
                lastSuccessfulSync = thirtyMinutesAgo,
                sonlineOk = false,
                message = "Sonline: нет сети"
            )
        )
        val repo = ScheduleRepository(
            studySource = FakeStudySource(),
            workSource = work,
            snapshotStore = store,
            clockMillis = { nowMillis },
            todayProvider = { today }
        )
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            clockMillis = { nowMillis },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        assertFalse(vm.autoSyncIfStale())
        assertEquals(0, fetchCalls)

        // After remaining cooldown passes (12+ minutes), auto-sync runs.
        nowMillis += 12 * 60 * 1000L
        assertTrue(vm.autoSyncIfStale())
        assertEquals(1, fetchCalls)
    }

    @Test
    fun `openEventDetails for work appointment exposes full comment, services, status, master share, and phone`() {
        val today = LocalDate.of(2026, 12, 9)
        val longComment = "Очень подробный комментарий клиента длиной сильно больше пятидесяти символов\nВторая строка: аллергия на состав"
        val workEvent = ScheduleEvent(
            id = "work-101-$today-14:00",
            kind = ScheduleEvent.KIND_WORK,
            title = "Стрижка, Окрашивание",
            subtitle = longComment.replace("\n", " ").take(50),
            client = "Анна Иванова",
            start = "${today}T14:00",
            end = "${today}T15:30",
            location = "Мария",
            statusCode = 10,
            statusText = "Подтверждена",
            price = "120",
            fullComment = longComment,
            clientPhone = "+357 99 123 456"
        )
        val work = FakeWorkSource(loggedIn = true).apply { currency = "€" }
        val repo = ScheduleRepository(FakeStudySource(), work, InMemorySnapshotStore()) { today }
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(masterSharePercent = 40),
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        assertNull(vm.uiState.value.selectedEventDetails)

        vm.openEventDetails(workEvent)

        val details = vm.uiState.value.selectedEventDetails as EventDetailsUiState.Work
        assertEquals("Среда, 9 декабря", details.dateLabel)
        assertEquals("14:00 – 15:30", details.timeRange)
        assertEquals("Стрижка, Окрашивание", details.services)
        assertEquals("Анна Иванова", details.clientName)
        assertEquals("+357 99 123 456", details.clientPhone)
        assertEquals("Подтверждена", details.statusText)
        assertFalse(details.isCanceled)
        assertEquals("120 €", details.clientPriceText)
        assertEquals("48 €", details.masterShareText)
        assertEquals(40, details.masterSharePercent)
        assertEquals(longComment, details.fullComment)
        assertEquals("Мария", details.employeeName)

        vm.closeEventDetails()
        assertNull(vm.uiState.value.selectedEventDetails)
    }

    @Test
    fun `openEventDetails for work appointment handles missing fields and hides master share when canceled`() {
        val today = LocalDate.of(2026, 12, 9)
        val minimalCanceled = ScheduleEvent(
            id = "work-102-$today-16:00",
            kind = ScheduleEvent.KIND_WORK,
            title = "Стрижка",
            start = "${today}T16:00",
            end = "${today}T17:00",
            statusCode = ScheduleEvent.STATUS_CANCELED_CLIENT,
            price = "80"
        )
        val repo = ScheduleRepository(FakeStudySource(), FakeWorkSource(), InMemorySnapshotStore()) { today }
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(masterSharePercent = 50),
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        vm.openEventDetails(minimalCanceled)

        val details = vm.uiState.value.selectedEventDetails as EventDetailsUiState.Work
        assertTrue(details.isCanceled)
        assertEquals("Отменена", details.statusText)
        assertEquals("80 €", details.clientPriceText)
        assertNull(details.masterShareText)
        assertNull(details.clientName)
        assertNull(details.clientPhone)
        assertNull(details.fullComment)
        assertNull(details.employeeName)
    }

    @Test
    fun `openEventDetails for study lesson matches attendance and grade course and handles missing caches`() {
        val today = LocalDate.of(2026, 12, 9)
        val matchedLesson = ScheduleEvent(
            id = "study-$today-09:00-COMP101 Intro to CS",
            kind = ScheduleEvent.KIND_STUDY,
            title = "COMP101 Intro to CS",
            subtitle = "Dr. Smith",
            start = "${today}T09:00",
            end = "${today}T10:30",
            location = "B-204"
        )
        val fallbackTitleLesson = ScheduleEvent(
            id = "study-$today-11:00-Linear Algebra",
            kind = ScheduleEvent.KIND_STUDY,
            title = "Linear Algebra",
            start = "${today}T11:00",
            end = "${today}T12:30"
        )
        val unmatchedLesson = ScheduleEvent(
            id = "study-$today-13:00-HIST101 History",
            kind = ScheduleEvent.KIND_STUDY,
            title = "HIST101 History",
            start = "${today}T13:00",
            end = "${today}T14:30"
        )
        val attendanceCache = InMemoryAttendanceCacheStore(
            FinalAttendanceSnapshot(
                items = listOf(
                    CourseAttendance("COMP 101", "Intro to CS", 25, AttendanceStatus.PRESENT),
                    CourseAttendance("MATH201", "Linear Algebra", 35, AttendanceStatus.ABSENT)
                ),
                updatedAt = 1000L
            )
        )
        val compCourse = CourseGrades(id = 1L, code = "COMP101", title = "Intro to CS")
        val mathCourse = CourseGrades(id = 2L, code = "MATH201", title = "Linear Algebra")
        val gradesCache = InMemoryGradesCacheStore(
            FinalGradesSnapshot(
                courses = listOf(compCourse, mathCourse),
                updatedAt = 1000L
            )
        )
        val repo = ScheduleRepository(FakeStudySource(), FakeWorkSource(), InMemorySnapshotStore()) { today }
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            attendanceCache = attendanceCache,
            gradesCache = gradesCache,
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        vm.openEventDetails(matchedLesson)
        val matchedDetails = vm.uiState.value.selectedEventDetails as EventDetailsUiState.Study
        assertEquals("COMP101", matchedDetails.courseCode)
        assertEquals("Intro to CS", matchedDetails.courseTitle)
        assertEquals("Dr. Smith", matchedDetails.teacher)
        assertEquals("B-204", matchedDetails.room)
        assertEquals("Absence: 25% · Present", matchedDetails.attendanceSummaryText)
        assertEquals(AttendanceRisk.WARNING, matchedDetails.attendanceRisk)
        assertEquals(compCourse, matchedDetails.matchedGradeCourse)

        vm.openEventDetails(fallbackTitleLesson)
        val fallbackDetails = vm.uiState.value.selectedEventDetails as EventDetailsUiState.Study
        assertNull(fallbackDetails.courseCode)
        assertEquals("Linear Algebra", fallbackDetails.courseTitle)
        assertNull(fallbackDetails.teacher)
        assertNull(fallbackDetails.room)
        assertEquals("Absence: 35% · Absent", fallbackDetails.attendanceSummaryText)
        assertEquals(AttendanceRisk.ALERT, fallbackDetails.attendanceRisk)
        assertEquals(mathCourse, fallbackDetails.matchedGradeCourse)

        vm.openEventDetails(unmatchedLesson)
        val unmatchedDetails = vm.uiState.value.selectedEventDetails as EventDetailsUiState.Study
        assertEquals("HIST101", unmatchedDetails.courseCode)
        assertEquals("History", unmatchedDetails.courseTitle)
        assertNull(unmatchedDetails.attendance)
        assertNull(unmatchedDetails.attendanceSummaryText)
        assertNull(unmatchedDetails.attendanceRisk)
        assertNull(unmatchedDetails.matchedGradeCourse)
    }

    @Test
    fun `openEventDetails for exam exposes editable ExamEntry only for manual exams`() {
        val today = LocalDate.of(2026, 12, 9)
        val manualExam = ExamEntry(
            id = "exam-manual-1",
            date = today.toString(),
            start = "10:00",
            end = "12:00",
            courseCode = "COMP101",
            title = "Final Exam",
            room = "Hall A",
            source = ExamEntry.SOURCE_MANUAL
        )
        val importedExam = ExamEntry(
            id = "exam-import-1",
            date = today.toString(),
            start = "14:00",
            end = "16:00",
            courseCode = "MATH201",
            title = "Linear Algebra",
            room = "",
            source = ExamEntry.SOURCE_IMPORT
        )
        val examSource = object : ExamSource {
            override fun load(): List<ExamEntry> = listOf(manualExam, importedExam)
        }
        val repo = ScheduleRepository(
            studySource = FakeStudySource(),
            workSource = FakeWorkSource(),
            snapshotStore = InMemorySnapshotStore(),
            examSource = examSource,
            todayProvider = { today }
        )
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            examSource = examSource,
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        val dayEvents = vm.uiState.value.projection.sections[0].events
        val manualEvent = dayEvents.first { it.id == manualExam.id }
        val importedEvent = dayEvents.first { it.id == importedExam.id }

        vm.openEventDetails(manualEvent)
        val manualDetails = vm.uiState.value.selectedEventDetails as EventDetailsUiState.Exam
        assertEquals("Среда, 9 декабря", manualDetails.dateLabel)
        assertEquals("10:00 – 12:00", manualDetails.timeRange)
        assertEquals("COMP101", manualDetails.courseCode)
        assertEquals("Final Exam", manualDetails.courseTitle)
        assertEquals("Hall A", manualDetails.room)
        assertEquals(manualExam, manualDetails.editableExam)

        vm.openEventDetails(importedEvent)
        val importedDetails = vm.uiState.value.selectedEventDetails as EventDetailsUiState.Exam
        assertEquals("MATH201", importedDetails.courseCode)
        assertEquals("Linear Algebra", importedDetails.courseTitle)
        assertNull(importedDetails.room)
        assertNull(importedDetails.editableExam)
    }

    @Test
    fun `cancelStudyEvent and restoreCanceledException rebuild snapshot, publish widget, and trigger alarm reschedule`() {
        val today = LocalDate.of(2026, 12, 9) // Wednesday (weekday = 3)
        val study = FakeStudySource(
            StudySchedule(
                timezone = "Europe/Bucharest",
                semesterStart = "2026-09-14",
                semesterEnd = "2027-02-07",
                lessons = listOf(
                    StudyLesson(weekday = 3, start = "08:30", end = "10:00", title = "CS101 Intro", room = "A-101"),
                    StudyLesson(weekday = 3, start = "11:00", end = "12:30", title = "MATH201 Algebra", room = "B-202")
                )
            )
        )
        val store = InMemorySnapshotStore()
        val repo = ScheduleRepository(study, FakeWorkSource(), store) { today }
        var widgetPublishes = 0
        val rescheduledSnapshots = mutableListOf<WidgetSnapshot>()
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            widgetPublisher = WidgetPublisher { widgetPublishes++ },
            onLocalScheduleChanged = { snapshot -> rescheduledSnapshots += snapshot },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        val csEvent = vm.uiState.value.projection.sections[0].events.first { it.title == "CS101 Intro" }
        vm.openEventDetails(csEvent)
        assertFalse((vm.uiState.value.selectedEventDetails as EventDetailsUiState.Study).isModified)

        vm.cancelStudyEvent(csEvent)

        assertNull(vm.uiState.value.selectedEventDetails)
        assertEquals(listOf("MATH201 Algebra"), vm.uiState.value.projection.sections[0].events.map { it.title })
        assertEquals(1, vm.uiState.value.projection.sections[0].canceledStudyLessons.size)
        assertEquals("08:30", vm.uiState.value.projection.sections[0].canceledStudyLessons[0].start)
        assertEquals(1, widgetPublishes)
        assertEquals(1, rescheduledSnapshots.size)
        assertEquals(listOf("MATH201 Algebra"), rescheduledSnapshots[0].events.map { it.title })
        assertEquals(listOf("MATH201 Algebra"), repo.snapshot().events.map { it.title })

        val canceledException = vm.uiState.value.projection.sections[0].canceledStudyLessons[0]
        vm.restoreCanceledException(canceledException)

        assertEquals(
            listOf("CS101 Intro", "MATH201 Algebra"),
            vm.uiState.value.projection.sections[0].events.map { it.title }
        )
        assertTrue(vm.uiState.value.projection.sections[0].canceledStudyLessons.isEmpty())
        assertEquals(2, widgetPublishes)
        assertEquals(2, rescheduledSnapshots.size)
    }

    @Test
    fun `overrideStudyEvent moves lesson, flags isModified in details, and restoreStudyEvent reverts it`() {
        val today = LocalDate.of(2026, 12, 9) // Wednesday
        val study = FakeStudySource(
            StudySchedule(
                timezone = "Europe/Bucharest",
                semesterStart = "2026-09-14",
                semesterEnd = "2027-02-07",
                lessons = listOf(
                    StudyLesson(weekday = 3, start = "09:00", end = "10:30", title = "CS101 Intro", room = "A-101")
                )
            )
        )
        val repo = ScheduleRepository(study, FakeWorkSource(), InMemorySnapshotStore()) { today }
        var widgetPublishes = 0
        var alarmReschedules = 0
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            widgetPublisher = WidgetPublisher { widgetPublishes++ },
            onLocalScheduleChanged = { alarmReschedules++ },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        val original = vm.uiState.value.projection.sections[0].events.single()
        val ok = vm.overrideStudyEvent(original, newStart = "12:00", newEnd = "13:30", newRoom = "C-303")
        assertTrue(ok)
        assertEquals(1, widgetPublishes)
        assertEquals(1, alarmReschedules)

        val moved = vm.uiState.value.projection.sections[0].events.single()
        assertEquals("${today}T12:00", moved.start)
        assertEquals("${today}T13:30", moved.end)
        assertEquals("C-303", moved.location)
        assertTrue(vm.uiState.value.projection.sections[0].canceledStudyLessons.isEmpty())

        vm.openEventDetails(moved)
        val details = vm.uiState.value.selectedEventDetails as EventDetailsUiState.Study
        assertTrue(details.isModified)

        vm.restoreStudyEvent(moved)
        val restored = vm.uiState.value.projection.sections[0].events.single()
        assertEquals("${today}T09:00", restored.start)
        assertEquals("${today}T10:30", restored.end)
        assertEquals("A-101", restored.location)
        assertEquals(2, widgetPublishes)
        assertEquals(2, alarmReschedules)
    }

    @Test
    fun `toggleStudyHoliday hides study lessons while preserving work events and toggles back cleanly`() {
        val today = LocalDate.of(2026, 12, 9) // Wednesday
        val study = FakeStudySource(
            StudySchedule(
                timezone = "Europe/Bucharest",
                semesterStart = "2026-09-14",
                semesterEnd = "2027-02-07",
                lessons = listOf(
                    StudyLesson(weekday = 3, start = "09:00", end = "10:30", title = "CS101 Intro")
                )
            )
        )
        val store = InMemorySnapshotStore(
            WidgetSnapshot(
                date = today.toString(),
                week = listOf(
                    com.makar1.timetable.data.DayEvents(
                        date = today.toString(),
                        events = listOf(
                            ScheduleEvent(
                                id = "w1",
                                kind = ScheduleEvent.KIND_WORK,
                                title = "Стрижка",
                                start = "${today}T14:00",
                                end = "${today}T15:00"
                            )
                        )
                    )
                )
            )
        )
        val repo = ScheduleRepository(study, FakeWorkSource(), store) { today }
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        vm.toggleStudyHoliday(today.toString())
        assertTrue(vm.uiState.value.projection.sections[0].isStudyHoliday)
        assertEquals(listOf("Стрижка"), vm.uiState.value.projection.sections[0].events.map { it.title })

        vm.toggleStudyHoliday(today.toString())
        assertFalse(vm.uiState.value.projection.sections[0].isStudyHoliday)
        assertEquals(listOf("CS101 Intro", "Стрижка"), vm.uiState.value.projection.sections[0].events.map { it.title })
    }

    @Test
    fun `overrideStudyEvent rejects invalid time input without modifying schedule`() {
        val today = LocalDate.of(2026, 12, 9) // Wednesday
        val study = FakeStudySource(
            StudySchedule(
                timezone = "Europe/Bucharest",
                semesterStart = "2026-09-14",
                semesterEnd = "2027-02-07",
                lessons = listOf(
                    StudyLesson(weekday = 3, start = "09:00", end = "10:30", title = "CS101 Intro", room = "A-101")
                )
            )
        )
        val repo = ScheduleRepository(study, FakeWorkSource(), InMemorySnapshotStore()) { today }
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = FakePreferences(),
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        val original = vm.uiState.value.projection.sections[0].events.single()
        assertFalse(vm.overrideStudyEvent(original, newStart = "bad", newEnd = "11:00", newRoom = "B-202"))
        assertFalse(vm.overrideStudyEvent(original, newStart = "11:00", newEnd = "10:00", newRoom = "B-202"))
        assertTrue(study.schedule.exceptions.isEmpty())
        assertEquals("${today}T09:00", vm.uiState.value.projection.sections[0].events.single().start)
    }

    @Test
    fun `privacy mode masks daily income, card prices, and open work event details and restores without network calls`() {
        val today = LocalDate.of(2026, 12, 9)
        var fetchCalls = 0
        val workEvent = ScheduleEvent(
            id = "w1",
            kind = ScheduleEvent.KIND_WORK,
            title = "Стрижка",
            client = "Иван",
            start = "${today}T14:00",
            end = "${today}T15:00",
            statusCode = 10,
            price = "100"
        )
        val work = FakeWorkSource(loggedIn = true).apply {
            currency = "€"
            fetchHandler = { _, _ ->
                fetchCalls++
                WorkFetchResult.Success(emptyMap())
            }
        }
        val store = InMemorySnapshotStore(
            WidgetSnapshot(
                date = today.toString(),
                week = listOf(
                    com.makar1.timetable.data.DayEvents(
                        date = today.toString(),
                        events = listOf(workEvent)
                    )
                )
            )
        )
        val prefs = FakePreferences(masterSharePercent = 40, privacyModeEnabled = true)
        val repo = ScheduleRepository(FakeStudySource(), work, store) { today }
        val vm = ScheduleViewModel(
            scheduleRepo = repo,
            settings = prefs,
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        // Initial state honors persisted privacyModeEnabled = true
        assertTrue(vm.uiState.value.privacyModeEnabled)
        assertEquals("1 запись · +••• €", vm.uiState.value.projection.sections[0].countText)
        assertEquals("••• €", vm.uiState.value.projection.workCardPriceText(workEvent))

        // Work event details sheet masks clientPriceText and masterShareText
        vm.openEventDetails(workEvent)
        val maskedDetails = vm.uiState.value.selectedEventDetails as EventDetailsUiState.Work
        assertEquals("••• €", maskedDetails.clientPriceText)
        assertEquals("••• €", maskedDetails.masterShareText)

        // Toggling off restores real values everywhere (including open details sheet) with zero network calls
        vm.togglePrivacyMode()
        assertFalse(prefs.privacyModeEnabled)
        assertFalse(vm.uiState.value.privacyModeEnabled)
        assertEquals("1 запись · +40 €", vm.uiState.value.projection.sections[0].countText)
        assertEquals("100", vm.uiState.value.projection.workCardPriceText(workEvent))
        val visibleDetails = vm.uiState.value.selectedEventDetails as EventDetailsUiState.Work
        assertEquals("100 €", visibleDetails.clientPriceText)
        assertEquals("40 €", visibleDetails.masterShareText)
        assertEquals(0, fetchCalls)

        // Direct setPrivacyMode re-masks open details sheet and projection without network calls
        vm.setPrivacyMode(true)
        assertTrue(prefs.privacyModeEnabled)
        assertTrue(vm.uiState.value.privacyModeEnabled)
        assertEquals("1 запись · +••• €", vm.uiState.value.projection.sections[0].countText)
        val reMaskedDetails = vm.uiState.value.selectedEventDetails as EventDetailsUiState.Work
        assertEquals("••• €", reMaskedDetails.clientPriceText)
        assertEquals("••• €", reMaskedDetails.masterShareText)
        assertEquals(0, fetchCalls)

        // External pref toggle (e.g. from Income tab) syncs via reload() without network calls
        prefs.privacyModeEnabled = false
        vm.reload()
        assertFalse(vm.uiState.value.privacyModeEnabled)
        assertEquals("1 запись · +40 €", vm.uiState.value.projection.sections[0].countText)
        assertEquals("40 €", (vm.uiState.value.selectedEventDetails as EventDetailsUiState.Work).masterShareText)
        assertEquals(0, fetchCalls)
    }
}
