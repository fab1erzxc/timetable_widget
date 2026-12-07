package com.makar1.timetable.work

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class RefreshSchedulerTest {

    @Test
    fun `nextMidnightMillis targets next calendar day shortly after midnight`() {
        val zone = ZoneId.of("Europe/Bucharest")
        val evening = ZonedDateTime.of(2026, 12, 4, 23, 59, 50, 0, zone)
        val expected = ZonedDateTime.of(2026, 12, 5, 0, 0, 1, 0, zone)

        assertEquals(expected.toInstant().toEpochMilli(), RefreshScheduler.nextMidnightMillis(evening))
    }

    @Test
    fun `nextMidnightMillis advances a full day when called right after midnight`() {
        val zone = ZoneId.of("Europe/Bucharest")
        val justAfterMidnight = ZonedDateTime.of(2026, 12, 5, 0, 0, 1, 0, zone)
        val expected = ZonedDateTime.of(2026, 12, 6, 0, 0, 1, 0, zone)

        assertEquals(
            expected.toInstant().toEpochMilli(),
            RefreshScheduler.nextMidnightMillis(justAfterMidnight)
        )
    }

    @Test
    fun `nextMidnightMillis respects timezone offset across DST change`() {
        val zone = ZoneId.of("Europe/Bucharest")
        val beforeDst = ZonedDateTime.of(2026, 3, 28, 22, 0, 0, 0, zone)
        val trigger = Instant.ofEpochMilli(RefreshScheduler.nextMidnightMillis(beforeDst)).atZone(zone)

        assertEquals(2026, trigger.year)
        assertEquals(3, trigger.monthValue)
        assertEquals(29, trigger.dayOfMonth)
        assertEquals(0, trigger.hour)
        assertEquals(0, trigger.minute)
    }
}
