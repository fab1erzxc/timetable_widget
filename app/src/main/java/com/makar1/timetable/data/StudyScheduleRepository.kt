package com.makar1.timetable.data

import android.content.Context
import com.makar1.timetable.util.TimeUtils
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

    fun cancelLessonOnDate(date: LocalDate, lesson: StudyLesson): StudySchedule =
        save(StudyScheduleMutations.cancelLessonOnDate(load(), date, lesson))

    fun overrideLessonOnDate(
        date: LocalDate,
        originalLesson: StudyLesson,
        newStart: String,
        newEnd: String,
        newRoom: String
    ): StudySchedule =
        save(
            StudyScheduleMutations.overrideLessonOnDate(
                schedule = load(),
                date = date,
                originalLesson = originalLesson,
                newStart = newStart,
                newEnd = newEnd,
                newRoom = newRoom
            )
        )

    fun toggleHoliday(date: LocalDate): StudySchedule =
        save(StudyScheduleMutations.toggleHoliday(load(), date))

    fun clearExceptionOnDate(date: LocalDate, lesson: StudyLesson): StudySchedule =
        save(StudyScheduleMutations.clearExceptionOnDate(load(), date, lesson))
}

internal object StudyScheduleMutations {

    fun cancelLessonOnDate(
        schedule: StudySchedule,
        date: LocalDate,
        lesson: StudyLesson
    ): StudySchedule {
        val dateKey = date.toString()
        val start = normalizeHhmm(lesson.start)
        val end = normalizeHhmm(lesson.end).ifBlank { start }
        val hadActiveExceptionAtStart = schedule.exceptions.any {
            it.date == dateKey && !it.canceled && normalizeHhmm(it.start) == start
        }
        val hasRegularAtStart = hasRegularLessonAt(schedule, date, start)

        val remaining = schedule.exceptions.filterNot {
            it.date == dateKey && normalizeHhmm(it.start) == start
        }.toMutableList()

        // If a regular lesson exists at this slot (or it wasn't a moved active exception),
        // record a canceled exception so regular generation skips this slot.
        if (hasRegularAtStart || !hadActiveExceptionAtStart) {
            remaining += StudyException(
                date = dateKey,
                start = start,
                end = end,
                title = lesson.title.trim(),
                room = lesson.room.trim(),
                teacher = lesson.teacher.trim(),
                canceled = true
            )
        }
        return schedule.copy(exceptions = remaining)
    }

    fun overrideLessonOnDate(
        schedule: StudySchedule,
        date: LocalDate,
        originalLesson: StudyLesson,
        newStart: String,
        newEnd: String,
        newRoom: String
    ): StudySchedule {
        val dateKey = date.toString()
        val origStart = normalizeHhmm(originalLesson.start)
        val origEnd = normalizeHhmm(originalLesson.end).ifBlank { origStart }
        val targetStart = normalizeHhmm(newStart)
        val targetEnd = normalizeHhmm(newEnd).ifBlank { targetStart }

        val hadActiveAtOrig = schedule.exceptions.any {
            it.date == dateKey && !it.canceled && normalizeHhmm(it.start) == origStart
        }
        val hasRegularAtOrig = hasRegularLessonAt(schedule, date, origStart)

        val remaining = schedule.exceptions.filterNot { ex ->
            ex.date == dateKey && !ex.canceled && (
                normalizeHhmm(ex.start) == origStart || normalizeHhmm(ex.start) == targetStart
            )
        }.toMutableList()

        val needsCancelForOrig = hasRegularAtOrig || !hadActiveAtOrig
        if (needsCancelForOrig) {
            val alreadyCanceledOrig = remaining.any {
                it.date == dateKey && it.canceled && normalizeHhmm(it.start) == origStart
            }
            if (!alreadyCanceledOrig) {
                remaining += StudyException(
                    date = dateKey,
                    start = origStart,
                    end = origEnd,
                    title = originalLesson.title.trim(),
                    room = originalLesson.room.trim(),
                    teacher = originalLesson.teacher.trim(),
                    canceled = true
                )
            }
        }

        remaining += StudyException(
            date = dateKey,
            start = targetStart,
            end = targetEnd,
            title = originalLesson.title.trim(),
            room = newRoom.trim(),
            teacher = originalLesson.teacher.trim(),
            canceled = false
        )
        return schedule.copy(exceptions = remaining)
    }

    fun toggleHoliday(schedule: StudySchedule, date: LocalDate): StudySchedule {
        val dateKey = date.toString()
        val updated = if (schedule.holidays.contains(dateKey)) {
            schedule.holidays.filterNot { it == dateKey }
        } else {
            (schedule.holidays + dateKey).distinct().sorted()
        }
        return schedule.copy(holidays = updated)
    }

    fun clearExceptionOnDate(
        schedule: StudySchedule,
        date: LocalDate,
        lesson: StudyLesson
    ): StudySchedule {
        val dateKey = date.toString()
        val start = normalizeHhmm(lesson.start)
        val normalizedTitle = lesson.title.trim().lowercase()
        val hasActiveAtStart = schedule.exceptions.any {
            it.date == dateKey && !it.canceled && normalizeHhmm(it.start) == start
        }
        val isMovedActiveOverride = hasActiveAtStart && !hasRegularLessonAt(schedule, date, start)
        val activeStartsOnDate = schedule.exceptions
            .asSequence()
            .filter { it.date == dateKey && !it.canceled && it.start.isNotBlank() }
            .map { normalizeHhmm(it.start) }
            .toSet()

        var removedCompanionCancel = false
        val remaining = schedule.exceptions.filterNot { ex ->
            if (ex.date != dateKey) return@filterNot false
            val exStart = normalizeHhmm(ex.start)
            if (exStart == start) return@filterNot true
            if (isMovedActiveOverride &&
                !removedCompanionCancel &&
                ex.canceled &&
                exStart !in activeStartsOnDate &&
                normalizedTitle.isNotBlank() &&
                ex.title.trim().lowercase() == normalizedTitle
            ) {
                removedCompanionCancel = true
                return@filterNot true
            }
            false
        }
        return schedule.copy(exceptions = remaining)
    }

    internal fun regularLessonStartsOnDate(
        schedule: StudySchedule,
        date: LocalDate
    ): Set<String> {
        val anchor = TimeUtils.parseDate(schedule.anchor())
            ?: TimeUtils.parseDate(schedule.semesterStart)
            ?: date
        val week = TimeUtils.weekNumber(anchor, date)
        val parity = if (week % 2 == 1) "odd" else "even"
        return schedule.lessons
            .asSequence()
            .filter { lesson ->
                lesson.weekday == date.dayOfWeek.value &&
                    if (lesson.weeks.isNotEmpty()) {
                        lesson.weeks.contains(week)
                    } else {
                        lesson.parity.equals("all", true) || lesson.parity.equals(parity, true)
                    }
            }
            .map { normalizeHhmm(it.start) }
            .filter { it.isNotBlank() }
            .toSet()
    }

    private fun hasRegularLessonAt(
        schedule: StudySchedule,
        date: LocalDate,
        normalizedStart: String
    ): Boolean = normalizedStart in regularLessonStartsOnDate(schedule, date)

    private fun normalizeHhmm(raw: String): String =
        TimeUtils.normalizeHhmm(raw) ?: raw.trim().take(5)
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

    override fun cancelLessonOnDate(date: LocalDate, lesson: StudyLesson): StudySchedule =
        synchronized(this) { super.cancelLessonOnDate(date, lesson) }

    override fun overrideLessonOnDate(
        date: LocalDate,
        originalLesson: StudyLesson,
        newStart: String,
        newEnd: String,
        newRoom: String
    ): StudySchedule =
        synchronized(this) { super.overrideLessonOnDate(date, originalLesson, newStart, newEnd, newRoom) }

    override fun toggleHoliday(date: LocalDate): StudySchedule =
        synchronized(this) { super.toggleHoliday(date) }

    override fun clearExceptionOnDate(date: LocalDate, lesson: StudyLesson): StudySchedule =
        synchronized(this) { super.clearExceptionOnDate(date, lesson) }

    override suspend fun syncFromFinal(
        student: String,
        password: String,
        semesterStart: LocalDate,
        semesterEnd: LocalDate
    ): FinalSyncResult {
        val schedule = finalFetcher(student, password)
        if (schedule.slots.isEmpty()) return FinalSyncResult.Empty
        val imported = FinalScheduleConverter.toStudySchedule(schedule, semesterStart, semesterEnd)
        val merged = synchronized(this) {
            val existing = load()
            val preserved = mergeLocalOverridesForSemester(
                imported = imported,
                existing = existing,
                semesterStart = semesterStart,
                semesterEnd = semesterEnd
            )
            save(preserved)
        }
        return FinalSyncResult.Imported(schedule.student, merged)
    }

    private fun mergeLocalOverridesForSemester(
        imported: StudySchedule,
        existing: StudySchedule,
        semesterStart: LocalDate,
        semesterEnd: LocalDate
    ): StudySchedule {
        fun inRange(dateStr: String): LocalDate? {
            val parsed = TimeUtils.parseDate(dateStr) ?: return null
            return if (!parsed.isBefore(semesterStart) && !parsed.isAfter(semesterEnd)) parsed else null
        }

        val mergedExceptions = (imported.exceptions + existing.exceptions)
            .mapNotNull { ex ->
                val date = inRange(ex.date) ?: return@mapNotNull null
                val normalizedStart = if (ex.start.isBlank()) "" else {
                    TimeUtils.normalizeHhmm(ex.start) ?: ex.start.trim().take(5)
                }
                val normalizedEnd = if (ex.end.isBlank()) "" else {
                    TimeUtils.normalizeHhmm(ex.end) ?: ex.end.trim().take(5)
                }
                ex.copy(
                    date = date.toString(),
                    start = normalizedStart,
                    end = normalizedEnd
                )
            }
            .distinctBy { Triple(it.date, it.start, it.canceled) }

        val mergedHolidays = (imported.holidays + existing.holidays)
            .mapNotNull { inRange(it)?.toString() }
            .distinct()
            .sorted()

        return imported.copy(
            exceptions = mergedExceptions,
            holidays = mergedHolidays
        )
    }
}
