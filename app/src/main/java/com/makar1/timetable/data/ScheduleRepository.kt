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

        val cachedWeek: Map<String, DayEvents> = if (cached.date == today.toString()) {
            if (cached.week.isNotEmpty()) {
                cached.week.associateBy { it.date }
            } else {
                // Older snapshot format: preserve the known work events.
                buildMap {
                    put(today.toString(), DayEvents(today.toString(), cached.events))
                    put(
                        today.plusDays(1).toString(),
                        DayEvents(today.plusDays(1).toString(), cached.tomorrow)
                    )
                }
            }
        } else {
            emptyMap()
        }

        val week = (0L..6L).map { offset ->
            val date = today.plusDays(offset)
            val key = date.toString()
            val cachedWork = cachedWeek[key]?.events.orEmpty().filter { !it.isStudy }
            DayEvents(key, (studyEvents(date, schedule) + cachedWork).sortedBy { it.start })
        }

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
        studyEvents(date, studyRepo.load())

    private fun studyEvents(date: LocalDate, schedule: StudySchedule): List<ScheduleEvent> {
        val start = com.makar1.timetable.util.TimeUtils.parseDate(schedule.semesterStart)
        val end = com.makar1.timetable.util.TimeUtils.parseDate(schedule.semesterEnd)
        if (start != null && date < start) return emptyList()
        if (end != null && date > end) return emptyList()
        if (schedule.holidays.contains(date.toString())) return emptyList()

        val anchor = com.makar1.timetable.util.TimeUtils.parseDate(schedule.anchor())
            ?: com.makar1.timetable.util.TimeUtils.parseDate(schedule.semesterStart)
            ?: date
        val week = com.makar1.timetable.util.TimeUtils.weekNumber(anchor, date)
        val parity = if (week % 2 == 1) "odd" else "even"

        val result = ArrayList<ScheduleEvent>()

        schedule.exceptions
            .filter { it.date == date.toString() && !it.canceled }
            .forEach { e ->
                result += ScheduleEvent(
                    id = "study-${e.date}-${e.start}-${e.title}",
                    kind = ScheduleEvent.KIND_STUDY,
                    title = e.title,
                    subtitle = e.teacher.ifBlank { null },
                    start = "${e.date}T${e.start.take(5)}",
                    end = "${e.date}T${e.end.take(5)}",
                    location = e.room.ifBlank { null },
                    color = ScheduleEvent.COLOR_STUDY
                )
            }

        schedule.lessons
            .filter { it.weekday == date.dayOfWeek.value }
            .filter { lesson ->
                if (lesson.weeks.isNotEmpty()) {
                    lesson.weeks.contains(week)
                } else {
                    lesson.parity.equals("all", true) || lesson.parity.equals(parity, true)
                }
            }
            .forEach { lesson ->
                result += ScheduleEvent(
                    id = "study-${date}-${lesson.start}-${lesson.title}",
                    kind = ScheduleEvent.KIND_STUDY,
                    title = lesson.title,
                    subtitle = lesson.teacher.ifBlank { null },
                    start = "${date}T${lesson.start.take(5)}",
                    end = "${date}T${lesson.end.take(5)}",
                    location = lesson.room.ifBlank { null },
                    color = ScheduleEvent.COLOR_STUDY
                )
            }

        return result.sortedBy { it.start }
    }

    // -----------------------------------------------------------------------
    // Sonline account
    // -----------------------------------------------------------------------

    suspend fun login(login: String, password: String): SonlineUser {
        val user = api.login(login, password)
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
        prefs.placeId = id
        prefs.placeTitle = title
        prefs.mapsJson = ""
    }

    fun currentPlaceId(): Long = prefs.placeId

    // -----------------------------------------------------------------------
    // Refresh
    // -----------------------------------------------------------------------

    suspend fun refresh(): WidgetSnapshot = refreshMutex.withLock {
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

        val week = (0L..6L).map { offset ->
            val date = today.plusDays(offset)
            val merged = (studyEvents(date, schedule) + workByDay[date].orEmpty())
                .sortedBy { it.start }
            DayEvents(date.toString(), merged)
        }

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
