package com.makar1.timetable.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.lifecycleScope
import com.makar1.timetable.data.AppPrefs
import kotlinx.coroutines.launch

/**
 * Handles taps on the widget's mode switcher.
 *
 * Normally a widget tap runs an [androidx.glance.appwidget.action.ActionCallback] inside a
 * broadcast receiver. That is cheap, but on aggressive OEM builds (ColorOS, MIUI) a process
 * that only owns a widget is frozen, and the click broadcast is delivered minutes later —
 * which looks like "the mode changes by itself after a while". Starting an activity is a
 * foreground, user-initiated transition, so the system runs it right away.
 *
 * The window is transparent and the activity finishes as soon as the widget has been
 * re-rendered, so the user only sees the widget update.
 */
class WidgetModeActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val mode = intent?.getStringExtra(EXTRA_MODE)
            ?.let { raw -> WidgetMode.entries.firstOrNull { it.name == raw } }
        if (mode == null) {
            Log.w(TAG, "tap without a known mode, ignoring")
            finish()
            return
        }

        val prefs = AppPrefs(this)
        if (prefs.widgetMode != mode.name) prefs.widgetMode = mode.name

        lifecycleScope.launch {
            runCatching { TimetableWidget().updateAll(applicationContext) }
                .onFailure { Log.w(TAG, "mode=$mode: updateAll failed", it) }
            finish()
        }
    }

    companion object {
        private const val TAG = "WidgetModeActivity"
        private const val EXTRA_MODE = "com.makar1.timetable.extra.MODE"

        /**
         * Intent for [androidx.glance.appwidget.action.actionStartActivity].
         *
         * The mode also goes into the intent data: a [android.app.PendingIntent] is
         * identified by (requestCode, component, action, data), and Glance uses one request
         * code for every action in a widget, so without distinct data all three segments
         * would share a single PendingIntent and always deliver the same mode.
         */
        fun intentFor(context: Context, mode: WidgetMode): Intent =
            Intent(context, WidgetModeActivity::class.java)
                .setData(Uri.parse("timetable://widget-mode/${mode.name}"))
                .putExtra(EXTRA_MODE, mode.name)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
                        Intent.FLAG_ACTIVITY_NEW_TASK
                )
    }
}
