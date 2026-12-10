package com.makar1.timetable.data

import com.makar1.timetable.util.EventFormat
import java.math.BigDecimal
import java.math.RoundingMode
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
    val items: List<IncomeEntry>
) {
    val totalCents: Long get() = actualCents + forecastCents
    val totalGrossCents: Long get() = actualGrossCents + forecastGrossCents
    val totalCount: Int get() = actualCount + forecastCount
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

    private val HUNDRED = BigDecimal(100)

    fun clampSharePercent(percent: Int): Int =
        percent.coerceIn(MIN_SHARE_PERCENT, MAX_SHARE_PERCENT)

    fun calculate(
        events: List<ScheduleEvent>,
        period: IncomePeriod,
        sharePercent: Int = DEFAULT_SHARE_PERCENT,
        now: LocalDateTime,
        currencySymbol: String = DEFAULT_CURRENCY_SYMBOL
    ): IncomeSummary {
        val share = clampSharePercent(sharePercent)
        val currency = currencySymbol.trim().ifBlank { DEFAULT_CURRENCY_SYMBOL }
        val shareFactor = BigDecimal(share)

        var actualCents = 0L
        var forecastCents = 0L
        var actualGrossCents = 0L
        var forecastGrossCents = 0L
        var actualCount = 0
        var forecastCount = 0

        val items = events.asSequence()
            .filter { !it.isStudy }
            .filter { !EventFormat.isCanceled(it) }
            .mapNotNull { event ->
                val startDt = EventFormat.parse(event.start) ?: return@mapNotNull null
                val eventDate = startDt.toLocalDate()
                if (eventDate.isBefore(period.from) || eventDate.isAfter(period.to)) {
                    return@mapNotNull null
                }
                val clientCents = parsePositiveCents(event.price) ?: return@mapNotNull null
                val masterCents = BigDecimal.valueOf(clientCents)
                    .multiply(shareFactor)
                    .divide(HUNDRED, 0, RoundingMode.HALF_UP)
                    .toLong()
                val endDt = EventFormat.parse(event.end) ?: startDt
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
            items = items
        )
    }

    fun parsePositiveCents(raw: String?): Long? {
        val text = raw?.trim()?.replace(',', '.')?.takeIf { it.isNotBlank() } ?: return null
        val bd = runCatching { BigDecimal(text) }.getOrNull() ?: return null
        val cents = bd.multiply(HUNDRED).setScale(0, RoundingMode.HALF_UP).toLong()
        return cents.takeIf { it > 0L }
    }

    fun formatMoney(cents: Long, currencySymbol: String = DEFAULT_CURRENCY_SYMBOL): String {
        val whole = cents / 100L
        val frac = kotlin.math.abs(cents % 100L)
        val number = if (frac == 0L) {
            whole.toString()
        } else {
            "$whole.${frac.toString().padStart(2, '0')}"
        }
        return "$number ${currencySymbol.ifBlank { DEFAULT_CURRENCY_SYMBOL }}"
    }
}
