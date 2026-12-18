package com.makar1.timetable.data

import java.time.Duration
import java.time.LocalDateTime
import java.time.ZonedDateTime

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

/**
 * Pure domain planner that computes upcoming local notification triggers from a [WidgetSnapshot].
 */
object ScheduleNotificationPlanner {

    fun nextWorkDeparture(
        snapshot: WidgetSnapshot,
        settings: WorkDepartureSettings,
        now: ZonedDateTime
    ): WorkDepartureReminder? =
        planWorkDepartures(snapshot, settings, now).firstOrNull()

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
        return resolveDays(snapshot)
            .asSequence()
            .flatten()
            .firstOrNull { event ->
                !event.isStudy &&
                    !event.isCanceled &&
                    event.id == eventId &&
                    (expectedStart.isBlank() || event.start == expectedStart)
            }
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
            var previousWork: ScheduleEvent? = null

            for (work in activeWork) {
                val workStart = work.startDateTime()!!
                val needsReminder = if (previousWork == null) {
                    true
                } else {
                    val prevStart = previousWork.startDateTime()!!
                    val prevEnd = previousWork.endDateTime()?.takeIf { !it.isBefore(prevStart) } ?: prevStart
                    val gapMinutes = Duration.between(prevEnd, workStart).toMinutes()
                    gapMinutes >= WorkDepartureSettings.MIN_BREAK_MINUTES ||
                        hasStudyBetween(activeStudy, prevEnd, workStart)
                }

                previousWork = work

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
