package com.makar1.timetable.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import com.makar1.timetable.MainActivity
import com.makar1.timetable.R
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.util.EventFormat
import java.time.LocalDateTime

// ---------------------------------------------------------------------------
// 4x2 Wide Asymmetric Split
// ---------------------------------------------------------------------------

@Composable
internal fun Wide4x2(
    snapshot: WidgetSnapshot,
    next: ScheduleEvent?,
    now: LocalDateTime,
    showClients: Boolean
) {
    val openApp = GlanceModifier.clickable(actionStartActivity<MainActivity>())

    val upcomingList = (snapshot.events + snapshot.tomorrow)
        .filter { EventFormat.isUpcoming(it, now) && it.id != next?.id }
        .take(3)

    Row(
        modifier = GlanceModifier
            .fillMaxSize()
            .then(openApp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        val heroBg = if (next != null) heroDrawable(next) else R.drawable.widget_hero
        Column(
            modifier = GlanceModifier
                .defaultWeight()
                .fillMaxHeight()
                .background(ImageProvider(heroBg), ContentScale.FillBounds)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            if (next == null) {
                Text(
                    text = EventFormat.dayLabelShort(snapshot.date),
                    style = ts(WidgetPalette.faint, 10.5.sp, FontWeight.Bold),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.defaultWeight())
                Text(
                    text = "Свободно",
                    style = ts(WidgetPalette.text, 15.sp, FontWeight.Bold),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(
                    text = "Ближайших событий нет",
                    style = ts(WidgetPalette.muted, 11.sp),
                    maxLines = 1
                )
            } else {
                val accent = accentColor(next)
                val softBg = softAccentColor(next)
                val progress = EventFormat.eventProgress(next, now)
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Vertical.CenterVertically
                ) {
                    Text(
                        text = EventFormat.categoryLabel(next, snapshot.date),
                        style = ts(accent, 10.5.sp, FontWeight.Bold),
                        maxLines = 1
                    )
                    Spacer(modifier = GlanceModifier.defaultWeight())
                    CountdownPill(EventFormat.countdownShort(next, now), accent, softBg)
                }
                Spacer(modifier = GlanceModifier.defaultWeight())
                Text(
                    text = EventFormat.displayTitle(next),
                    style = ts(WidgetPalette.text, 14.sp, FontWeight.Bold),
                    maxLines = 2
                )
                Spacer(modifier = GlanceModifier.defaultWeight())
                val place = EventFormat.rightLabel(next, showClients)
                val meta = if (place != null) "${EventFormat.timeRange(next)} · $place" else EventFormat.timeRange(next)
                Text(
                    text = meta,
                    style = ts(WidgetPalette.muted, 10.5.sp, FontWeight.Medium),
                    maxLines = 1
                )
                if (progress != null) {
                    Spacer(modifier = GlanceModifier.height(5.dp))
                    LinearProgressIndicator(
                        progress = progress,
                        modifier = GlanceModifier.fillMaxWidth().height(3.dp).cornerRadius(999.dp),
                        color = barColor(next),
                        backgroundColor = WidgetPalette.track
                    )
                }
            }
        }

        Spacer(modifier = GlanceModifier.width(12.dp))

        Column(modifier = GlanceModifier.width(142.dp).fillMaxHeight().padding(vertical = 4.dp)) {
            Text(
                text = "Далее",
                style = ts(WidgetPalette.faint, 10.5.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.height(6.dp))
            if (upcomingList.isEmpty()) {
                Text(
                    text = "Больше нет",
                    style = ts(WidgetPalette.faint, 11.sp),
                    maxLines = 1
                )
            } else {
                upcomingList.forEachIndexed { index, item ->
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Vertical.CenterVertically
                    ) {
                        Text(
                            text = EventFormat.hhmm(item.start),
                            modifier = GlanceModifier.width(36.dp),
                            style = ts(WidgetPalette.muted, 11.sp, FontWeight.Bold),
                            maxLines = 1
                        )
                        Dot(barColor(item), 5)
                        Spacer(modifier = GlanceModifier.width(5.dp))
                        Text(
                            text = EventFormat.compactRowTitle(item),
                            modifier = GlanceModifier.defaultWeight(),
                            style = ts(WidgetPalette.text, 11.5.sp, FontWeight.Medium),
                            maxLines = 1
                        )
                    }
                    if (index < upcomingList.lastIndex) {
                        Spacer(modifier = GlanceModifier.height(6.dp))
                    }
                }
            }
        }
    }
}
