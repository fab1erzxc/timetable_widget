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
import com.makar1.timetable.data.AttendanceRisk
import com.makar1.timetable.data.AttendanceRiskChange
import com.makar1.timetable.data.AttendanceRiskNotifier
import com.makar1.timetable.data.AttendanceStatus
import java.util.concurrent.atomic.AtomicInteger

/**
 * Manages the `attendance_risk` Android notification channel and posts grouped
 * system notifications when [com.makar1.timetable.data.AttendanceRiskDiffDetector]
 * detects attendance risk deterioration or transition to `Absent`.
 */
class AndroidAttendanceNotifier(private val context: Context) : AttendanceRiskNotifier {

    private val appContext = context.applicationContext

    override fun notify(changes: List<AttendanceRiskChange>) {
        if (changes.isEmpty()) return
        if (!AndroidGradeNotifier.hasPermission(appContext)) return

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
            .setColor(ContextCompat.getColor(appContext, R.color.error))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)

        if (changes.size == 1) {
            val (title, detail) = formatSingle(changes.first())
            builder
                .setContentTitle(title)
                .setContentText(detail)
                .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
        } else {
            val title = "Пропуски в зоне риска (${changes.size})"
            val summary = changes.take(2).joinToString("; ") { change ->
                formatCompactSummary(change)
            }
            val inbox = NotificationCompat.InboxStyle().setBigContentTitle(title)
            changes.take(MAX_INBOX_LINES).forEach { change ->
                inbox.addLine(formatInboxLine(change))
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
            // Permission may be revoked concurrently; attendance sync still succeeds.
        }
    }

    companion object {
        const val CHANNEL_ID = "attendance_risk"
        internal const val REQUEST_CODE_OPEN_GRADES = 2005
        internal const val NOTIFICATION_ID_BASE = 60_000
        private const val MAX_INBOX_LINES = 6
        private val notificationCounter = AtomicInteger(NOTIFICATION_ID_BASE)

        private fun nextNotificationId(): Int = notificationCounter.incrementAndGet()

        fun formatSingle(change: AttendanceRiskChange): Pair<String, String> {
            val title = formatCourseTitle(change)
            val detail = formatDetail(change)
            return title to detail
        }

        fun formatInboxLine(change: AttendanceRiskChange): String =
            "${shortCourse(change)} · ${formatDetail(change)}"

        private fun formatCompactSummary(change: AttendanceRiskChange): String {
            val badge = statusOrRiskTag(change)
            return "${shortCourse(change)}: ${change.newPercent}% ($badge)"
        }

        private fun formatCourseTitle(change: AttendanceRiskChange): String = when {
            change.courseCode.isNotBlank() && change.courseTitle.isNotBlank() ->
                "${change.courseCode} · ${change.courseTitle}"
            change.courseCode.isNotBlank() -> change.courseCode
            change.courseTitle.isNotBlank() -> change.courseTitle
            else -> "Пропуски · Final SIS"
        }

        private fun shortCourse(change: AttendanceRiskChange): String =
            change.courseCode.ifBlank { change.courseTitle.ifBlank { "Курс" } }

        private fun formatDetail(change: AttendanceRiskChange): String {
            val statusPart = when (change.newStatus) {
                AttendanceStatus.ABSENT -> "Absent"
                AttendanceStatus.PRESENT -> "Present"
                AttendanceStatus.UNKNOWN -> null
            }
            val riskPart = when (change.newRisk) {
                AttendanceRisk.ALERT -> "ALERT"
                AttendanceRisk.WARNING -> "WARNING"
                AttendanceRisk.NORMAL -> "NORMAL"
            }
            val prevPart = change.previousPercent?.takeIf { it != change.newPercent }
                ?.let { " (было $it%)" }
                .orEmpty()
            return buildString {
                append("Пропуски: ${change.newPercent}%$prevPart")
                if (statusPart != null) {
                    append(" · $statusPart")
                }
                if (change.newStatus != AttendanceStatus.ABSENT) {
                    append(" · $riskPart")
                }
            }
        }

        private fun statusOrRiskTag(change: AttendanceRiskChange): String =
            if (change.newStatus == AttendanceStatus.ABSENT) {
                "Absent"
            } else {
                change.newRisk.name
            }

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val app = context.applicationContext
            val manager = app.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                app.getString(R.string.attendance_notification_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = app.getString(R.string.attendance_notification_channel_desc)
            }
            manager.createNotificationChannel(channel)
        }
    }
}
