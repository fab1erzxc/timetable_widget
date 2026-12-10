package com.makar1.timetable.data

import org.junit.Assert.assertEquals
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
