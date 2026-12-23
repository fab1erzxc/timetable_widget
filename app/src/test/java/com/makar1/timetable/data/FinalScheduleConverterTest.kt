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

    @Test
    fun `parseSlotsJson turns JSON null loc into empty room instead of literal null`() {
        val raw = """
            {
              "success": true,
              "data": [
                {
                  "id": 1,
                  "title": "CMPE321 Section:2",
                  "loc": null,
                  "start": "2026-12-03 10:10:00",
                  "end": "2026-12-03 10:55:00",
                  "notes": null
                },
                {
                  "id": 2,
                  "title": "AINE301 Section: CR125",
                  "start": "2026-12-02 11:50:00",
                  "end": "2026-12-02 12:35:00",
                  "notes": "Lecturer"
                },
                {
                  "id": 3,
                  "title": "CMPE321 Section:2 COMP_LAB_2",
                  "loc": "MÜHENDİSLİK FAKÜLTESİ COMP_LAB_2",
                  "start": "2026-12-03 11:00:00",
                  "end": "2026-12-03 11:45:00",
                  "notes": "Lecturer"
                }
              ]
            }
        """.trimIndent()

        val slots = FinalApi.parseSlotsJson(raw)
        assertEquals(3, slots.size)
        assertEquals("", slots[0].location)
        assertEquals("", slots[0].notes)
        assertEquals("", slots[1].location)
        assertEquals("MÜHENDİSLİK FAKÜLTESİ COMP_LAB_2", slots[2].location)

        val study = FinalScheduleConverter.toStudySchedule(
            FinalSchedule(
                student = FinalStudent("1", "Test", "Dept", "3"),
                slots = listOf(slots[0]),
                courses = mapOf("CMPE321" to "SOFTWARE ENGINEERING")
            ),
            LocalDate.of(2026, 9, 14),
            LocalDate.of(2027, 2, 7)
        )
        assertEquals(1, study.lessons.size)
        assertEquals("", study.lessons[0].room)
    }

    @Test
    fun `toStudySchedule formats technical codes, preserves short codes and multi-word rooms, and drops null`() {
        val slots = listOf(
            slot("08:30", "09:15", "CMPE321 Section:2 COMP_LAB_2 Teacher", "COMP_LAB_2"),
            slot("09:20", "10:05", "PHYS122 Section:1 PHYSIC_LAB2 Teacher", "PHYSIC_LAB2"),
            slot("10:10", "10:55", "AINE301 Section: CR125 Teacher", "CR125"),
            slot("11:00", "11:45", "MATH225 Section:1 A-201 Teacher", "A-201"),
            slot("11:50", "12:35", "CMPE310 Section:1 Lab Teacher", "COMPUTER LAB 2"),
            slot("12:40", "13:25", "ARCH101 Section:1 Studio Teacher", "DESIGN STUDIO A"),
            FinalSlot(
                title = "ELEE426 Section: Teacher",
                location = "null",
                notes = "Teacher",
                start = LocalDateTime.parse("${date}T13:30"),
                end = LocalDateTime.parse("${date}T14:15")
            )
        )

        val study = FinalScheduleConverter.toStudySchedule(
            FinalSchedule(
                student = FinalStudent("1", "Test", "YAPAY ZEKA MÜHENDİSLİĞİ", "3", faculty = "MÜHENDİSLİK FAKÜLTESİ"),
                slots = slots,
                courses = emptyMap()
            ),
            LocalDate.of(2026, 9, 14),
            LocalDate.of(2027, 2, 7)
        )

        assertEquals(
            listOf(
                "Comp Lab 2",
                "Physics Lab 2",
                "CR125",
                "A-201",
                "Computer Lab 2",
                "Design Studio A",
                ""
            ),
            study.lessons.map { it.room }
        )
    }

    @Test
    fun `toStudySchedule strips main faculty and keeps concise prefix for outside faculties`() {
        val slots = listOf(
            FinalSlot(
                title = "AINE301 Section: CR125 Teacher",
                location = "MÜHENDİSLİK FAKÜLTESİ CR125",
                notes = "Teacher",
                start = LocalDateTime.parse("${date}T08:30"),
                end = LocalDateTime.parse("${date}T09:15")
            ),
            FinalSlot(
                title = "SOWO351 Section: KONF.SAL-1 Teacher",
                location = "EĞİTİM BİLİMLERİ FAKÜLTESİ KONF.SAL-1",
                notes = "Teacher",
                start = LocalDateTime.parse("${date}T09:20"),
                end = LocalDateTime.parse("${date}T10:05")
            ),
            FinalSlot(
                title = "LAW101 Section: AMFI 1 Teacher",
                location = "HUKUK FAKÜLTESİ AMFI 1",
                notes = "Teacher",
                start = LocalDateTime.parse("${date}T10:10"),
                end = LocalDateTime.parse("${date}T10:55")
            ),
            FinalSlot(
                title = "HLTH101 Section: LAB_3 Teacher",
                location = "SAĞLIK BİLİMLERİ FAKÜLTESİ LAB_3",
                notes = "Teacher",
                start = LocalDateTime.parse("${date}T11:00"),
                end = LocalDateTime.parse("${date}T11:45")
            )
        )

        // Default fallback when student faculty is blank is Engineering
        val defaultEngineeringStudy = FinalScheduleConverter.toStudySchedule(
            FinalSchedule(
                student = FinalStudent("1", "Test", "YAPAY ZEKA MÜHENDİSLİĞİ", "3"),
                slots = slots,
                courses = emptyMap()
            ),
            LocalDate.of(2026, 9, 14),
            LocalDate.of(2027, 2, 7)
        )
        assertEquals(
            listOf(
                "CR125",
                "Eğitim · Konf. Sal-1",
                "Hukuk · Amfi 1",
                "Sağlık · Lab 3"
            ),
            defaultEngineeringStudy.lessons.map { it.room }
        )

        // When student's own faculty is Education, Education is stripped and Engineering gets a prefix
        val educationStudentStudy = FinalScheduleConverter.toStudySchedule(
            FinalSchedule(
                student = FinalStudent("2", "Edu", "PSİKOLOJİK DANIŞMANLIK", "2", faculty = "EĞİTİM BİLİMLERİ FAKÜLTESİ"),
                slots = slots.take(2),
                courses = emptyMap()
            ),
            LocalDate.of(2026, 9, 14),
            LocalDate.of(2027, 2, 7)
        )
        assertEquals(
            listOf(
                "Mühendislik · CR125",
                "Konf. Sal-1"
            ),
            educationStudentStudy.lessons.map { it.room }
        )

        // Mixed-case Turkish faculty names and department-as-faculty fallback work cleanly
        assertEquals("CR125", FinalScheduleConverter.formatRoom("Mühendislik Fakültesi CR125"))
        assertEquals(
            "Eğitim · Konf. Sal-1",
            FinalScheduleConverter.formatRoom("Eğitim Bilimleri Fakültesi KONF.SAL-1")
        )
        val departmentFallbackStudy = FinalScheduleConverter.toStudySchedule(
            FinalSchedule(
                student = FinalStudent("3", "Edu", "EĞİTİM BİLİMLERİ FAKÜLTESİ", "2"),
                slots = slots.take(2),
                courses = emptyMap()
            ),
            LocalDate.of(2026, 9, 14),
            LocalDate.of(2027, 2, 7)
        )
        assertEquals(
            listOf("Mühendislik · CR125", "Konf. Sal-1"),
            departmentFallbackStudy.lessons.map { it.room }
        )
    }

    @Test
    fun `formatRoom splits Unicode letter words from digits and matches NFD-decomposed faculty names`() {
        assertEquals("Amfi 1", FinalScheduleConverter.formatRoom("MÜHENDİSLİK FAKÜLTESİ AMFİ1"))
        assertEquals("Atölye 3", FinalScheduleConverter.formatRoom("MÜHENDİSLİK FAKÜLTESİ ATÖLYE3"))

        // NFD-decomposed main faculty prefix or mainFaculty arg must still match NFC and be stripped
        val nfdFaculty = "MU\u0308HENDI\u0307SLI\u0307K FAKU\u0308LTESI\u0307"
        assertEquals("CR125", FinalScheduleConverter.formatRoom("$nfdFaculty CR125"))
        assertEquals("CR125", FinalScheduleConverter.formatRoom("MÜHENDİSLİK FAKÜLTESİ CR125", nfdFaculty))
    }
}
