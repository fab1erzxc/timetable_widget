package com.makar1.timetable.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.action.actionStartActivity as actionStartActivityIntent
import androidx.glance.appwidget.cornerRadius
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
import com.makar1.timetable.MainActivity
import com.makar1.timetable.R
import com.makar1.timetable.data.DayEvents
import com.makar1.timetable.data.EveningPreviewSettings
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.data.ScheduleNotificationPlanner
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.util.EventFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

// ---------------------------------------------------------------------------
// Full 4xN: Header, TodayBody, WeekBody
// ---------------------------------------------------------------------------

@Composable
internal fun FullContent(
    snapshot: WidgetSnapshot,
    mode: WidgetMode,
    now: LocalDateTime,
    zone: ZoneId,
    size: DpSize,
    showClients: Boolean,
    eveningSettings: EveningPreviewSettings
) {
    val subtitle = resolveHeaderSubtitle(snapshot, mode, now.atZone(zone), eveningSettings)
    val bodyDp = WidgetBudget.bodyHeight(size.height.value, subtitle != null)
    val widthDp = size.width.value.let { if (it.isFinite() && it > 0f) it else 250f }

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Header(snapshot, mode, subtitle)
        Spacer(modifier = GlanceModifier.height(10.dp))

        when (mode) {
            WidgetMode.TODAY -> TodayBody(snapshot, now, bodyDp, widthDp, showClients)
            WidgetMode.WEEK -> WeekBody(snapshot, now, bodyDp)
        }
    }
}

@Composable
private fun Header(
    snapshot: WidgetSnapshot,
    mode: WidgetMode,
    subtitle: WidgetHeaderSubtitle?
) {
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
            if (subtitle != null) {
                Spacer(modifier = GlanceModifier.height(1.dp))
                val subtitleColor = when (subtitle.tone) {
                    HeaderSubtitleTone.ERROR -> WidgetPalette.work
                    HeaderSubtitleTone.BEDTIME -> WidgetPalette.muted
                    HeaderSubtitleTone.STALE -> WidgetPalette.faint
                }
                Text(
                    text = subtitle.text,
                    style = ts(
                        color = subtitleColor,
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

@Composable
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

@Composable
private fun TodayBody(
    snapshot: WidgetSnapshot,
    now: LocalDateTime,
    bodyDp: Float,
    widthDp: Float,
    showClients: Boolean
) {
    val todayUpcoming = snapshot.events.filter { EventFormat.isActiveUpcoming(it, now) }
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
            val recentPast = EventFormat.recentPast(snapshot.events, now)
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
        val recentPast = EventFormat.recentPast(snapshot.events, now)
        val statusTitle = if (snapshot.events.none { !EventFormat.isCanceled(it) }) "Сегодня свободно" else "На сегодня всё"
        val next = EventFormat.nearestEvent(snapshot, now)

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
            .filter { it.id != next.id && EventFormat.isActiveUpcoming(it, now) }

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

@Composable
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

@Composable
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

@Composable
private fun WeekRow(
    day: DayEvents,
    isToday: Boolean,
    now: LocalDateTime
) {
    val date = runCatching { LocalDate.parse(day.date) }.getOrNull()
    val lead = day.events.firstOrNull { EventFormat.isActiveUpcoming(it, now) }
        ?: day.events.firstOrNull { !EventFormat.isCanceled(it) }
        ?: day.events.firstOrNull()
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
@Composable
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

private const val STALE_SYNC_THRESHOLD_MS = 2 * 60 * 60 * 1000L

internal enum class HeaderSubtitleTone { BEDTIME, STALE, ERROR }

internal data class WidgetHeaderSubtitle(
    val text: String,
    val tone: HeaderSubtitleTone
)

internal fun resolveHeaderSubtitle(
    snapshot: WidgetSnapshot,
    mode: WidgetMode,
    now: ZonedDateTime,
    eveningSettings: EveningPreviewSettings,
    nowMillis: Long = now.toInstant().toEpochMilli()
): WidgetHeaderSubtitle? {
    val bedtime = if (mode == WidgetMode.TODAY) {
        ScheduleNotificationPlanner.resolveWidgetEveningBedtime(snapshot, eveningSettings, now)
    } else {
        null
    }
    val bedtimeText = bedtime?.let { "Отбой ~%02d:%02d".format(it.hour, it.minute) }
    val hasSyncWarning = !snapshot.sonlineOk || syncIsStale(snapshot, nowMillis)
    val warningText = if (hasSyncWarning) syncWarningText(snapshot) else null

    return when {
        bedtimeText != null && warningText != null -> WidgetHeaderSubtitle(
            text = "$bedtimeText · $warningText",
            tone = if (snapshot.sonlineOk) HeaderSubtitleTone.BEDTIME else HeaderSubtitleTone.ERROR
        )
        bedtimeText != null -> WidgetHeaderSubtitle(
            text = bedtimeText,
            tone = HeaderSubtitleTone.BEDTIME
        )
        warningText != null -> WidgetHeaderSubtitle(
            text = warningText,
            tone = if (snapshot.sonlineOk) HeaderSubtitleTone.STALE else HeaderSubtitleTone.ERROR
        )
        else -> null
    }
}

internal fun syncIsStale(
    snapshot: WidgetSnapshot,
    nowMillis: Long = System.currentTimeMillis()
): Boolean {
    val lastSync = snapshot.effectiveLastSync
    return lastSync > 0L && (nowMillis - lastSync) > STALE_SYNC_THRESHOLD_MS
}

private fun syncWarningText(snapshot: WidgetSnapshot): String {
    if (snapshot.sonlineOk) {
        val time = runCatching {
            Instant.ofEpochMilli(snapshot.effectiveLastSync)
                .atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("HH:mm"))
        }.getOrDefault("—")
        return "обновлено $time"
    }
    val message = snapshot.message?.removePrefix("Sonline: ")?.take(22)
    return message?.takeIf { it.isNotBlank() } ?: "нет связи"
}
