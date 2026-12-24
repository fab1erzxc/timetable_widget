package com.makar1.timetable.data

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

data class WorkDepartureSettings(
    val enabled: Boolean = true,
    val leadMinutes: Int = DEFAULT_LEAD_MINUTES
) {
    val effectiveLeadMinutes: Int
        get() = clampLeadMinutes(leadMinutes)

    companion object {
        const val DEFAULT_LEAD_MINUTES = 20
        const val MIN_LEAD_MINUTES = 5
        const val MAX_LEAD_MINUTES = 90
        const val MIN_BREAK_MINUTES = 60L

        fun clampLeadMinutes(value: Int): Int =
            value.coerceIn(MIN_LEAD_MINUTES, MAX_LEAD_MINUTES)
    }
}

data class WorkDepartureReminder(
    val eventId: String,
    val title: String,
    val client: String?,
    val eventStart: LocalDateTime,
    val triggerAt: ZonedDateTime,
    val leadMinutes: Int
) {
    val triggerAtMillis: Long get() = triggerAt.toInstant().toEpochMilli()
}

data class ExamReminderSettings(
    val enabled: Boolean = true,
    val leadMinutes: Int = DEFAULT_LEAD_MINUTES
) {
    val effectiveLeadMinutes: Int
        get() = clampLeadMinutes(leadMinutes)

    companion object {
        const val DEFAULT_LEAD_MINUTES = 60
        const val MIN_LEAD_MINUTES = 15
        const val MAX_LEAD_MINUTES = 180

        fun clampLeadMinutes(value: Int): Int =
            value.coerceIn(MIN_LEAD_MINUTES, MAX_LEAD_MINUTES)
    }
}

data class ExamReminder(
    val eventId: String,
    val title: String,
    val room: String?,
    val eventStart: LocalDateTime,
    val triggerAt: ZonedDateTime,
    val leadMinutes: Int
) {
    val triggerAtMillis: Long get() = triggerAt.toInstant().toEpochMilli()
    val dedupKey: String get() = ScheduleNotificationPlanner.examReminderKey(eventId, eventStart)
}

data class EveningPreviewSettings(
    val enabled: Boolean = true,
    val sleepMinutes: Int = DEFAULT_SLEEP_MINUTES,
    val morningPrepMinutes: Int = DEFAULT_MORNING_PREP_MINUTES,
    val windDownMinutes: Int = DEFAULT_WIND_DOWN_MINUTES,
    val cutoffMinutesOfDay: Int = DEFAULT_CUTOFF_MINUTES
) {
    val effectiveSleepMinutes: Int
        get() = clampSleepMinutes(sleepMinutes)

    val effectiveMorningPrepMinutes: Int
        get() = clampMorningPrepMinutes(morningPrepMinutes)

    val effectiveWindDownMinutes: Int
        get() = clampWindDownMinutes(windDownMinutes)

    val effectiveCutoffMinutes: Int
        get() = clampCutoffMinutes(cutoffMinutesOfDay)

    val cutoffTime: LocalTime
        get() = LocalTime.of(effectiveCutoffMinutes / 60, effectiveCutoffMinutes % 60)

    companion object {
        const val DEFAULT_SLEEP_MINUTES = 8 * 60
        const val MIN_SLEEP_MINUTES = 4 * 60
        const val MAX_SLEEP_MINUTES = 12 * 60

        const val DEFAULT_MORNING_PREP_MINUTES = 60
        const val MIN_MORNING_PREP_MINUTES = 0
        const val MAX_MORNING_PREP_MINUTES = 4 * 60

        const val DEFAULT_WIND_DOWN_MINUTES = 2 * 60
        const val MIN_WIND_DOWN_MINUTES = 0
        const val MAX_WIND_DOWN_MINUTES = 4 * 60

        const val DEFAULT_CUTOFF_MINUTES = 22 * 60
        const val MIN_CUTOFF_MINUTES = 18 * 60
        const val MAX_CUTOFF_MINUTES = 23 * 60 + 59

        fun clampSleepMinutes(value: Int): Int =
            value.coerceIn(MIN_SLEEP_MINUTES, MAX_SLEEP_MINUTES)

        fun clampMorningPrepMinutes(value: Int): Int =
            value.coerceIn(MIN_MORNING_PREP_MINUTES, MAX_MORNING_PREP_MINUTES)

        fun clampWindDownMinutes(value: Int): Int =
            value.coerceIn(MIN_WIND_DOWN_MINUTES, MAX_WIND_DOWN_MINUTES)

        fun clampCutoffMinutes(value: Int): Int =
            value.coerceIn(MIN_CUTOFF_MINUTES, MAX_CUTOFF_MINUTES)

        fun formatCutoff(minutesOfDay: Int): String {
            val clamped = clampCutoffMinutes(minutesOfDay)
            return "%02d:%02d".format(clamped / 60, clamped % 60)
        }

        fun parseCutoff(raw: String): Int? {
            val trimmed = raw.trim()
            val parts = trimmed.split(':')
            if (parts.size != 2) return null
            val hour = parts[0].toIntOrNull() ?: return null
            val minute = parts[1].toIntOrNull() ?: return null
            if (hour !in 0..23 || minute !in 0..59) return null
            val total = hour * 60 + minute
            return total.takeIf { it in MIN_CUTOFF_MINUTES..MAX_CUTOFF_MINUTES }
        }

        fun formatHours(minutes: Int): String {
            val hours = minutes / 60.0
            val formatted = "%.2f".format(java.util.Locale.US, hours)
            return formatted.trimEnd('0').trimEnd('.')
        }

        fun parseHoursToMinutes(raw: String, minMinutes: Int, maxMinutes: Int): Int? {
            val normalized = raw.trim().replace(',', '.')
            val hours = normalized.toDoubleOrNull() ?: return null
            if (!hours.isFinite()) return null
            val minutes = (hours * 60.0).roundToInt()
            return minutes.takeIf { it in minMinutes..maxMinutes }
        }
    }
}

data class EveningSleepPreview(
    val targetDate: LocalDate,
    val triggerAt: ZonedDateTime,
    val firstEvent: ScheduleEvent,
    val events: List<ScheduleEvent>,
    val bedtime: LocalTime?
) {
    val eventCount: Int get() = events.size
    val includeSleepAdvice: Boolean get() = bedtime != null
    val triggerAtMillis: Long get() = triggerAt.toInstant().toEpochMilli()
}

/**
 * Pure domain planner that computes upcoming local notification triggers from a [WidgetSnapshot].
 */
object ScheduleNotificationPlanner {

    fun nextWorkDeparture(
        snapshot: WidgetSnapshot,
        settings: WorkDepartureSettings,
        now: ZonedDateTime,
        lastNotifiedKey: String? = null
    ): WorkDepartureReminder? =
        planWorkDepartures(snapshot, settings, now)
            .firstOrNull { workDepartureKey(it.eventId, it.eventStart) != lastNotifiedKey }

    fun workDepartureKey(eventId: String, start: LocalDateTime): String = "$eventId|$start"

    fun workDepartureKey(eventId: String, rawStart: String): String {
        val parsed = runCatching { LocalDateTime.parse(rawStart.trim()) }.getOrNull()
        return if (parsed != null) "$eventId|$parsed" else "$eventId|${rawStart.trim()}"
    }

    private val EXAM_KEY_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun examReminderKey(eventId: String, start: LocalDateTime): String =
        "$eventId|${start.toLocalDate()}|${start.toLocalTime().format(EXAM_KEY_TIME_FMT)}"

    fun examReminderKey(eventId: String, rawStart: String): String {
        val parsed = runCatching { LocalDateTime.parse(rawStart.trim()) }.getOrNull()
        return if (parsed != null) examReminderKey(eventId, parsed) else "$eventId|${rawStart.trim()}"
    }

    fun nextExamReminder(
        snapshot: WidgetSnapshot,
        settings: ExamReminderSettings,
        now: ZonedDateTime,
        notifiedKeys: Set<String> = emptySet()
    ): ExamReminder? =
        planExamReminders(snapshot, settings, now)
            .firstOrNull { it.dedupKey !in notifiedKeys }

    fun planExamReminders(
        snapshot: WidgetSnapshot,
        settings: ExamReminderSettings,
        now: ZonedDateTime
    ): List<ExamReminder> {
        if (!settings.enabled) return emptyList()
        val leadMinutes = settings.effectiveLeadMinutes
        val seenKeys = HashSet<String>()
        val reminders = ArrayList<ExamReminder>()

        for (dayEvents in resolveDays(snapshot)) {
            val activeExams = dayEvents
                .filter { it.isExam && !it.isCanceled && it.startDateTime() != null }
                .sortedWith(
                    compareBy<ScheduleEvent> { it.startDateTime() }
                        .thenBy { it.endDateTime() ?: it.startDateTime() }
                        .thenBy { it.id }
                )
            for (exam in activeExams) {
                val start = exam.startDateTime()!!
                val key = examReminderKey(exam.id, start)
                if (!seenKeys.add(key)) continue
                val triggerAt = start.minusMinutes(leadMinutes.toLong()).atZone(now.zone)
                if (triggerAt.isAfter(now)) {
                    reminders += ExamReminder(
                        eventId = exam.id,
                        title = exam.title,
                        room = exam.location?.trim()?.ifBlank { null },
                        eventStart = start,
                        triggerAt = triggerAt,
                        leadMinutes = leadMinutes
                    )
                }
            }
        }

        return reminders.sortedWith(
            compareBy<ExamReminder> { it.triggerAt }
                .thenBy { it.eventStart }
                .thenBy { it.eventId }
        )
    }

    fun findActiveExam(
        snapshot: WidgetSnapshot,
        eventId: String,
        expectedStart: String
    ): ScheduleEvent? {
        if (eventId.isBlank()) return null
        val parsedExpected = expectedStart.trim().takeIf { it.isNotBlank() }?.let {
            runCatching { LocalDateTime.parse(it) }.getOrNull()
        }
        return resolveDays(snapshot)
            .asSequence()
            .flatten()
            .firstOrNull { event ->
                event.isExam &&
                    !event.isCanceled &&
                    event.id == eventId &&
                    matchesStart(event, expectedStart, parsedExpected)
            }
    }

    fun resolveDueExamReminder(
        snapshot: WidgetSnapshot,
        eventId: String,
        expectedStart: String,
        now: ZonedDateTime,
        notifiedKeys: Set<String> = emptySet()
    ): ScheduleEvent? {
        val active = findActiveExam(snapshot, eventId, expectedStart) ?: return null
        val eventStart = active.startDateTime() ?: return null
        if (!eventStart.atZone(now.zone).isAfter(now)) return null
        if (examReminderKey(active.id, eventStart) in notifiedKeys) return null
        return active
    }

    private const val EXAM_EARLY_FIRE_TOLERANCE_MINUTES = 2L

    /**
     * Resolves all unnotified active exams whose reminder trigger has arrived at [now]
     * (within a small early-fire tolerance) and whose exam start is still in the future.
     * Ensures simultaneous exams starting at the same time are all notified without drops.
     */
    fun resolveDueExamReminders(
        snapshot: WidgetSnapshot,
        settings: ExamReminderSettings,
        now: ZonedDateTime,
        notifiedKeys: Set<String> = emptySet()
    ): List<ExamReminder> {
        if (!settings.enabled) return emptyList()
        val leadMinutes = settings.effectiveLeadMinutes
        val seenKeys = HashSet<String>()
        val due = ArrayList<ExamReminder>()

        for (dayEvents in resolveDays(snapshot)) {
            val activeExams = dayEvents
                .filter { it.isExam && !it.isCanceled && it.startDateTime() != null }
                .sortedWith(
                    compareBy<ScheduleEvent> { it.startDateTime() }
                        .thenBy { it.endDateTime() ?: it.startDateTime() }
                        .thenBy { it.id }
                )
            for (exam in activeExams) {
                val start = exam.startDateTime()!!
                val key = examReminderKey(exam.id, start)
                if (!seenKeys.add(key)) continue
                if (key in notifiedKeys) continue
                val eventStartZoned = start.atZone(now.zone)
                if (!eventStartZoned.isAfter(now)) continue
                val triggerAt = start.minusMinutes(leadMinutes.toLong()).atZone(now.zone)
                val earliestAllowed = triggerAt.minusMinutes(EXAM_EARLY_FIRE_TOLERANCE_MINUTES)
                if (!now.isBefore(earliestAllowed)) {
                    due += ExamReminder(
                        eventId = exam.id,
                        title = exam.title,
                        room = exam.location?.trim()?.ifBlank { null },
                        eventStart = start,
                        triggerAt = triggerAt,
                        leadMinutes = leadMinutes
                    )
                }
            }
        }

        return due.sortedWith(
            compareBy<ExamReminder> { it.triggerAt }
                .thenBy { it.eventStart }
                .thenBy { it.eventId }
        )
    }

    private const val EVENING_EARLY_FIRE_TOLERANCE_MINUTES = 2L

    /**
     * Computes today's floating evening preview trigger for tomorrow's non-canceled events.
     * Returns `null` when disabled, when tomorrow has no non-canceled events, when today's
     * preview for tomorrow was already delivered ([lastNotifiedDate]), or when the trigger
     * time has already passed relative to [now].
     */
    fun planEveningSleepPreview(
        snapshot: WidgetSnapshot,
        settings: EveningPreviewSettings,
        now: ZonedDateTime,
        lastNotifiedDate: String? = null
    ): EveningSleepPreview? {
        if (!settings.enabled) return null
        val targetDate = now.toLocalDate().plusDays(1)
        if (lastNotifiedDate == targetDate.toString()) return null
        val preview = buildEveningSleepPreviewForDate(snapshot, settings, targetDate, now.zone)
            ?: return null
        return preview.takeIf { it.triggerAt.isAfter(now) }
    }

    /**
     * Validates and builds the evening preview when the scheduled alarm fires at [now].
     * Rejects stale alarms delayed past midnight into [expectedTargetDate], duplicate deliveries
     * for [lastNotifiedDate], and alarms that woke up too early because schedule/settings moved
     * the trigger later.
     */
    fun resolveDueEveningSleepPreview(
        snapshot: WidgetSnapshot,
        settings: EveningPreviewSettings,
        expectedTargetDate: LocalDate?,
        now: ZonedDateTime,
        lastNotifiedDate: String? = null
    ): EveningSleepPreview? {
        if (!settings.enabled) return null
        val tomorrow = now.toLocalDate().plusDays(1)
        if (expectedTargetDate != null && expectedTargetDate != tomorrow) return null
        if (lastNotifiedDate == tomorrow.toString()) return null
        val preview = buildEveningSleepPreviewForDate(snapshot, settings, tomorrow, now.zone)
            ?: return null
        val earliestAllowed = preview.triggerAt.minusMinutes(EVENING_EARLY_FIRE_TOLERANCE_MINUTES)
        return preview.takeIf { !now.isBefore(earliestAllowed) }
    }

    /**
     * Builds the evening preview for [targetDate] against the latest [snapshot], without checking
     * whether `triggerAt` is still in the future. Used by the alarm receiver when the alarm fires
     * to verify tomorrow still has active events and to render up-to-date schedule/bedtime info.
     */
    fun buildEveningSleepPreviewForDate(
        snapshot: WidgetSnapshot,
        settings: EveningPreviewSettings,
        targetDate: LocalDate,
        zone: ZoneId
    ): EveningSleepPreview? {
        if (!settings.enabled) return null
        val activeEvents = resolveEventsForDate(snapshot, targetDate)
            .filter { !it.isCanceled && it.startDateTime() != null }
            .sortedWith(
                compareBy<ScheduleEvent> { it.startDateTime() }
                    .thenBy { it.endDateTime() ?: it.startDateTime() }
                    .thenBy { it.id }
            )
        if (activeEvents.isEmpty()) return null

        val firstEvent = activeEvents.first()
        val firstStart = firstEvent.startDateTime()!!
        val bedtimeDateTime = firstStart
            .minusMinutes(settings.effectiveMorningPrepMinutes.toLong())
            .minusMinutes(settings.effectiveSleepMinutes.toLong())
        val floatingTrigger = bedtimeDateTime
            .minusMinutes(settings.effectiveWindDownMinutes.toLong())
            .atZone(zone)
        val cutoffDateTime = targetDate
            .minusDays(1)
            .atTime(settings.cutoffTime)
            .atZone(zone)

        val includeSleepAdvice = !floatingTrigger.isAfter(cutoffDateTime)
        val triggerAt = if (includeSleepAdvice) floatingTrigger else cutoffDateTime
        val bedtime = if (includeSleepAdvice) bedtimeDateTime.toLocalTime() else null

        return EveningSleepPreview(
            targetDate = targetDate,
            triggerAt = triggerAt,
            firstEvent = firstEvent,
            events = activeEvents,
            bedtime = bedtime
        )
    }

    /**
     * Computes the evening bedtime cue for the large home screen widget (`4x3+`).
     * Ignores notification toggles ([EveningPreviewSettings.enabled]) so the visual cue still
     * works on tablets or with evening pushes muted.
     *
     * Returns `null` when today still has active upcoming/ongoing events, tomorrow has no active
     * events, the floating trigger exceeds [EveningPreviewSettings.cutoffTime], or [now] is
     * already past the computed bedtime.
     */
    fun resolveWidgetEveningBedtime(
        snapshot: WidgetSnapshot,
        settings: EveningPreviewSettings,
        now: ZonedDateTime
    ): LocalTime? {
        val today = now.toLocalDate()
        val nowLocal = now.toLocalDateTime()
        val hasTodayUpcoming = resolveEventsForDate(snapshot, today).any { event ->
            !event.isCanceled && (event.endDateTime() ?: event.startDateTime())?.isAfter(nowLocal) == true
        }
        if (hasTodayUpcoming) return null

        val tomorrow = today.plusDays(1)
        val preview = buildEveningSleepPreviewForDate(
            snapshot = snapshot,
            settings = settings.copy(enabled = true),
            targetDate = tomorrow,
            zone = now.zone
        ) ?: return null

        val bedtime = preview.bedtime ?: return null
        val firstStart = preview.firstEvent.startDateTime() ?: return null
        val bedtimeDateTime = firstStart
            .minusMinutes(settings.effectiveMorningPrepMinutes.toLong())
            .minusMinutes(settings.effectiveSleepMinutes.toLong())
            .atZone(now.zone)
        if (now.isAfter(bedtimeDateTime)) return null
        return bedtime
    }

    /**
     * Verifies that the scheduled work booking is still present, non-canceled, and unchanged
     * in [snapshot] (handling both 7-day `week` and legacy `events`/`tomorrow` layouts).
     */
    fun findActiveBooking(
        snapshot: WidgetSnapshot,
        eventId: String,
        expectedStart: String
    ): ScheduleEvent? {
        if (eventId.isBlank()) return null
        val parsedExpected = expectedStart.trim().takeIf { it.isNotBlank() }?.let {
            runCatching { LocalDateTime.parse(it) }.getOrNull()
        }
        return resolveDays(snapshot)
            .asSequence()
            .flatten()
            .firstOrNull { event ->
                !event.isStudy &&
                    !event.isCanceled &&
                    event.id == eventId &&
                    matchesStart(event, expectedStart, parsedExpected)
            }
    }

    /**
     * Validates a firing work departure alarm at [now]: rejects bookings that were canceled,
     * rescheduled, already started (e.g. after Doze delay), or already notified ([lastNotifiedKey]).
     */
    fun resolveDueWorkDeparture(
        snapshot: WidgetSnapshot,
        eventId: String,
        expectedStart: String,
        now: ZonedDateTime,
        lastNotifiedKey: String? = null
    ): ScheduleEvent? {
        val active = findActiveBooking(snapshot, eventId, expectedStart) ?: return null
        val eventStart = active.startDateTime() ?: return null
        if (!eventStart.atZone(now.zone).isAfter(now)) return null
        if (lastNotifiedKey == workDepartureKey(active.id, eventStart)) return null
        return active
    }

    private fun matchesStart(
        event: ScheduleEvent,
        expectedStart: String,
        parsedExpected: LocalDateTime?
    ): Boolean {
        if (expectedStart.isBlank()) return true
        val actualParsed = event.startDateTime()
        if (parsedExpected != null && actualParsed != null) {
            return actualParsed == parsedExpected
        }
        return event.start == expectedStart
    }

    fun planWorkDepartures(
        snapshot: WidgetSnapshot,
        settings: WorkDepartureSettings,
        now: ZonedDateTime
    ): List<WorkDepartureReminder> {
        if (!settings.enabled) return emptyList()
        val leadMinutes = settings.effectiveLeadMinutes
        val days = resolveDays(snapshot)
        val reminders = ArrayList<WorkDepartureReminder>()

        for (dayEvents in days) {
            val activeEvents = dayEvents.filter { !it.isCanceled && it.startDateTime() != null }
            val activeWork = activeEvents
                .filter { !it.isStudy }
                .sortedWith(
                    compareBy<ScheduleEvent> { it.startDateTime() }
                        .thenBy { it.endDateTime() ?: it.startDateTime() }
                        .thenBy { it.id }
                )
            if (activeWork.isEmpty()) continue

            val activeStudy = activeEvents.filter { it.isStudy }
            var maxPrevEnd: LocalDateTime? = null

            for (work in activeWork) {
                val workStart = work.startDateTime()!!
                val workEnd = work.endDateTime()?.takeIf { !it.isBefore(workStart) } ?: workStart
                val prevEnd = maxPrevEnd
                val needsReminder = if (prevEnd == null) {
                    true
                } else {
                    val gapMinutes = Duration.between(prevEnd, workStart).toMinutes()
                    gapMinutes >= WorkDepartureSettings.MIN_BREAK_MINUTES ||
                        hasStudyBetween(activeStudy, prevEnd, workStart)
                }

                maxPrevEnd = if (prevEnd == null || workEnd.isAfter(prevEnd)) workEnd else prevEnd

                if (needsReminder) {
                    val triggerAt = workStart.minusMinutes(leadMinutes.toLong()).atZone(now.zone)
                    if (triggerAt.isAfter(now)) {
                        reminders += WorkDepartureReminder(
                            eventId = work.id,
                            title = work.title,
                            client = work.client,
                            eventStart = workStart,
                            triggerAt = triggerAt,
                            leadMinutes = leadMinutes
                        )
                    }
                }
            }
        }

        return reminders.sortedBy { it.triggerAt }
    }

    private fun hasStudyBetween(
        activeStudy: List<ScheduleEvent>,
        prevWorkEnd: LocalDateTime,
        nextWorkStart: LocalDateTime
    ): Boolean = activeStudy.any { study ->
        val studyStart = study.startDateTime() ?: return@any false
        val studyEnd = study.endDateTime()?.takeIf { !it.isBefore(studyStart) } ?: studyStart
        studyStart.isBefore(nextWorkStart) &&
            (studyEnd.isAfter(prevWorkEnd) || (!studyStart.isBefore(prevWorkEnd) && studyEnd == studyStart))
    }

    private fun resolveEventsForDate(snapshot: WidgetSnapshot, targetDate: LocalDate): List<ScheduleEvent> {
        val targetDateStr = targetDate.toString()
        if (snapshot.week.isNotEmpty()) {
            return snapshot.week.firstOrNull { it.date == targetDateStr }?.events.orEmpty()
        }
        val fromTomorrow = snapshot.tomorrow.filter { it.startDateTime()?.toLocalDate() == targetDate }
        if (fromTomorrow.isNotEmpty()) return fromTomorrow
        return snapshot.events.filter { it.startDateTime()?.toLocalDate() == targetDate }
    }

    private fun resolveDays(snapshot: WidgetSnapshot): List<List<ScheduleEvent>> {
        if (snapshot.week.isNotEmpty()) {
            return snapshot.week.sortedBy { it.date }.map { it.events }
        }
        return (snapshot.events + snapshot.tomorrow)
            .filter { it.startDateTime() != null }
            .groupBy { it.startDateTime()!!.toLocalDate() }
            .toSortedMap()
            .values
            .toList()
    }
}
