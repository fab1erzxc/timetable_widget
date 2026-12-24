package com.makar1.timetable.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.makar1.timetable.MainActivity
import com.makar1.timetable.R
import com.makar1.timetable.data.GradeChange
import com.makar1.timetable.data.GradeNotifier
import java.util.concurrent.atomic.AtomicInteger

/**
 * Manages the Android notification channel and posts system notifications
 * when [GradeDiffDetector] finds new or updated Final SIS grades.
 */
class AndroidGradeNotifier(private val context: Context) : GradeNotifier {

    private val appContext = context.applicationContext

    override fun notify(changes: List<GradeChange>) {
        if (changes.isEmpty()) return
        if (!hasPermission(appContext)) return

        ensureChannel(appContext)
        val manager = NotificationManagerCompat.from(appContext)
        if (!manager.areNotificationsEnabled()) return

        val contentIntent = PendingIntent.getActivity(
            appContext,
            REQUEST_CODE_OPEN_GRADES,
            MainActivity.openGradesIntent(appContext),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav_grades)
            .setColor(ContextCompat.getColor(appContext, R.color.study))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)

        if (changes.size == 1) {
            val change = changes.first()
            val detail = formatChangeLine(change)
            builder
                .setContentTitle(formatCourseTitle(change))
                .setContentText(detail)
                .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
        } else {
            val title = "Обновлены оценки (${changes.size})"
            val summary = changes.take(2).joinToString("; ") { change ->
                "${shortCourse(change)}: ${change.label} ${change.newScore}"
            }
            val inbox = NotificationCompat.InboxStyle().setBigContentTitle(title)
            changes.take(MAX_INBOX_LINES).forEach { change ->
                inbox.addLine("${shortCourse(change)} · ${formatChangeLine(change)}")
            }
            if (changes.size > MAX_INBOX_LINES) {
                inbox.setSummaryText("И ещё ${changes.size - MAX_INBOX_LINES}")
            }
            builder
                .setContentTitle(title)
                .setContentText(summary)
                .setStyle(inbox)
        }

        val notificationId = nextNotificationId()
        try {
            manager.notify(notificationId, builder.build())
        } catch (_: SecurityException) {
            // Permission may be revoked concurrently; grade sync still succeeds.
        }
    }

    private fun formatCourseTitle(change: GradeChange): String = when {
        change.courseCode.isNotBlank() && change.courseTitle.isNotBlank() ->
            "${change.courseCode} · ${change.courseTitle}"
        change.courseCode.isNotBlank() -> change.courseCode
        change.courseTitle.isNotBlank() -> change.courseTitle
        else -> "Final SIS"
    }

    private fun shortCourse(change: GradeChange): String =
        change.courseCode.ifBlank { change.courseTitle.ifBlank { "Курс" } }

    private fun formatChangeLine(change: GradeChange): String =
        if (!change.previousScore.isNullOrBlank()) {
            "${change.label}: ${change.newScore} (было ${change.previousScore})"
        } else {
            "${change.label}: ${change.newScore}"
        }

    companion object {
        const val CHANNEL_ID = "grade_updates"
        internal const val REQUEST_CODE_OPEN_GRADES = 2001
        internal const val NOTIFICATION_ID_BASE = 20_000
        private const val MAX_INBOX_LINES = 6
        private val notificationCounter = AtomicInteger(NOTIFICATION_ID_BASE)

        private fun nextNotificationId(): Int = notificationCounter.incrementAndGet()

        fun hasPermission(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val app = context.applicationContext
            val manager = app.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                app.getString(R.string.grades_notification_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = app.getString(R.string.grades_notification_channel_desc)
            }
            manager.createNotificationChannel(channel)
        }
    }
}
