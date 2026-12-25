package com.makar1.timetable.data

import android.content.Context
import com.makar1.timetable.util.TimeUtils
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.ZoneId

interface SnapshotStore {
    var snapshotJson: String
}

private class PrefsSnapshotStore(private val prefs: AppPrefs) : SnapshotStore {
    override var snapshotJson: String
        get() = prefs.snapshotJson
        set(value) { prefs.snapshotJson = value }
}

/**
 * Combines [StudySource] lessons, [ExamSource] exams, and [WorkSource] appointments into a
 * 7-day [WidgetSnapshot] and caches the result.
 */
class ScheduleRepository(
    private val studySource: StudySource,
    private val workSource: WorkSource,
    private val snapshotStore: SnapshotStore,
    private val examSource: ExamSource = EmptyExamSource,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val todayProvider: (ZoneId) -> LocalDate = { zone -> LocalDate.now(zone) }
) {

    constructor(
        studySource: StudySource,
        workSource: WorkSource,
        snapshotStore: SnapshotStore,
        todayProvider: (ZoneId) -> LocalDate
    ) : this(studySource, workSource, snapshotStore, EmptyExamSource, todayProvider = todayProvider)

    constructor(context: Context) : this(
        studySource = StudyScheduleRepository(context.applicationContext),
        workSource = SonlineWorkSource(context.applicationContext),
        snapshotStore = PrefsSnapshotStore(AppPrefs(context.applicationContext)),
        examSource = ExamRepository(context.applicationContext)
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    private var lastLoadedStudySchedule: StudySchedule? = null

    fun snapshot(): WidgetSnapshot {
        val raw = snapshotStore.snapshotJson
        if (raw.isBlank()) return WidgetSnapshot()
        return runCatching { json.decodeFromString<WidgetSnapshot>(raw) }
            .getOrElse { WidgetSnapshot() }
    }

    /** Snapshot for the widget: always rebuilds study events and exams from local storage. */
    fun snapshotForToday(): WidgetSnapshot {
        val schedule = studySource.load().also { lastLoadedStudySchedule = it }
        val exams = examSource.load()
        val zone = TimeUtils.zone(schedule.timezone)
        val today = todayProvider(zone)
        val cached = snapshot()

        val week = mergeWeek(
            today = today,
            lessons = { date -> studyEvents(date, schedule, exams) },
            workByDay = emptyMap(),
            previous = cached,
            sonlineOk = false
        )

        return WidgetSnapshot(
            date = today.toString(),
            events = week[0].events,
            tomorrow = week[1].events,
            week = week,
            updatedAt = cached.updatedAt,
            lastSuccessfulSync = cached.lastSuccessfulSync,
            sonlineOk = cached.sonlineOk,
            message = cached.message,
            timezone = schedule.timezone
        )
    }

    fun studySchedule(): StudySchedule = lastLoadedStudySchedule ?: studySource.load()

    fun studyEvents(date: LocalDate): List<ScheduleEvent> =
        com.makar1.timetable.data.studyEvents(date, studySource.load(), examSource.load())

    fun cancelLessonOnDate(date: LocalDate, lesson: StudyLesson): WidgetSnapshot {
        studySource.cancelLessonOnDate(date, lesson)
        return rebuildLocalSnapshot()
    }

    fun overrideLessonOnDate(
        date: LocalDate,
        originalLesson: StudyLesson,
        newStart: String,
        newEnd: String,
        newRoom: String
    ): WidgetSnapshot {
        studySource.overrideLessonOnDate(date, originalLesson, newStart, newEnd, newRoom)
        return rebuildLocalSnapshot()
    }

    fun toggleHoliday(date: LocalDate): WidgetSnapshot {
        studySource.toggleHoliday(date)
        return rebuildLocalSnapshot()
    }

    fun clearExceptionOnDate(date: LocalDate, lesson: StudyLesson): WidgetSnapshot {
        studySource.clearExceptionOnDate(date, lesson)
        return rebuildLocalSnapshot()
    }

    private fun rebuildLocalSnapshot(): WidgetSnapshot {
        val rebuilt = snapshotForToday()
        snapshotStore.snapshotJson = json.encodeToString(WidgetSnapshot.serializer(), rebuilt)
        return rebuilt
    }

    // -----------------------------------------------------------------------
    // Work account delegation
    // -----------------------------------------------------------------------

    suspend fun login(login: String, password: String): SonlineUser {
        val result = workSource.login(login, password)
        if (result.accountChanged) {
            snapshotStore.snapshotJson = ""
        }
        return result.user
    }

    fun logout() {
        workSource.logout()
        snapshotStore.snapshotJson = ""
    }

    fun isLoggedIn(): Boolean = workSource.isLoggedIn()

    fun currentLogin(): String = workSource.currentLogin()

    fun places(): List<SonlinePlace> = workSource.places()

    suspend fun loadPlaces(): List<SonlinePlace> = workSource.loadPlaces()

    fun selectPlace(id: Long, title: String) {
        val previous = workSource.currentPlaceId()
        if (previous != 0L && previous != id) {
            snapshotStore.snapshotJson = ""
        }
        workSource.selectPlace(id, title)
    }

    fun currentPlaceId(): Long = workSource.currentPlaceId()

    fun currencySymbol(): String = workSource.currencySymbol()

    // -----------------------------------------------------------------------
    // Refresh
    // -----------------------------------------------------------------------

    suspend fun refresh(): WidgetSnapshot = refreshMutex.withLock {
        val previous = snapshot()
        val schedule = studySource.load().also { lastLoadedStudySchedule = it }
        val exams = examSource.load()
        val zone = TimeUtils.zone(schedule.timezone)
        val today = todayProvider(zone)
        val weekEnd = today.plusDays(6)

        val workByDay: Map<LocalDate, List<ScheduleEvent>>
        val sonlineOk: Boolean
        val message: String?

        when (val workResult = workSource.fetchRange(today, weekEnd)) {
            is WorkFetchResult.Success -> {
                workByDay = workResult.byDay
                sonlineOk = true
                message = null
            }
            is WorkFetchResult.Failure -> {
                workByDay = emptyMap()
                sonlineOk = false
                message = workResult.message
            }
        }

        val week = mergeWeek(
            today = today,
            lessons = { date -> studyEvents(date, schedule, exams) },
            workByDay = workByDay,
            previous = previous,
            sonlineOk = sonlineOk
        )

        val nowMillis = clockMillis()
        val lastSuccessfulSync = if (sonlineOk) nowMillis else previous.effectiveLastSync

        val snapshot = WidgetSnapshot(
            date = today.toString(),
            events = week.firstOrNull()?.events.orEmpty(),
            tomorrow = week.getOrNull(1)?.events.orEmpty(),
            week = week,
            updatedAt = nowMillis,
            lastSuccessfulSync = lastSuccessfulSync,
            sonlineOk = sonlineOk,
            message = message,
            timezone = schedule.timezone
        )
        snapshotStore.snapshotJson = json.encodeToString(WidgetSnapshot.serializer(), snapshot)
        snapshot
    }

    companion object {
        private val refreshMutex = Mutex()
    }
}

/**
 * Resolves study events and exams for [date] from [schedule] and [exams].
 *
 * Cancellation semantics: exceptions with `canceled = true` on [date] remove matching regular
 * lessons from `schedule.lessons` by normalized `start` time (`HH:mm`), or all regular lessons
 * on that date when `start` is blank. When at least one exam exists on [date], all regular
 * `schedule.lessons` on that date are hidden while non-canceled exceptions remain visible.
 */
internal fun studyEvents(
    date: LocalDate,
    schedule: StudySchedule,
    exams: List<ExamEntry> = emptyList()
): List<ScheduleEvent> {
    val dateKey = date.toString()
    val dayExams = exams.filter { it.date == dateKey }

    val start = com.makar1.timetable.util.TimeUtils.parseDate(schedule.semesterStart)
    val end = com.makar1.timetable.util.TimeUtils.parseDate(schedule.semesterEnd)
    val inSemester = (start == null || !date.isBefore(start)) && (end == null || !date.isAfter(end))
    val notHoliday = !schedule.holidays.contains(dateKey)

    val result = ArrayList<ScheduleEvent>()

    if (inSemester && notHoliday) {
        val anchor = com.makar1.timetable.util.TimeUtils.parseDate(schedule.anchor())
            ?: com.makar1.timetable.util.TimeUtils.parseDate(schedule.semesterStart)
            ?: date
        val week = com.makar1.timetable.util.TimeUtils.weekNumber(anchor, date)
        val parity = if (week % 2 == 1) "odd" else "even"

        val dayExceptions = schedule.exceptions.filter { it.date == dateKey }
        val canceledExceptions = dayExceptions.filter { it.canceled }
        val cancelAllRegular = canceledExceptions.any { it.start.isBlank() }
        val canceledStarts = canceledExceptions
            .map { normalizeStudyHhmm(it.start) }
            .filter { it.isNotBlank() }
            .toSet()

        dayExceptions
            .filter { !it.canceled && it.start.isNotBlank() }
            .forEach { e ->
                result += toStudyEvent(dateKey, e.start, e.end, e.title, e.teacher, e.room)
            }

        if (!cancelAllRegular && dayExams.isEmpty()) {
            schedule.lessons
                .filter { it.weekday == date.dayOfWeek.value }
                .filter { lesson ->
                    if (lesson.weeks.isNotEmpty()) {
                        lesson.weeks.contains(week)
                    } else {
                        lesson.parity.equals("all", true) || lesson.parity.equals(parity, true)
                    }
                }
                .filter { lesson -> normalizeStudyHhmm(lesson.start) !in canceledStarts }
                .forEach { lesson ->
                    result += toStudyEvent(dateKey, lesson.start, lesson.end, lesson.title, lesson.teacher, lesson.room)
                }
        }
    }

    dayExams.forEach { exam ->
        result += toExamEvent(exam)
    }

    return result.sortedBy { it.start }
}

private val EXAM_ASCII_CODE_REGEX = Regex("^[A-Z]{2,6}\\d{3,4}[A-Z]?$")

private fun toExamEvent(exam: ExamEntry): ScheduleEvent {
    val start = normalizeStudyHhmm(exam.start)
    val end = normalizeStudyHhmm(exam.end).ifBlank { start }
    val code = exam.courseCode.trim()
    val rawTitle = exam.title.trim()

    val (eventTitle, subtitle) = when {
        code.isNotBlank() && rawTitle.isNotBlank() -> when {
            rawTitle.startsWith(code, ignoreCase = true) -> rawTitle to null
            EXAM_ASCII_CODE_REGEX.matches(code.uppercase()) -> "${code.uppercase()} $rawTitle" to null
            else -> rawTitle to code
        }
        code.isNotBlank() -> code to null
        else -> rawTitle to null
    }

    return ScheduleEvent(
        id = exam.id.ifBlank { "exam-${exam.date}-$start-$eventTitle" },
        kind = ScheduleEvent.KIND_STUDY,
        title = eventTitle,
        subtitle = subtitle,
        start = "${exam.date}T$start",
        end = "${exam.date}T$end",
        location = exam.room.trim().ifBlank { null },
        isExam = true
    )
}

private fun toStudyEvent(
    dateKey: String,
    rawStart: String,
    rawEnd: String,
    title: String,
    teacher: String,
    room: String
): ScheduleEvent {
    val start = normalizeStudyHhmm(rawStart)
    val end = normalizeStudyHhmm(rawEnd).ifBlank { start }
    return ScheduleEvent(
        id = "study-$dateKey-$start-$title",
        kind = ScheduleEvent.KIND_STUDY,
        title = title,
        subtitle = teacher.ifBlank { null },
        start = "${dateKey}T$start",
        end = "${dateKey}T$end",
        location = room.ifBlank { null }
    )
}

private fun normalizeStudyHhmm(raw: String): String =
    com.makar1.timetable.util.TimeUtils.normalizeHhmm(raw) ?: raw.trim().take(5)

private fun cachedWorkByDate(previous: WidgetSnapshot?): Map<String, List<ScheduleEvent>> {
    if (previous == null) return emptyMap()
    if (previous.week.isNotEmpty()) {
        return previous.week
            .groupBy { it.date }
            .mapValues { (_, days) -> days.flatMap { it.events }.filter { !it.isStudy } }
    }
    val prevDate = com.makar1.timetable.util.TimeUtils.parseDate(previous.date)
    if (prevDate != null) {
        return mapOf(
            prevDate.toString() to previous.events.filter { !it.isStudy },
            prevDate.plusDays(1).toString() to previous.tomorrow.filter { !it.isStudy }
        )
    }
    return (previous.events + previous.tomorrow)
        .filter { !it.isStudy && it.start.length >= 10 }
        .groupBy { it.start.take(10) }
}

/**
 * Builds the 7-day widget schedule starting at [today].
 * When [sonlineOk] is false, preserves non-study events from [previous] indexed by date,
 * ignoring `previous.date` so midnight rollovers and offline refreshes never drop cached work.
 */
internal fun mergeWeek(
    today: LocalDate,
    lessons: (LocalDate) -> List<ScheduleEvent>,
    workByDay: Map<LocalDate, List<ScheduleEvent>>,
    previous: WidgetSnapshot?,
    sonlineOk: Boolean
): List<DayEvents> {
    val fallbackWork = if (sonlineOk) emptyMap() else cachedWorkByDate(previous)
    return (0L..6L).map { offset ->
        val date = today.plusDays(offset)
        val key = date.toString()
        val work = if (sonlineOk) {
            workByDay[date].orEmpty()
        } else {
            fallbackWork[key].orEmpty()
        }
        DayEvents(key, (lessons(date) + work).sortedBy { it.start })
    }
}
