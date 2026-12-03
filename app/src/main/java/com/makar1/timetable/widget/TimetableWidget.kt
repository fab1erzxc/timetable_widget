package com.makar1.timetable.widget

import android.content.Context
import android.content.res.Configuration
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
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
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.data.StudyScheduleRepository
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.work.RefreshScheduler
import java.time.Duration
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
        val prefs = AppPrefs(context)
        val snapshot = ScheduleRepository(context).snapshotForToday()
        val zoneName = StudyScheduleRepository(context).load().timezone
        val mode = WidgetMode.from(prefs.widgetMode)
        val night = isNight(context)
        provideContent {
            TimetableContent(snapshot, mode, zoneName, night)
        }
    }

    private fun isNight(context: Context): Boolean {
        val mode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }
}

class TimetableWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TimetableWidget()
}

class RefreshAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        RefreshScheduler.refreshNow(context)
        TimetableWidget().update(context, glanceId)
    }
}

/** Mode switching from the widget itself: one tap = one explicit mode, never a cycle. */
class SetTodayAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        switchMode(context, glanceId, WidgetMode.TODAY)
}

class SetTwoDaysAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        switchMode(context, glanceId, WidgetMode.TWO_DAYS)
}

class SetWeekAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) =
        switchMode(context, glanceId, WidgetMode.WEEK)
}

private const val TAG = "TimetableWidget"

/**
 * Persists [mode] and re-renders the widget.
 *
 * Two steps on purpose: with [SizeMode.Responsive] every size has its own session, and
 * `update(glanceId)` is the only call guaranteed to refresh the variant the user tapped;
 * `updateAll` then covers other instances/sizes. Both read the new mode from prefs, so
 * the order only affects latency.
 */
private suspend fun switchMode(context: Context, glanceId: GlanceId, mode: WidgetMode) {
    val prefs = AppPrefs(context)
    if (prefs.widgetMode != mode.name) prefs.widgetMode = mode.name

    val widget = TimetableWidget()
    runCatching { widget.update(context, glanceId) }
        .onFailure { Log.w(TAG, "mode=$mode: update(glanceId) failed", it) }
    runCatching { widget.updateAll(context) }
        .onFailure { Log.w(TAG, "mode=$mode: updateAll failed", it) }
}

enum class WidgetMode(val label: String) {
    TODAY("Сегодня"),
    TWO_DAYS("2 дня"),
    WEEK("Неделя");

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
    val studyTint: Color,
    val workTint: Color,
    val rowTint: Color,
    val heroTint: Color,
    val pillTint: Color,
    val divider: Color,
    val sync: Color,
    val syncOff: Color,
    /** Fill of the selected segment in the mode switcher. */
    val modeActive: Color
)

private fun palette(night: Boolean): Palette = if (night) {
    Palette(
        text = Color(0xFFE3E1EB),
        muted = Color(0xFFC4C5D5),
        faint = Color(0xFF8E909F),
        study = Color(0xFFB8C4FF),
        work = Color(0xFFFFB59E),
        studyTint = Color(0xFF7C9CFF),
        workTint = Color(0xFFFFB59E),
        rowTint = Color(0x1FFFFFFF),
        heroTint = Color(0x26FFFFFF),
        pillTint = Color(0x1FFFFFFF),
        divider = Color(0x1FFFFFFF),
        sync = Color(0xFF34D399),
        syncOff = Color(0xFFFBBF24),
        modeActive = Color(0x40FFFFFF)
    )
} else {
    Palette(
        text = Color(0xFF0F172A),
        muted = Color(0xFF475569),
        faint = Color(0xFF64748B),
        study = Color(0xFF1D4ED8),
        work = Color(0xFFB45309),
        studyTint = Color(0xFF2563EB),
        workTint = Color(0xFFF59E0B),
        rowTint = Color(0x8CFFFFFF),
        heroTint = Color(0xB8FFFFFF),
        pillTint = Color(0x8CFFFFFF),
        divider = Color(0x1A0F172A),
        sync = Color(0xFF10B981),
        syncOff = Color(0xFFD97706),
        modeActive = Color(0xF2FFFFFF)
    )
}

// ---------------------------------------------------------------------------
// Root
// ---------------------------------------------------------------------------

@androidx.compose.runtime.Composable
private fun TimetableContent(
    snapshot: WidgetSnapshot,
    mode: WidgetMode,
    zoneName: String,
    night: Boolean
) {
    val zone = runCatching { ZoneId.of(zoneName) }.getOrDefault(ZoneId.systemDefault())
    val now = LocalDateTime.now(zone)
    val size = LocalSize.current
    val pal = palette(night)
    val nearest = nearestEvent(snapshot, now)
    val accent = when {
        nearest?.isStudy == true -> pal.study
        nearest != null -> pal.work
        else -> pal.study
    }
    val compact = size.height < 150.dp || size.width < 210.dp
    val tintAlpha = if (night) 0.16f else 0.10f

    Box(modifier = GlanceModifier.fillMaxSize()) {
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(ImageProvider(R.drawable.widget_glass), ContentScale.FillBounds)
        ) { }
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(ColorProvider(accent.copy(alpha = tintAlpha)))
                .cornerRadius(28.dp)
        ) { }

        if (compact) {
            CompactContent(snapshot, nearest, now, pal, size)
        } else {
            FullContent(snapshot, mode, now, pal, size, night)
        }
    }
}

// ---------------------------------------------------------------------------
// Compact 1x2 / 4x2
// ---------------------------------------------------------------------------

@androidx.compose.runtime.Composable
private fun CompactContent(
    snapshot: WidgetSnapshot,
    next: ScheduleEvent?,
    now: LocalDateTime,
    pal: Palette,
    size: DpSize
) {
    if (next == null) {
        Box(
            modifier = GlanceModifier.fillMaxSize().padding(14.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = "Свободно",
                style = ts(color = pal.muted, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            )
        }
        return
    }

    val accent = if (next.isStudy) pal.study else pal.work
    val ultra = size.height < 92.dp

    if (ultra) {
        Row(
            modifier = GlanceModifier.fillMaxSize().padding(start = 12.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Text(
                text = hhmm(next.start),
                modifier = GlanceModifier.width(38.dp),
                style = ts(color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.width(7.dp))
            Text(
                text = next.title,
                modifier = GlanceModifier.defaultWeight(),
                style = ts(color = pal.text, fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.width(6.dp))
            Text(
                text = countdownShort(next, now),
                style = ts(color = pal.muted, fontSize = 9.5.sp, fontWeight = FontWeight.Medium),
                maxLines = 1
            )
        }
        return
    }

    Column(modifier = GlanceModifier.fillMaxSize().padding(14.dp)) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Dot(accent, 6)
            Spacer(modifier = GlanceModifier.width(5.dp))
            Text(
                text = categoryLabel(next, snapshot.date),
                style = ts(color = accent, fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            CountdownPill(countdown(next, now), accent, pal)
        }

        Spacer(modifier = GlanceModifier.defaultWeight())

        Text(
            text = next.title,
            style = ts(color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold),
            maxLines = 2
        )

        Spacer(modifier = GlanceModifier.defaultWeight())

        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Text(
                text = timeRange(next),
                style = ts(color = pal.muted, fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            val place = next.location?.takeIf { it.isNotBlank() }
            if (place != null) {
                Badge(place, pal)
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
    night: Boolean
) {
    val height = if (size.height.value.isFinite()) size.height.value else 250f
    val maxRows = when (mode) {
        WidgetMode.TODAY -> (((height - 190f) / 52f).toInt()).coerceIn(1, 6)
        WidgetMode.TWO_DAYS -> (((height - 100f) / 52f).toInt()).coerceIn(2, 10)
        WidgetMode.WEEK -> (((height - 60f) / 44f).toInt()).coerceIn(3, 7)
    }

    Column(modifier = GlanceModifier.fillMaxSize().padding(16.dp)) {
        Header(snapshot, mode, pal)
        Spacer(modifier = GlanceModifier.height(10.dp))

        when (mode) {
            WidgetMode.TODAY -> TodayBody(snapshot, now, pal, maxRows, night)
            WidgetMode.TWO_DAYS -> TwoDaysBody(snapshot, now, pal, maxRows)
            WidgetMode.WEEK -> WeekBody(snapshot, now, pal, maxRows)
        }

        Spacer(modifier = GlanceModifier.defaultWeight())
        Footer(pal)
    }
}

@androidx.compose.runtime.Composable
private fun Header(snapshot: WidgetSnapshot, mode: WidgetMode, pal: Palette) {
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = dayLabelShort(snapshot.date),
                style = ts(color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.height(2.dp))
            Row(verticalAlignment = Alignment.Vertical.CenterVertically) {
                Dot(if (snapshot.sonlineOk) pal.sync else pal.syncOff, 5)
                Spacer(modifier = GlanceModifier.width(5.dp))
                Text(
                    text = syncText(snapshot),
                    style = ts(color = pal.muted, fontSize = 9.5.sp, fontWeight = FontWeight.Medium),
                    maxLines = 1
                )
            }
        }
        Spacer(modifier = GlanceModifier.width(8.dp))
        ModeSwitcher(mode, pal)
    }
}

/**
 * Three explicit segments instead of a single cycling label: the current mode is filled,
 * so the state is readable without tapping, and one tap always means one known outcome.
 */
@androidx.compose.runtime.Composable
private fun ModeSwitcher(mode: WidgetMode, pal: Palette) {
    Row(
        modifier = GlanceModifier
            .background(ColorProvider(pal.pillTint))
            .cornerRadius(999.dp)
            .padding(2.dp),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        WidgetMode.entries.forEach { entry ->
            val active = entry == mode
            var segment = GlanceModifier
                .clickable(modeAction(entry))
                .padding(start = 6.dp, top = 4.dp, end = 6.dp, bottom = 4.dp)
            if (active) {
                segment = segment
                    .background(ColorProvider(pal.modeActive))
                    .cornerRadius(999.dp)
            }
            Text(
                text = entry.label,
                modifier = segment,
                style = ts(
                    color = if (active) pal.text else pal.faint,
                    fontSize = 9.5.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                ),
                maxLines = 1
            )
        }
    }
}

private fun modeAction(mode: WidgetMode): Action = when (mode) {
    WidgetMode.TODAY -> actionRunCallback<SetTodayAction>()
    WidgetMode.TWO_DAYS -> actionRunCallback<SetTwoDaysAction>()
    WidgetMode.WEEK -> actionRunCallback<SetWeekAction>()
}

@androidx.compose.runtime.Composable
private fun TodayBody(
    snapshot: WidgetSnapshot,
    now: LocalDateTime,
    pal: Palette,
    maxRows: Int,
    night: Boolean
) {
    val today = snapshot.events
    val hero = today.firstOrNull { isUpcoming(it, now) } ?: nearestEvent(snapshot, now)

    Column {
        if (hero == null) {
            EmptyLine("Ближайших событий нет", pal)
            return@Column
        }

        if (hero.start.take(10) != snapshot.date) {
            Text(
                text = if (today.isEmpty()) "Сегодня свободно" else "На сегодня всё",
                style = ts(color = pal.muted, fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.height(6.dp))
        }

        Hero(hero, now, pal, night)
        Spacer(modifier = GlanceModifier.height(10.dp))

        val rest = today
            .filter { it.id != hero.id && isUpcoming(it, now) }
            .ifEmpty { if (hero.start.take(10) == snapshot.date) emptyList() else snapshot.tomorrow.filter { it.id != hero.id } }

        val shown = rest.take((maxRows - 1).coerceAtLeast(1))
        shown.forEach { event ->
            EventRow(event, now, pal)
            Spacer(modifier = GlanceModifier.height(6.dp))
        }

        val hidden = rest.size - shown.size
        if (hidden > 0) {
            Text(
                text = "ещё $hidden →",
                modifier = GlanceModifier.clickable(actionStartActivity<MainActivity>()),
                style = ts(color = pal.muted, fontSize = 10.sp, fontWeight = FontWeight.Medium),
                maxLines = 1
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun Hero(event: ScheduleEvent, now: LocalDateTime, pal: Palette, night: Boolean) {
    val accent = if (event.isStudy) pal.study else pal.work
    val tag = if (event.isStudy) "Учёба" else "Работа"

    Column(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(ColorProvider(pal.heroTint))
            .cornerRadius(20.dp)
            .padding(12.dp)
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Text(
                text = tag,
                modifier = GlanceModifier
                    .background(ColorProvider(accent.copy(alpha = if (night) 0.22f else 0.14f)))
                    .cornerRadius(999.dp)
                    .padding(start = 8.dp, top = 3.dp, end = 8.dp, bottom = 3.dp),
                style = ts(color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            CountdownPill(countdown(event, now), accent, pal)
        }

        Spacer(modifier = GlanceModifier.height(6.dp))

        Text(
            text = event.title,
            style = ts(color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Bold),
            maxLines = 2
        )

        Spacer(modifier = GlanceModifier.height(6.dp))

        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Text(
                text = timeRange(event),
                style = ts(color = pal.muted, fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            val place = event.location?.takeIf { it.isNotBlank() }
            if (place != null) Badge(place, pal)
        }
    }
}

@androidx.compose.runtime.Composable
private fun TwoDaysBody(
    snapshot: WidgetSnapshot,
    now: LocalDateTime,
    pal: Palette,
    maxRows: Int
) {
    val todayRows = (maxRows / 2).coerceAtLeast(1)
    val tomorrowRows = (maxRows - todayRows).coerceAtLeast(1)

    Column {
        DaySection("Сегодня · ${shortDate(snapshot.date)}", snapshot.events, now, pal, todayRows)
        if (snapshot.tomorrow.isNotEmpty()) {
            Spacer(modifier = GlanceModifier.height(8.dp))
            DaySection(
                "Завтра · ${shortDate(snapshot.tomorrow.first().start.take(10))}",
                snapshot.tomorrow,
                now,
                pal,
                tomorrowRows
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun DaySection(
    title: String,
    events: List<ScheduleEvent>,
    now: LocalDateTime,
    pal: Palette,
    maxRows: Int
) {
    Column {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            Text(
                text = title,
                modifier = GlanceModifier.defaultWeight(),
                style = ts(color = pal.muted, fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                maxLines = 1
            )
            Text(
                text = countsLabel(events),
                style = ts(color = pal.faint, fontSize = 9.sp, fontWeight = FontWeight.Medium),
                maxLines = 1
            )
        }
        Spacer(modifier = GlanceModifier.height(5.dp))

        if (events.isEmpty()) {
            EmptyLine("Свободно", pal)
        } else {
            events.take(maxRows).forEach { event ->
                EventRow(event, now, pal)
                Spacer(modifier = GlanceModifier.height(5.dp))
            }
            if (events.size > maxRows) {
                Text(
                    text = "ещё ${events.size - maxRows} →",
                    modifier = GlanceModifier.clickable(actionStartActivity<MainActivity>()),
                    style = ts(color = pal.faint, fontSize = 9.5.sp),
                    maxLines = 1
                )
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

    Column {
        week.take(maxRows).forEachIndexed { index, day ->
            WeekRow(day, now, pal)
            if (index < minOf(week.size, maxRows) - 1) {
                Box(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(ColorProvider(pal.divider))
                ) { }
            }
        }
        if (week.size > maxRows) {
            Text(
                text = "ещё ${week.size - maxRows} дн. →",
                modifier = GlanceModifier.clickable(actionStartActivity<MainActivity>()),
                style = ts(color = pal.faint, fontSize = 9.5.sp),
                maxLines = 1
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun WeekRow(day: DayEvents, now: LocalDateTime, pal: Palette) {
    val date = runCatching { LocalDate.parse(day.date) }.getOrNull()
    val next = day.events.firstOrNull { isUpcoming(it, now) } ?: day.events.firstOrNull()

    Row(
        modifier = GlanceModifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Column(modifier = GlanceModifier.width(42.dp)) {
            Text(
                text = weekdayShort(date),
                style = ts(color = pal.faint, fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                maxLines = 1
            )
            Text(
                text = date?.dayOfMonth?.toString() ?: "—",
                style = ts(color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                maxLines = 1
            )
        }
        Spacer(modifier = GlanceModifier.width(8.dp))
        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = next?.title ?: "Свободно",
                style = ts(
                    color = if (next == null) pal.faint else pal.text,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1
            )
            if (next != null) {
                Text(
                    text = timeRange(next),
                    style = ts(color = pal.muted, fontSize = 9.5.sp),
                    maxLines = 1
                )
            }
        }
        Text(
            text = countsLabel(day.events),
            style = ts(color = pal.faint, fontSize = 9.sp, fontWeight = FontWeight.Medium),
            maxLines = 1
        )
    }
}

@androidx.compose.runtime.Composable
private fun EventRow(event: ScheduleEvent, now: LocalDateTime, pal: Palette) {
    val accent = if (event.isStudy) pal.study else pal.work
    val past = !isUpcoming(event, now)

    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(ColorProvider(pal.rowTint))
            .cornerRadius(16.dp)
            .padding(10.dp),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Box(
            modifier = GlanceModifier
                .width(3.dp)
                .height(28.dp)
                .background(ColorProvider(if (past) pal.faint else accent))
                .cornerRadius(2.dp)
        ) { }
        Spacer(modifier = GlanceModifier.width(8.dp))
        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = event.title,
                style = ts(
                    color = if (past) pal.muted else pal.text,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1
            )
            Text(
                text = timeRange(event),
                style = ts(color = pal.muted, fontSize = 10.sp),
                maxLines = 1
            )
        }
        event.location?.takeIf { it.isNotBlank() }?.let { place ->
            Text(
                text = place,
                style = ts(color = pal.faint, fontSize = 9.sp),
                maxLines = 1
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun Footer(pal: Palette) {
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Dot(pal.study, 5)
        Spacer(modifier = GlanceModifier.width(4.dp))
        Text(
            text = "Учёба",
            style = ts(color = pal.faint, fontSize = 9.sp, fontWeight = FontWeight.Medium),
            maxLines = 1
        )
        Spacer(modifier = GlanceModifier.width(9.dp))
        Dot(pal.work, 5)
        Spacer(modifier = GlanceModifier.width(4.dp))
        Text(
            text = "Работа",
            style = ts(color = pal.faint, fontSize = 9.sp, fontWeight = FontWeight.Medium),
            maxLines = 1
        )
        Spacer(modifier = GlanceModifier.defaultWeight())
        Text(
            text = "Открыть",
            modifier = GlanceModifier.clickable(actionStartActivity<MainActivity>()),
            style = ts(color = pal.muted, fontSize = 9.5.sp, fontWeight = FontWeight.Medium),
            maxLines = 1
        )
    }
}

// ---------------------------------------------------------------------------
// Small building blocks
// ---------------------------------------------------------------------------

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
private fun CountdownPill(text: String, accent: Color, pal: Palette) {
    Text(
        text = text,
        modifier = GlanceModifier
            .background(ColorProvider(pal.pillTint))
            .cornerRadius(999.dp)
            .padding(start = 8.dp, top = 3.dp, end = 8.dp, bottom = 3.dp),
        style = ts(color = accent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
        maxLines = 1
    )
}

@androidx.compose.runtime.Composable
private fun Badge(text: String, pal: Palette) {
    Text(
        text = text,
        modifier = GlanceModifier
            .background(ColorProvider(pal.pillTint))
            .cornerRadius(9.dp)
            .padding(start = 7.dp, top = 2.dp, end = 7.dp, bottom = 2.dp),
        style = ts(color = pal.muted, fontSize = 9.5.sp, fontWeight = FontWeight.Medium),
        maxLines = 1
    )
}

@androidx.compose.runtime.Composable
private fun EmptyLine(text: String, pal: Palette) {
    Text(
        text = text,
        style = ts(color = pal.faint, fontSize = 11.sp, fontWeight = FontWeight.Medium),
        maxLines = 1
    )
}

// ---------------------------------------------------------------------------
// Time / labels
// ---------------------------------------------------------------------------

private fun parse(value: String): LocalDateTime? =
    runCatching { LocalDateTime.parse(value) }.getOrNull()

private fun isUpcoming(event: ScheduleEvent, now: LocalDateTime): Boolean =
    parse(event.end)?.isAfter(now) == true

private fun nearestEvent(snapshot: WidgetSnapshot, now: LocalDateTime): ScheduleEvent? {
    val fromWeek = snapshot.week.asSequence()
        .flatMap { it.events.asSequence() }
        .filter { isUpcoming(it, now) }
        .minByOrNull { it.start }
    if (fromWeek != null) return fromWeek
    return (snapshot.events + snapshot.tomorrow)
        .filter { isUpcoming(it, now) }
        .minByOrNull { it.start }
        ?: (snapshot.events + snapshot.tomorrow).firstOrNull()
}

private fun hhmm(value: String): String {
    val time = value.substringAfter('T', "")
    return if (time.length >= 5) time.take(5) else value.takeLast(5)
}

private fun timeRange(event: ScheduleEvent): String = "${hhmm(event.start)} – ${hhmm(event.end)}"

private fun countdown(event: ScheduleEvent, now: LocalDateTime): String {
    val start = parse(event.start) ?: return ""
    val end = parse(event.end) ?: start
    if (!now.isBefore(start) && !now.isAfter(end)) return "сейчас"
    if (now.isAfter(end)) return "прошло"

    val minutes = Duration.between(now, start).toMinutes()
    return when {
        minutes < 1 -> "сейчас"
        minutes < 60 -> "через $minutes мин"
        minutes < 24 * 60 -> {
            val h = minutes / 60
            val m = minutes % 60
            if (m == 0L) "через $h ч" else "через $h ч $m м"
        }
        else -> {
            val days = minutes / (24 * 60)
            val h = (minutes % (24 * 60)) / 60
            if (h == 0L) "через $days д" else "через $days д $h ч"
        }
    }
}

private fun countdownShort(event: ScheduleEvent, now: LocalDateTime): String {
    val start = parse(event.start) ?: return ""
    val minutes = Duration.between(now, start).toMinutes()
    return when {
        minutes < 0 -> hhmm(event.start)
        minutes < 60 -> "$minutes мин"
        minutes < 24 * 60 -> "${minutes / 60} ч"
        else -> "${minutes / (24 * 60)} д"
    }
}

private fun categoryLabel(event: ScheduleEvent, today: String): String {
    val kind = if (event.isStudy) "Учёба" else "Работа"
    val date = event.start.take(10)
    return when (date) {
        today -> "$kind · Далее"
        runCatching { LocalDate.parse(today).plusDays(1).toString() }.getOrDefault("") -> "$kind · Завтра"
        else -> "$kind · ${shortDate(date)}"
    }
}

private val MONTHS_SHORT = arrayOf(
    "янв", "фев", "мар", "апр", "мая", "июн",
    "июл", "авг", "сен", "окт", "ноя", "дек"
)

/** Header date, e.g. «Чт, 3 дек» — compact enough to leave room for the mode switcher. */
private fun dayLabelShort(iso: String): String {
    val date = runCatching { LocalDate.parse(iso) }.getOrNull() ?: return "Сегодня"
    return "${weekdayShort(date)}, ${date.dayOfMonth} ${MONTHS_SHORT[date.monthValue - 1]}"
}

private fun shortDate(iso: String): String {
    val date = runCatching { LocalDate.parse(iso) }.getOrNull() ?: return "—"
    return "${date.dayOfMonth} ${MONTHS_SHORT[date.monthValue - 1]}"
}

private fun weekdayShort(date: LocalDate?): String {
    if (date == null) return "—"
    return when (date.dayOfWeek.value) {
        1 -> "Пн"
        2 -> "Вт"
        3 -> "Ср"
        4 -> "Чт"
        5 -> "Пт"
        6 -> "Сб"
        else -> "Вс"
    }
}

private fun countsLabel(events: List<ScheduleEvent>): String {
    if (events.isEmpty()) return "—"
    val study = events.count { it.isStudy }
    val work = events.count { !it.isStudy }
    val parts = ArrayList<String>(2)
    if (study > 0) parts += "$study ${plural(study, "пара", "пары", "пар")}"
    if (work > 0) parts += "$work ${plural(work, "смена", "смены", "смен")}"
    return parts.joinToString(" · ")
}

private fun plural(n: Int, one: String, few: String, many: String): String {
    val mod10 = n % 10
    val mod100 = n % 100
    return when {
        mod10 == 1 && mod100 != 11 -> one
        mod10 in 2..4 && mod100 !in 12..14 -> few
        else -> many
    }
}

private fun syncText(snapshot: WidgetSnapshot): String {
    if (snapshot.sonlineOk) {
        val time = runCatching {
            Instant.ofEpochMilli(snapshot.updatedAt)
                .atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("HH:mm"))
        }.getOrDefault("—")
        return "Sonline · $time"
    }
    val message = snapshot.message?.removePrefix("Sonline: ")?.take(22)
    return message?.takeIf { it.isNotBlank() } ?: "Sonline · нет связи"
}


// Glance's TextStyle requires a ColorProvider; the palette keeps plain Colors.
private fun ts(
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
    fontWeight: FontWeight = FontWeight.Normal
): TextStyle = TextStyle(
    color = ColorProvider(color),
    fontSize = fontSize,
    fontWeight = fontWeight
)
