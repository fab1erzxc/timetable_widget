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
        assertEquals(GradeItem("Bütünleme", null), FinalGradesParser.parseGradeItem("Bütünleme <br/>"))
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
        assertEquals("2026-2027 · Güz", snapshot.semesterLabel)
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
                GradeItem("Bütünleme", null),
                GradeItem("Ek Sınav", "95")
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
}
