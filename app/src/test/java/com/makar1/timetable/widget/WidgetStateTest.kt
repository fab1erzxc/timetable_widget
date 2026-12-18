package com.makar1.timetable.widget

import com.makar1.timetable.data.WidgetSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetStateTest {

    @Test
    fun `freshestSnapshot prefers newer calendar date even when updatedAt matches`() {
        val yesterdayState = WidgetSnapshot(date = "2026-12-04", updatedAt = 1000L)
        val midnightSeed = WidgetSnapshot(date = "2026-12-05", updatedAt = 1000L)

        assertEquals("2026-12-05", freshestSnapshot(yesterdayState, midnightSeed).date)
        assertEquals("2026-12-05", freshestSnapshot(midnightSeed, yesterdayState).date)
    }

    @Test
    fun `freshestSnapshot compares updatedAt when calendar dates match`() {
        val older = WidgetSnapshot(date = "2026-12-05", updatedAt = 1000L, message = "old")
        val newer = WidgetSnapshot(date = "2026-12-05", updatedAt = 2000L, message = "new")

        assertEquals("new", freshestSnapshot(newer, older).message)
        assertEquals("new", freshestSnapshot(older, newer).message)
    }

    @Test
    fun `WidgetMode exposes only TODAY and WEEK and falls back legacy TWO_DAYS to TODAY`() {
        assertEquals(listOf(WidgetMode.TODAY, WidgetMode.WEEK), WidgetMode.entries)
        assertEquals(WidgetMode.TODAY, WidgetMode.from("TWO_DAYS"))
        assertEquals(WidgetMode.TODAY, WidgetMode.from("TODAY"))
        assertEquals(WidgetMode.WEEK, WidgetMode.from("WEEK"))
        assertEquals(WidgetMode.TODAY, WidgetMode.from("unknown"))
        assertEquals(WidgetMode.TODAY, WidgetMode.from(""))
    }

    @Test
    fun `syncIsStale checks lastSuccessfulSync and falls back to updatedAt for legacy cache`() {
        val threeHoursMs = 3L * 60 * 60 * 1000L
        val oneHourMs = 1L * 60 * 60 * 1000L
        val now = 10_000_000_000L

        val staleAfterOfflineRebuild = WidgetSnapshot(
            updatedAt = now - 60_000L,
            lastSuccessfulSync = now - threeHoursMs
        )
        assertTrue(syncIsStale(staleAfterOfflineRebuild, now))

        val freshSync = WidgetSnapshot(
            updatedAt = now - 60_000L,
            lastSuccessfulSync = now - oneHourMs
        )
        assertFalse(syncIsStale(freshSync, now))

        val legacyStaleCache = WidgetSnapshot(
            updatedAt = now - threeHoursMs,
            lastSuccessfulSync = 0L,
            sonlineOk = true
        )
        assertTrue(syncIsStale(legacyStaleCache, now))

        val legacyFreshCache = WidgetSnapshot(
            updatedAt = now - oneHourMs,
            lastSuccessfulSync = 0L,
            sonlineOk = true
        )
        assertFalse(syncIsStale(legacyFreshCache, now))

        val neverSynced = WidgetSnapshot(
            updatedAt = now - threeHoursMs,
            lastSuccessfulSync = 0L,
            sonlineOk = false
        )
        assertFalse(syncIsStale(neverSynced, now))
    }
}
