package com.makar1.timetable.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationIdsTest {

    @Test
    fun `all notifiers use distinct PendingIntent request codes`() {
        val requestCodes = listOf(
            AndroidGradeNotifier.REQUEST_CODE_OPEN_GRADES,
            AndroidWorkBookingNotifier.REQUEST_CODE_OPEN_SCHEDULE,
            AndroidWorkDepartureNotifier.REQUEST_CODE_OPEN_SCHEDULE,
            AndroidEveningPreviewNotifier.REQUEST_CODE_OPEN_SCHEDULE,
            AndroidAttendanceNotifier.REQUEST_CODE_OPEN_GRADES,
            AndroidExamReminderNotifier.REQUEST_CODE_OPEN_SCHEDULE
        )

        assertEquals(requestCodes.size, requestCodes.toSet().size)
        assertEquals(2005, AndroidAttendanceNotifier.REQUEST_CODE_OPEN_GRADES)
        assertEquals(2006, AndroidExamReminderNotifier.REQUEST_CODE_OPEN_SCHEDULE)
    }

    @Test
    fun `all notifiers use disjoint notification ID blocks`() {
        val firstNotificationIds = listOf(
            AndroidGradeNotifier.NOTIFICATION_ID_BASE + 1,
            AndroidWorkBookingNotifier.NOTIFICATION_ID_BASE + 1,
            AndroidWorkDepartureNotifier.NOTIFICATION_ID_BASE + 1,
            AndroidEveningPreviewNotifier.NOTIFICATION_ID,
            AndroidAttendanceNotifier.NOTIFICATION_ID_BASE + 1,
            AndroidExamReminderNotifier.NOTIFICATION_ID_BASE + 1
        )

        assertEquals(firstNotificationIds.size, firstNotificationIds.toSet().size)
        assertEquals(60_000, AndroidAttendanceNotifier.NOTIFICATION_ID_BASE)
        assertEquals(70_000, AndroidExamReminderNotifier.NOTIFICATION_ID_BASE)

        // Ensure every pair of blocks is separated by at least 10_000 IDs to prevent counter overlap.
        val sorted = firstNotificationIds.sorted()
        for (i in 0 until sorted.lastIndex) {
            assertTrue(
                "Notification ID blocks ${sorted[i]} and ${sorted[i + 1]} are too close",
                sorted[i + 1] - sorted[i] >= 10_000
            )
        }
    }
}
