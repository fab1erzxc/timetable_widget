package com.makar1.timetable.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.LocalState
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.fillMaxSize
import com.makar1.timetable.R
import com.makar1.timetable.data.EveningPreviewSettings
import com.makar1.timetable.data.WidgetSnapshot
import com.makar1.timetable.util.EventFormat
import java.time.LocalDateTime
import java.time.ZoneId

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
            val snapshot = freshestSnapshot(state.toWidgetSnapshot(), seeded.snapshot)
            val mode = state?.get(WidgetState.MODE)?.let(WidgetMode::from) ?: seeded.mode
            val showClients = state?.get(WidgetState.SHOW_CLIENTS) ?: seeded.showClients
            val eveningSettings = state.toEveningPreviewSettings() ?: seeded.eveningSettings
            TimetableContent(snapshot, mode, showClients, eveningSettings)
        }
    }
}

class TimetableWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TimetableWidget()
}

enum class WidgetMode(val label: String, val chipLabel: String) {
    TODAY("День", "День"),
    WEEK("Неделя", "Нед");

    companion object {
        fun from(value: String): WidgetMode =
            entries.firstOrNull { it.name == value } ?: TODAY
    }
}

@Composable
private fun TimetableContent(
    snapshot: WidgetSnapshot,
    mode: WidgetMode,
    showClients: Boolean,
    eveningSettings: EveningPreviewSettings
) {
    val zone = runCatching { ZoneId.of(snapshot.timezone) }.getOrDefault(ZoneId.systemDefault())
    val now = LocalDateTime.now(zone)
    // SizeMode.Exact -> LocalSize is the real widget area, not a snapped bucket.
    val size = LocalSize.current
    val nearest = EventFormat.nearestEvent(snapshot, now)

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
            else -> FullContent(snapshot, mode, now, zone, size, showClients, eveningSettings)
        }
    }
}
