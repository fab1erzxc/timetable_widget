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
    var lastMessage: String
}

private class PrefsSnapshotStore(private val prefs: AppPrefs) : SnapshotStore {
    override var snapshotJson: String
        get() = prefs.snapshotJson
        set(value) { prefs.snapshotJson = value }

    override var lastMessage: String
        get() = prefs.lastMessage
        set(value) { prefs.lastMessage = value }
}

/**
 * Combines [StudySource] lessons with [WorkSource] appointments into a 7-day [WidgetSnapshot]
 * and caches the result.
 */
class ScheduleRepository(
    private val studySource: StudySource,
    private val workSource: WorkSource,
    private val snapshotStore: SnapshotStore,
    private val todayProvider: (ZoneId) -> LocalDate = { zone -> LocalDate.now(zone) }
) {

    constructor(context: Context) : this(
        studySource = StudyScheduleRepository(context.applicationContext),
        workSource = SonlineWorkSource(context.applicationContext),
        snapshotStore = PrefsSnapshotStore(AppPrefs(context.applicationContext))
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun snapshot(): WidgetSnapshot {
        val raw = snapshotStore.snapshotJson
        if (raw.isBlank()) return WidgetSnapshot()
        return runCatching { json.decodeFromString<WidgetSnapshot>(raw) }
            .getOrElse { WidgetSnapshot() }
    }

    /** Snapshot for the widget: always rebuilds study events from the local JSON. */
    fun snapshotForToday(): WidgetSnapshot {
        val schedule = studySource.load()
        val zone = TimeUtils.zone(schedule.timezone)
        val today = todayProvider(zone)
        val cached = snapshot()

        val week = mergeWeek(
            today = today,
            lessons = { date -> studyEvents(date, schedule) },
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
            sonlineOk = cached.sonlineOk,
            message = cached.message,
            timezone = schedule.timezone
        )
    }

    fun studyEvents(date: LocalDate): List<ScheduleEvent> =
        com.makar1.timetable.data.studyEvents(date, studySource.load())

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

    // -----------------------------------------------------------------------
    // Refresh
    // -----------------------------------------------------------------------

    suspend fun refresh(): WidgetSnapshot = refreshMutex.withLock {
        val previous = snapshot()
        val schedule = studySource.load()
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
            lessons = { date -> studyEvents(date, schedule) },
            workByDay = workByDay,
            previous = previous,
            sonlineOk = sonlineOk
        )

        val snapshot = WidgetSnapshot(
            date = today.toString(),
            events = week.firstOrNull()?.events.orEmpty(),
            tomorrow = week.getOrNull(1)?.events.orEmpty(),
            week = week,
            updatedAt = System.currentTimeMillis(),
            sonlineOk = sonlineOk,
            message = message,
            timezone = schedule.timezone
        )
        snapshotStore.snapshotJson = json.encodeToString(WidgetSnapshot.serializer(), snapshot)
        snapshotStore.lastMessage = message.orEmpty()
        snapshot
    }

    companion object {
        private val refreshMutex = Mutex()
    }
}

/**
 * Resolves study events for [date] from [schedule].
 *
 * Cancellation semantics: exceptions with `canceled = true` on [date] remove matching regular
 * lessons from `schedule.lessons` by normalized `start` time (`HH:mm`), or all regular lessons
 * on that date when `start` is blank. Non-canceled exceptions on the same date remain visible so
 * a single lesson or whole day can be replaced.
 */
internal fun studyEvents(date: LocalDate, schedule: StudySchedule): List<ScheduleEvent> {
    val start = com.makar1.timetable.util.TimeUtils.parseDate(schedule.semesterStart)
    val end = com.makar1.timetable.util.TimeUtils.parseDate(schedule.semesterEnd)
    if (start != null && date < start) return emptyList()
    if (end != null && date > end) return emptyList()
    val dateKey = date.toString()
    if (schedule.holidays.contains(dateKey)) return emptyList()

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

    val result = ArrayList<ScheduleEvent>()

    dayExceptions
        .filter { !it.canceled && it.start.isNotBlank() }
        .forEach { e ->
            result += toStudyEvent(dateKey, e.start, e.end, e.title, e.teacher, e.room)
        }

    if (!cancelAllRegular) {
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

    return result.sortedBy { it.start }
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
        location = room.ifBlank { null },
        color = ScheduleEvent.COLOR_STUDY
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
