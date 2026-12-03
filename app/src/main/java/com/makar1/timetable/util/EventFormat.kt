package com.makar1.timetable.util

import com.makar1.timetable.data.ScheduleEvent
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Formatting helpers shared by both the Glance widget and the in-app schedule UI.
 */
object EventFormat {

    private val COURSE_CODE_REGEX = Regex("^([A-Z]{2,6}\\d{3,4}[A-Z]?)\\s+(.+)$")
    private val ROMAN_NUMERALS = setOf("I", "II", "III", "IV", "V", "VI", "VII", "VIII")
    private val UPPER_ACRONYMS = setOf("AI", "IT", "OS", "DB", "UI", "UX", "OOP", "CAD", "API", "SQL", "HTTP", "ML", "IOT", "3D")
    private val SMALL_WORDS = setOf("and", "of", "in", "to", "for", "with", "on", "at", "by", "or", "the")

    private val MONTHS_SHORT = arrayOf(
        "янв", "фев", "мар", "апр", "мая", "июн",
        "июл", "авг", "сен", "окт", "ноя", "дек"
    )

    private val MONTHS_FULL = arrayOf(
        "января", "февраля", "марта", "апреля", "мая", "июня",
        "июля", "августа", "сентября", "октября", "ноября", "декабря"
    )

    fun parse(value: String): LocalDateTime? =
        runCatching { LocalDateTime.parse(value) }.getOrNull()

    fun hhmm(value: String): String {
        val time = value.substringAfter('T', "")
        return if (time.length >= 5) time.take(5) else value.takeLast(5)
    }

    fun timeRange(event: ScheduleEvent): String = "${hhmm(event.start)} – ${hhmm(event.end)}"

    fun isCanceled(event: ScheduleEvent): Boolean =
        event.statusCode == 25 || event.statusCode == 30

    fun isUpcoming(event: ScheduleEvent, now: LocalDateTime): Boolean =
        parse(event.end)?.isAfter(now) == true

    fun isOngoing(event: ScheduleEvent, now: LocalDateTime): Boolean {
        val start = parse(event.start) ?: return false
        val end = parse(event.end) ?: start
        return !now.isBefore(start) && now.isBefore(end)
    }

    /**
     * Splits Final-style uppercase titles like "ELEE426 EMBEDDED SYSTEMS" into
     * readable ("Embedded Systems", "ELEE426"). Preserves mixed-case titles as-is.
     */
    fun splitStudyTitle(raw: String): Pair<String, String?> {
        val trimmed = raw.trim()
        val match = COURSE_CODE_REGEX.matchEntire(trimmed) ?: return formatAllCapsIfNeeded(trimmed) to null
        val code = match.groupValues[1]
        val rest = match.groupValues[2].trim()
        return formatAllCapsIfNeeded(rest) to code
    }

    private fun formatAllCapsIfNeeded(text: String): String {
        val letters = text.filter { it.isLetter() }
        if (letters.isEmpty() || letters.any { it.isLowerCase() }) return text
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        return words.mapIndexed { index, word ->
            formatToken(word, isFirst = index == 0)
        }.joinToString(" ")
    }

    private fun formatToken(token: String, isFirst: Boolean): String {
        if (token.contains('-')) {
            return token.split('-').mapIndexed { idx, part ->
                formatToken(part, isFirst = isFirst && idx == 0)
            }.joinToString("-")
        }
        val upper = token.uppercase()
        if (upper in ROMAN_NUMERALS || upper in UPPER_ACRONYMS) return upper
        val lower = token.lowercase()
        if (!isFirst && lower in SMALL_WORDS) return lower
        return lower.replaceFirstChar { it.titlecase() }
    }

    fun displayTitle(event: ScheduleEvent): String =
        if (event.isStudy) splitStudyTitle(event.title).first else event.title

    fun courseCode(event: ScheduleEvent): String? =
        if (event.isStudy) splitStudyTitle(event.title).second else null

    /** Concise secondary line: course code / teacher for study, comment / status for work. */
    fun metaLine(
        event: ScheduleEvent,
        showClient: Boolean,
        includeClientInLine: Boolean = false
    ): String? {
        val parts = ArrayList<String>(3)
        if (event.isStudy) {
            courseCode(event)?.let { parts += it }
            event.subtitle?.takeIf { it.isNotBlank() }?.let { parts += it }
        } else {
            if (isCanceled(event)) {
                parts += event.statusText?.takeIf { it.isNotBlank() } ?: "Отменена"
            }
            if (includeClientInLine && showClient) {
                event.client?.takeIf { it.isNotBlank() }?.let { parts += it }
            }
            event.subtitle?.takeIf { it.isNotBlank() }?.let { parts += it }
        }
        return parts.joinToString(" · ").ifBlank { null }
    }

    /** Right-hand label: room for study, client (if enabled) or employee for work. */
    fun rightLabel(event: ScheduleEvent, showClient: Boolean): String? {
        if (event.isStudy) return event.location?.takeIf { it.isNotBlank() }
        if (showClient) {
            event.client?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return event.location?.takeIf { it.isNotBlank() }
    }

    fun countdown(event: ScheduleEvent, now: LocalDateTime): String {
        if (isCanceled(event)) return "отменена"
        val start = parse(event.start) ?: return ""
        val end = parse(event.end) ?: start
        if (!now.isBefore(start) && now.isBefore(end)) {
            val rem = Duration.between(now, end).toMinutes()
            return when {
                rem < 1 -> "заканчивается"
                rem < 60 -> "идёт · ещё $rem мин"
                else -> "идёт · до ${hhmm(event.end)}"
            }
        }
        if (!now.isBefore(end)) return "прошло"

        val minutes = Duration.between(now, start).toMinutes()
        return when {
            minutes < 1 -> "сейчас"
            minutes < 60 -> "через $minutes мин"
            minutes < 24 * 60 -> {
                val h = minutes / 60
                val m = minutes % 60
                if (m == 0L) "через $h ч" else "через $h ч $m м"
            }
            else -> {
                val days = minutes / (24 * 60)
                val h = (minutes % (24 * 60)) / 60
                if (h == 0L) "через $days д" else "через $days д $h ч"
            }
        }
    }

    fun countdownShort(event: ScheduleEvent, now: LocalDateTime): String {
        if (isCanceled(event)) return "отмена"
        val start = parse(event.start) ?: return ""
        val end = parse(event.end) ?: start
        if (!now.isBefore(start) && now.isBefore(end)) return "сейчас"
        if (!now.isBefore(end)) return "прошло"
        val minutes = Duration.between(now, start).toMinutes()
        return when {
            minutes < 1 -> "сейчас"
            minutes < 60 -> "$minutes мин"
            minutes < 24 * 60 -> "${minutes / 60} ч"
            else -> "${minutes / (24 * 60)} д"
        }
    }

    fun categoryLabel(event: ScheduleEvent, today: String): String {
        val kind = if (event.isStudy) "Учёба" else "Работа"
        val date = event.start.take(10)
        val tomorrow = runCatching { LocalDate.parse(today).plusDays(1).toString() }.getOrDefault("")
        return when (date) {
            today -> kind
            tomorrow -> "$kind · Завтра"
            else -> "$kind · ${shortDate(date)}"
        }
    }

    fun dayLabelShort(iso: String): String {
        val date = runCatching { LocalDate.parse(iso) }.getOrNull() ?: return "Сегодня"
        return "${weekdayShort(date)}, ${date.dayOfMonth} ${MONTHS_SHORT[date.monthValue - 1]}"
    }

    fun dayLabelFull(iso: String): String {
        val date = runCatching { LocalDate.parse(iso) }.getOrNull() ?: return "Сегодня"
        return "${weekdayFull(date)}, ${date.dayOfMonth} ${MONTHS_FULL[date.monthValue - 1]}"
    }

    fun shortDate(iso: String): String {
        val date = runCatching { LocalDate.parse(iso) }.getOrNull() ?: return "—"
        return "${date.dayOfMonth} ${MONTHS_SHORT[date.monthValue - 1]}"
    }

    fun weekdayShort(date: LocalDate?): String {
        if (date == null) return "—"
        return when (date.dayOfWeek.value) {
            1 -> "Пн"
            2 -> "Вт"
            3 -> "Ср"
            4 -> "Чт"
            5 -> "Пт"
            6 -> "Сб"
            else -> "Вс"
        }
    }

    private fun weekdayFull(date: LocalDate): String = when (date.dayOfWeek.value) {
        1 -> "Понедельник"
        2 -> "Вторник"
        3 -> "Среда"
        4 -> "Четверг"
        5 -> "Пятница"
        6 -> "Суббота"
        else -> "Воскресенье"
    }

    fun countsLabel(events: List<ScheduleEvent>): String {
        if (events.isEmpty()) return "—"
        val study = events.count { it.isStudy }
        val work = events.count { !it.isStudy && !isCanceled(it) }
        val parts = ArrayList<String>(2)
        if (study > 0) parts += "$study ${plural(study, "пара", "пары", "пар")}"
        if (work > 0) parts += "$work ${plural(work, "смена", "смены", "смен")}"
        if (parts.isEmpty()) return "${events.size} отм."
        return parts.joinToString(" · ")
    }

    fun countsCompact(events: List<ScheduleEvent>): String {
        if (events.isEmpty()) return "—"
        val study = events.count { it.isStudy }
        val work = events.count { !it.isStudy && !isCanceled(it) }
        if (study > 0 && work > 0) return "${study}п · ${work}с"
        if (study > 0) return "$study ${plural(study, "пара", "пары", "пар")}"
        if (work > 0) return "$work ${plural(work, "смена", "смены", "смен")}"
        return "${events.size} отм."
    }

    fun daySpan(events: List<ScheduleEvent>): String? {
        val active = events.filterNot { isCanceled(it) }
        val list = active.ifEmpty { events }
        val first = list.firstOrNull() ?: return null
        val last = list.lastOrNull() ?: return null
        return "${hhmm(first.start)} – ${hhmm(last.end)}"
    }

    private fun plural(n: Int, one: String, few: String, many: String): String {
        val mod10 = n % 10
        val mod100 = n % 100
        return when {
            mod10 == 1 && mod100 != 11 -> one
            mod10 in 2..4 && mod100 !in 12..14 -> few
            else -> many
        }
    }

    fun formatTime(epochMillis: Long): String =
        DateTimeFormatter.ofPattern("HH:mm").format(
            java.time.Instant.ofEpochMilli(epochMillis).atZone(java.time.ZoneId.systemDefault())
        )
}
