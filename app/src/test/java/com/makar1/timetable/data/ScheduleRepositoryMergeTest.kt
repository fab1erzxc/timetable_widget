package com.makar1.timetable.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ScheduleRepositoryMergeTest {

    private fun study(date: LocalDate, time: String, title: String = "Math"): ScheduleEvent =
        ScheduleEvent(
            id = "study-$date-$time",
            kind = ScheduleEvent.KIND_STUDY,
            title = title,
            start = "${date}T$time",
            end = "${date}T10:00"
        )

    private fun work(date: LocalDate, time: String, client: String = "Client"): ScheduleEvent =
        ScheduleEvent(
            id = "work-$date-$time",
            kind = ScheduleEvent.KIND_WORK,
            title = "Haircut",
            client = client,
            start = "${date}T$time",
            end = "${date}T18:00"
        )

    @Test
    fun `preserves previous work events across the week when sonline fails`() {
        val today = LocalDate.of(2026, 12, 4)
        val tomorrow = today.plusDays(1)
        val day3 = today.plusDays(3)

        val previous = WidgetSnapshot(
            date = today.toString(),
            week = listOf(
                DayEvents(today.toString(), listOf(study(today, "08:30", "OldStudy"), work(today, "17:00", "Sasha"))),
                DayEvents(tomorrow.toString(), listOf(work(tomorrow, "14:00", "Anna"))),
                DayEvents(day3.toString(), listOf(work(day3, "11:00", "Oleg")))
            ),
            sonlineOk = true
        )

        val merged = mergeWeek(
            today = today,
            lessons = { d -> if (d == today) listOf(study(d, "08:30", "FreshStudy")) else emptyList() },
            workByDay = emptyMap(),
            previous = previous,
            sonlineOk = false
        )

        assertEquals(7, merged.size)
        assertEquals(listOf("FreshStudy", "Haircut"), merged[0].events.map { it.title })
        assertEquals("Sasha", merged[0].events[1].client)
        assertEquals(listOf("Anna"), merged[1].events.map { it.client })
        assertEquals(listOf("Oleg"), merged[3].events.map { it.client })
    }

    @Test
    fun `keeps cached work events after midnight regardless of cached date and drops past days`() {
        val yesterday = LocalDate.of(2026, 12, 4)
        val today = LocalDate.of(2026, 12, 5)
        val dayAfter = LocalDate.of(2026, 12, 6)

        val cachedFromYesterday = WidgetSnapshot(
            date = yesterday.toString(),
            week = listOf(
                DayEvents(yesterday.toString(), listOf(work(yesterday, "19:00", "YesterdayClient"))),
                DayEvents(today.toString(), listOf(work(today, "12:00", "TodayClient"))),
                DayEvents(dayAfter.toString(), listOf(work(dayAfter, "15:00", "FutureClient")))
            ),
            sonlineOk = true
        )

        val merged = mergeWeek(
            today = today,
            lessons = { d -> if (d == today) listOf(study(d, "08:30")) else emptyList() },
            workByDay = emptyMap(),
            previous = cachedFromYesterday,
            sonlineOk = false
        )

        assertEquals(today.toString(), merged.first().date)
        assertEquals(today.plusDays(6).toString(), merged.last().date)
        assertTrue(merged.none { it.date == yesterday.toString() })
        assertEquals(listOf("Math", "Haircut"), merged[0].events.map { it.title })
        assertEquals("TodayClient", merged[0].events[1].client)
        assertEquals(listOf("FutureClient"), merged[1].events.map { it.client })
    }

    @Test
    fun `replaces cached work events when sonline sync succeeds`() {
        val today = LocalDate.of(2026, 12, 4)
        val previous = WidgetSnapshot(
            date = today.toString(),
            week = listOf(
                DayEvents(today.toString(), listOf(work(today, "12:00", "CanceledOrRemoved")))
            ),
            sonlineOk = true
        )

        val merged = mergeWeek(
            today = today,
            lessons = { emptyList() },
            workByDay = mapOf(today to listOf(work(today, "16:00", "NewClient"))),
            previous = previous,
            sonlineOk = true
        )

        assertEquals(listOf("NewClient"), merged[0].events.map { it.client })
    }

    @Test
    fun `falls back to legacy events and tomorrow when cached week is empty`() {
        val yesterday = LocalDate.of(2026, 12, 4)
        val today = LocalDate.of(2026, 12, 5)
        val legacySnapshot = WidgetSnapshot(
            date = yesterday.toString(),
            events = listOf(work(yesterday, "10:00", "Old")),
            tomorrow = listOf(work(today, "13:00", "CarriedFromTomorrow")),
            week = emptyList(),
            sonlineOk = true
        )

        val merged = mergeWeek(
            today = today,
            lessons = { emptyList() },
            workByDay = emptyMap(),
            previous = legacySnapshot,
            sonlineOk = false
        )

        assertEquals(listOf("CarriedFromTomorrow"), merged[0].events.map { it.client })
    }
}
