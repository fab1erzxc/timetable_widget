package com.makar1.timetable.util

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

object TimeUtils {
    internal val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

    fun zone(name: String?): ZoneId = runCatching { ZoneId.of(name ?: "") }
        .getOrDefault(ZoneId.systemDefault())

    fun parseDate(value: String): LocalDate? = runCatching { LocalDate.parse(value, DATE) }.getOrNull()

    internal fun mondayOf(date: LocalDate): LocalDate =
        date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /** 1-based week number counted from the anchor Monday. */
    fun weekNumber(anchor: LocalDate, date: LocalDate): Int {
        val a = mondayOf(anchor)
        val d = mondayOf(date)
        return (ChronoUnit.WEEKS.between(a, d) + 1).toInt()
    }

    /** Normalizes "9:00" or "09:00:00" into strict "HH:mm"; returns null on malformed values. */
    fun normalizeHhmm(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split(':')
        if (parts.size < 2) return null
        val hourPart = parts[0]
        val minPart = parts[1]
        if (hourPart.length !in 1..2 || minPart.length != 2 || !minPart.all { it.isDigit() }) return null
        val hour = hourPart.toIntOrNull() ?: return null
        val minute = minPart.toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return "${hour.toString().padStart(2, '0')}:$minPart"
    }
}
