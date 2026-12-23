package com.makar1.timetable.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.text.Normalizer
import java.util.Locale

@Serializable
data class GradeItem(
    val name: String,
    val score: String?
)

@Serializable
data class CourseGrades(
    val id: Long,
    val code: String,
    val title: String,
    val year: String = "",
    val semester: String = "",
    val items: List<GradeItem> = emptyList(),
    val letterGrade: String? = null
)

@Serializable
data class FinalGradesSnapshot(
    val studentName: String = "",
    val gano: String? = null,
    val ganoEcts: String? = null,
    val semesterLabel: String = "",
    val courses: List<CourseGrades> = emptyList(),
    val updatedAt: Long = 0L
)

fun interface FinalGradesClient {
    suspend fun fetchGrades(student: String, password: String): FinalGradesSnapshot
}

interface GradesCacheStore {
    fun load(): FinalGradesSnapshot?
    fun save(snapshot: FinalGradesSnapshot)
    fun clear()
}

class InMemoryGradesCacheStore(
    private var cached: FinalGradesSnapshot? = null
) : GradesCacheStore {
    override fun load(): FinalGradesSnapshot? = cached
    override fun save(snapshot: FinalGradesSnapshot) { cached = snapshot }
    override fun clear() { cached = null }
}

class PrefsGradesCacheStore(private val prefs: AppPrefs) : GradesCacheStore {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun load(): FinalGradesSnapshot? {
        val raw = prefs.gradesCacheJson
        if (raw.isBlank()) return null
        return runCatching { json.decodeFromString<FinalGradesSnapshot>(raw) }
            .getOrNull()
            ?.let(FinalGradesParser::normalizeSnapshot)
    }

    override fun save(snapshot: FinalGradesSnapshot) {
        prefs.gradesCacheJson = json.encodeToString(FinalGradesSnapshot.serializer(), snapshot)
    }

    override fun clear() {
        prefs.gradesCacheJson = ""
    }
}

/**
 * Deterministic normalizer mapping Final SIS Turkish/English academic terms
 * (semesters and grade component names) into a single English vocabulary.
 */
object GradeTermNormalizer {

    private val WHITESPACE_REGEX = Regex("\\s+")
    private val COMBINING_MARKS_REGEX = Regex("\\p{Mn}+")
    private val NUMBERED_SUFFIX_REGEX = Regex("""^(.+?)(?:[\s\-_]+(\d+)|(\d+))$""")
    private val OPTIONAL_MIDTERM_REGEX = Regex("""^Midterm ([2-9]|10)$""")

    private val SEMESTER_MAP = mapOf(
        "guz" to "Fall",
        "guz donemi" to "Fall",
        "fall" to "Fall",
        "bahar" to "Spring",
        "bahar donemi" to "Spring",
        "spring" to "Spring",
        "yaz" to "Summer",
        "yaz okulu" to "Summer",
        "yaz donemi" to "Summer",
        "summer" to "Summer",
        "summer school" to "Summer"
    )

    private val COMPONENT_MAP = mapOf(
        "vize" to "Midterm",
        "ara sinav" to "Midterm",
        "arasinav" to "Midterm",
        "midterm" to "Midterm",
        "proje" to "Project",
        "project" to "Project",
        "butunleme" to "Resit",
        "butunleme sinavi" to "Resit",
        "resit" to "Resit",
        "ek sinav" to "Extra Exam",
        "eksinav" to "Extra Exam",
        "extra exam" to "Extra Exam",
        "extraexam" to "Extra Exam",
        "kisa sinav" to "Quiz",
        "kisasinav" to "Quiz",
        "quiz" to "Quiz",
        "odev" to "Assignment",
        "assignment" to "Assignment",
        "devam" to "Attendance",
        "katilim" to "Attendance",
        "derse katilim" to "Attendance",
        "attendance" to "Attendance",
        "uygulama" to "Lab",
        "laboratuvar" to "Lab",
        "lab" to "Lab",
        "final" to "Final",
        "final sinavi" to "Final",
        "yariyil sonu" to "Final"
    )

    fun normalizeSemester(raw: String): String {
        val cleaned = raw.trim().replace(WHITESPACE_REGEX, " ")
        if (cleaned.isEmpty()) return ""
        return SEMESTER_MAP[foldKey(cleaned)] ?: cleaned
    }

    fun normalizeSemesterLabel(label: String): String {
        val cleaned = label.trim()
        if (cleaned.isEmpty()) return ""
        return cleaned.split("·").joinToString(" · ") { part ->
            normalizeSemester(part)
        }
    }

    fun normalizeComponentName(raw: String): String {
        val cleaned = raw.trim().replace(WHITESPACE_REGEX, " ")
        if (cleaned.isEmpty()) return ""

        val folded = foldKey(cleaned).trimEnd('.')
        COMPONENT_MAP[folded]?.let { return it }

        val match = NUMBERED_SUFFIX_REGEX.matchEntire(folded)
        if (match != null) {
            val base = match.groupValues[1].trim().trimEnd('.')
            val number = match.groupValues[2].ifEmpty { match.groupValues[3] }
            COMPONENT_MAP[base]?.let { canonical ->
                return "$canonical $number"
            }
        }
        return cleaned
    }

    fun canonicalComponentKey(raw: String): String =
        foldKey(normalizeComponentName(raw))

    fun isBrokenSlotName(rawName: String): Boolean =
        rawName.none { it.isLetter() }

    fun isOptionalTemplateComponent(normalizedName: String): Boolean =
        OPTIONAL_MIDTERM_REGEX.matches(normalizedName) ||
            normalizedName == "Resit" ||
            normalizedName.startsWith("Resit ") ||
            normalizedName == "Extra Exam" ||
            normalizedName.startsWith("Extra Exam ")

    fun hasActiveScore(score: String?): Boolean {
        val trimmed = score?.trim() ?: return false
        if (trimmed.isEmpty() || trimmed == "-" || trimmed == "—") return false
        val numeric = trimmed.replace(',', '.').toDoubleOrNull()
        if (numeric != null) return numeric.isFinite() && numeric > 0.0
        return true
    }

    fun shouldHideItem(rawName: String, score: String?): Boolean {
        if (isBrokenSlotName(rawName)) return true
        val normalized = normalizeComponentName(rawName)
        return isOptionalTemplateComponent(normalized) && !hasActiveScore(score)
    }

    internal fun foldKey(raw: String): String {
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

object FinalGradesParser {

    const val CODE_PAYMENT_REQUIRED = "final-payment"
    const val PAYMENT_REQUIRED_MESSAGE =
        "Доступ к оценкам закрыт: есть задолженность по оплате обучения. Обратитесь в бухгалтерию Final."

    fun paymentRequiredException(httpCode: Int = 402): ApiException =
        ApiException(CODE_PAYMENT_REQUIRED, PAYMENT_REQUIRED_MESSAGE, httpCode)

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val GRADE_FIELD_KEYS = buildList {
        for (i in 1..10) add("Vize${i}Adi")
        add("FinalAdi")
        add("ButunlemeAdi")
        add("EkSinavAdi")
    }

    private val BR_SPLIT_REGEX = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)

    fun parseGradeItem(raw: String?): GradeItem? {
        val text = sanitizeJsonText(raw).trim()
        if (text.isBlank()) return null

        val parts = text.split(BR_SPLIT_REGEX, limit = 2)
        val rawName = parts[0].trim()
        if (rawName.isBlank() || GradeTermNormalizer.isBrokenSlotName(rawName)) return null

        val name = GradeTermNormalizer.normalizeComponentName(rawName)
        val score = parts.getOrNull(1)
            ?.let { sanitizeJsonText(it).trim() }
            ?.takeIf { it.isNotBlank() }
        if (GradeTermNormalizer.isOptionalTemplateComponent(name) && !GradeTermNormalizer.hasActiveScore(score)) {
            return null
        }
        return GradeItem(name = name, score = score)
    }

    fun normalizeSnapshot(snapshot: FinalGradesSnapshot): FinalGradesSnapshot {
        val normalizedCourses = snapshot.courses.map { course ->
            val normalizedItems = course.items.mapNotNull { item ->
                val rawName = item.name.trim()
                if (rawName.isBlank() || GradeTermNormalizer.shouldHideItem(rawName, item.score)) {
                    null
                } else {
                    item.copy(
                        name = GradeTermNormalizer.normalizeComponentName(rawName),
                        score = item.score?.trim()?.takeIf { it.isNotBlank() }
                    )
                }
            }
            course.copy(
                semester = GradeTermNormalizer.normalizeSemester(course.semester),
                items = normalizedItems
            )
        }
        return snapshot.copy(
            semesterLabel = GradeTermNormalizer.normalizeSemesterLabel(snapshot.semesterLabel),
            courses = normalizedCourses
        )
    }

    fun parseSnapshot(studentJson: String, coursesJson: String, updatedAt: Long = 0L): FinalGradesSnapshot {
        val studentRoot = json.parseToJsonElement(studentJson).jsonObject
        if (studentRoot.booleanOrNull("success") == false) {
            val msg = studentRoot.stringOrNull("message").orEmpty().ifBlank { "не удалось войти в СИС" }
            throw ApiException("final-login", "Вход: $msg", 400)
        }
        val studentData = (studentRoot["data"] as? JsonObject)
            ?: throw ApiException("final-login", "Вход: пустой ответ СИС", 400)

        val coursesRoot = json.parseToJsonElement(coursesJson).jsonObject
        if (coursesRoot.booleanOrNull("success") == false) {
            val msg = coursesRoot.stringOrNull("message").orEmpty()
            if (isPaymentMessage(msg)) {
                throw paymentRequiredException(402)
            }
            throw ApiException("final-grades", msg.ifBlank { "Не удалось загрузить оценки" }, 400)
        }

        val dataArray = coursesRoot["data"] as? JsonArray ?: JsonArray(emptyList())
        val courses = parseCourses(dataArray)
        val semesterLabel = courses.firstNotNullOfOrNull { course ->
            listOf(course.year, course.semester)
                .filter { it.isNotBlank() }
                .takeIf { it.isNotEmpty() }
                ?.joinToString(" · ")
        }.orEmpty()

        return FinalGradesSnapshot(
            studentName = studentData.stringOrNull("AdiSoyadi").orEmpty(),
            gano = studentData.gpaOrNull("OgrenciGano"),
            ganoEcts = studentData.gpaOrNull("OgrenciGanoAkts"),
            semesterLabel = semesterLabel,
            courses = courses,
            updatedAt = updatedAt
        )
    }

    internal fun isPaymentMessage(message: String?): Boolean =
        message?.contains("öğretim ücret", ignoreCase = true) == true

    private fun parseCourses(array: JsonArray): List<CourseGrades> {
        val seenIds = HashSet<Long>()
        val result = ArrayList<CourseGrades>(array.size)
        for (element in array) {
            val obj = element as? JsonObject ?: continue
            val id = obj.longOrNull("Id") ?: continue
            if (!seenIds.add(id)) continue

            val items = GRADE_FIELD_KEYS.mapNotNull { key ->
                parseGradeItem(obj.stringOrNull(key))
            }
            result += CourseGrades(
                id = id,
                code = obj.stringOrNull("DersKodu").orEmpty(),
                title = obj.stringOrNull("DersAdi").orEmpty(),
                year = obj.stringOrNull("OgretimYiliAdi").orEmpty(),
                semester = GradeTermNormalizer.normalizeSemester(obj.stringOrNull("OgretimDonemiAdi").orEmpty()),
                items = items,
                letterGrade = obj.stringOrNull("HarfNotKarsilik")
            )
        }
        return result
    }

    private fun JsonObject.primitive(key: String): JsonPrimitive? =
        this[key] as? JsonPrimitive

    private fun JsonObject.stringOrNull(key: String): String? {
        val p = primitive(key) ?: return null
        if (!p.isString && p.content == "null") return null
        return sanitizeJsonText(p.content).trim().takeIf { it.isNotBlank() }
    }

    private fun JsonObject.booleanOrNull(key: String): Boolean? =
        primitive(key)?.booleanOrNull

    private fun JsonObject.longOrNull(key: String): Long? =
        primitive(key)?.longOrNull

    private fun JsonObject.gpaOrNull(key: String): String? {
        val p = primitive(key) ?: return null
        val numeric = p.doubleOrNull ?: stringOrNull(key)?.replace(',', '.')?.toDoubleOrNull()
        if (numeric != null && numeric.isFinite()) {
            return String.format(Locale.US, "%.2f", numeric)
        }
        return stringOrNull(key)
    }
}
