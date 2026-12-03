package com.makar1.timetable.data

import kotlinx.serialization.json.Json
import java.io.File

/**
 * Reads the static semester schedule from a JSON file in the app's private storage.
 * The file is seeded from assets on first launch and can be replaced by the user.
 */
class StudyScheduleRepository(private val context: android.content.Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val file: File
        get() = File(context.filesDir, "study_schedule.json")

    fun ensureSeeded() {
        if (!file.exists()) {
            runCatching {
                context.assets.open("study_schedule.json").use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                }
            }
        }
    }

    fun rawJson(): String {
        ensureSeeded()
        return runCatching { file.readText() }.getOrElse { "" }
    }

    fun load(): StudySchedule {
        ensureSeeded()
        val text = runCatching { file.readText() }.getOrElse { return StudySchedule() }
        return runCatching { json.decodeFromString<StudySchedule>(text) }
            .getOrElse { StudySchedule() }
    }

    /** Validates and saves a user-supplied JSON document. */
    fun save(text: String): StudySchedule {
        val parsed = json.decodeFromString<StudySchedule>(text)
        file.writeText(json.encodeToString(StudySchedule.serializer(), parsed))
        return parsed
    }

    /** Saves an already parsed schedule (e.g. imported from Final SIS). */
    fun save(schedule: StudySchedule): StudySchedule {
        file.writeText(json.encodeToString(StudySchedule.serializer(), schedule))
        return schedule
    }

    fun resetToSample() {
        context.assets.open("study_schedule.json").use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
    }
}
