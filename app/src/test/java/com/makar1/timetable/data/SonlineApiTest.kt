package com.makar1.timetable.data

import com.makar1.timetable.util.EventFormat
import com.makar1.timetable.util.TimeUtils
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SonlineApiTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `normalizeHhmm pads single-digit hours and strips seconds`() {
        assertEquals("09:00", TimeUtils.normalizeHhmm("9:00"))
        assertEquals("09:00", TimeUtils.normalizeHhmm("09:00"))
        assertEquals("09:05", TimeUtils.normalizeHhmm(" 9:05:30 "))
        assertEquals("17:30", TimeUtils.normalizeHhmm("17:30:00"))
        assertNull(TimeUtils.normalizeHhmm(""))
        assertNull(TimeUtils.normalizeHhmm("null"))
        assertNull(TimeUtils.normalizeHhmm("24:00"))
        assertNull(TimeUtils.normalizeHhmm("9:5"))
    }

    @Test
    fun `sanitizeJsonText and cleanSonlinePrice reject literal null and zero prices`() {
        assertEquals("", sanitizeJsonText("null"))
        assertEquals("fallback", sanitizeJsonText("null", "fallback"))
        assertEquals("Саша", sanitizeJsonText("Саша"))

        assertNull(cleanSonlinePrice("null"))
        assertNull(cleanSonlinePrice(""))
        assertNull(cleanSonlinePrice("0"))
        assertNull(cleanSonlinePrice("0.00"))
        assertNull(cleanSonlinePrice("0.0"))
        assertEquals("32", cleanSonlinePrice("32.00"))
        assertEquals("32.50", cleanSonlinePrice("32.50"))
    }

    @Test
    fun `buildSonlineEvent normalizes 9-00 time and strips null fields`() {
        val event = buildSonlineEvent(
            orderId = "123",
            rawDate = "null",
            fallbackDate = "2026-12-04",
            rawFrom = "9:00",
            rawTo = "9:45",
            status = 10,
            statusText = null,
            rawClientName = "null",
            rawPhone = "null",
            serviceNames = listOf("Стрижка мужская"),
            rawComment = "null",
            rawPrice = "null",
            employeeName = null,
            staffName = null
        )

        assertNotNull(event)
        event!!
        assertEquals("2026-12-04T09:00", event.start)
        assertEquals("2026-12-04T09:45", event.end)
        assertNotNull(EventFormat.parse(event.start))
        assertNotNull(EventFormat.parse(event.end))
        assertNull(event.client)
        assertNull(event.subtitle)
        assertNull(event.price)
        assertEquals("Стрижка мужская", event.title)
        assertEquals("123", event.sourceOrderId)
    }

    @Test
    fun `buildSonlineEvent returns null when start time is missing or invalid`() {
        val missing = buildSonlineEvent(
            orderId = "123",
            rawDate = "2026-12-04",
            fallbackDate = "2026-12-04",
            rawFrom = "null",
            rawTo = "10:00",
            status = 10,
            statusText = null,
            rawClientName = "Саша",
            rawPhone = "",
            serviceNames = emptyList(),
            rawComment = "",
            rawPrice = "30",
            employeeName = null,
            staffName = null
        )
        assertNull(missing)
    }

    @Test
    fun `extractCurrencySymbol reads lang place currency_symbol, falls back to currency code and euro`() {
        val api = SonlineApi()
        val withPlaceSymbol = """{"currency":"EUR","place":{"currency_symbol":"₺"}}"""
        val withCodeOnly = """{"currency":"USD","place":{}}"""

        assertEquals("₺", api.extractCurrencySymbol(withPlaceSymbol))
        assertEquals("$", api.extractCurrencySymbol(withCodeOnly))
        assertEquals("€", api.extractCurrencySymbol(""))
    }

    @Test
    fun `buildSonlineEvent preserves fullComment without 50-char truncation and normalized clientPhone while keeping compact subtitle`() {
        val longComment = "Первая строка комментария с важной заметкой для мастера\nВторая строка: попросил оставить длину сверху 4 см."
        val event = buildSonlineEvent(
            orderId = "456",
            rawDate = "2026-12-05",
            fallbackDate = "2026-12-05",
            rawFrom = "14:00",
            rawTo = "15:00",
            status = 10,
            statusText = "Подтверждена",
            rawClientName = "Алексей",
            rawPhone = "  +90 533   123-45-67  ",
            serviceNames = listOf("Стрижка мужская"),
            rawComment = "  $longComment  ",
            rawPrice = "45.00",
            employeeName = "Мастер",
            staffName = "Мастер"
        )

        assertNotNull(event)
        event!!
        assertEquals(longComment, event.fullComment)
        assertEquals("+90 533 123-45-67", event.clientPhone)
        assertEquals(
            longComment.replace("\n", " ").take(50),
            event.subtitle
        )
    }

    @Test
    fun `buildSonlineEvent sets null fullComment and clientPhone when missing or non-numeric`() {
        val event = buildSonlineEvent(
            orderId = "457",
            rawDate = "2026-12-05",
            fallbackDate = "2026-12-05",
            rawFrom = "15:00",
            rawTo = "16:00",
            status = 10,
            statusText = null,
            rawClientName = "Иван",
            rawPhone = "---",
            serviceNames = listOf("Борода"),
            rawComment = "   ",
            rawPrice = "20",
            employeeName = null,
            staffName = null
        )

        assertNotNull(event)
        event!!
        assertNull(event.fullComment)
        assertNull(event.clientPhone)
    }

    @Test
    fun `ScheduleEvent deserializes legacy snapshot JSON without fullComment and clientPhone`() {
        val legacyJson = """
            {
              "id": "work-10-2026-12-05-14:00",
              "kind": "WORK",
              "title": "Стрижка",
              "subtitle": "Короткий коммент",
              "client": "Алексей",
              "start": "2026-12-05T14:00",
              "end": "2026-12-05T15:00",
              "price": "40"
            }
        """.trimIndent()

        val decoded = json.decodeFromString<ScheduleEvent>(legacyJson)

        assertEquals("work-10-2026-12-05-14:00", decoded.id)
        assertEquals("Короткий коммент", decoded.subtitle)
        assertNull(decoded.fullComment)
        assertNull(decoded.clientPhone)
    }
}
