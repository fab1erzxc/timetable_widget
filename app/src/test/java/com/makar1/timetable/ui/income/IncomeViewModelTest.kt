package com.makar1.timetable.ui.income

import com.makar1.timetable.data.FetchedDateRange
import com.makar1.timetable.data.InMemoryIncomeHistoryStore
import com.makar1.timetable.data.IncomeCalculator
import com.makar1.timetable.data.IncomeHistoryCache
import com.makar1.timetable.data.IncomePeriodDelta
import com.makar1.timetable.data.IncomePeriodMode
import com.makar1.timetable.data.IncomePreferences
import com.makar1.timetable.data.IncomeRepository
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.SonlineLoginResult
import com.makar1.timetable.data.SonlinePlace
import com.makar1.timetable.data.SonlineUser
import com.makar1.timetable.data.WorkFetchResult
import com.makar1.timetable.data.WorkSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class IncomeViewModelTest {

    private class FakeWorkSource(var loggedIn: Boolean = false) : WorkSource {
        var currency: String = "€"
        val requestedRanges = mutableListOf<Pair<LocalDate, LocalDate>>()
        var fetchHandler: suspend (LocalDate, LocalDate) -> WorkFetchResult = { _, _ ->
            WorkFetchResult.Success(emptyMap())
        }

        override suspend fun login(login: String, password: String): SonlineLoginResult =
            SonlineLoginResult(SonlineUser(1L, login, "Master", "tok", 42L, true), false)

        override fun logout() { loggedIn = false }
        override fun isLoggedIn(): Boolean = loggedIn
        override fun currentLogin(): String = "master"
        override fun places(): List<SonlinePlace> = emptyList()
        override suspend fun loadPlaces(): List<SonlinePlace> = emptyList()
        override fun selectPlace(id: Long, title: String) {}
        override fun currentPlaceId(): Long = 10L
        override fun currencySymbol(): String = currency
        override suspend fun fetchRange(from: LocalDate, to: LocalDate): WorkFetchResult {
            requestedRanges += from to to
            return fetchHandler(from, to)
        }
    }

    private class FakeIncomePrefs(
        override var masterSharePercent: Int = 40,
        override var privacyModeEnabled: Boolean = false
    ) : IncomePreferences

    private val testJson = Json { ignoreUnknownKeys = true }

    private fun testScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private fun workEvent(
        id: String,
        date: LocalDate,
        startHm: String,
        endHm: String,
        price: String?,
        status: Int = 10
    ): ScheduleEvent = ScheduleEvent(
        id = id,
        kind = ScheduleEvent.KIND_WORK,
        title = "Стрижка",
        client = "Клиент $id",
        start = "${date}T$startHm",
        end = "${date}T$endHm",
        statusCode = status,
        price = price
    )

    @Test
    fun `when not logged in refresh does not hit WorkSource`() = runBlocking {
        val work = FakeWorkSource(loggedIn = false)
        val history = InMemoryIncomeHistoryStore()
        val prefs = FakeIncomePrefs()
        val vm = IncomeViewModel(
            repository = IncomeRepository(work, history, clockMillis = { 1_700_000_000_000L }),
            prefs = prefs,
            nowProvider = { LocalDateTime.of(2026, 12, 10, 14, 0) },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        assertFalse(vm.uiState.value.isLoggedIn)
        vm.refreshIfNeeded()
        vm.refresh()
        assertTrue(work.requestedRanges.isEmpty())
    }

    @Test
    fun `fetches period, supports navigation and mode switch, falls back to cache offline, and recalculates on share change`() = runBlocking {
        val now = LocalDateTime.of(2026, 12, 10, 14, 0)
        val allByDay = mapOf(
            LocalDate.of(2026, 11, 20) to listOf(
                workEvent("6", LocalDate.of(2026, 11, 20), "10:00", "11:00", "25", status = 20)
            ),
            LocalDate.of(2026, 12, 5) to listOf(
                workEvent("1", LocalDate.of(2026, 12, 5), "10:00", "11:00", "100", status = 20),
                workEvent("2", LocalDate.of(2026, 12, 5), "12:00", "13:00", "0.00", status = 10),
                workEvent("3", LocalDate.of(2026, 12, 5), "14:00", "15:00", "50", status = 25)
            ),
            LocalDate.of(2026, 12, 12) to listOf(
                workEvent("4", LocalDate.of(2026, 12, 12), "10:00", "11:00", "50", status = 10)
            ),
            LocalDate.of(2026, 12, 20) to listOf(
                workEvent("5", LocalDate.of(2026, 12, 20), "10:00", "11:00", "80", status = 10)
            )
        )
        val work = FakeWorkSource(loggedIn = true).apply {
            currency = "€"
            fetchHandler = { from, to ->
                WorkFetchResult.Success(
                    allByDay.filterKeys { !it.isBefore(from) && !it.isAfter(to) }
                )
            }
        }
        val history = InMemoryIncomeHistoryStore()
        val prefs = FakeIncomePrefs(masterSharePercent = 40)

        val vm = IncomeViewModel(
            repository = IncomeRepository(work, history, clockMillis = { 1_700_000_000_000L }),
            prefs = prefs,
            nowProvider = { now },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        // Initial load for 1-15 Dec 2026 -> extends fetch to include uncovered previous period 16-30 Nov 2026
        vm.refreshIfNeeded()
        assertEquals(listOf(LocalDate.of(2026, 11, 16) to LocalDate.of(2026, 12, 15)), work.requestedRanges)
        val firstSummary = vm.uiState.value.summary
        assertNotNull(firstSummary)
        assertEquals(4000L, firstSummary!!.actualCents)   // 100 * 40%
        assertEquals(2000L, firstSummary.forecastCents)   // 50 * 40%
        assertEquals(2, firstSummary.totalCount)
        assertEquals(2, firstSummary.dayGroups.size)
        assertEquals(LocalDate.of(2026, 12, 5), firstSummary.dayGroups[0].date)
        assertEquals(4000L, firstSummary.dayGroups[0].totalCents)
        assertEquals(LocalDate.of(2026, 12, 12), firstSummary.dayGroups[1].date)
        assertEquals(2000L, firstSummary.dayGroups[1].totalCents)
        assertEquals(120L, firstSummary.totalDurationMinutes)
        assertEquals(3000L, firstSummary.hourlyRateCents) // 60 € / 2 h = 30 €/ч
        assertEquals(3000L, firstSummary.averageMasterShareCents) // 60 € / 2 = 30 €
        // Delta vs 16-30 Nov (10 €): 60 € vs 10 € = +500% (with forecast)
        assertEquals(
            IncomePeriodDelta(500, "16–30 ноя", includesForecast = true),
            vm.uiState.value.delta
        )

        // Switch to MONTH -> prev (1-30 Nov) not fully covered yet, so fetches 1 Nov - 31 Dec 2026
        vm.selectMode(IncomePeriodMode.MONTH)
        assertEquals(LocalDate.of(2026, 11, 1) to LocalDate.of(2026, 12, 31), work.requestedRanges.last())
        assertEquals(5200L, vm.uiState.value.summary!!.forecastCents) // (50 + 80) * 40%
        // Delta vs Nov 2026 (10 €): 92 € vs 10 € = +820% (with forecast)
        assertEquals(
            IncomePeriodDelta(820, "ноябрю", includesForecast = true),
            vm.uiState.value.delta
        )

        // Switch back to HALF_MONTH (1-15 Dec) -> prev (16-30 Nov) is already covered AND closed, so only 1-15 Dec fetched
        vm.selectMode(IncomePeriodMode.HALF_MONTH)
        assertEquals(LocalDate.of(2026, 12, 1) to LocalDate.of(2026, 12, 15), work.requestedRanges.last())

        // Navigate previous to 16-30 Nov 2026 -> prev (1-15 Nov) is already covered AND closed, so only 16-30 Nov fetched
        vm.previousPeriod()
        assertEquals(LocalDate.of(2026, 11, 16) to LocalDate.of(2026, 11, 30), work.requestedRanges.last())
        assertEquals(1000L, vm.uiState.value.summary!!.actualCents) // 25 * 40%
        // 1-15 Nov was fetched and empty (0 €) -> delta must be null
        assertNull(vm.uiState.value.delta)

        // Navigate back to 1-15 Dec while offline -> serves cached entries + delta from cache + surfaces offline error
        work.fetchHandler = { _, _ -> WorkFetchResult.Failure("Sonline: нет сети") }
        vm.nextPeriod()
        assertTrue(vm.uiState.value.isFromCache)
        assertEquals("Sonline: нет сети", vm.uiState.value.errorMessage)
        assertEquals(4000L, vm.uiState.value.summary!!.actualCents)
        assertEquals(
            IncomePeriodDelta(500, "16–30 ноя", includesForecast = true),
            vm.uiState.value.delta
        )

        // Changing share % and calling reload() recalculates immediately without new network calls
        val callsBeforeReload = work.requestedRanges.size
        prefs.masterSharePercent = 50
        vm.reload()
        assertEquals(callsBeforeReload, work.requestedRanges.size)
        val reloadedSummary = vm.uiState.value.summary!!
        assertEquals(5000L, reloadedSummary.actualCents)
        assertEquals(3750L, reloadedSummary.hourlyRateCents) // 75 € / 2 h = 37.50 €/ч
        assertEquals(3750L, reloadedSummary.averageMasterShareCents)
        assertEquals(5000L, reloadedSummary.dayGroups[0].totalCents)
        assertEquals(
            IncomePeriodDelta(500, "16–30 ноя", includesForecast = true),
            vm.uiState.value.delta
        )

        // Account/place reset clears cached history including fetchedRanges and delta
        vm.onAccountOrPlaceChanged()
        assertEquals(emptyMap<String, List<ScheduleEvent>>(), history.load().days)
        assertEquals(emptyList<FetchedDateRange>(), history.load().fetchedRanges)
        assertNull(vm.uiState.value.delta)
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun `legacy cache without fetchedRanges hides delta until fetched and re-fetches open previous period`() = runBlocking {
        // Deserialize legacy JSON without fetchedRanges field
        val legacyJson = """{"currencySymbol":"€","days":{"2026-12-05":[{"id":"1","kind":"work","title":"Стрижка","start":"2026-12-05T10:00","end":"2026-12-05T11:00","statusCode":20,"price":"100"}]},"updatedAt":1000}"""
        val decoded = testJson.decodeFromString(IncomeHistoryCache.serializer(), legacyJson)
        assertEquals(emptyList<FetchedDateRange>(), decoded.fetchedRanges)

        val now = LocalDateTime.of(2026, 12, 10, 14, 0)
        val history = InMemoryIncomeHistoryStore(decoded)
        val work = FakeWorkSource(loggedIn = true).apply {
            fetchHandler = { from, to ->
                val map = mapOf(
                    LocalDate.of(2026, 11, 20) to listOf(
                        workEvent("p1", LocalDate.of(2026, 11, 20), "10:00", "11:00", "100", status = 20)
                    ),
                    LocalDate.of(2026, 12, 5) to listOf(
                        workEvent("c1", LocalDate.of(2026, 12, 5), "10:00", "11:00", "120", status = 20)
                    ),
                    LocalDate.of(2026, 12, 20) to listOf(
                        workEvent("f1", LocalDate.of(2026, 12, 20), "10:00", "11:00", "150", status = 10)
                    )
                )
                WorkFetchResult.Success(map.filterKeys { !it.isBefore(from) && !it.isAfter(to) })
            }
        }
        val vm = IncomeViewModel(
            repository = IncomeRepository(work, history, clockMillis = { 2_000L }),
            prefs = FakeIncomePrefs(masterSharePercent = 40),
            nowProvider = { now },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        // Before refresh: previous period is not in fetchedRanges -> delta is null
        assertNull(vm.uiState.value.delta)

        // Refresh 1-15 Dec -> fetches 16 Nov..15 Dec, delta = +20% (48 € vs 40 €)
        vm.refresh()
        assertEquals(
            IncomePeriodDelta(20, "16–30 ноя", includesForecast = true),
            vm.uiState.value.delta
        )

        // Navigate to next period 16-31 Dec: its previous period (1-15 Dec) IS covered,
        // but NOT closed (Dec 15 >= today Dec 10), so refresh must re-fetch 1 Dec..31 Dec!
        vm.nextPeriod()
        assertEquals(LocalDate.of(2026, 12, 1) to LocalDate.of(2026, 12, 31), work.requestedRanges.last())
        // 60 € vs 48 € = +25% (with forecast)
        assertEquals(
            IncomePeriodDelta(25, "1–15 дек", includesForecast = true),
            vm.uiState.value.delta
        )
    }

    @Test
    fun `completed period compares actuals without forecast tag`() = runBlocking {
        val now = LocalDateTime.of(2026, 12, 20, 14, 0)
        val history = InMemoryIncomeHistoryStore()
        val work = FakeWorkSource(loggedIn = true).apply {
            fetchHandler = { from, to ->
                val map = mapOf(
                    LocalDate.of(2026, 11, 20) to listOf(
                        workEvent("p1", LocalDate.of(2026, 11, 20), "10:00", "11:00", "100", status = 20)
                    ),
                    LocalDate.of(2026, 12, 5) to listOf(
                        workEvent("c1", LocalDate.of(2026, 12, 5), "10:00", "11:00", "90", status = 20)
                    )
                )
                WorkFetchResult.Success(map.filterKeys { !it.isBefore(from) && !it.isAfter(to) })
            }
        }
        val vm = IncomeViewModel(
            repository = IncomeRepository(work, history, clockMillis = { 2_000L }),
            prefs = FakeIncomePrefs(masterSharePercent = 40),
            nowProvider = { now },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        // Initial period is 16-31 Dec; navigate previous to completed 1-15 Dec
        vm.previousPeriod()
        assertEquals(
            IncomePeriodDelta(-10, "16–30 ноя", includesForecast = false),
            vm.uiState.value.delta
        )
    }

    @Test
    fun `privacy mode persists in prefs, masks all monetary fields, and restores real amounts without network calls`() = runBlocking {
        val now = LocalDateTime.of(2026, 12, 10, 14, 0)
        val work = FakeWorkSource(loggedIn = true).apply {
            currency = "€"
            fetchHandler = { from, to ->
                val map = mapOf(
                    LocalDate.of(2026, 12, 5) to listOf(
                        workEvent("1", LocalDate.of(2026, 12, 5), "10:00", "11:00", "100", status = 20)
                    ),
                    LocalDate.of(2026, 12, 12) to listOf(
                        workEvent("2", LocalDate.of(2026, 12, 12), "10:00", "11:00", "50", status = 10)
                    )
                )
                WorkFetchResult.Success(map.filterKeys { !it.isBefore(from) && !it.isAfter(to) })
            }
        }
        val prefs = FakeIncomePrefs(masterSharePercent = 40, privacyModeEnabled = true)
        val vm = IncomeViewModel(
            repository = IncomeRepository(work, InMemoryIncomeHistoryStore(), clockMillis = { 2_000L }),
            prefs = prefs,
            nowProvider = { now },
            coroutineScope = testScope(),
            ioDispatcher = Dispatchers.Unconfined
        )

        // Initial state honors persisted privacyModeEnabled = true
        assertTrue(vm.uiState.value.privacyModeEnabled)
        vm.refresh()
        val callsAfterRefresh = work.requestedRanges.size

        val maskedState = vm.uiState.value
        val summary = maskedState.summary!!
        assertTrue(maskedState.privacyModeEnabled)
        assertEquals("••• €", maskedState.formatTotal())
        assertEquals("••• €", maskedState.formatTotalGross())
        assertEquals("••• €", maskedState.formatActual())
        assertEquals("••• €", maskedState.formatForecast())
        assertEquals("2 записи · 2 ч · ••• €/ч · ср. ••• €", maskedState.formatMetricsLine())
        assertEquals("1 запись · +••• €", maskedState.formatDayGroupSubtotal(summary.dayGroups[0]))
        assertEquals("+••• €", maskedState.formatEntryMasterShare(summary.items[0]))
        assertEquals("от ••• €", maskedState.formatEntryClientPrice(summary.items[0]))

        // Toggling off restores real amounts without any network calls
        vm.togglePrivacyMode()
        assertFalse(prefs.privacyModeEnabled)
        assertEquals(callsAfterRefresh, work.requestedRanges.size)

        val visibleState = vm.uiState.value
        assertFalse(visibleState.privacyModeEnabled)
        assertEquals("60 €", visibleState.formatTotal())
        assertEquals("150 €", visibleState.formatTotalGross())
        assertEquals("40 €", visibleState.formatActual())
        assertEquals("20 €", visibleState.formatForecast())
        assertEquals("2 записи · 2 ч · 30 €/ч · ср. 30 €", visibleState.formatMetricsLine())
        assertEquals("1 запись · +40 €", visibleState.formatDayGroupSubtotal(summary.dayGroups[0]))
        assertEquals("+40 €", visibleState.formatEntryMasterShare(summary.items[0]))
        assertEquals("от 100 €", visibleState.formatEntryClientPrice(summary.items[0]))

        // External preference change (e.g. from Schedule tab) syncs on reload() without network calls
        prefs.privacyModeEnabled = true
        vm.reload()
        assertTrue(vm.uiState.value.privacyModeEnabled)
        assertEquals("••• €", vm.uiState.value.formatTotal())
        assertEquals(callsAfterRefresh, work.requestedRanges.size)

        // Direct setPrivacyMode updates state and prefs without network calls
        vm.setPrivacyMode(false)
        assertFalse(prefs.privacyModeEnabled)
        assertFalse(vm.uiState.value.privacyModeEnabled)
        assertEquals("60 €", vm.uiState.value.formatTotal())
        assertEquals(callsAfterRefresh, work.requestedRanges.size)
    }
}
