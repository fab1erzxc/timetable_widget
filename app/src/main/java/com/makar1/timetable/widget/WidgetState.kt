package com.makar1.timetable.widget

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.appwidget.state.updateAppWidgetState
import com.makar1.timetable.data.AppPrefs
import com.makar1.timetable.data.EveningPreviewSettings
import com.makar1.timetable.data.ScheduleRepository
import com.makar1.timetable.data.WidgetSnapshot
import kotlinx.serialization.json.Json

/**
 * The widget renders from Glance state, not from prefs or files.
 *
 * Writing the data into the widget state and reading it inside the composable makes every
 * update land on the next frame instead of waiting for the Glance session to restart.
 */
internal object WidgetState {
    val SNAPSHOT = stringPreferencesKey("snapshot_json")
    val MODE = stringPreferencesKey("mode")
    val SHOW_CLIENTS = booleanPreferencesKey("show_clients")
    val EVENING_SETTINGS = stringPreferencesKey("evening_sleep_settings")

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

    fun encodeEveningSettings(settings: EveningPreviewSettings): String =
        "${settings.effectiveSleepMinutes},${settings.effectiveMorningPrepMinutes}," +
            "${settings.effectiveWindDownMinutes},${settings.effectiveCutoffMinutes}"

    fun decodeEveningSettings(raw: String?): EveningPreviewSettings? {
        val parts = raw?.trim()?.takeIf { it.isNotEmpty() }?.split(',') ?: return null
        if (parts.size != 4) return null
        val sleep = parts[0].toIntOrNull() ?: return null
        val prep = parts[1].toIntOrNull() ?: return null
        val windDown = parts[2].toIntOrNull() ?: return null
        val cutoff = parts[3].toIntOrNull() ?: return null
        return EveningPreviewSettings(
            enabled = true,
            sleepMinutes = EveningPreviewSettings.clampSleepMinutes(sleep),
            morningPrepMinutes = EveningPreviewSettings.clampMorningPrepMinutes(prep),
            windDownMinutes = EveningPreviewSettings.clampWindDownMinutes(windDown),
            cutoffMinutesOfDay = EveningPreviewSettings.clampCutoffMinutes(cutoff)
        )
    }
}

/** Snapshot as it was last published into the widget state, if any. */
internal fun Preferences?.toWidgetSnapshot(): WidgetSnapshot? =
    this?.get(WidgetState.SNAPSHOT)
        ?.takeIf { it.isNotBlank() }
        ?.let { runCatching { WidgetState.json.decodeFromString<WidgetSnapshot>(it) }.getOrNull() }

/** Sleep settings as last published into the widget state, if any. */
internal fun Preferences?.toEveningPreviewSettings(): EveningPreviewSettings? =
    WidgetState.decodeEveningSettings(this?.get(WidgetState.EVENING_SETTINGS))

/**
 * Picks the newer snapshot between Glance state and the session seed.
 * Compares calendar date before timestamp so a midnight seed with an unchanged `updatedAt`
 * never loses to yesterday's state.
 */
internal fun freshestSnapshot(fromState: WidgetSnapshot?, seeded: WidgetSnapshot?): WidgetSnapshot =
    when {
        fromState == null -> seeded ?: WidgetSnapshot()
        seeded == null -> fromState
        fromState.date != seeded.date -> if (fromState.date > seeded.date) fromState else seeded
        fromState.updatedAt >= seeded.updatedAt -> fromState
        else -> seeded
    }

/** Pushes the current schedule and mode into every widget instance and redraws them. */
internal object WidgetUpdater {

    private const val TAG = "WidgetUpdater"

    private data class Payload(
        val snapshot: WidgetSnapshot?,
        val encoded: String,
        val mode: WidgetMode,
        val showClients: Boolean,
        val eveningSettings: EveningPreviewSettings
    )

    private fun loadPayload(context: Context): Payload {
        val prefs = AppPrefs(context)
        val snapshot = runCatching { ScheduleRepository(context).snapshotForToday() }.getOrNull()
        return Payload(
            snapshot = snapshot,
            encoded = WidgetState.encode(snapshot),
            mode = WidgetMode.from(prefs.widgetMode),
            showClients = prefs.showClientsInWidget,
            eveningSettings = prefs.eveningPreviewSettings()
        )
    }

    suspend fun publish(context: Context) {
        val app = context.applicationContext
        val payload = loadPayload(app)

        val ids = widgetIds(app)
        if (ids.isEmpty()) Log.w(TAG, "no widget instances to publish to")
        ids.forEach { id -> writeState(app, id, payload) }

        val widget = TimetableWidget()
        ids.forEach { id ->
            runCatching { widget.update(app, id) }
                .onFailure { Log.w(TAG, "widget update failed for $id", it) }
        }
    }

    suspend fun seed(context: Context, id: GlanceId): Seeded {
        val app = context.applicationContext
        val payload = loadPayload(app)
        writeState(app, id, payload)
        return Seeded(payload.snapshot, payload.mode, payload.showClients, payload.eveningSettings)
    }

    @android.annotation.SuppressLint("RestrictedApi")
    private fun widgetIds(context: Context): List<GlanceId> {
        val manager = android.appwidget.AppWidgetManager.getInstance(context)
        val provider = android.content.ComponentName(context, TimetableWidgetReceiver::class.java)
        return runCatching {
            manager.getAppWidgetIds(provider).map { androidx.glance.appwidget.AppWidgetId(it) }
        }.getOrDefault(emptyList())
    }

    private suspend fun writeState(
        context: Context,
        id: GlanceId,
        payload: Payload
    ) {
        runCatching {
            updateAppWidgetState(context, id) { prefs ->
                if (payload.encoded.isNotEmpty()) prefs[WidgetState.SNAPSHOT] = payload.encoded
                prefs[WidgetState.MODE] = payload.mode.name
                prefs[WidgetState.SHOW_CLIENTS] = payload.showClients
                prefs[WidgetState.EVENING_SETTINGS] = WidgetState.encodeEveningSettings(payload.eveningSettings)
                prefs[WidgetState.REVISION] = System.currentTimeMillis().toString()
            }
        }.onFailure { Log.w(TAG, "state write failed", it) }
    }

    class Seeded(
        val snapshot: WidgetSnapshot?,
        val mode: WidgetMode,
        val showClients: Boolean,
        val eveningSettings: EveningPreviewSettings = EveningPreviewSettings()
    )
}
