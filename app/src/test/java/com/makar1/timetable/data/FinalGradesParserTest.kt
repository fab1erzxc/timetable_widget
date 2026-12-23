package com.makar1.timetable.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class FinalGradesParserTest {

    @Test
    fun `parseGradeItem extracts name and score, preserving zero and treating blank as null`() {
        assertEquals(GradeItem("Midterm", "77"), FinalGradesParser.parseGradeItem("Midterm <br/> 77"))
        assertEquals(GradeItem("Activity", "0"), FinalGradesParser.parseGradeItem("Activity <br/> 0"))
        assertEquals(GradeItem("Final", null), FinalGradesParser.parseGradeItem("Final <br/> "))
        assertEquals(GradeItem("Resit", "70"), FinalGradesParser.parseGradeItem("Bütünleme <br/> 70"))
        assertNull(FinalGradesParser.parseGradeItem(null))
        assertNull(FinalGradesParser.parseGradeItem("   "))
    }

    @Test
    fun `parseSnapshot deduplicates by Id, extracts GANO, semester, grade components and HarfNotKarsilik`() {
        val studentJson = """
            {
              "success": true,
              "data": {
                "AdiSoyadi": "ALI VELI",
                "OgrenciGano": 3.7,
                "OgrenciGanoAkts": 3.78
              }
            }
        """.trimIndent()
        val coursesJson = """
            {
              "success": true,
              "data": [
                {
                  "Id": 101,
                  "OgretimYiliAdi": "2026-2027",
                  "OgretimDonemiAdi": "Güz",
                  "DersKodu": "AINE301",
                  "DersAdi": "BASIC SEARCH METHODS",
                  "Vize1Adi": "Midterm <br/> 77",
                  "Vize2Adi": null,
                  "FinalAdi": "Final <br/> ",
                  "HarfNotKarsilik": null
                },
                {
                  "Id": 102,
                  "OgretimYiliAdi": "2026-2027",
                  "OgretimDonemiAdi": "Güz",
                  "DersKodu": "PHYS122",
                  "DersAdi": "PHYSICS-II",
                  "Vize1Adi": "Midterm <br/> 35",
                  "Vize3Adi": "Activity <br/> 0",
                  "Vize10Adi": "Lab <br/> 90",
                  "FinalAdi": "Final <br/> 85",
                  "ButunlemeAdi": "Bütünleme <br/> ",
                  "EkSinavAdi": "Ek Sınav <br/> 95",
                  "HarfNotKarsilik": "BA"
                },
                {
                  "Id": 102,
                  "OgretimYiliAdi": "2026-2027",
                  "OgretimDonemiAdi": "Güz",
                  "DersKodu": "PHYS122",
                  "DersAdi": "PHYSICS-II DUPLICATE",
                  "Vize1Adi": "Midterm <br/> 99"
                }
              ]
            }
        """.trimIndent()

        val snapshot = FinalGradesParser.parseSnapshot(studentJson, coursesJson)

        assertEquals("ALI VELI", snapshot.studentName)
        assertEquals("3.70", snapshot.gano)
        assertEquals("3.78", snapshot.ganoEcts)
        assertEquals("2026-2027 · Fall", snapshot.semesterLabel)
        assertEquals(2, snapshot.courses.size)

        val first = snapshot.courses[0]
        assertEquals(101L, first.id)
        assertEquals("AINE301", first.code)
        assertEquals("BASIC SEARCH METHODS", first.title)
        assertEquals(listOf(GradeItem("Midterm", "77"), GradeItem("Final", null)), first.items)
        assertNull(first.letterGrade)

        val second = snapshot.courses[1]
        assertEquals(102L, second.id)
        assertEquals("PHYSICS-II", second.title)
        assertEquals(
            listOf(
                GradeItem("Midterm", "35"),
                GradeItem("Activity", "0"),
                GradeItem("Lab", "90"),
                GradeItem("Final", "85"),
                GradeItem("Extra Exam", "95")
            ),
            second.items
        )
        assertEquals("BA", second.letterGrade)
    }

    @Test
    fun `parseSnapshot throws payment ApiException when SIS requires tuition payment`() {
        val studentJson = """{"success":true,"data":{"AdiSoyadi":"ALI VELI","OgrenciGano":3.2}}"""
        val coursesJson = """{"success":false,"message":"Öğretim ücretinizi ödeyiniz.","data":null}"""

        val error = assertThrows(ApiException::class.java) {
            FinalGradesParser.parseSnapshot(studentJson, coursesJson)
        }
        assertEquals("final-payment", error.code)
    }

    @Test
    fun `standardizes Turkish component names with numbering and semester labels to English even under Turkish locale`() {
        val previousLocale = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale("tr", "TR"))

            assertEquals(GradeItem("Midterm", "80"), FinalGradesParser.parseGradeItem("Vize <br/> 80"))
            assertEquals(GradeItem("Midterm 2", "65"), FinalGradesParser.parseGradeItem("Vize2 <br/> 65"))
            assertEquals(GradeItem("Midterm 3", "70"), FinalGradesParser.parseGradeItem("Midterm3 <br/> 70"))
            assertEquals(GradeItem("Project", "0"), FinalGradesParser.parseGradeItem("Proje <br/> 0"))
            assertEquals(GradeItem("Resit", "72"), FinalGradesParser.parseGradeItem("Bütünleme <br/> 72"))
            assertEquals(GradeItem("Extra Exam", "95"), FinalGradesParser.parseGradeItem("Ek Sınav <br/> 95"))
            assertEquals(GradeItem("Quiz 1", "0"), FinalGradesParser.parseGradeItem("Kısa Sınav 1 <br/> 0"))
            assertEquals(GradeItem("Quiz 2", "85"), FinalGradesParser.parseGradeItem("Kısa Sınav2 <br/> 85"))
            assertEquals(GradeItem("Assignment 1", "0"), FinalGradesParser.parseGradeItem("Ödev 1 <br/> 0"))
            assertEquals(GradeItem("Attendance", "0"), FinalGradesParser.parseGradeItem("Devam <br/> 0"))
            assertEquals(GradeItem("Attendance", "100"), FinalGradesParser.parseGradeItem("Katılım <br/> 100"))
            assertEquals(GradeItem("Lab 1", "90"), FinalGradesParser.parseGradeItem("Uygulama 1 <br/> 90"))
            assertEquals(GradeItem("Lab", "0"), FinalGradesParser.parseGradeItem("Laboratuvar <br/> 0"))
            assertEquals(GradeItem("Activity", "0"), FinalGradesParser.parseGradeItem("Activity <br/> 0"))

            val studentJson = """{"success":true,"data":{"AdiSoyadi":"ALI VELI","OgrenciGano":3.77}}"""
            val semesters = listOf(
                "Güz" to "Fall",
                "Bahar" to "Spring",
                "Yaz" to "Summer",
                "Yaz Okulu" to "Summer"
            )
            for ((rawSemester, expectedEnglish) in semesters) {
                val coursesJson = """
                    {
                      "success": true,
                      "data": [
                        {
                          "Id": 1,
                          "OgretimYiliAdi": "2026-2027",
                          "OgretimDonemiAdi": "$rawSemester",
                          "DersKodu": "CS101",
                          "DersAdi": "INTRO",
                          "Vize1Adi": "Vize <br/> 88"
                        }
                      ]
                    }
                """.trimIndent()
                val snapshot = FinalGradesParser.parseSnapshot(studentJson, coursesJson)
                assertEquals("2026-2027 · $expectedEnglish", snapshot.semesterLabel)
                assertEquals(expectedEnglish, snapshot.courses.single().semester)
            }
        } finally {
            java.util.Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun `discards broken unnamed numeric slots, hides empty or zero template slots, keeps named zero slots, and reveals active scores`() {
        // Broken unnamed slots without <br/>
        assertNull(FinalGradesParser.parseGradeItem("0"))
        assertNull(FinalGradesParser.parseGradeItem("  0.0 "))
        assertNull(FinalGradesParser.parseGradeItem("-"))

        // Empty or zero template slots are hidden
        assertNull(FinalGradesParser.parseGradeItem("Vize2 <br/> 0"))
        assertNull(FinalGradesParser.parseGradeItem("Vize10 <br/> "))
        assertNull(FinalGradesParser.parseGradeItem("Midterm2 <br/> 0"))
        assertNull(FinalGradesParser.parseGradeItem("Midterm 7 <br/> 0.0"))
        assertNull(FinalGradesParser.parseGradeItem("Bütünleme <br/> "))
        assertNull(FinalGradesParser.parseGradeItem("Resit <br/> 0"))
        assertNull(FinalGradesParser.parseGradeItem("Ek Sınav <br/> "))
        assertNull(FinalGradesParser.parseGradeItem("Extra Exam <br/> 0"))

        // Template slots reappear automatically once a real score > 0 arrives
        assertEquals(GradeItem("Midterm 2", "65"), FinalGradesParser.parseGradeItem("Vize2 <br/> 65"))
        assertEquals(GradeItem("Midterm 10", "0.5"), FinalGradesParser.parseGradeItem("Midterm10 <br/> 0.5"))
        assertEquals(GradeItem("Resit", "70"), FinalGradesParser.parseGradeItem("Bütünleme <br/> 70"))
        assertEquals(GradeItem("Extra Exam", "88"), FinalGradesParser.parseGradeItem("Ek Sınav <br/> 88"))

        // First Midterm, Final, and all real named components stay visible even when 0 or blank
        assertEquals(GradeItem("Midterm", null), FinalGradesParser.parseGradeItem("Vize <br/> "))
        assertEquals(GradeItem("Midterm", "0"), FinalGradesParser.parseGradeItem("Vize <br/> 0"))
        assertEquals(GradeItem("Midterm 1", "0"), FinalGradesParser.parseGradeItem("Midterm 1 <br/> 0"))
        assertEquals(GradeItem("Final", null), FinalGradesParser.parseGradeItem("Final <br/> "))
        assertEquals(GradeItem("Quiz 1", "0"), FinalGradesParser.parseGradeItem("Quiz 1 <br/> 0"))
        assertEquals(GradeItem("Project", "0"), FinalGradesParser.parseGradeItem("Proje <br/> 0"))
        assertEquals(GradeItem("Activity", "0"), FinalGradesParser.parseGradeItem("Activity <br/> 0"))
        assertEquals(GradeItem("Attendance", "0"), FinalGradesParser.parseGradeItem("Attendance <br/> 0"))

        // Real SIS patterns: SOWO351 (9x "0"), MATH225 (Vize2..7: 0 + Proje: 0), ELEE426 (Midterm2..7: 0)
        val studentJson = """{"success":true,"data":{"AdiSoyadi":"ALI VELI","OgrenciGano":3.77}}"""
        val coursesJson = """
            {
              "success": true,
              "data": [
                {
                  "Id": 1011143150,
                  "OgretimYiliAdi": "2026-2027",
                  "OgretimDonemiAdi": "Güz",
                  "DersKodu": "SOWO351",
                  "DersAdi": "CAREER PLANNING",
                  "Vize1Adi": "Vize <br/> 100",
                  "Vize2Adi": "0",
                  "Vize3Adi": "0",
                  "Vize4Adi": "0",
                  "Vize5Adi": "0",
                  "Vize6Adi": "0",
                  "Vize7Adi": "0",
                  "Vize8Adi": "0",
                  "Vize9Adi": "0",
                  "Vize10Adi": "0",
                  "FinalAdi": "Final <br/> ",
                  "ButunlemeAdi": "Bütünleme <br/> "
                },
                {
                  "Id": 1011143146,
                  "OgretimYiliAdi": "2026-2027",
                  "OgretimDonemiAdi": "Güz",
                  "DersKodu": "MATH225",
                  "DersAdi": "DIFFERENTIAL EQUATIONS",
                  "Vize1Adi": "Midterm <br/> 58",
                  "Vize2Adi": "Quiz 1 <br/> 0",
                  "Vize3Adi": "Quiz 2 <br/> 0",
                  "Vize4Adi": "Proje <br/> 0",
                  "Vize5Adi": "Vize2 <br/> 0",
                  "Vize6Adi": "Vize3 <br/> 0",
                  "Vize7Adi": "Vize4 <br/> 0",
                  "Vize8Adi": "Vize5 <br/> 0",
                  "Vize9Adi": "Vize6 <br/> 0",
                  "Vize10Adi": "Vize7 <br/> 0",
                  "FinalAdi": "Final <br/> ",
                  "ButunlemeAdi": "Resit <br/> "
                },
                {
                  "Id": 1011143155,
                  "OgretimYiliAdi": "2026-2027",
                  "OgretimDonemiAdi": "Güz",
                  "DersKodu": "ELEE426",
                  "DersAdi": "EMBEDDED SYSTEMS",
                  "Vize1Adi": "Midterm <br/> 77",
                  "Vize2Adi": "Quiz <br/> 90",
                  "Vize3Adi": "Attendance <br/> 0",
                  "Vize4Adi": "Project <br/> 0",
                  "Vize5Adi": "Midterm2 <br/> 0",
                  "Vize6Adi": "Midterm3 <br/> 0",
                  "Vize7Adi": "Midterm4 <br/> 0",
                  "Vize8Adi": "Midterm5 <br/> 0",
                  "Vize9Adi": "Midterm6 <br/> 0",
                  "Vize10Adi": "Midterm7 <br/> 0",
                  "FinalAdi": "Final <br/> ",
                  "ButunlemeAdi": "Bütünleme <br/> "
                }
              ]
            }
        """.trimIndent()

        val snapshot = FinalGradesParser.parseSnapshot(studentJson, coursesJson)
        val byCode = snapshot.courses.associateBy { it.code }

        assertEquals(
            listOf(GradeItem("Midterm", "100"), GradeItem("Final", null)),
            byCode.getValue("SOWO351").items
        )
        assertEquals(
            listOf(
                GradeItem("Midterm", "58"),
                GradeItem("Quiz 1", "0"),
                GradeItem("Quiz 2", "0"),
                GradeItem("Project", "0"),
                GradeItem("Final", null)
            ),
            byCode.getValue("MATH225").items
        )
        assertEquals(
            listOf(
                GradeItem("Midterm", "77"),
                GradeItem("Quiz", "90"),
                GradeItem("Attendance", "0"),
                GradeItem("Project", "0"),
                GradeItem("Final", null)
            ),
            byCode.getValue("ELEE426").items
        )
    }

    @Test
    fun `normalizeSnapshot upgrades legacy cached Turkish snapshots cleanly`() {
        val legacy = FinalGradesSnapshot(
            studentName = "ALI VELI",
            gano = "3.77",
            semesterLabel = "2026-2027 · Güz",
            courses = listOf(
                CourseGrades(
                    id = 1L,
                    code = "SOWO351",
                    title = "CAREER PLANNING",
                    year = "2026-2027",
                    semester = "Güz",
                    items = listOf(
                        GradeItem("Vize", "100"),
                        GradeItem("0", null),
                        GradeItem("Vize2", "0"),
                        GradeItem("Proje", "0"),
                        GradeItem("Final", null),
                        GradeItem("Bütünleme", null)
                    )
                )
            )
        )

        val cleaned = FinalGradesParser.normalizeSnapshot(legacy)
        assertEquals("2026-2027 · Fall", cleaned.semesterLabel)
        val course = cleaned.courses.single()
        assertEquals("Fall", course.semester)
        assertEquals(
            listOf(
                GradeItem("Midterm", "100"),
                GradeItem("Project", "0"),
                GradeItem("Final", null)
            ),
            course.items
        )
    }
}
