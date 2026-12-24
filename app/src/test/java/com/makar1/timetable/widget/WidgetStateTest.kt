package com.makar1.timetable.widget

import com.makar1.timetable.data.DayEvents
import com.makar1.timetable.data.EveningPreviewSettings
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.WidgetSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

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

    @Test
    fun `encodeEveningSettings and decodeEveningSettings round-trip clamped sleep parameters`() {
        val custom = EveningPreviewSettings(
            enabled = false,
            sleepMinutes = 7 * 60 + 30,
            morningPrepMinutes = 45,
            windDownMinutes = 90,
            cutoffMinutesOfDay = 23 * 60 + 15
        )
        val encoded = WidgetState.encodeEveningSettings(custom)
        val decoded = WidgetState.decodeEveningSettings(encoded)

        assertEquals(450, decoded?.sleepMinutes)
        assertEquals(45, decoded?.morningPrepMinutes)
        assertEquals(90, decoded?.windDownMinutes)
        assertEquals(23 * 60 + 15, decoded?.cutoffMinutesOfDay)

        assertNull(WidgetState.decodeEveningSettings(null))
        assertNull(WidgetState.decodeEveningSettings(""))
        assertNull(WidgetState.decodeEveningSettings("broken"))
    }

    @Test
    fun `resolveHeaderSubtitle shows evening bedtime in TODAY mode when today is done and tomorrow is early`() {
        val zone = ZoneId.of("Europe/Bucharest")
        val now = ZonedDateTime.of(2026, 12, 18, 20, 0, 0, 0, zone)
        val todayDone = ScheduleEvent(
            id = "w1",
            kind = ScheduleEvent.KIND_WORK,
            title = "Стрижка",
            start = "2026-12-18T16:00",
            end = "2026-12-18T17:00"
        )
        val tomorrowEarly = ScheduleEvent(
            id = "s1",
            kind = ScheduleEvent.KIND_STUDY,
            title = "CS101",
            start = "2026-12-19T08:30",
            end = "2026-12-19T10:00"
        )
        val snapshot = WidgetSnapshot(
            date = "2026-12-18",
            events = listOf(todayDone),
            tomorrow = listOf(tomorrowEarly),
            week = listOf(
                DayEvents("2026-12-18", listOf(todayDone)),
                DayEvents("2026-12-19", listOf(tomorrowEarly))
            ),
            sonlineOk = true,
            lastSuccessfulSync = now.toInstant().toEpochMilli(),
            timezone = zone.id
        )
        val settings = EveningPreviewSettings(enabled = false)

        val subtitle = resolveHeaderSubtitle(snapshot, WidgetMode.TODAY, now, settings)
        assertEquals("Отбой ~23:30", subtitle?.text)
        assertEquals(HeaderSubtitleTone.BEDTIME, subtitle?.tone)

        // WEEK mode does not show tomorrow bedtime cue
        assertNull(resolveHeaderSubtitle(snapshot, WidgetMode.WEEK, now, settings))
    }

    @Test
    fun `resolveHeaderSubtitle hides bedtime when tomorrow is empty or late and preserves sync errors`() {
        val zone = ZoneId.of("Europe/Bucharest")
        val now = ZonedDateTime.of(2026, 12, 18, 20, 0, 0, 0, zone)
        val tomorrowLate = ScheduleEvent(
            id = "w2",
            kind = ScheduleEvent.KIND_WORK,
            title = "Стрижка",
            start = "2026-12-19T14:00",
            end = "2026-12-19T15:00"
        )
        val lateSnapshot = WidgetSnapshot(
            date = "2026-12-18",
            events = emptyList(),
            tomorrow = listOf(tomorrowLate),
            week = listOf(
                DayEvents("2026-12-18", emptyList()),
                DayEvents("2026-12-19", listOf(tomorrowLate))
            ),
            sonlineOk = true,
            lastSuccessfulSync = now.toInstant().toEpochMilli(),
            timezone = zone.id
        )
        assertNull(resolveHeaderSubtitle(lateSnapshot, WidgetMode.TODAY, now, EveningPreviewSettings()))

        // When sync failed AND bedtime is valid, both are shown with ERROR tone
        val tomorrowEarly = ScheduleEvent(
            id = "s1",
            kind = ScheduleEvent.KIND_STUDY,
            title = "CS101",
            start = "2026-12-19T08:30",
            end = "2026-12-19T10:00"
        )
        val offlineSnapshot = lateSnapshot.copy(
            tomorrow = listOf(tomorrowEarly),
            week = listOf(
                DayEvents("2026-12-18", emptyList()),
                DayEvents("2026-12-19", listOf(tomorrowEarly))
            ),
            sonlineOk = false,
            message = "Sonline: нет связи"
        )
        val combined = resolveHeaderSubtitle(offlineSnapshot, WidgetMode.TODAY, now, EveningPreviewSettings(enabled = false))
        assertEquals("Отбой ~23:30 · нет связи", combined?.text)
        assertEquals(HeaderSubtitleTone.ERROR, combined?.tone)
    }
}
