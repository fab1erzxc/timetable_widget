package com.makar1.timetable.util

import com.makar1.timetable.data.ExamEntry
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.WidgetSnapshot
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

    fun parse(value: String): LocalDateTime? = ScheduleEvent.parseDateTime(value)

    fun hhmm(value: String): String {
        val time = value.substringAfter('T', "")
        return if (time.length >= 5) time.take(5) else value.takeLast(5)
    }

    fun timeRange(event: ScheduleEvent): String = "${hhmm(event.start)} – ${hhmm(event.end)}"

    fun isCanceled(event: ScheduleEvent): Boolean = event.isCanceled

    fun isUpcoming(event: ScheduleEvent, now: LocalDateTime): Boolean =
        parse(event.end)?.isAfter(now) == true

    fun isActiveUpcoming(event: ScheduleEvent, now: LocalDateTime): Boolean =
        isUpcoming(event, now) && !isCanceled(event)

    fun recentPast(events: List<ScheduleEvent>, now: LocalDateTime): ScheduleEvent? =
        events.lastOrNull { !isUpcoming(it, now) && !isCanceled(it) }

    fun nearestEvent(snapshot: WidgetSnapshot, now: LocalDateTime): ScheduleEvent? {
        val fromWeek = snapshot.week.asSequence()
            .flatMap { it.events.asSequence() }
            .filter { isActiveUpcoming(it, now) }
            .minByOrNull { it.start }
        if (fromWeek != null) return fromWeek
        return (snapshot.events + snapshot.tomorrow)
            .filter { isActiveUpcoming(it, now) }
            .minByOrNull { it.start }
    }

    fun isOngoing(event: ScheduleEvent, now: LocalDateTime): Boolean {
        val start = parse(event.start) ?: return false
        val end = parse(event.end) ?: start
        return !now.isBefore(start) && now.isBefore(end)
    }

    /** Progress [0.04..0.96] when [event] is currently ongoing, or null otherwise. */
    fun eventProgress(event: ScheduleEvent, now: LocalDateTime): Float? {
        val start = parse(event.start) ?: return null
        val end = parse(event.end) ?: return null
        if (now.isBefore(start) || !now.isBefore(end)) return null
        val total = Duration.between(start, end).toMinutes().coerceAtLeast(1)
        val elapsed = Duration.between(start, now).toMinutes().coerceAtLeast(0)
        return (elapsed.toFloat() / total.toFloat()).coerceIn(0.04f, 0.96f)
    }

    /**
     * Picks up to [maxSlots] events prioritizing upcoming ones; if room remains, includes
     * at most 1 most recent past event in chronological order.
     */
    fun pickVisibleWithRecentPast(
        events: List<ScheduleEvent>,
        now: LocalDateTime,
        maxSlots: Int,
        excludeId: String? = null
    ): List<ScheduleEvent> {
        if (maxSlots <= 0) return emptyList()
        val pool = if (excludeId == null) events else events.filter { it.id != excludeId }
        val upcoming = pool.filter { isUpcoming(it, now) }
        if (upcoming.size >= maxSlots) return upcoming.take(maxSlots)
        val recentPast = recentPast(pool, now)
        return if (recentPast != null) listOf(recentPast) + upcoming else upcoming
    }

    enum class TimelineSlot { FREE, STUDY, WORK }

    private const val TIMELINE_START_MIN = 8 * 60
    private const val TIMELINE_END_MIN = 23 * 60
    private const val TIMELINE_BUCKET_MIN = 30
    const val TIMELINE_SLOT_COUNT = 30

    /** Maps a day's events onto 30 half-hour buckets (08:00–23:00) for week timeline bars. */
    fun buildTimelineSlots(events: List<ScheduleEvent>): List<TimelineSlot> {
        val slots = MutableList(TIMELINE_SLOT_COUNT) { TimelineSlot.FREE }
        for (event in events) {
            if (isCanceled(event)) continue
            val start = parse(event.start) ?: continue
            val end = parse(event.end) ?: start
            val sMin = start.hour * 60 + start.minute
            val eMin = (end.hour * 60 + end.minute).coerceAtLeast(sMin + 1)

            val firstIdx: Int
            val lastIdx: Int
            when {
                eMin <= TIMELINE_START_MIN -> {
                    firstIdx = 0
                    lastIdx = 0
                }
                sMin >= TIMELINE_END_MIN -> {
                    firstIdx = TIMELINE_SLOT_COUNT - 1
                    lastIdx = TIMELINE_SLOT_COUNT - 1
                }
                else -> {
                    val sClamped = sMin.coerceIn(TIMELINE_START_MIN, TIMELINE_END_MIN - 1)
                    val eClamped = eMin.coerceIn(sClamped + 1, TIMELINE_END_MIN)
                    firstIdx = ((sClamped - TIMELINE_START_MIN) / TIMELINE_BUCKET_MIN)
                        .coerceIn(0, TIMELINE_SLOT_COUNT - 1)
                    lastIdx = ((eClamped - TIMELINE_START_MIN - 1) / TIMELINE_BUCKET_MIN)
                        .coerceIn(firstIdx, TIMELINE_SLOT_COUNT - 1)
                }
            }

            val kind = if (event.isStudy) TimelineSlot.STUDY else TimelineSlot.WORK
            for (i in firstIdx..lastIdx) {
                if (slots[i] == TimelineSlot.FREE || kind == TimelineSlot.WORK) {
                    slots[i] = kind
                }
            }
        }
        return slots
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

    fun kindLabel(event: ScheduleEvent): String = when {
        event.isExam -> "Экзамен"
        event.isStudy -> "Учёба"
        else -> "Работа"
    }

    /** Secondary line for widget event rows, preserving an explicit exam marker when needed. */
    fun eventRowMetaLine(event: ScheduleEvent, showClient: Boolean): String? {
        val base = metaLine(event, showClient, includeClientInLine = false)
        if (!event.isExam) return base
        return if (base.isNullOrBlank()) "Экзамен" else "Экзамен · $base"
    }

    /** Right-hand label: room for study, client (if enabled) or employee for work. */
    fun rightLabel(event: ScheduleEvent, showClient: Boolean): String? {
        if (event.isStudy) return event.location?.takeIf { it.isNotBlank() }
        if (showClient) {
            event.client?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return event.location?.takeIf { it.isNotBlank() }
    }

    /** Right-hand label for widget event rows; preserves an explicit exam marker on single-line/past rows. */
    fun eventRowRightLabel(
        event: ScheduleEvent,
        showClient: Boolean,
        hasMetaLine: Boolean,
        past: Boolean = false,
        canceled: Boolean = isCanceled(event)
    ): String? {
        val base = when {
            canceled -> "отмена"
            past -> "прошло"
            else -> rightLabel(event, showClient)
        }
        if (!event.isExam || (hasMetaLine && !past && !canceled)) return base
        return if (base.isNullOrBlank()) "Экзамен" else "Экзамен · $base"
    }

    fun compactTimeHeader(event: ScheduleEvent): String =
        if (event.isExam) "${hhmm(event.start)} · Экзамен" else hhmm(event.start)

    fun compactRowTitle(event: ScheduleEvent): String =
        if (event.isExam) "Экз. · ${displayTitle(event)}" else displayTitle(event)

    fun examDateAndTime(exam: ExamEntry): String {
        val timeRange = if (exam.end.isNotBlank() && exam.end != exam.start) {
            "${exam.start} – ${exam.end}"
        } else {
            exam.start
        }
        return "${dayLabelShort(exam.date)} · $timeRange"
    }

    fun examDisplayTitle(exam: ExamEntry): String =
        listOfNotNull(exam.courseCode.ifBlank { null }, exam.title.ifBlank { null }).joinToString(" · ")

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
        val kind = kindLabel(event)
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
        val exams = events.count { it.isExam }
        val study = events.count { it.isStudy && !it.isExam }
        val work = events.count { !it.isStudy && !isCanceled(it) }
        val parts = ArrayList<String>(3)
        if (exams > 0) parts += "$exams ${plural(exams, "экзамен", "экзамена", "экзаменов")}"
        if (study > 0) parts += "$study ${plural(study, "занятие", "занятия", "занятий")}"
        if (work > 0) parts += "$work ${plural(work, "запись", "записи", "записей")}"
        if (parts.isEmpty()) return "${events.size} отм."
        return parts.joinToString(" · ")
    }

    fun countsCompact(events: List<ScheduleEvent>): String {
        if (events.isEmpty()) return "—"
        val exams = events.count { it.isExam }
        val study = events.count { it.isStudy && !it.isExam }
        val work = events.count { !it.isStudy && !isCanceled(it) }
        val parts = ArrayList<String>(3)
        if (exams > 0) parts += "${exams}э"
        if (study > 0) parts += "${study}п"
        if (work > 0) parts += "${work}с"
        return when {
            parts.size > 1 -> parts.joinToString(" · ")
            exams > 0 -> "$exams экз."
            study > 0 -> "$study ${plural(study, "пара", "пары", "пар")}"
            work > 0 -> "$work ${plural(work, "смена", "смены", "смен")}"
            else -> "${events.size} отм."
        }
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

    private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val DATE_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM HH:mm")

    fun formatTime(epochMillis: Long): String =
        TIME_FORMATTER.format(
            java.time.Instant.ofEpochMilli(epochMillis).atZone(java.time.ZoneId.systemDefault())
        )

    fun formatDateTime(
        epochMillis: Long,
        zoneId: java.time.ZoneId = java.time.ZoneId.systemDefault()
    ): String =
        DATE_TIME_FORMATTER.format(
            java.time.Instant.ofEpochMilli(epochMillis).atZone(zoneId)
        )
}
