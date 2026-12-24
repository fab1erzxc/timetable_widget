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
import com.makar1.timetable.data.WorkBookingChange
import com.makar1.timetable.data.WorkBookingEntry
import com.makar1.timetable.data.WorkBookingNotifier
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger

/**
 * Manages the Android notification channel and posts system notifications
 * when [com.makar1.timetable.data.WorkBookingDiffDetector] finds added, rescheduled,
 * or canceled upcoming Sonline work bookings.
 */
class AndroidWorkBookingNotifier(private val context: Context) : WorkBookingNotifier {

    private val appContext = context.applicationContext

    override fun notify(changes: List<WorkBookingChange>) {
        if (changes.isEmpty()) return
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

        val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nav_schedule)
            .setColor(ContextCompat.getColor(appContext, R.color.work))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)

        if (changes.size == 1) {
            val change = changes.first()
            val (title, detail) = formatSingle(change)
            builder
                .setContentTitle(title)
                .setContentText(detail)
                .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
        } else {
            val title = "Изменения в записях (${changes.size})"
            val lines = changes.map(::formatCompactLine)
            val summary = lines.take(2).joinToString("; ")
            val inbox = NotificationCompat.InboxStyle().setBigContentTitle(title)
            lines.take(MAX_INBOX_LINES).forEach(inbox::addLine)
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
            // Permission may be revoked concurrently; schedule sync still succeeds.
        }
    }

    companion object {
        const val CHANNEL_ID = "work_booking_updates"
        internal const val REQUEST_CODE_OPEN_SCHEDULE = 2002
        internal const val NOTIFICATION_ID_BASE = 30_000
        private const val MAX_INBOX_LINES = 6
        private val notificationCounter = AtomicInteger(NOTIFICATION_ID_BASE)
        private val DATE_FMT = DateTimeFormatter.ofPattern("dd.MM")
        private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")

        private fun nextNotificationId(): Int = notificationCounter.incrementAndGet()

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val app = context.applicationContext
            val manager = app.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                app.getString(R.string.work_booking_notification_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = app.getString(R.string.work_booking_notification_channel_desc)
            }
            manager.createNotificationChannel(channel)
        }

        internal fun formatSingle(change: WorkBookingChange): Pair<String, String> = when (change) {
            is WorkBookingChange.Added ->
                "Новая запись" to "${formatTimeRange(change.booking)} · ${formatLabel(change.booking)}"
            is WorkBookingChange.Rescheduled ->
                "Запись перенесена" to "${formatLabel(change.current)}: ${formatTimeChange(change.previous, change.current)}"
            is WorkBookingChange.Canceled ->
                "Запись отменена" to "${formatTimeRange(change.booking)} · ${formatLabel(change.booking)}"
        }

        internal fun formatCompactLine(change: WorkBookingChange): String = when (change) {
            is WorkBookingChange.Added ->
                "+ ${formatDateTimeShort(change.booking.start)} · ${formatLabel(change.booking)}"
            is WorkBookingChange.Rescheduled ->
                "↻ ${formatTimeChange(change.previous, change.current)} · ${formatLabel(change.current)}"
            is WorkBookingChange.Canceled ->
                "× ${formatDateTimeShort(change.booking.start)} · ${formatLabel(change.booking)}"
        }

        private fun formatLabel(entry: WorkBookingEntry): String {
            val client = entry.client?.trim().orEmpty()
            return if (client.isNotBlank() && !entry.title.equals(client, ignoreCase = true)) {
                "${entry.title} ($client)"
            } else {
                entry.title.ifBlank { client.ifBlank { "Запись" } }
            }
        }

        private fun formatTimeRange(entry: WorkBookingEntry): String {
            val startDt = ScheduleEvent.parseDateTime(entry.start)
            val endDt = ScheduleEvent.parseDateTime(entry.end)
            if (startDt == null) return entry.start
            val date = startDt.format(DATE_FMT)
            val startHm = startDt.format(TIME_FMT)
            val endHm = endDt?.format(TIME_FMT)
            return if (endHm != null && endHm != startHm) {
                "$date, $startHm–$endHm"
            } else {
                "$date, $startHm"
            }
        }

        private fun formatDateTimeShort(raw: String): String {
            val dt = ScheduleEvent.parseDateTime(raw) ?: return raw
            return "${dt.format(DATE_FMT)} ${dt.format(TIME_FMT)}"
        }

        private fun formatTimeChange(prev: WorkBookingEntry, curr: WorkBookingEntry): String {
            val prevStart = ScheduleEvent.parseDateTime(prev.start)
            val currStart = ScheduleEvent.parseDateTime(curr.start)
            if (prevStart == null || currStart == null) {
                return "${prev.start} → ${curr.start}"
            }
            if (prevStart == currStart) {
                val prevEnd = ScheduleEvent.parseDateTime(prev.end)?.format(TIME_FMT)
                val currEnd = ScheduleEvent.parseDateTime(curr.end)?.format(TIME_FMT)
                val startHm = currStart.format(TIME_FMT)
                if (prevEnd != null && currEnd != null && prevEnd != currEnd) {
                    return "${currStart.format(DATE_FMT)} $startHm–$prevEnd → $startHm–$currEnd"
                }
            }
            return if (prevStart.toLocalDate() == currStart.toLocalDate()) {
                "${currStart.format(DATE_FMT)} ${prevStart.format(TIME_FMT)} → ${currStart.format(TIME_FMT)}"
            } else {
                "${prevStart.format(DATE_FMT)} ${prevStart.format(TIME_FMT)} → ${currStart.format(DATE_FMT)} ${currStart.format(TIME_FMT)}"
            }
        }
    }
}
