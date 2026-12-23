package com.makar1.timetable.data

data class GradeChange(
    val courseId: Long,
    val courseCode: String,
    val courseTitle: String,
    val label: String,
    val newScore: String,
    val previousScore: String? = null
)

/**
 * Compares two [FinalGradesSnapshot]s and emits changes when a non-empty score
 * (including "0") is added or updated, or when `HarfNotKarsilik` appears or changes.
 */
object GradeDiffDetector {

    const val LETTER_GRADE_LABEL = "Итоговая оценка"

    fun diff(previous: FinalGradesSnapshot, current: FinalGradesSnapshot): List<GradeChange> {
        val previousByCourseId = previous.courses.associateBy { it.id }
        val changes = ArrayList<GradeChange>()

        for (course in current.courses) {
            val prevCourse = previousByCourseId[course.id]
            val prevItemsByKey = keyItems(prevCourse?.items.orEmpty())
                .associate { (key, item) -> key to item.score }

            for ((key, item) in keyItems(course.items)) {
                val newScore = item.score?.trim()?.takeIf { it.isNotBlank() } ?: continue
                val prevScore = prevItemsByKey[key]?.trim()?.takeIf { it.isNotBlank() }
                if (newScore != prevScore) {
                    changes += GradeChange(
                        courseId = course.id,
                        courseCode = course.code,
                        courseTitle = course.title,
                        label = GradeTermNormalizer.normalizeComponentName(item.name),
                        newScore = newScore,
                        previousScore = prevScore
                    )
                }
            }

            val newLetter = course.letterGrade?.trim()?.takeIf { it.isNotBlank() }
            val prevLetter = prevCourse?.letterGrade?.trim()?.takeIf { it.isNotBlank() }
            if (newLetter != null && newLetter != prevLetter) {
                changes += GradeChange(
                    courseId = course.id,
                    courseCode = course.code,
                    courseTitle = course.title,
                    label = LETTER_GRADE_LABEL,
                    newScore = newLetter,
                    previousScore = prevLetter
                )
            }
        }

        return changes
    }

    private fun keyItems(items: List<GradeItem>): List<Pair<String, GradeItem>> {
        if (items.isEmpty()) return emptyList()
        val seen = HashMap<String, Int>(items.size)
        return items.mapNotNull { item ->
            if (GradeTermNormalizer.shouldHideItem(item.name, item.score)) return@mapNotNull null
            val canonical = GradeTermNormalizer.canonicalComponentKey(item.name)
            val occ = seen[canonical] ?: 0
            seen[canonical] = occ + 1
            "$canonical#$occ" to item
        }
    }
}
