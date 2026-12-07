package com.makar1.timetable.data

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.time.LocalDate

/**
 * Combines the local study schedule with Sonline appointments and caches the result.
 */
class ScheduleRepository(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = AppPrefs(appContext)
    private val secure = SecurePrefs(appContext)
    private val studyRepo = StudyScheduleRepository(appContext)
    /** Created lazily: [snapshotForToday] (the widget render path) never touches the network. */
    private val api by lazy { SonlineApi() }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun snapshot(): WidgetSnapshot {
        val raw = prefs.snapshotJson
        if (raw.isBlank()) return WidgetSnapshot()
        return runCatching { json.decodeFromString<WidgetSnapshot>(raw) }
            .getOrElse { WidgetSnapshot() }
    }

    /** Snapshot for the widget: always rebuilds study events from the local JSON. */
    fun snapshotForToday(): WidgetSnapshot {
        val schedule = studyRepo.load()
        val zone = com.makar1.timetable.util.TimeUtils.zone(schedule.timezone)
        val today = LocalDate.now(zone)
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
        com.makar1.timetable.data.studyEvents(date, studyRepo.load())

    // -----------------------------------------------------------------------
    // Sonline account
    // -----------------------------------------------------------------------

    suspend fun login(login: String, password: String): SonlineUser {
        val previousStaffId = prefs.staffId
        val user = api.login(login, password)
        if (previousStaffId != 0L && user.staffId != previousStaffId) {
            prefs.snapshotJson = ""
        }
        secure.token = user.token
        secure.login = login.trim()
        secure.password = password
        prefs.userName = user.name
        prefs.userLogin = user.login
        prefs.userId = user.id
        prefs.staffId = user.staffId
        prefs.placeId = 0L
        prefs.placeTitle = ""
        prefs.mapsJson = ""
        prefs.placesJson = ""

        // Best effort: load the list of salons and pick the first one.
        runCatching { loadPlaces() }
        return user
    }

    fun logout() {
        secure.clear()
        prefs.clearSession()
        prefs.snapshotJson = ""
    }

    fun isLoggedIn(): Boolean = secure.token.isNotBlank()

    fun currentLogin(): String = prefs.userLogin.ifBlank { secure.login }

    fun places(): List<SonlinePlace> {
        val raw = prefs.placesJson
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val array = org.json.JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                SonlinePlace(o.optLong("id"), o.optString("title"), o.optString("address"))
            }
        }.getOrElse { emptyList() }
    }

    suspend fun loadPlaces(): List<SonlinePlace> {
        val places = withAuth { token -> api.places(token) }
        prefs.placesJson = org.json.JSONArray().apply {
            places.forEach { p ->
                put(org.json.JSONObject().put("id", p.id).put("title", p.title).put("address", p.address))
            }
        }.toString()
        if (prefs.placeId == 0L && places.isNotEmpty()) {
            selectPlace(places.first().id, places.first().title)
        }
        return places
    }

    fun selectPlace(id: Long, title: String) {
        if (prefs.placeId != 0L && prefs.placeId != id) {
            prefs.snapshotJson = ""
        }
        prefs.placeId = id
        prefs.placeTitle = title
        prefs.mapsJson = ""
    }

    fun currentPlaceId(): Long = prefs.placeId

    // -----------------------------------------------------------------------
    // Refresh
    // -----------------------------------------------------------------------

    suspend fun refresh(): WidgetSnapshot = refreshMutex.withLock {
        val previous = snapshot()
        val schedule = studyRepo.load()
        val zone = com.makar1.timetable.util.TimeUtils.zone(schedule.timezone)
        val today = LocalDate.now(zone)
        val weekEnd = today.plusDays(6)

        var workByDay: Map<LocalDate, List<ScheduleEvent>> = emptyMap()
        var sonlineOk = false
        var message: String? = null

        if (secure.token.isBlank()) {
            message = "Sonline: войдите в аккаунт"
        } else {
            try {
                val placeId = ensurePlace()
                if (placeId == 0L) {
                    message = "Sonline: не найден салон"
                } else {
                    val maps = runCatching { ensureMaps(placeId) }.getOrDefault(SonlineMaps())
                    workByDay = withAuth { token ->
                        api.timelineRange(
                            token, placeId, today, weekEnd, maps,
                            prefs.staffId, prefs.userName
                        )
                    }
                    sonlineOk = true
                }
            } catch (e: ApiException) {
                message = "Sonline: ${e.message}"
            } catch (e: Exception) {
                message = "Sonline: ${e.message ?: "ошибка сети"}"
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
        prefs.snapshotJson = json.encodeToString(WidgetSnapshot.serializer(), snapshot)
        prefs.lastMessage = message.orEmpty()
        snapshot
    }

    private suspend fun ensurePlace(): Long {
        if (prefs.placeId != 0L) return prefs.placeId
        val places = withAuth { token -> api.places(token) }
        if (places.isEmpty()) return 0L
        prefs.placesJson = org.json.JSONArray().apply {
            places.forEach { p ->
                put(org.json.JSONObject().put("id", p.id).put("title", p.title).put("address", p.address))
            }
        }.toString()
        selectPlace(places.first().id, places.first().title)
        return prefs.placeId
    }

    private suspend fun ensureMaps(placeId: Long): SonlineMaps {
        val raw = prefs.mapsJson
        if (raw.isNotBlank()) {
            val cached = runCatching { json.decodeFromString<SonlineMaps>(raw) }.getOrNull()
            if (cached != null && System.currentTimeMillis() - cached.fetchedAt < MAPS_TTL_MS) {
                return cached
            }
        }
        val fresh = withAuth { token -> api.globalMaps(token, placeId) }
        prefs.mapsJson = json.encodeToString(SonlineMaps.serializer(), fresh)
        return fresh
    }

    /** Calls [block]; if the API says the token is bad, logs in again and retries once. */
    private suspend fun <T> withAuth(block: suspend (String) -> T): T {
        val token = secure.token
        try {
            return block(token)
        } catch (e: ApiException) {
            if (e.code !in AUTH_ERRORS || secure.login.isBlank()) throw e
            val user = api.login(secure.login, secure.password)
            secure.token = user.token
            prefs.userName = user.name
            prefs.userLogin = user.login
            prefs.userId = user.id
            prefs.staffId = user.staffId
            return block(user.token)
        }
    }

    companion object {
        private val refreshMutex = Mutex()
        private const val MAPS_TTL_MS = 24L * 60 * 60 * 1000
        private val AUTH_ERRORS = setOf("bad-token", "access-denied", "user-not-found", "auth-required")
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
