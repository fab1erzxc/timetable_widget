package com.makar1.timetable.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate

@Serializable
data class FetchedDateRange(
    val from: String,
    val to: String
) {
    fun fromDate(): LocalDate? = runCatching { LocalDate.parse(from) }.getOrNull()
    fun toDate(): LocalDate? = runCatching { LocalDate.parse(to) }.getOrNull()
}

@Serializable
data class IncomeHistoryCache(
    val currencySymbol: String = IncomeCalculator.DEFAULT_CURRENCY_SYMBOL,
    val days: Map<String, List<ScheduleEvent>> = emptyMap(),
    val updatedAt: Long = 0L,
    val fetchedRanges: List<FetchedDateRange> = emptyList()
) {
    fun isRangeCovered(from: LocalDate, to: LocalDate): Boolean {
        if (to.isBefore(from) || fetchedRanges.isEmpty()) return false
        return mergeDateRanges(fetchedRanges).any { (rFrom, rTo) ->
            !rFrom.isAfter(from) && !rTo.isBefore(to)
        }
    }

    companion object {
        fun mergeFetchedRanges(
            existing: List<FetchedDateRange>,
            newFrom: LocalDate,
            newTo: LocalDate
        ): List<FetchedDateRange> {
            val combined = existing + FetchedDateRange(newFrom.toString(), newTo.toString())
            return mergeDateRanges(combined).map { (from, to) ->
                FetchedDateRange(from.toString(), to.toString())
            }
        }

        private fun mergeDateRanges(ranges: List<FetchedDateRange>): List<Pair<LocalDate, LocalDate>> {
            val valid = ranges.mapNotNull { range ->
                val f = range.fromDate() ?: return@mapNotNull null
                val t = range.toDate() ?: return@mapNotNull null
                if (t.isBefore(f)) null else f to t
            }.sortedBy { it.first }
            if (valid.isEmpty()) return emptyList()

            val merged = ArrayList<Pair<LocalDate, LocalDate>>(valid.size)
            var curFrom = valid[0].first
            var curTo = valid[0].second
            for (i in 1 until valid.size) {
                val (nextFrom, nextTo) = valid[i]
                if (!nextFrom.isAfter(curTo.plusDays(1))) {
                    if (nextTo.isAfter(curTo)) {
                        curTo = nextTo
                    }
                } else {
                    merged += curFrom to curTo
                    curFrom = nextFrom
                    curTo = nextTo
                }
            }
            merged += curFrom to curTo
            return merged
        }
    }
}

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
    val errorMessage: String?,
    val previousPeriodEvents: List<ScheduleEvent> = emptyList(),
    val isPreviousPeriodFetched: Boolean = false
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
        val prevPeriod = period.previous()
        val currency = resolveCurrency(cache)
        return IncomePeriodData(
            events = collectPeriodEvents(cache.days, period),
            currencySymbol = currency,
            updatedAt = cache.updatedAt,
            fromCache = true,
            errorMessage = null,
            previousPeriodEvents = collectPeriodEvents(cache.days, prevPeriod),
            isPreviousPeriodFetched = cache.isRangeCovered(prevPeriod.from, prevPeriod.to)
        )
    }

    suspend fun refreshPeriod(
        period: IncomePeriod,
        today: LocalDate = LocalDate.now()
    ): IncomePeriodData {
        if (!workSource.isLoggedIn()) {
            return IncomePeriodData(
                events = emptyList(),
                currencySymbol = IncomeCalculator.DEFAULT_CURRENCY_SYMBOL,
                updatedAt = 0L,
                fromCache = true,
                errorMessage = null
            )
        }

        val previous = historyStore.load()
        val prevPeriod = period.previous()
        val needsPrevFetch = !previous.isRangeCovered(prevPeriod.from, prevPeriod.to) ||
            !prevPeriod.to.isBefore(today)
        val fetchFrom = if (needsPrevFetch) prevPeriod.from else period.from
        val fetchTo = period.to

        return when (val result = workSource.fetchRange(fetchFrom, fetchTo)) {
            is WorkFetchResult.Success -> {
                val updatedDays = LinkedHashMap(previous.days)
                var day = fetchFrom
                while (!day.isAfter(fetchTo)) {
                    val key = day.toString()
                    val dayEvents = result.byDay[day].orEmpty()
                    if (dayEvents.isEmpty()) {
                        updatedDays.remove(key)
                    } else {
                        updatedDays[key] = dayEvents
                    }
                    day = day.plusDays(1)
                }

                val updatedRanges = IncomeHistoryCache.mergeFetchedRanges(
                    existing = previous.fetchedRanges,
                    newFrom = fetchFrom,
                    newTo = fetchTo
                )
                val currency = workSource.currencySymbol()
                    .ifBlank { previous.currencySymbol }
                    .ifBlank { IncomeCalculator.DEFAULT_CURRENCY_SYMBOL }
                val updatedAt = clockMillis()
                val updatedCache = IncomeHistoryCache(
                    currencySymbol = currency,
                    days = updatedDays,
                    updatedAt = updatedAt,
                    fetchedRanges = updatedRanges
                )
                historyStore.save(updatedCache)
                IncomePeriodData(
                    events = collectPeriodEvents(updatedDays, period),
                    currencySymbol = currency,
                    updatedAt = updatedAt,
                    fromCache = false,
                    errorMessage = null,
                    previousPeriodEvents = collectPeriodEvents(updatedDays, prevPeriod),
                    isPreviousPeriodFetched = updatedCache.isRangeCovered(prevPeriod.from, prevPeriod.to)
                )
            }
            is WorkFetchResult.Failure -> {
                val cache = historyStore.load()
                IncomePeriodData(
                    events = collectPeriodEvents(cache.days, period),
                    currencySymbol = resolveCurrency(cache),
                    updatedAt = cache.updatedAt,
                    fromCache = true,
                    errorMessage = result.message,
                    previousPeriodEvents = collectPeriodEvents(cache.days, prevPeriod),
                    isPreviousPeriodFetched = cache.isRangeCovered(prevPeriod.from, prevPeriod.to)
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
