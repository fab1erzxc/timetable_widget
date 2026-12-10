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
        return runCatching { json.decodeFromString<FinalGradesSnapshot>(raw) }.getOrNull()
    }

    override fun save(snapshot: FinalGradesSnapshot) {
        prefs.gradesCacheJson = json.encodeToString(FinalGradesSnapshot.serializer(), snapshot)
    }

    override fun clear() {
        prefs.gradesCacheJson = ""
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

    fun parseGradeItem(raw: String?): GradeItem? {
        val text = sanitizeJsonText(raw).trim()
        if (text.isBlank()) return null

        val parts = text.split("<br/>", limit = 2)
        val name = parts[0].trim()
        if (name.isBlank()) return null

        val score = parts.getOrNull(1)
            ?.let { sanitizeJsonText(it).trim() }
            ?.takeIf { it.isNotBlank() }
        return GradeItem(name = name, score = score)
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
                semester = obj.stringOrNull("OgretimDonemiAdi").orEmpty(),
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
