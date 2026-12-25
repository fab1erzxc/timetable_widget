package com.makar1.timetable.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class IncomeCalculatorTest {

    @Test
    fun `IncomePeriod computes half-month and month boundaries across leap and 31-day months`() {
        val dec10 = LocalDate.of(2026, 12, 10)
        val firstHalf = IncomePeriod.forDate(dec10, IncomePeriodMode.HALF_MONTH)
        assertEquals(LocalDate.of(2026, 12, 1), firstHalf.from)
        assertEquals(LocalDate.of(2026, 12, 15), firstHalf.to)

        val secondHalf = firstHalf.next()
        assertEquals(LocalDate.of(2026, 12, 16), secondHalf.from)
        assertEquals(LocalDate.of(2026, 12, 31), secondHalf.to)

        val janFirst = secondHalf.next()
        assertEquals(LocalDate.of(2027, 1, 1), janFirst.from)
        assertEquals(LocalDate.of(2027, 1, 15), janFirst.to)

        // Leap-year February (2024) vs non-leap February (2026)
        val febLeap = IncomePeriod.forDate(LocalDate.of(2024, 2, 20), IncomePeriodMode.HALF_MONTH)
        assertEquals(LocalDate.of(2024, 2, 16), febLeap.from)
        assertEquals(LocalDate.of(2024, 2, 29), febLeap.to)

        val marFirst = febLeap.next()
        assertEquals(LocalDate.of(2024, 3, 1), marFirst.from)
        assertEquals(LocalDate.of(2024, 3, 15), marFirst.to)
        assertEquals(febLeap, marFirst.previous())

        val febNonLeapMonth = IncomePeriod.forDate(LocalDate.of(2026, 2, 3), IncomePeriodMode.MONTH)
        assertEquals(LocalDate.of(2026, 2, 1), febNonLeapMonth.from)
        assertEquals(LocalDate.of(2026, 2, 28), febNonLeapMonth.to)
        assertEquals(LocalDate.of(2026, 1, 1), febNonLeapMonth.previous().from)
        assertEquals(LocalDate.of(2026, 1, 31), febNonLeapMonth.previous().to)

        // Switching between MONTH and HALF_MONTH preserves active half when today is inside period
        val decMonth = IncomePeriod.forDate(dec10, IncomePeriodMode.MONTH)
        assertEquals(firstHalf, decMonth.switchMode(IncomePeriodMode.HALF_MONTH, today = LocalDate.of(2026, 12, 10)))
        assertEquals(secondHalf, decMonth.switchMode(IncomePeriodMode.HALF_MONTH, today = LocalDate.of(2026, 12, 20)))
    }

    @Test
    fun `calculate splits actual and forecast at now, excludes canceled and zero holds, and applies share percent`() {
        val period = IncomePeriod.forDate(LocalDate.of(2026, 12, 10), IncomePeriodMode.HALF_MONTH)
        val now = LocalDateTime.of(2026, 12, 10, 15, 0)

        val events = listOf(
            // Actual: ended before now (27.90 * 40% = 11.16 €)
            workEvent("1", "2026-12-09T10:00", "2026-12-09T11:00", price = "27.90", status = 20),
            // Actual boundary: end == now (50.00 * 40% = 20.00 €)
            workEvent("2", "2026-12-10T14:00", "2026-12-10T15:00", price = "50", status = 15),
            // Forecast: end > now (32.50 * 40% = 13.00 €)
            workEvent("3", "2026-12-10T14:30", "2026-12-10T15:30", price = "32.50", status = 10),
            // Excluded: canceled status 25 and 30
            workEvent("4", "2026-12-10T16:00", "2026-12-10T17:00", price = "40", status = 25),
            workEvent("5", "2026-12-11T10:00", "2026-12-11T11:00", price = "40", status = 30),
            // Excluded: empty/zero technical holds
            workEvent("6", "2026-12-11T12:00", "2026-12-11T13:00", price = "0.00", status = 10),
            workEvent("7", "2026-12-11T14:00", "2026-12-11T15:00", price = null, status = 10),
            // Excluded: study event & out-of-period work event
            ScheduleEvent("s1", ScheduleEvent.KIND_STUDY, "CS101", start = "2026-12-10T09:00", end = "2026-12-10T10:30", price = "99"),
            workEvent("8", "2026-12-16T10:00", "2026-12-16T11:00", price = "100", status = 10)
        )

        val defaultSummary = IncomeCalculator.calculate(
            events = events,
            period = period,
            sharePercent = 40,
            now = now,
            currencySymbol = "€"
        )

        assertEquals(3, defaultSummary.totalCount)
        assertEquals(2, defaultSummary.actualCount)
        assertEquals(1, defaultSummary.forecastCount)
        assertEquals(3116L, defaultSummary.actualCents)
        assertEquals(1300L, defaultSummary.forecastCents)
        assertEquals(4416L, defaultSummary.totalCents)
        assertEquals(7790L, defaultSummary.actualGrossCents)
        assertEquals(3250L, defaultSummary.forecastGrossCents)
        assertEquals("31.16 €", IncomeCalculator.formatMoney(defaultSummary.actualCents, defaultSummary.currencySymbol))
        assertEquals("13 €", IncomeCalculator.formatMoney(defaultSummary.forecastCents, defaultSummary.currencySymbol))
        assertEquals("44.16 €", IncomeCalculator.formatMoney(defaultSummary.totalCents, defaultSummary.currencySymbol))

        // Custom share 55% and custom currency "$"
        val customSummary = IncomeCalculator.calculate(
            events = events,
            period = period,
            sharePercent = 55,
            now = now,
            currencySymbol = "$"
        )
        // 2790*0.55=1534.5->1535, 5000*0.55=2750 -> actual=4285; 3250*0.55=1787.5->1788 -> forecast=1788
        assertEquals(4285L, customSummary.actualCents)
        assertEquals(1788L, customSummary.forecastCents)
        assertEquals("42.85 $", IncomeCalculator.formatMoney(customSummary.actualCents, customSummary.currencySymbol))
    }

    @Test
    fun `calculate groups entries by day chronologically with per-day subtotals and computes period metrics`() {
        val period = IncomePeriod.forDate(LocalDate.of(2026, 12, 24), IncomePeriodMode.HALF_MONTH)
        val now = LocalDateTime.of(2026, 12, 24, 14, 0)

        // Intentionally passed out of chronological order
        val events = listOf(
            // Dec 25 forecast: 1.5h, 100 * 40% = 40 €
            workEvent("3", "2026-12-25T10:00", "2026-12-25T11:30", price = "100", status = 10),
            // Dec 24 forecast: 1h, 50 * 40% = 20 €
            workEvent("2", "2026-12-24T15:00", "2026-12-24T16:00", price = "50", status = 10),
            // Dec 24 actual: 1.5h, 70 * 40% = 28 €
            workEvent("1", "2026-12-24T10:00", "2026-12-24T11:30", price = "70", status = 20)
        )

        val summary = IncomeCalculator.calculate(
            events = events,
            period = period,
            sharePercent = 40,
            now = now,
            currencySymbol = "€"
        )

        // Day groups in chronological order
        assertEquals(2, summary.dayGroups.size)

        val dec24 = summary.dayGroups[0]
        assertEquals(LocalDate.of(2026, 12, 24), dec24.date)
        assertEquals(listOf("w-1", "w-2"), dec24.items.map { it.event.id })
        assertEquals(2800L, dec24.actualCents)
        assertEquals(2000L, dec24.forecastCents)
        assertEquals(4800L, dec24.totalCents)
        assertEquals("24 дек, чт", IncomeCalculator.formatDayGroupDate(dec24.date))
        assertEquals("2 записи · +48 €", IncomeCalculator.formatDayGroupSubtotal(dec24, "€"))

        val dec25 = summary.dayGroups[1]
        assertEquals(LocalDate.of(2026, 12, 25), dec25.date)
        assertEquals(listOf("w-3"), dec25.items.map { it.event.id })
        assertEquals(0L, dec25.actualCents)
        assertEquals(4000L, dec25.forecastCents)
        assertEquals(4000L, dec25.totalCents)
        assertEquals("25 дек, пт", IncomeCalculator.formatDayGroupDate(dec25.date))
        assertEquals("1 запись · +40 €", IncomeCalculator.formatDayGroupSubtotal(dec25, "€"))

        // Total duration: 90 + 60 + 90 = 240 min (4h); totalCents = 8800 (88 €)
        // hourlyRate = 8800 * 60 / 240 = 2200 (22 €/ч); avg = 8800 / 3 = 2933 (29.33 €)
        assertEquals(240L, summary.totalDurationMinutes)
        assertEquals(2200L, summary.hourlyRateCents)
        assertEquals(2933L, summary.averageMasterShareCents)
        assertEquals("4 ч", IncomeCalculator.formatHours(240L))
        assertEquals("18.5 ч", IncomeCalculator.formatHours(1110L))
        assertEquals(
            "3 записи · 4 ч · 22 €/ч · ср. 29.33 €",
            IncomeCalculator.formatMetricsLine(summary)
        )
    }

    @Test
    fun `calculate skips invalid durations and hides hourly rate when total duration is zero`() {
        val period = IncomePeriod.forDate(LocalDate.of(2026, 12, 10), IncomePeriodMode.HALF_MONTH)
        val now = LocalDateTime.of(2026, 12, 10, 18, 0)

        val invalidDurationEvents = listOf(
            // end == start -> ignored for duration
            workEvent("1", "2026-12-10T10:00", "2026-12-10T10:00", price = "50", status = 20),
            // end < start -> ignored for duration
            workEvent("2", "2026-12-10T14:00", "2026-12-10T13:00", price = "50", status = 20),
            // malformed end -> ignored for duration
            workEvent("3", "2026-12-10T15:00", "", price = "50", status = 20)
        )

        val zeroDurationSummary = IncomeCalculator.calculate(
            events = invalidDurationEvents,
            period = period,
            sharePercent = 40,
            now = now
        )

        assertEquals(3, zeroDurationSummary.totalCount)
        assertEquals(6000L, zeroDurationSummary.totalCents)
        assertEquals(0L, zeroDurationSummary.totalDurationMinutes)
        assertNull(zeroDurationSummary.hourlyRateCents)
        assertEquals(2000L, zeroDurationSummary.averageMasterShareCents)
        assertEquals("3 записи · ср. 20 €", IncomeCalculator.formatMetricsLine(zeroDurationSummary))

        val emptySummary = IncomeCalculator.calculate(
            events = emptyList(),
            period = period,
            sharePercent = 40,
            now = now
        )
        assertEquals(0L, emptySummary.totalDurationMinutes)
        assertNull(emptySummary.hourlyRateCents)
        assertNull(emptySummary.averageMasterShareCents)
        assertNull(IncomeCalculator.formatMetricsLine(emptySummary))
    }

    @Test
    fun `dayMasterIncomeCents sums only non-canceled priced work events using share percent`() {
        val events = listOf(
            ScheduleEvent("s1", ScheduleEvent.KIND_STUDY, "CS101", start = "2026-12-24T09:00", end = "2026-12-24T10:30", price = "99"),
            workEvent("1", "2026-12-24T11:00", "2026-12-24T12:00", price = "70", status = 20),
            workEvent("2", "2026-12-24T13:00", "2026-12-24T14:00", price = "50", status = 10),
            workEvent("3", "2026-12-24T15:00", "2026-12-24T16:00", price = "40", status = 25),
            workEvent("4", "2026-12-24T17:00", "2026-12-24T18:00", price = null, status = 10)
        )

        assertEquals(4800L, IncomeCalculator.dayMasterIncomeCents(events, sharePercent = 40))
        assertEquals(6000L, IncomeCalculator.dayMasterIncomeCents(events, sharePercent = 50))
    }

    @Test
    fun `calculateDelta compares totals with forecast tag for in-progress period and actuals for completed period`() {
        // In-progress half-month: 16-31 Dec 2026, today = 20 Dec 2026
        val decSecondHalf = IncomePeriod.forDate(LocalDate.of(2026, 12, 20), IncomePeriodMode.HALF_MONTH)
        val decFirstHalf = decSecondHalf.previous()
        val nowDec20 = LocalDateTime.of(2026, 12, 20, 14, 0)

        // Previous (1-15 Dec): 250 * 40% = 100 € actual (total = 100 €)
        val prevHalfSummary = IncomeCalculator.calculate(
            events = listOf(workEvent("p1", "2026-12-05T10:00", "2026-12-05T11:00", price = "250", status = 20)),
            period = decFirstHalf,
            sharePercent = 40,
            now = nowDec20
        )
        // Current (16-31 Dec): 150 * 40% = 60 € actual + 130 * 40% = 52 € forecast -> total = 112 € (+12%)
        val curHalfSummary = IncomeCalculator.calculate(
            events = listOf(
                workEvent("c1", "2026-12-18T10:00", "2026-12-18T11:00", price = "150", status = 20),
                workEvent("c2", "2026-12-22T10:00", "2026-12-22T11:00", price = "130", status = 10)
            ),
            period = decSecondHalf,
            sharePercent = 40,
            now = nowDec20
        )

        val inProgressDelta = IncomeCalculator.calculateDelta(
            current = curHalfSummary,
            previous = prevHalfSummary,
            today = nowDec20.toLocalDate()
        )
        assertEquals(
            IncomePeriodDelta(
                percentChange = 12,
                previousPeriodLabel = "1–15 дек",
                includesForecast = true
            ),
            inProgressDelta
        )
        assertEquals("+12% к 1–15 дек (с прогнозом)", IncomeCalculator.formatDelta(inProgressDelta!!))

        // Completed month: Dec 2026 viewed from Jan 2027 -> compares actuals only
        val decMonth = IncomePeriod.forDate(LocalDate.of(2026, 12, 10), IncomePeriodMode.MONTH)
        val novMonth = decMonth.previous()
        val nowJan5 = LocalDateTime.of(2027, 1, 5, 10, 0)

        // Nov 2026: 250 * 40% = 100 € actual
        val novSummary = IncomeCalculator.calculate(
            events = listOf(workEvent("n1", "2026-11-15T10:00", "2026-11-15T11:00", price = "250", status = 20)),
            period = novMonth,
            sharePercent = 40,
            now = nowJan5
        )
        // Dec 2026: 280 * 40% = 112 € actual (+12%)
        val decSummary = IncomeCalculator.calculate(
            events = listOf(workEvent("d1", "2026-12-15T10:00", "2026-12-15T11:00", price = "280", status = 20)),
            period = decMonth,
            sharePercent = 40,
            now = nowJan5
        )

        val completedDelta = IncomeCalculator.calculateDelta(
            current = decSummary,
            previous = novSummary,
            today = nowJan5.toLocalDate()
        )
        assertEquals(
            IncomePeriodDelta(
                percentChange = 12,
                previousPeriodLabel = "ноябрю",
                includesForecast = false
            ),
            completedDelta
        )
        assertEquals("+12% к ноябрю", IncomeCalculator.formatDelta(completedDelta!!))

        // Negative delta & cross-year label (Jan 2027 vs Dec 2026)
        val janMonth = decMonth.next()
        val janSummary = IncomeCalculator.calculate(
            events = listOf(workEvent("j1", "2027-01-03T10:00", "2027-01-03T11:00", price = "210", status = 20)),
            period = janMonth,
            sharePercent = 40,
            now = nowJan5
        )
        // 84 vs 112 -> -25%
        val crossYearDelta = IncomeCalculator.calculateDelta(
            current = janSummary,
            previous = decSummary,
            today = nowJan5.toLocalDate()
        )
        assertEquals(
            IncomePeriodDelta(
                percentChange = -25,
                previousPeriodLabel = "декабрю 2026",
                includesForecast = true
            ),
            crossYearDelta
        )
        assertEquals("-25% к декабрю 2026 (с прогнозом)", IncomeCalculator.formatDelta(crossYearDelta!!))
    }

    @Test
    fun `calculateDelta returns null when previous summary is null or previous base is zero`() {
        val decSecondHalf = IncomePeriod.forDate(LocalDate.of(2026, 12, 20), IncomePeriodMode.HALF_MONTH)
        val decFirstHalf = decSecondHalf.previous()
        val now = LocalDateTime.of(2026, 12, 20, 14, 0)

        val current = IncomeCalculator.calculate(
            events = listOf(workEvent("c1", "2026-12-18T10:00", "2026-12-18T11:00", price = "100", status = 20)),
            period = decSecondHalf,
            sharePercent = 40,
            now = now
        )
        val emptyPrevious = IncomeCalculator.calculate(
            events = emptyList(),
            period = decFirstHalf,
            sharePercent = 40,
            now = now
        )

        assertNull(IncomeCalculator.calculateDelta(current, previous = null, today = now.toLocalDate()))
        assertNull(IncomeCalculator.calculateDelta(current, previous = emptyPrevious, today = now.toLocalDate()))
    }

    @Test
    fun `privacy masking replaces monetary amounts with bullets while preserving currency symbol and non-monetary metrics`() {
        val period = IncomePeriod.forDate(LocalDate.of(2026, 12, 24), IncomePeriodMode.HALF_MONTH)
        val now = LocalDateTime.of(2026, 12, 24, 14, 0)
        val events = listOf(
            workEvent("1", "2026-12-24T10:00", "2026-12-24T11:30", price = "70", status = 20),
            workEvent("2", "2026-12-24T15:00", "2026-12-24T16:00", price = "50", status = 10)
        )
        val summary = IncomeCalculator.calculate(
            events = events,
            period = period,
            sharePercent = 40,
            now = now,
            currencySymbol = "$"
        )

        assertEquals("••• €", IncomeCalculator.maskedMoney())
        assertEquals("••• $", IncomeCalculator.maskedMoney("$"))
        assertEquals("••• €", IncomeCalculator.maskedMoney("  "))
        assertEquals("••• $", IncomeCalculator.formatMoney(summary.totalCents, "$", masked = true))
        assertEquals("48 $", IncomeCalculator.formatMoney(summary.totalCents, "$", masked = false))
        assertEquals(
            "2 записи · +••• $",
            IncomeCalculator.formatDayGroupSubtotal(summary.dayGroups[0], "$", masked = true)
        )
        assertEquals(
            "2 записи · 2.5 ч · ••• $/ч · ср. ••• $",
            IncomeCalculator.formatMetricsLine(summary, masked = true)
        )
    }

    private fun workEvent(
        id: String,
        start: String,
        end: String,
        price: String?,
        status: Int
    ): ScheduleEvent = ScheduleEvent(
        id = "w-$id",
        kind = ScheduleEvent.KIND_WORK,
        title = "Стрижка",
        start = start,
        end = end,
        statusCode = status,
        price = price
    )
}
