package com.makar1.timetable.util

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

object TimeUtils {
    val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    val HUMAN_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM, EEEE", java.util.Locale("ru"))
    val HUMAN_SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", java.util.Locale("ru"))

    fun zone(name: String?): ZoneId = runCatching { ZoneId.of(name ?: "") }
        .getOrDefault(ZoneId.systemDefault())

    fun parseDate(value: String): LocalDate? = runCatching { LocalDate.parse(value, DATE) }.getOrNull()

    fun parseDateTime(date: String, time: String): LocalDateTime? {
        val d = parseDate(date) ?: return null
        val t = runCatching { LocalTime.parse(time.take(5), TIME) }.getOrNull() ?: return null
        return LocalDateTime.of(d, t)
    }

    fun iso(date: LocalDate, time: String): String =
        LocalDateTime.of(date, LocalTime.parse(time.take(5))).toString()

    fun mondayOf(date: LocalDate): LocalDate =
        date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /** 1-based week number counted from the anchor Monday. */
    fun weekNumber(anchor: LocalDate, date: LocalDate): Int {
        val a = mondayOf(anchor)
        val d = mondayOf(date)
        return (ChronoUnit.WEEKS.between(a, d) + 1).toInt()
    }

    fun nowIn(zone: ZoneId): LocalDateTime = LocalDateTime.now(zone)

    fun epochToLocal(epochMillis: Long, zone: ZoneId): LocalDateTime =
        LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), zone)

    fun humanDate(date: LocalDate): String = date.format(HUMAN_DATE)

    fun dayStart(date: LocalDate, zone: ZoneId): Long =
        date.atStartOfDay(zone).toInstant().toEpochMilli()
}
