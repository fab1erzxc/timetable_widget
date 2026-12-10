package com.makar1.timetable.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.unit.ColorProvider
import com.makar1.timetable.MainActivity
import com.makar1.timetable.R
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.util.EventFormat
import java.time.LocalDateTime

// ---------------------------------------------------------------------------
// Clean Single-Level Slots & Reusable Building Blocks
// ---------------------------------------------------------------------------

@Composable
internal fun SlotList(
    events: List<ScheduleEvent>,
    now: LocalDateTime,
    showClients: Boolean,
    allowTwoLines: Boolean,
    rowPaddingDp: Float = 2f
) {
    Column(modifier = GlanceModifier.fillMaxWidth()) {
        events.forEachIndexed { index, event ->
            EventSlotRow(event, now, showClients, showMetaLine = allowTwoLines, rowPaddingDp = rowPaddingDp)
            if (index < events.lastIndex) {
                Spacer(modifier = GlanceModifier.height(6.dp))
            }
        }
    }
}

@Composable
internal fun EventSlotRow(
    event: ScheduleEvent,
    now: LocalDateTime,
    showClients: Boolean,
    showMetaLine: Boolean,
    rowPaddingDp: Float = 2f
) {
    val past = !EventFormat.isUpcoming(event, now)
    val canceled = EventFormat.isCanceled(event)
    val dimmed = past || canceled
    val accent = if (dimmed) WidgetPalette.pastBar else barColor(event)
    val meta = if (showMetaLine && !dimmed) {
        EventFormat.eventRowMetaLine(event, showClients)
    } else {
        null
    }
    val right = EventFormat.eventRowRightLabel(
        event = event,
        showClient = showClients,
        hasMetaLine = meta != null,
        past = past,
        canceled = canceled
    )

    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .clickable(actionStartActivity<MainActivity>())
            .padding(vertical = rowPaddingDp.dp),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Text(
            text = EventFormat.hhmm(event.start),
            modifier = GlanceModifier.width(42.dp),
            style = ts(if (dimmed) WidgetPalette.pastText else WidgetPalette.text, 12.5.sp, FontWeight.Bold),
            maxLines = 1
        )

        Box(
            modifier = GlanceModifier
                .width(3.dp)
                .height(if (meta != null) 28.dp else 18.dp)
                .background(accent)
                .cornerRadius(2.dp)
        ) { }

        Spacer(modifier = GlanceModifier.width(8.dp))

        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = EventFormat.displayTitle(event),
                style = ts(
                    color = if (dimmed) WidgetPalette.pastText else WidgetPalette.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1
            )
            if (meta != null) {
                Text(
                    text = meta,
                    style = ts(WidgetPalette.faint, 11.sp),
                    maxLines = 1
                )
            }
        }

        if (right != null) {
            Spacer(modifier = GlanceModifier.width(8.dp))
            Text(
                text = right,
                style = ts(if (dimmed) WidgetPalette.pastText else WidgetPalette.muted, 11.sp, FontWeight.Medium),
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun SectionTitle(title: String, count: String) {
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Text(
            text = title,
            modifier = GlanceModifier.defaultWeight(),
            style = ts(WidgetPalette.muted, 11.sp, FontWeight.Bold),
            maxLines = 1
        )
        Text(
            text = count,
            style = ts(WidgetPalette.faint, 10.5.sp, FontWeight.Medium),
            maxLines = 1
        )
    }
}

@Composable
internal fun MoreRow(text: String) {
    Text(
        text = text,
        modifier = GlanceModifier
            .fillMaxWidth()
            .clickable(actionStartActivity<MainActivity>())
            .padding(vertical = 2.dp),
        style = ts(WidgetPalette.muted, 11.sp, FontWeight.Medium),
        maxLines = 1
    )
}

@Composable
internal fun EmptyState(title: String, subtitle: String) {
    Column(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(ImageProvider(R.drawable.widget_hero), ContentScale.FillBounds)
            .clickable(actionStartActivity<MainActivity>())
            .padding(14.dp)
    ) {
        Text(
            text = title,
            style = ts(WidgetPalette.text, 14.sp, FontWeight.Bold),
            maxLines = 1
        )
        Spacer(modifier = GlanceModifier.height(3.dp))
        Text(
            text = subtitle,
            style = ts(WidgetPalette.muted, 11.5.sp),
            maxLines = 1
        )
    }
}

@Composable
internal fun Dot(color: ColorProvider, sizeDp: Int) {
    Box(
        modifier = GlanceModifier
            .width(sizeDp.dp)
            .height(sizeDp.dp)
            .background(color)
            .cornerRadius((sizeDp / 2).dp)
    ) { }
}

@Composable
internal fun CountdownPill(
    text: String,
    accent: ColorProvider,
    softBg: ColorProvider,
    compact: Boolean = false
) {
    Text(
        text = text,
        modifier = GlanceModifier
            .background(softBg)
            .cornerRadius(999.dp)
            .padding(
                horizontal = if (compact) 6.dp else 8.dp,
                vertical = if (compact) 2.dp else 2.5.dp
            ),
        style = ts(
            color = accent,
            fontSize = if (compact) 10.sp else 10.5.sp,
            fontWeight = FontWeight.Bold
        ),
        maxLines = 1
    )
}

/** Events that fit into a slot list, plus what had to be left out. */
internal class SlotPlan(
    val events: List<ScheduleEvent>,
    val hidden: Int,
    val showMore: Boolean,
    val heightDp: Float
) {
    val isEmpty: Boolean get() = events.isEmpty() && !showMore
}

/**
 * Fits [upcoming] rows and an optional trailing "Ещё N →" into [spaceDp].
 * Only one recent past event is added, and only once every upcoming event already fits.
 */
internal fun planSlots(
    spaceDp: Float,
    maxRows: Int,
    upcoming: List<ScheduleEvent>,
    recentPast: ScheduleEvent?,
    stepDp: Float = WidgetBudget.ROW
): SlotPlan {
    if (spaceDp <= 0f || maxRows <= 0) {
        return SlotPlan(emptyList(), upcoming.size, false, 0f)
    }
    val capacity = minOf(WidgetBudget.rowCapacity(spaceDp, stepDp), maxRows)
    if (capacity <= 0) {
        return SlotPlan(
            events = emptyList(),
            hidden = upcoming.size,
            showMore = upcoming.isNotEmpty() && spaceDp >= WidgetBudget.MORE,
            heightDp = 0f
        )
    }
    if (upcoming.size <= capacity) {
        val withPast = recentPast != null && upcoming.size + 1 <= capacity
        val events = if (withPast) listOf(recentPast) + upcoming else upcoming
        return SlotPlan(events, 0, false, events.size * stepDp)
    }
    // Every row is filled first; the "Ещё N →" line is printed only when it fits on top.
    val visible = capacity
    val showMore = visible * stepDp + WidgetBudget.MORE <= spaceDp + WidgetBudget.SAFETY
    return SlotPlan(
        events = upcoming.take(visible),
        hidden = upcoming.size - visible,
        showMore = showMore,
        heightDp = visible * stepDp + if (showMore) WidgetBudget.MORE else 0f
    )
}
