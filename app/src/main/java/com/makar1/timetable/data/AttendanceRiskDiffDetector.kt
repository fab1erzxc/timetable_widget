package com.makar1.timetable.data

data class AttendanceRiskChange(
    val courseCode: String,
    val courseTitle: String,
    val previousPercent: Int?,
    val newPercent: Int,
    val previousRisk: AttendanceRisk,
    val newRisk: AttendanceRisk,
    val previousStatus: AttendanceStatus?,
    val newStatus: AttendanceStatus
)

/**
 * Compares two [FinalAttendanceSnapshot]s and emits changes only when a course
 * deteriorates into a higher [AttendanceRisk] tier (`NORMAL -> WARNING/ALERT`,
 * `WARNING -> ALERT`) or transitions into [AttendanceStatus.ABSENT].
 * Percentage growth within the same risk tier and improvements are silent.
 */
object AttendanceRiskDiffDetector {

    fun diff(
        previous: FinalAttendanceSnapshot,
        current: FinalAttendanceSnapshot
    ): List<AttendanceRiskChange> {
        val previousByCode = previous.items.associateBy {
            FinalAttendanceParser.normalizeCourseCode(it.courseCode)
        }
        val changes = ArrayList<AttendanceRiskChange>()

        for (item in current.items) {
            val normalizedCode = FinalAttendanceParser.normalizeCourseCode(item.courseCode)
            if (normalizedCode.isEmpty()) continue

            val prevItem = previousByCode[normalizedCode]
            val prevRisk = prevItem?.riskLevel() ?: AttendanceRisk.NORMAL
            val newRisk = item.riskLevel()
            val prevStatus = prevItem?.status

            val riskWorsened = riskRank(newRisk) > riskRank(prevRisk)
            val becameAbsent = prevStatus != AttendanceStatus.ABSENT && item.status == AttendanceStatus.ABSENT
            if (riskWorsened || becameAbsent) {
                changes += AttendanceRiskChange(
                    courseCode = item.courseCode,
                    courseTitle = item.courseTitle,
                    previousPercent = prevItem?.absenteeismPercent,
                    newPercent = item.absenteeismPercent,
                    previousRisk = prevRisk,
                    newRisk = newRisk,
                    previousStatus = prevStatus,
                    newStatus = item.status
                )
            }
        }

        return changes
    }

    private fun riskRank(risk: AttendanceRisk): Int = when (risk) {
        AttendanceRisk.NORMAL -> 0
        AttendanceRisk.WARNING -> 1
        AttendanceRisk.ALERT -> 2
    }
}
