package com.makar1.timetable.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class FinalAttendanceParserTest {

    private fun loadFixture(name: String): String {
        val stream = requireNotNull(javaClass.classLoader?.getResourceAsStream(name)) {
            "Missing test resource: $name"
        }
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    @Test
    fun `parses anonymized std18 My Courses fixture with all 6 courses, Turkish statuses, and HTML entities`() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale("tr", "TR"))
            val html = loadFixture("std18_sample.html")

            val result = FinalAttendanceParser.parse(
                html = html,
                httpCode = 200,
                finalUrl = "https://sis.final.edu.tr/std18/Default.aspx",
                updatedAt = 1_700_000_000_000L,
                source = AttendanceSource.BASIC_AUTH
            )

            assertTrue("Expected Success, got $result", result is AttendanceParseResult.Success)
            val snapshot = (result as AttendanceParseResult.Success).snapshot
            assertEquals(1_700_000_000_000L, snapshot.updatedAt)
            assertEquals(AttendanceSource.BASIC_AUTH, snapshot.source)
            assertEquals(6, snapshot.items.size)

            assertEquals(
                listOf(
                    CourseAttendance("PHYS122", "PHYSICS-II", 37, AttendanceStatus.ABSENT, "2026", "Fall"),
                    CourseAttendance("MATH225", "DIFFERENTIAL EQUATIONS", 61, AttendanceStatus.ABSENT, "2026", "Fall"),
                    CourseAttendance("CMPE321", "MICROPROCESSORS", 21, AttendanceStatus.PRESENT, "2026", "Fall"),
                    CourseAttendance("AINE301", "BASIC SEARCH METHODS", 56, AttendanceStatus.ABSENT, "2026", "Fall"),
                    CourseAttendance("ELEE426", "EMBEDDED SYSTEMS", 58, AttendanceStatus.ABSENT, "2026", "Fall"),
                    CourseAttendance("SOWO351", "CAREER PLANNING", 42, AttendanceStatus.ABSENT, "2026", "Fall")
                ),
                snapshot.items
            )
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun `supports English statuses, HTML entities, percentage suffixes, and ignores lower Records of Course Attendance table`() {
        val html = """
            <!DOCTYPE html>
            <html><body>
            <table id="PnlDersler_grdDersler_DXMainTable">
              <tr id="PnlDersler_grdDersler_DXHeadersRow0">
                <td>Year</td><td>Semester</td><td>Faculty</td><td>Dept</td>
                <td>Course Code</td><td>Course Name</td><td>Class</td><td>Section</td>
                <td>Absentiseeim Percentage</td><td>Attendance Status</td>
              </tr>
              <tr id="PnlDersler_grdDersler_DXDataRow0">
                <td class="dxgv">2026</td>
                <td class="dxgv">Bahar</td>
                <td class="dxgv">Engineering</td>
                <td class="dxgv">Computer</td>
                <td class="dxgv">CMPE 101</td>
                <td class="dxgv">INTRO &amp; ALGO &#x2014; I</td>
                <td class="dxgv">1</td>
                <td class="dxgv">&nbsp;</td>
                <td class="dxgv">14%</td>
                <td class="dxgv">Present</td>
              </tr>
              <tr id="PnlDersler_grdDersler_DXDataRow1">
                <td class="dxgv">2026</td>
                <td class="dxgv">Spring</td>
                <td class="dxgv">Engineering</td>
                <td class="dxgv">Computer</td>
                <td class="dxgv">CMPE202</td>
                <td class="dxgv">DATA STRUCTURES</td>
                <td class="dxgv">2</td>
                <td class="dxgv">1</td>
                <td class="dxgv">30</td>
                <td class="dxgv">Absent</td>
              </tr>
              <tr id="PnlDersler_grdDersler_DXDataRow2">
                <td class="dxgv">2026</td>
                <td class="dxgv">G&#252;z</td>
                <td class="dxgv">Engineering</td>
                <td class="dxgv">Computer</td>
                <td class="dxgv">CMPE303</td>
                <td class="dxgv">SYSTEMS</td>
                <td class="dxgv">3</td>
                <td class="dxgv">&nbsp;</td>
                <td class="dxgv">0</td>
                <td class="dxgv">Devaml&#305;</td>
              </tr>
            </table>
            <table id="PnlDevamsizlik_grdDevamsizlik_DXMainTable">
              <tr id="PnlDevamsizlik_grdDevamsizlik_DXDataRow0">
                <td>2026-10-01</td><td>FAKE999</td><td>Justify</td><td>Reported</td>
                <td>FAKE999</td><td>SHOULD NOT PARSE</td><td>1</td><td>1</td><td>99</td><td>Absent</td>
              </tr>
            </table>
            </body></html>
        """.trimIndent()

        val result = FinalAttendanceParser.parse(html)
        assertTrue(result is AttendanceParseResult.Success)
        val items = (result as AttendanceParseResult.Success).snapshot.items
        assertEquals(3, items.size)
        assertEquals(
            CourseAttendance("CMPE 101", "INTRO & ALGO — I", 14, AttendanceStatus.PRESENT, "2026", "Spring"),
            items[0]
        )
        assertEquals(
            CourseAttendance("CMPE202", "DATA STRUCTURES", 30, AttendanceStatus.ABSENT, "2026", "Spring"),
            items[1]
        )
        assertEquals(
            CourseAttendance("CMPE303", "SYSTEMS", 0, AttendanceStatus.PRESENT, "2026", "Fall"),
            items[2]
        )
    }

    @Test
    fun `explicitly returns AuthRequired on HTTP 401 or 403, non-std18 redirect, Access Denied, reload script, or reCAPTCHA markers`() {
        val validHtml = loadFixture("std18_sample.html")

        assertTrue(FinalAttendanceParser.parse(validHtml, httpCode = 401) is AttendanceParseResult.AuthRequired)
        assertTrue(FinalAttendanceParser.parse(validHtml, httpCode = 403) is AttendanceParseResult.AuthRequired)
        assertTrue(
            FinalAttendanceParser.parse(
                html = validHtml,
                httpCode = 200,
                finalUrl = "https://sis.final.edu.tr/"
            ) is AttendanceParseResult.AuthRequired
        )

        val authPayloads = listOf(
            "<html><head><script>window.top.location.reload();</script></head><body>Access Denied...</body></html>",
            "<html><body>Access Denied</body></html>",
            "<html><head><script>window.top.location.reload();</script></head><body></body></html>",
            "<html><head><script src=\"https://www.google.com/recaptcha/api.js?render=explicit\"></script></head></html>",
            "<html><body><div class=\"g-recaptcha\"></div></body></html>",
            "<html><body><div id=\"myCaptcha\"></div></body></html>",
            "<html><body><input id=\"captchaId-inputEl\" /></body></html>",
            "<html><body><button id=\"btn_eDevletLogin\">Login</button></body></html>"
        )

        for (payload in authPayloads) {
            val res = FinalAttendanceParser.parse(
                html = payload,
                httpCode = 200,
                finalUrl = "https://sis.final.edu.tr/std18/Default.aspx"
            )
            assertTrue("Expected AuthRequired for: $payload, got $res", res is AttendanceParseResult.AuthRequired)
        }
    }

    @Test
    fun `returns InvalidFormat instead of silent empty list on unrecognized or blank HTML`() {
        assertTrue(FinalAttendanceParser.parse("") is AttendanceParseResult.InvalidFormat)
        assertTrue(FinalAttendanceParser.parse("<html><body>Maintenance</body></html>") is AttendanceParseResult.InvalidFormat)
    }

    @Test
    fun `returns InvalidFormat when table markers appear without main table and no rows extracted`() {
        val markerOnlyHtml = """
            <html><body>
              <h2>My Courses</h2>
              <p>Course Code and Attendance Status will appear here soon.</p>
            </body></html>
        """.trimIndent()

        val result = FinalAttendanceParser.parse(markerOnlyHtml)
        assertTrue("Expected InvalidFormat, got $result", result is AttendanceParseResult.InvalidFormat)

        val emptyMainTableHtml = """
            <html><body>
              <table id="PnlDersler_grdDersler_DXMainTable">
                <tr id="PnlDersler_grdDersler_DXHeadersRow0">
                  <td>Course Code</td><td>Attendance Status</td>
                </tr>
              </table>
            </body></html>
        """.trimIndent()
        val emptyTableResult = FinalAttendanceParser.parse(emptyMainTableHtml)
        assertTrue("Expected Success for empty main table, got $emptyTableResult", emptyTableResult is AttendanceParseResult.Success)
        assertEquals(0, (emptyTableResult as AttendanceParseResult.Success).snapshot.items.size)
    }

    @Test
    fun `recognizes uppercase Turkish DERS KODU and DEVAMSIZLIK markers`() {
        val html = """
            <html><body>
              <table>
                <tr>
                  <th>DERS KODU</th>
                  <th>DEVAMSIZLIK ORANI</th>
                </tr>
                <tr id="PnlDersler_grdDersler_DXDataRow0">
                  <td>2026</td><td>GÜZ</td><td>MÜH</td><td>BM</td>
                  <td>CMPE321</td><td>MICROPROCESSORS</td><td>3</td><td>1</td>
                  <td>15</td><td>DEVAMLI</td>
                </tr>
              </table>
            </body></html>
        """.trimIndent()

        val result = FinalAttendanceParser.parse(html)
        assertTrue("Expected Success, got $result", result is AttendanceParseResult.Success)
        val item = (result as AttendanceParseResult.Success).snapshot.items.single()
        assertEquals("CMPE321", item.courseCode)
        assertEquals(15, item.absenteeismPercent)
        assertEquals(AttendanceStatus.PRESENT, item.status)
    }

    @Test
    fun `classifies risk levels, formats display summaries, and normalizes course codes`() {
        val safe = CourseAttendance("PHYS122", "PHYSICS-II", 19, AttendanceStatus.PRESENT)
        val warnLow = CourseAttendance("CMPE321", "MICROPROCESSORS", 20, AttendanceStatus.PRESENT)
        val warnHigh = CourseAttendance("CMPE321", "MICROPROCESSORS", 29, AttendanceStatus.PRESENT)
        val alertThreshold = CourseAttendance("MATH225", "DIFF EQ", 30, AttendanceStatus.PRESENT)
        val alertAbsentLowPct = CourseAttendance("AINE301", "AI", 10, AttendanceStatus.ABSENT)
        val alertAbsentHighPct = CourseAttendance("PHYS122", "PHYSICS-II", 37, AttendanceStatus.ABSENT)
        val unknown = CourseAttendance("CS101", "INTRO", 15, AttendanceStatus.UNKNOWN)

        assertEquals(AttendanceRisk.NORMAL, safe.riskLevel())
        assertEquals(AttendanceRisk.WARNING, warnLow.riskLevel())
        assertEquals(AttendanceRisk.WARNING, warnHigh.riskLevel())
        assertEquals(AttendanceRisk.ALERT, alertThreshold.riskLevel())
        assertEquals(AttendanceRisk.ALERT, alertAbsentLowPct.riskLevel())
        assertEquals(AttendanceRisk.ALERT, alertAbsentHighPct.riskLevel())
        assertEquals(AttendanceRisk.NORMAL, unknown.riskLevel())

        assertEquals("Absence: 19% · Present", safe.formatSummary())
        assertEquals("Absence: 20% · Present", warnLow.formatSummary())
        assertEquals("Absence: 37% · Absent", alertAbsentHighPct.formatSummary())
        assertEquals("Absence: 15%", unknown.formatSummary())

        assertEquals("PHYS122", FinalAttendanceParser.normalizeCourseCode(" phys 122 "))
        assertEquals("CMPE321", FinalAttendanceParser.normalizeCourseCode("CMPE-321".replace("-", "")))
    }
}
