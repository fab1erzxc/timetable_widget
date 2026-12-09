package com.makar1.timetable.data

import android.content.Context
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate

sealed interface FinalSyncResult {
    data object Empty : FinalSyncResult
    data class Imported(val student: FinalStudent, val schedule: StudySchedule) : FinalSyncResult
}

interface StudySource {
    fun ensureSeeded()
    fun rawJson(): String
    fun load(): StudySchedule
    fun save(text: String): StudySchedule
    fun save(schedule: StudySchedule): StudySchedule
    fun resetToSample()
    suspend fun syncFromFinal(
        student: String,
        password: String,
        semesterStart: LocalDate,
        semesterEnd: LocalDate
    ): FinalSyncResult
}

interface StudyFileStorage {
    fun readText(): String
    fun writeText(content: String)
    fun seedFromAsset()
    fun resetFromAsset()
}

private class ContextStudyFileStorage(private val context: Context) : StudyFileStorage {

    private val file: File
        get() = File(context.filesDir, "study_schedule.json")

    override fun readText(): String = file.readText()

    override fun writeText(content: String) {
        file.writeText(content)
    }

    override fun seedFromAsset() {
        if (!file.exists()) {
            runCatching { copyAsset() }
        }
    }

    override fun resetFromAsset() {
        copyAsset()
    }

    private fun copyAsset() {
        context.assets.open("study_schedule.json").use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
    }
}

/**
 * Reads the static semester schedule from local JSON storage and imports updates from Final SIS.
 * The file is seeded from assets on first launch and can be replaced by the user.
 */
class StudyScheduleRepository(
    private val storage: StudyFileStorage,
    private val finalFetcher: suspend (student: String, password: String) -> FinalSchedule = { student, password ->
        FinalApi().fetch(student, password)
    }
) : StudySource {

    constructor(context: Context) : this(
        storage = ContextStudyFileStorage(context.applicationContext)
    )

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
        encodeDefaults = true
    }

    override fun ensureSeeded() {
        storage.seedFromAsset()
    }

    override fun rawJson(): String {
        ensureSeeded()
        return runCatching { storage.readText() }.getOrElse { "" }
    }

    override fun load(): StudySchedule {
        ensureSeeded()
        val text = runCatching { storage.readText() }.getOrElse { return StudySchedule() }
        return runCatching { json.decodeFromString<StudySchedule>(text) }
            .getOrElse { StudySchedule() }
    }

    /** Validates and saves a user-supplied JSON document. */
    override fun save(text: String): StudySchedule {
        val parsed = json.decodeFromString<StudySchedule>(text)
        storage.writeText(json.encodeToString(StudySchedule.serializer(), parsed))
        return parsed
    }

    /** Saves an already parsed schedule (e.g. imported from Final SIS). */
    override fun save(schedule: StudySchedule): StudySchedule {
        storage.writeText(json.encodeToString(StudySchedule.serializer(), schedule))
        return schedule
    }

    override fun resetToSample() {
        storage.resetFromAsset()
    }

    override suspend fun syncFromFinal(
        student: String,
        password: String,
        semesterStart: LocalDate,
        semesterEnd: LocalDate
    ): FinalSyncResult {
        val schedule = finalFetcher(student, password)
        if (schedule.slots.isEmpty()) return FinalSyncResult.Empty
        val study = FinalScheduleConverter.toStudySchedule(schedule, semesterStart, semesterEnd)
        save(study)
        return FinalSyncResult.Imported(schedule.student, study)
    }
}
