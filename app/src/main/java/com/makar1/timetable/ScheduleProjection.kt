package com.makar1.timetable

import com.makar1.timetable.data.DayEvents
import com.makar1.timetable.data.IncomeCalculator
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.util.EventFormat
import com.makar1.timetable.widget.WidgetMode
import java.time.LocalDate

enum class EventFilter { ALL, STUDY, WORK }

data class ScheduleDaySection(
    val title: String,
    val countText: String,
    val events: List<ScheduleEvent>
)

data class ScheduleProjection(
    val sections: List<ScheduleDaySection>,
    val isEmpty: Boolean,
    val emptyTitle: String,
    val emptySubtitle: String
)

/** Projects [snapshot] into day sections for the app's Schedule tab according to [mode] and [filter]. */
fun projectSchedule(
    snapshot: WidgetSnapshot,
    mode: WidgetMode,
    filter: EventFilter,
    masterSharePercent: Int = IncomeCalculator.DEFAULT_SHARE_PERCENT,
    currencySymbol: String = IncomeCalculator.DEFAULT_CURRENCY_SYMBOL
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
            "$baseCount · +${IncomeCalculator.formatMoney(dayIncomeCents, currencySymbol)}"
        } else {
            baseCount
        }
        ScheduleDaySection(
            title = formatDaySectionTitle(day.date, snapshot.date, mode, index),
            countText = countText,
            events = filtered
        )
    }

    return ScheduleProjection(
        sections = sections,
        isEmpty = sections.all { it.events.isEmpty() },
        emptyTitle = "Событий не найдено",
        emptySubtitle = "В выбранном периоде и фильтре пусто."
    )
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
