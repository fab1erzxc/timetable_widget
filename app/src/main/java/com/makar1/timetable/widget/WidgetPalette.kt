package com.makar1.timetable.widget

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnit
import androidx.glance.color.ColorProvider
import androidx.glance.text.FontWeight
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.makar1.timetable.R
import com.makar1.timetable.data.ScheduleEvent
import com.makar1.timetable.util.EventFormat

// ---------------------------------------------------------------------------
// Day/Night-aware Palette (resolved by the launcher at render time)
// ---------------------------------------------------------------------------

internal object WidgetPalette {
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

internal fun heroDrawable(event: ScheduleEvent): Int = when {
    EventFormat.isCanceled(event) -> R.drawable.widget_hero
    event.isStudy -> R.drawable.widget_hero_study
    else -> R.drawable.widget_hero_work
}

internal fun accentColor(event: ScheduleEvent): ColorProvider = when {
    EventFormat.isCanceled(event) -> WidgetPalette.pastText
    event.isStudy -> WidgetPalette.study
    else -> WidgetPalette.work
}

internal fun barColor(event: ScheduleEvent): ColorProvider = when {
    EventFormat.isCanceled(event) -> WidgetPalette.pastBar
    event.isStudy -> WidgetPalette.studyBar
    else -> WidgetPalette.workBar
}

internal fun softAccentColor(event: ScheduleEvent): ColorProvider = when {
    EventFormat.isCanceled(event) -> WidgetPalette.pastSoft
    event.isStudy -> WidgetPalette.studySoft
    else -> WidgetPalette.workSoft
}

internal fun ts(
    color: ColorProvider,
    fontSize: TextUnit,
    fontWeight: FontWeight = FontWeight.Normal
): TextStyle = TextStyle(
    color = color,
    fontSize = fontSize,
    fontWeight = fontWeight
)
