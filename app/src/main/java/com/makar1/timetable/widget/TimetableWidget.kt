package com.makar1.timetable.widget

import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.LocalState
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity as actionStartActivityIntent
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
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
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.makar1.timetable.MainActivity
import com.makar1.timetable.R
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.DayEvents
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.util.EventFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class TimetableWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(
        setOf(
            DpSize(140.dp, 60.dp),    // 1x2
            DpSize(250.dp, 110.dp),   // 4x2
            DpSize(250.dp, 180.dp),   // 4x3
            DpSize(250.dp, 250.dp),   // 4x4
            DpSize(250.dp, 320.dp),   // 4x5
            DpSize(250.dp, 390.dp)    // 4x6
        )
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val seeded = WidgetUpdater.seed(context, id)
        provideContent {
            val state = LocalState.current as? Preferences
            val snapshot = freshest(state.toWidgetSnapshot(), seeded.snapshot)
            val prefs = AppPrefs(context)
            val mode = WidgetMode.from(state?.get(WidgetState.MODE) ?: prefs.widgetMode)
            val showClients = state?.get(WidgetState.SHOW_CLIENTS) ?: prefs.showClientsInWidget
            TimetableContent(snapshot, mode, showClients, isNight(context))
        }
    }

    private fun freshest(fromState: WidgetSnapshot?, seeded: WidgetSnapshot?): WidgetSnapshot =
        when {
            fromState == null -> seeded ?: WidgetSnapshot()
            seeded == null -> fromState
            fromState.updatedAt >= seeded.updatedAt -> fromState
            else -> seeded
        }

    private fun isNight(context: Context): Boolean {
        val mode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }
}

class TimetableWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TimetableWidget()
}

enum class WidgetMode(val label: String, val chipLabel: String) {
    TODAY("Сегодня", "День"),
    TWO_DAYS("2 дня", "2 дня"),
    WEEK("Неделя", "Нед");

    companion object {
        fun from(value: String): WidgetMode =
            entries.firstOrNull { it.name == value } ?: TODAY
    }
}

// ---------------------------------------------------------------------------
// Palette
// ---------------------------------------------------------------------------

private data class Palette(
    val text: Color,
    val muted: Color,
    val faint: Color,
    val study: Color,
    val work: Color,
    val studySoft: Color,
    val workSoft: Color,
    val divider: Color,
    val sync: Color,
    val syncOff: Color,
    val modeActive: Color
)

private fun palette(night: Boolean): Palette = if (night) {
    Palette(
        text = Color(0xFFF1F5F9),
        muted = Color(0xFF94A3B8),
        faint = Color(0xFF64748B),
        study = Color(0xFF7CA4FF),
        work = Color(0xFFFBBF24),
        studySoft = Color(0x267CA4FF),
        workSoft = Color(0x24FBBF24),
        divider = Color(0x18FFFFFF),
        sync = Color(0xFF34D399),
        syncOff = Color(0xFFFBBF24),
        modeActive = Color(0x36FFFFFF)
    )
} else {
    Palette(
        text = Color(0xFF0F172A),
        muted = Color(0xFF475569),
        faint = Color(0xFF64748B),
        study = Color(0xFF2563EB),
        work = Color(0xFFD97706),
        studySoft = Color(0x182563EB),
        workSoft = Color(0x18D97706),
        divider = Color(0x140F172A),
        sync = Color(0xFF10B981),
        syncOff = Color(0xFFD97706),
        modeActive = Color(0xEBFFFFFF)
    )
}

// ---------------------------------------------------------------------------
// Root
// ---------------------------------------------------------------------------

@androidx.compose.runtime.Composable
private fun TimetableContent(
    snapshot: WidgetSnapshot,
    mode: WidgetMode,
    showClients: Boolean,
    night: Boolean
) {
    val zone = runCatching { ZoneId.of(snapshot.timezone) }.getOrDefault(ZoneId.systemDefault())
    val now = LocalDateTime.now(zone)
    val size = LocalSize.current
    val pal = palette(night)
    val nearest = nearestEvent(snapshot, now)

    Box(modifier = GlanceModifier.fillMaxSize()) {
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(ImageProvider(R.drawable.widget_glass), ContentScale.FillBounds)
        ) { }

        when {
            size.width < 210.dp -> Compact1x2(snapshot, nearest, now, pal, size, showClients)
            size.height < 150.dp -> Wide4x2(snapshot, nearest, now, pal, size, showClients)
            else -> FullContent(snapshot, mode, now, pal, size, showClients)
        }
    }
}

// ---------------------------------------------------------------------------
// 1x2 Compact
// ---------------------------------------------------------------------------

@androidx.compose.runtime.Composable
private fun Compact1x2(
    snapshot: WidgetSnapshot,
    next: ScheduleEvent?,
    now: LocalDateTime,
    pal: Palette,
    size: DpSize,
    showClients: Boolean
) {
    val openApp = GlanceModifier.clickable(actionStartActivity<MainActivity>())
    if (next == null) {
        Column(
            modifier = GlanceModifier.fillMaxSize().then(openApp).padding(14.dp)
        ) {
            Text(
                text = EventFormat.dayLabelShort(snapshot.date),
                style = ts(pal.faint, 10.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            Text(
                text = "Свободно",
                style = ts(pal.text, 15.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.height(2.dp))
            Text(
                text = "Нет ближайших событий",
                style = ts(pal.muted, 10.sp, FontWeight.Medium),
                maxLines = 1
            )
        }
        return
    }

    val accent = accentFor(next, pal)
    val accentSoft = softAccentFor(next, pal)

    if (size.height < 92.dp) {
        Row(
            modifier = GlanceModifier
                .fillMaxSize()
                .then(openApp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Dot(accent, 6)
            Spacer(modifier = GlanceModifier.width(6.dp))
            Text(
                text = EventFormat.hhmm(next.start),
                style = ts(pal.text, 11.5.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.width(7.dp))
            Text(
                text = EventFormat.displayTitle(next),
                modifier = GlanceModifier.defaultWeight(),
                style = ts(pal.text, 12.5.sp, FontWeight.Medium),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.width(6.dp))
            CountdownPill(EventFormat.countdownShort(next, now), accent, accentSoft)
        }
        return
    }

    Column(
        modifier = GlanceModifier.fillMaxSize().then(openApp).padding(14.dp)
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Dot(accent, 6)
            Spacer(modifier = GlanceModifier.width(5.dp))
            Text(
                text = EventFormat.categoryLabel(next, snapshot.date),
                style = ts(accent, 10.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            CountdownPill(EventFormat.countdown(next, now), accent, accentSoft)
        }

        Spacer(modifier = GlanceModifier.defaultWeight())

        Text(
            text = EventFormat.displayTitle(next),
            style = ts(pal.text, 14.5.sp, FontWeight.Bold),
            maxLines = 2
        )

        Spacer(modifier = GlanceModifier.defaultWeight())

        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Text(
                text = EventFormat.timeRange(next),
                style = ts(pal.muted, 11.sp, FontWeight.Medium),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            EventFormat.rightLabel(next, showClients)?.let { place ->
                Text(
                    text = place,
                    style = ts(pal.muted, 10.5.sp, FontWeight.Medium),
                    maxLines = 1
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// 4x2 Wide Horizontal Split
// ---------------------------------------------------------------------------

@androidx.compose.runtime.Composable
private fun Wide4x2(
    snapshot: WidgetSnapshot,
    next: ScheduleEvent?,
    now: LocalDateTime,
    pal: Palette,
    size: DpSize,
    showClients: Boolean
) {
    val openApp = GlanceModifier.clickable(actionStartActivity<MainActivity>())

    if (size.height < 92.dp) {
        if (next == null) {
            Row(
                modifier = GlanceModifier.fillMaxSize().then(openApp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.Vertical.CenterVertically
            ) {
                Text(
                    text = EventFormat.dayLabelShort(snapshot.date),
                    style = ts(pal.text, 12.sp, FontWeight.Bold),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.width(10.dp))
                Text(
                    text = "Свободно",
                    style = ts(pal.muted, 12.sp, FontWeight.Medium),
                    maxLines = 1
                )
            }
            return
        }
        val accent = accentFor(next, pal)
        val accentSoft = softAccentFor(next, pal)
        Row(
            modifier = GlanceModifier
                .fillMaxSize()
                .then(openApp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Dot(accent, 6)
            Spacer(modifier = GlanceModifier.width(7.dp))
            Text(
                text = EventFormat.timeRange(next),
                style = ts(pal.muted, 11.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.width(10.dp))
            Text(
                text = EventFormat.displayTitle(next),
                modifier = GlanceModifier.defaultWeight(),
                style = ts(pal.text, 13.sp, FontWeight.Bold),
                maxLines = 1
            )
            EventFormat.rightLabel(next, showClients)?.let { place ->
                Spacer(modifier = GlanceModifier.width(8.dp))
                Text(
                    text = place,
                    style = ts(pal.muted, 10.5.sp, FontWeight.Medium),
                    maxLines = 1
                )
            }
            Spacer(modifier = GlanceModifier.width(8.dp))
            CountdownPill(EventFormat.countdownShort(next, now), accent, accentSoft)
        }
        return
    }

    val upcomingList = (snapshot.events + snapshot.tomorrow)
        .filter { EventFormat.isUpcoming(it, now) && it.id != next?.id }
        .take(3)

    Row(
        modifier = GlanceModifier
            .fillMaxSize()
            .then(openApp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Column(modifier = GlanceModifier.defaultWeight().fillMaxHeight()) {
            if (next == null) {
                Text(
                    text = EventFormat.dayLabelShort(snapshot.date),
                    style = ts(pal.faint, 10.sp, FontWeight.Bold),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.defaultWeight())
                Text(
                    text = "Свободно",
                    style = ts(pal.text, 15.sp, FontWeight.Bold),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(
                    text = "Ближайших событий нет",
                    style = ts(pal.muted, 10.5.sp),
                    maxLines = 1
                )
            } else {
                val accent = accentFor(next, pal)
                val accentSoft = softAccentFor(next, pal)
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Vertical.CenterVertically
                ) {
                    Dot(accent, 6)
                    Spacer(modifier = GlanceModifier.width(5.dp))
                    Text(
                        text = EventFormat.categoryLabel(next, snapshot.date),
                        style = ts(accent, 10.sp, FontWeight.Bold),
                        maxLines = 1
                    )
                    Spacer(modifier = GlanceModifier.defaultWeight())
                    CountdownPill(EventFormat.countdown(next, now), accent, accentSoft)
                }
                Spacer(modifier = GlanceModifier.defaultWeight())
                Text(
                    text = EventFormat.displayTitle(next),
                    style = ts(pal.text, 14.sp, FontWeight.Bold),
                    maxLines = 2
                )
                Spacer(modifier = GlanceModifier.defaultWeight())
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Vertical.CenterVertically
                ) {
                    Text(
                        text = EventFormat.timeRange(next),
                        style = ts(pal.muted, 10.5.sp, FontWeight.Medium),
                        maxLines = 1
                    )
                    Spacer(modifier = GlanceModifier.defaultWeight())
                    EventFormat.rightLabel(next, showClients)?.let { place ->
                        Text(
                            text = place,
                            style = ts(pal.muted, 10.sp, FontWeight.Medium),
                            maxLines = 1
                        )
                    }
                }
            }
        }

        Spacer(modifier = GlanceModifier.width(10.dp))
        Box(
            modifier = GlanceModifier
                .width(1.dp)
                .fillMaxHeight()
                .background(ColorProvider(pal.divider))
        ) { }
        Spacer(modifier = GlanceModifier.width(10.dp))

        Column(modifier = GlanceModifier.width(136.dp).fillMaxHeight()) {
            Text(
                text = "ДАЛЕЕ",
                style = ts(pal.faint, 9.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.height(5.dp))
            if (upcomingList.isEmpty()) {
                Text(
                    text = "Больше нет",
                    style = ts(pal.faint, 10.5.sp),
                    maxLines = 1
                )
            } else {
                upcomingList.forEachIndexed { index, item ->
                    val itemAccent = accentFor(item, pal)
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Vertical.CenterVertically
                    ) {
                        Text(
                            text = EventFormat.hhmm(item.start),
                            modifier = GlanceModifier.width(34.dp),
                            style = ts(pal.muted, 10.sp, FontWeight.Bold),
                            maxLines = 1
                        )
                        Dot(itemAccent, 4)
                        Spacer(modifier = GlanceModifier.width(5.dp))
                        Text(
                            text = EventFormat.displayTitle(item),
                            modifier = GlanceModifier.defaultWeight(),
                            style = ts(pal.text, 10.5.sp, FontWeight.Medium),
                            maxLines = 1
                        )
                    }
                    if (index < upcomingList.lastIndex) {
                        Spacer(modifier = GlanceModifier.height(5.dp))
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Full 4xN
// ---------------------------------------------------------------------------

@androidx.compose.runtime.Composable
private fun FullContent(
    snapshot: WidgetSnapshot,
    mode: WidgetMode,
    now: LocalDateTime,
    pal: Palette,
    size: DpSize,
    showClients: Boolean
) {
    val height = if (size.height.value.isFinite()) size.height.value else 250f
    val maxExtraToday = ((height - 156f) / 40f).toInt().coerceIn(1, 7)
    val maxTwoDaysRows = ((height - 118f) / 40f).toInt().coerceIn(2, 10)
    val maxWeekRows = ((height - 78f) / 34f).toInt().coerceIn(3, 7)

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Header(snapshot, mode, pal)
        Spacer(modifier = GlanceModifier.height(10.dp))

        when (mode) {
            WidgetMode.TODAY -> TodayBody(snapshot, now, pal, maxExtraToday, showClients, height)
            WidgetMode.TWO_DAYS -> TwoDaysBody(snapshot, now, pal, maxTwoDaysRows, showClients)
            WidgetMode.WEEK -> WeekBody(snapshot, now, pal, maxWeekRows)
        }
    }
}

@androidx.compose.runtime.Composable
private fun Header(snapshot: WidgetSnapshot, mode: WidgetMode, pal: Palette) {
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Column(
            modifier = GlanceModifier
                .defaultWeight()
                .clickable(actionStartActivity<MainActivity>())
        ) {
            Text(
                text = EventFormat.dayLabelShort(snapshot.date),
                style = ts(pal.text, 15.5.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.height(2.dp))
            Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
                Dot(if (snapshot.sonlineOk) pal.sync else pal.syncOff, 5)
                Spacer(modifier = GlanceModifier.width(5.dp))
                Text(
                    text = syncText(snapshot),
                    style = ts(pal.muted, 9.5.sp, FontWeight.Medium),
                    maxLines = 1
                )
            }
        }
        Spacer(modifier = GlanceModifier.width(8.dp))
        ModeSwitcher(mode, pal)
    }
}

@androidx.compose.runtime.Composable
private fun ModeSwitcher(mode: WidgetMode, pal: Palette) {
    val context = LocalContext.current
    Row(
        modifier = GlanceModifier
            .background(ImageProvider(R.drawable.widget_mode_track), ContentScale.FillBounds)
            .padding(3.dp),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        WidgetMode.entries.forEach { entry ->
            val active = entry == mode
            var segment = GlanceModifier
                .clickable(actionStartActivityIntent(WidgetModeActivity.intentFor(context, entry)))
                .padding(horizontal = 7.dp, vertical = 4.dp)
            if (active) {
                segment = segment
                    .background(ColorProvider(pal.modeActive))
                    .cornerRadius(999.dp)
            }
            Text(
                text = entry.chipLabel,
                modifier = segment,
                style = ts(
                    color = if (active) pal.text else pal.muted,
                    fontSize = 9.5.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                ),
                maxLines = 1
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun TodayBody(
    snapshot: WidgetSnapshot,
    now: LocalDateTime,
    pal: Palette,
    maxExtraRows: Int,
    showClients: Boolean,
    widgetHeightDp: Float
) {
    val todayUpcoming = snapshot.events.filter { EventFormat.isUpcoming(it, now) }

    Column(modifier = GlanceModifier.fillMaxWidth()) {
        if (todayUpcoming.isNotEmpty()) {
            val hero = todayUpcoming.first()
            Hero(hero, snapshot.date, now, pal, showClients)

            val rest = todayUpcoming.drop(1)
            val shown = rest.take(maxExtraRows)
            if (shown.isNotEmpty()) {
                Spacer(modifier = GlanceModifier.height(8.dp))
                TimelineList(shown, now, pal, showClients)
            }

            val hidden = rest.size - shown.size
            if (hidden > 0) {
                Spacer(modifier = GlanceModifier.height(4.dp))
                MoreRow("Ещё $hidden →", pal)
            } else {
                val remainingBudget = maxExtraRows - shown.size
                if (remainingBudget >= 1 && widgetHeightDp >= 235f && snapshot.tomorrow.isNotEmpty()) {
                    val tomorrowDate = snapshot.tomorrow.first().start.take(10)
                    Spacer(modifier = GlanceModifier.height(8.dp))
                    SectionTitle(
                        title = "Завтра · ${EventFormat.shortDate(tomorrowDate)}",
                        count = EventFormat.countsCompact(snapshot.tomorrow),
                        pal = pal
                    )
                    Spacer(modifier = GlanceModifier.height(4.dp))
                    val tomorrowShown = snapshot.tomorrow.take(remainingBudget)
                    TimelineList(tomorrowShown, now, pal, showClients)
                    val tomorrowHidden = snapshot.tomorrow.size - tomorrowShown.size
                    if (tomorrowHidden > 0) {
                        Spacer(modifier = GlanceModifier.height(4.dp))
                        MoreRow("Ещё $tomorrowHidden завтра →", pal)
                    }
                }
            }
            return@Column
        }

        val statusTitle = if (snapshot.events.isEmpty()) "Сегодня свободно" else "На сегодня всё"
        val next = nearestEvent(snapshot, now)
        if (next == null) {
            EmptyState(statusTitle, "На ближайшие дни событий нет", pal)
            return@Column
        }

        Text(
            text = statusTitle,
            style = ts(pal.muted, 10.5.sp, FontWeight.Medium),
            maxLines = 1
        )
        Spacer(modifier = GlanceModifier.height(6.dp))
        Hero(next, snapshot.date, now, pal, showClients)

        val nextDate = next.start.take(10)
        val sameDaySource = snapshot.week.firstOrNull { it.date == nextDate }?.events ?: snapshot.tomorrow
        val afterNext = sameDaySource.filter { it.id != next.id && EventFormat.isUpcoming(it, now) }
        val shown = afterNext.take(maxExtraRows)
        if (shown.isNotEmpty()) {
            Spacer(modifier = GlanceModifier.height(8.dp))
            TimelineList(shown, now, pal, showClients)
        }
        val hidden = afterNext.size - shown.size
        if (hidden > 0) {
            Spacer(modifier = GlanceModifier.height(4.dp))
            MoreRow("Ещё $hidden →", pal)
        }
    }
}

@androidx.compose.runtime.Composable
private fun Hero(
    event: ScheduleEvent,
    todayIso: String,
    now: LocalDateTime,
    pal: Palette,
    showClients: Boolean
) {
    val accent = accentFor(event, pal)
    val accentSoft = softAccentFor(event, pal)
    val canceled = EventFormat.isCanceled(event)
    val detail = EventFormat.metaLine(event, showClients, includeClientInLine = false)
    val right = EventFormat.rightLabel(event, showClients)

    Column(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(ImageProvider(R.drawable.widget_hero), ContentScale.FillBounds)
            .clickable(actionStartActivity<MainActivity>())
            .padding(horizontal = 13.dp, vertical = 11.dp)
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Dot(accent, 6)
            Spacer(modifier = GlanceModifier.width(6.dp))
            Text(
                text = EventFormat.categoryLabel(event, todayIso),
                style = ts(accent, 10.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            CountdownPill(EventFormat.countdown(event, now), accent, accentSoft)
        }

        Spacer(modifier = GlanceModifier.height(6.dp))

        Text(
            text = EventFormat.displayTitle(event),
            style = ts(if (canceled) pal.faint else pal.text, 15.5.sp, FontWeight.Bold),
            maxLines = 2
        )

        Spacer(modifier = GlanceModifier.height(5.dp))

        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Text(
                text = EventFormat.timeRange(event),
                style = ts(pal.muted, 11.sp, FontWeight.Medium),
                maxLines = 1
            )
            val secondary = listOfNotNull(right, detail).firstOrNull()
            if (secondary != null) {
                Spacer(modifier = GlanceModifier.width(8.dp))
                Text(
                    text = "·  $secondary",
                    modifier = GlanceModifier.defaultWeight(),
                    style = ts(pal.muted, 11.sp, FontWeight.Medium),
                    maxLines = 1
                )
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun TwoDaysBody(
    snapshot: WidgetSnapshot,
    now: LocalDateTime,
    pal: Palette,
    maxRows: Int,
    showClients: Boolean
) {
    val (todayBudget, tomorrowBudget) = splitBudget(maxRows, snapshot.events.size, snapshot.tomorrow.size)

    Column(modifier = GlanceModifier.fillMaxWidth()) {
        DaySection(
            title = "Сегодня · ${EventFormat.shortDate(snapshot.date)}",
            events = snapshot.events,
            now = now,
            pal = pal,
            maxRows = todayBudget,
            showClients = showClients
        )

        Spacer(modifier = GlanceModifier.height(10.dp))

        val tomorrowIso = snapshot.tomorrow.firstOrNull()?.start?.take(10)
            ?: runCatching { LocalDate.parse(snapshot.date).plusDays(1).toString() }.getOrDefault("")
        DaySection(
            title = "Завтра · ${EventFormat.shortDate(tomorrowIso)}",
            events = snapshot.tomorrow,
            now = now,
            pal = pal,
            maxRows = tomorrowBudget,
            showClients = showClients
        )
    }
}

@androidx.compose.runtime.Composable
private fun DaySection(
    title: String,
    events: List<ScheduleEvent>,
    now: LocalDateTime,
    pal: Palette,
    maxRows: Int,
    showClients: Boolean
) {
    Column(modifier = GlanceModifier.fillMaxWidth()) {
        SectionTitle(title, EventFormat.countsLabel(events), pal)
        Spacer(modifier = GlanceModifier.height(4.dp))

        if (events.isEmpty()) {
            Text(
                text = "Свободно",
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .clickable(actionStartActivity<MainActivity>())
                    .padding(vertical = 4.dp),
                style = ts(pal.faint, 11.sp, FontWeight.Medium),
                maxLines = 1
            )
        } else {
            val shown = events.take(maxRows)
            TimelineList(shown, now, pal, showClients)
            if (events.size > shown.size) {
                Spacer(modifier = GlanceModifier.height(3.dp))
                MoreRow("Ещё ${events.size - shown.size} →", pal)
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun WeekBody(
    snapshot: WidgetSnapshot,
    now: LocalDateTime,
    pal: Palette,
    maxRows: Int
) {
    val week = snapshot.week.ifEmpty {
        listOf(
            DayEvents(snapshot.date, snapshot.events),
            DayEvents(snapshot.tomorrow.firstOrNull()?.start?.take(10) ?: "", snapshot.tomorrow)
        )
    }
    val visible = week.take(maxRows)

    Column(modifier = GlanceModifier.fillMaxWidth()) {
        visible.forEachIndexed { index, day ->
            WeekRow(day, day.date == snapshot.date || index == 0, now, pal)
            if (index < visible.lastIndex) {
                Divider(pal)
            }
        }
        if (week.size > visible.size) {
            Spacer(modifier = GlanceModifier.height(4.dp))
            MoreRow("Ещё ${week.size - visible.size} дн. →", pal)
        }
    }
}

@androidx.compose.runtime.Composable
private fun WeekRow(
    day: DayEvents,
    isToday: Boolean,
    now: LocalDateTime,
    pal: Palette
) {
    val date = runCatching { LocalDate.parse(day.date) }.getOrNull()
    val lead = day.events.firstOrNull { EventFormat.isUpcoming(it, now) } ?: day.events.firstOrNull()
    val span = EventFormat.daySpan(day.events)
    val hasStudy = day.events.any { it.isStudy }
    val hasWork = day.events.any { !it.isStudy && !EventFormat.isCanceled(it) }

    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .clickable(actionStartActivity<MainActivity>())
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Column(modifier = GlanceModifier.width(36.dp)) {
            Text(
                text = EventFormat.weekdayShort(date),
                style = ts(if (isToday) pal.study else pal.faint, 9.sp, FontWeight.Bold),
                maxLines = 1
            )
            Text(
                text = date?.dayOfMonth?.toString() ?: "—",
                style = ts(if (isToday) pal.study else pal.text, 12.5.sp, FontWeight.Bold),
                maxLines = 1
            )
        }

        Spacer(modifier = GlanceModifier.width(8.dp))

        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = lead?.let { EventFormat.displayTitle(it) } ?: "Свободно",
                style = ts(
                    color = if (lead == null) pal.faint else pal.text,
                    fontSize = 11.5.sp,
                    fontWeight = if (lead == null) FontWeight.Normal else FontWeight.Medium
                ),
                maxLines = 1
            )
            if (span != null) {
                Text(
                    text = span,
                    style = ts(pal.muted, 9.5.sp),
                    maxLines = 1
                )
            }
        }

        if (day.events.isNotEmpty()) {
            Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
                if (hasStudy) Dot(pal.study, 5)
                if (hasStudy && hasWork) Spacer(modifier = GlanceModifier.width(3.dp))
                if (hasWork) Dot(pal.work, 5)
                Spacer(modifier = GlanceModifier.width(6.dp))
                Text(
                    text = EventFormat.countsCompact(day.events),
                    style = ts(pal.muted, 9.5.sp, FontWeight.Medium),
                    maxLines = 1
                )
            }
        } else {
            Text(
                text = "—",
                style = ts(pal.faint, 10.sp),
                maxLines = 1
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Clean Timeline Rows
// ---------------------------------------------------------------------------

@androidx.compose.runtime.Composable
private fun TimelineList(
    events: List<ScheduleEvent>,
    now: LocalDateTime,
    pal: Palette,
    showClients: Boolean
) {
    Column(modifier = GlanceModifier.fillMaxWidth()) {
        events.forEachIndexed { index, event ->
            TimelineRow(event, now, pal, showClients)
            if (index < events.lastIndex) {
                Divider(pal)
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun TimelineRow(
    event: ScheduleEvent,
    now: LocalDateTime,
    pal: Palette,
    showClients: Boolean
) {
    val past = !EventFormat.isUpcoming(event, now)
    val canceled = EventFormat.isCanceled(event)
    val mutedState = past || canceled
    val accent = if (mutedState) pal.faint else accentFor(event, pal)
    val meta = EventFormat.metaLine(event, showClients, includeClientInLine = false)
    val right = EventFormat.rightLabel(event, showClients)

    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .clickable(actionStartActivity<MainActivity>())
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Column(modifier = GlanceModifier.width(42.dp)) {
            Text(
                text = EventFormat.hhmm(event.start),
                style = ts(if (mutedState) pal.faint else pal.text, 11.5.sp, FontWeight.Bold),
                maxLines = 1
            )
            Text(
                text = EventFormat.hhmm(event.end),
                style = ts(pal.faint, 9.sp),
                maxLines = 1
            )
        }

        Box(
            modifier = GlanceModifier
                .width(2.5.dp)
                .height(24.dp)
                .background(ColorProvider(accent))
                .cornerRadius(2.dp)
        ) { }

        Spacer(modifier = GlanceModifier.width(8.dp))

        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = EventFormat.displayTitle(event),
                style = ts(
                    color = if (mutedState) pal.muted else pal.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1
            )
            if (meta != null) {
                Text(
                    text = meta,
                    style = ts(pal.faint, 9.5.sp),
                    maxLines = 1
                )
            }
        }

        if (right != null) {
            Spacer(modifier = GlanceModifier.width(6.dp))
            Text(
                text = right,
                style = ts(pal.muted, 10.sp, FontWeight.Medium),
                maxLines = 1
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Small Building Blocks & Helpers
// ---------------------------------------------------------------------------

@androidx.compose.runtime.Composable
private fun SectionTitle(title: String, count: String, pal: Palette) {
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Text(
            text = title,
            modifier = GlanceModifier.defaultWeight(),
            style = ts(pal.muted, 10.sp, FontWeight.Bold),
            maxLines = 1
        )
        Text(
            text = count,
            style = ts(pal.faint, 9.5.sp, FontWeight.Medium),
            maxLines = 1
        )
    }
}

@androidx.compose.runtime.Composable
private fun MoreRow(text: String, pal: Palette) {
    Text(
        text = text,
        modifier = GlanceModifier
            .fillMaxWidth()
            .clickable(actionStartActivity<MainActivity>())
            .padding(vertical = 2.dp),
        style = ts(pal.muted, 10.sp, FontWeight.Medium),
        maxLines = 1
    )
}

@androidx.compose.runtime.Composable
private fun EmptyState(title: String, subtitle: String, pal: Palette) {
    Column(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(ImageProvider(R.drawable.widget_hero), ContentScale.FillBounds)
            .clickable(actionStartActivity<MainActivity>())
            .padding(14.dp)
    ) {
        Text(
            text = title,
            style = ts(pal.text, 13.5.sp, FontWeight.Bold),
            maxLines = 1
        )
        Spacer(modifier = GlanceModifier.height(3.dp))
        Text(
            text = subtitle,
            style = ts(pal.muted, 11.sp),
            maxLines = 1
        )
    }
}

@androidx.compose.runtime.Composable
private fun Divider(pal: Palette) {
    Box(
        modifier = GlanceModifier
            .fillMaxWidth()
            .height(1.dp)
            .background(ColorProvider(pal.divider))
    ) { }
}

@androidx.compose.runtime.Composable
private fun Dot(color: Color, sizeDp: Int) {
    Box(
        modifier = GlanceModifier
            .width(sizeDp.dp)
            .height(sizeDp.dp)
            .background(ColorProvider(color))
            .cornerRadius((sizeDp / 2).dp)
    ) { }
}

@androidx.compose.runtime.Composable
private fun CountdownPill(text: String, accent: Color, softBg: Color) {
    Text(
        text = text,
        modifier = GlanceModifier
            .background(ColorProvider(softBg))
            .cornerRadius(999.dp)
            .padding(horizontal = 8.dp, vertical = 2.5.dp),
        style = ts(color = accent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
        maxLines = 1
    )
}

private fun accentFor(event: ScheduleEvent, pal: Palette): Color = when {
    EventFormat.isCanceled(event) -> pal.faint
    event.isStudy -> pal.study
    else -> pal.work
}

private fun softAccentFor(event: ScheduleEvent, pal: Palette): Color = when {
    EventFormat.isCanceled(event) -> pal.divider
    event.isStudy -> pal.studySoft
    else -> pal.workSoft
}

private fun splitBudget(total: Int, firstSize: Int, secondSize: Int): Pair<Int, Int> {
    if (total <= 1) return 1 to 0
    if (firstSize == 0) return 0 to (total - 1).coerceAtLeast(1)
    if (secondSize == 0) return (total - 1).coerceAtLeast(1) to 0
    if (firstSize + secondSize <= total) return firstSize to secondSize
    val half = total / 2
    return when {
        firstSize <= half -> firstSize to (total - firstSize)
        secondSize <= half -> (total - secondSize) to secondSize
        else -> half to (total - half)
    }
}

private fun nearestEvent(snapshot: WidgetSnapshot, now: LocalDateTime): ScheduleEvent? {
    val fromWeek = snapshot.week.asSequence()
        .flatMap { it.events.asSequence() }
        .filter { EventFormat.isUpcoming(it, now) && !EventFormat.isCanceled(it) }
        .minByOrNull { it.start }
    if (fromWeek != null) return fromWeek
    return (snapshot.events + snapshot.tomorrow)
        .filter { EventFormat.isUpcoming(it, now) && !EventFormat.isCanceled(it) }
        .minByOrNull { it.start }
        ?: (snapshot.events + snapshot.tomorrow).firstOrNull()
}

private fun syncText(snapshot: WidgetSnapshot): String {
    if (snapshot.sonlineOk) {
        val time = runCatching {
            Instant.ofEpochMilli(snapshot.updatedAt)
                .atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("HH:mm"))
        }.getOrDefault("—")
        return "обновлено $time"
    }
    val message = snapshot.message?.removePrefix("Sonline: ")?.take(22)
    return message?.takeIf { it.isNotBlank() } ?: "нет связи"
}

private fun ts(
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
    fontWeight: FontWeight = FontWeight.Normal
): TextStyle = TextStyle(
    color = ColorProvider(color),
    fontSize = fontSize,
    fontWeight = fontWeight
)
