package com.makar1.timetable.data

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

enum class IncomePeriodMode {
    HALF_MONTH,
    MONTH
}

data class IncomePeriod(
    val mode: IncomePeriodMode,
    val from: LocalDate,
    val to: LocalDate
) {
    fun previous(): IncomePeriod = forDate(from.minusDays(1), mode)

    fun next(): IncomePeriod = forDate(to.plusDays(1), mode)

    fun days(): Sequence<LocalDate> = generateSequence(from) { date ->
        date.plusDays(1).takeIf { !it.isAfter(to) }
    }

    fun switchMode(newMode: IncomePeriodMode, today: LocalDate? = null): IncomePeriod {
        if (newMode == mode) return this
        val anchor = if (today != null && !today.isBefore(from) && !today.isAfter(to)) today else from
        return forDate(anchor, newMode)
    }

    fun formatLabel(): String = when (mode) {
        IncomePeriodMode.MONTH -> {
            val monthName = MONTHS_NOMINATIVE[from.monthValue - 1]
            "$monthName ${from.year}"
        }
        IncomePeriodMode.HALF_MONTH -> {
            val monthShort = MONTHS_SHORT[from.monthValue - 1]
            "${from.dayOfMonth}–${to.dayOfMonth} $monthShort ${from.year}"
        }
    }

    companion object {
        private val MONTHS_NOMINATIVE = arrayOf(
            "Январь", "Февраль", "Март", "Апрель", "Май", "Июнь",
            "Июль", "Август", "Сентябрь", "Октябрь", "Ноябрь", "Декабрь"
        )
        private val MONTHS_SHORT = arrayOf(
            "янв", "фев", "мар", "апр", "мая", "июн",
            "июл", "авг", "сен", "окт", "ноя", "дек"
        )

        fun forDate(date: LocalDate, mode: IncomePeriodMode): IncomePeriod = when (mode) {
            IncomePeriodMode.MONTH -> IncomePeriod(
                mode = mode,
                from = date.withDayOfMonth(1),
                to = date.withDayOfMonth(date.lengthOfMonth())
            )
            IncomePeriodMode.HALF_MONTH -> if (date.dayOfMonth <= 15) {
                IncomePeriod(
                    mode = mode,
                    from = date.withDayOfMonth(1),
                    to = date.withDayOfMonth(15)
                )
            } else {
                IncomePeriod(
                    mode = mode,
                    from = date.withDayOfMonth(16),
                    to = date.withDayOfMonth(date.lengthOfMonth())
                )
            }
        }
    }
}

data class IncomeEntry(
    val event: ScheduleEvent,
    val clientPriceCents: Long,
    val masterShareCents: Long,
    val isForecast: Boolean
)

data class IncomeDayGroup(
    val date: LocalDate,
    val items: List<IncomeEntry>,
    val actualCents: Long,
    val forecastCents: Long,
    val totalCents: Long = actualCents + forecastCents
)

data class IncomePeriodDelta(
    val percentChange: Int,
    val previousPeriodLabel: String,
    val includesForecast: Boolean
)

data class IncomeSummary(
    val period: IncomePeriod,
    val sharePercent: Int,
    val currencySymbol: String,
    val actualCents: Long,
    val forecastCents: Long,
    val actualGrossCents: Long,
    val forecastGrossCents: Long,
    val actualCount: Int,
    val forecastCount: Int,
    val items: List<IncomeEntry>,
    val totalDurationMinutes: Long = 0L,
    val dayGroups: List<IncomeDayGroup> = emptyList()
) {
    val totalCents: Long get() = actualCents + forecastCents
    val totalGrossCents: Long get() = actualGrossCents + forecastGrossCents
    val totalCount: Int get() = actualCount + forecastCount
    val hourlyRateCents: Long?
        get() = if (totalDurationMinutes > 0L) {
            BigDecimal.valueOf(totalCents)
                .multiply(BigDecimal.valueOf(60L))
                .divide(BigDecimal.valueOf(totalDurationMinutes), 0, RoundingMode.HALF_UP)
                .toLong()
        } else {
            null
        }
    val averageMasterShareCents: Long?
        get() = if (totalCount > 0) {
            BigDecimal.valueOf(totalCents)
                .divide(BigDecimal.valueOf(totalCount.toLong()), 0, RoundingMode.HALF_UP)
                .toLong()
        } else {
            null
        }
}

/**
 * Pure domain calculator for master earnings over an [IncomePeriod].
 *
 * Includes only non-canceled work appointments with positive `discount_price`,
 * splitting them into Actual (`end <= now`) and Forecast (`end > now`).
 */
object IncomeCalculator {

    const val DEFAULT_SHARE_PERCENT = 40
    const val MIN_SHARE_PERCENT = 1
    const val MAX_SHARE_PERCENT = 100
    const val DEFAULT_CURRENCY_SYMBOL = "€"
    const val MASKED_AMOUNT = "•••"

    private val HUNDRED = BigDecimal(100)
    private val SIXTY = BigDecimal(60)
    private val MONTHS_SHORT = arrayOf(
        "янв", "фев", "мар", "апр", "мая", "июн",
        "июл", "авг", "сен", "окт", "ноя", "дек"
    )
    private val MONTHS_DATIVE = arrayOf(
        "январю", "февралю", "марту", "апрелю", "маю", "июню",
        "июлю", "августу", "сентябрю", "октябрю", "ноябрю", "декабрю"
    )
    private val WEEKDAYS_SHORT_LOWER = arrayOf("пн", "вт", "ср", "чт", "пт", "сб", "вс")

    fun clampSharePercent(percent: Int): Int =
        percent.coerceIn(MIN_SHARE_PERCENT, MAX_SHARE_PERCENT)

    fun masterShareCents(clientPriceCents: Long, sharePercent: Int): Long {
        val share = clampSharePercent(sharePercent)
        return BigDecimal.valueOf(clientPriceCents)
            .multiply(BigDecimal(share))
            .divide(HUNDRED, 0, RoundingMode.HALF_UP)
            .toLong()
    }

    fun dayMasterIncomeCents(
        events: List<ScheduleEvent>,
        sharePercent: Int = DEFAULT_SHARE_PERCENT
    ): Long {
        val share = clampSharePercent(sharePercent)
        var sum = 0L
        for (event in events) {
            if (event.isStudy || event.isCanceled) continue
            val clientCents = parsePositiveCents(event.price) ?: continue
            sum += masterShareCents(clientCents, share)
        }
        return sum
    }

    fun calculate(
        events: List<ScheduleEvent>,
        period: IncomePeriod,
        sharePercent: Int = DEFAULT_SHARE_PERCENT,
        now: LocalDateTime,
        currencySymbol: String = DEFAULT_CURRENCY_SYMBOL
    ): IncomeSummary {
        val share = clampSharePercent(sharePercent)
        val currency = currencySymbol.trim().ifBlank { DEFAULT_CURRENCY_SYMBOL }

        var actualCents = 0L
        var forecastCents = 0L
        var actualGrossCents = 0L
        var forecastGrossCents = 0L
        var actualCount = 0
        var forecastCount = 0
        var totalDurationMinutes = 0L

        val items = events.asSequence()
            .filter { !it.isStudy }
            .filter { !it.isCanceled }
            .mapNotNull { event ->
                val startDt = event.startDateTime() ?: return@mapNotNull null
                val eventDate = startDt.toLocalDate()
                if (eventDate.isBefore(period.from) || eventDate.isAfter(period.to)) {
                    return@mapNotNull null
                }
                val clientCents = parsePositiveCents(event.price) ?: return@mapNotNull null
                val masterCents = masterShareCents(clientCents, share)
                val parsedEnd = event.endDateTime()
                if (parsedEnd != null && parsedEnd.isAfter(startDt)) {
                    totalDurationMinutes += Duration.between(startDt, parsedEnd).toMinutes()
                }
                val endDt = parsedEnd ?: startDt
                val isForecast = endDt.isAfter(now)
                if (isForecast) {
                    forecastCents += masterCents
                    forecastGrossCents += clientCents
                    forecastCount++
                } else {
                    actualCents += masterCents
                    actualGrossCents += clientCents
                    actualCount++
                }
                IncomeEntry(
                    event = event,
                    clientPriceCents = clientCents,
                    masterShareCents = masterCents,
                    isForecast = isForecast
                )
            }
            .sortedBy { it.event.start }
            .toList()

        val dayGroups = items
            .groupBy { it.event.startDateTime()!!.toLocalDate() }
            .map { (date, dayItems) ->
                var dayActual = 0L
                var dayForecast = 0L
                for (entry in dayItems) {
                    if (entry.isForecast) {
                        dayForecast += entry.masterShareCents
                    } else {
                        dayActual += entry.masterShareCents
                    }
                }
                IncomeDayGroup(
                    date = date,
                    items = dayItems,
                    actualCents = dayActual,
                    forecastCents = dayForecast
                )
            }

        return IncomeSummary(
            period = period,
            sharePercent = share,
            currencySymbol = currency,
            actualCents = actualCents,
            forecastCents = forecastCents,
            actualGrossCents = actualGrossCents,
            forecastGrossCents = forecastGrossCents,
            actualCount = actualCount,
            forecastCount = forecastCount,
            items = items,
            totalDurationMinutes = totalDurationMinutes,
            dayGroups = dayGroups
        )
    }

    fun parsePositiveCents(raw: String?): Long? {
        val text = raw?.trim()?.replace(',', '.')?.takeIf { it.isNotBlank() } ?: return null
        val bd = runCatching { BigDecimal(text) }.getOrNull() ?: return null
        val cents = bd.multiply(HUNDRED).setScale(0, RoundingMode.HALF_UP).toLong()
        return cents.takeIf { it > 0L }
    }

    fun maskedMoney(currencySymbol: String = DEFAULT_CURRENCY_SYMBOL): String =
        "$MASKED_AMOUNT ${currencySymbol.trim().ifBlank { DEFAULT_CURRENCY_SYMBOL }}"

    fun formatMoney(
        cents: Long,
        currencySymbol: String = DEFAULT_CURRENCY_SYMBOL,
        masked: Boolean = false
    ): String {
        if (masked) return maskedMoney(currencySymbol)
        val whole = cents / 100L
        val frac = kotlin.math.abs(cents % 100L)
        val number = if (frac == 0L) {
            whole.toString()
        } else {
            "$whole.${frac.toString().padStart(2, '0')}"
        }
        return "$number ${currencySymbol.trim().ifBlank { DEFAULT_CURRENCY_SYMBOL }}"
    }

    fun formatHours(totalDurationMinutes: Long): String {
        val hours = BigDecimal.valueOf(totalDurationMinutes.coerceAtLeast(0L))
            .divide(SIXTY, 1, RoundingMode.HALF_UP)
            .stripTrailingZeros()
            .toPlainString()
        return "$hours ч"
    }

    fun formatVisitsCount(count: Int): String {
        val mod100 = count % 100
        val mod10 = count % 10
        val word = when {
            mod100 in 11..14 -> "записей"
            mod10 == 1 -> "запись"
            mod10 in 2..4 -> "записи"
            else -> "записей"
        }
        return "$count $word"
    }

    fun formatDayGroupDate(date: LocalDate): String =
        "${date.dayOfMonth} ${MONTHS_SHORT[date.monthValue - 1]}, ${WEEKDAYS_SHORT_LOWER[date.dayOfWeek.value - 1]}"

    fun formatDayGroupSubtotal(
        group: IncomeDayGroup,
        currencySymbol: String = DEFAULT_CURRENCY_SYMBOL,
        masked: Boolean = false
    ): String =
        "${formatVisitsCount(group.items.size)} · +${formatMoney(group.totalCents, currencySymbol, masked)}"

    fun formatMetricsLine(summary: IncomeSummary, masked: Boolean = false): String? {
        if (summary.totalCount <= 0) return null
        val parts = ArrayList<String>(4)
        parts += formatVisitsCount(summary.totalCount)
        if (summary.totalDurationMinutes > 0L) {
            parts += formatHours(summary.totalDurationMinutes)
        }
        summary.hourlyRateCents?.let { rate ->
            parts += "${formatMoney(rate, summary.currencySymbol, masked)}/ч"
        }
        summary.averageMasterShareCents?.let { avg ->
            parts += "ср. ${formatMoney(avg, summary.currencySymbol, masked)}"
        }
        return parts.joinToString(" · ")
    }

    fun calculateDelta(
        current: IncomeSummary,
        previous: IncomeSummary?,
        today: LocalDate
    ): IncomePeriodDelta? {
        if (previous == null) return null
        val includesForecast = !current.period.to.isBefore(today)
        val currentBase = if (includesForecast) current.totalCents else current.actualCents
        val previousBase = if (includesForecast) previous.totalCents else previous.actualCents
        if (previousBase <= 0L) return null

        val percentChange = BigDecimal.valueOf(currentBase - previousBase)
            .multiply(HUNDRED)
            .divide(BigDecimal.valueOf(previousBase), 0, RoundingMode.HALF_UP)
            .toInt()

        return IncomePeriodDelta(
            percentChange = percentChange,
            previousPeriodLabel = formatPreviousPeriodLabel(current.period, previous.period),
            includesForecast = includesForecast
        )
    }

    fun formatDelta(delta: IncomePeriodDelta): String {
        val sign = when {
            delta.percentChange > 0 -> "+${delta.percentChange}%"
            delta.percentChange < 0 -> "${delta.percentChange}%"
            else -> "0%"
        }
        val suffix = if (delta.includesForecast) " (с прогнозом)" else ""
        return "$sign к ${delta.previousPeriodLabel}$suffix"
    }

    private fun formatPreviousPeriodLabel(current: IncomePeriod, previous: IncomePeriod): String {
        val yearSuffix = if (previous.from.year != current.from.year) " ${previous.from.year}" else ""
        return when (previous.mode) {
            IncomePeriodMode.MONTH ->
                "${MONTHS_DATIVE[previous.from.monthValue - 1]}$yearSuffix"
            IncomePeriodMode.HALF_MONTH ->
                "${previous.from.dayOfMonth}–${previous.to.dayOfMonth} ${MONTHS_SHORT[previous.from.monthValue - 1]}$yearSuffix"
        }
    }
}
