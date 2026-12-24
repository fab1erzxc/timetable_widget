package com.makar1.timetable.data

import android.content.Context
import com.makar1.timetable.util.TimeUtils
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.util.UUID

data class ExamImportResult(
    val importedCount: Int,
    val exams: List<ExamEntry>
)

interface ExamSource {
    fun load(): List<ExamEntry>
}

interface ExamStore : ExamSource {
    fun add(entry: ExamEntry): List<ExamEntry>
    fun update(entry: ExamEntry): List<ExamEntry>
    fun delete(id: String): List<ExamEntry>
    fun importJson(rawJson: String): ExamImportResult
}

object EmptyExamSource : ExamSource {
    override fun load(): List<ExamEntry> = emptyList()
}

interface ExamFileStorage {
    fun readText(): String?
    fun writeText(content: String)
}

class InMemoryExamFileStorage(var text: String? = null) : ExamFileStorage {
    override fun readText(): String? = text
    override fun writeText(content: String) {
        text = content
    }
}

private class ContextExamFileStorage(context: Context) : ExamFileStorage {
    private val file = File(context.applicationContext.filesDir, FILE_NAME)

    override fun readText(): String? = if (file.exists()) file.readText() else null

    override fun writeText(content: String) {
        file.writeText(content)
    }

    private companion object {
        const val FILE_NAME = "exams.json"
    }
}

@Serializable
private data class ExamImportEnvelope(
    val exams: List<ExamEntry> = emptyList()
)

/**
 * Persists one-off [ExamEntry] items in `exams.json`, completely isolated from
 * `study_schedule.json` so study imports, resets, and Final timetable syncs never erase exams.
 */
class ExamRepository(
    private val storage: ExamFileStorage
) : ExamStore {

    constructor(context: Context) : this(
        storage = ContextExamFileStorage(context.applicationContext)
    )

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
        encodeDefaults = true
    }

    override fun load(): List<ExamEntry> {
        val raw = runCatching { storage.readText() }.getOrNull()?.trim().orEmpty()
        if (raw.isBlank()) return emptyList()
        val parsed = runCatching { parseListOrEnvelope(raw) }.getOrElse { return emptyList() }
        return sortExams(parsed.mapNotNull { runCatching { normalize(it, ExamEntry.SOURCE_MANUAL) }.getOrNull() })
    }

    override fun add(entry: ExamEntry): List<ExamEntry> {
        val normalized = normalize(entry, ExamEntry.SOURCE_MANUAL)
        val merged = mergeExams(load(), listOf(normalized))
        saveAll(merged)
        return merged
    }

    override fun update(entry: ExamEntry): List<ExamEntry> {
        val targetId = entry.id.trim()
        require(targetId.isNotBlank()) { "Экзамен не найден" }
        val existing = load().toMutableList()
        val index = existing.indexOfFirst { it.id == targetId }
        require(index >= 0) { "Экзамен не найден" }
        val fallbackSource = existing[index].source.ifBlank { ExamEntry.SOURCE_MANUAL }
        val normalized = normalize(entry.copy(id = targetId), fallbackSource)
        existing[index] = normalized
        val sorted = sortExams(existing)
        saveAll(sorted)
        return sorted
    }

    override fun delete(id: String): List<ExamEntry> {
        val updated = load().filterNot { it.id == id }
        saveAll(updated)
        return updated
    }

    override fun importJson(rawJson: String): ExamImportResult {
        val trimmed = rawJson.trim()
        require(trimmed.isNotBlank()) { "Пустой JSON файл" }
        val rawEntries = parseListOrEnvelope(trimmed)
        val incoming = rawEntries.map { normalize(it, ExamEntry.SOURCE_IMPORT) }
        val merged = mergeExams(load(), incoming)
        saveAll(merged)
        return ExamImportResult(importedCount = incoming.size, exams = merged)
    }

    private fun saveAll(exams: List<ExamEntry>) {
        storage.writeText(json.encodeToString(ListSerializer(ExamEntry.serializer()), exams))
    }

    private fun parseListOrEnvelope(raw: String): List<ExamEntry> =
        when (val element = json.parseToJsonElement(raw)) {
            is JsonArray -> json.decodeFromJsonElement(ListSerializer(ExamEntry.serializer()), element)
            is JsonObject -> {
                require("exams" in element) { "Ожидался массив или поле \"exams\"" }
                json.decodeFromJsonElement(ExamImportEnvelope.serializer(), element).exams
            }
            else -> throw IllegalArgumentException("Ожидался JSON-массив экзаменов")
        }

    private fun normalize(entry: ExamEntry, defaultSource: String): ExamEntry {
        val parsedDate = TimeUtils.parseDate(entry.date.trim())
            ?: throw IllegalArgumentException("Укажите дату в формате ГГГГ-ММ-ДД")
        val start = TimeUtils.normalizeHhmm(entry.start)
            ?: throw IllegalArgumentException("Укажите время начала в формате ЧЧ:ММ")
        val rawEnd = entry.end.trim()
        val end = if (rawEnd.isEmpty()) {
            start
        } else {
            TimeUtils.normalizeHhmm(rawEnd)
                ?: throw IllegalArgumentException("Укажите время окончания в формате ЧЧ:ММ")
        }
        require(end >= start) { "Время окончания не может быть раньше начала" }

        val code = entry.courseCode.trim()
        val title = entry.title.trim()
        require(code.isNotBlank() || title.isNotBlank()) { "Укажите предмет или код курса" }

        val id = entry.id.trim().ifBlank { "exam-${UUID.randomUUID()}" }
        val source = entry.source.trim().ifBlank { defaultSource }
        return ExamEntry(
            id = id,
            date = parsedDate.toString(),
            start = start,
            end = end,
            courseCode = code,
            title = title,
            room = entry.room.trim(),
            source = source
        )
    }

    private fun mergeExams(existing: List<ExamEntry>, incoming: List<ExamEntry>): List<ExamEntry> {
        val result = existing.toMutableList()
        for (item in incoming) {
            val byId = result.indexOfFirst { it.id == item.id }
            if (byId >= 0) {
                result[byId] = item
                continue
            }
            val key = naturalKey(item)
            val byKey = result.indexOfFirst { naturalKey(it) == key }
            if (byKey >= 0) {
                // Keep stable ID when updating an existing exam with the same natural key.
                result[byKey] = item.copy(id = result[byKey].id)
            } else {
                result += item
            }
        }
        return sortExams(result)
    }

    private fun naturalKey(entry: ExamEntry): List<String> = listOf(
        entry.date,
        entry.start,
        entry.courseCode.uppercase(),
        entry.title.lowercase()
    )

    private fun sortExams(exams: List<ExamEntry>): List<ExamEntry> =
        exams.sortedWith(compareBy({ it.date }, { it.start }, { it.courseCode }, { it.title }))
}
