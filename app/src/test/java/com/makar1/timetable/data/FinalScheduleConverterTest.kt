package com.makar1.timetable.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class FinalScheduleConverterTest {

    private val date = LocalDate.of(2026, 11, 30)

    private fun slot(start: String, end: String, title: String, room: String = "CR120"): FinalSlot =
        FinalSlot(
            title = title,
            location = "MÜHENDİSLİK FAKÜLTESİ $room",
            notes = "Teacher",
            start = LocalDateTime.parse("${date}T$start"),
            end = LocalDateTime.parse("${date}T$end")
        )

    @Test
    fun `merges consecutive 45 minute slots with five minute gaps`() {
        val slots = listOf(
            slot("08:30", "09:15", "ELEE426 Section: CR120 Teacher"),
            slot("09:20", "10:05", "ELEE426 Section: CR120 Teacher"),
            slot("10:10", "10:55", "ELEE426 Section: CR120 Teacher"),
            slot("11:00", "11:45", "PHYS122 Section:1 CR120 Teacher"),
            slot("11:50", "12:35", "PHYS122 Section:1 CR120 Teacher")
        )

        val schedule = FinalSchedule(
            student = FinalStudent("1", "Test", "Dept", "3"),
            slots = slots,
            courses = mapOf(
                "ELEE426" to "EMBEDDED SYSTEMS",
                "PHYS122" to "PHYSICS-II"
            )
        )

        val blocks = FinalScheduleConverter.merge(slots)
        assertEquals(2, blocks.size)
        assertEquals("08:30", blocks[0].start.toLocalTime().toString())
        assertEquals("10:55", blocks[0].end.toLocalTime().toString())
        assertEquals("12:35", blocks[1].end.toLocalTime().toString())

        val study = FinalScheduleConverter.toStudySchedule(
            schedule,
            LocalDate.of(2026, 9, 14),
            LocalDate.of(2027, 2, 7)
        )
        assertEquals(2, study.lessons.size)
        assertEquals(1, study.lessons[0].weekday)
        assertEquals("08:30", study.lessons[0].start)
        assertEquals("10:55", study.lessons[0].end)
        assertEquals("CR120", study.lessons[0].room)
        assertTrue(study.lessons[0].title.contains("ELEE426"))
        assertTrue(study.lessons[0].title.contains("EMBEDDED SYSTEMS"))
    }

    @Test
    fun `does not merge different courses or a long gap`() {
        val slots = listOf(
            slot("08:30", "09:15", "A Section: CR1 T", "CR1"),
            slot("09:20", "10:05", "B Section: CR1 T", "CR1"),
            slot("11:00", "11:45", "A Section: CR1 T", "CR1")
        )

        val blocks = FinalScheduleConverter.merge(slots)
        assertEquals(3, blocks.size)
    }

    @Test
    fun `FinalApi parseSlotTime accepts both space and T separators and rejects malformed values`() {
        val expected = LocalDateTime.of(2026, 12, 3, 9, 15, 0)
        assertEquals(expected, FinalApi.parseSlotTime("2026-12-03 09:15:00"))
        assertEquals(expected, FinalApi.parseSlotTime("2026-12-03T09:15:00"))
        assertEquals(expected, FinalApi.parseSlotTime(" 2026-12-03T09:15:00 "))
        assertNull(FinalApi.parseSlotTime("2026-12-0309:15:00"))
        assertNull(FinalApi.parseSlotTime("2026-12-03T 09:15:00"))
        assertNull(FinalApi.parseSlotTime("invalid"))
        assertNull(FinalApi.parseSlotTime(""))
    }
}
