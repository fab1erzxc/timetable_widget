package com.makar1.timetable.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.makar1.timetable.MainActivity
import com.makar1.timetable.R
import com.makar1.timetable.data.EveningSleepPreview
import com.makar1.timetable.data.ScheduleEvent
import java.time.format.DateTimeFormatter

/**
 * Manages the Android notification channel (`evening_preview`) and posts the
 * compact evening summary of tomorrow's events (with optional bedtime advice).
 */
class AndroidEveningPreviewNotifier(private val context: Context) {

    private val appContext = context.applicationContext

    fun notify(preview: EveningSleepPreview) {
        if (!AndroidGradeNotifier.hasPermission(appContext)) return

        ensureChannel(appContext)
        val manager = NotificationManagerCompat.from(appContext)
        if (!manager.areNotificationsEnabled()) return

        val contentIntent = PendingIntent.getActivity(
            appContext,
            REQUEST_CODE_OPEN_SCHEDULE,
            MainActivity.openScheduleIntent(appContext),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val (notifTitle, summary) = formatNotification(preview)
        val expanded = formatExpandedBody(preview, summary)
        val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav_schedule)
            .setColor(ContextCompat.getColor(appContext, R.color.study))
            .setContentTitle(notifTitle)
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expanded))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)

        try {
            manager.notify(NOTIFICATION_ID, builder.build())
        } catch (_: SecurityException) {
            // Permission may be revoked concurrently.
        }
    }

    companion object {
        const val CHANNEL_ID = "evening_preview"
        internal const val REQUEST_CODE_OPEN_SCHEDULE = 2004
        internal const val NOTIFICATION_ID = 50_001
        private const val MAX_PREVIEW_LINES = 4
        private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val app = context.applicationContext
            val manager = app.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                app.getString(R.string.evening_preview_notification_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = app.getString(R.string.evening_preview_notification_channel_desc)
            }
            manager.createNotificationChannel(channel)
        }

        internal fun formatNotification(preview: EveningSleepPreview): Pair<String, String> {
            val countText = formatEventCount(preview.eventCount)
            val first = preview.firstEvent
            val firstStartHm = formatStartTime(first)
            val firstLabel = formatEventLabel(first)
            val baseSummary = "Завтра $countText, первое — $firstLabel в $firstStartHm"
            val bedtime = preview.bedtime
            return if (bedtime != null) {
                val bedtimeHm = bedtime.format(TIME_FMT)
                "Завтра · лечь до $bedtimeHm" to "$baseSummary. Лечь до $bedtimeHm"
            } else {
                "План на завтра" to baseSummary
            }
        }

        internal fun formatExpandedBody(preview: EveningSleepPreview, summary: String): String {
            if (preview.events.size <= 1) return summary
            val lines = preview.events.take(MAX_PREVIEW_LINES).map { event ->
                "${formatStartTime(event)} · ${formatEventLabel(event)}"
            }
            val extra = preview.events.size - lines.size
            return buildString {
                append(summary)
                for (line in lines) {
                    append('\n')
                    append(line)
                }
                if (extra > 0) {
                    append("\nИ ещё ")
                    append(extra)
                }
            }
        }

        private fun formatStartTime(event: ScheduleEvent): String =
            event.startDateTime()?.format(TIME_FMT)
                ?: event.start.substringAfter('T', "").take(5)

        internal fun formatEventCount(count: Int): String {
            val mod100 = count % 100
            val word = when {
                mod100 in 11..14 -> "событий"
                count % 10 == 1 -> "событие"
                count % 10 in 2..4 -> "события"
                else -> "событий"
            }
            return "$count $word"
        }

        private fun formatEventLabel(event: ScheduleEvent): String {
            if (event.isStudy) {
                val base = event.title.trim().ifBlank { if (event.isExam) "Экзамен" else "Занятие" }
                return if (event.isExam && !base.startsWith("Экзамен", ignoreCase = true)) {
                    "Экзамен: $base"
                } else {
                    base
                }
            }
            val trimmedClient = event.client?.trim().orEmpty()
            val trimmedTitle = event.title.trim()
            return if (trimmedClient.isNotBlank() && !trimmedTitle.equals(trimmedClient, ignoreCase = true)) {
                "$trimmedTitle ($trimmedClient)"
            } else {
                trimmedTitle.ifBlank { trimmedClient.ifBlank { "Запись" } }
            }
        }
    }
}
