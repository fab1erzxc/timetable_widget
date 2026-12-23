package com.makar1.timetable.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToInt

@Serializable
enum class AttendanceStatus {
    PRESENT,
    ABSENT,
    UNKNOWN
}

@Serializable
enum class AttendanceSource {
    BASIC_AUTH,
    WEBVIEW
}

enum class AttendanceRisk {
    NORMAL,
    WARNING,
    ALERT
}

@Serializable
data class CourseAttendance(
    val courseCode: String,
    val courseTitle: String = "",
    val absenteeismPercent: Int,
    val status: AttendanceStatus,
    val year: String = "",
    val semester: String = ""
) {
    fun riskLevel(): AttendanceRisk = when {
        status == AttendanceStatus.ABSENT || absenteeismPercent >= 30 -> AttendanceRisk.ALERT
        absenteeismPercent >= 20 -> AttendanceRisk.WARNING
        else -> AttendanceRisk.NORMAL
    }

    fun formatSummary(): String = when (status) {
        AttendanceStatus.PRESENT -> "Absence: $absenteeismPercent% · Present"
        AttendanceStatus.ABSENT -> "Absence: $absenteeismPercent% · Absent"
        AttendanceStatus.UNKNOWN -> "Absence: $absenteeismPercent%"
    }
}

@Serializable
data class FinalAttendanceSnapshot(
    val items: List<CourseAttendance> = emptyList(),
    val updatedAt: Long = 0L,
    val source: AttendanceSource = AttendanceSource.BASIC_AUTH
)

sealed interface AttendanceParseResult {
    data class Success(val snapshot: FinalAttendanceSnapshot) : AttendanceParseResult
    data class AuthRequired(val reason: String) : AttendanceParseResult
    data class InvalidFormat(val reason: String) : AttendanceParseResult
}

fun interface FinalAttendanceClient {
    suspend fun fetchAttendance(student: String, password: String): FinalAttendanceSnapshot
}

interface AttendanceCacheStore {
    fun load(): FinalAttendanceSnapshot?
    fun save(snapshot: FinalAttendanceSnapshot)
    fun clear()
}

class InMemoryAttendanceCacheStore(
    private var cached: FinalAttendanceSnapshot? = null
) : AttendanceCacheStore {
    override fun load(): FinalAttendanceSnapshot? = cached
    override fun save(snapshot: FinalAttendanceSnapshot) { cached = snapshot }
    override fun clear() { cached = null }
}

class PrefsAttendanceCacheStore(private val prefs: AppPrefs) : AttendanceCacheStore {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun load(): FinalAttendanceSnapshot? {
        val raw = prefs.attendanceCacheJson
        if (raw.isBlank()) return null
        return runCatching { json.decodeFromString<FinalAttendanceSnapshot>(raw) }.getOrNull()
    }

    override fun save(snapshot: FinalAttendanceSnapshot) {
        prefs.attendanceCacheJson = json.encodeToString(FinalAttendanceSnapshot.serializer(), snapshot)
    }

    override fun clear() {
        prefs.attendanceCacheJson = ""
    }
}

/**
 * Pure JVM parser for Final SIS `std18/Default.aspx` upper `My Courses` attendance table
 * (`PnlDersler_grdDersler_DXMainTable`). Explicitly detects `AUTH_REQUIRED` responses
 * (including HTTP 200 Access Denied / reCAPTCHA shells) and ignores the lower per-date table.
 */
object FinalAttendanceParser {

    const val CODE_AUTH_REQUIRED = "final-attendance-auth"
    const val CODE_INVALID_FORMAT = "final-attendance-format"
    const val AUTH_REQUIRED_MESSAGE = "Требуется вход в веб-портал СИС для загрузки пропусков."

    fun authRequiredException(reason: String, httpCode: Int = 401): ApiException =
        ApiException(CODE_AUTH_REQUIRED, "$AUTH_REQUIRED_MESSAGE ($reason)", httpCode)

    private const val UPPER_TABLE_ID = "PnlDersler_grdDersler_DXMainTable"

    private val AUTH_REQUIRED_MARKERS = listOf(
        "access denied" to "Access Denied",
        "window.top.location.reload()" to "window.top.location.reload()",
        "google.com/recaptcha" to "google.com/recaptcha",
        "g-recaptcha" to "g-recaptcha",
        "mycaptcha" to "myCaptcha",
        "captchaid-inputel" to "captchaId-inputEl",
        "btn_edevletlogin" to "btn_eDevletLogin"
    )

    private val TABLE_MARKERS = listOf(
        "my courses",
        "course code",
        "absenteeism percentage",
        "absentiseeim percentage",
        "attendance status",
        "ders kodu",
        "devamsızlık",
        "devam durumu"
    )

    private val DATA_ROW_REGEX = Regex(
        """<tr\b[^>]*\bid\s*=\s*["']PnlDersler_grdDersler_DXDataRow\d+["'][^>]*>(.*?)</tr>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    private val TD_REGEX = Regex(
        """<td\b[^>]*>(.*?)</td>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
    private val HTML_ENTITY_REGEX = Regex("""&(?:#(\d+)|#[xX]([0-9a-fA-F]+)|([a-zA-Z]+));""")
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val COMBINING_MARKS_REGEX = Regex("""\p{Mn}+""")

    private val NAMED_ENTITIES = mapOf(
        "nbsp" to " ",
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
        "uuml" to "ü",
        "Uuml" to "Ü",
        "ouml" to "ö",
        "Ouml" to "Ö",
        "ccedil" to "ç",
        "Ccedil" to "Ç",
        "rsquo" to "’",
        "lsquo" to "‘",
        "ndash" to "–",
        "mdash" to "—"
    )

    fun normalizeCourseCode(code: String): String =
        code.trim().replace(WHITESPACE_REGEX, "").uppercase(Locale.ROOT)

    fun parse(
        html: String,
        httpCode: Int = 200,
        finalUrl: String? = null,
        updatedAt: Long = 0L,
        source: AttendanceSource = AttendanceSource.BASIC_AUTH
    ): AttendanceParseResult {
        if (httpCode == 401 || httpCode == 403) {
            return AttendanceParseResult.AuthRequired("HTTP $httpCode")
        }

        if (!finalUrl.isNullOrBlank() && !finalUrl.contains("/std18", ignoreCase = true)) {
            return AttendanceParseResult.AuthRequired("redirected to $finalUrl")
        }

        val lowered = html.lowercase(Locale.ROOT)
        for ((needle, label) in AUTH_REQUIRED_MARKERS) {
            if (lowered.contains(needle)) {
                return AttendanceParseResult.AuthRequired("matched $label")
            }
        }

        if (httpCode !in 200..299) {
            return AttendanceParseResult.InvalidFormat("HTTP $httpCode")
        }

        val hasMainTable = html.contains(UPPER_TABLE_ID, ignoreCase = true)
        val matchedTableMarkers = TABLE_MARKERS.count { lowered.contains(it) }
        if (!hasMainTable && matchedTableMarkers < 2) {
            return AttendanceParseResult.InvalidFormat("My Courses attendance table not found")
        }

        val items = ArrayList<CourseAttendance>()
        val seenCodes = HashSet<String>()
        for (rowMatch in DATA_ROW_REGEX.findAll(html)) {
            val rowHtml = rowMatch.groupValues[1]
            val cells = TD_REGEX.findAll(rowHtml)
                .map { cleanCellText(it.groupValues[1]) }
                .toList()
            if (cells.size < 10) continue

            val code = cells[4]
            val normalizedCode = normalizeCourseCode(code)
            if (normalizedCode.isEmpty() || !seenCodes.add(normalizedCode)) continue

            val percent = parsePercent(cells[8]) ?: continue
            val status = parseStatus(cells[9])
            items += CourseAttendance(
                courseCode = code,
                courseTitle = cells[5],
                absenteeismPercent = percent,
                status = status,
                year = cells[0],
                semester = GradeTermNormalizer.normalizeSemester(cells[1])
            )
        }

        return AttendanceParseResult.Success(
            FinalAttendanceSnapshot(
                items = items,
                updatedAt = updatedAt,
                source = source
            )
        )
    }

    private fun cleanCellText(rawHtml: String): String {
        val withoutTags = HTML_TAG_REGEX.replace(rawHtml, " ")
        val decoded = decodeHtmlEntities(withoutTags)
        return decoded
            .replace('\u00A0', ' ')
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    private fun decodeHtmlEntities(input: String): String {
        if (!input.contains('&')) return input
        return HTML_ENTITY_REGEX.replace(input) { match ->
            val dec = match.groupValues[1]
            val hex = match.groupValues[2]
            val named = match.groupValues[3]
            when {
                dec.isNotEmpty() -> codePointToString(dec.toIntOrNull(10)) ?: match.value
                hex.isNotEmpty() -> codePointToString(hex.toIntOrNull(16)) ?: match.value
                named.isNotEmpty() -> NAMED_ENTITIES[named] ?: match.value
                else -> match.value
            }
        }
    }

    private fun codePointToString(codePoint: Int?): String? {
        if (codePoint == null || !Character.isValidCodePoint(codePoint)) return null
        return String(Character.toChars(codePoint))
    }

    private fun parsePercent(raw: String): Int? {
        val cleaned = raw.replace("%", "").replace(',', '.').trim()
        val numeric = cleaned.toDoubleOrNull() ?: return null
        if (!numeric.isFinite()) return null
        return numeric.roundToInt().coerceIn(0, 100)
    }

    private fun parseStatus(raw: String): AttendanceStatus {
        val folded = foldKey(raw)
        return when (folded) {
            "devamli", "present" -> AttendanceStatus.PRESENT
            "devamsiz", "absent" -> AttendanceStatus.ABSENT
            else -> AttendanceStatus.UNKNOWN
        }
    }

    private fun foldKey(raw: String): String {
        val preFolded = buildString(raw.length) {
            for (ch in raw) {
                when (ch) {
                    'İ', 'I', 'ı', 'i' -> append('i')
                    else -> append(ch)
                }
            }
        }
        val decomposed = Normalizer.normalize(preFolded, Normalizer.Form.NFD)
        return COMBINING_MARKS_REGEX.replace(decomposed, "")
            .lowercase(Locale.ROOT)
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }
}
