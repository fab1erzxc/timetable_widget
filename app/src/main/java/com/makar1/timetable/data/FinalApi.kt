package com.makar1.timetable.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

data class FinalStudent(
    val no: String,
    val name: String,
    val department: String,
    val className: String
)

data class FinalSlot(
    val title: String,
    val location: String,
    val notes: String,
    val start: LocalDateTime,
    val end: LocalDateTime
)

data class FinalSchedule(
    val student: FinalStudent,
    val slots: List<FinalSlot>,
    val courses: Map<String, String>
)

/**
 * Final University mobile API (the same one used by com.ufu.app):
 *
 *   GET /api/ogrenci/     Basic Auth -> student
 *   GET /DersProgrami     Basic Auth -> current week's slots
 *   GET /api/ogrenciders  Basic Auth -> course names
 *
 * The web SIS/ExtJS is not involved.
 */
class FinalApi : FinalGradesClient {

    companion object {
        private const val BASE = "https://sis.final.edu.tr"
        private const val COOKIE_URL =
            "https://www.final.edu.tr/finalapp/hizmetler/cookie.php"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
        private val SLOT_FORMAT_SPACE: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        private val SLOT_FORMAT_ISO: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")

        internal fun parseSlotTime(value: String): LocalDateTime? {
            val trimmed = value.trim()
            if (trimmed.isEmpty()) return null
            return runCatching { LocalDateTime.parse(trimmed, SLOT_FORMAT_SPACE) }.getOrNull()
                ?: runCatching { LocalDateTime.parse(trimmed, SLOT_FORMAT_ISO) }.getOrNull()
        }
    }

    /** OkHttp does not keep cookies by default; the SIS session needs them. */
    private class MemoryCookieJar : CookieJar {
        private val cookies = mutableMapOf<String, MutableList<Cookie>>()

        override fun saveFromResponse(url: HttpUrl, cookieList: List<Cookie>) {
            val hostCookies = cookies.getOrPut(url.host) { mutableListOf() }
            for (cookie in cookieList) {
                hostCookies.removeAll { it.name == cookie.name && it.path == cookie.path }
                hostCookies += cookie
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            cookies[url.host].orEmpty().filter { it.matches(url) }

        fun namesFor(url: HttpUrl): List<String> =
            cookies[url.host].orEmpty().filter { it.matches(url) }.map { it.name }.distinct()
    }

    private val cookieJar = MemoryCookieJar()
    private val client = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    suspend fun fetch(student: String, password: String): FinalSchedule = withContext(Dispatchers.IO) {
        primeCookie()
        val studentJson = try {
            get("/api/ogrenci/", student, password)
        } catch (e: ApiException) {
            throw ApiException(e.code, "Вход: ${e.message}", e.httpCode)
        }
        if (!studentJson.optBoolean("success")) {
            throw ApiException(
                "final-login",
                "Вход: " + studentJson.optString("message", "не удалось войти в СИС"),
                400
            )
        }
        val studentData = studentJson.optJSONObject("data")
            ?: throw ApiException("final-login", "Вход: пустой ответ СИС", 400)

        val loginInfo = buildString {
            append("Вход OK (")
            append(studentData.optString("OgrenciNo"))
            append(")")
            val cookieNames = cookieJar.namesFor(BASE.toHttpUrl())
            if (cookieNames.isNotEmpty()) {
                append("; cookie: ")
                append(cookieNames.joinToString(","))
            } else {
                append("; cookie: нет")
            }
        }

        val scheduleJson = try {
            get("/DersProgrami", student, password)
        } catch (e: ApiException) {
            throw ApiException(e.code, "$loginInfo; Расписание: ${e.message}", e.httpCode)
        }
        if (!scheduleJson.optBoolean("success")) {
            throw ApiException(
                "final-schedule",
                "$loginInfo; Расписание: " + scheduleJson.optString("message", "недоступно"),
                400
            )
        }

        val slots = parseSlots(scheduleJson.optJSONArray("data") ?: JSONArray())
        val courses = runCatching {
            parseCourses(get("/api/ogrenciders", student, password).optJSONArray("data") ?: JSONArray())
        }.getOrDefault(emptyMap())

        FinalSchedule(
            student = FinalStudent(
                no = studentData.optString("OgrenciNo"),
                name = studentData.optString("AdiSoyadi"),
                department = studentData.optString("BolumAdi"),
                className = studentData.optString("SinifAdi")
            ),
            slots = slots,
            courses = courses
        )
    }

    override suspend fun fetchGrades(student: String, password: String): FinalGradesSnapshot =
        withContext(Dispatchers.IO) {
            primeCookie()
            val studentRaw = try {
                getRaw("/api/ogrenci/", student, password)
            } catch (e: ApiException) {
                throw ApiException(e.code, "Вход: ${e.message}", e.httpCode)
            }
            val coursesRaw = getRaw("/api/ogrenciders", student, password)
            FinalGradesParser.parseSnapshot(studentRaw, coursesRaw, System.currentTimeMillis())
        }

    /**
     * The mobile app primes ASP.NET_SessionId from cookie.php before Basic auth.
     * It is best-effort: the API may work without it, but some sessions need it.
     */
    private fun primeCookie() {
        runCatching {
            val request = Request.Builder()
                .url(COOKIE_URL)
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@use
                val value = JSONObject(text).optString("ASP_NET_SessionId")
                if (value.isBlank()) return@use
                val cookie = Cookie.Builder()
                    .name("ASP.NET_SessionId")
                    .value(value)
                    .domain("sis.final.edu.tr")
                    .path("/")
                    .build()
                cookieJar.saveFromResponse(BASE.toHttpUrl(), listOf(cookie))
            }
        }
    }

    private fun get(path: String, student: String, password: String): JSONObject =
        JSONObject(getRaw(path, student, password))

    private fun getRaw(path: String, student: String, password: String): String {
        val request = Request.Builder()
            .url(BASE + path)
            .header("Authorization", Credentials.basic(student, password))
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .build()

        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrElse {
                throw IOException("HTTP ${response.code}: ${text.take(300)}")
            }
            if (!response.isSuccessful) {
                val serverMessage = json.optString("message", "HTTP ${response.code}")
                if (FinalGradesParser.isPaymentMessage(serverMessage)) {
                    throw FinalGradesParser.paymentRequiredException(response.code)
                }
                throw ApiException(
                    "final-http",
                    "$serverMessage (HTTP ${response.code})",
                    response.code
                )
            }
            return text
        }
    }

    private fun parseSlots(array: JSONArray): List<FinalSlot> {
        val result = ArrayList<FinalSlot>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val start = parseSlotTime(item.optString("start")) ?: continue
            val end = parseSlotTime(item.optString("end")) ?: continue
            result += FinalSlot(
                title = item.optString("title").trim(),
                location = item.optString("loc").trim(),
                notes = item.optString("notes").trim(),
                start = start,
                end = end
            )
        }
        return result
    }

    private fun parseCourses(array: JSONArray): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val code = item.optString("DersKodu").trim()
            if (code.isBlank()) continue
            val name = item.optString("DersAdi").trim()
            if (name.isNotBlank()) result[code] = name
        }
        return result
    }
}

/**
 * Merges 45-minute slots into real classes and turns the current week's
 * timetable into a repeatable weekly template for the whole semester.
 */
object FinalScheduleConverter {

    data class Block(
        val date: LocalDate,
        val start: LocalDateTime,
        val end: LocalDateTime,
        val title: String,
        val location: String,
        val notes: String
    )

    fun merge(slots: List<FinalSlot>): List<Block> {
        val groups = slots.groupBy { Triple(it.title, it.location, it.notes) }
        val blocks = ArrayList<Block>()

        for ((_, group) in groups) {
            val sorted = group.sortedBy { it.start }
            var start: LocalDateTime? = null
            var end: LocalDateTime? = null
            var title = ""
            var location = ""
            var notes = ""

            fun flush() {
                if (start != null && end != null) {
                    blocks += Block(start!!.toLocalDate(), start!!, end!!, title, location, notes)
                }
                start = null
                end = null
            }

            for (slot in sorted) {
                val isSameRun = start != null && end != null && !slot.start.isAfter(end!!.plusMinutes(5))
                if (isSameRun) {
                    if (slot.end.isAfter(end!!)) end = slot.end
                } else {
                    flush()
                    start = slot.start
                    end = slot.end
                    title = slot.title
                    location = slot.location
                    notes = slot.notes
                }
            }
            flush()
        }

        return blocks.sortedWith(compareBy({ it.start }, { it.title }))
    }

    fun toStudySchedule(
        schedule: FinalSchedule,
        semesterStart: LocalDate,
        semesterEnd: LocalDate
    ): StudySchedule {
        val blocks = merge(schedule.slots)
        val lessons = blocks.map { block ->
            val code = block.title.substringBefore(" Section").trim().ifBlank { block.title.take(7) }
            val name = schedule.courses[code].orEmpty().trim()
            val title = if (name.isBlank()) code else "$code $name"
            val room = block.location.substringAfterLast(' ').trim().ifBlank { block.location }
            StudyLesson(
                weekday = block.date.dayOfWeek.value,
                start = block.start.toLocalTime().toString().take(5),
                end = block.end.toLocalTime().toString().take(5),
                title = title,
                room = room,
                teacher = block.notes,
                parity = "all"
            )
        }.distinctBy { listOf(it.weekday, it.start, it.end, it.title, it.room, it.teacher) }
            .sortedWith(compareBy({ it.weekday }, { it.start }))

        return StudySchedule(
            timezone = "Europe/Bucharest",
            semesterStart = semesterStart.toString(),
            semesterEnd = semesterEnd.toString(),
            parityAnchor = semesterStart.toString(),
            lessons = lessons,
            exceptions = emptyList(),
            holidays = emptyList()
        )
    }
}
