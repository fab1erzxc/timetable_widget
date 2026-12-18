package com.makar1.timetable.data

import com.makar1.timetable.util.TimeUtils
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalDateTime

@Serializable
data class WorkBookingEntry(
    val orderId: String,
    val title: String,
    val client: String? = null,
    val start: String,
    val end: String,
    val isCanceled: Boolean = false
)

sealed interface WorkBookingChange {
    data class Added(val booking: WorkBookingEntry) : WorkBookingChange

    data class Rescheduled(
        val previous: WorkBookingEntry,
        val current: WorkBookingEntry
    ) : WorkBookingChange

    data class Canceled(val booking: WorkBookingEntry) : WorkBookingChange
}

/**
 * Compares upcoming work bookings in a 7-day [WidgetSnapshot] against a stored baseline
 * and reports additions, reschedules (by stable Sonline orderId), and cancellations
 * (`isCanceled` or disappearance within the current 7-day window).
 */
object WorkBookingDiffDetector {

    private val LEGACY_WORK_ID_REGEX = Regex("^work-(.+)-\\d{4}-\\d{2}-\\d{2}-\\d{2}:\\d{2}$")

    fun resolveOrderId(event: ScheduleEvent): String {
        val explicit = event.sourceOrderId?.trim()?.takeIf { it.isNotBlank() && it != "0" }
        if (explicit != null) return explicit

        val fromLegacyId = LEGACY_WORK_ID_REGEX.matchEntire(event.id)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()
            ?.takeIf { it.isNotBlank() && it != "0" }
        if (fromLegacyId != null) return fromLegacyId

        return event.id
    }

    fun extractUpcomingEntries(
        snapshot: WidgetSnapshot,
        now: LocalDateTime
    ): List<WorkBookingEntry> =
        extractAllWorkEntries(snapshot)
            .filter { isUpcoming(it.start, now) }
            .sortedWith(compareBy<WorkBookingEntry> { it.start }.thenBy { it.orderId })

    fun diff(
        previous: List<WorkBookingEntry>,
        currentSnapshot: WidgetSnapshot,
        now: LocalDateTime
    ): List<WorkBookingChange> {
        val previousByOrderId = previous.associateBy { it.orderId }
        val currentEntries = extractAllWorkEntries(currentSnapshot)
        val currentByOrderId = currentEntries.associateBy { it.orderId }
        val windowDates = resolveWindowDates(currentSnapshot, now.toLocalDate())

        val changes = ArrayList<WorkBookingChange>()

        for (curr in currentEntries) {
            val prev = previousByOrderId[curr.orderId]
            val currUpcoming = isUpcoming(curr.start, now)

            if (prev == null) {
                if (currUpcoming && !curr.isCanceled) {
                    changes += WorkBookingChange.Added(curr)
                }
                continue
            }

            val prevUpcoming = isUpcoming(prev.start, now)

            when {
                !prev.isCanceled && curr.isCanceled -> {
                    if (currUpcoming || prevUpcoming) {
                        changes += WorkBookingChange.Canceled(curr)
                    }
                }
                prev.isCanceled && !curr.isCanceled -> {
                    if (currUpcoming) {
                        changes += WorkBookingChange.Added(curr)
                    }
                }
                !prev.isCanceled && !curr.isCanceled -> {
                    if ((prev.start != curr.start || prev.end != curr.end) && (currUpcoming || prevUpcoming)) {
                        changes += WorkBookingChange.Rescheduled(previous = prev, current = curr)
                    }
                }
            }
        }

        for (prev in previous) {
            if (prev.orderId in currentByOrderId) continue
            if (prev.isCanceled) continue
            val prevStart = ScheduleEvent.parseDateTime(prev.start) ?: continue
            if (!prevStart.isAfter(now)) continue
            if (prevStart.toLocalDate() !in windowDates) continue
            changes += WorkBookingChange.Canceled(prev)
        }

        return changes.sortedBy { change ->
            when (change) {
                is WorkBookingChange.Added -> change.booking.start
                is WorkBookingChange.Rescheduled -> change.current.start
                is WorkBookingChange.Canceled -> change.booking.start
            }
        }
    }

    private fun isUpcoming(rawStart: String, now: LocalDateTime): Boolean {
        val start = ScheduleEvent.parseDateTime(rawStart) ?: return false
        return start.isAfter(now)
    }

    private fun extractAllWorkEntries(snapshot: WidgetSnapshot): List<WorkBookingEntry> {
        val rawEvents = if (snapshot.week.isNotEmpty()) {
            snapshot.week.flatMap { it.events }
        } else {
            snapshot.events + snapshot.tomorrow
        }

        val byOrderId = LinkedHashMap<String, WorkBookingEntry>()
        for (event in rawEvents) {
            if (event.isStudy) continue
            val orderId = resolveOrderId(event)
            byOrderId[orderId] = WorkBookingEntry(
                orderId = orderId,
                title = event.title,
                client = event.client,
                start = event.start,
                end = event.end,
                isCanceled = event.isCanceled
            )
        }
        return byOrderId.values.toList()
    }

    private fun resolveWindowDates(snapshot: WidgetSnapshot, fallbackToday: LocalDate): Set<LocalDate> {
        if (snapshot.week.isNotEmpty()) {
            val parsed = snapshot.week.mapNotNull { TimeUtils.parseDate(it.date) }.toSet()
            if (parsed.isNotEmpty()) return parsed
        }
        val anchor = TimeUtils.parseDate(snapshot.date) ?: fallbackToday
        return (0L..6L).map { anchor.plusDays(it) }.toSet()
    }
}
