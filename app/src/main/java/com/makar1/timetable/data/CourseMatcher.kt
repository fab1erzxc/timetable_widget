package com.makar1.timetable.data

import java.util.Locale

/**
 * Unified pure course matcher bridging [ScheduleEvent] study lessons/exams with
 * Final SIS [CourseAttendance] and [CourseGrades].
 *
 * Matches primarily by normalized course code (uppercase without whitespace, supporting both
 * `"COMP101 Intro"` and bare `"COMP101"` / `"comp 101"` titles), falling back to an exact
 * case- and whitespace-folded title match only when the event title has no course code prefix.
 */
object CourseMatcher {

    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val LEADING_CODE_REGEX = Regex("""^([A-Za-z]{2,6}\s?\d{3,4}[A-Za-z]?)(?:$|[\s:\-·–—]+.*$)""")

    fun normalizeCode(rawCode: String?): String? {
        val cleaned = rawCode
            ?.trim()
            ?.replace(WHITESPACE_REGEX, "")
            ?.uppercase(Locale.ROOT)
            ?: return null
        return cleaned.ifEmpty { null }
    }

    fun normalizeTitle(rawTitle: String?): String? {
        val cleaned = rawTitle
            ?.trim()
            ?.replace(WHITESPACE_REGEX, " ")
            ?.lowercase(Locale.ROOT)
            ?: return null
        return cleaned.ifEmpty { null }
    }

    fun extractNormalizedCode(eventTitle: String): String? {
        val trimmed = eventTitle.trim()
        if (trimmed.isEmpty()) return null
        val match = LEADING_CODE_REGEX.matchEntire(trimmed) ?: return null
        return normalizeCode(match.groupValues[1])
    }

    fun indexAttendance(items: Collection<CourseAttendance>): Map<String, CourseAttendance> {
        if (items.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, CourseAttendance>(items.size)
        for (item in items) {
            val key = normalizeCode(item.courseCode)
                ?: normalizeTitle(item.courseTitle)
                ?: continue
            result.putIfAbsent(key, item)
        }
        return result
    }

    fun matchAttendance(
        event: ScheduleEvent,
        attendanceByCourse: Map<String, CourseAttendance>
    ): CourseAttendance? {
        if (!event.isStudy || attendanceByCourse.isEmpty()) return null
        val code = extractNormalizedCode(event.title)
        if (code != null) {
            attendanceByCourse[code]?.let { return it }
            return attendanceByCourse.values.firstOrNull { normalizeCode(it.courseCode) == code }
        }
        val normalizedTitle = normalizeTitle(event.title) ?: return null
        return attendanceByCourse.values.firstOrNull { normalizeTitle(it.courseTitle) == normalizedTitle }
    }

    fun matchAttendance(
        event: ScheduleEvent,
        attendanceItems: Collection<CourseAttendance>
    ): CourseAttendance? {
        if (!event.isStudy || attendanceItems.isEmpty()) return null
        val code = extractNormalizedCode(event.title)
        if (code != null) {
            return attendanceItems.firstOrNull { normalizeCode(it.courseCode) == code }
        }
        val normalizedTitle = normalizeTitle(event.title) ?: return null
        return attendanceItems.firstOrNull { normalizeTitle(it.courseTitle) == normalizedTitle }
    }

    fun matchGradeCourse(
        event: ScheduleEvent,
        courses: Collection<CourseGrades>
    ): CourseGrades? {
        if (!event.isStudy || courses.isEmpty()) return null
        val code = extractNormalizedCode(event.title)
        if (code != null) {
            return courses.firstOrNull { normalizeCode(it.code) == code }
        }
        val normalizedTitle = normalizeTitle(event.title) ?: return null
        return courses.firstOrNull { normalizeTitle(it.title) == normalizedTitle }
    }
}
