package com.makar1.timetable.widget

import android.content.Context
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
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity as actionStartActivityIntent
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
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
            TimetableContent(snapshot, mode, showClients)
        }
    }

    private fun freshest(fromState: WidgetSnapshot?, seeded: WidgetSnapshot?): WidgetSnapshot =
        when {
            fromState == null -> seeded ?: WidgetSnapshot()
            seeded == null -> fromState
            fromState.updatedAt >= seeded.updatedAt -> fromState
            else -> seeded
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
// Day/Night-aware Palette (resolved by the launcher at render time)
// ---------------------------------------------------------------------------

private object WidgetPalette {
    val text = ColorProvider(day = Color(0xFF090D16), night = Color(0xFFF8FAFC))
    val muted = ColorProvider(day = Color(0xFF334155), night = Color(0xFFCBD5E1))
    val faint = ColorProvider(day = Color(0xFF475569), night = Color(0xFF94A3B8))
    val pastText = ColorProvider(day = Color(0xFF64748B), night = Color(0xFF94A3B8))
    val pastBar = ColorProvider(day = Color(0x6664748B), night = Color(0x6694A3B8))

    val study = ColorProvider(day = Color(0xFF1D4ED8), night = Color(0xFF93C5FD))
    val work = ColorProvider(day = Color(0xFFB45309), night = Color(0xFFFCD34D))
    val studyBar = ColorProvider(day = Color(0xFF2563EB), night = Color(0xFF60A5FA))
    val workBar = ColorProvider(day = Color(0xFFD97706), night = Color(0xFFFBBF24))

    val studySoft = ColorProvider(day = Color(0x1C2563EB), night = Color(0x3360A5FA))
    val workSoft = ColorProvider(day = Color(0x1ED97706), night = Color(0x30FBBF24))
    val pastSoft = ColorProvider(day = Color(0x140F172A), night = Color(0x22FFFFFF))

    val track = ColorProvider(day = Color(0x140F172A), night = Color(0x24FFFFFF))
    val divider = ColorProvider(day = Color(0x120F172A), night = Color(0x1FFFFFFF))
    val sync = ColorProvider(day = Color(0xFF059669), night = Color(0xFF34D399))
    val syncOff = ColorProvider(day = Color(0xFFD97706), night = Color(0xFFFBBF24))

    val modeActive = ColorProvider(day = Color(0xFFFFFFFF), night = Color(0x3DFFFFFF))
    val todayChip = ColorProvider(day = Color(0x1F2563EB), night = Color(0x3860A5FA))
}

// ---------------------------------------------------------------------------
// Root
// ---------------------------------------------------------------------------

@androidx.compose.runtime.Composable
private fun TimetableContent(
    snapshot: WidgetSnapshot,
    mode: WidgetMode,
    showClients: Boolean
) {
    val zone = runCatching { ZoneId.of(snapshot.timezone) }.getOrDefault(ZoneId.systemDefault())
    val now = LocalDateTime.now(zone)
    val size = LocalSize.current
    val nearest = nearestEvent(snapshot, now)

    Box(modifier = GlanceModifier.fillMaxSize()) {
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(ImageProvider(R.drawable.widget_glass), ContentScale.FillBounds)
        ) { }

        when {
            size.width < 210.dp -> Compact1x2(snapshot, nearest, now, size, showClients)
            size.height < 150.dp -> Wide4x2(snapshot, nearest, now, size, showClients)
            else -> FullContent(snapshot, mode, now, size, showClients)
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
                style = ts(WidgetPalette.faint, 11.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            Text(
                text = "Свободно",
                style = ts(WidgetPalette.text, 15.5.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.height(2.dp))
            Text(
                text = "Нет ближайших событий",
                style = ts(WidgetPalette.muted, 11.sp, FontWeight.Medium),
                maxLines = 1
            )
        }
        return
    }

    val accent = accentColor(next)
    val softBg = softAccentColor(next)
    val startLabel = compactStartLabel(next, snapshot.date)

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
                style = ts(WidgetPalette.text, 12.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.width(7.dp))
            Text(
                text = EventFormat.displayTitle(next),
                modifier = GlanceModifier.defaultWeight(),
                style = ts(WidgetPalette.text, 12.5.sp, FontWeight.Medium),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.width(6.dp))
            CountdownPill(EventFormat.countdownShort(next, now), accent, softBg)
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
                text = startLabel,
                style = ts(accent, 11.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            CountdownPill(EventFormat.countdownShort(next, now), accent, softBg)
        }

        Spacer(modifier = GlanceModifier.defaultWeight())

        Text(
            text = EventFormat.displayTitle(next),
            style = ts(WidgetPalette.text, 15.sp, FontWeight.Bold),
            maxLines = 2
        )

        Spacer(modifier = GlanceModifier.defaultWeight())

        val place = EventFormat.rightLabel(next, showClients)
        val meta = if (place != null) "${EventFormat.timeRange(next)} · $place" else EventFormat.timeRange(next)
        Text(
            text = meta,
            style = ts(WidgetPalette.muted, 11.sp, FontWeight.Medium),
            maxLines = 1
        )
    }
}

// ---------------------------------------------------------------------------
// 4x2 Wide Asymmetric Split
// ---------------------------------------------------------------------------

@androidx.compose.runtime.Composable
private fun Wide4x2(
    snapshot: WidgetSnapshot,
    next: ScheduleEvent?,
    now: LocalDateTime,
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
                    style = ts(WidgetPalette.text, 13.sp, FontWeight.Bold),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.width(10.dp))
                Text(
                    text = "Свободно",
                    style = ts(WidgetPalette.muted, 12.5.sp, FontWeight.Medium),
                    maxLines = 1
                )
            }
            return
        }
        val accent = accentColor(next)
        val softBg = softAccentColor(next)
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
                style = ts(WidgetPalette.muted, 11.5.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.width(10.dp))
            Text(
                text = EventFormat.displayTitle(next),
                modifier = GlanceModifier.defaultWeight(),
                style = ts(WidgetPalette.text, 13.sp, FontWeight.Bold),
                maxLines = 1
            )
            EventFormat.rightLabel(next, showClients)?.let { place ->
                Spacer(modifier = GlanceModifier.width(8.dp))
                Text(
                    text = place,
                    style = ts(WidgetPalette.muted, 11.sp, FontWeight.Medium),
                    maxLines = 1
                )
            }
            Spacer(modifier = GlanceModifier.width(8.dp))
            CountdownPill(EventFormat.countdownShort(next, now), accent, softBg)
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
                            text = EventFormat.displayTitle(item),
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

// ---------------------------------------------------------------------------
// Full 4xN
// ---------------------------------------------------------------------------

@androidx.compose.runtime.Composable
private fun FullContent(
    snapshot: WidgetSnapshot,
    mode: WidgetMode,
    now: LocalDateTime,
    size: DpSize,
    showClients: Boolean
) {
    val height = if (size.height.value.isFinite()) size.height.value else 250f
    val maxExtraToday = ((height - 160f) / 34f).toInt().coerceIn(1, 7)
    val maxTwoDaysRows = ((height - 118f) / 33f).toInt().coerceIn(2, 10)
    val maxWeekRows = ((height - 74f) / 36f).toInt().coerceIn(3, 7)

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Header(snapshot, mode)
        Spacer(modifier = GlanceModifier.height(10.dp))

        when (mode) {
            WidgetMode.TODAY -> TodayBody(snapshot, now, maxExtraToday, showClients, height)
            WidgetMode.TWO_DAYS -> TwoDaysBody(snapshot, now, maxTwoDaysRows, showClients)
            WidgetMode.WEEK -> WeekBody(snapshot, now, maxWeekRows)
        }
    }
}

@androidx.compose.runtime.Composable
private fun Header(snapshot: WidgetSnapshot, mode: WidgetMode) {
    val stale = snapshot.updatedAt > 0L && (System.currentTimeMillis() - snapshot.updatedAt) > 2 * 60 * 60 * 1000L
    val showStatusLine = !snapshot.sonlineOk || stale

    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Column(
            modifier = GlanceModifier
                .defaultWeight()
                .clickable(actionStartActivity<MainActivity>())
        ) {
            Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
                Text(
                    text = EventFormat.dayLabelShort(snapshot.date),
                    style = ts(WidgetPalette.text, 16.5.sp, FontWeight.Bold),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.width(7.dp))
                Dot(if (snapshot.sonlineOk) WidgetPalette.sync else WidgetPalette.syncOff, 6)
            }
            if (showStatusLine) {
                Spacer(modifier = GlanceModifier.height(1.dp))
                Text(
                    text = syncWarningText(snapshot),
                    style = ts(
                        color = if (snapshot.sonlineOk) WidgetPalette.faint else WidgetPalette.work,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1
                )
            }
        }
        Spacer(modifier = GlanceModifier.width(8.dp))
        ModeSwitcher(mode)
    }
}

@androidx.compose.runtime.Composable
private fun ModeSwitcher(mode: WidgetMode) {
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
                .padding(horizontal = 8.dp, vertical = 4.dp)
            if (active) {
                segment = segment
                    .background(WidgetPalette.modeActive)
                    .cornerRadius(999.dp)
            }
            Text(
                text = entry.chipLabel,
                modifier = segment,
                style = ts(
                    color = if (active) WidgetPalette.text else WidgetPalette.muted,
                    fontSize = 10.5.sp,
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
    maxExtraRows: Int,
    showClients: Boolean,
    widgetHeightDp: Float
) {
    val todayUpcoming = snapshot.events.filter { EventFormat.isUpcoming(it, now) }

    Column(modifier = GlanceModifier.fillMaxWidth()) {
        if (todayUpcoming.isNotEmpty()) {
            val hero = todayUpcoming.first()
            Hero(hero, snapshot.date, now, showClients)

            val slots = EventFormat.pickVisibleWithRecentPast(
                events = snapshot.events,
                now = now,
                maxSlots = maxExtraRows,
                excludeId = hero.id
            )
            val detailedMeta = widgetHeightDp >= 280f && slots.size <= 3

            if (slots.isNotEmpty()) {
                Spacer(modifier = GlanceModifier.height(10.dp))
                SlotList(slots, now, showClients, allowTwoLines = detailedMeta)
            }

            val totalRest = todayUpcoming.size - 1
            val shownUpcomingCount = slots.count { EventFormat.isUpcoming(it, now) }
            val hidden = totalRest - shownUpcomingCount
            if (hidden > 0) {
                Spacer(modifier = GlanceModifier.height(4.dp))
                MoreRow("Ещё $hidden →")
            } else {
                val remainingBudget = maxExtraRows - slots.size
                if (remainingBudget >= 1 && widgetHeightDp >= 245f && snapshot.tomorrow.isNotEmpty()) {
                    val tomorrowDate = snapshot.tomorrow.first().start.take(10)
                    Spacer(modifier = GlanceModifier.height(10.dp))
                    SectionTitle(
                        title = "Завтра · ${EventFormat.shortDate(tomorrowDate)}",
                        count = EventFormat.countsCompact(snapshot.tomorrow)
                    )
                    Spacer(modifier = GlanceModifier.height(5.dp))
                    val tomorrowShown = snapshot.tomorrow.take(remainingBudget)
                    SlotList(tomorrowShown, now, showClients, allowTwoLines = false)
                    val tomorrowHidden = snapshot.tomorrow.size - tomorrowShown.size
                    if (tomorrowHidden > 0) {
                        Spacer(modifier = GlanceModifier.height(4.dp))
                        MoreRow("Ещё $tomorrowHidden завтра →")
                    }
                }
            }
            return@Column
        }

        // Evening / free today: show at most 1 recent past event + next upcoming Hero.
        val recentPast = snapshot.events.lastOrNull { !EventFormat.isUpcoming(it, now) }
        val statusTitle = if (snapshot.events.isEmpty()) "Сегодня свободно" else "На сегодня всё"
        val next = nearestEvent(snapshot, now)

        if (next == null) {
            if (recentPast != null) {
                Text(
                    text = statusTitle,
                    style = ts(WidgetPalette.muted, 11.sp, FontWeight.Bold),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.height(6.dp))
                EventSlotRow(recentPast, now, showClients, showMetaLine = false)
                Spacer(modifier = GlanceModifier.height(8.dp))
            }
            EmptyState(statusTitle, "На ближайшие дни событий нет")
            return@Column
        }

        val nextDate = next.start.take(10)
        val headerLabel = if (recentPast != null && widgetHeightDp < 245f) {
            "$statusTitle · последнее ${EventFormat.hhmm(recentPast.start)}"
        } else {
            statusTitle
        }
        Text(
            text = headerLabel,
            style = ts(WidgetPalette.muted, 11.sp, FontWeight.Bold),
            maxLines = 1
        )

        if (recentPast != null && widgetHeightDp >= 245f) {
            Spacer(modifier = GlanceModifier.height(4.dp))
            EventSlotRow(recentPast, now, showClients, showMetaLine = false)
        }

        Spacer(modifier = GlanceModifier.height(8.dp))
        Hero(next, snapshot.date, now, showClients)

        val sameDaySource = snapshot.week.firstOrNull { it.date == nextDate }?.events ?: snapshot.tomorrow
        val afterNext = sameDaySource.filter { it.id != next.id && EventFormat.isUpcoming(it, now) }
        val extraCap = if (recentPast != null && widgetHeightDp >= 245f) (maxExtraRows - 1).coerceAtLeast(0) else maxExtraRows
        val shown = afterNext.take(extraCap)
        if (shown.isNotEmpty()) {
            Spacer(modifier = GlanceModifier.height(10.dp))
            SlotList(shown, now, showClients, allowTwoLines = false)
        }
        val hidden = afterNext.size - shown.size
        if (hidden > 0) {
            Spacer(modifier = GlanceModifier.height(4.dp))
            MoreRow("Ещё $hidden →")
        }
    }
}

@androidx.compose.runtime.Composable
private fun Hero(
    event: ScheduleEvent,
    todayIso: String,
    now: LocalDateTime,
    showClients: Boolean
) {
    val accent = accentColor(event)
    val softBg = softAccentColor(event)
    val canceled = EventFormat.isCanceled(event)
    val right = EventFormat.rightLabel(event, showClients)
    val detail = EventFormat.metaLine(event, showClients, includeClientInLine = false)
    val progress = EventFormat.eventProgress(event, now)

    val topMeta = buildString {
        append(EventFormat.categoryLabel(event, todayIso))
        if (right != null) {
            append(" · ")
            append(right)
        }
    }

    Column(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(ImageProvider(heroDrawable(event)), ContentScale.FillBounds)
            .clickable(actionStartActivity<MainActivity>())
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Dot(barColor(event), 6)
            Spacer(modifier = GlanceModifier.width(6.dp))
            Text(
                text = topMeta,
                modifier = GlanceModifier.defaultWeight(),
                style = ts(accent, 11.sp, FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.width(6.dp))
            CountdownPill(EventFormat.countdown(event, now), accent, softBg)
        }

        Spacer(modifier = GlanceModifier.height(6.dp))

        Text(
            text = EventFormat.displayTitle(event),
            style = ts(if (canceled) WidgetPalette.pastText else WidgetPalette.text, 16.sp, FontWeight.Bold),
            maxLines = 2
        )

        Spacer(modifier = GlanceModifier.height(5.dp))

        val bottomLine = if (detail != null) "${EventFormat.timeRange(event)} · $detail" else EventFormat.timeRange(event)
        Text(
            text = bottomLine,
            style = ts(WidgetPalette.muted, 11.5.sp, FontWeight.Medium),
            maxLines = 1
        )

        if (progress != null) {
            Spacer(modifier = GlanceModifier.height(7.dp))
            LinearProgressIndicator(
                progress = progress,
                modifier = GlanceModifier.fillMaxWidth().height(3.5.dp).cornerRadius(999.dp),
                color = barColor(event),
                backgroundColor = WidgetPalette.track
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun TwoDaysBody(
    snapshot: WidgetSnapshot,
    now: LocalDateTime,
    maxRows: Int,
    showClients: Boolean
) {
    val todayUpcomingCount = snapshot.events.count { EventFormat.isUpcoming(it, now) }
    val hasRecentPast = snapshot.events.any { !EventFormat.isUpcoming(it, now) }
    val todayPotential = todayUpcomingCount + if (hasRecentPast) 1 else 0
    val (todayBudget, tomorrowBudget) = splitBudget(maxRows, todayPotential, snapshot.tomorrow.size)

    val todayShown = EventFormat.pickVisibleWithRecentPast(
        events = snapshot.events,
        now = now,
        maxSlots = todayBudget
    )

    Column(modifier = GlanceModifier.fillMaxWidth()) {
        DaySection(
            title = "Сегодня · ${EventFormat.shortDate(snapshot.date)}",
            countText = EventFormat.countsLabel(snapshot.events),
            shown = todayShown,
            totalRelevant = snapshot.events.count { EventFormat.isUpcoming(it, now) }.coerceAtLeast(todayShown.size),
            now = now,
            showClients = showClients
        )

        Spacer(modifier = GlanceModifier.height(10.dp))

        val tomorrowIso = snapshot.tomorrow.firstOrNull()?.start?.take(10)
            ?: runCatching { LocalDate.parse(snapshot.date).plusDays(1).toString() }.getOrDefault("")
        val tomorrowShown = snapshot.tomorrow.take(tomorrowBudget)
        DaySection(
            title = "Завтра · ${EventFormat.shortDate(tomorrowIso)}",
            countText = EventFormat.countsLabel(snapshot.tomorrow),
            shown = tomorrowShown,
            totalRelevant = snapshot.tomorrow.size,
            now = now,
            showClients = showClients
        )
    }
}

@androidx.compose.runtime.Composable
private fun DaySection(
    title: String,
    countText: String,
    shown: List<ScheduleEvent>,
    totalRelevant: Int,
    now: LocalDateTime,
    showClients: Boolean
) {
    Column(modifier = GlanceModifier.fillMaxWidth()) {
        SectionTitle(title, countText)
        Spacer(modifier = GlanceModifier.height(6.dp))

        if (shown.isEmpty()) {
            Text(
                text = "Свободно",
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .clickable(actionStartActivity<MainActivity>())
                    .padding(vertical = 3.dp),
                style = ts(WidgetPalette.faint, 12.sp, FontWeight.Medium),
                maxLines = 1
            )
        } else {
            SlotList(shown, now, showClients, allowTwoLines = false)
            if (totalRelevant > shown.size) {
                Spacer(modifier = GlanceModifier.height(4.dp))
                MoreRow("Ещё ${totalRelevant - shown.size} →")
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun WeekBody(
    snapshot: WidgetSnapshot,
    now: LocalDateTime,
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
            WeekRow(day, day.date == snapshot.date || index == 0, now)
            if (index < visible.lastIndex) {
                Spacer(modifier = GlanceModifier.height(6.dp))
            }
        }
        if (week.size > visible.size) {
            Spacer(modifier = GlanceModifier.height(6.dp))
            MoreRow("Ещё ${week.size - visible.size} дн. →")
        }
    }
}

@androidx.compose.runtime.Composable
private fun WeekRow(
    day: DayEvents,
    isToday: Boolean,
    now: LocalDateTime
) {
    val date = runCatching { LocalDate.parse(day.date) }.getOrNull()
    val lead = day.events.firstOrNull { EventFormat.isUpcoming(it, now) } ?: day.events.firstOrNull()
    val span = EventFormat.daySpan(day.events)
    val slots = EventFormat.buildTimelineSlots(day.events)

    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .clickable(actionStartActivity<MainActivity>())
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        var dateBadge = GlanceModifier
            .width(38.dp)
            .padding(vertical = 3.dp)
        if (isToday) {
            dateBadge = dateBadge
                .background(WidgetPalette.todayChip)
                .cornerRadius(10.dp)
        }

        Column(
            modifier = dateBadge,
            horizontalAlignment = Alignment.Horizontal.CenterHorizontally
        ) {
            Text(
                text = EventFormat.weekdayShort(date),
                style = ts(if (isToday) WidgetPalette.study else WidgetPalette.faint, 9.5.sp, FontWeight.Bold),
                maxLines = 1
            )
            Text(
                text = date?.dayOfMonth?.toString() ?: "—",
                style = ts(if (isToday) WidgetPalette.study else WidgetPalette.text, 12.5.sp, FontWeight.Bold),
                maxLines = 1
            )
        }

        Spacer(modifier = GlanceModifier.width(10.dp))

        Column(modifier = GlanceModifier.defaultWeight()) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.Vertical.CenterVertically
            ) {
                Text(
                    text = lead?.let { EventFormat.displayTitle(it) } ?: "Свободно",
                    modifier = GlanceModifier.defaultWeight(),
                    style = ts(
                        color = if (lead == null) WidgetPalette.faint else WidgetPalette.text,
                        fontSize = 12.5.sp,
                        fontWeight = if (lead == null) FontWeight.Normal else FontWeight.Medium
                    ),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.width(6.dp))
                Text(
                    text = if (day.events.isEmpty()) "—" else EventFormat.countsCompact(day.events),
                    style = ts(WidgetPalette.muted, 10.5.sp, FontWeight.Medium),
                    maxLines = 1
                )
            }

            Spacer(modifier = GlanceModifier.height(4.dp))

            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.Vertical.CenterVertically
            ) {
                WeekTimelineBar(
                    slots = slots,
                    modifier = GlanceModifier.defaultWeight()
                )
                if (span != null) {
                    Spacer(modifier = GlanceModifier.width(8.dp))
                    Text(
                        text = span,
                        style = ts(WidgetPalette.faint, 10.sp, FontWeight.Medium),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * 30 half-hour slots (08:00–23:00) grouped in 3 equal rows of 10 so every Glance
 * container respects the 10-child RemoteViews layout cap.
 */
@androidx.compose.runtime.Composable
private fun WeekTimelineBar(
    slots: List<EventFormat.TimelineSlot>,
    modifier: GlanceModifier = GlanceModifier
) {
    Row(
        modifier = modifier
            .height(6.dp)
            .background(WidgetPalette.track)
            .cornerRadius(999.dp)
    ) {
        for (group in 0 until 3) {
            Row(modifier = GlanceModifier.defaultWeight().fillMaxHeight()) {
                val base = group * 10
                for (offset in 0 until 10) {
                    val slot = slots.getOrElse(base + offset) { EventFormat.TimelineSlot.FREE }
                    when (slot) {
                        EventFormat.TimelineSlot.FREE ->
                            Box(modifier = GlanceModifier.defaultWeight().fillMaxHeight()) { }
                        EventFormat.TimelineSlot.STUDY ->
                            Box(
                                modifier = GlanceModifier
                                    .defaultWeight()
                                    .fillMaxHeight()
                                    .background(WidgetPalette.studyBar)
                            ) { }
                        EventFormat.TimelineSlot.WORK ->
                            Box(
                                modifier = GlanceModifier
                                    .defaultWeight()
                                    .fillMaxHeight()
                                    .background(WidgetPalette.workBar)
                            ) { }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Clean Single-Level Slots
// ---------------------------------------------------------------------------

@androidx.compose.runtime.Composable
private fun SlotList(
    events: List<ScheduleEvent>,
    now: LocalDateTime,
    showClients: Boolean,
    allowTwoLines: Boolean
) {
    Column(modifier = GlanceModifier.fillMaxWidth()) {
        events.forEachIndexed { index, event ->
            EventSlotRow(event, now, showClients, showMetaLine = allowTwoLines)
            if (index < events.lastIndex) {
                Spacer(modifier = GlanceModifier.height(6.dp))
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun EventSlotRow(
    event: ScheduleEvent,
    now: LocalDateTime,
    showClients: Boolean,
    showMetaLine: Boolean
) {
    val past = !EventFormat.isUpcoming(event, now)
    val canceled = EventFormat.isCanceled(event)
    val dimmed = past || canceled
    val accent = if (dimmed) WidgetPalette.pastBar else barColor(event)
    val right = when {
        canceled -> "отмена"
        past -> "прошло"
        else -> EventFormat.rightLabel(event, showClients)
    }
    val meta = if (showMetaLine && !dimmed) {
        EventFormat.metaLine(event, showClients, includeClientInLine = false)
    } else {
        null
    }

    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .clickable(actionStartActivity<MainActivity>())
            .padding(vertical = 2.dp),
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

// ---------------------------------------------------------------------------
// Small Building Blocks & Helpers
// ---------------------------------------------------------------------------

@androidx.compose.runtime.Composable
private fun SectionTitle(title: String, count: String) {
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

@androidx.compose.runtime.Composable
private fun MoreRow(text: String) {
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

@androidx.compose.runtime.Composable
private fun EmptyState(title: String, subtitle: String) {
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

@androidx.compose.runtime.Composable
private fun Dot(color: ColorProvider, sizeDp: Int) {
    Box(
        modifier = GlanceModifier
            .width(sizeDp.dp)
            .height(sizeDp.dp)
            .background(color)
            .cornerRadius((sizeDp / 2).dp)
    ) { }
}

@androidx.compose.runtime.Composable
private fun CountdownPill(text: String, accent: ColorProvider, softBg: ColorProvider) {
    Text(
        text = text,
        modifier = GlanceModifier
            .background(softBg)
            .cornerRadius(999.dp)
            .padding(horizontal = 8.dp, vertical = 2.5.dp),
        style = ts(color = accent, fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
        maxLines = 1
    )
}

private fun heroDrawable(event: ScheduleEvent): Int = when {
    EventFormat.isCanceled(event) -> R.drawable.widget_hero
    event.isStudy -> R.drawable.widget_hero_study
    else -> R.drawable.widget_hero_work
}

private fun accentColor(event: ScheduleEvent): ColorProvider = when {
    EventFormat.isCanceled(event) -> WidgetPalette.pastText
    event.isStudy -> WidgetPalette.study
    else -> WidgetPalette.work
}

private fun barColor(event: ScheduleEvent): ColorProvider = when {
    EventFormat.isCanceled(event) -> WidgetPalette.pastBar
    event.isStudy -> WidgetPalette.studyBar
    else -> WidgetPalette.workBar
}

private fun softAccentColor(event: ScheduleEvent): ColorProvider = when {
    EventFormat.isCanceled(event) -> WidgetPalette.pastSoft
    event.isStudy -> WidgetPalette.studySoft
    else -> WidgetPalette.workSoft
}

private fun compactStartLabel(event: ScheduleEvent, todayIso: String): String {
    val date = event.start.take(10)
    val hhmm = EventFormat.hhmm(event.start)
    val tomorrow = runCatching { LocalDate.parse(todayIso).plusDays(1).toString() }.getOrDefault("")
    return when (date) {
        todayIso -> hhmm
        tomorrow -> "Завтра · $hhmm"
        else -> "${EventFormat.shortDate(date)} · $hhmm"
    }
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

private fun syncWarningText(snapshot: WidgetSnapshot): String {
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
    color: ColorProvider,
    fontSize: androidx.compose.ui.unit.TextUnit,
    fontWeight: FontWeight = FontWeight.Normal
): TextStyle = TextStyle(
    color = color,
    fontSize = fontSize,
    fontWeight = fontWeight
)
