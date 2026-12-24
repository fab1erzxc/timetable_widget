package com.makar1.timetable.ui.income

import com.makar1.timetable.data.InMemoryIncomeHistoryStore
import com.makar1.timetable.data.IncomeCalculator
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
        override var masterSharePercent: Int = 40
    ) : IncomePreferences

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
        val dec10 = LocalDate.of(2026, 12, 10)
        val now = LocalDateTime.of(2026, 12, 10, 14, 0)
        val work = FakeWorkSource(loggedIn = true).apply {
            currency = "€"
            fetchHandler = { from, _ ->
                when (from) {
                    LocalDate.of(2026, 12, 1) -> WorkFetchResult.Success(
                        mapOf(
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
                    )
                    LocalDate.of(2026, 11, 16) -> WorkFetchResult.Success(
                        mapOf(
                            LocalDate.of(2026, 11, 20) to listOf(
                                workEvent("6", LocalDate.of(2026, 11, 20), "10:00", "11:00", "25", status = 20)
                            )
                        )
                    )
                    else -> WorkFetchResult.Success(emptyMap())
                }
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

        // Initial load for 1-15 Dec 2026
        vm.refreshIfNeeded()
        assertEquals(listOf(LocalDate.of(2026, 12, 1) to LocalDate.of(2026, 12, 15)), work.requestedRanges)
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

        // Switch to MONTH -> fetches 1-31 Dec 2026
        vm.selectMode(IncomePeriodMode.MONTH)
        assertEquals(LocalDate.of(2026, 12, 1) to LocalDate.of(2026, 12, 31), work.requestedRanges.last())
        assertEquals(5200L, vm.uiState.value.summary!!.forecastCents) // (50 + 80) * 40%

        // Switch back to HALF_MONTH -> navigates previous to 16-30 Nov 2026
        vm.selectMode(IncomePeriodMode.HALF_MONTH)
        vm.previousPeriod()
        assertEquals(LocalDate.of(2026, 11, 16) to LocalDate.of(2026, 11, 30), work.requestedRanges.last())
        assertEquals(1000L, vm.uiState.value.summary!!.actualCents) // 25 * 40%

        // Navigate back to 1-15 Dec while offline -> serves cached entries + surfaces offline error
        work.fetchHandler = { _, _ -> WorkFetchResult.Failure("Sonline: нет сети") }
        vm.nextPeriod()
        assertTrue(vm.uiState.value.isFromCache)
        assertEquals("Sonline: нет сети", vm.uiState.value.errorMessage)
        assertEquals(4000L, vm.uiState.value.summary!!.actualCents)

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

        // Account/place reset clears cached history
        vm.onAccountOrPlaceChanged()
        assertEquals(emptyMap<String, List<ScheduleEvent>>(), history.load().days)
        assertNull(vm.uiState.value.errorMessage)
    }
}
