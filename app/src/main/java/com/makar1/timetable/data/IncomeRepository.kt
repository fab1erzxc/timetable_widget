package com.makar1.timetable.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate

@Serializable
data class IncomeHistoryCache(
    val currencySymbol: String = IncomeCalculator.DEFAULT_CURRENCY_SYMBOL,
    val days: Map<String, List<ScheduleEvent>> = emptyMap(),
    val updatedAt: Long = 0L
)

interface IncomeHistoryStore {
    fun load(): IncomeHistoryCache
    fun save(cache: IncomeHistoryCache)
    fun clear()
}

class InMemoryIncomeHistoryStore(
    private var cache: IncomeHistoryCache = IncomeHistoryCache()
) : IncomeHistoryStore {
    override fun load(): IncomeHistoryCache = cache
    override fun save(cache: IncomeHistoryCache) { this.cache = cache }
    override fun clear() { cache = IncomeHistoryCache() }
}

class FileIncomeHistoryStore(context: Context) : IncomeHistoryStore {
    private val file = File(context.applicationContext.filesDir, FILE_NAME)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun load(): IncomeHistoryCache {
        if (!file.exists()) return IncomeHistoryCache()
        return runCatching {
            json.decodeFromString(IncomeHistoryCache.serializer(), file.readText())
        }.getOrElse { IncomeHistoryCache() }
    }

    override fun save(cache: IncomeHistoryCache) {
        file.writeText(json.encodeToString(IncomeHistoryCache.serializer(), cache))
    }

    override fun clear() {
        if (file.exists()) {
            file.delete()
        }
    }

    private companion object {
        const val FILE_NAME = "income_history.json"
    }
}

data class IncomePeriodData(
    val events: List<ScheduleEvent>,
    val currencySymbol: String,
    val updatedAt: Long,
    val fromCache: Boolean,
    val errorMessage: String?
)

/**
 * Fetches work history for a chosen [IncomePeriod] on demand and maintains a local JSON
 * cache (`income_history.json`) for offline viewing without changing the widget's 7-day window.
 */
class IncomeRepository(
    private val workSource: WorkSource,
    private val historyStore: IncomeHistoryStore,
    private val clockMillis: () -> Long = { System.currentTimeMillis() }
) {

    constructor(context: Context) : this(
        workSource = SonlineWorkSource(context.applicationContext),
        historyStore = FileIncomeHistoryStore(context.applicationContext)
    )

    fun isLoggedIn(): Boolean = workSource.isLoggedIn()

    fun readCachedPeriod(period: IncomePeriod): IncomePeriodData {
        val cache = historyStore.load()
        val currency = resolveCurrency(cache)
        return IncomePeriodData(
            events = collectPeriodEvents(cache.days, period),
            currencySymbol = currency,
            updatedAt = cache.updatedAt,
            fromCache = true,
            errorMessage = null
        )
    }

    suspend fun refreshPeriod(period: IncomePeriod): IncomePeriodData {
        if (!workSource.isLoggedIn()) {
            return IncomePeriodData(
                events = emptyList(),
                currencySymbol = IncomeCalculator.DEFAULT_CURRENCY_SYMBOL,
                updatedAt = 0L,
                fromCache = true,
                errorMessage = null
            )
        }

        return when (val result = workSource.fetchRange(period.from, period.to)) {
            is WorkFetchResult.Success -> {
                val previous = historyStore.load()
                val updatedDays = LinkedHashMap(previous.days)
                for (day in period.days()) {
                    val key = day.toString()
                    val dayEvents = result.byDay[day].orEmpty()
                    if (dayEvents.isEmpty()) {
                        updatedDays.remove(key)
                    } else {
                        updatedDays[key] = dayEvents
                    }
                }

                val currency = workSource.currencySymbol()
                    .ifBlank { previous.currencySymbol }
                    .ifBlank { IncomeCalculator.DEFAULT_CURRENCY_SYMBOL }
                val updatedAt = clockMillis()
                historyStore.save(
                    IncomeHistoryCache(
                        currencySymbol = currency,
                        days = updatedDays,
                        updatedAt = updatedAt
                    )
                )
                IncomePeriodData(
                    events = collectPeriodEvents(updatedDays, period),
                    currencySymbol = currency,
                    updatedAt = updatedAt,
                    fromCache = false,
                    errorMessage = null
                )
            }
            is WorkFetchResult.Failure -> {
                val cache = historyStore.load()
                IncomePeriodData(
                    events = collectPeriodEvents(cache.days, period),
                    currencySymbol = resolveCurrency(cache),
                    updatedAt = cache.updatedAt,
                    fromCache = true,
                    errorMessage = result.message
                )
            }
        }
    }

    fun clearCache() {
        historyStore.clear()
    }

    private fun resolveCurrency(cache: IncomeHistoryCache): String =
        workSource.currencySymbol()
            .takeIf { it.isNotBlank() && it != IncomeCalculator.DEFAULT_CURRENCY_SYMBOL }
            ?: cache.currencySymbol.ifBlank { IncomeCalculator.DEFAULT_CURRENCY_SYMBOL }

    private fun collectPeriodEvents(
        days: Map<String, List<ScheduleEvent>>,
        period: IncomePeriod
    ): List<ScheduleEvent> = buildList {
        for (day in period.days()) {
            days[day.toString()]?.let { addAll(it) }
        }
    }
}
