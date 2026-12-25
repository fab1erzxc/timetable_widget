package com.makar1.timetable.ui.schedule

import com.makar1.timetable.EventFilter
import com.makar1.timetable.data.FinalSyncResult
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
        override var masterSharePercent: Int = 40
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
}
