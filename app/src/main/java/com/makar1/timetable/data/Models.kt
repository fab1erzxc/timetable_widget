package com.makar1.timetable.data

import kotlinx.serialization.Serializable

/** A single item displayed in the widget: a study lesson or a Sonline appointment. */
@Serializable
data class ScheduleEvent(
    val id: String,
    val kind: String,              // STUDY | WORK
    val title: String,
    val subtitle: String? = null,
    val client: String? = null,
    val start: String,             // ISO local date-time, e.g. 2026-12-03T09:00
    val end: String,               // ISO local date-time
    val location: String? = null,
    val statusCode: Int? = null,
    val statusText: String? = null,
    val price: String? = null,
    val color: Long? = null,
    val isExam: Boolean = false
) {
    val isStudy: Boolean get() = kind == KIND_STUDY

    companion object {
        const val KIND_STUDY = "STUDY"
        const val KIND_WORK = "WORK"

        const val COLOR_STUDY = 0xFF2563EBL
        const val COLOR_WORK = 0xFFD97706L
    }
}

/** Snapshot cached for the widget. */
@Serializable
data class DayEvents(
    val date: String = "",
    val events: List<ScheduleEvent> = emptyList()
)

@Serializable
data class WidgetSnapshot(
    val date: String = "",
    val events: List<ScheduleEvent> = emptyList(),
    val tomorrow: List<ScheduleEvent> = emptyList(),
    val week: List<DayEvents> = emptyList(),
    val updatedAt: Long = 0L,
    val sonlineOk: Boolean = false,
    val message: String? = null,
    /** Time zone of the study schedule, resolved when the snapshot is built. */
    val timezone: String = ""
)

// ---------------------------------------------------------------------------
// Study schedule (local JSON, semester based)
// ---------------------------------------------------------------------------

@Serializable
data class StudySchedule(
    val timezone: String = "Europe/Bucharest",
    val semesterStart: String = "",
    val semesterEnd: String = "",
    /** Monday of the week that is considered week #1. Defaults to semesterStart. */
    val parityAnchor: String = "",
    val lessons: List<StudyLesson> = emptyList(),
    val exceptions: List<StudyException> = emptyList(),
    val holidays: List<String> = emptyList()
) {
    fun anchor(): String = parityAnchor.ifBlank { semesterStart }
}

@Serializable
data class StudyLesson(
    val weekday: Int,              // 1 = Monday ... 7 = Sunday
    val start: String,             // HH:mm
    val end: String,               // HH:mm
    val title: String,
    val room: String = "",
    val teacher: String = "",
    val parity: String = "all",    // all | odd | even
    val weeks: List<Int> = emptyList()
)

@Serializable
data class StudyException(
    val date: String,              // yyyy-MM-dd
    val start: String = "",
    val end: String = "",
    val title: String = "",
    val room: String = "",
    val teacher: String = "",
    val canceled: Boolean = false
)

@Serializable
data class ExamEntry(
    val id: String = "",
    val date: String,              // yyyy-MM-dd
    val start: String,             // HH:mm
    val end: String = "",          // HH:mm
    val courseCode: String = "",
    val title: String = "",
    val room: String = "",
    val source: String = ""
) {
    companion object {
        const val SOURCE_MANUAL = "manual"
        const val SOURCE_IMPORT = "import"
    }
}

// ---------------------------------------------------------------------------
// Sonline Pro DTOs (parsed manually from JSON)
// ---------------------------------------------------------------------------

data class SonlineUser(
    val id: Long,
    val login: String,
    val name: String,
    val token: String,
    val staffId: Long,
    val isMaster: Boolean
)

@Serializable
data class SonlinePlace(
    val id: Long,
    val title: String,
    val address: String = ""
)

@Serializable
data class SonlineMaps(
    val employees: Map<Long, String> = emptyMap(),
    val services: Map<Long, String> = emptyMap(),
    val statuses: Map<Int, String> = emptyMap(),
    val fetchedAt: Long = 0L,
    val currencySymbol: String = "€"
)
