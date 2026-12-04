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

class TimetableWidget : GlanceAppWidget(R.layout.widget_error) {

    // Exact gives the composition the real widget size instead of a snapped bucket, and needs a
    // single layout instead of one per candidate size. With SizeMode.Responsive Glance built a
    // layout for every entry in the set (17 of them) on each update, which failed the whole
    // update on device and left the launcher showing "Can't display content".
    override val sizeMode: SizeMode = SizeMode.Exact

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
    // SizeMode.Exact -> LocalSize is the real widget area, not a snapped bucket.
    val size = LocalSize.current
    val nearest = nearestEvent(snapshot, now)

    Box(modifier = GlanceModifier.fillMaxSize()) {
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(ImageProvider(R.drawable.widget_glass), ContentScale.FillBounds)
        ) { }

        when {
            size.width < 210.dp || size.height < 92.dp ->
                CompactCard(snapshot, nearest, now, size)
            size.height < 150.dp -> Wide4x2(snapshot, nearest, now, showClients)
            else -> FullContent(snapshot, mode, now, size, showClients)
        }
    }
}

// ---------------------------------------------------------------------------
// Compact card: 1x2, 1x3, 1x4 and short wide tiles
// ---------------------------------------------------------------------------

/**
 * One card for every small widget: [dot + start time + countdown] on the first line, the
 * lesson/service name underneath. No end time and no client name on purpose — at this size they
 * only steal characters from the title. Extra height grows and centres the title instead of
 * adding rows, so 1x2, 1x3 and 1x4 read as the same card.
 */
@androidx.compose.runtime.Composable
private fun CompactCard(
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
                text = EventFormat.hhmm(next.start),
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

// ---------------------------------------------------------------------------
// 4x2 Wide Asymmetric Split
// ---------------------------------------------------------------------------

@androidx.compose.runtime.Composable
private fun Wide4x2(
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
    val bodyDp = WidgetBudget.bodyHeight(size.height.value, needsStatusLine(snapshot))
    val widthDp = size.width.value.let { if (it.isFinite() && it > 0f) it else 250f }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Header(snapshot, mode)
        Spacer(modifier = GlanceModifier.height(10.dp))

        when (mode) {
            WidgetMode.TODAY -> TodayBody(snapshot, now, bodyDp, widthDp, showClients)
            WidgetMode.TWO_DAYS -> TwoDaysBody(snapshot, now, bodyDp, showClients)
            WidgetMode.WEEK -> WeekBody(snapshot, now, bodyDp)
        }
    }
}

@androidx.compose.runtime.Composable
private fun Header(snapshot: WidgetSnapshot, mode: WidgetMode) {
    val showStatusLine = needsStatusLine(snapshot)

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
    bodyDp: Float,
    widthDp: Float,
    showClients: Boolean
) {
    val todayUpcoming = snapshot.events.filter { EventFormat.isUpcoming(it, now) }
    val heroTextWidth = (widthDp - 60f).coerceAtLeast(80f)

    Column(modifier = GlanceModifier.fillMaxWidth()) {
        if (todayUpcoming.isNotEmpty()) {
            val hero = todayUpcoming.first()
            Hero(hero, snapshot.date, now, showClients)

            val heroDp = WidgetBudget.heroHeight(
                titleChars = EventFormat.displayTitle(hero).length,
                textWidthDp = heroTextWidth,
                hasProgress = EventFormat.eventProgress(hero, now) != null
            )
            val recentPast = snapshot.events.lastOrNull { !EventFormat.isUpcoming(it, now) }
            val restToday = todayUpcoming.drop(1)
            // A two-line meta row is taller, so the budget has to know about it before counting.
            val allowMeta = bodyDp >= 260f && restToday.size <= 3
            val stepDp = if (allowMeta) WidgetBudget.ROW_META else WidgetBudget.ROW
            val plan = planSlots(
                spaceDp = bodyDp - heroDp - WidgetBudget.SECTION_GAP,
                maxRows = Int.MAX_VALUE,
                upcoming = restToday,
                recentPast = recentPast,
                stepDp = stepDp
            )

            var usedDp = heroDp
            if (!plan.isEmpty) usedDp += WidgetBudget.SECTION_GAP + plan.heightDp

            // Everything today is visible: spend the leftover height on tomorrow, not on empty glass.
            val tomorrowPlan = if (plan.hidden == 0 && !plan.showMore && snapshot.tomorrow.isNotEmpty()) {
                planSlots(
                    spaceDp = bodyDp - usedDp - WidgetBudget.SECTION_GAP - WidgetBudget.SECTION_TITLE,
                    maxRows = Int.MAX_VALUE,
                    upcoming = snapshot.tomorrow,
                    recentPast = null
                ).takeIf { !it.isEmpty }
            } else {
                null
            }
            if (tomorrowPlan != null) {
                usedDp += WidgetBudget.SECTION_GAP + WidgetBudget.SECTION_TITLE + tomorrowPlan.heightDp
            }

            // Leftover height becomes air between rows, so a short day spreads instead of hanging.
            val rowPaddingDp = 2f + WidgetBudget.rowPaddingBonus(
                bodyDp - usedDp,
                plan.events.size + (tomorrowPlan?.events?.size ?: 0)
            )

            if (!plan.isEmpty) {
                Spacer(modifier = GlanceModifier.height(10.dp))
                if (plan.events.isNotEmpty()) {
                    SlotList(
                        events = plan.events,
                        now = now,
                        showClients = showClients,
                        allowTwoLines = allowMeta,
                        rowPaddingDp = rowPaddingDp
                    )
                }
                if (plan.showMore) {
                    Spacer(modifier = GlanceModifier.height(4.dp))
                    MoreRow("Ещё ${plan.hidden} →")
                }
            }

            if (tomorrowPlan != null) {
                val tomorrowDate = snapshot.tomorrow.first().start.take(10)
                Spacer(modifier = GlanceModifier.height(10.dp))
                SectionTitle(
                    title = "Завтра · ${EventFormat.shortDate(tomorrowDate)}",
                    count = EventFormat.countsCompact(snapshot.tomorrow)
                )
                Spacer(modifier = GlanceModifier.height(5.dp))
                if (tomorrowPlan.events.isNotEmpty()) {
                    SlotList(
                        events = tomorrowPlan.events,
                        now = now,
                        showClients = showClients,
                        allowTwoLines = false,
                        rowPaddingDp = rowPaddingDp
                    )
                }
                if (tomorrowPlan.showMore) {
                    Spacer(modifier = GlanceModifier.height(4.dp))
                    MoreRow("Ещё ${tomorrowPlan.hidden} завтра →")
                }
            }
            return@Column
        }

        // Nothing left today: status line, optional last event, then the nearest upcoming one.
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

        val heroDp = WidgetBudget.heroHeight(
            titleChars = EventFormat.displayTitle(next).length,
            textWidthDp = heroTextWidth,
            hasProgress = EventFormat.eventProgress(next, now) != null
        )
        val nextDate = next.start.take(10)
        val sameDaySource = (snapshot.week.firstOrNull { it.date == nextDate }?.events ?: snapshot.tomorrow)
            .filter { it.id != next.id && EventFormat.isUpcoming(it, now) }

        // A past row is only worth a line when it does not push the hero or the next rows out.
        val followingDp = if (sameDaySource.isEmpty()) 0f else WidgetBudget.SECTION_GAP + WidgetBudget.ROW
        val pastToShow = recentPast?.takeIf {
            bodyDp - 13f - 4f - WidgetBudget.ROW - 8f - heroDp - followingDp >= 0f
        }

        val headerLabel = if (recentPast != null && pastToShow == null) {
            "$statusTitle · последнее ${EventFormat.hhmm(recentPast.start)}"
        } else {
            statusTitle
        }
        Text(
            text = headerLabel,
            style = ts(WidgetPalette.muted, 11.sp, FontWeight.Bold),
            maxLines = 1
        )
        var usedDp = 13f

        if (pastToShow != null) {
            Spacer(modifier = GlanceModifier.height(4.dp))
            EventSlotRow(pastToShow, now, showClients, showMetaLine = false)
            usedDp += 4f + WidgetBudget.ROW
        }

        Spacer(modifier = GlanceModifier.height(8.dp))
        usedDp += 8f
        Hero(next, snapshot.date, now, showClients)
        usedDp += heroDp

        val plan = planSlots(
            spaceDp = bodyDp - usedDp - WidgetBudget.SECTION_GAP,
            maxRows = Int.MAX_VALUE,
            upcoming = sameDaySource,
            recentPast = null
        )
        if (!plan.isEmpty) {
            Spacer(modifier = GlanceModifier.height(10.dp))
            if (plan.events.isNotEmpty()) {
                val bonus = WidgetBudget.rowPaddingBonus(
                    bodyDp - usedDp - WidgetBudget.SECTION_GAP,
                    plan.events.size
                )
                SlotList(
                    events = plan.events,
                    now = now,
                    showClients = showClients,
                    allowTwoLines = false,
                    rowPaddingDp = 2f + bonus
                )
            }
            if (plan.showMore) {
                Spacer(modifier = GlanceModifier.height(4.dp))
                MoreRow("Ещё ${plan.hidden} →")
            }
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
    bodyDp: Float,
    showClients: Boolean
) {
    val upcomingToday = snapshot.events.filter { EventFormat.isUpcoming(it, now) }
    val recentPast = snapshot.events.lastOrNull { !EventFormat.isUpcoming(it, now) }
    val todayNeed = upcomingToday.size + if (recentPast != null) 1 else 0
    val tomorrowNeed = snapshot.tomorrow.size

    // The layout already paid for the sections and for every "Ещё N →" line it will print.
    val layout = WidgetBudget.twoDayLayout(bodyDp, todayNeed, tomorrowNeed)
    val fixedDp = WidgetBudget.SECTION_TITLE * 2 + WidgetBudget.SECTION_GAP + WidgetBudget.SAFETY

    val todayPlan = planSlots(
        spaceDp = layout.todayRows * WidgetBudget.ROW + WidgetBudget.SAFETY +
            (if (layout.todayHasMore) WidgetBudget.MORE else 0f),
        maxRows = layout.todayRows,
        upcoming = upcomingToday,
        recentPast = recentPast
    )
    val tomorrowPlan = planSlots(
        spaceDp = layout.tomorrowRows * WidgetBudget.ROW + WidgetBudget.SAFETY +
            (if (layout.tomorrowHasMore) WidgetBudget.MORE else 0f),
        maxRows = layout.tomorrowRows,
        upcoming = snapshot.tomorrow,
        recentPast = null
    )

    val surplusDp = bodyDp - fixedDp - todayPlan.heightDp - tomorrowPlan.heightDp
    val rowPaddingDp = 2f + WidgetBudget.rowPaddingBonus(
        surplusDp,
        todayPlan.events.size + tomorrowPlan.events.size
    )

    Column(modifier = GlanceModifier.fillMaxWidth()) {
        DaySection(
            title = "Сегодня · ${EventFormat.shortDate(snapshot.date)}",
            countText = EventFormat.countsLabel(snapshot.events),
            plan = todayPlan,
            moreLabel = "Ещё ${todayPlan.hidden} →",
            now = now,
            showClients = showClients,
            rowPaddingDp = rowPaddingDp
        )

        // With no row left the section would only print "Свободно" — skip it instead of clipping.
        if (layout.tomorrowRows > 0 || snapshot.tomorrow.isEmpty()) {
            Spacer(modifier = GlanceModifier.height(10.dp))
            val tomorrowIso = snapshot.tomorrow.firstOrNull()?.start?.take(10)
                ?: runCatching { LocalDate.parse(snapshot.date).plusDays(1).toString() }.getOrDefault("")
            DaySection(
                title = "Завтра · ${EventFormat.shortDate(tomorrowIso)}",
                countText = EventFormat.countsLabel(snapshot.tomorrow),
                plan = tomorrowPlan,
                moreLabel = "Ещё ${tomorrowPlan.hidden} →",
                now = now,
                showClients = showClients,
                rowPaddingDp = rowPaddingDp
            )
        }
    }
}

@androidx.compose.runtime.Composable
private fun DaySection(
    title: String,
    countText: String,
    plan: SlotPlan,
    moreLabel: String,
    now: LocalDateTime,
    showClients: Boolean,
    rowPaddingDp: Float
) {
    Column(modifier = GlanceModifier.fillMaxWidth()) {
        SectionTitle(title, countText)
        Spacer(modifier = GlanceModifier.height(6.dp))

        if (plan.events.isEmpty()) {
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
            SlotList(
                events = plan.events,
                now = now,
                showClients = showClients,
                allowTwoLines = false,
                rowPaddingDp = rowPaddingDp
            )
        }

        if (plan.showMore) {
            Spacer(modifier = GlanceModifier.height(4.dp))
            MoreRow(moreLabel)
        }
    }
}

@androidx.compose.runtime.Composable
private fun WeekBody(
    snapshot: WidgetSnapshot,
    now: LocalDateTime,
    bodyDp: Float
) {
    val week = snapshot.week.ifEmpty {
        listOf(
            DayEvents(snapshot.date, snapshot.events),
            DayEvents(snapshot.tomorrow.firstOrNull()?.start?.take(10) ?: "", snapshot.tomorrow)
        )
    }
    val visible = week
        .take(WidgetBudget.weekRows(bodyDp))
        .let { rows ->
            // Reserve a line for "Ещё N дн. →" when the week does not fit as a whole.
            if (rows.size < week.size) {
                week.take(WidgetBudget.weekRows(bodyDp - WidgetBudget.MORE).coerceAtLeast(1))
            } else {
                rows
            }
        }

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

@androidx.compose.runtime.Composable
private fun EventSlotRow(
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
private fun CountdownPill(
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

/** Events that fit into a slot list, plus what had to be left out. */
private class SlotPlan(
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
private fun planSlots(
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

/** The status line under the date is shown only when something is actually wrong. */
private fun needsStatusLine(snapshot: WidgetSnapshot): Boolean =
    !snapshot.sonlineOk || syncIsStale(snapshot)

private fun syncIsStale(snapshot: WidgetSnapshot): Boolean =
    snapshot.updatedAt > 0L && (System.currentTimeMillis() - snapshot.updatedAt) > 2 * 60 * 60 * 1000L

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
