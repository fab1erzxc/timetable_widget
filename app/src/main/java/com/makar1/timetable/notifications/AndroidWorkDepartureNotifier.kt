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
import com.makar1.timetable.data.ScheduleEvent
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger

/**
 * Manages the Android notification channel (`work_reminders`) and posts the
 * "time to leave for work" reminder before an upcoming work booking.
 */
class AndroidWorkDepartureNotifier(private val context: Context) {

    private val appContext = context.applicationContext

    fun notify(title: String, client: String?, start: String, leadMinutes: Int) {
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

        val (notifTitle, body) = formatNotification(title, client, start, leadMinutes)
        val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav_schedule)
            .setColor(ContextCompat.getColor(appContext, R.color.work))
            .setContentTitle(notifTitle)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)

        val notificationId = nextNotificationId()
        try {
            manager.notify(notificationId, builder.build())
        } catch (_: SecurityException) {
            // Permission may be revoked concurrently.
        }
    }

    companion object {
        const val CHANNEL_ID = "work_reminders"
        internal const val REQUEST_CODE_OPEN_SCHEDULE = 2003
        internal const val NOTIFICATION_ID_BASE = 40_000
        private val notificationCounter = AtomicInteger(NOTIFICATION_ID_BASE)
        private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")

        private fun nextNotificationId(): Int = notificationCounter.incrementAndGet()

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val app = context.applicationContext
            val manager = app.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                app.getString(R.string.work_departure_notification_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = app.getString(R.string.work_departure_notification_channel_desc)
            }
            manager.createNotificationChannel(channel)
        }

        internal fun formatNotification(
            title: String,
            client: String?,
            start: String,
            leadMinutes: Int
        ): Pair<String, String> {
            val startHm = ScheduleEvent.parseDateTime(start)?.format(TIME_FMT)
            val trimmedClient = client?.trim().orEmpty()
            val label = if (trimmedClient.isNotBlank() && !title.equals(trimmedClient, ignoreCase = true)) {
                "$title ($trimmedClient)"
            } else {
                title.ifBlank { trimmedClient.ifBlank { "Запись" } }
            }
            val timing = if (startHm != null) {
                "Через $leadMinutes мин ($startHm)"
            } else {
                "Через $leadMinutes мин"
            }
            return "Пора выходить на работу" to "$timing · $label"
        }
    }
}
