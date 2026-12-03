package com.makar1.timetable.widget

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.appwidget.state.updateAppWidgetState
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.data.WidgetSnapshot
import kotlinx.serialization.json.Json

/**
 * The widget renders from Glance state, not from prefs or files.
 *
 * Glance keeps one composition per widget *session*, and `update()` / `updateAll()` do not
 * re-run `provideGlance` while that session is alive: they only re-read the widget's Glance
 * state (`AppWidgetSession.UpdateGlanceState`) and recompose the cached content lambda.
 * Everything captured before `provideContent { }` — mode, snapshot, theme — therefore stays
 * frozen for the whole session, which is why taps and refreshes "worked" only minutes later,
 * whenever the session happened to be torn down.
 *
 * Writing the data into the widget state and reading it inside the composable makes every
 * update land on the next frame instead.
 */
internal object WidgetState {
    val SNAPSHOT = stringPreferencesKey("snapshot_json")
    val MODE = stringPreferencesKey("mode")

    /**
     * Bumped on every publish. Guarantees the state actually differs, so Glance recomposes
     * even when only time-dependent content changed (countdowns, "now" markers).
     */
    val REVISION = stringPreferencesKey("revision")

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(snapshot: WidgetSnapshot?): String =
        snapshot?.let { runCatching { json.encodeToString(WidgetSnapshot.serializer(), it) }.getOrNull() }
            .orEmpty()
}

/** Snapshot as it was last published into the widget state, if any. */
internal fun Preferences?.toWidgetSnapshot(): WidgetSnapshot? =
    this?.get(WidgetState.SNAPSHOT)
        ?.takeIf { it.isNotBlank() }
        ?.let { runCatching { WidgetState.json.decodeFromString<WidgetSnapshot>(it) }.getOrNull() }

/** Pushes the current schedule and mode into every widget instance and redraws them. */
internal object WidgetUpdater {

    private const val TAG = "WidgetUpdater"

    suspend fun publish(context: Context) {
        val app = context.applicationContext
        val snapshot = runCatching { ScheduleRepository(app).snapshotForToday() }.getOrNull()
        val encoded = WidgetState.encode(snapshot)
        val mode = AppPrefs(app).widgetMode

        val ids = widgetIds(app)
        if (ids.isEmpty()) Log.w(TAG, "no widget instances to publish to")
        ids.forEach { id -> writeState(app, id, encoded, mode) }

        // A state write alone does not wake a live session; this call makes it re-read the
        // state, or starts a session when there is none.
        val widget = TimetableWidget()
        ids.forEach { id ->
            runCatching { widget.update(app, id) }
                .onFailure { Log.w(TAG, "widget update failed for $id", it) }
        }
    }

    /**
     * Called when a session starts. The composition still sees the state as it was read at
     * session start, so the freshly built values are returned as a fallback.
     */
    suspend fun seed(context: Context, id: GlanceId): Seeded {
        val app = context.applicationContext
        val snapshot = runCatching { ScheduleRepository(app).snapshotForToday() }.getOrNull()
        val mode = WidgetMode.from(AppPrefs(app).widgetMode)
        writeState(app, id, WidgetState.encode(snapshot), mode.name)
        return Seeded(snapshot, mode)
    }

    /**
     * Widget ids straight from [android.widget.AppWidgetManager]: no dependency on Glance's
     * receiver→provider bookkeeping in its DataStore, which is what `updateAll` goes through.
     */
    private fun widgetIds(context: Context): List<GlanceId> {
        val manager = android.appwidget.AppWidgetManager.getInstance(context)
        val provider = android.content.ComponentName(context, TimetableWidgetReceiver::class.java)
        return runCatching {
            manager.getAppWidgetIds(provider).map { androidx.glance.appwidget.AppWidgetId(it) }
        }.getOrDefault(emptyList())
    }

    private suspend fun writeState(context: Context, id: GlanceId, encoded: String, mode: String) {
        runCatching {
            updateAppWidgetState(context, id) { prefs ->
                if (encoded.isNotEmpty()) prefs[WidgetState.SNAPSHOT] = encoded
                prefs[WidgetState.MODE] = mode
                prefs[WidgetState.REVISION] = System.currentTimeMillis().toString()
            }
        }.onFailure { Log.w(TAG, "state write failed", it) }
    }

    /** Values captured when the session starts, used only if the state is still behind. */
    class Seeded(val snapshot: WidgetSnapshot?, val mode: WidgetMode)
}
