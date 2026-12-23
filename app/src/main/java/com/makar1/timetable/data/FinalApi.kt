package com.makar1.timetable.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.text.Normalizer
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

data class FinalStudent(
    val no: String,
    val name: String,
    val department: String,
    val className: String,
    val faculty: String = ""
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
 * Final University SIS client:
 *
 *   GET /api/ogrenci/       Basic Auth -> student & GPA (mobile JSON API)
 *   GET /DersProgrami       Basic Auth -> current week's slots (mobile JSON API)
 *   GET /api/ogrenciders    Basic Auth -> course names & grades (mobile JSON API)
 *   GET /std18/Default.aspx Basic Auth -> My Courses attendance summary HTML (ADR-0003)
 *
 * Schedule and grades use the mobile JSON API; attendance reads the upper `My Courses`
 * summary table from `/std18/Default.aspx` using the same Basic Auth session.
 */
class FinalApi internal constructor(
    private val baseUrl: String,
    private val cookieUrl: String?
) : FinalGradesClient, FinalAttendanceClient {

    constructor() : this(BASE, COOKIE_URL)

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
        private val slotJson = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        internal fun parseSlotTime(value: String): LocalDateTime? {
            val trimmed = value.trim()
            if (trimmed.isEmpty()) return null
            return runCatching { LocalDateTime.parse(trimmed, SLOT_FORMAT_SPACE) }.getOrNull()
                ?: runCatching { LocalDateTime.parse(trimmed, SLOT_FORMAT_ISO) }.getOrNull()
        }

        internal fun parseSlotsJson(rawJson: String): List<FinalSlot> {
            val root = runCatching { slotJson.parseToJsonElement(rawJson) }.getOrNull()
                ?: return emptyList()
            val array = when (root) {
                is JsonArray -> root
                is JsonObject -> root["data"] as? JsonArray ?: return emptyList()
                else -> return emptyList()
            }
            val result = ArrayList<FinalSlot>(array.size)
            for (element in array) {
                val item = element as? JsonObject ?: continue
                val start = parseSlotTime(item.optText("start")) ?: continue
                val end = parseSlotTime(item.optText("end")) ?: continue
                result += FinalSlot(
                    title = item.optText("title"),
                    location = item.optText("loc"),
                    notes = item.optText("notes"),
                    start = start,
                    end = end
                )
            }
            return result
        }

        private fun parseJsonObject(raw: String): JsonObject {
            val element = slotJson.parseToJsonElement(raw)
            return element as? JsonObject ?: throw IllegalArgumentException("Expected JSON object")
        }

        private fun JsonObject.optText(key: String): String {
            val element = this[key] ?: return ""
            if (element is JsonNull) return ""
            val primitive = element as? JsonPrimitive ?: return ""
            val value = primitive.content.trim()
            return if (value.equals("null", ignoreCase = true)) "" else value
        }

        private fun JsonObject.optBoolean(key: String): Boolean {
            val primitive = this[key] as? JsonPrimitive ?: return false
            return primitive.booleanOrNull
                ?: primitive.content.equals("true", ignoreCase = true)
        }
    }

    /** OkHttp does not keep cookies by default; the SIS session needs them. */
    internal class MemoryCookieJar : CookieJar {
        private val cookies = mutableMapOf<String, MutableList<Cookie>>()

        @Synchronized
        override fun saveFromResponse(url: HttpUrl, cookieList: List<Cookie>) {
            val hostCookies = cookies.getOrPut(url.host) { mutableListOf() }
            for (cookie in cookieList) {
                hostCookies.removeAll { it.name == cookie.name && it.path == cookie.path }
                hostCookies += cookie
            }
        }

        @Synchronized
        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            cookies[url.host].orEmpty().filter { it.matches(url) }.toList()

        @Synchronized
        fun namesFor(url: HttpUrl): List<String> =
            cookies[url.host].orEmpty().filter { it.matches(url) }.map { it.name }.distinct().toList()

        @Synchronized
        fun clear() {
            cookies.clear()
        }
    }

    private val cookieJar = MemoryCookieJar()
    private val studentSessionLock = Any()
    private var lastStudent: String? = null
    private val client = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    private fun ensureStudentSession(student: String) {
        val normalized = student.trim()
        synchronized(studentSessionLock) {
            if (lastStudent != null && lastStudent != normalized) {
                cookieJar.clear()
            }
            lastStudent = normalized
        }
    }

    suspend fun fetch(student: String, password: String): FinalSchedule = withContext(Dispatchers.IO) {
        ensureStudentSession(student)
        primeCookie()
        val studentJson = try {
            get("/api/ogrenci/", student, password)
        } catch (e: ApiException) {
            throw ApiException(e.code, "Вход: ${e.message}", e.httpCode)
        }
        if (!studentJson.optBoolean("success")) {
            throw ApiException(
                "final-login",
                "Вход: " + studentJson.optText("message").ifBlank { "не удалось войти в СИС" },
                400
            )
        }
        val studentData = studentJson["data"] as? JsonObject
            ?: throw ApiException("final-login", "Вход: пустой ответ СИС", 400)

        val loginInfo = buildString {
            append("Вход OK (")
            append(studentData.optText("OgrenciNo"))
            append(")")
            val cookieNames = cookieJar.namesFor(baseUrl.toHttpUrl())
            if (cookieNames.isNotEmpty()) {
                append("; cookie: ")
                append(cookieNames.joinToString(","))
            } else {
                append("; cookie: нет")
            }
        }

        val scheduleRaw = try {
            getRaw("/DersProgrami", student, password)
        } catch (e: ApiException) {
            throw ApiException(e.code, "$loginInfo; Расписание: ${e.message}", e.httpCode)
        }
        val scheduleJson = parseJsonObject(scheduleRaw)
        if (!scheduleJson.optBoolean("success")) {
            throw ApiException(
                "final-schedule",
                "$loginInfo; Расписание: " + scheduleJson.optText("message").ifBlank { "недоступно" },
                400
            )
        }

        val slots = parseSlotsJson(scheduleRaw)
        val courses = runCatching {
            val array = get("/api/ogrenciders", student, password)["data"] as? JsonArray
                ?: JsonArray(emptyList())
            parseCourses(array)
        }.getOrDefault(emptyMap())

        FinalSchedule(
            student = FinalStudent(
                no = studentData.optText("OgrenciNo"),
                name = studentData.optText("AdiSoyadi"),
                department = studentData.optText("BolumAdi"),
                className = studentData.optText("SinifAdi"),
                faculty = studentData.optText("FakulteAdi")
            ),
            slots = slots,
            courses = courses
        )
    }

    override suspend fun fetchGrades(student: String, password: String): FinalGradesSnapshot =
        withContext(Dispatchers.IO) {
            ensureStudentSession(student)
            primeCookie()
            val studentRaw = try {
                getRaw("/api/ogrenci/", student, password)
            } catch (e: ApiException) {
                throw ApiException(e.code, "Вход: ${e.message}", e.httpCode)
            }
            val coursesRaw = getRaw("/api/ogrenciders", student, password)
            FinalGradesParser.parseSnapshot(studentRaw, coursesRaw, System.currentTimeMillis())
        }

    override suspend fun fetchAttendance(student: String, password: String): FinalAttendanceSnapshot =
        withContext(Dispatchers.IO) {
            ensureStudentSession(student)
            primeCookie()
            val studentJson = try {
                get("/api/ogrenci/", student, password)
            } catch (e: ApiException) {
                if (e.code == FinalGradesParser.CODE_PAYMENT_REQUIRED) {
                    throw e
                }
                if (e.httpCode == 401 || e.httpCode == 403) {
                    throw FinalAttendanceParser.authRequiredException("HTTP ${e.httpCode}", e.httpCode)
                }
                throw ApiException(e.code, "Вход: ${e.message}", e.httpCode)
            }
            if (!studentJson.optBoolean("success")) {
                val msg = studentJson.optText("message").ifBlank { "не удалось войти в СИС" }
                if (FinalGradesParser.isPaymentMessage(msg)) {
                    throw FinalGradesParser.paymentRequiredException(402)
                }
                throw ApiException("final-login", "Вход: $msg", 400)
            }

            val request = Request.Builder()
                .url("$baseUrl/std18/Default.aspx")
                .header("Authorization", Credentials.basic(student, password))
                .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
                .header("User-Agent", USER_AGENT)
                .build()

            client.newCall(request).execute().use { response ->
                val html = response.body?.string().orEmpty()
                val finalUrl = response.request.url.toString()
                when (
                    val parsed = FinalAttendanceParser.parse(
                        html = html,
                        httpCode = response.code,
                        finalUrl = finalUrl,
                        updatedAt = System.currentTimeMillis(),
                        source = AttendanceSource.BASIC_AUTH
                    )
                ) {
                    is AttendanceParseResult.Success -> parsed.snapshot
                    is AttendanceParseResult.AuthRequired ->
                        throw FinalAttendanceParser.authRequiredException(parsed.reason, response.code)
                    is AttendanceParseResult.InvalidFormat ->
                        throw ApiException(FinalAttendanceParser.CODE_INVALID_FORMAT, parsed.reason, response.code)
                }
            }
        }

    /**
     * The mobile app primes ASP.NET_SessionId from cookie.php before Basic auth.
     * It is best-effort: the API may work without it, but some sessions need it.
     */
    private fun primeCookie() {
        val url = cookieUrl ?: return
        runCatching {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) return@use
                val value = parseJsonObject(text).optText("ASP_NET_SessionId")
                if (value.isBlank()) return@use
                val targetUrl = baseUrl.toHttpUrl()
                val cookie = Cookie.Builder()
                    .name("ASP.NET_SessionId")
                    .value(value)
                    .domain(targetUrl.host)
                    .path("/")
                    .build()
                cookieJar.saveFromResponse(targetUrl, listOf(cookie))
            }
        }
    }

    private fun get(path: String, student: String, password: String): JsonObject =
        parseJsonObject(getRaw(path, student, password))

    private fun getRaw(path: String, student: String, password: String): String {
        val request = Request.Builder()
            .url(baseUrl + path)
            .header("Authorization", Credentials.basic(student, password))
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .build()

        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            val json = runCatching { parseJsonObject(text) }.getOrElse {
                throw IOException("HTTP ${response.code}: ${text.take(300)}")
            }
            if (!response.isSuccessful) {
                val serverMessage = json.optText("message").ifBlank { "HTTP ${response.code}" }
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

    private fun parseCourses(array: JsonArray): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for (element in array) {
            val item = element as? JsonObject ?: continue
            val code = item.optText("DersKodu")
            if (code.isBlank()) continue
            val name = item.optText("DersAdi")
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

    const val DEFAULT_MAIN_FACULTY = "MÜHENDİSLİK FAKÜLTESİ"

    private val TR_LOCALE: Locale = Locale.forLanguageTag("tr")
    private val FACULTY_UNIT_PATTERN =
        """(?:FAK[ÜüUu]LTES[İiIı]|MESLEK\s+Y[ÜüUu]KSEKOKULU|Y[ÜüUu]KSEKOKULU|ENST[İiIı]T[ÜüUu]S[ÜüUu])"""
    private val FACULTY_UNIT_REGEX = Regex(
        """(?<=^|\s)$FACULTY_UNIT_PATTERN(?=$|\s)""",
        RegexOption.IGNORE_CASE
    )
    private val FACULTY_PREFIX_REGEX = Regex(
        """^(.+?\s+$FACULTY_UNIT_PATTERN)\s+(.+)$""",
        RegexOption.IGNORE_CASE
    )
    private val FACULTY_TRAILING_UNIT_REGEX = Regex(
        """(?<=^|\s)$FACULTY_UNIT_PATTERN\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val FACULTY_CONJUNCTION_TAIL_REGEX = Regex(
        """\s+VE(?:\s+.*)?$""",
        RegexOption.IGNORE_CASE
    )
    private val FACULTY_SCIENCES_TAIL_REGEX = Regex(
        """\s+B[İiIı]L[İiIı]MLER[İiIı]?\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val COMBINING_MARKS_REGEX = Regex("""\p{Mn}+""")
    private val DOT_BEFORE_WORD_REGEX = Regex("""\.(?=[\p{L}\d])""")
    private val SHORT_ROOM_CODE_REGEX = Regex("""^[A-Za-z]{1,2}-?\d+[A-Za-z]?$""")
    private val WORD_WITH_NUMBER_REGEX = Regex("""^(\p{L}{3,})(\d+)$""")
    private val ROMAN_NUMERALS = setOf("II", "III", "IV")
    private val ROOM_WORD_ALIASES = mapOf(
        "physic" to "Physics"
    )

    data class Block(
        val date: LocalDate,
        val start: LocalDateTime,
        val end: LocalDateTime,
        val title: String,
        val location: String,
        val notes: String
    )

    fun formatRoom(rawLocation: String, mainFaculty: String = DEFAULT_MAIN_FACULTY): String {
        val cleaned = Normalizer.normalize(rawLocation.trim(), Normalizer.Form.NFC)
        if (cleaned.isEmpty() || cleaned.equals("null", ignoreCase = true)) return ""

        val match = FACULTY_PREFIX_REGEX.matchEntire(cleaned)
        if (match == null) {
            return formatRoomName(cleaned)
        }

        val slotFaculty = match.groupValues[1].trim()
        val formattedRoom = formatRoomName(match.groupValues[2].trim())
        if (formattedRoom.isEmpty()) return ""

        val effectiveMain = mainFaculty.trim().ifBlank { DEFAULT_MAIN_FACULTY }
        if (normalizeFacultyKey(slotFaculty) == normalizeFacultyKey(effectiveMain)) {
            return formattedRoom
        }

        val shortPrefix = shortenFacultyPrefix(slotFaculty)
        return if (shortPrefix.isEmpty()) formattedRoom else "$shortPrefix · $formattedRoom"
    }

    private fun resolveMainFaculty(student: FinalStudent): String {
        val faculty = student.faculty.trim()
        if (faculty.isNotEmpty()) return faculty
        val department = student.department.trim()
        if (FACULTY_UNIT_REGEX.containsMatchIn(department)) return department
        return DEFAULT_MAIN_FACULTY
    }

    private fun normalizeFacultyKey(faculty: String): String {
        val lower = faculty.trim().replace(WHITESPACE_REGEX, " ").lowercase(TR_LOCALE)
        val decomposed = Normalizer.normalize(lower, Normalizer.Form.NFD)
        return COMBINING_MARKS_REGEX.replace(decomposed, "").replace('ı', 'i')
    }

    private fun shortenFacultyPrefix(faculty: String): String {
        val stripped = faculty
            .trim()
            .replace(FACULTY_TRAILING_UNIT_REGEX, "")
            .replace(FACULTY_CONJUNCTION_TAIL_REGEX, "")
            .replace(FACULTY_SCIENCES_TAIL_REGEX, "")
            .trim()
        if (stripped.isEmpty()) return ""
        return stripped
            .split(WHITESPACE_REGEX)
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                word.lowercase(TR_LOCALE).replaceFirstChar { it.titlecase(TR_LOCALE) }
            }
    }

    private fun formatRoomName(raw: String): String {
        val normalized = raw
            .replace('_', ' ')
            .replace(DOT_BEFORE_WORD_REGEX, ". ")
            .trim()
        if (normalized.isEmpty()) return ""
        return normalized
            .split(WHITESPACE_REGEX)
            .filter { it.isNotBlank() }
            .joinToString(" ") { formatRoomToken(it) }
    }

    private fun formatRoomToken(token: String): String {
        if (SHORT_ROOM_CODE_REGEX.matches(token)) {
            return token.uppercase(Locale.ROOT)
        }
        WORD_WITH_NUMBER_REGEX.matchEntire(token)?.let { match ->
            val word = formatSimpleWord(match.groupValues[1])
            val number = match.groupValues[2]
            return "$word $number"
        }
        if (token.contains('-')) {
            return token.split('-').joinToString("-") { part ->
                if (part.isEmpty()) "" else formatRoomToken(part)
            }
        }
        return formatSimpleWord(token)
    }

    private fun formatSimpleWord(token: String): String {
        val canonicalLower = token.replace('İ', 'i').lowercase(Locale.ROOT)
        ROOM_WORD_ALIASES[canonicalLower]?.let { return it }

        val upper = token.uppercase(Locale.ROOT)
        if (upper in ROMAN_NUMERALS) return upper

        val letters = token.filter { it.isLetter() }
        if (letters.isEmpty()) return token
        if (letters.any { it.isLowerCase() } && letters.any { it.isUpperCase() }) return token

        return canonicalLower.replaceFirstChar { it.titlecase(Locale.ROOT) }
    }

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
        val mainFaculty = resolveMainFaculty(schedule.student)
        val lessons = blocks.map { block ->
            val code = block.title.substringBefore(" Section").trim().ifBlank { block.title.take(7) }
            val name = schedule.courses[code].orEmpty().trim()
            val title = if (name.isBlank()) code else "$code $name"
            val room = formatRoom(block.location, mainFaculty)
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
