package com.makar1.timetable

import android.app.Application
import com.makar1.timetable.data.StudyScheduleRepository
import com.makar1.timetable.notifications.AndroidAttendanceNotifier
import com.makar1.timetable.notifications.AndroidEveningPreviewNotifier
import com.makar1.timetable.notifications.AndroidExamReminderNotifier
import com.makar1.timetable.notifications.AndroidGradeNotifier
import com.makar1.timetable.notifications.AndroidWorkBookingNotifier
import com.makar1.timetable.notifications.AndroidWorkDepartureNotifier
import com.makar1.timetable.work.RefreshScheduler

class TimetableApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AndroidGradeNotifier.ensureChannel(this)
        AndroidAttendanceNotifier.ensureChannel(this)
        AndroidWorkBookingNotifier.ensureChannel(this)
        AndroidWorkDepartureNotifier.ensureChannel(this)
        AndroidEveningPreviewNotifier.ensureChannel(this)
        AndroidExamReminderNotifier.ensureChannel(this)
        StudyScheduleRepository(this).ensureSeeded()
        RefreshScheduler.schedule(this)
        RefreshScheduler.rescheduleAllAlarms(this)
    }
}
