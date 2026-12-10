package com.makar1.timetable

import android.app.Application
import com.makar1.timetable.data.StudyScheduleRepository
import com.makar1.timetable.notifications.AndroidGradeNotifier
import com.makar1.timetable.work.RefreshScheduler

class TimetableApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AndroidGradeNotifier.ensureChannel(this)
        StudyScheduleRepository(this).ensureSeeded()
        RefreshScheduler.schedule(this)
        RefreshScheduler.scheduleMidnight(this)
        RefreshScheduler.refreshNow(this)
    }
}
