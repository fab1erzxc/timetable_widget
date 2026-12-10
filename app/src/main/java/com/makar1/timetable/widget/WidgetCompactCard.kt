package com.makar1.timetable.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import com.makar1.timetable.MainActivity
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.util.EventFormat
import java.time.LocalDateTime

// ---------------------------------------------------------------------------
// Compact card: 1x2, 1x3, 1x4 and short wide tiles
// ---------------------------------------------------------------------------

/**
 * One card for every small widget: [dot + start time + countdown] on the first line, the
 * lesson/service name underneath. No end time and no client name on purpose — at this size they
 * only steal characters from the title. Extra height grows and centres the title instead of
 * adding rows, so 1x2, 1x3 and 1x4 read as the same card.
 */
@Composable
internal fun CompactCard(
    snapshot: WidgetSnapshot,
    next: ScheduleEvent?,
    now: LocalDateTime,
    size: DpSize
) {
    val openApp = GlanceModifier.clickable(actionStartActivity<MainActivity>())
    val height = size.height.value

    if (next == null) {
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .then(openApp)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = EventFormat.dayLabelShort(snapshot.date),
                style = ts(WidgetPalette.faint, 11.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            Text(
                text = "Свободно",
                style = ts(WidgetPalette.text, 14.sp, FontWeight.Bold),
                maxLines = 1
            )
            if (height >= 96f) {
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(
                    text = "Нет ближайших событий",
                    style = ts(WidgetPalette.muted, 10.5.sp, FontWeight.Medium),
                    maxLines = 1
                )
            }
        }
        return
    }

    val accent = accentColor(next)
    val softBg = softAccentColor(next)
    val titleSize = when {
        height >= 150f -> 17.sp
        height >= 100f -> 15.sp
        else -> 13.sp
    }
    val maxTitleLines = when {
        height >= 150f -> 3
        height < 76f -> 1
        else -> 2
    }
    val centered = height >= 100f

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .then(openApp)
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Dot(accent, 5)
            Spacer(modifier = GlanceModifier.width(6.dp))
            Text(
                text = EventFormat.compactTimeHeader(next),
                style = ts(WidgetPalette.text, 11.5.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            CountdownPill(EventFormat.countdownShort(next, now), accent, softBg, compact = true)
        }

        if (centered) {
            Spacer(modifier = GlanceModifier.defaultWeight())
        } else {
            Spacer(modifier = GlanceModifier.height(4.dp))
        }

        Text(
            text = EventFormat.displayTitle(next),
            style = ts(WidgetPalette.text, titleSize, FontWeight.Bold),
            maxLines = maxTitleLines
        )

        if (centered) {
            Spacer(modifier = GlanceModifier.defaultWeight())
        }
    }
}
