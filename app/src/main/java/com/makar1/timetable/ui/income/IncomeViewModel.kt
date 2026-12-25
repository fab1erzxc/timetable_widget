package com.makar1.timetable.ui.income

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.IncomeCalculator
import com.makar1.timetable.data.IncomeDayGroup
import com.makar1.timetable.data.IncomeEntry
import com.makar1.timetable.data.IncomePeriod
import com.makar1.timetable.data.IncomePeriodData
import com.makar1.timetable.data.IncomePeriodDelta
import com.makar1.timetable.data.IncomePeriodMode
import com.makar1.timetable.data.IncomePreferences
import com.makar1.timetable.data.IncomeRepository
import com.makar1.timetable.data.IncomeSummary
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
import java.time.LocalDateTime

data class IncomeUiState(
    val isLoggedIn: Boolean = false,
    val mode: IncomePeriodMode = IncomePeriodMode.HALF_MONTH,
    val period: IncomePeriod,
    val sharePercent: Int = IncomeCalculator.DEFAULT_SHARE_PERCENT,
    val privacyModeEnabled: Boolean = false,
    val isLoading: Boolean = false,
    val summary: IncomeSummary? = null,
    val delta: IncomePeriodDelta? = null,
    val updatedAt: Long = 0L,
    val isFromCache: Boolean = false,
    val errorMessage: String? = null
) {
    private val currencySymbol: String
        get() = summary?.currencySymbol ?: IncomeCalculator.DEFAULT_CURRENCY_SYMBOL

    fun formatTotal(): String =
        IncomeCalculator.formatMoney(summary?.totalCents ?: 0L, currencySymbol, masked = privacyModeEnabled)

    fun formatTotalGross(): String =
        IncomeCalculator.formatMoney(summary?.totalGrossCents ?: 0L, currencySymbol, masked = privacyModeEnabled)

    fun formatActual(): String =
        IncomeCalculator.formatMoney(summary?.actualCents ?: 0L, currencySymbol, masked = privacyModeEnabled)

    fun formatForecast(): String =
        IncomeCalculator.formatMoney(summary?.forecastCents ?: 0L, currencySymbol, masked = privacyModeEnabled)

    fun formatMetricsLine(): String? =
        summary?.let { IncomeCalculator.formatMetricsLine(it, masked = privacyModeEnabled) }

    fun formatDayGroupSubtotal(group: IncomeDayGroup): String =
        IncomeCalculator.formatDayGroupSubtotal(group, currencySymbol, masked = privacyModeEnabled)

    fun formatEntryMasterShare(entry: IncomeEntry): String =
        "+${IncomeCalculator.formatMoney(entry.masterShareCents, currencySymbol, masked = privacyModeEnabled)}"

    fun formatEntryClientPrice(entry: IncomeEntry): String =
        "от ${IncomeCalculator.formatMoney(entry.clientPriceCents, currencySymbol, masked = privacyModeEnabled)}"
}

/**
 * Holds UI state, period navigation, and on-demand loading/caching for the Income tab.
 */
class IncomeViewModel(
    private val repository: IncomeRepository,
    private val prefs: IncomePreferences,
    private val nowProvider: () -> LocalDateTime = { LocalDateTime.now() },
    private val coroutineScope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val scope: CoroutineScope
        get() = coroutineScope ?: viewModelScope

    private val _uiState = MutableStateFlow(buildInitialState())
    val uiState: StateFlow<IncomeUiState> = _uiState.asStateFlow()

    private var refreshJob: Job? = null
    private var refreshToken = 0L
    private var lastSyncedPeriod: IncomePeriod? = null
    private var lastPeriodData: IncomePeriodData? = null

    fun selectMode(mode: IncomePeriodMode) {
        val current = _uiState.value
        if (current.mode == mode) return
        val nextPeriod = current.period.switchMode(mode, today = nowProvider().toLocalDate())
        switchPeriod(nextPeriod)
    }

    fun previousPeriod() {
        switchPeriod(_uiState.value.period.previous())
    }

    fun nextPeriod() {
        switchPeriod(_uiState.value.period.next())
    }

    fun togglePrivacyMode() {
        setPrivacyMode(!_uiState.value.privacyModeEnabled)
    }

    fun setPrivacyMode(enabled: Boolean) {
        prefs.privacyModeEnabled = enabled
        _uiState.update { current ->
            if (current.privacyModeEnabled == enabled) current
            else current.copy(privacyModeEnabled = enabled)
        }
    }

    fun refreshIfNeeded() {
        val state = _uiState.value
        if (!state.isLoggedIn || state.isLoading) return
        if (lastSyncedPeriod != state.period) {
            refresh()
        }
    }

    fun refresh() {
        val loggedIn = repository.isLoggedIn()
        val state = _uiState.value
        if (!loggedIn) {
            _uiState.update {
                it.copy(
                    isLoggedIn = false,
                    isLoading = false,
                    summary = null,
                    delta = null,
                    errorMessage = null
                )
            }
            return
        }

        val targetPeriod = state.period
        val token = ++refreshToken
        refreshJob?.cancel()
        _uiState.update {
            it.copy(
                isLoggedIn = true,
                isLoading = true,
                errorMessage = null
            )
        }

        refreshJob = scope.launch {
            try {
                val today = nowProvider().toLocalDate()
                val data = withContext(ioDispatcher) {
                    repository.refreshPeriod(targetPeriod, today = today)
                }
                if (token != refreshToken) return@launch
                if (!data.fromCache) {
                    lastSyncedPeriod = targetPeriod
                }
                lastPeriodData = data
                val calculated = calculateSummary(targetPeriod, data)
                _uiState.update {
                    it.copy(
                        isLoggedIn = true,
                        sharePercent = calculated.sharePercent,
                        isLoading = false,
                        summary = calculated.summary,
                        delta = calculated.delta,
                        updatedAt = data.updatedAt,
                        isFromCache = data.fromCache,
                        errorMessage = data.errorMessage
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token != refreshToken) return@launch
                val cached = repository.readCachedPeriod(targetPeriod)
                lastPeriodData = cached
                val calculated = calculateSummary(targetPeriod, cached)
                _uiState.update {
                    it.copy(
                        isLoggedIn = true,
                        sharePercent = calculated.sharePercent,
                        isLoading = false,
                        summary = calculated.summary,
                        delta = calculated.delta,
                        updatedAt = cached.updatedAt,
                        isFromCache = true,
                        errorMessage = e.message ?: "Не удалось загрузить доход"
                    )
                }
            }
        }
    }

    fun reload() {
        val loggedIn = repository.isLoggedIn()
        val share = IncomeCalculator.clampSharePercent(prefs.masterSharePercent)
        val privacyMode = prefs.privacyModeEnabled
        if (!loggedIn) {
            refreshToken++
            refreshJob?.cancel()
            lastSyncedPeriod = null
            lastPeriodData = null
            _uiState.update {
                it.copy(
                    isLoggedIn = false,
                    sharePercent = share,
                    privacyModeEnabled = privacyMode,
                    isLoading = false,
                    summary = null,
                    delta = null,
                    updatedAt = 0L,
                    isFromCache = false,
                    errorMessage = null
                )
            }
            return
        }

        val current = _uiState.value
        val data = lastPeriodData ?: repository.readCachedPeriod(current.period)
        lastPeriodData = data
        val calculated = calculateSummary(current.period, data)
        _uiState.update {
            it.copy(
                isLoggedIn = true,
                sharePercent = calculated.sharePercent,
                privacyModeEnabled = privacyMode,
                summary = calculated.summary,
                delta = calculated.delta,
                updatedAt = data.updatedAt,
                isFromCache = data.fromCache
            )
        }
    }

    fun onAccountOrPlaceChanged() {
        refreshToken++
        refreshJob?.cancel()
        repository.clearCache()
        lastSyncedPeriod = null
        lastPeriodData = null
        val loggedIn = repository.isLoggedIn()
        val share = IncomeCalculator.clampSharePercent(prefs.masterSharePercent)
        val period = _uiState.value.period
        val summary = if (loggedIn) {
            IncomeCalculator.calculate(
                events = emptyList(),
                period = period,
                sharePercent = share,
                now = nowProvider(),
                currencySymbol = IncomeCalculator.DEFAULT_CURRENCY_SYMBOL
            )
        } else {
            null
        }
        _uiState.update {
            it.copy(
                isLoggedIn = loggedIn,
                sharePercent = share,
                isLoading = false,
                summary = summary,
                delta = null,
                updatedAt = 0L,
                isFromCache = false,
                errorMessage = null
            )
        }
    }

    private fun switchPeriod(newPeriod: IncomePeriod) {
        val loggedIn = repository.isLoggedIn()
        val share = IncomeCalculator.clampSharePercent(prefs.masterSharePercent)
        val cached = if (loggedIn) repository.readCachedPeriod(newPeriod) else null
        lastPeriodData = cached
        val calculated = cached?.let { calculateSummary(newPeriod, it) }
        _uiState.update {
            it.copy(
                mode = newPeriod.mode,
                period = newPeriod,
                sharePercent = share,
                summary = calculated?.summary,
                delta = calculated?.delta,
                updatedAt = cached?.updatedAt ?: 0L,
                isFromCache = cached != null,
                errorMessage = null
            )
        }
        if (loggedIn) {
            refresh()
        }
    }

    private fun buildInitialState(): IncomeUiState {
        val now = nowProvider()
        val mode = IncomePeriodMode.HALF_MONTH
        val period = IncomePeriod.forDate(now.toLocalDate(), mode)
        val share = IncomeCalculator.clampSharePercent(prefs.masterSharePercent)
        val loggedIn = repository.isLoggedIn()
        val cached = if (loggedIn) repository.readCachedPeriod(period) else null
        lastPeriodData = cached
        val calculated = cached?.let { calculateSummary(period, it, now) }
        return IncomeUiState(
            isLoggedIn = loggedIn,
            mode = mode,
            period = period,
            sharePercent = share,
            privacyModeEnabled = prefs.privacyModeEnabled,
            summary = calculated?.summary,
            delta = calculated?.delta,
            updatedAt = cached?.updatedAt ?: 0L,
            isFromCache = cached != null
        )
    }

    private data class CalculatedIncome(
        val sharePercent: Int,
        val summary: IncomeSummary,
        val delta: IncomePeriodDelta?
    )

    private fun calculateSummary(
        period: IncomePeriod,
        data: IncomePeriodData,
        now: LocalDateTime = nowProvider()
    ): CalculatedIncome {
        val share = IncomeCalculator.clampSharePercent(prefs.masterSharePercent)
        val summary = IncomeCalculator.calculate(
            events = data.events,
            period = period,
            sharePercent = share,
            now = now,
            currencySymbol = data.currencySymbol
        )
        val previousSummary = if (data.isPreviousPeriodFetched) {
            IncomeCalculator.calculate(
                events = data.previousPeriodEvents,
                period = period.previous(),
                sharePercent = share,
                now = now,
                currencySymbol = data.currencySymbol
            )
        } else {
            null
        }
        val delta = IncomeCalculator.calculateDelta(
            current = summary,
            previous = previousSummary,
            today = now.toLocalDate()
        )
        return CalculatedIncome(
            sharePercent = share,
            summary = summary,
            delta = delta
        )
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                val app = context.applicationContext
                return IncomeViewModel(
                    repository = IncomeRepository(app),
                    prefs = AppPrefs(app)
                ) as T
            }
        }
    }
}
