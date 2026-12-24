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
 * Manages the Android notification channel (`exam_reminders`) and posts high-priority
 * reminders before upcoming exams with course, start time, and room.
 */
class AndroidExamReminderNotifier(private val context: Context) {

    private val appContext = context.applicationContext

    fun notify(title: String, room: String?, start: String, leadMinutes: Int) {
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

        val (notifTitle, body) = formatNotification(title, room, start, leadMinutes)
        val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav_schedule)
            .setColor(ContextCompat.getColor(appContext, R.color.study))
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
        const val CHANNEL_ID = "exam_reminders"
        internal const val REQUEST_CODE_OPEN_SCHEDULE = 2006
        internal const val NOTIFICATION_ID_BASE = 70_000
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
                app.getString(R.string.exam_reminder_notification_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = app.getString(R.string.exam_reminder_notification_channel_desc)
            }
            manager.createNotificationChannel(channel)
        }

        internal fun formatNotification(
            title: String,
            room: String?,
            start: String,
            leadMinutes: Int
        ): Pair<String, String> {
            val startHm = ScheduleEvent.parseDateTime(start)?.format(TIME_FMT)
            val examLabel = title.trim().ifBlank { "Экзамен" }
            val timing = if (startHm != null) {
                "Через $leadMinutes мин ($startHm)"
            } else {
                "Через $leadMinutes мин"
            }
            val trimmedRoom = room?.trim().orEmpty()
            val roomSuffix = when {
                trimmedRoom.isBlank() -> ""
                trimmedRoom.startsWith("Ауд.", ignoreCase = true) -> " · $trimmedRoom"
                else -> " · Ауд. $trimmedRoom"
            }
            return "Скоро экзамен" to "$timing · $examLabel$roomSuffix"
        }
    }
}
