package com.makar1.timetable.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Shared privacy mode preference read/updated by Schedule and Income ViewModels. */
interface PrivacyPreferences {
    var privacyModeEnabled: Boolean
        get() = false
        set(_) {}
}

/** Preferences read by the Schedule ViewModel without requiring Android Context in JVM tests. */
interface SchedulePreferences : PrivacyPreferences {
    val widgetMode: String
    val finalLastSync: Long
    val masterSharePercent: Int get() = IncomeCalculator.DEFAULT_SHARE_PERCENT
}

/** Preferences read by the Income ViewModel without requiring Android Context in JVM tests. */
interface IncomePreferences : PrivacyPreferences {
    var masterSharePercent: Int
}

/** Preferences read and updated by the Grades ViewModel without requiring Android Context in JVM tests. */
interface GradesPreferences {
    var gradesSortByRisk: Boolean
}

class InMemoryGradesPreferences(
    override var gradesSortByRisk: Boolean = false
) : GradesPreferences

/** Preferences read and updated by the Settings ViewModel without requiring Android Context in JVM tests. */
interface SettingsPreferences : SchedulePreferences, IncomePreferences {
    override var widgetMode: String
    override var finalLastSync: Long
    override var masterSharePercent: Int
    var intervalMinutes: Long
    var showClientsInWidget: Boolean
    var notificationsEnabled: Boolean
    var notifyWorkBookingChanges: Boolean
    var notifyWorkDeparture: Boolean
    var workDepartureLeadMinutes: Int
    var notifyEveningPreview: Boolean
    var notifyGrades: Boolean
    var notifyAttendanceRisk: Boolean
    var notifyExamReminders: Boolean
    var examReminderLeadMinutes: Int
    var eveningSleepMinutes: Int
    var eveningMorningPrepMinutes: Int
    var eveningWindDownMinutes: Int
    var eveningCutoffMinutes: Int
    var finalStudent: String
    var semesterStart: String
    var semesterEnd: String
    val userName: String
    val userLogin: String

    val effectiveNotifyWorkBookingChanges: Boolean
        get() = notificationsEnabled && notifyWorkBookingChanges

    val effectiveNotifyWorkDeparture: Boolean
        get() = notificationsEnabled && notifyWorkDeparture

    val effectiveNotifyEveningPreview: Boolean
        get() = notificationsEnabled && notifyEveningPreview

    val effectiveNotifyGrades: Boolean
        get() = notificationsEnabled && notifyGrades

    val effectiveNotifyAttendanceRisk: Boolean
        get() = notificationsEnabled && notifyAttendanceRisk

    val effectiveNotifyExamReminders: Boolean
        get() = notificationsEnabled && notifyExamReminders

    fun workDepartureSettings(): WorkDepartureSettings = WorkDepartureSettings(
        enabled = effectiveNotifyWorkDeparture,
        leadMinutes = workDepartureLeadMinutes
    )

    fun examReminderSettings(): ExamReminderSettings = ExamReminderSettings(
        enabled = effectiveNotifyExamReminders,
        leadMinutes = examReminderLeadMinutes
    )

    fun eveningPreviewSettings(): EveningPreviewSettings = EveningPreviewSettings(
        enabled = effectiveNotifyEveningPreview,
        sleepMinutes = eveningSleepMinutes,
        morningPrepMinutes = eveningMorningPrepMinutes,
        windDownMinutes = eveningWindDownMinutes,
        cutoffMinutesOfDay = eveningCutoffMinutes
    )
}

/** Non-sensitive settings and cached widget state. */
class AppPrefs(context: Context) : SettingsPreferences, GradesPreferences {
    private val p: SharedPreferences =
        context.applicationContext.getSharedPreferences("timetable_prefs", Context.MODE_PRIVATE)

    var snapshotJson: String
        get() = p.getString("snapshot_json", "") ?: ""
        set(value) = p.edit().putString("snapshot_json", value).apply()

    var mapsJson: String
        get() = p.getString("maps_json", "") ?: ""
        set(value) = p.edit().putString("maps_json", value).apply()

    override var userName: String
        get() = p.getString("user_name", "") ?: ""
        set(value) = p.edit().putString("user_name", value).apply()

    override var userLogin: String
        get() = p.getString("user_login", "") ?: ""
        set(value) = p.edit().putString("user_login", value).apply()

    var userId: Long
        get() = p.getLong("user_id", 0L)
        set(value) = p.edit().putLong("user_id", value).apply()

    var staffId: Long
        get() = p.getLong("staff_id", 0L)
        set(value) = p.edit().putLong("staff_id", value).apply()

    var placeId: Long
        get() = p.getLong("place_id", 0L)
        set(value) = p.edit().putLong("place_id", value).apply()

    var placeTitle: String
        get() = p.getString("place_title", "") ?: ""
        set(value) = p.edit().putString("place_title", value).apply()

    var placesJson: String
        get() = p.getString("places_json", "") ?: ""
        set(value) = p.edit().putString("places_json", value).apply()

    override var intervalMinutes: Long
        get() = p.getLong("interval_minutes", 30L)
        set(value) = p.edit().putLong("interval_minutes", value.coerceIn(15L, 360L)).apply()

    /** TODAY | WEEK */
    override var widgetMode: String
        get() = p.getString("widget_mode", "TODAY") ?: "TODAY"
        set(value) = p.edit().putString("widget_mode", value).apply()

    override var showClientsInWidget: Boolean
        get() = p.getBoolean("show_clients_in_widget", true)
        set(value) = p.edit().putBoolean("show_clients_in_widget", value).apply()

    override var notificationsEnabled: Boolean
        get() = p.getBoolean("notifications_enabled", true)
        set(value) = p.edit().putBoolean("notifications_enabled", value).apply()

    override var notifyWorkBookingChanges: Boolean
        get() = p.getBoolean("notify_work_booking_changes", true)
        set(value) = p.edit().putBoolean("notify_work_booking_changes", value).apply()

    override var notifyWorkDeparture: Boolean
        get() = p.getBoolean("notify_work_departure", true)
        set(value) = p.edit().putBoolean("notify_work_departure", value).apply()

    override var workDepartureLeadMinutes: Int
        get() = WorkDepartureSettings.clampLeadMinutes(
            p.getInt("work_departure_lead_minutes", WorkDepartureSettings.DEFAULT_LEAD_MINUTES)
        )
        set(value) = p.edit().putInt(
            "work_departure_lead_minutes",
            WorkDepartureSettings.clampLeadMinutes(value)
        ).apply()

    override var notifyEveningPreview: Boolean
        get() = p.getBoolean("notify_evening_preview", true)
        set(value) = p.edit().putBoolean("notify_evening_preview", value).apply()

    override var notifyGrades: Boolean
        get() = p.getBoolean("notify_grades", true)
        set(value) = p.edit().putBoolean("notify_grades", value).apply()

    override var notifyAttendanceRisk: Boolean
        get() = p.getBoolean("notify_attendance_risk", true)
        set(value) = p.edit().putBoolean("notify_attendance_risk", value).apply()

    override var notifyExamReminders: Boolean
        get() = p.getBoolean("notify_exam_reminders", true)
        set(value) = p.edit().putBoolean("notify_exam_reminders", value).apply()

    override var examReminderLeadMinutes: Int
        get() = ExamReminderSettings.clampLeadMinutes(
            p.getInt("exam_reminder_lead_minutes", ExamReminderSettings.DEFAULT_LEAD_MINUTES)
        )
        set(value) = p.edit().putInt(
            "exam_reminder_lead_minutes",
            ExamReminderSettings.clampLeadMinutes(value)
        ).apply()

    override var eveningSleepMinutes: Int
        get() = EveningPreviewSettings.clampSleepMinutes(
            p.getInt("evening_sleep_minutes", EveningPreviewSettings.DEFAULT_SLEEP_MINUTES)
        )
        set(value) = p.edit().putInt(
            "evening_sleep_minutes",
            EveningPreviewSettings.clampSleepMinutes(value)
        ).apply()

    override var eveningMorningPrepMinutes: Int
        get() = EveningPreviewSettings.clampMorningPrepMinutes(
            p.getInt("evening_morning_prep_minutes", EveningPreviewSettings.DEFAULT_MORNING_PREP_MINUTES)
        )
        set(value) = p.edit().putInt(
            "evening_morning_prep_minutes",
            EveningPreviewSettings.clampMorningPrepMinutes(value)
        ).apply()

    override var eveningWindDownMinutes: Int
        get() = EveningPreviewSettings.clampWindDownMinutes(
            p.getInt("evening_wind_down_minutes", EveningPreviewSettings.DEFAULT_WIND_DOWN_MINUTES)
        )
        set(value) = p.edit().putInt(
            "evening_wind_down_minutes",
            EveningPreviewSettings.clampWindDownMinutes(value)
        ).apply()

    override var eveningCutoffMinutes: Int
        get() = EveningPreviewSettings.clampCutoffMinutes(
            p.getInt("evening_cutoff_minutes", EveningPreviewSettings.DEFAULT_CUTOFF_MINUTES)
        )
        set(value) = p.edit().putInt(
            "evening_cutoff_minutes",
            EveningPreviewSettings.clampCutoffMinutes(value)
        ).apply()

    override var finalStudent: String
        get() = p.getString("final_student", "") ?: ""
        set(value) = p.edit().putString("final_student", value).apply()

    override var semesterStart: String
        get() = p.getString("semester_start", "") ?: ""
        set(value) = p.edit().putString("semester_start", value).apply()

    override var semesterEnd: String
        get() = p.getString("semester_end", "") ?: ""
        set(value) = p.edit().putString("semester_end", value).apply()

    override var finalLastSync: Long
        get() = p.getLong("final_last_sync", 0L)
        set(value) = p.edit().putLong("final_last_sync", value).apply()

    var gradesCacheJson: String
        get() = p.getString("grades_cache_json", "") ?: ""
        set(value) = p.edit().putString("grades_cache_json", value).apply()

    var gradesBaselineJson: String
        get() = p.getString("grades_baseline_json", "") ?: ""
        set(value) = p.edit().putString("grades_baseline_json", value).apply()

    var attendanceCacheJson: String
        get() = p.getString("attendance_cache_json", "") ?: ""
        set(value) = p.edit().putString("attendance_cache_json", value).apply()

    var attendanceBaselineJson: String
        get() = p.getString("attendance_baseline_json", "") ?: ""
        set(value) = p.edit().putString("attendance_baseline_json", value).apply()

    var courseWeightsJson: String
        get() = p.getString("course_weights_json", "") ?: ""
        set(value) = p.edit().putString("course_weights_json", value).apply()

    override var gradesSortByRisk: Boolean
        get() = p.getBoolean("grades_sort_by_risk", false)
        set(value) = p.edit().putBoolean("grades_sort_by_risk", value).apply()

    var workBookingsBaselineJson: String
        get() = p.getString("work_bookings_baseline_json", "") ?: ""
        set(value) = p.edit().putString("work_bookings_baseline_json", value).apply()

    var lastEveningPreviewNotifiedDate: String
        get() = p.getString("last_evening_preview_notified_date", "") ?: ""
        set(value) = p.edit().putString("last_evening_preview_notified_date", value).apply()

    var lastWorkDepartureNotifiedKey: String
        get() = p.getString("last_work_departure_notified_key", "") ?: ""
        set(value) = p.edit().putString("last_work_departure_notified_key", value).apply()

    var notifiedExamReminderKeys: Set<String>
        get() = p.getStringSet("notified_exam_reminder_keys", emptySet())?.toSet().orEmpty()
        set(value) = p.edit().putStringSet("notified_exam_reminder_keys", HashSet(value)).apply()

    fun recordNotifiedExamReminderKey(key: String, today: java.time.LocalDate) {
        val cutoff = today.minusDays(1)
        val retained = notifiedExamReminderKeys.filterTo(HashSet()) { existing ->
            val datePart = existing.split('|').getOrNull(1)
            val parsed = datePart?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
            parsed == null || !parsed.isBefore(cutoff)
        }
        retained += key
        notifiedExamReminderKeys = retained
    }

    var notificationPermissionPrompted: Boolean
        get() = p.getBoolean("notification_permission_prompted", false)
        set(value) = p.edit().putBoolean("notification_permission_prompted", value).apply()

    var notificationPromptDismissed: Boolean
        get() = p.getBoolean("notification_prompt_dismissed", false)
        set(value) = p.edit().putBoolean("notification_prompt_dismissed", value).apply()

    override var masterSharePercent: Int
        get() = p.getInt("master_share_percent", IncomeCalculator.DEFAULT_SHARE_PERCENT)
            .coerceIn(IncomeCalculator.MIN_SHARE_PERCENT, IncomeCalculator.MAX_SHARE_PERCENT)
        set(value) = p.edit().putInt(
            "master_share_percent",
            value.coerceIn(IncomeCalculator.MIN_SHARE_PERCENT, IncomeCalculator.MAX_SHARE_PERCENT)
        ).apply()

    override var privacyModeEnabled: Boolean
        get() = p.getBoolean("privacy_mode_enabled", false)
        set(value) = p.edit().putBoolean("privacy_mode_enabled", value).apply()

    fun clearSession() {
        p.edit()
            .remove("user_name")
            .remove("user_login")
            .remove("user_id")
            .remove("staff_id")
            .remove("place_id")
            .remove("place_title")
            .remove("places_json")
            .remove("maps_json")
            .remove("work_bookings_baseline_json")
            .remove("last_work_departure_notified_key")
            .apply()
    }
}

/**
 * Credentials and the access token.
 *
 * EncryptedSharedPreferences keeps the master key in the Android Keystore. If the
 * keystore is unavailable (broken/restored device), we fall back to a private
 * preferences file so the app keeps working; see README for the trade-off.
 */
class SecurePrefs(context: Context) {
    private val appContext = context.applicationContext

    private val p: SharedPreferences by lazy {
        runCatching {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                "sonline_secure",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrElse {
            appContext.getSharedPreferences("sonline_secure_fallback", Context.MODE_PRIVATE)
        }
    }

    var token: String
        get() = p.getString("token", "") ?: ""
        set(value) = p.edit().putString("token", value).apply()

    var login: String
        get() = p.getString("login", "") ?: ""
        set(value) = p.edit().putString("login", value).apply()

    var password: String
        get() = p.getString("password", "") ?: ""
        set(value) = p.edit().putString("password", value).apply()

    var finalStudent: String
        get() = p.getString("final_student", "") ?: ""
        set(value) = p.edit().putString("final_student", value).apply()

    var finalPassword: String
        get() = p.getString("final_password", "") ?: ""
        set(value) = p.edit().putString("final_password", value).apply()

    fun clearSonline() {
        p.edit()
            .remove("token")
            .remove("login")
            .remove("password")
            .apply()
    }

    fun clearFinal() {
        p.edit()
            .remove("final_student")
            .remove("final_password")
            .apply()
    }

    fun clear() {
        p.edit().clear().apply()
    }
}

/** Encrypted Final SIS credentials store abstracted for JVM testing. */
interface FinalCredentialsStore {
    var finalStudent: String
    var finalPassword: String

    fun hasCredentials(): Boolean = finalStudent.isNotBlank() && finalPassword.isNotBlank()

    fun clearFinal() {
        finalStudent = ""
        finalPassword = ""
    }
}

class InMemoryFinalCredentialsStore(
    override var finalStudent: String = "",
    override var finalPassword: String = ""
) : FinalCredentialsStore

class PrefsFinalCredentialsStore(
    private val prefs: AppPrefs,
    private val secure: SecurePrefs
) : FinalCredentialsStore {

    constructor(context: Context) : this(
        prefs = AppPrefs(context.applicationContext),
        secure = SecurePrefs(context.applicationContext)
    )

    override var finalStudent: String
        get() {
            val saved = secure.finalStudent
            if (saved.isNotBlank()) return saved
            val legacy = prefs.finalStudent
            if (legacy.isNotBlank()) {
                secure.finalStudent = legacy
                prefs.finalStudent = ""
                return legacy
            }
            return ""
        }
        set(value) {
            secure.finalStudent = value
            if (prefs.finalStudent.isNotEmpty()) {
                prefs.finalStudent = ""
            }
        }

    override var finalPassword: String
        get() = secure.finalPassword
        set(value) {
            secure.finalPassword = value
        }

    override fun clearFinal() {
        secure.clearFinal()
        prefs.finalStudent = ""
    }
}
