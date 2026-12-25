package com.makar1.timetable

import com.makar1.timetable.data.AttendanceRisk
import com.makar1.timetable.data.AttendanceStatus
import com.makar1.timetable.data.CourseAttendance
import com.makar1.timetable.data.CourseMatcher
import com.makar1.timetable.data.DayEvents
import com.makar1.timetable.data.IncomeCalculator
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.StudyException
import com.makar1.timetable.data.StudySchedule
import com.makar1.timetable.data.StudyScheduleMutations
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.util.EventFormat
import com.makar1.timetable.util.TimeUtils
import com.makar1.timetable.widget.WidgetMode
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToInt

enum class EventFilter { ALL, STUDY, WORK }

data class AttendanceRiskBadge(
    val risk: AttendanceRisk,
    val label: String
) {
    companion object {
        fun from(attendance: CourseAttendance): AttendanceRiskBadge? {
            val risk = attendance.riskLevel()
            if (risk == AttendanceRisk.NORMAL) return null
            val label = if (attendance.status == AttendanceStatus.ABSENT) {
                "${attendance.absenteeismPercent}% · Absent"
            } else {
                "${attendance.absenteeismPercent}%"
            }
            return AttendanceRiskBadge(risk = risk, label = label)
        }
    }
}

data class ScheduleDaySection(
    val title: String,
    val countText: String,
    val events: List<ScheduleEvent>,
    val attendanceBadges: Map<String, AttendanceRiskBadge> = emptyMap(),
    val date: String = "",
    val isStudyHoliday: Boolean = false,
    val canceledStudyLessons: List<StudyException> = emptyList()
) {
    fun attendanceBadgeFor(event: ScheduleEvent): AttendanceRiskBadge? = attendanceBadges[event.id]
}

data class ScheduleProjection(
    val sections: List<ScheduleDaySection>,
    val isEmpty: Boolean,
    val emptyTitle: String,
    val emptySubtitle: String,
    val activeProgressByEventId: Map<String, Int> = emptyMap(),
    val autoScrollTargetEventId: String? = null,
    val currencySymbol: String = IncomeCalculator.DEFAULT_CURRENCY_SYMBOL,
    val privacyModeEnabled: Boolean = false
) {
    fun workCardPriceText(event: ScheduleEvent): String? {
        if (event.isStudy) return null
        val rawPrice = event.price?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return if (privacyModeEnabled) {
            IncomeCalculator.maskedMoney(currencySymbol)
        } else {
            rawPrice
        }
    }
}

/**
 * Returns the completion percentage (`0..100`) for a currently ongoing, non-canceled [event]
 * at [now], or `null` when [event] is canceled, not yet started, already finished, or invalid.
 */
fun eventProgressPercent(event: ScheduleEvent, now: LocalDateTime): Int? {
    if (EventFormat.isCanceled(event)) return null
    val start = EventFormat.parse(event.start) ?: return null
    val end = EventFormat.parse(event.end) ?: return null
    if (now.isBefore(start) || !now.isBefore(end)) return null
    val totalSeconds = Duration.between(start, end).seconds
    if (totalSeconds <= 0L) return null
    val elapsedSeconds = Duration.between(start, now).seconds.coerceAtLeast(0L)
    return ((elapsedSeconds.toDouble() / totalSeconds.toDouble()) * 100.0)
        .roundToInt()
        .coerceIn(0, 100)
}

/** Projects [snapshot] into day sections for the app's Schedule tab according to [mode] and [filter]. */
fun projectSchedule(
    snapshot: WidgetSnapshot,
    mode: WidgetMode,
    filter: EventFilter,
    masterSharePercent: Int = IncomeCalculator.DEFAULT_SHARE_PERCENT,
    currencySymbol: String = IncomeCalculator.DEFAULT_CURRENCY_SYMBOL,
    attendanceByCourse: Map<String, CourseAttendance> = emptyMap(),
    now: LocalDateTime? = null,
    privacyModeEnabled: Boolean = false,
    studySchedule: StudySchedule? = null
): ScheduleProjection {
    val days: List<DayEvents> = when (mode) {
        WidgetMode.TODAY -> {
            val tomorrowDate = snapshot.tomorrow.firstOrNull()?.start?.take(10)
                ?: runCatching { LocalDate.parse(snapshot.date).plusDays(1).toString() }.getOrDefault("")
            listOf(
                DayEvents(snapshot.date, snapshot.events),
                DayEvents(tomorrowDate, snapshot.tomorrow)
            )
        }
        WidgetMode.WEEK -> snapshot.week.ifEmpty {
            listOf(DayEvents(snapshot.date, snapshot.events))
        }
    }

    val sections = days.mapIndexed { index, day ->
        val filtered = day.events.filter { event ->
            when (filter) {
                EventFilter.ALL -> true
                EventFilter.STUDY -> event.isStudy
                EventFilter.WORK -> !event.isStudy
            }
        }
        val baseCount = if (filtered.isEmpty()) "Свободно" else EventFormat.countsLabel(filtered)
        val dayIncomeCents = if (filter != EventFilter.STUDY) {
            IncomeCalculator.dayMasterIncomeCents(filtered, masterSharePercent)
        } else {
            0L
        }
        val countText = if (dayIncomeCents > 0L) {
            "$baseCount · +${IncomeCalculator.formatMoney(dayIncomeCents, currencySymbol, masked = privacyModeEnabled)}"
        } else {
            baseCount
        }
        val badges = if (attendanceByCourse.isEmpty()) {
            emptyMap()
        } else {
            buildMap {
                for (event in filtered) {
                    if (!event.isStudy || event.isExam) continue
                    val attendance = CourseMatcher.matchAttendance(event, attendanceByCourse) ?: continue
                    val badge = AttendanceRiskBadge.from(attendance) ?: continue
                    put(event.id, badge)
                }
            }
        }
        val isStudyHoliday = filter != EventFilter.WORK &&
            studySchedule != null &&
            day.date.isNotBlank() &&
            studySchedule.holidays.contains(day.date)
        val canceledStudyLessons = if (filter != EventFilter.WORK && studySchedule != null && !isStudyHoliday && day.date.isNotBlank()) {
            purelyCanceledExceptionsForDate(studySchedule, day.date)
        } else {
            emptyList()
        }
        ScheduleDaySection(
            title = formatDaySectionTitle(day.date, snapshot.date, mode, index),
            countText = countText,
            events = filtered,
            attendanceBadges = badges,
            date = day.date,
            isStudyHoliday = isStudyHoliday,
            canceledStudyLessons = canceledStudyLessons
        )
    }

    val activeProgressByEventId = if (now == null) {
        emptyMap()
    } else {
        buildMap {
            for (section in sections) {
                for (event in section.events) {
                    val percent = eventProgressPercent(event, now)
                    if (percent != null) {
                        put(event.id, percent)
                    }
                }
            }
        }
    }

    val autoScrollTargetEventId = if (now == null) {
        null
    } else {
        findAutoScrollTargetEventId(sections, snapshot.date, now)
    }

    return ScheduleProjection(
        sections = sections,
        isEmpty = sections.all { it.events.isEmpty() },
        emptyTitle = "Событий не найдено",
        emptySubtitle = "В выбранном периоде и фильтре пусто.",
        activeProgressByEventId = activeProgressByEventId,
        autoScrollTargetEventId = autoScrollTargetEventId,
        currencySymbol = currencySymbol,
        privacyModeEnabled = privacyModeEnabled
    )
}

private fun findAutoScrollTargetEventId(
    sections: List<ScheduleDaySection>,
    todayDate: String,
    now: LocalDateTime
): String? {
    val todaySection = sections.firstOrNull { section ->
        todayDate.isNotBlank() && section.date == todayDate
    } ?: return null

    val ongoing = todaySection.events.firstOrNull { event ->
        !EventFormat.isCanceled(event) && EventFormat.isOngoing(event, now)
    }
    if (ongoing != null) return ongoing.id

    return todaySection.events.firstOrNull { event ->
        EventFormat.isActiveUpcoming(event, now)
    }?.id
}

private fun formatDaySectionTitle(
    dayDate: String,
    todayDate: String,
    mode: WidgetMode,
    index: Int
): String = when {
    mode == WidgetMode.TODAY && index == 1 ->
        if (dayDate.isBlank()) "Завтра" else "Завтра · ${EventFormat.dayLabelFull(dayDate)}"
    (mode == WidgetMode.TODAY && index == 0) || (dayDate.isNotBlank() && dayDate == todayDate) ->
        if (dayDate.isBlank()) "Сегодня" else "Сегодня · ${EventFormat.dayLabelFull(dayDate)}"
    else -> EventFormat.dayLabelFull(dayDate)
}

private fun purelyCanceledExceptionsForDate(
    schedule: StudySchedule,
    dateKey: String
): List<StudyException> {
    val dayExceptions = schedule.exceptions.filter { it.date == dateKey }
    if (dayExceptions.isEmpty()) return emptyList()
    val date = TimeUtils.parseDate(dateKey)
    val regularStarts = if (date != null) {
        StudyScheduleMutations.regularLessonStartsOnDate(schedule, date)
    } else {
        emptySet()
    }
    val activeStarts = dayExceptions
        .filter { !it.canceled && it.start.isNotBlank() }
        .map { TimeUtils.normalizeHhmm(it.start) ?: it.start.trim().take(5) }
        .toSet()
    val movedActiveCountsByTitle = mutableMapOf<String, Int>()
    for (ex in dayExceptions) {
        if (ex.canceled) continue
        val start = TimeUtils.normalizeHhmm(ex.start) ?: ex.start.trim().take(5)
        if (start.isNotBlank() && start in regularStarts) continue
        val titleKey = ex.title.trim().lowercase()
        if (titleKey.isNotBlank()) {
            movedActiveCountsByTitle[titleKey] = (movedActiveCountsByTitle[titleKey] ?: 0) + 1
        }
    }
    return dayExceptions.filter { ex ->
        if (!ex.canceled) return@filter false
        val start = TimeUtils.normalizeHhmm(ex.start) ?: ex.start.trim().take(5)
        if (start.isNotBlank() && start in activeStarts) return@filter false
        val titleKey = ex.title.trim().lowercase()
        val remainingMoved = if (titleKey.isNotBlank()) movedActiveCountsByTitle[titleKey] ?: 0 else 0
        if (remainingMoved > 0) {
            movedActiveCountsByTitle[titleKey] = remainingMoved - 1
            return@filter false
        }
        true
    }
}
